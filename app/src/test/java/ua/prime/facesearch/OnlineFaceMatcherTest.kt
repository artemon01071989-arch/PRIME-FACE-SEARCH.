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

    @Test
    fun reportsDownloadFailureAsInconclusiveRatherThanNoBiometricMatch() {
        val message = OnlineFaceMatcher.diagnosticMessage(
            OnlineFaceScanReport(
                matches = emptyList(), candidatesReceived = 8, photoCandidates = 8,
                candidatesScanned = 0, candidatesWithFaces = 0, candidatesWithoutFaces = 0,
                downloadFailures = 8, analysisFailures = 0, belowThreshold = 0,
                skippedPages = 0, bestSimilarity = null
            )
        )
        org.junit.Assert.assertTrue(message.contains("не означає, що збігів немає"))
        org.junit.Assert.assertTrue(message.contains("не обчислена"))
    }

    @Test
    fun reportsBelowThresholdWhenFacesWereActuallyCompared() {
        val message = OnlineFaceMatcher.diagnosticMessage(
            OnlineFaceScanReport(
                matches = emptyList(), candidatesReceived = 4, photoCandidates = 4,
                candidatesScanned = 4, candidatesWithFaces = 3, candidatesWithoutFaces = 1,
                downloadFailures = 0, analysisFailures = 0, belowThreshold = 3,
                skippedPages = 0, bestSimilarity = 0.42
            )
        )
        org.junit.Assert.assertTrue(message.contains("нижча за поріг"))
        org.junit.Assert.assertTrue(message.contains("42%"))
    }

    @Test
    fun reportsNoPhotoCandidatesSeparately() {
        val message = OnlineFaceMatcher.diagnosticMessage(
            OnlineFaceScanReport(
                matches = emptyList(), candidatesReceived = 3, photoCandidates = 0,
                candidatesScanned = 0, candidatesWithFaces = 0, candidatesWithoutFaces = 0,
                downloadFailures = 0, analysisFailures = 0, belowThreshold = 0,
                skippedPages = 3, bestSimilarity = null
            )
        )
        org.junit.Assert.assertTrue(message.contains("не надав фотографій"))
    }

}
