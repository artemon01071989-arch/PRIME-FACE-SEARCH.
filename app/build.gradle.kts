import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import kotlin.math.pow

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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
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
    testOptions { animationsDisabled = true }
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
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.json:json:20240303")
}

// Download and checksum the SCRFD-10G detector and AdaFace IR-50 recognizer before packaging.
val downloadFaceModels by tasks.registering {
    val assetsDir = layout.projectDirectory.dir("src/main/assets")
    val modelFiles = listOf(
        Triple(
            "det_10g.onnx",
            "https://huggingface.co/Seafile/face-embedding/resolve/main/det_10g.onnx",
            "5838f7fe053675b1c7a08b633df49e7af5495cee0493c7dcf6697200b85b5b91"
        ),
        Triple(
            "adaface_ir_50.onnx",
            "https://huggingface.co/yakhyo/uniface-weights/resolve/main/adaface_ir_50.onnx",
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
                    
                    val retryAfter = connection.getHeaderField("Retry-After")
                    val rateLimitRemaining = connection.getHeaderField("RateLimit-Remaining")
                    val xRateLimitRemaining = connection.getHeaderField("X-RateLimit-Remaining")
                    
                    if (responseCode == 429) {
                        println("HTTP 429 for $url. Headers: Retry-After=$retryAfter, RateLimit-Remaining=$rateLimitRemaining, X-RateLimit-Remaining=$xRateLimitRemaining")
                        
                        val retryDelayMillis = if (retryAfter != null) {
                            val retryAfterMillis = retryAfter.toLongOrNull()?.let { seconds ->
                                seconds.coerceAtLeast(0L) * 1000L
                            } ?: runCatching {
                                ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME)
                                    .toInstant().toEpochMilli() - System.currentTimeMillis()
                            }.getOrDefault(60_000L).coerceAtLeast(0L)
                            retryAfterMillis + Random.nextLong(0L, 1_001L)
                        } else {
                            // GitHub secondary rate limits require at least one minute before retrying.
                            (60_000L * (1L shl attempt)) + Random.nextLong(0L, 1_001L)
                        }
                        val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }
                        val date = connection.getHeaderField("Date")
                        val rateLimitReset = connection.getHeaderField("X-RateLimit-Reset")
                        println("HTTP 429 diagnostics: url=$url, Retry-After=$retryAfter, Date=$date, RateLimit-Remaining=$rateLimitRemaining, X-RateLimit-Remaining=$xRateLimitRemaining, X-RateLimit-Reset=$rateLimitReset, body=${errorBody?.take(1000)}")
                        if (retryDelayMillis > 30 * 60 * 1000L) {
                            throw GradleException("HTTP 429 asks to wait ${retryDelayMillis} ms, exceeding the 30-minute CI retry budget. Stopping without violating Retry-After.")
                        }
                        println("Retrying after ${retryDelayMillis} ms (attempt ${attempt + 1}/$maxAttempts).")
                        Thread.sleep(retryDelayMillis)
                    } else {
                        val errorBody = connection.errorStream?.bufferedReader()?.use { it.readText() }
                        throw GradleException(
                            "HTTP $responseCode for $url. Headers: RateLimit-Remaining=$rateLimitRemaining, X-RateLimit-Remaining=$xRateLimitRemaining" +
                                (if (errorBody.isNullOrBlank()) "" else ": $errorBody")
                        )
                    }
                } catch (exception: Exception) {
                    destination.delete()
                    throw exception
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

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    dependsOn(downloadFaceModels)
}

// Ensure all lint tasks depend on model downloading
tasks.matching { it.name.startsWith("lint") }.configureEach {
    dependsOn(downloadFaceModels)
}

// AGP's release lint model task also reads generated assets; wire it explicitly
// to the model download task to avoid Gradle's implicit-dependency validation error.
tasks.matching { it.name.contains("Lint", ignoreCase = true) }.configureEach {
    dependsOn(downloadFaceModels)
}
