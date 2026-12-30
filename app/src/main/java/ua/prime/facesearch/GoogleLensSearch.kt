package ua.prime.facesearch

import android.graphics.Bitmap
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * User-initiated reverse image discovery through SerpApi's Google Lens engine.
 * The reference image is uploaded only after the UI's explicit external-upload consent.
 */
object GoogleLensSearch {
    data class Candidate(
        val url: String,
        val title: String,
        val snippet: String?
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    fun search(reference: Bitmap, apiKey: String): List<Candidate> {
        require(apiKey.isNotBlank()) { "Введіть API-ключ SerpApi." }
        val imageBytes = encodeUploadImage(reference)
        val uploadBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "image",
                "prime-reference.jpg",
                imageBytes.toRequestBody("image/jpeg".toMediaType())
            )
            .addFormDataPart("api_key", apiKey.trim())
            .build()
        val uploadRequest = Request.Builder()
            .url("https://serpapi.com/image")
            .post(uploadBody)
            .build()

        val imageId = client.newCall(uploadRequest).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("SerpApi upload HTTP ${response.code}: ${body.take(400)}")
            }
            val json = JSONObject(body)
            json.optString("image_id").takeIf { it.isNotBlank() }
                ?: throw IllegalStateException(json.optString("error", "SerpApi не повернув image_id."))
        }

        val searchUrl = "https://serpapi.com/search.json".toHttpUrl().newBuilder()
            .addQueryParameter("engine", "google_lens")
            .addQueryParameter("image_id", imageId)
            .addQueryParameter("type", "visual_matches")
            .addQueryParameter("hl", "uk")
            .addQueryParameter("country", "ua")
            .addQueryParameter("safe", "active")
            .addQueryParameter("api_key", apiKey.trim())
            .build()
        val searchRequest = Request.Builder().url(searchUrl).get().build()
        return client.newCall(searchRequest).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Google Lens HTTP ${response.code}: ${body.take(400)}")
            }
            val json = JSONObject(body)
            if (json.has("error")) {
                throw IllegalStateException("SerpApi: ${json.optString("error")}")
            }
            val matches = json.optJSONArray("visual_matches")
                ?: throw IllegalStateException("Google Lens не повернув visual_matches.")
            buildList {
                for (index in 0 until matches.length()) {
                    val item = matches.optJSONObject(index) ?: continue
                    val image = item.optString("image").takeIf { it.startsWith("https://", true) }
                        ?: item.optString("thumbnail").takeIf { it.startsWith("https://", true) }
                        ?: continue
                    val page = item.optString("link").takeIf { it.startsWith("https://", true) }
                    add(
                        Candidate(
                            url = image,
                            title = item.optString("title").ifBlank { item.optString("source").ifBlank { "Google Lens result" } },
                            snippet = page
                        )
                    )
                }
            }.distinctBy { it.url }.take(50)
        }
    }

    private fun encodeUploadImage(source: Bitmap): ByteArray {
        var current = source
        var scaled: Bitmap? = null
        try {
            val maxDimension = maxOf(source.width, source.height)
            if (maxDimension > 1200) {
                val scale = 1200f / maxDimension
                scaled = Bitmap.createScaledBitmap(
                    source,
                    (source.width * scale).toInt().coerceAtLeast(1),
                    (source.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                current = scaled
            }
            var quality = 88
            var bytes: ByteArray
            do {
                val output = ByteArrayOutputStream()
                check(current.compress(Bitmap.CompressFormat.JPEG, quality, output)) {
                    "Не вдалося підготувати еталонне фото для завантаження."
                }
                bytes = output.toByteArray()
                if (bytes.size <= 500 * 1024) return bytes
                quality -= 8
            } while (quality >= 40)
            throw IllegalArgumentException("Фото завелике для SerpApi Image API (ліміт 500 КБ). Виберіть менше зображення.")
        } finally {
            if (scaled != null && scaled !== source && !scaled.isRecycled) scaled.recycle()
        }
    }
}
