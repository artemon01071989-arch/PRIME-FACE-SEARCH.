package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SerpApiClientTest {
    @Test
    fun parsesGoogleLensVisualMatchesIntoPhotoResults() {
        val json = """
            {
              "search_metadata": {"status": "Success"},
              "visual_matches": [
                {
                  "title": "Example portrait",
                  "source": "Example site",
                  "link": "https://example.com/person",
                  "thumbnail": "https://images.example.com/portrait-small.jpg",
                  "original": "https://images.example.com/portrait-full.jpg"
                }
              ]
            }
        """.trimIndent()

        val results = SerpApiClient.parseLensResponse(json)

        assertEquals(1, results.size)
        assertEquals("https://images.example.com/portrait-full.jpg", results[0].url)
        assertEquals("https://example.com/person", results[0].snippet)
        assertEquals(SearchResultType.PHOTO, results[0].type)
        assertTrue(results[0].title.contains("Example portrait"))
    }

    @Test
    fun keepsSourcePageWhenThumbnailIsUnavailable() {
        val json = """
            {
              "search_metadata": {"status": "Success"},
              "visual_matches": [
                {
                  "title": "Page only",
                  "source": "Example site",
                  "link": "https://example.com/page",
                  "thumbnail": ""
                }
              ]
            }
        """.trimIndent()

        val results = SerpApiClient.parseLensResponse(json)

        assertEquals(1, results.size)
        assertEquals("https://example.com/page", results[0].url)
        assertEquals(SearchResultType.PAGE, results[0].type)
    }

    @Test
    fun reportsApiErrorInsteadOfReturningEmptyResults() {
        val json = """{"search_metadata":{"status":"Error"},"error":"Invalid API key"}"""
        val error = runCatching { SerpApiClient.parseLensResponse(json) }.exceptionOrNull()
        assertTrue(error?.message?.contains("Invalid API key") == true)
    }
    @Test
    fun parsesExactMatchesWhenRequested() {
        val json = """
            {
              "search_metadata": {"status": "Success"},
              "exact_matches": [
                {
                  "title": "Exact portrait",
                  "source": "Exact source",
                  "link": "https://exact.example.com/person",
                  "thumbnail": "https://images.exact.example.com/portrait.jpg"
                }
              ]
            }
        """.trimIndent()

        val results = SerpApiClient.parseLensResponse(json, "exact_matches")

        assertEquals(1, results.size)
        assertEquals("https://images.exact.example.com/portrait.jpg", results[0].url)
        assertTrue(results[0].source.contains("exact_matches"))
    }

    @Test
    fun doesNotTruncateLensResponseAtOneHundredItems() {
        val entries = (1..125).joinToString(",") { index ->
            """{"title":"Portrait $index","link":"https://example.com/$index","thumbnail":"https://images.example.com/$index.jpg"}"""
        }
        val json = """{"search_metadata":{"status":"Success"},"visual_matches":[$entries]}"""

        val results = SerpApiClient.parseLensResponse(json)

        assertEquals(125, results.size)
    }

    @Test
    fun fallsBackToThumbnailWhenOriginalIsNotHttps() {
        val json = """
            {
              "search_metadata": {"status": "Success"},
              "visual_matches": [
                {
                  "title": "Fallback portrait",
                  "source": "Example site",
                  "link": "https://example.com/person",
                  "thumbnail": "https://images.example.com/portrait-small.jpg",
                  "original": "http://images.example.com/portrait-full.jpg"
                }
              ]
            }
        """.trimIndent()

        val results = SerpApiClient.parseLensResponse(json)

        assertEquals(1, results.size)
        assertEquals("https://images.example.com/portrait-small.jpg", results[0].url)
    }

}
