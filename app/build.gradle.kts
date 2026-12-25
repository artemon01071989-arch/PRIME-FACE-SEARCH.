import java.net.URL
import java.security.MessageDigest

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
    testImplementation("org.json:json:20240303")
}

// Download and verify official OpenCV Zoo ONNX models before Android assets are merged.
// Full-precision SFace avoids the OpenCV 4.10 ONNX DequantizeLinear importer failure
// triggered by the int8 block-quantized checkpoint on the target Android runtime.
val downloadFaceModels by tasks.registering {
    val assetsDir = layout.projectDirectory.dir("src/main/assets")
    outputs.files(
        assetsDir.file("face_detection_yunet_2023mar.onnx"),
        assetsDir.file("face_recognition_sface_2021dec.onnx")
    )
    doLast {
        val models = listOf(
            Triple(
                "face_detection_yunet_2023mar.onnx",
                "https://huggingface.co/opencv/face_detection_yunet/resolve/main/face_detection_yunet_2023mar.onnx",
                "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4"
            ),
            Triple(
                "face_recognition_sface_2021dec.onnx",
                "https://huggingface.co/opencv/face_recognition_sface/resolve/main/face_recognition_sface_2021dec.onnx",
                "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79"
            )
        )
        val dir = assetsDir.asFile
        if (!dir.exists() && !dir.mkdirs()) error("Cannot create face model assets directory")
        models.forEach { (name, url, expectedSha) ->
            val target = dir.resolve(name)
            val temp = dir.resolve("$name.download")
            if (!target.isFile || sha256(target) != expectedSha) {
                temp.delete()
                URL(url).openConnection().apply {
                    connectTimeout = 30_000
                    readTimeout = 180_000
                    getInputStream().use { input -> temp.outputStream().buffered().use { output -> input.copyTo(output) } }
                }
                val actualSha = sha256(temp)
                check(actualSha == expectedSha) {
                    "SHA-256 mismatch for $name: expected $expectedSha, got $actualSha"
                }
                check(temp.length() > 100_000L) { "Downloaded model $name is unexpectedly small" }
                if (target.exists() && !target.delete()) error("Cannot replace $name")
                check(temp.renameTo(target)) { "Cannot install $name" }
            }
            println("Verified model asset: $name (${target.length()} bytes, ${sha256(target)})")
        }
    }
}

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

tasks.named("preBuild").configure { dependsOn(downloadFaceModels) }
