package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnlineFaceMatcherTest {
    @Test
    fun choosesBestCandidateFaceAcrossAllReferenceFaces() {
        val query = listOf(
            floatArrayOf(1f, 0f, 0f),
            floatArrayOf(0f, 1f, 0f)
        )
        val candidates = listOf(
            floatArrayOf(0f, 0f, 1f),
            floatArrayOf(0.8f, 0.6f, 0f)
        )

        val best = OnlineFaceMatcher.bestMatch(query, candidates)

        assertEquals(2, best?.candidateFaceIndex)
        assertEquals(0.8, best?.similarity ?: 0.0, 0.0001)
    }

    @Test
    fun ignoresIncompatibleEmbeddingDimensions() {
        val best = OnlineFaceMatcher.bestMatch(
            queryEmbeddings = listOf(floatArrayOf(1f, 0f)),
            candidateEmbeddings = listOf(floatArrayOf(1f, 0f, 0f))
        )

        assertNull(best)
    }

    @Test
    fun returnsExactCosineForIdenticalNormalizedEmbeddings() {
        val best = OnlineFaceMatcher.bestMatch(
            queryEmbeddings = listOf(floatArrayOf(0.6f, 0.8f)),
            candidateEmbeddings = listOf(floatArrayOf(0.6f, 0.8f))
        )

        assertEquals(1.0, best?.similarity ?: 0.0, 0.0001)
        assertEquals(1, best?.candidateFaceIndex)
    }
}
