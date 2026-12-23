package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AstraAiTest {

    @Test
    fun analyzeEmptyResults() {
        val result = AstraAi.analyze(emptyList())
        assertEquals(0, result.totalResults)
        assertEquals(0, result.uniqueUrls)
        assertTrue(result.recommendations.isNotEmpty())
    }

    @Test
    fun analyzeDetectsDuplicates() {
        val items = listOf(
            SearchResultItem("https://example.com/a", "A", "Google", SearchResultType.PAGE),
            SearchResultItem("https://example.com/a", "A2", "Bing", SearchResultType.PAGE)
        )
        val result = AstraAi.analyze(items)
        assertEquals(2, result.totalResults)
        assertEquals(1, result.uniqueUrls)
        assertEquals(1, result.duplicateGroups)
    }

    @Test
    fun analyzeCountsSources() {
        val items = listOf(
            SearchResultItem("https://a.com", "A", "Google", SearchResultType.PAGE),
            SearchResultItem("https://b.com", "B", "Bing", SearchResultType.PAGE),
            SearchResultItem("https://c.com", "C", "Google", SearchResultType.PAGE)
        )
        val result = AstraAi.analyze(items)
        assertEquals(2, result.sourceBreakdown.size)
        assertEquals(2, result.sourceBreakdown["Google"])
        assertEquals(1, result.sourceBreakdown["Bing"])
    }

    @Test
    fun analyzeDetectsContradictoryDates() {
        val items = listOf(
            SearchResultItem("https://example.com/a", "A", "Google", SearchResultType.PAGE, publishedDate = "2023-01-01"),
            SearchResultItem("https://example.com/a", "A2", "Bing", SearchResultType.PAGE, publishedDate = "2024-06-15")
        )
        val result = AstraAi.analyze(items)
        assertTrue(result.contradictions.isNotEmpty())
    }

    @Test
    fun summaryIsNotEmpty() {
        val items = listOf(SearchResultItem("https://a.com", "A", "Google", SearchResultType.PAGE))
        val result = AstraAi.analyze(items)
        assertTrue(result.summary.isNotBlank())
    }
}
