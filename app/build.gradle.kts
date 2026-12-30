import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipFile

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
        buildConfigField("String", "SUPABASE_URL", "\"https://idyhxfslgqjeisltjimk.supabase.co\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImlkeWh4ZnNsZ3FqZWlzbHRqaW1rIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTg2MzcyMjcsImV4cCI6MjExNDIxMzIyN30.sZOo7ZdmvEb4Ks3aJK4hap4MNphm4GFieFmJBH1U3ks\"")
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    buildFeatures { compose = true; buildConfig = true }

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

// Fetch RetinaFace MobileNetV1-0.25 and ArcFace MobileFaceNet ONNX models; verify SHA-256 before packaging.
// Verify both the published archive checksum and the extracted ONNX model checksum before packaging.
val downloadFaceModels by tasks.registering {
    val assetsDir = layout.projectDirectory.dir("src/main/assets")
    val modelFiles = listOf(
        Triple(
            "retinaface_mv1_0.25.onnx",
            "https://github.com/yakhyo/retinaface-pytorch/releases/download/v0.0.1/retinaface_mv1_0.25.onnx",
            "b7a7acab55e104dce6f32cdfff929bd83946da5cd869b9e2e9bdffafd1b7e4a5"
        )
    )
    val arcFaceArchiveUrl = "https://github.com/deepinsight/insightface/releases/download/model-zoo/buffalo_sc.zip"
    val arcFaceArchiveSha = "57d31b56b6ffa911c8a73cfc1707c73cab76efe7f13b675a05223bf42de47c72"
    val arcFaceModelSha = "9cc6e4a75f0e2bf0b1aed94578f144d15175f357bdc05e815e5c4a02b319eb4f"
    outputs.files(modelFiles.map { assetsDir.file(it.first) } + assetsDir.file("w600k_mbf.onnx"))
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
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 30_000
                connection.readTimeout = 180_000
                connection.setRequestProperty("User-Agent", "PRIME-FACE-SEARCH-Android-Build")
                connection.inputStream.use { input ->
                    destination.outputStream().buffered().use { output -> input.copyTo(output) }
                }
            } finally {
                connection.disconnect()
            }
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

        val arcFaceDestination = File(directory, "w600k_mbf.onnx")
        if (!arcFaceDestination.isFile || sha256(arcFaceDestination) != arcFaceModelSha) {
            val archive = File(directory, "buffalo_sc.zip.download")
            val extracted = File(directory, "w600k_mbf.onnx.download")
            archive.delete()
            extracted.delete()
            download(arcFaceArchiveUrl, archive)
            check(sha256(archive) == arcFaceArchiveSha) {
                "InsightFace buffalo_sc archive failed SHA-256 verification."
            }
            ZipFile(archive).use { zip ->
                val entry = zip.getEntry("w600k_mbf.onnx")
                    ?: error("InsightFace buffalo_sc archive does not contain w600k_mbf.onnx.")
                zip.getInputStream(entry).use { input ->
                    extracted.outputStream().buffered().use { output -> input.copyTo(output) }
                }
            }
            check(sha256(extracted) == arcFaceModelSha) {
                "Extracted InsightFace ArcFace MobileFaceNet model failed SHA-256 verification."
            }
            check(extracted.renameTo(arcFaceDestination)) {
                "Cannot install ArcFace MobileFaceNet model into app assets."
            }
            archive.delete()
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(downloadFaceModels)
}
