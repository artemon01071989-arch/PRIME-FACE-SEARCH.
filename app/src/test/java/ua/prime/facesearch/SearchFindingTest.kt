package ua.prime.facesearch

import org.junit.Assert.assertTrue
import org.junit.Test

class SearchFindingTest {
    @Test
    fun reportContainsOriginalSourceAndDescription() {
        val finding = SearchFinding(
            title = "Example page",
            sourceUrl = "https://example.org/article",
            description = "Public metadata description",
            collectedAtMillis = 1_700_000_000_000L
        )
        val report = finding.toReportLine()
        assertTrue(report.contains("Example page"))
        assertTrue(report.contains("https://example.org/article"))
        assertTrue(report.contains("Public metadata description"))
        assertTrue(report.contains("Публічна вебсторінка"))
    }
}
