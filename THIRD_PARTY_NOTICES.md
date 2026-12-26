# Third-party notices

## ONNX Runtime Android
- Dependency: `org.opencv:opencv:4.10.0`
- License: Apache License 2.0
- Upstream: https://github.com/opencv/opencv/tree/4.10.0
- License copy: `app/src/main/assets/licenses/OPENCV-LICENSE.txt`

## RetinaFace face detection model
- File: `face_detection_retinaFace_2023mar.onnx`
- Upstream: https://github.com/opencv/opencv_zoo/tree/main/models/face_detection_retinaFace
- License: MIT
- SHA-256: `8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4`
- License copy: `app/src/main/assets/licenses/YUNET-LICENSE.txt`

## InsightFace ArcFace MobileFaceNet face-recognition model
- File: `w600k_mbf.onnx`
- Upstream: https://github.com/deepinsight/insightface/releases/tag/model-zoo (buffalo_sc package)
- License: Apache License 2.0
- SHA-256: `fb143eea07838aa532d1c95df5f69899974ea0140e1fba05e94204be13ed74ee`
- Model license: non-commercial research use only, per InsightFace Model Zoo notice. See `INSIGHTFACE-MODEL-NOTICE.txt`.

Models are downloaded on demand into the app-private files directory. The app checks the exact file size and SHA-256 before loading a model. No user photo or face embedding is uploaded by this local analysis path.
