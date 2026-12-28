package ua.prime.facesearch

import org.junit.Assert.*
import org.junit.Test

class FaceComparisonReportTest {

    private fun face(w: Float, h: Float, conf: Float): LocalFaceMatch =
        LocalFaceMatch(0, 10f, 10f, w, h, conf, floatArrayOf(1f, 0f, 0f))

    private fun analysis(width: Int, height: Int, f: LocalFaceMatch): LocalFaceAnalysis =
        LocalFaceAnalysis(width, height, listOf(f))

    @Test
    fun reportWithNoFacesShowsZeroSimilarity() {
        val report = FaceComparisonReportBuilder.build(null, null)
        assertEquals(0, report.similarityPercent)
        assertFalse(report.faceDetected1)
        assertFalse(report.faceDetected2)
        assertTrue(report.warnings.isNotEmpty())
    }

    @Test
    fun reportWithFacesShowsSimilarity() {
        val a1 = analysis(100, 100, face(30f, 30f, 0.9f))
        val a2 = analysis(100, 100, face(30f, 30f, 0.9f))
        val report = FaceComparisonReportBuilder.build(a1, a2)
        assertTrue(report.faceDetected1)
        assertTrue(report.faceDetected2)
        assertTrue(report.similarityPercent >= 99)
        assertEquals("Висока", report.reliability)
    }

    @Test
    fun reportChoosesBestPairAcrossGroupPhotos() {
        val firstPhoto = LocalFaceAnalysis(
            200, 200,
            listOf(
                LocalFaceMatch(1, 0f, 0f, 40f, 40f, 0.9f, floatArrayOf(0f, 1f, 0f)),
                LocalFaceMatch(2, 50f, 50f, 60f, 60f, 0.9f, floatArrayOf(1f, 0f, 0f))
            )
        )
        val secondPhoto = LocalFaceAnalysis(
            200, 200,
            listOf(
                LocalFaceMatch(1, 0f, 0f, 40f, 40f, 0.9f, floatArrayOf(1f, 0f, 0f)),
                LocalFaceMatch(2, 50f, 50f, 60f, 60f, 0.9f, floatArrayOf(0f, 1f, 0f))
            )
        )
        val report = FaceComparisonReportBuilder.build(firstPhoto, secondPhoto)
        assertEquals(100, report.similarityPercent)
        assertTrue(report.warnings.any { it.contains("найкращу пару") })
        assertTrue(report.warnings.any { it.contains("4 можливі пари") })
    }

    @Test
    fun reportWithLowQualityShowsWarning() {
        val a1 = analysis(100, 100, face(5f, 5f, 0.1f))
        val a2 = analysis(100, 100, face(30f, 30f, 0.9f))
        val report = FaceComparisonReportBuilder.build(a1, a2)
        assertTrue(report.warnings.any { it.contains("якість фото 1") })
    }

    @Test
    fun reportWithMultipleFacesWarns() {
        val f = face(30f, 30f, 0.9f)
        val a1 = LocalFaceAnalysis(100, 100, listOf(f, f))
        val a2 = analysis(100, 100, f)
        val report = FaceComparisonReportBuilder.build(a1, a2)
        assertTrue(report.warnings.any { it.contains("кілька облич") })
    }

    @Test
    fun explanationIsNotEmpty() {
        val a1 = analysis(100, 100, face(30f, 30f, 0.9f))
        val a2 = analysis(100, 100, face(30f, 30f, 0.9f))
        val report = FaceComparisonReportBuilder.build(a1, a2)
        assertTrue(report.explanation.isNotBlank())
        assertTrue(report.explanation.contains("алгоритмічна"))
    }
}
