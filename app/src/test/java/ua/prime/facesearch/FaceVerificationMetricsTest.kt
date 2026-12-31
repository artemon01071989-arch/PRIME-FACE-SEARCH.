package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceVerificationMetricsTest {
    @Test
    fun separatesClearlySeparableSyntheticPairs() {
        val report = FaceVerificationMetrics.evaluate(
            listOf(
                LabeledSimilarityPair(0.91, true),
                LabeledSimilarityPair(0.87, true),
                LabeledSimilarityPair(0.82, true),
                LabeledSimilarityPair(0.24, false),
                LabeledSimilarityPair(0.13, false),
                LabeledSimilarityPair(0.04, false)
            )
        )

        assertEquals(3, report.positivePairCount)
        assertEquals(3, report.negativePairCount)
        assertEquals(0.0, report.eer, 0.000001)
        assertTrue(report.operatingPoints.any {
            it.threshold == 0.82 && it.trueAcceptRate == 1.0 && it.falseAcceptRate == 0.0
        })
    }

    @Test
    fun rejectsValidationSetWithoutBothPairClasses() {
        assertThrows(IllegalArgumentException::class.java) {
            FaceVerificationMetrics.evaluate(
                listOf(LabeledSimilarityPair(0.9, true), LabeledSimilarityPair(0.8, true))
            )
        }
    }

    @Test
    fun rejectsInvalidCosineScores() {
        assertThrows(IllegalArgumentException::class.java) {
            FaceVerificationMetrics.evaluate(
                listOf(
                    LabeledSimilarityPair(1.2, true),
                    LabeledSimilarityPair(0.1, false)
                )
            )
        }
    }
}
