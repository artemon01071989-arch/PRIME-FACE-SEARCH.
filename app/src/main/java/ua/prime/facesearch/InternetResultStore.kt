package ua.prime.facesearch

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class SavedInternetPhoto(
    val id: String,
    val imageFile: File,
    val sourceUrl: String,
    val pageUrl: String,
    val title: String,
    val similarity: Double,
    val faceCount: Int,
    val savedAtMillis: Long
)

/**
 * Stores user-selected Google Lens matches in the app-private gallery.
 * Files are kept under filesDir/gallery so the existing private FileProvider
 * path can grant read-only access when the user opens a saved image.
 */
object InternetResultStore {
    private fun directory(context: Context): File =
        File(context.filesDir, "gallery/internet_results").apply {
            check(exists() || mkdirs()) { "Не вдалося створити приватну галерею." }
        }

    fun save(
        context: Context,
        bitmap: Bitmap,
        sourceUrl: String,
        pageUrl: String,
        title: String,
        similarity: Double,
        faceCount: Int
    ): SavedInternetPhoto {
        require(sourceUrl.startsWith("https://", ignoreCase = true)) {
            "Дозволено зберігати лише зображення з HTTPS-джерел."
        }
        val dir = directory(context)
        val id = UUID.randomUUID().toString()
        val imageFile = File(dir, "$id.jpg")
        val metadataFile = File(dir, "$id.json")
        val tempImage = File(dir, "$id.jpg.tmp")
        val tempMetadata = File(dir, "$id.json.tmp")
        try {
            FileOutputStream(tempImage).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, output)) {
                    "Не вдалося стиснути знайдене фото."
                }
                output.fd.sync()
            }
            val savedAt = System.currentTimeMillis()
            val metadata = JSONObject().apply {
                put("id", id)
                put("sourceUrl", sourceUrl)
                put("pageUrl", pageUrl)
                put("title", title)
                put("similarity", similarity)
                put("faceCount", faceCount)
                put("savedAtMillis", savedAt)
            }
            tempMetadata.writeText(metadata.toString(), Charsets.UTF_8)
            check(tempImage.renameTo(imageFile)) { "Не вдалося записати файл фото." }
            check(tempMetadata.renameTo(metadataFile)) { "Не вдалося записати опис фото." }
            return SavedInternetPhoto(
                id, imageFile, sourceUrl, pageUrl, title, similarity, faceCount, savedAt
            )
        } catch (error: Exception) {
            tempImage.delete()
            tempMetadata.delete()
            imageFile.delete()
            metadataFile.delete()
            throw error
        }
    }

    fun list(context: Context): List<SavedInternetPhoto> {
        val dir = directory(context)
        return dir.listFiles { file -> file.isFile && file.extension == "json" }
            .orEmpty()
            .mapNotNull { metadataFile ->
                runCatching {
                    val json = JSONObject(metadataFile.readText(Charsets.UTF_8))
                    val id = json.getString("id")
                    val image = File(dir, "$id.jpg")
                    if (!image.isFile || image.length() == 0L) return@runCatching null
                    SavedInternetPhoto(
                        id = id,
                        imageFile = image,
                        sourceUrl = json.optString("sourceUrl"),
                        pageUrl = json.optString("pageUrl"),
                        title = json.optString("title", "Збережене фото"),
                        similarity = json.optDouble("similarity", 0.0),
                        faceCount = json.optInt("faceCount", 0),
                        savedAtMillis = json.optLong("savedAtMillis", 0L)
                    )
                }.getOrNull()
            }
            .sortedByDescending { it.savedAtMillis }
    }
}
