plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ua.prime.facesearch"
    compileSdk = 35

    defaultConfig {
        applicationId = "ua.prime.facesearch"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.opencv:opencv:4.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}

// Download the official OpenCV Zoo YuNet/SFace ONNX assets at build time.
// SHA-256 and byte-length checks prevent HTML/LFS pointer files from entering the APK.
val downloadFaceModels by tasks.registering {
    val assetsDir = layout.projectDirectory.dir("src/main/assets")
    val modelFiles = listOf(
        Triple(
            "face_detection_yunet_2023mar.onnx",
            "https://huggingface.co/opencv/face_detection_yunet/resolve/main/face_detection_yunet_2023mar.onnx",
            "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4"
        ),
        Triple(
            "face_recognition_sface_2021dec_int8bq.onnx",
            "https://huggingface.co/opencv/face_recognition_sface/resolve/main/face_recognition_sface_2021dec_int8bq.onnx",
            "fb143eea07838aa532d1c95df5f69899974ea0140e1fba05e94204be13ed74ee"
        )
    )
    outputs.files(modelFiles.map { assetsDir.file(it.first) })
    outputs.upToDateWhen { false }
    doLast {
        val directory = assetsDir.asFile
        check(directory.exists() || directory.mkdirs()) { "Cannot create app/src/main/assets for face models." }
        modelFiles.forEach { (fileName, url, expectedSha) ->
            val destination = java.io.File(directory, fileName)
            fun valid(file: java.io.File): Boolean {
                if (!file.isFile) return false
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                file.inputStream().buffered().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                return digest.digest().joinToString("") { "%02x".format(it) } == expectedSha
            }
            if (!valid(destination)) {
                val temporary = java.io.File(directory, "$fileName.download")
                temporary.delete()
                val connection = java.net.URL(url).openConnection().apply {
                    connectTimeout = 30_000
                    readTimeout = 120_000
                    setRequestProperty("User-Agent", "PRIME-FACE-SEARCH-Android-Build")
                }
                connection.getInputStream().use { input ->
                    temporary.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                check(valid(temporary)) { "Downloaded face model $fileName failed SHA-256 verification." }
                check(temporary.renameTo(destination)) { "Cannot install face model $fileName into assets." }
            }
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(downloadFaceModels)
}
