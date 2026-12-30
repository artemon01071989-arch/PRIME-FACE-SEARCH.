package ua.prime.facesearch

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import java.net.HttpURLConnection
import java.net.URL

@Composable
fun FaceSearchScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library = remember { PhotoLibrary() }

    var modelsReady by remember { mutableStateOf(FaceModelManager.status(context).ready) }
    var modelMessage by remember { mutableStateOf("Перевірка та підготовка моделей RetinaFace / ArcFace…") }
    var preparingModels by remember { mutableStateOf(true) }

    var queryUri by remember { mutableStateOf<Uri?>(null) }
    var imageUrl by remember { mutableStateOf("") }
    var serpApiKey by remember { mutableStateOf(SerpApiKeyStore.load(context).orEmpty()) }
    var onlineCandidates by remember { mutableStateOf<List<SearchResultItem>>(emptyList()) }
    var onlineFaceMatches by remember { mutableStateOf<List<OnlineFaceMatch>>(emptyList()) }
    var onlineScanReport by remember { mutableStateOf<OnlineFaceScanReport?>(null) }
    var pendingMediaDownload by remember { mutableStateOf<Pair<ByteArray, String>?>(null) }
    var queryBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var queryAnalysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var comparisonUri by remember { mutableStateOf<Uri?>(null) }
    var comparisonBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var comparisonAnalysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var comparisonReport by remember { mutableStateOf<FaceComparisonReport?>(null) }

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
                FaceModelManager.installBundledModels(context.applicationContext)
            }
            modelsReady = result.ready
            modelMessage = if (result.ready) "RetinaFace і ArcFace готові до роботи." else result.error ?: "Моделі не готові."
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
                status = "Відновлено ArcFace-індекс: ${restored.size} фото, ${restored.sumOf { it.faceCount }} облич."
            }
            if (incompatibleVectors > 0) {
                status = "Пропущено $incompatibleVectors старих векторів SFace: вони несумісні з ArcFace. Повторно додайте ці фото до локальної бази."
            }
        } catch (e: Exception) {
            error = "Не вдалося відновити зашифрований індекс: ${e.message ?: "невідома помилка"}"
        } finally {
            restoringLibrary = false
        }
    }

    val mediaSaveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pending = pendingMediaDownload
        if (uri != null && pending != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { output ->
                            output.write(pending.first)
                        } ?: throw IllegalStateException("Не вдалося відкрити файл для збереження.")
                    }
                    status = "Медіафайл збережено у вибране місце."
                } catch (e: Exception) {
                    error = e.message ?: "Не вдалося зберегти медіафайл."
                } finally {
                    pendingMediaDownload = null
                }
            }
        } else {
            pendingMediaDownload = null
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
            onlineFaceMatches = emptyList()
            onlineScanReport = null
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

    fun runOnlineSearch() {
        val referenceBitmap = queryBitmap
        val apiKey = serpApiKey.trim()
        if (referenceBitmap == null) {
            error = "Спочатку виберіть еталонне фото."
            return
        }
        if (!modelsReady) {
            error = "Модель RetinaFace ще не готова для виділення обличчя з еталонного фото."
            return
        }
        if (apiKey.isBlank()) {
            error = "Для пошуку публічних фото через Google Lens потрібен ключ SerpApi. Додайте та збережіть його нижче."
            status = "Інтернет-пошук не запущено: відсутній ключ SerpApi."
            return
        }
        if (working) return
        working = true
        error = null
        onlineCandidates = emptyList()
        onlineFaceMatches = emptyList()
        onlineScanReport = null
        status = "1/3 Аналіз еталонного обличчя…"
        scope.launch {
            try {
                val (queryEmbeddings, primaryFace) = withContext(Dispatchers.IO) {
                    val referenceAnalysis = LocalFaceAnalyzer.analyze(context.applicationContext, referenceBitmap)
                    check(referenceAnalysis.faces.isNotEmpty()) {
                        "RetinaFace не виявив обличчя на еталонному фото. Пошук не запускався."
                    }
                    // Use the largest face for Lens discovery, but retain every reference
                    // embedding for the independent on-device biometric comparison.
                    val primary = referenceAnalysis.faces.maxByOrNull { it.width * it.height }
                        ?: error("Не вдалося вибрати основне обличчя.")
                    referenceAnalysis.faces.map { it.embedding } to primary
                }
                val visualCandidates = if (apiKey.isBlank()) {
                    emptyList()
                } else {
                    withContext(Dispatchers.IO) {
                        SerpApiClient.searchByFace(referenceBitmap, primaryFace, apiKey)
                    }
                }
                status = "2/4 Підключення до публічного індексу…"
                var pagesQueued = 0
                var pagesSkipped = 0
                var indexError: String? = null
                val indexReady = try {
                    withContext(Dispatchers.IO) {
                        PublicFaceIndexClient.initialize(context.applicationContext)
                    }
                    true
                } catch (e: Exception) {
                    indexError = e.message ?: "Публічний індекс тимчасово недоступний."
                    false
                }
                val seedPages = visualCandidates.mapNotNull { item ->
                    if (item.type == SearchResultType.PHOTO) item.snippet else item.url.takeIf { item.type == SearchResultType.PAGE }
                }.filter { it?.startsWith("https://", true) == true }.filterNotNull().distinct().take(5)
                val discoveredPageMedia = mutableListOf<SearchResultItem>()
                status = "2/4 Аналіз публічних сторінок та отримання медіафайлів…"
                withContext(Dispatchers.IO) {
                    for (pageUrl in seedPages) {
                        // Page media discovery works independently of the optional index backend.
                        // It discovers public media URLs only; it does not compare face embeddings.
                        runCatching { PublicPageInspector.inspect(pageUrl) }
                            .onSuccess { page ->
                                discoveredPageMedia += page.media.map { media ->
                                    when (media.type) {
                                        PublicMediaType.IMAGE -> SearchResultItem(
                                            url = media.url,
                                            title = media.title.ifBlank { page.title.ifBlank { "Публічне фото" } },
                                            source = "PUBLIC PAGE",
                                            type = SearchResultType.PHOTO,
                                            snippet = page.finalUrl
                                        )
                                        PublicMediaType.VIDEO -> SearchResultItem(
                                            url = media.url,
                                            title = media.title.ifBlank { page.title.ifBlank { "Публічне відео" } },
                                            source = "PUBLIC PAGE VIDEO",
                                            type = SearchResultType.VIDEO,
                                            snippet = media.thumbnailUrl
                                        )
                                    }
                                }
                            }
                        if (indexReady) {
                            try {
                                PublicFaceIndexClient.crawlPage(context.applicationContext, pageUrl)
                                pagesQueued++
                            } catch (_: Exception) {
                                pagesSkipped++
                            }
                        }
                    }
                }
                if (!indexReady) pagesSkipped = seedPages.size
                status = "3/4 Отримання публічних фотографій…"
                val indexedImages = if (indexReady) try {
                    withContext(Dispatchers.IO) {
                        PublicFaceIndexClient.pendingImages(context.applicationContext, 100)
                    }
                } catch (e: Exception) {
                    indexError = e.message ?: "Отримання фото з індексу не вдалося."
                    emptyList()
                } else emptyList()
                val indexedCandidates = indexedImages.map { image ->
                    SearchResultItem(
                        url = image.imageUrl,
                        title = "Фото з публічного індексу",
                        source = "PRIME FACE INDEX",
                        type = SearchResultType.PHOTO,
                        snippet = image.sourcePageUrl
                    )
                }
                val candidates = (
                    visualCandidates.filter { it.type == SearchResultType.PHOTO || it.type == SearchResultType.VIDEO } +
                        discoveredPageMedia + indexedCandidates
                    ).distinctBy { it.url.lowercase().trimEnd('/') }
                onlineCandidates = candidates
                check(candidates.isNotEmpty()) {
                    "Індекс ще не містить доступних фото. Спробуйте інші результати або сторінки."
                }
                status = "4/4 Біометричне порівняння облич на телефоні…"
                val report = withContext(Dispatchers.IO) {
                    OnlineFaceMatcher.scan(
                        context = context.applicationContext,
                        candidates = candidates,
                        queryEmbeddings = queryEmbeddings,
                        threshold = 0.50
                    )
                }
                onlineScanReport = report
                onlineFaceMatches = report.matches
                val discoveredPhotos = discoveredPageMedia.count { it.type == SearchResultType.PHOTO }
                val discoveredVideos = discoveredPageMedia.count { it.type == SearchResultType.VIDEO }
                status = OnlineFaceMatcher.diagnosticMessage(report, threshold = 0.50) +
                    " Сторінок додано: $pagesQueued, пропущено: $pagesSkipped; фото зі сторінок: $discoveredPhotos; відео: $discoveredVideos; фото з індексу: ${indexedCandidates.size}." +
                    (indexError?.let { " Помилка індексу: $it" } ?: "")
            } catch (e: Exception) {
                error = e.message ?: "Помилка біометричного інтернет-пошуку."
                status = "Інтернет-пошук не завершився."
            } finally {
                working = false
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
        onlineFaceMatches = emptyList()
            onlineScanReport = null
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
            error = "Моделі RetinaFace / ArcFace ще не готові. Перевірте розділ «Моделі»."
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
                    status = "RetinaFace не виявив обличчя на еталонному фото. Спробуйте чіткіше фото з видимим обличчям."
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

    fun runComparison() {
        val first = queryBitmap
        val second = comparisonBitmap
        if (first == null || second == null) {
            error = "Оберіть обидва фото для порівняння."
            return
        }
        if (!modelsReady) {
            error = "Моделі RetinaFace / ArcFace ще не готові."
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
            Text("Аналіз виконується на пристрої через ONNX Runtime RetinaFace + ArcFace. Фото не надсилаються на сервер.", color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Text(if (preparingModels) "Підготовка моделей…" else modelMessage, color = if (modelsReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, fontSize = 12.sp)
            if (!modelsReady && !preparingModels) {
                Button(onClick = {
                    scope.launch {
                        preparingModels = true
                        try {
                            val result = withContext(Dispatchers.IO) { FaceModelManager.installBundledModels(context.applicationContext) }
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
            queryBitmap?.let { bitmap ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Еталонне фото для пошуку",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(160.dp).clip(RoundedCornerShape(8.dp))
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
            Text("2. БІОМЕТРИЧНИЙ ПОШУК ПУБЛІЧНИХ ФОТОГРАФІЙ", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            OutlinedTextField(
                value = serpApiKey,
                onValueChange = { serpApiKey = it },
                label = { Text("Приватний ключ SerpApi") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                enabled = !working,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        runCatching { SerpApiKeyStore.save(context, serpApiKey) }
                            .onSuccess { status = "Ключ SerpApi збережено в зашифрованому сховищі Android." }
                            .onFailure { error = it.message ?: "Не вдалося зберегти ключ." }
                    },
                    enabled = !working && serpApiKey.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) { Text("ЗБЕРЕГТИ КЛЮЧ") }
                Button(
                    onClick = {
                        SerpApiKeyStore.clear(context)
                        serpApiKey = ""
                        status = "Збережений ключ SerpApi видалено з цього пристрою."
                    },
                    enabled = !working,
                    modifier = Modifier.weight(1f)
                ) { Text("ВИДАЛИТИ КЛЮЧ") }
            }
            Text(
                "RetinaFace виділяє обличчя з еталонного фото, а SerpApi / Google Lens використовує його як зразок для зворотного візуального пошуку публічних зображень. Знайдені фото показуються як кандидати з посиланнями на джерела; біометричне підтвердження особи та відсоток біометричного збігу для інтернет-фото не обчислюються. Еталонне фото передається SerpApi; сервіс може зберігати завантаження до 30 днів.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                fontSize = 10.sp
            )
            Button(
                onClick = { runOnlineSearch() },
                enabled = queryBitmap != null && modelsReady && !working,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (working) "ПОШУК ЗОБРАЖЕНЬ…" else "ШУКАТИ ПУБЛІЧНІ ЗОБРАЖЕННЯ") }
            Spacer(Modifier.height(12.dp))
            Text("3. БІОМЕТРИЧНА ПЕРЕВІРКА РЕЗУЛЬТАТІВ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
            Text(
                "Нижче відображаються кандидатні фото та результати локального порівняння облич RetinaFace + ArcFace. Відсоток — косинусна схожість, а не підтвердження особи.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                fontSize = 11.sp
            )
            if (onlineScanReport == null) {
                Text(
                    when {
                        working -> status
                        queryBitmap == null -> "Очікує еталонне фото."
                        !modelsReady -> "Очікує готовності моделей RetinaFace / ArcFace."
                        serpApiKey.isBlank() -> "Додайте ключ SerpApi, щоб отримати кандидатні зображення з Google Lens."
                        else -> "Готово до пошуку. Після запуску тут з’являться публічні фото-кандидати та доступні сторінки-джерела."
                    },
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.sp
                )
            } else {
                val report = onlineScanReport!!
                Text(
                    "Результати: ${report.candidatesReceived} кандидатів · ${report.photoCandidates} фото · ${report.candidatesScanned} завантажено й проаналізовано · ${report.candidatesWithFaces} з обличчями · ${report.candidatesWithoutFaces} без облич · ${report.belowThreshold} нижче порога · ${report.downloadFailures} помилок завантаження · ${report.analysisFailures} помилок аналізу · ${report.skippedPages} сторінок без фото. " +
                        report.downloadFailureReasons.firstOrNull()?.let { "Приклад помилки завантаження: $it" }.orEmpty(),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.sp
                )
                Text(
                    "Найвища косинусна схожість серед розпізнаних облич: ${report.bestSimilarity?.let { "${(it * 100).roundToInt()}%" } ?: "не обчислена"} · поріг показу збігу: 50%. Це технічна оцінка, не ймовірність особи.",
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                    fontSize = 11.sp
                )
            }
            if (onlineCandidates.isNotEmpty()) {
                Text("ЗНАЙДЕНІ ПУБЛІЧНІ ЗОБРАЖЕННЯ: ${onlineCandidates.size}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                onlineCandidates.forEach { item ->
                    val match = onlineFaceMatches.firstOrNull { it.result.url == item.url }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            val target = if (item.type == SearchResultType.VIDEO) item.url else (item.snippet ?: item.url)
                            runCatching {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target))
                                if (item.type == SearchResultType.VIDEO) intent.setDataAndType(Uri.parse(target), "video/*")
                                context.startActivity(intent)
                            }.onFailure { error = "Не вдалося відкрити медіафайл або джерело: ${it.message ?: "невідома помилка"}" }
                        }.padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (item.type == SearchResultType.PHOTO) {
                            AsyncImage(
                                model = match?.displayImageUrl ?: item.url,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(88.dp).clip(RoundedCornerShape(7.dp))
                            )
                        } else if (item.type == SearchResultType.VIDEO && item.snippet?.startsWith("https://", true) == true) {
                            AsyncImage(
                                model = item.snippet,
                                contentDescription = "Обкладинка відео: ${item.title}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(88.dp).clip(RoundedCornerShape(7.dp))
                            )
                        } else {
                            Card(modifier = Modifier.size(88.dp), shape = RoundedCornerShape(7.dp)) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.Center) {
                                    Text(if (item.type == SearchResultType.VIDEO) "VIDEO" else "WEB", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, maxLines = 3)
                            if (match != null) {
                                Text(
                                    "Візуальний кандидат · біометричний збіг не підтверджувався",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 10.sp
                                )
                            } else {
                                Text(
                                    when (item.type) {
                                        SearchResultType.PHOTO -> "Публічне фото · візуальний кандидат, не підтвердження особи"
                                        SearchResultType.VIDEO -> "Публічне відео · відкривається окремим програвачем"
                                        else -> "Публічна сторінка-джерело"
                                    },
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                    fontSize = 10.sp
                                )
                            }
                            Text(item.source, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 9.sp, maxLines = 1)
                            if (item.type == SearchResultType.PHOTO || item.type == SearchResultType.VIDEO) {
                                Button(
                                    onClick = {
                                        if (working) return@Button
                                        working = true
                                        error = null
                                        scope.launch {
                                            try {
                                                val downloaded = withContext(Dispatchers.IO) {
                                                    PublicPageInspector.downloadPublicMedia(item.url)
                                                }
                                                pendingMediaDownload = downloaded
                                                val extension = when (downloaded.second) {
                                                    "image/jpeg" -> "jpg"
                                                    "image/png" -> "png"
                                                    "image/webp" -> "webp"
                                                    "video/mp4" -> "mp4"
                                                    "video/webm" -> "webm"
                                                    else -> "bin"
                                                }
                                                mediaSaveLauncher.launch("PRIME-FACE-SEARCH-${System.currentTimeMillis()}.$extension")
                                            } catch (e: Exception) {
                                                error = e.message ?: "Не вдалося завантажити медіафайл."
                                            } finally {
                                                working = false
                                            }
                                        }
                                    },
                                    enabled = !working,
                                    modifier = Modifier.padding(top = 4.dp)
                                ) { Text("ЗБЕРЕГТИ ФАЙЛ", fontSize = 9.sp) }
                            }
                        }
                    }
                }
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

private fun downloadFaceBitmap(rawUrl: String): Bitmap {
    var currentUrl = URL(rawUrl)
    require(currentUrl.protocol.equals("https", ignoreCase = true)) {
        "Для безпечного завантаження дозволені лише HTTPS-посилання."
    }
    require(currentUrl.host.isNotBlank() && currentUrl.userInfo == null) { "Некоректне посилання." }

    var redirects = 0
    while (true) {
        val connection = (currentUrl.openConnection() as HttpURLConnection).apply {
            // Handle redirects ourselves so an HTTPS URL can never downgrade to HTTP.
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "PRIME-FACE-SEARCH/1.0")
            setRequestProperty("Accept", "image/jpeg,image/png,image/webp")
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
