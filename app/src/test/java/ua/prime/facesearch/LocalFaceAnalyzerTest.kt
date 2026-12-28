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
    fun alignmentRecoversKnownRotationScaleAndTranslation() {
        val target = listOf(
            FacePoint(38.2946, 51.6963),
            FacePoint(73.5318, 51.5014),
            FacePoint(56.0252, 71.7366),
            FacePoint(41.5493, 92.3655),
            FacePoint(70.7299, 92.2041)
        )
        val angle = Math.toRadians(17.0)
        val scale = 1.35
        val tx = 24.0
        val ty = -13.0
        val source = target.map { point ->
            FacePoint(
                scale * (kotlin.math.cos(angle) * point.x - kotlin.math.sin(angle) * point.y) + tx,
                scale * (kotlin.math.sin(angle) * point.x + kotlin.math.cos(angle) * point.y) + ty
            )
        }

        val transform = ua.prime.facesearch.pipeline.FacePipeline.estimateAlignment(source)

        source.forEachIndexed { index, point ->
            val mappedX = transform[0] * point.x + transform[1] * point.y + transform[2]
            val mappedY = transform[3] * point.x + transform[4] * point.y + transform[5]
            assertEquals(target[index].x, mappedX, 0.0001)
            assertEquals(target[index].y, mappedY, 0.0001)
        }
    }

    @Test
    fun alignmentRejectsDegenerateLandmarks() {
        val repeated = List(5) { FacePoint(10.0, 10.0) }
        assertThrows(IllegalArgumentException::class.java) {
            ua.prime.facesearch.pipeline.FacePipeline.estimateAlignment(repeated)
        }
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
            FacePoint(38.2946, 51.6963),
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

    @Test
    fun scrfdNumericOutputNamesAreMappedIndependentlyOfCollectionOrder() {
        val names = listOf("500", "471", "451", "494", "477", "448", "497", "454", "474")

        val mapped = ua.prime.facesearch.pipeline.mapScrfdOutputNames(names)

        assertEquals("448", mapped.getValue(8).score)
        assertEquals("451", mapped.getValue(8).bbox)
        assertEquals("454", mapped.getValue(8).kps)
        assertEquals("471", mapped.getValue(16).score)
        assertEquals("474", mapped.getValue(16).bbox)
        assertEquals("477", mapped.getValue(16).kps)
        assertEquals("494", mapped.getValue(32).score)
        assertEquals("497", mapped.getValue(32).bbox)
        assertEquals("500", mapped.getValue(32).kps)
    }

    @Test
    fun scrfdOutputMappingRejectsMissingOrUnexpectedNames() {
        assertThrows(IllegalArgumentException::class.java) {
            ua.prime.facesearch.pipeline.mapScrfdOutputNames(listOf("448", "471", "494"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ua.prime.facesearch.pipeline.mapScrfdOutputNames(
                listOf("448", "471", "494", "451", "474", "497", "454", "477", "999")
            )
        }
    }

}
