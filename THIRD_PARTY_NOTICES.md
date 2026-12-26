# Third-party notices

## ONNX Runtime Android
- Dependency: `com.microsoft.onnxruntime:onnxruntime-android:1.17.0`
- License: MIT
- Upstream: https://github.com/microsoft/onnxruntime/tree/v1.17.0
- License: `https://github.com/microsoft/onnxruntime/blob/v1.17.0/LICENSE`

## RetinaFace MobileNetV1-0.25 face detection model
- File: `retinaface_mv1_0.25.onnx`
- Upstream: https://github.com/yakhyo/retinaface-pytorch/releases/tag/v0.0.1
- License: MIT; see `RETINAFACE-MODEL-NOTICE.txt`
- SHA-256: `b7a7acab55e104dce6f32cdfff929bd83946da5cd869b9e2e9bdffafd1b7e4a5`

## InsightFace ArcFace MobileFaceNet face-recognition model
- File: `w600k_mbf.onnx`
- Upstream: https://github.com/deepinsight/insightface/releases/tag/model-zoo (buffalo_sc package)
- Model terms: non-commercial research use only, per InsightFace Model Zoo notice. SHA-256 is pinned in `FaceModelManager.kt`.
- Model license: non-commercial research use only, per InsightFace Model Zoo notice. See `INSIGHTFACE-MODEL-NOTICE.txt`.

The Gradle preBuild task downloads the model weights into APK assets. At runtime, the app copies them into app-private storage and checks SHA-256 before loading. No user photo or face embedding is uploaded by this local analysis path. No user photo or face embedding is uploaded by this local analysis path.
