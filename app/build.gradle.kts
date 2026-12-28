import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random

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

    buildTypes {
        release {
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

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
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.17.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

// Download and checksum the SCRFD-10G detector and AdaFace IR-50 recognizer before packaging.
val downloadFaceModels by tasks.registering {
    val assetsDir = layout.projectDirectory.dir("src/main/assets")
    val modelFiles = listOf(
        Triple(
            "det_10g.onnx",
            "https://github.com/yakhyo/adaface-onnx/releases/download/weights/det_10g.onnx",
            "5838f7fe053675b1c7a08b633df49e7af5495cee0493c7dcf6697200b85b5b91"
        ),
        Triple(
            "adaface_ir_50.onnx",
            "https://github.com/yakhyo/adaface-onnx/releases/download/weights/adaface_ir_50.onnx",
            "9c0ae385d7362323c92d218de598d32e52a9130b78faac6a8a924091aca62c0b"
        )
    )
    outputs.files(modelFiles.map { assetsDir.file(it.first) })
    outputs.upToDateWhen { false }
    doLast {
        val directory = assetsDir.asFile
        check(directory.exists() || directory.mkdirs()) { "Cannot create app/src/main/assets for face models." }
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
        }
        fun download(url: String, destination: File) {
            val maxAttempts = 5
            repeat(maxAttempts) { attempt ->
                val connection = URL(url).openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = true
                    connection.connectTimeout = 30_000
                    connection.readTimeout = 300_000
                    connection.setRequestProperty("User-Agent", "PRIME-FACE-SEARCH-Android-Build")

                    val responseCode = connection.responseCode
                    if (responseCode == HttpURLConnection.HTTP_OK) {
                        connection.inputStream.use { input ->
                            destination.outputStream().buffered().use { output -> input.copyTo(output) }
                        }
                        return
                    }

                    if (responseCode != 429) {
                        val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }
                        throw GradleException(
                            "HTTP $responseCode while downloading $url" +
                                (if (errorBody.isNullOrBlank()) "" else ": $errorBody")
                        )
                    }

                    if (attempt == maxAttempts - 1) {
                        throw GradleException("HTTP 429 persisted after $maxAttempts attempts while downloading $url")
                    }

                    val retryAfter = connection.getHeaderField("Retry-After")
                    val retryAfterMillis = retryAfter?.toLongOrNull()?.let { it * 1_000L }
                        ?: retryAfter?.let {
                            runCatching {
                                (ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                                    - System.currentTimeMillis()).coerceAtLeast(0L)
                            }.getOrNull()
                        }
                    val backoffMillis = (1L shl attempt) * 1_000L
                    val jitterMillis = Random.nextLong(0L, 1_001L)
                    val waitMillis = retryAfterMillis ?: (backoffMillis + jitterMillis)

                    println(
                        "HTTP 429 while downloading $url; retry ${attempt + 2}/$maxAttempts " +
                            "after ${waitMillis}ms" +
                            if (retryAfterMillis != null) " (Retry-After)" else " (exponential backoff + jitter)"
                    )
                    try {
                        Thread.sleep(waitMillis)
                    } catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw GradleException("Interrupted while waiting to retry HTTP 429 for $url", interrupted)
                    }
                } finally {
                    connection.disconnect()
                }
            }
            throw GradleException("Unable to download $url after $maxAttempts attempts")
        }
        modelFiles.forEach { (fileName, url, expectedSha) ->
            val destination = File(directory, fileName)
            if (!destination.isFile || sha256(destination) != expectedSha) {
                val temporary = File(directory, "$fileName.download")
                temporary.delete()
                download(url, temporary)
                check(sha256(temporary) == expectedSha) {
                    "Downloaded face model $fileName failed SHA-256 verification."
                }
                check(temporary.renameTo(destination)) { "Cannot install face model $fileName into assets." }
            }
        }
    }
}

// Include verified model assets in every packaged Android variant (debug and release).
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(downloadFaceModels)
}

// Release lint analyzes the generated assets directory too. The actual AGP task
// is lintVitalAnalyzeRelease (not LintVitalReportModel); wire its producer explicitly.
tasks.matching { it.name.startsWith("lintVital") && it.name.endsWith("AnalyzeRelease") }.configureEach {
    dependsOn(downloadFaceModels)
}
