package ua.prime.facesearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHistoryTest {

    @Test
    fun addAndRetrieve() {
        val history = SearchHistory()
        val entry = SearchHistoryEntry("1", "test", "unified", listOf("Google"), 5, "completed", System.currentTimeMillis())
        history.add(entry)
        assertEquals(1, history.count())
        assertEquals(entry, history.findById("1"))
    }

    @Test
    fun removeEntry() {
        val history = SearchHistory()
        history.add(SearchHistoryEntry("1", "test", "unified", listOf("Google"), 5, "completed", System.currentTimeMillis()))
        assertTrue(history.remove("1"))
        assertEquals(0, history.count())
    }

    @Test
    fun clearHistory() {
        val history = SearchHistory()
        history.add(SearchHistoryEntry("1", "test", "unified", listOf("Google"), 5, "completed", System.currentTimeMillis()))
        history.clear()
        assertEquals(0, history.count())
    }

    @Test
    fun newestFirst() {
        val history = SearchHistory()
        history.add(SearchHistoryEntry("1", "first", "unified", listOf("Google"), 1, "completed", 1000))
        history.add(SearchHistoryEntry("2", "second", "unified", listOf("Google"), 2, "completed", 2000))
        assertEquals("second", history.entries.first().query)
    }
}
