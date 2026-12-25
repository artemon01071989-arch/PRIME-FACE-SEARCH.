package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAggregatorTest {

    @Test
    fun deduplicateRemovesDuplicateUrls() {
        val items = listOf(
            SearchResultItem("https://example.com/a", "A", "Google", SearchResultType.PAGE),
            SearchResultItem("https://example.com/a/", "A dup", "Bing", SearchResultType.PAGE),
            SearchResultItem("https://example.com/b", "B", "Google", SearchResultType.PAGE)
        )
        val (unique, removed) = SearchAggregator.deduplicate(items)
        assertEquals(2, unique.size)
        assertEquals(1, removed)
    }

    @Test
    fun deduplicateKeepsDistinctUrls() {
        val items = listOf(
            SearchResultItem("https://example.com/a", "A", "Google", SearchResultType.PAGE),
            SearchResultItem("https://example.com/b", "B", "Bing", SearchResultType.PAGE)
        )
        val (unique, removed) = SearchAggregator.deduplicate(items)
        assertEquals(2, unique.size)
        assertEquals(0, removed)
    }

    @Test
    fun buildUrlEncodesQuery() {
        val source = SearchAggregator.SearchSource("Google", "https://www.google.com/search?q={query}")
        val url = SearchAggregator.buildUrl(source, "test query")
        assertTrue(url.contains("test"))
    }

    @Test
    fun groupByTypeGroupsCorrectly() {
        val items = listOf(
            SearchResultItem("https://a.com", "A", "Google", SearchResultType.PHOTO),
            SearchResultItem("https://b.com", "B", "Google", SearchResultType.VIDEO),
            SearchResultItem("https://c.com", "C", "Google", SearchResultType.PHOTO)
        )
        val grouped = SearchAggregator.groupByType(items)
        assertEquals(2, grouped[SearchResultType.PHOTO]?.size)
        assertEquals(1, grouped[SearchResultType.VIDEO]?.size)
    }

    @Test
    fun findCrossSourceDuplicatesDetectsSharedUrls() {
        val items = listOf(
            SearchResultItem("https://example.com/a", "A", "Google", SearchResultType.PAGE),
            SearchResultItem("https://example.com/a", "A", "Bing", SearchResultType.PAGE)
        )
        val dups = SearchAggregator.findCrossSourceDuplicates(items)
        assertEquals(1, dups.size)
    }

    @Test
    fun sourcesListContainsOnlyImplementedParsers() {
        assertEquals(4, SearchAggregator.sources.size)
        assertEquals(
            setOf("DuckDuckGo", "Bing", "Bing Images", "Bing Videos"),
            SearchAggregator.sources.map { it.name }.toSet()
        )
    }
}
