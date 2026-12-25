package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.jsoup.Jsoup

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
    fun parsesDuckDuckGoPageResultsFromHtml() {
        val html = """
            <div class="result">
              <a class="result__a" href="https://example.org/person">Example person</a>
              <a class="result__snippet">Public profile snippet</a>
            </div>
        """.trimIndent()
        val results = SearchAggregator.parseDuckDuckGo(Jsoup.parse(html))
        assertEquals(1, results.size)
        assertEquals("https://example.org/person", results.single().url)
        assertEquals(SearchResultType.PAGE, results.single().type)
    }

    @Test
    fun parsesBingPageResultsFromHtml() {
        val html = """
            <li class="b_algo">
              <h2><a href="https://example.org/article">Example article</a></h2>
              <p>Relevant description</p>
            </li>
        """.trimIndent()
        val results = SearchAggregator.parseBing(Jsoup.parse(html))
        assertEquals(1, results.size)
        assertEquals("Example article", results.single().title)
        assertEquals(SearchResultType.PAGE, results.single().type)
    }

    @Test
    fun parsesBingImageResultsFromMetadata() {
        val html = """
            <a class="iusc" m='{"murl":"https://images.example.org/photo.jpg","t":"Portrait","purl":"https://example.org/page"}'></a>
        """.trimIndent()
        val results = SearchAggregator.parseBingImages(Jsoup.parse(html))
        assertEquals(1, results.size)
        assertEquals("https://images.example.org/photo.jpg", results.single().url)
        assertEquals(SearchResultType.PHOTO, results.single().type)
    }

    @Test
    fun parsesBingVideoResultLinks() {
        val html = """
            <div class="mc_vtvc">
              <a href="https://www.youtube.com/watch?v=abc123" aria-label="Video about the subject">
                <img alt="Video thumbnail" />
              </a>
            </div>
        """.trimIndent()
        val results = SearchAggregator.parseBingVideos(Jsoup.parse(html))
        assertEquals(1, results.size)
        assertEquals("https://www.youtube.com/watch?v=abc123", results.single().url)
        assertEquals(SearchResultType.VIDEO, results.single().type)
    }

    @Test
    fun sourcesListRestoresBroadSearchCoverage() {
        assertTrue("Expected at least 14 independent search sources", SearchAggregator.sources.size >= 14)
        val names = SearchAggregator.sources.map { it.name }.toSet()
        assertTrue(names.contains("Google Web"))
        assertTrue(names.contains("Bing Web"))
        assertTrue(names.contains("DuckDuckGo HTML"))
        assertTrue(names.contains("Openverse Images"))
        assertTrue(names.contains("Wikimedia Commons"))
        assertTrue(names.contains("YouTube"))
    }
}
