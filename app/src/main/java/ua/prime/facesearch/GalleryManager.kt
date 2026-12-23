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
    val items: List<GalleryItem> get() = _items.toList()

    fun import(uri: Uri, displayName: String, type: GalleryItemType): GalleryItem? {
        return try {
            val destFile = File(storageDir, "${System.currentTimeMillis()}_$displayName")
            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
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
        }
    }

    fun remove(id: String): Boolean {
        val item = _items.firstOrNull { it.id == id } ?: return false
        File(item.uri).delete()
        return _items.removeAll { it.id == id }
    }

    fun clear() {
        storageDir.listFiles()?.forEach { it.delete() }
        _items.clear()
    }

    fun findByType(type: GalleryItemType): List<GalleryItem> =
        _items.filter { it.type == type }

    fun search(query: String): List<GalleryItem> =
        _items.filter { it.displayName.contains(query, ignoreCase = true) }

    fun sortByDate(ascending: Boolean = false): List<GalleryItem> =
        if (ascending) _items.sortedBy { it.importedAtMillis }
        else _items.sortedByDescending { it.importedAtMillis }
}
