package ua.prime.facesearch

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A single search history entry.
 */
data class SearchHistoryEntry(
    val id: String,
    val query: String,
    val searchType: String,
    val sourcesUsed: List<String>,
    val resultCount: Int,
    val status: String,
    val timestampMillis: Long,
    val resultUrls: List<String> = emptyList()
) {
    val formattedDate: String
        get() = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(timestampMillis))
}

/**
 * In-memory search history with add/remove/clear.
 */
class SearchHistory {
    private val _entries = mutableListOf<SearchHistoryEntry>()
    val entries: List<SearchHistoryEntry> get() = _entries.toList()

    fun add(entry: SearchHistoryEntry) {
        _entries.add(0, entry)
    }

    fun remove(id: String): Boolean = _entries.removeAll { it.id == id }

    fun clear() = _entries.clear()

    fun findById(id: String): SearchHistoryEntry? = _entries.firstOrNull { it.id == id }

    fun count(): Int = _entries.size
}
