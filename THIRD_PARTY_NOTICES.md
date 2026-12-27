# Third-party notices

## ONNX Runtime Android
- Dependency: `com.microsoft.onnxruntime:onnxruntime-android:1.17.0`
- License: MIT
- Upstream: https://github.com/microsoft/onnxruntime/tree/v1.17.0
- License: https://github.com/microsoft/onnxruntime/blob/v1.17.0/LICENSE

## SCRFD-10G face detector
- File: `det_10g.onnx`
- Upstream model release: https://github.com/yakhyo/adaface-onnx/releases/tag/weights
- Upstream detector: SCRFD, https://github.com/deepinsight/insightface/tree/master/detection/scrfd
- Model SHA-256: `5838f7fe053675b1c7a08b633df49e7af5495cee0493c7dcf6697200b85b5b91`
- The exporter repository code is MIT; pretrained model terms must be checked separately.

## AdaFace IR-50 face-recognition model
- File: `adaface_ir_50.onnx`
- Upstream model release: https://github.com/yakhyo/adaface-onnx/releases/tag/weights
- Original method and code: https://github.com/mk-minchul/AdaFace
- Training set listed by the model publisher: WebFace4M.
- Model SHA-256: `9c0ae385d7362323c92d218de598d32e52a9130b78faac6a8a924091aca62c0b`
- The ONNX exporter repository is MIT-licensed. That code license does not automatically grant rights to the pretrained weights or underlying training dataset. Review their terms before public or commercial redistribution.

The Gradle `preBuild` task downloads the model weights into APK assets. At runtime, the app copies them into app-private storage and checks SHA-256 before loading. No user photo or face embedding is uploaded by this local analysis path.
