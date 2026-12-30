package ua.prime.facesearch

import android.net.Uri

/**
 * A single detected face inside an indexed photo.
 */
data class IndexedFace(
    val faceIndex: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val confidence: Float,
    val embedding: FloatArray,
    val modelSha256: String = FaceModelManager.getArcFaceSha256()
)

/**
 * A photo that has been imported into the local library and (optionally)
 * analysed for faces.  Embeddings are kept in memory only for the duration
 * of the session; persisted form stores them encrypted.
 */
data class IndexedPhoto(
    val id: String,
    val uri: String,
    val displayName: String,
    val importedAtMillis: Long,
    val faces: List<IndexedFace> = emptyList(),
    val indexed: Boolean = false
) {
    val faceCount: Int get() = faces.size
}

/**
 * A search hit returned by [FaceSearchEngine].
 */
data class FaceSearchResult(
    val photo: IndexedPhoto,
    val face: IndexedFace,
    val similarity: Double
)

/**
 * Simple in-memory library of indexed photos.  Thread-safe enough for the
 * single-threaded Compose usage in this app; heavy work is dispatched to IO.
 */
class PhotoLibrary {
    private val _photos = mutableListOf<IndexedPhoto>()
    val photos: List<IndexedPhoto> get() = _photos.toList()

    fun add(photo: IndexedPhoto): Boolean {
        if (_photos.any { it.uri == photo.uri }) return false
        _photos.add(photo)
        return true
    }

    fun addAll(newPhotos: List<IndexedPhoto>): Int {
        var added = 0
        newPhotos.forEach { if (add(it)) added++ }
        return added
    }

    fun update(photo: IndexedPhoto) {
        val idx = _photos.indexOfFirst { it.id == photo.id }
        if (idx >= 0) _photos[idx] = photo
    }

    fun remove(id: String): Boolean {
        return _photos.removeAll { it.id == id }
    }

    fun clear() {
        _photos.clear()
    }

    fun findById(id: String): IndexedPhoto? = _photos.firstOrNull { it.id == id }

    fun indexedPhotos(): List<IndexedPhoto> = _photos.filter { it.indexed }

    fun unindexedPhotos(): List<IndexedPhoto> = _photos.filter { !it.indexed }
}
