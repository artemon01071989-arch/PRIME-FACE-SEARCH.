# PRIME FACE SEARCH — Independent Technical Review

Base reviewed: `fix/ci-setup` at `07c3c0fcf1bed6b694fed8a07c37e67568a612e8`.

This is a review/implementation guide only. It does not change runtime code or the active development branch.

## Confirmed findings

### P0 — SearchAggregator is not an HTTP search client

In `MainActivity.kt`, the Search action loops through `SearchAggregator.sources`, calls `buildUrl`, and creates synthetic `SearchResultItem` values with a generic title and `SearchResultType.PAGE`. It marks each source completed immediately after constructing the URL.

Consequences:
- no HTTP request is made;
- no page is parsed;
- no photo/video results can be produced by this flow;
- the UI can misleadingly show 14 completed sources despite receiving only generated URLs.

Required correction:
1. Keep URL-template generation separate from source execution.
2. Add a typed source result: success/failure, HTTP status, elapsed time, parsed items, and source attribution.
3. A source may be marked COMPLETED only after a valid response has been received and parsed.
4. Mark unsupported or unconfigured sources as NOT_CONFIGURED / OPEN_LINK, not COMPLETED.
5. Parse only public, permitted content; enforce HTTPS, redirect limits, timeouts, response-size limits, and MIME validation.
6. Deduplicate canonical URLs while preserving all source attributions.
7. Never fabricate result titles, thumbnails, media types, or counts.

### P0 — Face comparison UI state is currently disconnected

`MainActivity.kt` declares state for two selected photos (`photoBitmap`, `photo2Bitmap`), two analyses, and a `FaceComparisonReport`. The reviewed file contains no invocation of `LocalFaceAnalyzer.analyze` and no invocation of `FaceComparisonReportBuilder.build`. Thus the two-photo comparison pipeline is not wired into an executable user flow in this revision.

Required correction:
1. Provide explicit controls to choose reference and comparison photos.
2. Analyze both photos on a background dispatcher; do not run OpenCV inference on the main thread.
3. Disable duplicate submissions while analysis is running and expose progress/error states.
4. Compare all detected face pairs, not only the first face in each image.
5. Present pair count and the selected matching pair clearly; allow the user to inspect which faces were compared.
6. Treat the similarity as an algorithmic score, never as identity probability or proof.
7. Include low-quality/no-face/multiple-face warnings.

### P1 — FaceComparisonReport mislabels cosine similarity as a percentage

`FaceComparisonReportBuilder` currently selects `firstOrNull()` from each image, computes cosine similarity, multiplies it by 100, and stores it in `similarityPercent`. Cosine similarity is not a calibrated probability. Negative values are also clamped to zero, which hides useful information.

Required correction:
- Rename the value to `cosineSimilarity` or `similarityScore`; display the raw score with a clear label.
- If a visual 0–100 scale is retained, label it as a normalized display score and document the transformation. Do not imply probability.
- Keep the model-specific decision threshold separate from display formatting; calibrate it on representative validation data before using categorical labels.
- Compare every detected face pair and rank pairs deterministically.
- Keep quality assessment separate from similarity.
- Add tests for negative scores, zero vectors, mismatched embedding sizes, multiple faces, no faces, and low-quality inputs.

### P1 — Gallery metadata is not persistent and import type is incorrect

`GalleryManager` stores items only in an in-memory mutable list. The copied files persist in app-private storage, but the list is lost after process death/restart. `MainActivity.kt` invokes the gallery picker with `*/*`, then always labels the imported file as PHOTO and supplies a generated JPG name.

Required correction:
1. Persist gallery metadata (Room or a versioned JSON database) and reload it on manager initialization.
2. Determine MIME type and display name from ContentResolver; reject unsupported types.
3. Use separate photo/video types based on MIME, not the picker label.
4. Generate collision-safe internal filenames independent of the user-facing display name.
5. Handle copy failure, partial files, insufficient storage, and cleanup.
6. Ensure share uses a valid content URI via FileProvider, not a raw private filesystem path.
7. Add restart-persistence, duplicate-name, unsupported-MIME, and failed-copy tests.

### P1 — Pagination is connected, but actual search currently yields no photos/videos

`ResultPaginator` is now connected to the Results screen and the initial page is loaded. However, the current Search flow creates only PAGE items from URL templates, then filters for PHOTO and VIDEO. Therefore the photo/video paginator receives empty lists until real media-producing source clients are implemented.

Required correction:
- Keep the paginator; do not replace it.
- Feed it only actual parsed PHOTO/VIDEO results.
- Verify page 1 shows up to 20 photos and 10 videos, with incremental non-duplicating additions.
- Add UI tests for zero results, fewer than one page, multiple pages, and repeated tapping after exhaustion.

## Recommended implementation order

1. Finish the active UI/navigation audit without introducing new search providers.
2. Wire the two-photo local comparison flow and add focused tests.
3. Fix gallery persistence and MIME-aware import.
4. Introduce a source-client interface and honest source statuses.
5. Implement public API clients one by one, beginning with well-documented APIs (e.g. Common Crawl index, Internet Archive/Wayback availability, GitHub REST).
6. Add integration tests with mocked HTTP responses and strict timeouts; do not depend on live external services in unit tests.

## Safety, privacy, and reliability requirements

- Process local photos locally by default.
- Search only material the user owns or is authorized to access.
- Cloud storage integrations must use official OAuth scopes and explicit user consent.
- Do not build face identification against arbitrary people from public internet sources.
- Never represent similarity scores as verified identity.
- Do not log raw face embeddings, source photos, OAuth tokens, or private URLs.
- Add rate limiting, retries with backoff only for safe/idempotent requests, and clear quota/error states.

