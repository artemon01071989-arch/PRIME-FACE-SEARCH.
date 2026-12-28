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
    fun parsesDuckDuckGoWrappedResultLinks() {
        val html = """
            <div class="result">
              <a class="result__a" href="https://duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fperson">Example person</a>
            </div>
        """.trimIndent()
        val results = SearchAggregator.parseDuckDuckGo(
            Jsoup.parse(html, "https://html.duckduckgo.com/html/")
        )
        assertEquals(1, results.size)
        assertEquals("https://example.org/person", results.single().url)
    }

    @Test
    fun parsesRelativeDuckDuckGoWrappedResultLinks() {
        val html = """
            <div class="result">
              <a class="result__a" href="/l/?uddg=https%3A%2F%2Fexample.org%2Fprofile">Example profile</a>
            </div>
        """.trimIndent()
        val results = SearchAggregator.parseDuckDuckGo(
            Jsoup.parse(html, "https://html.duckduckgo.com/html/")
        )
        assertEquals(1, results.size)
        assertEquals("https://example.org/profile", results.single().url)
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
    fun sourcesListContainsWebAndPublicSocialSearchScopes() {
        assertEquals(20, SearchAggregator.sources.size)
        assertTrue(SearchAggregator.sources.any { it.name == "DuckDuckGo" })
        assertTrue(SearchAggregator.sources.any { it.name == "Bing Images" })
        assertTrue(SearchAggregator.sources.any { it.name == "Reddit · DuckDuckGo" && it.siteDomain == "reddit.com" })
        assertTrue(SearchAggregator.sources.any { it.name == "Telegram public pages · Bing" && it.siteDomain == "t.me" })
        assertTrue(SearchAggregator.sources.any { it.name == "Viber public pages · DuckDuckGo" && it.siteDomain == "viber.com" })
        assertTrue(SearchAggregator.sources.all { it.parser == "DuckDuckGo" || it.parser == "Bing" || it.parser == "Bing Images" || it.parser == "Bing Videos" })
    }

    @Test
    fun detectsCaptchaChallengeInsteadOfReportingNoResults() {
        val document = Jsoup.parse("<html><head><title>CAPTCHA</title></head><body>Verify you are human</body></html>")
        assertTrue(SearchAggregator.challengeMessage(document)?.contains("CAPTCHA") == true)
    }

    @Test
    fun detectsSearchEngineRateProtection() {
        val document = Jsoup.parse("<html><body>We detected unusual traffic from your network</body></html>")
        assertTrue(SearchAggregator.challengeMessage(document)?.contains("обмежив") == true)
    }

    @Test
    fun ordinaryEmptyPageIsNotMisclassifiedAsCaptcha() {
        val document = Jsoup.parse("<html><head><title>Search</title></head><body>No results found</body></html>")
        assertEquals(null, SearchAggregator.challengeMessage(document))
    }

    @Test
    fun socialSearchUsesPublicSiteRestrictedQuery() {
        val source = SearchAggregator.sources.first { it.name == "Reddit · Bing" }
        val url = SearchAggregator.buildUrl(source, "site:${source.siteDomain} public profile")
        assertTrue(url.contains("site%3Areddit.com"))
    }
    @Test
    fun socialDomainFilterAcceptsOnlyExactDomainAndSubdomains() {
        assertTrue(SearchAggregator.isFromDomain("https://reddit.com/r/example", "reddit.com"))
        assertTrue(SearchAggregator.isFromDomain("https://old.reddit.com/r/example", "reddit.com"))
        assertTrue(!SearchAggregator.isFromDomain("https://notreddit.com/r/example", "reddit.com"))
        assertTrue(!SearchAggregator.isFromDomain("https://example.org/", "reddit.com"))
        assertTrue(!SearchAggregator.isFromDomain("not a url", "reddit.com"))
    }


    @Test
    fun parsesYahooImagesOriginalAndSourcePageUrlsFromPublicHtml() {
        val html = """
            <a href="https://images.search.yahoo.com/images/view?imgurl=https%3A%2F%2Fimages.example.org%2Fportrait.jpg&imgrefurl=https%3A%2F%2Fexample.org%2Fprofile">
              <img alt="Yahoo public portrait" />
            </a>
        """.trimIndent()
        val results = SearchAggregator.parseYahooImages(
            Jsoup.parse(html, "https://images.search.yahoo.com/search/images")
        )
        assertEquals(1, results.size)
        assertEquals("https://images.example.org/portrait.jpg", results.single().url)
        assertEquals("Yahoo public portrait", results.single().title)
        assertEquals("https://example.org/profile", results.single().snippet)
        assertEquals(SearchResultType.PHOTO, results.single().type)
    }

    @Test
    fun parsesGoogleImagesResultsFromPublicHtml() {
        val html = """
            <a href="/imgres?imgurl=https%3A%2F%2Fimages.example.org%2Fportrait.jpg&imgrefurl=https%3A%2F%2Fexample.org%2Fprofile">
              <img alt="Public portrait" />
            </a>
        """.trimIndent()
        val results = SearchAggregator.parseGoogleImages(
            Jsoup.parse(html, "https://www.google.com/search?tbm=isch")
        )
        assertEquals(1, results.size)
        assertEquals("https://images.example.org/portrait.jpg", results.single().url)
        assertEquals("Public portrait", results.single().title)
        assertEquals("https://example.org/profile", results.single().snippet)
        assertEquals(SearchResultType.PHOTO, results.single().type)
    }

    @Test
    fun parsesTermSearchImageResultsAndKeepsSourcePage() {
        val json = """
            {
              "results": [
                {
                  "title": "Public image result",
                  "url": "https://example.org/person",
                  "thumbnail_src": "https://cdn.example.org/photo.webp",
                  "engine": "searxng"
                }
              ]
            }
        """.trimIndent()
        val results = SearchAggregator.parseTermSearch(json)
        assertEquals(1, results.size)
        assertEquals("https://cdn.example.org/photo.webp", results.single().url)
        assertEquals("https://example.org/person", results.single().snippet)
        assertEquals(SearchResultType.PHOTO, results.single().type)
    }

    @Test
    fun termSearchParserRejectsNonHttpsAndPageOnlyResults() {
        val json = """
            {
              "results": [
                {"title":"Insecure thumbnail","url":"https://example.org/page","thumbnail_src":"http://cdn.example.org/photo.jpg"},
                {"title":"Page without image","url":"https://example.org/profile"}
              ]
            }
        """.trimIndent()
        assertTrue(SearchAggregator.parseTermSearch(json).isEmpty())
    }

}
