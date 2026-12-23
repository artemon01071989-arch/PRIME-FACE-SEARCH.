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
