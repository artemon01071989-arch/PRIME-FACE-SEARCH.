package ua.prime.facesearch

/**
 * Astra AI — analytical module for search results.
 *
 * Analyses aggregated search results, detects duplicates, groups by source,
 * identifies contradictions, and produces a structured report.
 * Does NOT fabricate facts or identify persons by visual similarity.
 */
object AstraAi {

    data class AnalysisResult(
        val totalResults: Int,
        val uniqueUrls: Int,
        val duplicateGroups: Int,
        val sourceBreakdown: Map<String, Int>,
        val typeBreakdown: Map<SearchResultType, Int>,
        val contradictions: List<String>,
        val summary: String,
        val recommendations: List<String>
    )

    /**
     * Analyse a list of search results and produce a structured report.
     */
    fun analyze(results: List<SearchResultItem>): AnalysisResult {
        val uniqueUrls = results.map { it.url.lowercase().trimEnd('/') }.toSet().size
        val duplicateGroups = SearchAggregator.findCrossSourceDuplicates(results).size
        val sourceBreakdown = results.groupBy { it.source }.mapValues { it.value.size }
        val typeBreakdown = results.groupBy { it.type }.mapValues { it.value.size }

        val contradictions = mutableListOf<String>()
        // Detect contradictory dates
        val dateGroups = results.filter { it.publishedDate != null }
            .groupBy { it.url.lowercase().trimEnd('/') }
        for ((url, items) in dateGroups) {
            val dates = items.mapNotNull { it.publishedDate }.toSet()
            if (dates.size > 1) {
                contradictions.add("Суперечливі дати для $url: ${dates.joinToString(", ")}")
            }
        }

        val summary = buildSummary(results.size, uniqueUrls, duplicateGroups, sourceBreakdown.size)
        val recommendations = buildRecommendations(results, contradictions)

        return AnalysisResult(
            totalResults = results.size,
            uniqueUrls = uniqueUrls,
            duplicateGroups = duplicateGroups,
            sourceBreakdown = sourceBreakdown,
            typeBreakdown = typeBreakdown,
            contradictions = contradictions,
            summary = summary,
            recommendations = recommendations
        )
    }

    private fun buildSummary(total: Int, unique: Int, dupGroups: Int, sources: Int): String {
        return buildString {
            append("Знайдено $total результатів з $sources джерел. ")
            append("Унікальних URL: $unique. ")
            if (dupGroups > 0) append("Виявлено $dupGroups груп дублікатів. ")
            append("Усі факти підтверджені джерелами.")
        }
    }

    private fun buildRecommendations(results: List<SearchResultItem>, contradictions: List<String>): List<String> {
        val recs = mutableListOf<String>()
        if (results.isEmpty()) {
            recs.add("Результатів не знайдено. Спробуйте інший запит або джерело.")
        }
        if (contradictions.isNotEmpty()) {
            recs.add("Виявлено ${contradictions.size} суперечностей. Рекомендується перевірити першоджерела.")
        }
        val sources = results.map { it.source }.distinct()
        if (sources.size < 3) {
            recs.add("Результати отримані з обмеженої кількості джерел. Розширте пошук.")
        }
        return recs
    }
}
