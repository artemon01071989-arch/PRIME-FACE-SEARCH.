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
                  "thumbnail": "https://images.example.com/portrait.jpg"
                }
              ]
            }
        """.trimIndent()

        val results = SerpApiClient.parseLensResponse(json)

        assertEquals(1, results.size)
        assertEquals("https://images.example.com/portrait.jpg", results[0].url)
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
}
