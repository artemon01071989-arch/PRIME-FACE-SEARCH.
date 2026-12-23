package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalFaceAnalyzerTest {
    @Test
    fun cosineSimilarityOfIdenticalVectorsIsOne() {
        assertEquals(1.0, LocalFaceAnalyzer.cosineSimilarity(floatArrayOf(1f, 2f, 3f), floatArrayOf(1f, 2f, 3f)), 0.000001)
    }

    @Test
    fun cosineSimilarityOfOrthogonalVectorsIsZero() {
        assertEquals(0.0, LocalFaceAnalyzer.cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 0.000001)
    }

    @Test
    fun cosineSimilarityRejectsDifferentVectorSizes() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalFaceAnalyzer.cosineSimilarity(floatArrayOf(1f), floatArrayOf(1f, 2f))
        }
    }

    @Test
    fun zeroVectorReturnsZeroSimilarity() {
        assertEquals(0.0, LocalFaceAnalyzer.cosineSimilarity(floatArrayOf(0f, 0f), floatArrayOf(1f, 1f)), 0.000001)
    }
    @Test
    fun cosineSimilarityRejectsNonFiniteValues() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalFaceAnalyzer.cosineSimilarity(floatArrayOf(Float.NaN), floatArrayOf(1f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalFaceAnalyzer.cosineSimilarity(floatArrayOf(Float.POSITIVE_INFINITY), floatArrayOf(1f))
        }
    }

}