## Acceptance evidence

For each completed item, provide:
- commit SHA and changed-file list;
- automated test names and results;
- CI run URL;
- APK artifact and SHA-256;
- explicit list of untested device/runtime scenarios.

A green unit-test run is not evidence of on-device UI behavior.

## CI follow-up — 2026-12-23

The active branch `fix/ci-setup` still points to `07c3c0fcf1bed6b694fed8a07c37e67568a612e8`. Its latest workflow run at review time is [run #33](https://github.com/artemon01071989-arch/PRIME-FACE-SEARCH./actions/runs/51369494574), which failed during the **Run unit tests** step. The exact Kotlin compiler error from the job log is:

```
app/src/main/java/ua/prime/facesearch/MainActivity.kt:493:36
Unresolved reference 'hasMore'
```

The APK build and artifact upload were skipped because unit-test compilation failed. The earlier successful run #32 belongs to parent commit `8aec0fd00fb5d83bd0ab94e33ec1ac71952ca9cb`, not the current branch HEAD. Therefore the current HEAD has no successful CI evidence or APK artifact from run #33.

Required correction for the active implementation:
1. `hasMore` belongs to the returned `PaginatedResult`, not `ResultPaginator`. In `UnifiedResultsSection`, change `if (paginator?.hasMore == true)` to `if (page.hasMore)` (the code is already inside `loadedPage?.let { page -> ... }`). Alternatively, add a deliberate paginator-level API and test it, but the minimal correct fix is `page.hasMore`.
2. Add/adjust a unit test covering the Results screen's pagination exhaustion state.
3. Re-run the full workflow; confirm tests, APK build, SHA-256 calculation, and artifact upload all complete.
4. Do not report run #32 as validation of commit `07c3c0f`.

This follow-up is documentation only and does not modify the active development branch.


## CI and integration follow-up — 2026-12-23 (latest review)

The active branch has advanced beyond the earlier #33 snapshot. Current observed state:
- Active branch: `fix/ci-setup`
- HEAD: `676d04c5e472cb42491e9f37e1343f7a73342555`
- Latest workflow: [run #38](https://github.com/artemon01071989-arch/PRIME-FACE-SEARCH./actions/runs/51377979379), still **in progress** at the time of this review. Unit tests, APK build, checksum, and artifact upload have not yet completed.
- Previous run #37 failed in `Run unit tests` at `MainActivity.kt:494:28`, `Unresolved reference 'hasMore'`. APK build and upload were skipped.
- Commit #38 adds `ResultPaginator.hasMore()`; current Results UI calls `paginator?.hasMore() == true`. This addresses that specific unresolved reference in source, but the latest workflow result is still pending and must be checked before calling it fixed.

The following integration blockers remain confirmed in the current HEAD:
1. **Search is still synthetic.** `MainActivity.kt` calls only `SearchAggregator.buildUrl`, creates generic `PAGE` items, and marks each source `COMPLETED` without making an HTTP request. The paginator then filters for PHOTO/VIDEO and therefore receives empty lists. Do not describe this as real multi-source photo/video search.
2. **Two-photo comparison remains unwired.** The UI state for both selected images exists, but the reviewed `MainActivity.kt` contains no call to `LocalFaceAnalyzer.analyze` or `FaceComparisonReportBuilder.build`; no executable comparison workflow is exposed in this revision.
3. **Gallery remains non-persistent and MIME-blind.** `GalleryManager` stores metadata only in an in-memory list. The gallery picker uses `*/*` and unconditionally imports every selected file as PHOTO with a generated JPG name.
4. **Face score presentation remains misleading.** `FaceComparisonReportBuilder` uses only the first detected face and multiplies cosine similarity by 100 into a field named `similarityPercent`. It does include a caveat that the score is not proof of identity, but the field/display should not imply a calibrated probability.

No runtime files on `fix/ci-setup` were modified by this review. This document update is isolated to `review/chatgpt-technical-findings`.


## CI verification update — 2026-12-23, run #39

The active branch `fix/ci-setup` is at commit `7724249235451380e3a2b67dbf6319ca7e038ec9`. Workflow [run #39](https://github.com/artemon01071989-arch/PRIME-FACE-SEARCH./actions/runs/51378080940) completed successfully:
- Unit tests: passed.
- Debug APK build: passed.
- APK SHA-256 step: passed.
- Artifact upload: passed.

APK: `app/build/outputs/apk/debug/app-debug.apk`
APK SHA-256: `5e34a92cd967c050b4906e3be6c34bb804cea83da94bf5dab20c1d9736ed2801`
Artifact: `PRIME-FACE-SEARCH-debug`, 34,409,951 bytes; [download from run #39](https://github.com/artemon01071989-arch/PRIME-FACE-SEARCH./actions/runs/51378080940/artifacts/17683260300).

This is CI evidence only. No physical Android device test is established by this run.

A follow-up source inspection at the same active HEAD reconfirmed:
- MainActivity still generates generic PAGE entries from URL templates and marks sources COMPLETED without HTTP requests.
- Gallery import still uses `GetContent` with `*/*` and unconditionally labels imports as PHOTO; GalleryManager metadata remains in-memory only.
- The two selected-photo states and picker callbacks exist, but the reviewed MainActivity still has no call to `LocalFaceAnalyzer.analyze` or `FaceComparisonReportBuilder.build`; `isComparing` remains only state, not a connected workflow.
- The face report still selects first face only and stores cosine similarity × 100 as `similarityPercent`.

These are open implementation blockers, not CI failures. Keep this review branch documentation-only; do not merge it into the Agent's active branch without coordination.
