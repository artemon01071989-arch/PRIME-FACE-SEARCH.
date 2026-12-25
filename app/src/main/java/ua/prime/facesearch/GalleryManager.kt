package ua.prime.facesearch

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Manages locally stored photos and videos imported by the user.
 * Files are copied to app-private storage so they persist after restart.
 */
data class GalleryItem(
    val id: String,
    val uri: String,
    val displayName: String,
    val type: GalleryItemType,
    val importedAtMillis: Long,
    val sizeBytes: Long = 0L
)

enum class GalleryItemType { PHOTO, VIDEO }

class GalleryManager(private val context: Context) {
    private val storageDir = File(context.filesDir, "gallery").apply { mkdirs() }
    private val _items = mutableListOf<GalleryItem>()

    init {
        refresh()
    }

    /** Rebuild the visible list from app-private storage after process restart. */
    @Synchronized
    fun refresh(): List<GalleryItem> {
        _items.clear()
        storageDir.listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?.forEach { file ->
                val extension = file.extension.lowercase()
                val type = if (extension in setOf("mp4", "m4v", "mov", "webm", "mkv", "3gp")) {
                    GalleryItemType.VIDEO
                } else {
                    GalleryItemType.PHOTO
                }
                _items += GalleryItem(
                    id = file.name,
                    uri = file.absolutePath,
                    displayName = file.name.substringAfter('_', file.name),
                    type = type,
                    importedAtMillis = file.lastModified(),
                    sizeBytes = file.length()
                )
            }
        return _items.toList()
    }

    val items: List<GalleryItem>
        @Synchronized get() = _items.toList()

    @Synchronized
    fun import(uri: Uri, displayName: String, type: GalleryItemType): GalleryItem? {
        var temporaryFile: File? = null
        return try {
            val safeName = displayName.substringAfterLast('/')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(120)
                .ifBlank { if (type == GalleryItemType.VIDEO) "video.mp4" else "photo.jpg" }
            val destFile = File(storageDir, "${System.currentTimeMillis()}_${System.nanoTime()}_$safeName")
            val tempFile = File.createTempFile("gallery_import_", ".part", storageDir)
            temporaryFile = tempFile
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { source ->
                tempFile.outputStream().use { output -> source.copyTo(output) }
            }
            check(tempFile.length() > 0L) { "Вибраний файл порожній." }
            check(tempFile.renameTo(destFile)) { "Не вдалося зберегти файл у сховищі програми." }
            temporaryFile = null
            val item = GalleryItem(
                id = destFile.name,
                uri = destFile.absolutePath,
                displayName = displayName,
                type = type,
                importedAtMillis = System.currentTimeMillis(),
                sizeBytes = destFile.length()
            )
            _items.add(0, item)
            item
        } catch (e: Exception) {
            null
        } finally {
            temporaryFile?.delete()
        }
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val item = _items.firstOrNull { it.id == id } ?: return false
        File(item.uri).delete()
        return _items.removeAll { it.id == id }
    }

    @Synchronized
    fun clear() {
        storageDir.listFiles()?.forEach { it.delete() }
        _items.clear()
    }

    @Synchronized
    fun findByType(type: GalleryItemType): List<GalleryItem> =
        _items.filter { it.type == type }

    @Synchronized
    fun search(query: String): List<GalleryItem> =
        _items.filter { it.displayName.contains(query, ignoreCase = true) }

    @Synchronized
    fun sortByDate(ascending: Boolean = false): List<GalleryItem> =
        if (ascending) _items.sortedBy { it.importedAtMillis }
        else _items.sortedByDescending { it.importedAtMillis }
}
