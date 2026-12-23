package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceSearchEngineTest {

    private fun photo(id: String, embedding: FloatArray): IndexedPhoto {
        val face = IndexedFace(0, 0f, 0f, 10f, 10f, 0.9f, embedding)
        return IndexedPhoto(id = id, uri = android.net.Uri.parse("content://x/$id"),
            displayName = "$id.jpg", importedAtMillis = 0L, faces = listOf(face), indexed = true)
    }

    @Test
    fun searchReturnsHitsAboveThreshold() {
        val lib = PhotoLibrary()
        lib.add(photo("a", floatArrayOf(1f, 0f)))
        lib.add(photo("b", floatArrayOf(0f, 1f)))
        val hits = FaceSearchEngine.search(lib, floatArrayOf(1f, 0f), threshold = 0.5)
        assertEquals(1, hits.size)
        assertEquals("a", hits.first().photo.id)
        assertTrue(hits.first().similarity > 0.99)
    }

    @Test
    fun searchRespectsTopK() {
        val lib = PhotoLibrary()
        lib.add(photo("a", floatArrayOf(1f, 0f)))
        lib.add(photo("b", floatArrayOf(0.9f, 0.1f)))
        val hits = FaceSearchEngine.search(lib, floatArrayOf(1f, 0f), threshold = 0.0, topK = 1)
        assertEquals(1, hits.size)
    }

    @Test
    fun findDuplicatesDetectsSimilarFaces() {
        val lib = PhotoLibrary()
        lib.add(photo("a", floatArrayOf(1f, 0f)))
        lib.add(photo("b", floatArrayOf(1f, 0f)))
        val dups = FaceSearchEngine.findDuplicates(lib, duplicateThreshold = 0.99)
        assertEquals(1, dups.size)
    }

    @Test
    fun statsCountsCorrectly() {
        val lib = PhotoLibrary()
        lib.add(photo("a", floatArrayOf(1f, 0f)))
        val s = FaceSearchEngine.stats(lib)
        assertEquals(1, s.photoCount)
        assertEquals(1, s.indexedCount)
        assertEquals(1, s.faceCount)
    }

    @Test
    fun removePhotoWorks() {
        val lib = PhotoLibrary()
        lib.add(photo("a", floatArrayOf(1f, 0f)))
        assertTrue(lib.remove("a"))
        assertEquals(0, lib.photos.size)
    }
}
