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
    fun sourcesListCoversWebImagesVideosAndArchive() {
        assertTrue(SearchAggregator.sources.size >= 20)
        assertTrue(SearchAggregator.sources.any { it.type == SearchResultType.PHOTO })
        assertTrue(SearchAggregator.sources.any { it.type == SearchResultType.VIDEO })
        assertTrue(SearchAggregator.sources.any { it.name == "Internet Archive API" })
    }

    @Test
    fun parserExtractsRealExternalResultLinks() {
        val source = SearchAggregator.SearchSource("DuckDuckGo HTML", "https://html.duckduckgo.com/html/?q={query}")
        val document = org.jsoup.Jsoup.parse(
            """<div class="result"><a class="result__a" href="https://example.org/person">Example profile result</a></div>"""
        )
        val results = SearchAggregator.extractResults(document, source, "person")
        assertEquals(1, results.size)
        assertEquals("https://example.org/person", results.first().url)
        assertEquals("Example profile result", results.first().title)
    }
    @Test
    fun parserIgnoresNavigationAndFooterLinksOutsideSearchResultBlocks() {
        val source = SearchAggregator.SearchSource("Google Web", "https://www.google.com/search?q={query}")
        val document = org.jsoup.Jsoup.parse(
            """<nav><a href="https://example.org/privacy">Privacy policy and settings</a></nav>
               <footer><a href="https://example.org/contact">Contact and support information</a></footer>
               <div class="g"><a href="https://example.org/match"><h3>Jane Doe public profile</h3></a></div>"""
        )
        val results = SearchAggregator.extractResults(document, source, "Jane Doe")
        assertEquals(1, results.size)
        assertEquals("https://example.org/match", results.single().url)
    }

    @Test
    fun parserPreservesShortTitlesAndInternetArchiveResults() {
        val source = SearchAggregator.SearchSource(
            "Internet Archive API",
            "https://archive.org/advancedsearch.php"
        )
        val document = org.jsoup.Jsoup.parse(
            """<div class="result"><a class="result__a" href="https://archive.org/details/public-item">A</a></div>
               <div class="result"><a class="result__a" href="https://example.org/untitled"></a></div>"""
        )
        val results = SearchAggregator.extractResults(document, source, "query")
        assertEquals(2, results.size)
        assertTrue(results.any { it.url == "https://archive.org/details/public-item" })
        assertTrue(results.any { it.url == "https://example.org/untitled" && it.title == "untitled" })
    }

    @Test
    fun apiSourcesIncludeAdditionalImageNewsResearchAndArchiveIndexes() {
        assertTrue(SearchAggregator.sources.size >= 31)
        val names = SearchAggregator.sources.map { it.name }.toSet()
        assertTrue(names.contains("Openverse Images"))
        assertTrue(names.contains("Wikimedia Commons"))
        assertTrue(names.contains("Internet Archive API"))
        assertTrue(names.contains("GDELT News"))
        assertTrue(names.contains("Crossref Works"))
    }

    @Test
    fun googleImagesParserExtractsLazyLoadedThumbnailAndLandingPage() {
        val source = SearchAggregator.SearchSource(
            "Google Images",
            "https://www.google.com/search?tbm=isch&q={query}",
            SearchResultType.PHOTO
        )
        val document = org.jsoup.Jsoup.parse(
            """<a href="https://example.org/photo"><img data-src="https://cdn.example.org/thumb.jpg" alt="Portrait"></a>""",
            "https://www.google.com/search?tbm=isch&q=portrait"
        )
        val results = SearchAggregator.extractResults(document, source, "portrait")
        assertEquals(1, results.size)
        assertEquals("https://example.org/photo", results.first().url)
        assertEquals("https://cdn.example.org/thumb.jpg", results.first().thumbnailUrl)
        assertEquals(SearchResultType.PHOTO, results.first().type)
    }

    @Test
    fun duckDuckGoImagesParserCanUseDirectImageWhenNoLandingPageExists() {
        val source = SearchAggregator.SearchSource(
            "DuckDuckGo Images",
            "https://duckduckgo.com/?q={query}&iax=images&ia=images",
            SearchResultType.PHOTO
        )
        val document = org.jsoup.Jsoup.parse(
            """<img src="https://cdn.example.org/image.jpg" alt="Public image">"""
        )
        val results = SearchAggregator.extractResults(document, source, "portrait")
        assertEquals(1, results.size)
        assertEquals("https://cdn.example.org/image.jpg", results.first().url)
        assertEquals("https://cdn.example.org/image.jpg", results.first().thumbnailUrl)
    }

    @Test
    fun imageParserRejectsUnlabeledNavigationAndCommonUiImages() {
        val source = SearchAggregator.SearchSource(
            "Google Images",
            "https://www.google.com/search?tbm=isch&q={query}",
            SearchResultType.PHOTO
        )
        val document = org.jsoup.Jsoup.parse(
            """<header><img src="https://cdn.example.org/logo.png" alt="Logo"></header>
               <nav><img src="https://cdn.example.org/menu.png"></nav>
               <div class="result"><a href="https://example.org/portrait">
                 <img data-src="https://cdn.example.org/jane.jpg" alt="Jane Doe portrait">
               </a></div>""",
            "https://www.google.com/search?tbm=isch&q=Jane"
        )
        val results = SearchAggregator.extractResults(document, source, "Jane")
        assertEquals(1, results.size)
        assertEquals("https://example.org/portrait", results.single().url)
        assertEquals("Jane Doe portrait", results.single().title)
    }

    @Test
    fun openverseParserReturnsRealImageLandingLinks() {
        val source = SearchAggregator.SearchSource("Openverse Images", "https://api.openverse.org/v1/images/?q={query}", SearchResultType.PHOTO)
        val json = """{"results":[{"title":"Portrait","foreign_landing_url":"https://example.org/photo","url":"https://images.example.org/a.jpg","thumbnail":"https://images.example.org/thumb.jpg","creator":"Photographer"}]}"""
        val results = SearchAggregator.extractApiResults(source, json).orEmpty()
        assertEquals(1, results.size)
        assertEquals("https://example.org/photo", results.first().url)
        assertEquals(SearchResultType.PHOTO, results.first().type)
        assertEquals("https://images.example.org/thumb.jpg", results.first().thumbnailUrl)
    }

    @Test
    fun wikimediaParserReturnsCommonsFilePages() {
        val source = SearchAggregator.SearchSource("Wikimedia Commons", "https://commons.wikimedia.org/w/api.php", SearchResultType.PHOTO)
        val json = """{"query":{"pages":{"123":{"title":"File:Portrait.jpg","fullurl":"https://commons.wikimedia.org/wiki/File:Portrait.jpg","imageinfo":[{"thumburl":"https://upload.wikimedia.org/thumb.jpg"}]}}}}"""
        val results = SearchAggregator.extractApiResults(source, json).orEmpty()
        assertEquals(1, results.size)
        assertEquals("https://commons.wikimedia.org/wiki/File:Portrait.jpg", results.first().url)
        assertEquals("https://upload.wikimedia.org/thumb.jpg", results.first().thumbnailUrl)
    }

    @Test
    fun archiveParserMarksMovieRecordsAsVideo() {
        val source = SearchAggregator.SearchSource("Internet Archive API", "https://archive.org/advancedsearch.php")
        val json = """{"response":{"docs":[{"identifier":"sample-movie","title":"Sample movie","mediatype":"movies"}]}}"""
        val results = SearchAggregator.extractApiResults(source, json).orEmpty()
        assertEquals(1, results.size)
        assertEquals("https://archive.org/details/sample-movie", results.first().url)
        assertEquals(SearchResultType.VIDEO, results.first().type)
    }

    @Test
    fun gdeltParserReturnsNewsArticles() {
        val source = SearchAggregator.SearchSource("GDELT News", "https://api.gdeltproject.org/api/v2/doc/doc")
        val json = """{"articles":[{"title":"Example report","url":"https://news.example.org/story","domain":"news.example.org"}]}"""
        val results = SearchAggregator.extractApiResults(source, json).orEmpty()
        assertEquals(1, results.size)
        assertEquals("https://news.example.org/story", results.first().url)
    }

    @Test
    fun crossrefParserReturnsResearchRecords() {
        val source = SearchAggregator.SearchSource("Crossref Works", "https://api.crossref.org/works")
        val json = """{"message":{"items":[{"title":["Research paper"],"URL":"https://doi.org/10.1234/example","publisher":"Example Press"}]}}"""
        val results = SearchAggregator.extractApiResults(source, json).orEmpty()
        assertEquals(1, results.size)
        assertEquals("https://doi.org/10.1234/example", results.first().url)
    }


    @Test
    fun preservesExtractedResultsWhenTitlesDoNotRepeatQueryTerms() {
        val items = listOf(
            SearchResultItem("https://example.org/profile/123", "Public profile", "Bing", SearchResultType.PAGE),
            SearchResultItem("https://example.net/archive/item", "Archived record", "Archive", SearchResultType.PAGE)
        )
        val preserved = SearchAggregator.filterRelevant(items, "Jane Doe")
        assertEquals(2, preserved.size)
    }

    @Test
    fun preservesPartialNameMatchesInsteadOfDiscardingValidSearchResults() {
        val items = listOf(
            SearchResultItem("https://example.org/jane", "Jane's public page", "Bing", SearchResultType.PAGE),
            SearchResultItem("https://example.org/jane-doe", "Jane Doe profile", "Google", SearchResultType.PAGE)
        )
        val preserved = SearchAggregator.filterRelevant(items, "Jane Doe")
        assertEquals(2, preserved.size)
    }
}
