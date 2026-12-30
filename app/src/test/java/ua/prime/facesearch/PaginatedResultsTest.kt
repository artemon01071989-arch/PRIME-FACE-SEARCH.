package ua.prime.facesearch

import org.junit.Assert.*
import org.junit.Test

class PaginatedResultsTest {

    private fun photo(i: Int) = SearchResultItem("https://p.com/$i", "P$i", "Google", SearchResultType.PHOTO)
    private fun video(i: Int) = SearchResultItem("https://v.com/$i", "V$i", "Google", SearchResultType.VIDEO)

    @Test
    fun firstPageHas100PhotosAnd50Videos() {
        val photos = (1..150).map { photo(it) }
        val videos = (1..75).map { video(it) }
        val paginator = ResultPaginator(photos, videos)
        val page = paginator.loadNextPage()
        assertEquals(100, page.photos.size)
        assertEquals(50, page.videos.size)
        assertTrue(page.hasMore)
    }

    @Test
    fun loadNextPageAddsMore() {
        val photos = (1..150).map { photo(it) }
        val videos = (1..75).map { video(it) }
        val paginator = ResultPaginator(photos, videos)
        paginator.loadNextPage() // page 1
        val page2 = paginator.loadNextPage() // page 2
        assertEquals(150, page2.photos.size)
        assertEquals(75, page2.videos.size)
    }

    @Test
    fun noDuplicatesAcrossPages() {
        val photos = (1..50).map { photo(it) }
        val videos = (1..25).map { video(it) }
        val paginator = ResultPaginator(photos, videos)
        val page1 = paginator.loadNextPage()
        val page2 = paginator.loadNextPage()
        val allUrls = page2.photos.map { it.url } + page2.videos.map { it.url }
        assertEquals(allUrls.size, allUrls.toSet().size)
    }

    @Test
    fun hasMoreFalseWhenExhausted() {
        val photos = (1..15).map { photo(it) }
        val videos = (1..5).map { video(it) }
        val paginator = ResultPaginator(photos, videos)
        val page = paginator.loadNextPage()
        assertFalse(page.hasMore)
        assertEquals(15, page.photos.size)
        assertEquals(5, page.videos.size)
    }

    @Test
    fun totalsAreCorrect() {
        val photos = (1..50).map { photo(it) }
        val videos = (1..25).map { video(it) }
        val paginator = ResultPaginator(photos, videos)
        val page = paginator.loadNextPage()
        assertEquals(50, page.totalPhotos)
        assertEquals(25, page.totalVideos)
    }

    @Test
    fun resetRestartsPagination() {
        val photos = (1..150).map { photo(it) }
        val videos = (1..75).map { video(it) }
        val paginator = ResultPaginator(photos, videos)
        paginator.loadNextPage()
        paginator.loadNextPage()
        paginator.reset()
        val page = paginator.loadNextPage()
        assertEquals(100, page.photos.size)
        assertEquals(50, page.videos.size)
    }
}
