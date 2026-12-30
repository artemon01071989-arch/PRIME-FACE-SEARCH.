package ua.prime.facesearch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import ua.prime.facesearch.pipeline.RetinaFacePresenceDetector
import java.util.concurrent.TimeUnit

enum class PublicPhotoFaceStatus { FACE_DETECTED, NO_FACE_DETECTED, UNAVAILABLE }

data class PublicPhotoFaceCheck(
    val candidate: PublicPhotoCandidate,
    val status: PublicPhotoFaceStatus,
    val faceCount: Int? = null,
    val message: String? = null
)

/**
 * Checks only whether RetinaFace detects one or more faces in a public image.
 * No ArcFace embeddings, identity matching, or person attribution are performed.
 */
object PublicPhotoFaceChecker {
    private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
    private const val MAX_DIMENSION = 1280
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun check(context: Context, candidate: PublicPhotoCandidate): PublicPhotoFaceCheck {
        var bitmap: Bitmap? = null
        return try {
            val request = Request.Builder()
                .url(candidate.imageUrl)
                .header("User-Agent", "PRIME-FACE-SEARCH/1.0 (public image preview)")
                .header("Accept", "image/*")
                .build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code}" }
                check(response.request.url.isHttps) { "Перенаправлення на незахищене з'єднання відхилено." }
                val body = response.body ?: error("Порожня відповідь зображення.")
                val declaredLength = body.contentLength()
                check(declaredLength < 0 || declaredLength <= MAX_IMAGE_BYTES) {
                    "Зображення завелике для перевірки (ліміт 5 МБ)."
                }
                val contentType = body.contentType()?.type
                check(contentType == "image") { "Джерело не повернуло файл зображення." }
                val bytes = body.bytes()
                check(bytes.isNotEmpty() && bytes.size <= MAX_IMAGE_BYTES) {
                    "Файл порожній або перевищує ліміт 5 МБ."
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                check(bounds.outWidth > 0 && bounds.outHeight > 0) { "Не вдалося прочитати зображення." }
                var sample = 1
                while (bounds.outWidth / sample > MAX_DIMENSION || bounds.outHeight / sample > MAX_DIMENSION) {
                    sample *= 2
                }
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    ?: error("Не вдалося декодувати зображення.")
            }
            val count = RetinaFacePresenceDetector.countFaces(context.applicationContext, bitmap!!)
            PublicPhotoFaceCheck(
                candidate = candidate,
                status = if (count > 0) PublicPhotoFaceStatus.FACE_DETECTED else PublicPhotoFaceStatus.NO_FACE_DETECTED,
                faceCount = count
            )
        } catch (e: Exception) {
            PublicPhotoFaceCheck(
                candidate = candidate,
                status = PublicPhotoFaceStatus.UNAVAILABLE,
                message = e.message ?: "Перевірка зображення недоступна."
            )
        } finally {
            bitmap?.recycle()
        }
    }
}
