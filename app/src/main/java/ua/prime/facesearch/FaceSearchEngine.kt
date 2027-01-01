package ua.prime.facesearch

/**
 * Result of a single-face search against the local library.
 */
data class IndexedFaceSearchHit(
    val photo: IndexedPhoto,
    val face: IndexedFace,
    val similarity: Double
)

/**
 * Pure, testable search logic over [PhotoLibrary].
 *
 * All heavy I/O (decoding, RetinaFace, ArcFace) happens elsewhere; this object
 * only compares already-computed ArcFace embeddings.
 */
object FaceSearchEngine {

    /**
     * Search the library for faces similar to [queryEmbedding].
     *
     * @param threshold  minimum cosine similarity (0..1) to include a hit.
     * @param topK       maximum number of hits to return (0 = unlimited).
     */
    fun search(
        library: PhotoLibrary,
        queryEmbedding: FloatArray,
        threshold: Double = 0.5,
        topK: Int = 0,
        expectedModelSha256: String = FaceModelManager.getArcFaceSha256()
    ): List<IndexedFaceSearchHit> {
        require(threshold in 0.0..1.0) { "Поріг має бути в діапазоні [0, 1]." }
        val hits = mutableListOf<IndexedFaceSearchHit>()
        for (photo in library.indexedPhotos()) {
            for (face in photo.faces) {
                // Never compare vectors produced by a different ONNX model file.
                if (face.modelSha256 != expectedModelSha256) continue
                if (face.embedding.size != queryEmbedding.size) continue
                val sim = LocalFaceAnalyzer.cosineSimilarity(queryEmbedding, face.embedding)
                if (sim >= threshold) {
                    hits.add(IndexedFaceSearchHit(photo, face, sim))
                }
            }
        }
        hits.sortByDescending { it.similarity }
        return if (topK > 0) hits.take(topK) else hits
    }

    /**
     * Rank every compatible face in the user's local photo library without
     * treating a provisional threshold as a calibrated identity decision.
     */
    fun rank(
        library: PhotoLibrary,
        queryEmbedding: FloatArray,
        topK: Int = 0,
        expectedModelSha256: String = FaceModelManager.getArcFaceSha256()
    ): List<IndexedFaceSearchHit> {
        require(queryEmbedding.isNotEmpty()) { "Еталонний вектор порожній." }
        require(topK >= 0) { "Top-K не може бути від'ємним." }
        val ranked = mutableListOf<IndexedFaceSearchHit>()
        for (photo in library.indexedPhotos()) {
            for (face in photo.faces) {
                if (face.modelSha256 != expectedModelSha256) continue
                if (face.embedding.size != queryEmbedding.size) continue
                val similarity = LocalFaceAnalyzer.cosineSimilarity(queryEmbedding, face.embedding)
                if (similarity.isFinite()) {
                    ranked += IndexedFaceSearchHit(photo, face, similarity)
                }
            }
        }
        ranked.sortByDescending { it.similarity }
        return if (topK > 0) ranked.take(topK) else ranked
    }

    /**
     * Rank the closest compatible local-library faces for all reference faces.
     * Results below the UI's provisional cutoff remain visible as candidates,
     * not as confirmed matches.
     */
    fun rankAll(
        library: PhotoLibrary,
        queryEmbeddings: List<FloatArray>,
        topK: Int = 100,
        expectedModelSha256: String = FaceModelManager.getArcFaceSha256()
    ): List<IndexedFaceSearchHit> {
        require(queryEmbeddings.isNotEmpty()) { "На еталонному фото не знайдено облич." }
        require(topK in 1..500) { "Top-K має бути в діапазоні від 1 до 500." }
        return queryEmbeddings
            .flatMap { rank(library, it, topK = 0, expectedModelSha256 = expectedModelSha256) }
            .groupBy { it.photo.uri to it.face.faceIndex }
            .values
            .mapNotNull { matches -> matches.maxByOrNull { it.similarity } }
            .sortedByDescending { it.similarity }
            .take(topK)
    }

    /**
     * Search using every detected face in the reference image.
     * A library face is returned only once, even when multiple reference faces
     * produce a qualifying match.
     */
    fun searchAll(
        library: PhotoLibrary,
        queryEmbeddings: List<FloatArray>,
        threshold: Double = 0.5,
        topK: Int = 100,
        expectedModelSha256: String = FaceModelManager.getArcFaceSha256()
    ): List<IndexedFaceSearchHit> {
        require(queryEmbeddings.isNotEmpty()) { "На еталонному фото не знайдено облич." }
        require(topK in 1..500) { "Top-K має бути в діапазоні від 1 до 500." }
        return queryEmbeddings
            .flatMap { search(library, it, threshold, topK = 0, expectedModelSha256 = expectedModelSha256) }
            .groupBy { it.photo.uri to it.face.faceIndex }
            .values
            .mapNotNull { matches -> matches.maxByOrNull { it.similarity } }
            .sortedByDescending { it.similarity }
            .take(topK)
    }

    /**
     * Group hits by photo so the UI can show "N matches in this photo".
     */
    fun groupByPhoto(hits: List<IndexedFaceSearchHit>): Map<IndexedPhoto, List<IndexedFaceSearchHit>> =
        hits.groupBy { it.photo }

    /**
     * Detect near-duplicate photos: photos that share at least one face with
     * similarity >= [duplicateThreshold].
     */
    fun findDuplicates(
        library: PhotoLibrary,
        duplicateThreshold: Double = 0.95,
        expectedModelSha256: String = FaceModelManager.getArcFaceSha256()
    ): List<Pair<IndexedPhoto, IndexedPhoto>> {
        val indexed = library.indexedPhotos()
        val pairs = mutableListOf<Pair<IndexedPhoto, IndexedPhoto>>()
        for (i in indexed.indices) {
            for (j in i + 1 until indexed.size) {
                val a = indexed[i]
                val b = indexed[j]
                var isDup = false
                for (fa in a.faces) {
                    for (fb in b.faces) {
                        if (fa.modelSha256 != expectedModelSha256 ||
                            fb.modelSha256 != expectedModelSha256) continue
                        if (fa.embedding.size != fb.embedding.size) continue
                        if (LocalFaceAnalyzer.cosineSimilarity(fa.embedding, fb.embedding) >= duplicateThreshold) {
                            isDup = true
                            break
                        }
                    }
                    if (isDup) break
                }
                if (isDup) pairs.add(a to b)
            }
        }
        return pairs
    }

    /**
     * Summary statistics for the library.
     */
    data class LibraryStats(
        val photoCount: Int,
        val indexedCount: Int,
        val faceCount: Int
    )

    fun stats(library: PhotoLibrary): LibraryStats {
        val photos = library.photos
        return LibraryStats(
            photoCount = photos.size,
            indexedCount = library.indexedPhotos().size,
            faceCount = photos.sumOf { it.faceCount }
        )
    }
}
