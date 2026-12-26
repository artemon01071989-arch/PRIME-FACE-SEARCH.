package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import ua.prime.facesearch.pipeline.FacePoint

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

    @Test
    fun arcFaceAlignmentIsIdentityForCanonicalLandmarks() {
        val landmarks = arrayOf(
            FaceFacePoint(38.2946, 51.6963),
            FacePoint(73.5318, 51.5014),
            FacePoint(56.0252, 71.7366),
            FacePoint(41.5493, 92.3655),
            FacePoint(70.7299, 92.2041)
        )

        val transform = LocalFaceAnalyzer.estimateArcFaceTransform(landmarks)

        assertEquals(1.0, transform[0], 0.0001)
        assertEquals(0.0, transform[1], 0.0001)
        assertEquals(0.0, transform[2], 0.01)
        assertEquals(0.0, transform[3], 0.0001)
        assertEquals(1.0, transform[4], 0.0001)
        assertEquals(0.0, transform[5], 0.01)
    }

}
