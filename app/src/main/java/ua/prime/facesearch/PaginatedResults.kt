package ua.prime.facesearch

/**
 * Paginated result container for photos and videos.
 * Initial page: up to 100 photos + 50 videos; later pages append the same amounts.
 */
data class PaginatedResult(
    val photos: List<SearchResultItem>,
    val videos: List<SearchResultItem>,
    val totalPhotos: Int,
    val totalVideos: Int,
    val currentPage: Int,
    val hasMore: Boolean
) {
    val displayedPhotoCount: Int get() = photos.size
    val displayedVideoCount: Int get() = videos.size
    val remainingPhotos: Int get() = (totalPhotos - photos.size).coerceAtLeast(0)
    val remainingVideos: Int get() = (totalVideos - videos.size).coerceAtLeast(0)
}

/** Manages pagination state for search results. */
class ResultPaginator(
    private val allPhotos: List<SearchResultItem>,
    private val allVideos: List<SearchResultItem>,
    private val photoPageSize: Int = 100,
    private val videoPageSize: Int = 50
) {
    private var currentPhotoIndex = 0
    private var currentVideoIndex = 0
    private val loadedPhotos = mutableListOf<SearchResultItem>()
    private val loadedVideos = mutableListOf<SearchResultItem>()

    fun loadNextPage(): PaginatedResult {
        val photoEnd = (currentPhotoIndex + photoPageSize).coerceAtMost(allPhotos.size)
        val videoEnd = (currentVideoIndex + videoPageSize).coerceAtMost(allVideos.size)

        loadedPhotos.addAll(allPhotos.subList(currentPhotoIndex, photoEnd))
        loadedVideos.addAll(allVideos.subList(currentVideoIndex, videoEnd))

        currentPhotoIndex = photoEnd
        currentVideoIndex = videoEnd

        val hasMore = currentPhotoIndex < allPhotos.size || currentVideoIndex < allVideos.size

        return PaginatedResult(
            photos = loadedPhotos.toList(),
            videos = loadedVideos.toList(),
            totalPhotos = allPhotos.size,
            totalVideos = allVideos.size,
            currentPage = maxOf(
                (currentPhotoIndex + photoPageSize - 1) / photoPageSize,
                (currentVideoIndex + videoPageSize - 1) / videoPageSize
            ).coerceAtLeast(1),
            hasMore = hasMore
        )
    }

    fun hasMore(): Boolean = currentPhotoIndex < allPhotos.size || currentVideoIndex < allVideos.size

    fun reset() {
        currentPhotoIndex = 0
        currentVideoIndex = 0
        loadedPhotos.clear()
        loadedVideos.clear()
    }

    fun getLoadedPhotos(): List<SearchResultItem> = loadedPhotos.toList()
    fun getLoadedVideos(): List<SearchResultItem> = loadedVideos.toList()
}
