package ua.prime.facesearch

import android.content.Context
import android.content.ClipData
import androidx.core.content.FileProvider
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import java.net.HttpURLConnection
import java.net.URL

private data class InternetFaceMatch(
    val imageUrl: String,
    val pageUrl: String?,
    val title: String,
    val preview: Bitmap,
    val similarity: Double
)

/** 64-bit average hash for whole-image visual similarity; it does not identify people. */
private fun averageImageHash(bitmap: Bitmap): Long {
    val small = Bitmap.createScaledBitmap(bitmap, 8, 8, true)
    var total = 0L
    val luminance = IntArray(64)
    try {
        var index = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val pixel = small.getPixel(x, y)
                val value = (0.299 * android.graphics.Color.red(pixel) +
                    0.587 * android.graphics.Color.green(pixel) +
                    0.114 * android.graphics.Color.blue(pixel)).toInt()
                luminance[index++] = value
                total += value
            }
        }
    } finally {
        if (small !== bitmap) small.recycle()
    }
    val average = total / 64L
    var hash = 0L
    for (value in luminance) hash = (hash shl 1) or if (value >= average) 1L else 0L
    return hash
}

private fun wholeImageSimilarity(firstHash: Long, secondHash: Long): Double {
    val differentBits = java.lang.Long.bitCount(firstHash xor secondHash)
    return (64 - differentBits) / 64.0
}

