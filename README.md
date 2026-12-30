# PRIME AI — FACE SEARCH

Android application workspace for the approved PRIME FACE SEARCH experience.

## Project rules
- Keep this repository separate from `PRIME-AI-1`, `PRIME-VIDEO-AI`, and `prime-ai-remote`.
- No paid APIs and no automatic paid usage.
- Preserve the approved single-screen entry point while clearly labelling unfinished capabilities. Astra AI is currently a placeholder coordinator; it does not yet aggregate search results.
- Aggregate results with source, date, and original URL.
- Local media analysis is limited to user-provided or explicitly authorized media. Do not identify or track strangers across public cameras or the internet.
- Do not claim a successful APK build or device test without CI/device evidence.

## Current implementation
- Text search opens one explicitly selected provider in the browser; multi-provider aggregation is not implemented.
- Provider selection is explicit and highlighted in the UI.
- Photo selection and preview use Android's system picker. Selected images are downsampled to a maximum 2,048-pixel dimension before decoding to reduce memory pressure.
- Local RetinaFace MobileNetV1-0.25 detection + InsightFace ArcFace MobileFaceNet (MBF) recognition run as one ONNX Runtime pipeline: detect five landmarks, align to 112×112, then produce a normalized 512-dimensional embedding.
- The Gradle preBuild task downloads the ONNX weights into APK assets; the app copies them to app-private storage and verifies SHA-256 before inference (RetinaFace model about 1.7 MB; ArcFace MobileFaceNet about 13.6 MB).
- ArcFace MobileFaceNet (w600k_mbf.onnx) is the 512-dimensional InsightFace recognition model; vectors from the previous SFace model are not compatible and must be re-indexed. Embeddings are created and compared locally; local enrolled vectors are stored only after explicit user confirmation, encrypted with AES-256-GCM and a non-exportable Android Keystore key. No reference photo or embedding is uploaded to PRIME-FACE-INDEX. When the existing SerpApi visual-search provider is used, its face-focused query crop is uploaded to SerpApi for candidate discovery; this is separate from the PRIME backend.
- Added explicit user-confirmed face enrollment, AES-256-GCM encrypted local embedding storage using an Android Keystore key, and Top-K cosine search only within the user's own enrolled local media.
- Added a confirmation flow to delete the entire encrypted face vault and its Keystore key.
- ONNX Runtime Android 1.17.0 is used with NNAPI attempted first and CPU fallback; NNAPI acceleration depends on Android's exposed execution providers and the operators supported by the device.
- Public HTTPS HTML URL inspection extracts page title, meta description, canonical URL, and content type on a background thread. It does not download or inspect image/video content.
- URL inspection accepts HTTPS on port 443 only, rejects credential-bearing, local, private, and reserved IP ranges, pins prevalidated DNS answers into the HTTP client, disables proxies and automatic redirects, and revalidates each redirect. HTML responses are capped at 2 MiB. This is defense-in-depth, not a substitute for a production security review.
- Public URL metadata results are kept in an in-memory report list and can be exported as plain text with source URL and collection time.

## Android baseline
Target SDK 35; Android Gradle Plugin 8.7.3; Kotlin 2.0.21. Device validation target: Motorola moto g55 5G (Android 16).

## Model and third-party notices
- RetinaFace MobileNetV1-0.25 model: `yakhyo/retinaface-pytorch` release `v0.0.1`, MIT; see `RETINAFACE-MODEL-NOTICE.txt`.
- ArcFace model: InsightFace Model Zoo `buffalo_sc/w600k_mbf.onnx` (MobileFaceNet / WebFace600K), non-commercial research use only. See `INSIGHTFACE-MODEL-NOTICE.txt`. The model is distributed in the official `buffalo_sc.zip` release and verified by SHA-256 before packaging.
- ONNX Runtime Android runtime: `com.microsoft.onnxruntime:onnxruntime-android:1.17.0`, MIT.
- Upstream model hashes are pinned in `FaceModelManager.kt`; installation fails closed if SHA-256 does not match.


## PRIME-FACE-INDEX (public image URL discovery)

The online face-search flow can now seed a separate Supabase URL index from HTTPS source pages returned by the configured visual-search provider:
- At most five source pages are submitted per search; the Edge Function enforces authentication, per-action rate limits, HTTPS-only URLs, redirect revalidation, response-size limits, and robots.txt checks.
- The index stores public page URLs and image URLs only. It does **not** store face embeddings, reference photos, or biometric templates.
- RetinaFace + ArcFace remain on-device. Candidate images are downloaded by the Android app and compared locally; the reported score is cosine similarity, not a probability or proof of identity.
- This is a seed-driven, incomplete index of accessible public pages. It is not a crawler of the whole internet and cannot access private, login-only, blocked, or unindexed content.
- The app uses a Supabase anonymous Auth session. Enable Authentication → Sign In / Providers → Anonymous Sign-Ins in the PRIME-FACE-INDEX project before testing the new integration. The app encrypts its access and refresh tokens with Android Keystore.
- The Supabase project URL and publishable/anon key are client-safe configuration values. The service-role key remains server-side and is never bundled in the APK.
