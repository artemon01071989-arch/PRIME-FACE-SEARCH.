package ua.prime.facesearch

/**
 * A structured comparison report.
 *
 * similarityPercent is retained for storage/UI compatibility, but represents
 * raw cosine similarity scaled to 0..100; it is NOT a probability or identity confidence.
 * When either image contains multiple faces, the report fails closed because no
 * explicit face-selection UI is available in this comparison flow.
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

object FaceComparisonReportBuilder {

    fun build(analysis1: LocalFaceAnalysis?, analysis2: LocalFaceAnalysis?): FaceComparisonReport {
        val count1 = analysis1?.faces?.size ?: 0
        val count2 = analysis2?.faces?.size ?: 0
        val face1 = analysis1?.faces?.singleOrNull()?.let { lf ->
            IndexedFace(lf.index, lf.x, lf.y, lf.width, lf.height, lf.confidence, lf.embedding)
        }
        val face2 = analysis2?.faces?.singleOrNull()?.let { lf ->
            IndexedFace(lf.index, lf.x, lf.y, lf.width, lf.height, lf.confidence, lf.embedding)
        }
        val detected1 = count1 > 0
        val detected2 = count2 > 0
        val ambiguous = count1 > 1 || count2 > 1

        val quality1 = assessQuality(analysis1, face1)
        val quality2 = assessQuality(analysis2, face2)
        val warnings = mutableListOf<String>()
        if (!detected1) warnings.add("Обличчя на фото 1 не виявлено.")
        if (!detected2) warnings.add("Обличчя на фото 2 не виявлено.")
        if (count1 > 1) warnings.add("На фото 1 виявлено кілька облич. Порівняння зупинено: потрібно явно вибрати одне обличчя.")
        if (count2 > 1) warnings.add("На фото 2 виявлено кілька облич. Порівняння зупинено: потрібно явно вибрати одне обличчя.")
        if (face1 != null && quality1 < 40) warnings.add("Низька якість фото 1 (чіткість/розмір).")
        if (face2 != null && quality2 < 40) warnings.add("Низька якість фото 2 (чіткість/розмір).")

        val rawCosine = if (face1 != null && face2 != null && !ambiguous) {
            LocalFaceAnalyzer.cosineSimilarity(face1.embedding, face2.embedding)
                .takeIf { it.isFinite() }
        } else null
        val score = rawCosine?.let { (it * 100).toInt().coerceIn(0, 100) } ?: 0

        val reliability = when {
            !detected1 || !detected2 -> "Невизначено — обличчя не виявлено"
            ambiguous -> "Невизначено — потрібно вибрати обличчя"
            quality1 < 40 || quality2 < 40 -> "Низька надійність — низька якість фото"
            else -> "Косинусний бал обчислено; це не підтвердження особи"
        }
        val explanation = when {
            !detected1 || !detected2 ->
                "Не вдалося виявити обличчя на одному або обох фото. Порівняння неможливе."
            ambiguous ->
                "На одному або обох фото є кілька облич. Автоматичний вибір першого обличчя вимкнено, щоб не порівнювати не ту людину."
            rawCosine == null ->
                "Не вдалося отримати коректний косинусний бал. Перевірте вектори обличчя та повторіть аналіз."
            else ->
                "Косинусний бал: $score/100. Це сирий математичний показник подібності векторів, а не відсоток імовірності та не підтвердження особи. Якість фото: $quality1/100 і $quality2/100."
        }

        return FaceComparisonReport(
            similarityPercent = score,
            faceDetected1 = detected1,
            faceDetected2 = detected2,
            faceCount1 = count1,
            faceCount2 = count2,
            qualityScore1 = quality1,
            qualityScore2 = quality2,
            reliability = reliability,
            warnings = warnings,
            explanation = explanation
        )
    }

    private fun assessQuality(analysis: LocalFaceAnalysis?, face: IndexedFace?): Int {
        if (analysis == null || face == null) return 0
        val faceArea = face.width * face.height
        val imageArea = analysis.imageWidth * analysis.imageHeight
        val ratio = if (imageArea > 0) faceArea / imageArea else 0f
        var score = 30
        score += (ratio * 200).toInt().coerceIn(0, 30)
        score += (face.confidence * 20).toInt().coerceIn(0, 20)
        return score.coerceIn(0, 100)
    }
}