@Composable
fun FaceSearchScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember { PhotoLibrary() }

    // Do not hash ~191 MB of model files on the Compose/UI thread.
    // Readiness is set after install + ONNX session initialization on Dispatchers.IO.
    var modelsReady by remember { mutableStateOf(false) }
    var modelMessage by remember { mutableStateOf("Перевірка та підготовка моделей SCRFD-10G / AdaFace IR-50…") }
    var preparingModels by remember { mutableStateOf(true) }

    var queryUri by remember { mutableStateOf<Uri?>(null) }
    var imageUrl by remember { mutableStateOf("") }
    var queryBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var queryAnalysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var comparisonUri by remember { mutableStateOf<Uri?>(null) }
    var comparisonBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var comparisonAnalysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var comparisonReport by remember { mutableStateOf<FaceComparisonReport?>(null) }

    var internetQuery by remember { mutableStateOf("") }
    var termSearchEndpoint by remember { mutableStateOf("http://localhost:3000") }
    var termSearchStatus by remember { mutableStateOf("TermSearch не підключено. Запустіть його в Termux, щоб використовувати додаткові вебджерела.") }
    var termSearchProviders by remember { mutableStateOf<List<String>>(emptyList()) }
    var termSearchResults by remember { mutableStateOf<List<TermSearchItem>>(emptyList()) }
    var termSearchBusy by remember { mutableStateOf(false) }
    var internetConsent by remember { mutableStateOf(false) }
    var internetMatches by remember { mutableStateOf<List<InternetFaceMatch>>(emptyList()) }
    var internetSourceStatuses by remember { mutableStateOf<List<SourceStatusUpdate>>(emptyList()) }
    var indexedPhotos by remember { mutableStateOf<List<IndexedPhoto>>(emptyList()) }
    var restoringLibrary by remember { mutableStateOf(true) }
    var hits by remember { mutableStateOf<List<IndexedFaceSearchHit>>(emptyList()) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Оберіть еталонне фото та додайте фотографії для локального пошуку.") }

    LaunchedEffect(Unit) {
        preparingModels = true
        try {
            val result = withContext(Dispatchers.IO) {
                val installed = FaceModelManager.installBundledModels(context.applicationContext)
                // A checksum-valid file is not enough: open both ONNX sessions before
                // reporting the models as ready and enabling the search controls.
                LocalFaceAnalyzer.prepare(context.applicationContext)
                installed
            }
            modelsReady = result.ready
            modelMessage = if (result.ready) "SCRFD-10G та AdaFace IR-50 готові до роботи." else result.error ?: "Моделі не готові."
        } catch (e: Exception) {
            modelsReady = false
            modelMessage = e.message ?: "Не вдалося підготувати моделі."
        } finally {
            preparingModels = false
        }
    }

    LaunchedEffect(Unit) {
        try {
            val restoreResult = withContext(Dispatchers.IO) {
                EncryptedFaceEmbeddingStore.loadPhotoIndex(context.applicationContext) to
                    EncryptedFaceEmbeddingStore.countIncompatibleVectors(context.applicationContext)
            }
            val restored = restoreResult.first
            val incompatibleVectors = restoreResult.second
            library.addAll(restored)
            indexedPhotos = library.photos
            if (restored.isNotEmpty()) {
                status = "Відновлено індекс AdaFace:  ${restored.size} фото, ${restored.sumOf { it.faceCount }} облич."
            }
            if (incompatibleVectors > 0) {
                status = "Пропущено $incompatibleVectors старих векторів попередньої моделі: вони несумісні з AdaFace IR-50. Повторно додайте ці фото до локальної бази."
            }
        } catch (e: Exception) {
            error = "Не вдалося відновити зашифрований індекс: ${e.message ?: "невідома помилка"}"
        } finally {
            restoringLibrary = false
        }
    }

    val queryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            // Clear the previous reference immediately: a failed decode must not leave
            // an old, invisible bitmap active behind a disabled-looking search action.
            // Do not recycle a bitmap while Compose may still be drawing its previous frame.
            queryBitmap = null
            queryUri = uri
            queryAnalysis = null
            hits = emptyList()
            comparisonReport = null
            working = true
            error = null
            status = "Завантаження вибраного фото…"
            scope.launch {
                try {
                    val bitmap = withContext(Dispatchers.IO) { decodeFaceBitmap(context, uri) }
                    queryBitmap = bitmap
                    status = "Еталонне фото завантажено. Натисніть «ЗНАЙТИ СХОЖІ ОБЛИЧЧЯ»."
                } catch (e: OutOfMemoryError) {
                    queryUri = null
                    queryBitmap = null
                    error = "Недостатньо пам’яті для відкриття цього фото. Виберіть зображення меншого розміру."
                    status = "Фото не завантажено."
                } catch (e: Exception) {
                    queryUri = null
                    queryBitmap = null
                    error = e.message ?: "Не вдалося відкрити еталонне фото."
                    status = "Фото не завантажено. Виберіть інший файл."
                } finally {
                    working = false
                }
            }
        }
    }

    fun loadReferenceFromUrl() {
        if (working) return
        val submittedUrl = imageUrl.trim()
        if (submittedUrl.isBlank()) {
            error = "Вставте пряме HTTPS-посилання на файл зображення."
            return
        }
        // Set the guard synchronously before launching: rapid repeated taps must not
        // start parallel downloads and allocate multiple full-resolution bitmaps.
        working = true
        error = null
        // Do not leave a previously selected photo active if the new URL fails.
        queryBitmap = null
        queryUri = null
        queryAnalysis = null
        hits = emptyList()
        comparisonReport = null
        status = "Завантаження фото за посиланням…"
        scope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { downloadFaceBitmap(submittedUrl) }
                // Let the previous UI bitmap be reclaimed after recomposition; avoid recycling a displayed bitmap.
                queryBitmap = bitmap
                queryUri = null
                queryAnalysis = null
                hits = emptyList()
                comparisonReport = null
                status = "Фото за посиланням завантажено. Натисніть «ЗНАЙТИ СХОЖІ ОБЛИЧЧЯ»."
            } catch (e: OutOfMemoryError) {
                // A large or unusually complex remote image must never terminate the app.
                queryBitmap = null
                error = "Недостатньо пам’яті для обробки цього фото. Спробуйте менше зображення (до 2048 px)."
                status = "Завантаження скасовано через нестачу пам’яті."
            } catch (e: Exception) {
                queryBitmap = null
                error = e.message ?: "Не вдалося завантажити фото за посиланням."
                status = "Фото не завантажено."
            } finally {
                working = false
            }
        }
    }

    val comparisonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            // Do not recycle a bitmap while Compose may still be drawing its previous frame.
            comparisonBitmap = null
            comparisonUri = uri
            comparisonAnalysis = null
            comparisonReport = null
            working = true
            error = null
            scope.launch {
                try {
                    comparisonBitmap = withContext(Dispatchers.IO) { decodeFaceBitmap(context, uri) }
                } catch (e: Exception) {
                    comparisonUri = null
                    comparisonBitmap = null
                    error = e.message ?: "Не вдалося відкрити друге фото."
                } finally {
                    working = false
                }
            }
        }
    }

    val libraryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val selectedUris = uris.take(200)
            selectedUris.forEach { uri ->
                try { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            }
            scope.launch {
                working = true
                error = null
                var added = 0
                var noFaces = 0
                val failures = mutableListOf<String>()
                try {
                    for (uri in selectedUris) {
                        try {
                            val indexed = withContext(Dispatchers.IO) {
                                val bitmap = decodeFaceBitmap(context, uri)
                                try {
                                    val result = LocalFaceAnalyzer.analyze(context.applicationContext, bitmap)
                                    IndexedPhoto(
                                        id = uri.toString(),
                                        uri = uri.toString(),
                                        displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Фото",
                                        importedAtMillis = System.currentTimeMillis(),
                                        faces = result.faces.map { face ->
                                            IndexedFace(face.index, face.x, face.y, face.width, face.height, face.confidence, face.embedding)
                                        },
                                        indexed = result.faces.isNotEmpty()
                                    )
                                } finally {
                                    bitmap.recycle()
                                }
                            }
                            if (indexed.faces.isEmpty()) noFaces++ else if (library.add(indexed)) added++
                        } catch (e: OutOfMemoryError) {
                            failures += "${uri.lastPathSegment ?: "Фото"}: недостатньо пам’яті для аналізу"
                        } catch (e: Exception) {
                            failures += "${uri.lastPathSegment ?: "Фото"}: ${e.message ?: "помилка аналізу"}"
                        }
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            EncryptedFaceEmbeddingStore.replacePhotoIndex(context.applicationContext, library.photos)
                        }
                    } catch (e: Exception) {
                        error = "Не вдалося зберегти зашифрований індекс: ${e.message ?: "невідома помилка"}"
                    }
                    indexedPhotos = library.photos
                    status = "Додано фото з обличчями: $added. Без виявлених облич: $noFaces. Усього в індексі: ${indexedPhotos.size}. Індекс збережено локально в зашифрованому вигляді."
                    if (failures.isNotEmpty()) error = failures.take(3).joinToString("\n")
                } finally {
                    working = false
                }
            }
        }
    }

    fun runFaceSearch() {
        if (restoringLibrary) {
            error = "Зачекайте: відновлюється локальна база фотографій."
            return
        }
        val bitmap = queryBitmap
        if (bitmap == null) {
            error = "Спочатку виберіть еталонне фото."
            return
        }
        if (!modelsReady) {
            error = "Моделі SCRFD-10G / AdaFace IR-50 ще не готові. Перевірте розділ «Моделі»."
            return
        }
        scope.launch {
            working = true
            error = null
            hits = emptyList()
            comparisonReport = null
            try {
                val analysis = withContext(Dispatchers.IO) {
                    LocalFaceAnalyzer.analyze(context.applicationContext, bitmap)
                }
                queryAnalysis = analysis
                if (analysis.faces.isEmpty()) {
                    status = "SCRFD-10G не виявив обличчя на еталонному фото. Спробуйте чіткіше фото з видимим обличчям."
                } else if (library.indexedPhotos().isEmpty()) {
                    status = "Обличчя виявлено (${analysis.faces.size}), але локальний індекс порожній. Спочатку додайте фото для пошуку."
                } else {
                    val found = withContext(Dispatchers.Default) {
                        FaceSearchEngine.searchAll(
                            library,
                            analysis.faces.map { it.embedding },
                            threshold = 0.50,
                            topK = 100
                        )
                    }
                    hits = found
                    status = if (found.isEmpty()) "Облич на еталонному фото: ${analysis.faces.size}. Збігів із порогом 50% не знайдено."
                    else "Облич на еталонному фото: ${analysis.faces.size}. Унікальних збігів: ${found.size}. Показано за спаданням схожості."
                }
            } catch (e: OutOfMemoryError) {
                error = "Недостатньо пам’яті для аналізу. Закрийте інші програми та спробуйте фото меншого розміру."
                status = "Пошук зупинено без завершення аналізу."
            } catch (e: Exception) {
                error = e.message ?: "Помилка аналізу або пошуку облич."
            } finally {
                working = false
            }
        }
    }

    fun openVisualImageSearch() {
        val reference = queryBitmap
        val selectedUri = queryUri
        if (reference == null) {
            error = "Спочатку виберіть еталонне фото."
            return
        }
        if (working) return
        working = true
        error = null
        status = "Підготовка фото для візуального пошуку…"
        scope.launch {
            try {
                val shareUri = withContext(Dispatchers.IO) {
                    if (selectedUri != null) {
                        selectedUri
                    } else {
                        val directory = java.io.File(context.cacheDir, "shared_images")
                        check(directory.exists() || directory.mkdirs()) {
                            "Не вдалося створити тимчасову папку для фото."
                        }
                        val file = java.io.File(directory, "reference_${System.currentTimeMillis()}.jpg")
                        java.io.FileOutputStream(file).use { output ->
                            check(reference.compress(Bitmap.CompressFormat.JPEG, 94, output)) {
                                "Не вдалося підготувати JPEG-зображення."
                            }
                        }
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            file
                        )
                    }
                }
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/*"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    clipData = ClipData.newUri(context.contentResolver, "PRIME reference photo", shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, "Візуальний пошук фото"))
                status = "Фото передано в меню сумісних застосунків. Виберіть Google/Lens або інший візуальний пошук, якщо він доступний. Результати відкриються поза PRIME."
            } catch (e: Exception) {
                error = "Не вдалося передати фото для візуального пошуку: ${e.message ?: e.javaClass.simpleName}"
                status = "Передавання фото не виконано."
            } finally {
                working = false
            }
        }
    }

    fun runInternetFaceSearch() {
        val reference = queryBitmap
        val submittedQuery = internetQuery.trim()
        if (reference == null) { error = "Спочатку виберіть фото."; return }
        if (submittedQuery.isBlank()) { error = "Введіть ключові слова для пошуку публічних зображень."; return }
        if (working) return
        working = true
        error = null
        internetMatches = emptyList()
        internetSourceStatuses = emptyList()
        status = "Пошук публічних зображень за ключовими словами…"
        scope.launch {
            try {
                val referenceHash = withContext(Dispatchers.Default) { averageImageHash(reference) }
                val (candidates, sourceStatuses) = SearchAggregator.searchImages(submittedQuery)
                internetSourceStatuses = sourceStatuses
                if (candidates.isEmpty()) {
                    val details = sourceStatuses.mapNotNull { source ->
                        source.errorMessage?.let { "${source.sourceName}: $it" }
                    }.distinct().joinToString(" · ")
                    throw IllegalStateException(details.ifBlank {
                        "Пошуковики не повернули доступних зображень. Спробуйте інші ключові слова або повторіть пізніше."
                    })
                }
                status = "Отримано ${candidates.size} посилань. Завантажую зображення та оцінюю візуальну схожість усього кадру локально (не обличчя)…"
                val matches = mutableListOf<InternetFaceMatch>()
                var rejected = 0
                var firstCandidateError: String? = null
                for ((index, candidate) in candidates.take(30).withIndex()) {
                    try {
                        val match = withContext(Dispatchers.IO) {
                            val bitmap = downloadFaceBitmap(candidate.url)
                            try {
                                val similarity = wholeImageSimilarity(referenceHash, averageImageHash(bitmap))
                                val scale = minOf(1.0, 480.0 / maxOf(bitmap.width, bitmap.height))
                                val preview = if (scale < 1.0) {
                                    Bitmap.createScaledBitmap(
                                        bitmap,
                                        (bitmap.width * scale).toInt().coerceAtLeast(1),
                                        (bitmap.height * scale).toInt().coerceAtLeast(1),
                                        true
                                    )
                                } else {
                                    bitmap.copy(Bitmap.Config.RGB_565, false)
                                }
                                InternetFaceMatch(
                                    imageUrl = candidate.url,
                                    pageUrl = candidate.snippet,
                                    title = candidate.title,
                                    preview = preview,
                                    similarity = similarity
                                )
                            } finally {
                                bitmap.recycle()
                            }
                        }
                        matches.add(match)
                    } catch (e: Exception) {
                        rejected++
                        if (firstCandidateError == null) {
                            firstCandidateError = "${e.javaClass.simpleName}: ${e.message ?: "без деталей"}"
                        }
                    }
                    status = "Оброблено ${index + 1}/${minOf(candidates.size, 30)} · доступно зображень: ${matches.size} · помилок завантаження: $rejected"
                }
                internetMatches = matches.sortedByDescending { it.similarity }
                status = "Пошук завершено: знайдено ${candidates.size} посилань, завантажено ${matches.size} зображень, помилок: $rejected. Схожість оцінена за загальним виглядом зображення (локальний 64-бітний хеш), не за особою. " +
                    (firstCandidateError?.let { "Приклад помилки: $it. " } ?: "") +
                    "Це пошук за текстовими ключовими словами, а не повне сканування Інтернету."
            } catch (e: OutOfMemoryError) {
                error = "Недостатньо пам’яті. Пошук зупинено; спробуйте зображення меншого розміру."
                status = "Інтернет-пошук перервано."
            } catch (e: Exception) {
                error = "${e.javaClass.simpleName}: ${e.message ?: "Не вдалося виконати пошук зображень."}"
                status = "Інтернет-пошук не завершився. Перевірте повідомлення про помилку."
            } finally {
                working = false
            }
        }
    }

    fun runComparison() {
        val first = queryBitmap
        val second = comparisonBitmap
        if (first == null || second == null) {
            error = "Оберіть обидва фото для порівняння."
            return
        }
        if (!modelsReady) {
            error = "Моделі SCRFD-10G / AdaFace IR-50 ще не готові."
            return
        }
        scope.launch {
            working = true
            error = null
            try {
                val pair = withContext(Dispatchers.IO) {
                    LocalFaceAnalyzer.analyze(context.applicationContext, first) to
                        LocalFaceAnalyzer.analyze(context.applicationContext, second)
                }
                queryAnalysis = pair.first
                comparisonAnalysis = pair.second
                comparisonReport = FaceComparisonReportBuilder.build(pair.first, pair.second)
                status = "Порівняння завершено. Це алгоритмічна оцінка схожості, а не підтвердження особи."
            } catch (e: OutOfMemoryError) {
                error = "Недостатньо пам’яті для порівняння. Спробуйте зображення меншого розміру."
            } catch (e: Exception) {
                error = e.message ?: "Не вдалося порівняти фото."
            } finally {
                working = false
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("ЛОКАЛЬНИЙ ПОШУК ОБЛИЧ", color = MaterialTheme.colorScheme.primary, fontSize = 17.sp)
            Spacer(Modifier.height(6.dp))
            Text("Аналіз виконується на пристрої через ONNX Runtime SCRFD-10G + AdaFace IR-50. Фото не надсилаються на сервер.", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Text(if (preparingModels) "Підготовка моделей…" else modelMessage, color = if (modelsReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, fontSize = 12.sp)
            if (!modelsReady && !preparingModels) {
                Button(onClick = {
                    scope.launch {
                        preparingModels = true
                        try {
                            val result = withContext(Dispatchers.IO) {
                                val installed = FaceModelManager.installBundledModels(context.applicationContext)
                                LocalFaceAnalyzer.prepare(context.applicationContext)
                                installed
                            }
                            modelsReady = result.ready
                            modelMessage = result.error ?: "Моделі готові."
                        } catch (e: Exception) {
                            modelMessage = e.message ?: "Помилка встановлення моделей."
                        } finally { preparingModels = false }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("ПОВТОРИТИ ВСТАНОВЛЕННЯ МОДЕЛЕЙ") }
            }

            Spacer(Modifier.height(12.dp))
            Text("1. ЕТАЛОННЕ ФОТО", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            Button(onClick = { queryPicker.launch(arrayOf("image/*")) }, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("ВИБРАТИ ФОТО ДЛЯ ПОШУКУ") }
            if (queryBitmap != null || queryUri != null) {
                AsyncImage(
                    model = queryBitmap ?: queryUri,
                    contentDescription = "Попередній перегляд еталонного фото",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            }
            OutlinedTextField(
                value = imageUrl,
                onValueChange = { imageUrl = it },
                label = { Text("HTTPS-посилання на фото") },
                placeholder = { Text("https://site.com/photo.jpg") },
                singleLine = true,
                enabled = !working,
                modifier = Modifier.fillMaxWidth()
            )
            Button(onClick = { loadReferenceFromUrl() }, enabled = !working && imageUrl.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("ЗАВАНТАЖИТИ ФОТО ЗА ПОСИЛАННЯМ")
            }
            Text("Потрібне пряме посилання на файл JPG, PNG або WebP. Посилання на сторінку сайту чи Google Photos не є прямим файлом.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 10.sp)

            Spacer(Modifier.height(12.dp))
            Text("2. ЛОКАЛЬНА БАЗА ФОТО", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            Button(onClick = { libraryPicker.launch(arrayOf("image/*")) }, enabled = modelsReady && !working && !restoringLibrary, modifier = Modifier.fillMaxWidth()) {
                Text(if (restoringLibrary) "ВІДНОВЛЕННЯ ІНДЕКСУ…" else if (working) "ОБРОБКА…" else "ДОДАТИ ФОТО ДЛЯ ПОШУКУ")
            }
            Text("Відкривається системний вибір файлів Android. Можна вибрати до 200 зображень із пам’яті або доступних файлових провайдерів.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 10.sp)
            Text("В індексі: ${indexedPhotos.size} фото · ${indexedPhotos.sumOf { it.faceCount }} облич. Вектори зберігаються локально в зашифрованій базі.", color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp)

            Spacer(Modifier.height(12.dp))
            Button(onClick = { runFaceSearch() }, enabled = queryBitmap != null && modelsReady && !working && !restoringLibrary, modifier = Modifier.fillMaxWidth()) {
                Text(if (working) "АНАЛІЗУЮ…" else "ЗНАЙТИ СХОЖІ ОБЛИЧЧЯ")
            }

            Spacer(Modifier.height(12.dp))
            Text("3. ПОШУК ПУБЛІЧНИХ ЗОБРАЖЕНЬ", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            Text(
                "Введіть тему, назву або опис. PRIME отримає публічні результати пошуковиків, завантажить доступні мініатюри та порівняє загальний вигляд з еталонним фото локально. Саме фото й біометричні шаблони не надсилаються пошуковикам. Результати залежать від доступності пошукових сторінок; повне сканування Інтернету не гарантується.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                fontSize = 10.sp
            )
            OutlinedTextField(
                value = internetQuery,
                onValueChange = { internetQuery = it },
                label = { Text("Ключові слова для пошуку") },
                placeholder = { Text("Наприклад: подія, місце, об'єкт на фото") },
                singleLine = true,
                enabled = !working,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { runInternetFaceSearch() },
                enabled = queryBitmap != null && internetQuery.isNotBlank() && !working,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (working) "ШУКАЮ ЗОБРАЖЕННЯ…" else "ЗНАЙТИ ПУБЛІЧНІ ЗОБРАЖЕННЯ") }
            FreeSearchToolsSection(
                hasReference = queryBitmap != null && !working,
                onShareReference = { openVisualImageSearch() },
                onOpenService = { serviceUrl ->
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(serviceUrl)))
                    } catch (e: Exception) {
                        error = "Не вдалося відкрити зовнішній сервіс: ${e.message ?: e.javaClass.simpleName}"
                    }
                }
            )
            Spacer(Modifier.height(10.dp))
            Text("4. ДОДАТКОВИЙ ПОШУК ЧЕРЕЗ TERMSEARCH", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            Text(
                "Спочатку в Termux виконайте: pkg install nodejs-lts && npm install -g termsearch && termsearch start. Потім PRIME підключиться до localhost. Результати — вебсторінки, а не біометричні збіги облич.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                fontSize = 10.sp
            )
            OutlinedTextField(
                value = termSearchEndpoint,
                onValueChange = { termSearchEndpoint = it },
                label = { Text("Локальна адреса TermSearch") },
                singleLine = true,
                enabled = !termSearchBusy,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        termSearchBusy = true
                        scope.launch {
                            try {
                                termSearchProviders = withContext(Dispatchers.IO) { TermSearchClient.health(termSearchEndpoint) }
                                termSearchStatus = "Підключено. Джерела: ${termSearchProviders.joinToString().ifBlank { "не повідомлено" }}"
                            } catch (e: Exception) {
                                termSearchStatus = e.message ?: "Не вдалося підключитися до TermSearch."
                                termSearchProviders = emptyList()
                            } finally { termSearchBusy = false }
                        }
                    },
                    enabled = !termSearchBusy,
                    modifier = Modifier.weight(1f)
                ) { Text("ПЕРЕВІРИТИ") }
                Button(
                    onClick = {
                        val query = internetQuery.trim()
                        if (query.isBlank()) {
                            termSearchStatus = "Спочатку введіть ключові слова в полі пошуку вище."
                        } else {
                            termSearchBusy = true
                            termSearchResults = emptyList()
                            scope.launch {
                                try {
                                    val response = withContext(Dispatchers.IO) { TermSearchClient.search(query, termSearchEndpoint) }
                                    termSearchResults = response.items
                                    termSearchProviders = response.providers
                                    termSearchStatus = "TermSearch: ${response.total} результатів. Джерела: ${response.providers.joinToString().ifBlank { "не повідомлено" }}"
                                } catch (e: Exception) {
                                    termSearchStatus = e.message ?: "Пошук TermSearch не вдався."
                                } finally { termSearchBusy = false }
                            }
                        }
                    },
                    enabled = !termSearchBusy && internetQuery.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) { Text("ШУКАТИ") }
            }
            Text(termSearchStatus, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f), fontSize = 10.sp)
            termSearchResults.forEachIndexed { index, item ->
                Column(
                    modifier = Modifier.fillMaxWidth().clickable {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url))) }
                            .onFailure { termSearchStatus = "Не вдалося відкрити результат: ${it.message}" }
                    }.padding(vertical = 5.dp)
                ) {
                    Text("${index + 1}. ${item.title}", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, maxLines = 2)
                    if (item.snippet.isNotBlank()) Text(item.snippet, color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp, maxLines = 3)
                    Text(item.engine, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), fontSize = 9.sp)
                }
            }
            if (internetSourceStatuses.isNotEmpty()) {
                Text("ПІДСУМКИ ПОШУКОВИХ ДЖЕРЕЛ", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                internetSourceStatuses.forEach { source ->
                    val sourceLabel = when (source.status) {
                        SourceStatus.PENDING -> "Очікує запуску"
                        SourceStatus.SEARCHING -> "Виконується пошук…"
                        SourceStatus.COMPLETED -> "Завершено · ${source.resultCount} результатів"
                        SourceStatus.UNAVAILABLE -> "Немає результатів"
                        SourceStatus.ERROR -> "Помилка: ${source.errorMessage ?: "джерело недоступне"}"
                    }
                    Text("${source.sourceName}: $sourceLabel", color = if (source.status == SourceStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), fontSize = 10.sp)
                }
            }
            if (internetMatches.isNotEmpty()) {
                Text("ЗНАЙДЕНІ ПУБЛІЧНІ ЗОБРАЖЕННЯ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                internetMatches.forEachIndexed { index, item ->
                    Column(modifier = Modifier.fillMaxWidth().clickable {
                        val target = item.pageUrl ?: item.imageUrl
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                            .onFailure { error = "Не вдалося відкрити джерело: ${it.message}" }
                    }.padding(vertical = 6.dp)) {
                        AsyncImage(
                            model = item.preview,
                            contentDescription = "Знайдене публічне зображення",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(8.dp))
                        )
                        Text("${index + 1}. Візуальна схожість зображення: ${(item.similarity * 100).toInt()}%", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                        Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, maxLines = 2)
                        Text(item.pageUrl ?: item.imageUrl, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 9.sp, maxLines = 2)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("4. ПОРІВНЯННЯ ДВОХ ФОТО", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            Button(onClick = { comparisonPicker.launch(arrayOf("image/*")) }, enabled = !working, modifier = Modifier.fillMaxWidth()) { Text("ВИБРАТИ ДРУГЕ ФОТО") }
            if (comparisonBitmap != null || comparisonUri != null) {
                AsyncImage(
                    model = comparisonBitmap ?: comparisonUri,
                    contentDescription = "Попередній перегляд другого фото для порівняння",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            }
            Button(onClick = { runComparison() }, enabled = queryBitmap != null && comparisonBitmap != null && modelsReady && !working, modifier = Modifier.fillMaxWidth()) {
                Text("ПОРІВНЯТИ СХОЖІСТЬ")
            }

            comparisonReport?.let { report ->
                Spacer(Modifier.height(8.dp))
                Text("СХОЖІСТЬ: ${report.similarityPercent}%", color = MaterialTheme.colorScheme.primary, fontSize = 20.sp)
                Text(report.reliability, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                Text(report.explanation, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp)
                report.warnings.forEach { Text("• $it", color = MaterialTheme.colorScheme.error, fontSize = 11.sp) }
            }

            Spacer(Modifier.height(10.dp))
            Text(status, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }

            if (hits.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("РЕЗУЛЬТАТИ ЛОКАЛЬНОГО ПОШУКУ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                hits.forEachIndexed { index, hit ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                runCatching {
                                    val photoUri = Uri.parse(hit.photo.uri)
                                    val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(photoUri, "image/*")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(openIntent, "Відкрити знайдене фото"))
                                }.onFailure { openError ->
                                    error = "Не вдалося відкрити фото «${hit.photo.displayName}»: ${openError.message ?: "немає сумісної програми"}"
                                }
                            }
                            .padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AsyncImage(model = Uri.parse(hit.photo.uri), contentDescription = hit.photo.displayName, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(6.dp)))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(hit.photo.displayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
                            Text("Обличчя #${hit.face.faceIndex} · Схожість ${(hit.similarity * 100).roundToInt().coerceIn(0, 100)}%", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                            Text(hit.photo.uri, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 9.sp, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}

private fun requirePublicImageHost(host: String) {
    val normalized = host.lowercase().trimEnd('.')
    require(normalized.isNotBlank() && normalized !in setOf("localhost", "localhost.localdomain")) {
        "Заборонено завантажувати з локального хоста."
    }
    val addresses = java.net.InetAddress.getAllByName(normalized)
    require(addresses.isNotEmpty() && addresses.all { address ->
        val bytes = address.address
        val privateV4 = bytes.size == 4 && (
            (bytes[0].toInt() and 0xff) == 10 ||
            (bytes[0].toInt() and 0xff) == 127 ||
            ((bytes[0].toInt() and 0xff) == 169 && (bytes[1].toInt() and 0xff) == 254) ||
            ((bytes[0].toInt() and 0xff) == 172 && (bytes[1].toInt() and 0xff) in 16..31) ||
            ((bytes[0].toInt() and 0xff) == 192 && (bytes[1].toInt() and 0xff) == 168) ||
            (bytes[0].toInt() and 0xff) == 0
        )
        val uniqueLocalV6 = bytes.size == 16 && (bytes[0].toInt() and 0xfe) == 0xfc
        !address.isAnyLocalAddress && !address.isLoopbackAddress &&
            !address.isLinkLocalAddress && !address.isSiteLocalAddress &&
            !address.isMulticastAddress && !privateV4 && !uniqueLocalV6
    }) { "Завантаження з приватних або локальних IP-адрес заборонено." }
}

private fun downloadFaceBitmap(rawUrl: String): Bitmap {
    var currentUrl = URL(rawUrl)
    require(currentUrl.protocol.equals("https", ignoreCase = true)) {
        "Для безпечного завантаження дозволені лише HTTPS-посилання."
    }
    require(currentUrl.host.isNotBlank() && currentUrl.userInfo == null) { "Некоректне посилання." }
    requirePublicImageHost(currentUrl.host)

    var redirects = 0
    while (true) {
        val connection = (currentUrl.openConnection() as HttpURLConnection).apply {
            // Handle redirects ourselves so an HTTPS URL can never downgrade to HTTP.
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            requestMethod = "GET"
            // Use a normal mobile browser UA; many public image hosts reject app-specific
            // or empty user agents even when the image URL is publicly accessible.
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36")
            setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
        }
        try {
            connection.connect()
            val responseCode = connection.responseCode
            if (responseCode in 300..399) {
                require(redirects < 5) { "Забагато перенаправлень під час завантаження фото." }
                val location = connection.getHeaderField("Location")
                    ?: throw IllegalStateException("Сервер повернув перенаправлення без адреси.")
                val redirectedUrl = URL(currentUrl, location)
                require(redirectedUrl.protocol.equals("https", ignoreCase = true)) {
                    "Сервер перенаправив на незахищене HTTP-посилання. Завантаження скасовано."
                }
                require(redirectedUrl.host.isNotBlank() && redirectedUrl.userInfo == null) {
                    "Сервер повернув некоректну адресу перенаправлення."
                }
                requirePublicImageHost(redirectedUrl.host)
                currentUrl = redirectedUrl
                redirects++
                continue
            }

            require(responseCode in 200..299) {
                "Сервер повернув HTTP $responseCode."
            }
            val contentType = connection.contentType?.substringBefore(';')?.trim()?.lowercase()
            require(contentType in setOf("image/jpeg", "image/png", "image/webp")) {
                "За посиланням не знайдено прямий файл JPG, PNG або WebP (отримано: ${contentType ?: "невідомий тип"})."
            }
            val declaredLength = connection.contentLengthLong
            require(declaredLength <= 15L * 1024 * 1024) {
                "Фото завелике. Максимальний розмір — 15 МБ."
            }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 15 * 1024 * 1024) {
                        "Фото завелике. Максимальний розмір — 15 МБ."
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) {
                "Посилання не містить коректного зображення."
            }
            var sample = 1
            while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: throw IllegalStateException("Не вдалося декодувати фото за посиланням.")
        } finally {
            connection.disconnect()
        }
    }
}

private fun decodeFaceBitmap(context: Context, uri: Uri): Bitmap {
    val resolver = context.contentResolver
    // ImageDecoder supports modern gallery formats (HEIC/HEIF, AVIF, WebP) on Android 9+.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val source = ImageDecoder.createSource(resolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val maxDimension = 2048
            val scale = minOf(1.0, maxDimension.toDouble() / maxOf(info.size.width, info.size.height))
            if (scale < 1.0) {
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1)
                )
            }
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        ?: throw IllegalStateException("Не вдалося відкрити фото.")
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Вибраний файл не є растровим зображенням." }
    var sample = 1
    while (bounds.outWidth / sample > 2048 || bounds.outHeight / sample > 2048) sample *= 2
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalStateException("Не вдалося декодувати фото.")
}
