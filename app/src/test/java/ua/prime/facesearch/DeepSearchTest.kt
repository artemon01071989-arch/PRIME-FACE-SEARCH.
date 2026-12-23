package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSearchTest {

    @Test
    fun sourcesListHas11Entries() {
        assertEquals(11, DeepSearch.sources.size)
    }

    @Test
    fun censoredAndShodanRequireApiKey() {
        val censys = DeepSearch.sources.first { it.name == "Censys search" }
        val shodan = DeepSearch.sources.first { it.name == "Shodan search" }
        assertTrue(censys.requiresApiKey)
        assertTrue(shodan.requiresApiKey)
    }

    @Test
    fun directLinkIsNotRequiresApiKey() {
        val direct = DeepSearch.sources.first { it.name == "Direct file links" }
        assertFalse(direct.requiresApiKey)
    }

    @Test
    fun separateArchivedCopiesWorks() {
        val results = listOf(
            DeepSearchResult("https://a.com", "A", "GitHub", DeepSourceType.GITHUB, isArchivedCopy = false),
            DeepSearchResult("https://b.com", "B", "Wayback", DeepSourceType.WAYBACK_MACHINE, isArchivedCopy = true)
        )
        val (archived, live) = DeepSearch.separateArchived(results)
        assertEquals(1, archived.size)
        assertEquals(1, live.size)
    }

    @Test
    fun deduplicateRemovesDuplicateUrls() {
        val results = listOf(
            DeepSearchResult("https://a.com", "A", "GitHub", DeepSourceType.GITHUB),
            DeepSearchResult("https://a.com/", "A2", "Wayback", DeepSourceType.WAYBACK_MACHINE),
            DeepSearchResult("https://b.com", "B", "GitHub", DeepSourceType.GITHUB)
        )
        val (unique, removed) = DeepSearch.deduplicate(results)
        assertEquals(2, unique.size)
        assertEquals(1, removed)
    }

    @Test
    fun filterByExtensionWorks() {
        val results = listOf(
            DeepSearchResult("https://a.com/file.pdf", "PDF", "GitHub", DeepSourceType.GITHUB, fileType = "PDF"),
            DeepSearchResult("https://b.com/photo.jpg", "JPG", "GitHub", DeepSourceType.GITHUB, fileType = "JPG")
        )
        assertEquals(1, DeepSearch.filterByExtension(results, "PDF").size)
        assertEquals(1, DeepSearch.filterByExtension(results, "JPG").size)
    }
}
