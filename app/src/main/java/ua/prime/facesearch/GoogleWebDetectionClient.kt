package ua.prime.facesearch

import android.graphics.Bitmap
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

data class WebDetectionImage(val url: String, val matchType: String)
data class WebDetectionPage(val url: String, val title: String, val matchingImages: List<String>)
data class WebDetectionResponse(
    val images: List<WebDetectionImage>,
    val pages: List<WebDetectionPage>
)

/**
 * Sends the reference image only after the user explicitly starts Internet Search.
 * The Google service credential stays on the Cloud Run server, never in the APK.
 */
object GoogleWebDetectionClient {
    fun search(reference: Bitmap, endpoint: String, bearerToken: String): WebDetectionResponse {
        val base = endpoint.trim().trimEnd('/')
        require(base.startsWith("https://")) { "Адреса сервера має починатися з HTTPS." }
        require(bearerToken.isNotBlank()) { "Вкажіть токен доступу до власного сервера." }

        val scaled = if (maxOf(reference.width, reference.height) > 1600) {
            val ratio = 1600f / maxOf(reference.width, reference.height)
            Bitmap.createScaledBitmap(reference, (reference.width * ratio).toInt(), (reference.height * ratio).toInt(), true)
        } else reference
        val bytes = try {
            ByteArrayOutputStream().use { out ->
                check(scaled.compress(Bitmap.CompressFormat.JPEG, 84, out)) { "Не вдалося підготувати еталонне фото." }
                out.toByteArray()
            }
        } finally {
            if (scaled !== reference) scaled.recycle()
        }
        require(bytes.size <= 4 * 1024 * 1024) { "Підготовлене фото перевищує 4 МБ." }
        val payload = JSONObject().put("imageBase64", Base64.getEncoder().encodeToString(bytes)).toString()

        val url = URL("$base/v1/web-detection")
        require(url.protocol == "https" && url.userInfo == null) { "Некоректна HTTPS-адреса сервера." }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $bearerToken")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
        }
        try {
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val responseText = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val message = when (code) {
                    401, 403 -> "Сервер відхилив токен доступу (HTTP $code)."
                    429 -> "Перевищено ліміт запитів або квоту Google (HTTP 429)."
                    else -> "Сервер пошуку повернув HTTP $code."
                }
                throw IllegalStateException(message)
            }
            val json = JSONObject(responseText)
            val imagesJson = json.optJSONArray("images")
            val images = buildList {
                if (imagesJson != null) for (i in 0 until imagesJson.length()) {
                    val item = imagesJson.optJSONObject(i) ?: continue
                    val imageUrl = item.optString("url")
                    if (imageUrl.startsWith("https://")) add(WebDetectionImage(imageUrl, item.optString("match", "visual")))
                }
            }
            val pagesJson = json.optJSONArray("pages")
            val pages = buildList {
                if (pagesJson != null) for (i in 0 until pagesJson.length()) {
                    val item = pagesJson.optJSONObject(i) ?: continue
                    val pageUrl = item.optString("url")
                    if (pageUrl.startsWith("https://")) {
                        val matched = item.optJSONArray("fullMatchingImages")
                        val urls = buildList {
                            if (matched != null) for (j in 0 until matched.length()) {
                                val imageUrl = matched.optString(j)
                                if (imageUrl.startsWith("https://")) add(imageUrl)
                            }
                        }
                        add(WebDetectionPage(pageUrl, item.optString("title"), urls))
                    }
                }
            }
            return WebDetectionResponse(images.distinctBy { it.url }.take(60), pages.distinctBy { it.url }.take(40))
        } finally {
            connection.disconnect()
        }
    }
}
