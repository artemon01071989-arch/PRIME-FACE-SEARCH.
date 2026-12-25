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
        val faces1 = analysis1?.faces.orEmpty()
        val faces2 = analysis2?.faces.orEmpty()
        val detected1 = faces1.isNotEmpty()
        val detected2 = faces2.isNotEmpty()

        // Use the same best-match-across-all-faces rule as the live comparison screen.
        val bestPair = if (detected1 && detected2) {
            faces1.flatMap { first ->
                faces2.map { second ->
                    Triple(first, second, LocalFaceAnalyzer.cosineSimilarity(first.embedding, second.embedding))
                }
            }.maxByOrNull { it.third }
        } else null
        val face1 = bestPair?.first ?: faces1.firstOrNull()
        val face2 = bestPair?.second ?: faces2.firstOrNull()

        val quality1 = assessQuality(analysis1, face1?.let { IndexedFace(it.index, it.x, it.y, it.width, it.height, it.confidence, it.embedding) })
        val quality2 = assessQuality(analysis2, face2?.let { IndexedFace(it.index, it.x, it.y, it.width, it.height, it.confidence, it.embedding) })

        val warnings = mutableListOf<String>()
        if (!detected1) warnings.add("Обличчя на фото 1 не виявлено.")
        if (!detected2) warnings.add("Обличчя на фото 2 не виявлено.")
        if (quality1 < 40) warnings.add("Низька якість фото 1 (чіткість/розмір).")
        if (quality2 < 40) warnings.add("Низька якість фото 2 (чіткість/розмір).")
        if (faces1.size > 1) warnings.add("На фото 1 кілька облич — перевірено всі пари.")
        if (faces2.size > 1) warnings.add("На фото 2 кілька облич — перевірено всі пари.")

        val similarity = ((bestPair?.third ?: 0.0) * 100).toInt().coerceIn(0, 100)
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
            faceCount1 = faces1.size,
            faceCount2 = faces2.size,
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
