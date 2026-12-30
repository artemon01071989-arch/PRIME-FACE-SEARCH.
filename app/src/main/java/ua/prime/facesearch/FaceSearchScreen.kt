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
import androidx.core.content.FileProvider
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
import androidx.compose.material3.Checkbox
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
    val similarity: Double,
    val faceCount: Int
)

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
    var serpApiKey by remember { mutableStateOf("") }
    var internetConsent by remember { mutableStateOf(false) }
    var internetUploadConsent by remember { mutableStateOf(false) }
    var internetMatches by remember { mutableStateOf<List<InternetFaceMatch>>(emptyList()) }
    var savedInternetPhotos by remember { mutableStateOf<List<SavedInternetPhoto>>(emptyList()) }

    var indexedPhotos by remember { mutableStateOf<List<IndexedPhoto>>(emptyList()) }
    var restoringLibrary by remember { mutableStateOf(true) }
    var hits by remember { mutableStateOf<List<IndexedFaceSearchHit>>(emptyList()) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Оберіть еталонне фото та додайте фотографії для локального пошуку.") }

    LaunchedEffect(Unit) {
        savedInternetPhotos = withContext(Dispatchers.IO) {
            InternetResultStore.list(context.applicationContext)
        }
    }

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
            internetMatches = emptyList()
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
        internetMatches = emptyList()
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

    fun runInternetFaceSearch() {
        val reference = queryBitmap
        val apiKey = serpApiKey.trim()
        if (reference == null) { error = "Спочатку виберіть еталонне фото."; return }
        if (apiKey.isBlank()) { error = "Введіть API-ключ SerpApi. Ключ зберігається лише в пам’яті екрана."; return }
        if (!modelsReady) { error = "Моделі SCRFD-10G / AdaFace IR-50 ще не готові."; return }
        if (!internetConsent) { error = "Підтвердіть, що маєте право або згоду на порівняння знайдених зображень."; return }
        if (!internetUploadConsent) { error = "Підтвердіть передавання еталонного фото зовнішньому сервісу Google Lens через SerpApi."; return }
        if (working) return
        working = true
        error = null
        internetMatches = emptyList()
        status = "Створення еталонних векторів та зворотний пошук Google Lens…"
        scope.launch {
            try {
                val referenceFaces = withContext(Dispatchers.IO) {
                    LocalFaceAnalyzer.analyze(context.applicationContext, reference).faces
                }
                require(referenceFaces.isNotEmpty()) { "На еталонному фото не знайдено обличчя." }

                // SearchAggregator performs reverse-image discovery; it does not
                // create or compare face embeddings.
                val (candidates, sourceStatus) = SearchAggregator.searchByImage(reference, apiKey)
                if (candidates.isEmpty()) {
                    throw IllegalStateException(sourceStatus.errorMessage ?: "Google Lens не повернув візуальних кандидатів.")
                }
                status = "Google Lens повернув ${candidates.size} кандидатів. PublicImageSearch завантажує фото та порівнює AdaFace-вектори локально…"

                // PublicImageSearch downloads candidate images, runs SCRFD/AdaFace
                // on-device, and retains only candidates above the cosine threshold.
                val verified = PublicImageSearch.compareCandidates(
                    candidates = candidates,
                    referenceEmbeddings = referenceFaces.map { it.embedding },
                    context = context.applicationContext,
                    threshold = 0.50,
                    maxCandidates = 50
                )
                internetMatches = verified.mapNotNull { item ->
                    val preview = item.thumbnail ?: return@mapNotNull null
                    InternetFaceMatch(
                        imageUrl = item.url,
                        pageUrl = item.pageUrl.takeIf { it.startsWith("https://", ignoreCase = true) },
                        title = item.pageTitle,
                        preview = preview,
                        similarity = item.similarity ?: 0.0,
                        faceCount = item.faceCount
                    )
                }
                status = "Зворотний пошук завершено: Google Lens повернув ${candidates.size} кандидатів; PublicImageSearch перевірив до ${minOf(candidates.size, 50)} зображень локально; знайдено ${internetMatches.size} результатів із косинусною схожістю ≥ 0,50. Це не підтвердження особи й не повне сканування інтернету."
            } catch (e: OutOfMemoryError) {
                error = "Недостатньо пам’яті для перевірки інтернет-результатів. Спробуйте фото меншого розміру."
                status = "Інтернет-пошук перервано."
            } catch (e: Exception) {
                error = "${e.javaClass.simpleName}: ${e.message ?: "Не вдалося виконати зворотний пошук."}"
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
            // Keep the search action tappable so missing prerequisites produce
            // a visible explanation instead of a button that appears broken.
            Button(onClick = { runFaceSearch() }, enabled = !working, modifier = Modifier.fillMaxWidth()) {
                Text(if (working) "АНАЛІЗУЮ…" else "ЗНАЙТИ ОБЛИЧЧЯ")
            }
            val searchBlockReason = when {
                working -> "Триває обробка фото…"
                restoringLibrary -> "Зачекайте: відновлюється локальна база фотографій."
                queryBitmap == null -> "Спочатку виберіть еталонне фото вище."
                preparingModels -> "Зачекайте: готуються моделі розпізнавання."
                !modelsReady -> "Моделі не готові. Перевірте повідомлення про стан моделей вище."
                indexedPhotos.isEmpty() -> "Додайте фото до локальної бази — без них порівнювати збіги ні з чим."
                else -> "Готово до локального пошуку."
            }
            Text(
                searchBlockReason,
                color = if (queryBitmap != null && modelsReady && !restoringLibrary && indexedPhotos.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                fontSize = 11.sp
            )

            Spacer(Modifier.height(12.dp))
            Spacer(Modifier.height(14.dp))
            Text("3. БІОМЕТРИЧНИЙ ПОШУК В ІНТЕРНЕТІ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
            Text(
                "Еталонне фото передається SerpApi для Google Lens; знайдені зображення аналізуються SCRFD + AdaFace локально на телефоні. SerpApi вказує, що завантажені файли можуть зберігатися до 30 днів для налагодження; image_id діє 10 хвилин. Безкоштовний тариф: 250 пошуків на місяць; кожен успішний пошук Google Lens витрачає 1 пошук. Саме завантаження фото безкоштовне. API-ключ не зберігається після закриття екрана.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                fontSize = 10.sp
            )
            OutlinedTextField(
                value = serpApiKey,
                onValueChange = { serpApiKey = it },
                label = { Text("SerpApi API key") },
                singleLine = true,
                enabled = !working,
                modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = internetConsent, onCheckedChange = { internetConsent = it }, enabled = !working)
                Text("Маю право або згоду на біометричне порівняння знайдених фотографій.", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
            }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked = internetUploadConsent, onCheckedChange = { internetUploadConsent = it }, enabled = !working)
                Text("Дозволяю передати еталонне фото SerpApi / Google Lens для зворотного пошуку.", color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp)
            }
            Button(
                onClick = { runInternetFaceSearch() },
                enabled = !working && queryBitmap != null && modelsReady,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (working) "ПОШУК І БІОМЕТРИЧНА ПЕРЕВІРКА…" else "ШУКАТИ МОЄ ОБЛИЧЧЯ В ІНТЕРНЕТІ") }
            if (internetMatches.isNotEmpty()) {
                Text("ІНТЕРНЕТ-ЗБІГИ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                internetMatches.forEachIndexed { index, item ->
                    Column(
                        modifier = Modifier.fillMaxWidth().clickable {
                            val target = item.pageUrl ?: item.imageUrl
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                                .onFailure { error = "Не вдалося відкрити джерело: ${it.message}" }
                        }.padding(vertical = 6.dp)
                    ) {
                        AsyncImage(
                            model = item.preview,
                            contentDescription = "Знайдене публічне фото",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(8.dp))
                        )
                        Text(
                            "${index + 1}. Косинусна схожість: ${"%.3f".format(item.similarity)} · облич: ${item.faceCount}",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp
                        )
                        Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, maxLines = 2)
                        Text(item.pageUrl ?: item.imageUrl, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 9.sp, maxLines = 2)
                        val alreadySaved = savedInternetPhotos.any { it.sourceUrl == item.imageUrl }
                        Button(
                            onClick = {
                                if (working || alreadySaved) return@Button
                                working = true
                                error = null
                                scope.launch {
                                    try {
                                        val saved = withContext(Dispatchers.IO) {
                                            val fullImage = downloadFaceBitmap(item.imageUrl)
                                            try {
                                                InternetResultStore.save(
                                                    context = context.applicationContext,
                                                    bitmap = fullImage,
                                                    sourceUrl = item.imageUrl,
                                                    pageUrl = item.pageUrl.orEmpty(),
                                                    title = item.title,
                                                    similarity = item.similarity,
                                                    faceCount = item.faceCount
                                                )
                                            } finally {
                                                if (!fullImage.isRecycled) fullImage.recycle()
                                            }
                                        }
                                        savedInternetPhotos = withContext(Dispatchers.IO) {
                                            InternetResultStore.list(context.applicationContext)
                                        }
                                        status = "Фото збережено в особисту галерею PRIME FACE SEARCH: ${saved.title}"
                                    } catch (e: Exception) {
                                        error = "Не вдалося зберегти фото: ${e.message ?: "помилка завантаження"}"
                                    } finally {
                                        working = false
                                    }
                                }
                            },
                            enabled = !working && !alreadySaved,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (alreadySaved) "ЗБЕРЕЖЕНО" else "ЗАВАНТАЖИТИ ТА ЗБЕРЕГТИ ФОТО")
                        }
                    }
                }
            }

            if (savedInternetPhotos.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("МОЇ ЗБЕРЕЖЕНІ ІНТЕРНЕТ-ФОТО", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                savedInternetPhotos.forEach { saved ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AsyncImage(
                            model = saved.imageFile,
                            contentDescription = saved.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(76.dp).clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    runCatching {
                                        val uri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            saved.imageFile
                                        )
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(uri, "image/jpeg")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "Відкрити збережене фото"))
                                    }.onFailure { error = "Не вдалося відкрити збережене фото: ${it.message}" }
                                }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(saved.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp, maxLines = 2)
                            Text("Схожість: ${"%.3f".format(saved.similarity)} · облич: ${saved.faceCount}", color = MaterialTheme.colorScheme.primary, fontSize = 10.sp)
                            Text("Збережено локально", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f), fontSize = 9.sp)
                        }
                    }
                }
            }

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

internal fun downloadFaceBitmap(rawUrl: String): Bitmap {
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
