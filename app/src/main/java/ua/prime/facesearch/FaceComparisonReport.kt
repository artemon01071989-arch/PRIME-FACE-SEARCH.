package ua.prime.facesearch

/**
 * A structured similarity report for two face analyses.
 * All values are derived from the actual algorithm output — never fabricated.
 */
data class FaceComparisonReport(
    val similarityPercent: Int,
    val faceDetected1: Boolean,
    val faceDetected2: Boolean,
    val faceCount1: Int,
    val faceCount2: Int,
    val qualityScore1: Int,
    val qualityScore2: Int,
    val reliability: String,
    val warnings: List<String>,
    val explanation: String
)

/**
 * Builds a similarity report from two face analyses.
 * Pure function — fully testable without Android.
 */
object FaceComparisonReportBuilder {

    fun build(analysis1: LocalFaceAnalysis?, analysis2: LocalFaceAnalysis?): FaceComparisonReport {
        // Group photos may contain several faces. Compare every detected pair and
        // report the strongest pair instead of silently comparing only list item 0.
        val facePairs = (analysis1?.faces.orEmpty()).flatMap { first ->
            analysis2?.faces.orEmpty().map { second -> first to second }
        }
        val bestPair = facePairs.maxByOrNull { (first, second) ->
            LocalFaceAnalyzer.cosineSimilarity(first.embedding, second.embedding)
        }
        val face1 = bestPair?.first?.let { lf ->
            IndexedFace(lf.index, lf.x, lf.y, lf.width, lf.height, lf.confidence, lf.embedding)
        }
        val face2 = bestPair?.second?.let { lf ->
            IndexedFace(lf.index, lf.x, lf.y, lf.width, lf.height, lf.confidence, lf.embedding)
        }
        val detected1 = face1 != null
        val detected2 = face2 != null

        val quality1 = assessQuality(analysis1, face1)
        val quality2 = assessQuality(analysis2, face2)

        val warnings = mutableListOf<String>()
        if (!detected1) warnings.add("Обличчя на фото 1 не виявлено.")
        if (!detected2) warnings.add("Обличчя на фото 2 не виявлено.")
        if (quality1 < 40) warnings.add("Низька якість фото 1 (чіткість/розмір).")
        if (quality2 < 40) warnings.add("Низька якість фото 2 (чіткість/розмір).")
        if (analysis1 != null && analysis1.faces.size > 1) warnings.add("На фото 1 виявлено кілька облич — вибрано найкращу пару для порівняння.")
        if (analysis2 != null && analysis2.faces.size > 1) warnings.add("На фото 2 виявлено кілька облич — вибрано найкращу пару для порівняння.")
        if (analysis1 != null && analysis1.faces.size > 1 && analysis2 != null && analysis2.faces.size > 1) warnings.add("Порівняно всі ${analysis1.faces.size * analysis2.faces.size} можливі пари облич.")

        val similarity = if (detected1 && detected2) {
            val raw = LocalFaceAnalyzer.cosineSimilarity(face1!!.embedding, face2!!.embedding)
            (raw * 100).toInt().coerceIn(0, 100)
        } else 0

        val reliability = when {
            !detected1 || !detected2 -> "Низька — обличчя не виявлено"
            quality1 < 40 || quality2 < 40 -> "Середня — низька якість фото"
            similarity >= 80 -> "Висока"
            similarity >= 60 -> "Середня"
            else -> "Низька"
        }

        val explanation = buildExplanation(similarity, detected1, detected2, quality1, quality2, warnings)

        return FaceComparisonReport(
            similarityPercent = if (detected1 && detected2) similarity else 0,
            faceDetected1 = detected1,
            faceDetected2 = detected2,
            faceCount1 = analysis1?.faces?.size ?: 0,
            faceCount2 = analysis2?.faces?.size ?: 0,
            qualityScore1 = quality1,
            qualityScore2 = quality2,
            reliability = reliability,
            warnings = warnings,
            explanation = explanation
        )
    }

    private fun assessQuality(analysis: LocalFaceAnalysis?, face: IndexedFace?): Int {
        if (analysis == null || face == null) return 0
        var score = 30
        // Face size relative to image
        val faceArea = face.width * face.height
        val imageArea = analysis.imageWidth * analysis.imageHeight
        val ratio = if (imageArea > 0) faceArea / imageArea else 0f
        score += (ratio * 200).toInt().coerceIn(0, 30)
        // Confidence
        score += (face.confidence * 20).toInt().coerceIn(0, 20)
        return score.coerceIn(0, 100)
    }

    private fun buildExplanation(similarity: Int, d1: Boolean, d2: Boolean, q1: Int, q2: Int, warnings: List<String>): String {
        if (!d1 || !d2) {
            return "Не вдалося виявити обличчя на одному або обох фото. Порівняння неможливе."
        }
        val base = "Алгоритмічна схожість облич: $similarity%. "
        val quality = "Якість фото: ${q1}% і ${q2}%. "
        val caveat = "Це алгоритмічна оцінка схожості рис обличчя, а не підтвердження особи. " +
            "Результат може бути неточним при низькій якості фото, незвичному ракурсі, освітленні або прикрасах."
        return base + quality + caveat
    }
}
