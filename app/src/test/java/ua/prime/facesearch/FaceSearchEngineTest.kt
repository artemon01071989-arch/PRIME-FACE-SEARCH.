package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceSearchEngineTest {

    private fun photo(id: String, embedding: FloatArray, modelSha256: String = FaceModelManager.getArcFaceSha256()): IndexedPhoto {
        val face = IndexedFace(0, 0f, 0f, 10f, 10f, 0.9f, embedding, modelSha256)
        return IndexedPhoto(id = id, uri = "content://x/$id",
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
    fun searchAllFindsMatchesForEveryReferenceFace() {
        val lib = PhotoLibrary()
        val photo = IndexedPhoto(
            id = "group",
            uri = "content://group",
            displayName = "group.jpg",
            importedAtMillis = 0L,
            faces = listOf(
                IndexedFace(1, 0f, 0f, 10f, 10f, 0.9f, floatArrayOf(1f, 0f)),
                IndexedFace(2, 10f, 0f, 10f, 10f, 0.9f, floatArrayOf(0f, 1f))
            ),
            indexed = true
        )
        lib.add(photo)

        val hits = FaceSearchEngine.searchAll(
            lib,
            listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)),
            threshold = 0.5,
            topK = 100
        )

        assertEquals(2, hits.size)
        assertTrue(hits.any { it.face.faceIndex == 1 })
        assertTrue(hits.any { it.face.faceIndex == 2 })
    }

    @Test
    fun rankAllShowsBelowCutoffCandidatesInDescendingOrder() {
        val lib = PhotoLibrary()
        lib.add(photo("close", floatArrayOf(0.8f, 0.6f)))
        lib.add(photo("unrelated", floatArrayOf(0f, 1f)))

        val ranked = FaceSearchEngine.rankAll(
            lib,
            listOf(floatArrayOf(1f, 0f)),
            topK = 100
        )

        assertEquals(2, ranked.size)
        assertEquals("close", ranked[0].photo.id)
        assertEquals("unrelated", ranked[1].photo.id)
        assertTrue(ranked[1].similarity < 0.50)
    }

    @Test
    fun searchAllDeduplicatesRepeatedMatches() {
        val lib = PhotoLibrary()
        lib.add(photo("a", floatArrayOf(1f, 0f)))

        val hits = FaceSearchEngine.searchAll(
            lib,
            listOf(floatArrayOf(1f, 0f), floatArrayOf(0.99f, 0.01f)),
            threshold = 0.5,
            topK = 100
        )

        assertEquals(1, hits.size)
    }

    @Test
    fun searchSkipsLegacyEmbeddingWithDifferentModelDimension() {
        val lib = PhotoLibrary()
        lib.add(photo("legacy-sface", FloatArray(128) { 0.1f }))
        lib.add(photo("arcface", FloatArray(512) { if (it == 0) 1f else 0f }))

        val hits = FaceSearchEngine.search(
            lib,
            FloatArray(512) { if (it == 0) 1f else 0f },
            threshold = 0.5
        )

        assertEquals(1, hits.size)
        assertEquals("arcface", hits.first().photo.id)
    }

    @Test
    fun searchSkipsEmbeddingFromDifferentModelFingerprint() {
        val lib = PhotoLibrary()
        lib.add(photo("stale-model", floatArrayOf(1f, 0f), "old-model-sha256"))
        lib.add(photo("current-model", floatArrayOf(1f, 0f)))

        val hits = FaceSearchEngine.search(lib, floatArrayOf(1f, 0f), threshold = 0.5)

        assertEquals(1, hits.size)
        assertEquals("current-model", hits.single().photo.id)
    }

    @Test
    fun removePhotoWorks() {
        val lib = PhotoLibrary()
        lib.add(photo("a", floatArrayOf(1f, 0f)))
        assertTrue(lib.remove("a"))
        assertEquals(0, lib.photos.size)
    }
}
