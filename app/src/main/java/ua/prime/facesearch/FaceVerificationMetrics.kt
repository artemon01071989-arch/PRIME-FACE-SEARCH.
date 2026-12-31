package ua.prime.facesearch

import kotlin.math.abs

/**
 * One independently labelled comparison from a validation set.
 * Similarity is the cosine score produced by the same, fingerprinted ArcFace model.
 */
data class LabeledSimilarityPair(
    val similarity: Double,
    val sameIdentity: Boolean
)

data class VerificationOperatingPoint(
    val threshold: Double,
    val falseAcceptRate: Double,
    val trueAcceptRate: Double,
    val falseRejectRate: Double
)

data class FaceVerificationMetricsReport(
    val positivePairCount: Int,
    val negativePairCount: Int,
    val eer: Double,
    val eerThreshold: Double,
    val operatingPoints: List<VerificationOperatingPoint>
)

/**
 * Computes empirical verification metrics only; it does not alter production thresholds.
 * Supply both genuine (sameIdentity=true) and impostor (false) labelled pairs.
 * EER is the nearest observed operating point, not an interpolated population estimate.
 */
object FaceVerificationMetrics {
    fun evaluate(pairs: List<LabeledSimilarityPair>): FaceVerificationMetricsReport {
        require(pairs.isNotEmpty()) { "Validation pairs are required." }
        require(pairs.all { it.similarity.isFinite() && it.similarity in -1.0..1.0 }) {
            "Cosine similarities must be finite and in [-1, 1]."
        }
        val positives = pairs.count { it.sameIdentity }
        val negatives = pairs.size - positives
        require(positives > 0 && negatives > 0) {
            "Validation set must contain both genuine and impostor pairs."
        }

        val observed = pairs.map { it.similarity }.distinct().sorted()
        val thresholds = (listOf(-1.000001) + observed + listOf(1.000001)).distinct().sorted()
        val points = thresholds.map { threshold ->
            val accepted = pairs.filter { it.similarity >= threshold }
            val trueAccepts = accepted.count { it.sameIdentity }
            val falseAccepts = accepted.size - trueAccepts
            val tar = trueAccepts.toDouble() / positives
            val far = falseAccepts.toDouble() / negatives
            VerificationOperatingPoint(
                threshold = threshold,
                falseAcceptRate = far,
                trueAcceptRate = tar,
                falseRejectRate = 1.0 - tar
            )
        }
        val eerPoint = points.minBy { abs(it.falseAcceptRate - it.falseRejectRate) }
        return FaceVerificationMetricsReport(
            positivePairCount = positives,
            negativePairCount = negatives,
            eer = (eerPoint.falseAcceptRate + eerPoint.falseRejectRate) / 2.0,
            eerThreshold = eerPoint.threshold,
            operatingPoints = points
        )
    }
}
