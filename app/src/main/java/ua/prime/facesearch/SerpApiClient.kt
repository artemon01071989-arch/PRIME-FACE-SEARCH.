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
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Google Lens visual search through SerpApi. This is image similarity search, not identity verification. */
object SerpApiClient {
    private const val MAX_UPLOAD_BYTES = 500 * 1024
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /**
     * Send a face-focused crop to Google Lens so clothing/background do not dominate
     * candidate discovery. Identity matching is still performed locally with ArcFace.
     */
    fun searchByFace(bitmap: Bitmap, face: LocalFaceMatch, apiKey: String): List<SearchResultItem> {
        val margin = maxOf(face.width, face.height) * 0.40f
        val side = (maxOf(face.width, face.height) + margin * 2f).toInt().coerceAtLeast(1)
        val centerX = face.x + face.width / 2f
        val centerY = face.y + face.height / 2f
        val left = (centerX - side / 2f).toInt().coerceIn(0, bitmap.width - 1)
        val top = (centerY - side / 2f).toInt().coerceIn(0, bitmap.height - 1)
        val right = (left + side).coerceAtMost(bitmap.width)
        val bottom = (top + side).coerceAtMost(bitmap.height)
        val crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
        return try {
            searchByImage(crop, apiKey)
        } finally {
            if (crop !== bitmap) crop.recycle()
        }
    }

    fun searchByImage(bitmap: Bitmap, apiKey: String): List<SearchResultItem> {
        require(apiKey.isNotBlank()) { "Введіть приватний ключ SerpApi." }
        val bytes = encodeUploadJpeg(bitmap)
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("api_key", apiKey.trim())
            .addFormDataPart("image", "prime-reference.jpg", bytes.toRequestBody("image/jpeg".toMediaType()))
            .build()
        val uploadRequest = Request.Builder()
            .url("https://serpapi.com/image")
            .post(body)
            .header("Accept", "application/json")
            .build()
        val imageId = http.newCall(uploadRequest).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("SerpApi Image API: HTTP ${response.code}. ${safeApiError(text)}")
            val json = JSONObject(text)
            json.optString("image_id").takeIf { it.isNotBlank() }
                ?: throw IOException(json.optString("error").ifBlank { "SerpApi не повернув image_id." })
        }

        val visualResults = searchLensType(imageId, apiKey, "visual_matches")
        val exactResults = searchLensType(imageId, apiKey, "exact_matches")
        return (visualResults + exactResults).distinctBy { it.url.lowercase().trimEnd('/') }

    }

    private fun searchLensType(imageId: String, apiKey: String, type: String): List<SearchResultItem> {
        val searchUrl = "https://serpapi.com/search.json".toHttpUrl().newBuilder()
            .addQueryParameter("engine", "google_lens")
            .addQueryParameter("image_id", imageId)
            .addQueryParameter("type", type)
            .addQueryParameter("hl", "uk")
            .addQueryParameter("country", "ua")
            .addQueryParameter("api_key", apiKey.trim())
            .build()
        val request = Request.Builder().url(searchUrl).get().header("Accept", "application/json").build()
        return http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException("SerpApi Google Lens ($type): HTTP ${response.code}. ${safeApiError(text)}")
            parseLensResponse(text, type)
        }
    }

    internal fun parseLensResponse(rawJson: String, requestedType: String = "visual_matches"): List<SearchResultItem> {
        val json = JSONObject(rawJson)
        val status = json.optJSONObject("search_metadata")?.optString("status").orEmpty()
        if (status.equals("Error", ignoreCase = true)) {
            throw IOException(json.optString("error").ifBlank { "Google Lens не зміг обробити зображення." })
        }
        val matches = json.optJSONArray(requestedType) ?: return emptyList()
        val results = ArrayList<SearchResultItem>(matches.length())
        for (i in 0 until matches.length()) {
            val match = matches.optJSONObject(i) ?: continue
            val title = match.optString("title").trim().ifBlank { "Збіг ${i + 1}" }
            val link = match.optString("link").trim()
            val thumbnail = match.optString("thumbnail").trim()
            val source = match.optString("source").trim().ifBlank { "Google Lens" }
            val safePreview = thumbnail.takeIf { it.startsWith("https://", ignoreCase = true) }
            val safeLink = link.takeIf { it.startsWith("https://", ignoreCase = true) }
            if (safePreview != null) {
                results += SearchResultItem(
                    url = safePreview,
                    title = title,
                    source = "Google Lens · $source · $requestedType",
                    type = SearchResultType.PHOTO,
                    snippet = safeLink
                )
            } else if (safeLink != null) {
                results += SearchResultItem(
                    url = safeLink,
                    title = title,
                    source = "Google Lens · $source · $requestedType",
                    type = SearchResultType.PAGE,
                    snippet = null
                )
            }
        }
        return results.distinctBy { it.url.lowercase().trimEnd('/') }
    }

    private fun encodeUploadJpeg(original: Bitmap): ByteArray {
        var current = original
        var owned: Bitmap? = null
        try {
            for (attempt in 0..14) {
                val quality = when {
                    attempt < 5 -> 90 - attempt * 10
                    else -> 45
                }
                val output = ByteArrayOutputStream()
                current.compress(Bitmap.CompressFormat.JPEG, quality, output)
                val encoded = output.toByteArray()
                if (encoded.size <= MAX_UPLOAD_BYTES) return encoded
                if (attempt >= 14) break
                val nextWidth = (current.width * 0.85f).toInt().coerceAtLeast(1)
                val nextHeight = (current.height * 0.85f).toInt().coerceAtLeast(1)
                if (nextWidth == current.width && nextHeight == current.height) break
                val resized = Bitmap.createScaledBitmap(current, nextWidth, nextHeight, true)
                if (resized === current) break
                if (owned != null && owned !== resized) owned.recycle()
                owned = resized
                current = resized
            }
        } finally {
            owned?.recycle()
        }
        throw IOException("Не вдалося стиснути фото до ліміту SerpApi 500 КБ.")
    }

    private fun safeApiError(raw: String): String {
        return runCatching { JSONObject(raw).optString("error") }
            .getOrNull()
            ?.take(240)
            .orEmpty()
    }
}
