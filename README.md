# PRIME FACE SEARCH

Android application workspace for the PRIME FACE SEARCH experience.

## Project boundaries and safety
- Keep this repository separate from `PRIME-AI-1`, `PRIME-VIDEO-AI`, and `prime-ai-remote`.
- No paid APIs and no automatic paid usage.
- Local face analysis is limited to media explicitly selected or imported by the user. It does not perform identity matching against strangers, public cameras, or arbitrary social-network accounts.
- Text search queries public web search endpoints and public indexed pages. It is not a face-recognition reverse-image search across the web.
- Do not claim a successful APK build or device test without CI/device evidence.

## Current implementation
- Local face pipeline: OpenCV YuNet face detection followed by SFace feature extraction.
- The first app launch copies bundled ONNX model assets into app-private storage and verifies exact byte length and SHA-256 before use. The app-level startup initializer and the face-search screen both report preparation failures in the UI.
- Model assets are fetched from the pinned OpenCV Zoo Hugging Face locations during the Gradle `preBuild` task. The build fails closed if the downloaded files do not match their expected SHA-256 hashes.
- Local face matching compares the reference photo only with photos the user explicitly imports into the encrypted local index. The index is encrypted with AES-256-GCM using an Android Keystore key.
- The face-search screen supports a selected reference image and a direct HTTPS image URL (JPG, PNG, or WebP, up to 15 MiB). Page URLs, Google Photos share pages, and other non-direct image links are not accepted by this loader.
- The local face search is not a global reverse-face search. Results are restricted to the user's own indexed local media.
- Text search aggregates public HTML results from DuckDuckGo, Bing, Bing Images, and Bing Videos, plus site-filtered queries for Reddit, YouTube, TikTok, Instagram, Facebook, LinkedIn, public Telegram pages, and public Viber pages. Availability and result parsing depend on each provider's current response, rate limits, and anti-bot pages; a source can return an error or zero parsed results.
- Search results retain their source and original URL; duplicate URLs are removed. Results are opened in the browser through the app.
- Selected images are downsampled to a maximum 2,048-pixel dimension to reduce memory pressure.
- OpenCV Android AAR is used with ARM ABIs limited to arm64-v8a and armeabi-v7a.

## Android baseline
Target SDK 35; Android Gradle Plugin 8.7.3; Kotlin 2.0.21; Java 17; Gradle wrapper 8.9. Device validation target: Motorola moto g55 5G (Android 16).

## Model and third-party notices
- YuNet model: OpenCV Zoo `face_detection_yunet_2023mar.onnx`, MIT; SHA-256: `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4`.
- SFace model: OpenCV Zoo `face_recognition_sface_2021dec_int8bq.onnx`, Apache-2.0; SHA-256: `fb143eea07838aa532d1c95df5f69899974ea0140e1fba05e94204be13ed74ee`.
- OpenCV Android runtime: `org.opencv:opencv:4.10.0`, Apache-2.0.
- Model license copies are kept under `app/src/main/assets/licenses/`.
