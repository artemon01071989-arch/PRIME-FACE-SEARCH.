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
    var onlineFaceMatches by remember { mutableStateOf<List<OnlineFaceMatch>>(emptyList()) }
    var onlineScanReport by remember { mutableStateOf<OnlineFaceScanReport?>(null) }
    var queryBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var queryAnalysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var comparisonUri by remember { mutableStateOf<Uri?>(null) }
    var comparisonBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var comparisonAnalysis by remember { mutableStateOf<LocalFaceAnalysis?>(null) }
    var comparisonReport by remember { mutableStateOf<FaceComparisonReport?>(null) }
    var exactImageDuplicate by remember { mutableStateOf(false) }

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
                status = "Пропущено $incompatibleVectors векторів із несумісною версією моделі або SHA-256. Повторно проіндексуйте ці локальні фото."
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
            onlineFaceMatches = emptyList()
            onlineScanReport = null
            comparisonReport = null
            exactImageDuplicate = false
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
        if (apiKey.isBlank()) {
            error = "Введіть і збережіть приватний ключ SerpApi."
            return
        }
        if (!modelsReady) {
            error = "Моделі RetinaFace / ArcFace ще не готові."
            return
        }
        if (working) return
        working = true
        error = null
        onlineFaceMatches = emptyList()
        onlineScanReport = null
        status = "1/3 Аналіз еталонного обличчя…"
        scope.launch {
            try {
                val report = withContext(Dispatchers.IO) {
                    val referenceAnalysis = LocalFaceAnalyzer.analyze(context.applicationContext, referenceBitmap)
                    check(referenceAnalysis.faces.isNotEmpty()) {
                        "RetinaFace не виявив обличчя на еталонному фото. Інтернет-пошук не запускався."
                    }
                    val candidates = SerpApiClient.searchByImage(referenceBitmap, apiKey)
                    check(candidates.isNotEmpty()) {
                        "Пошуковий індекс не повернув кандидатних зображень. Біометрична перевірка не проводилася."
                    }
                    OnlineFaceMatcher.scan(
                        context = context.applicationContext,
                        candidates = candidates,
                        queryEmbeddings = referenceAnalysis.faces.map { it.embedding },
                        threshold = CalibrationConfig.load(context.applicationContext).similarityThreshold.toDouble()
                    )
                }
                onlineScanReport = report
                onlineFaceMatches = report.matches
                status = if (report.matches.isEmpty()) {
                    "Біометричних збігів не знайдено. Перевірено фото: ${report.candidatesScanned}; з обличчями: ${report.candidatesWithFaces}; без облич: ${report.candidatesWithoutFaces}; помилок завантаження: ${report.downloadFailures}. Порогова косинусна схожість — ${"%.2f".format(CalibrationConfig.load(context.applicationContext).similarityThreshold)}."
                } else {
                    "Знайдено ${report.matches.size} кандидатів із біометричною схожістю вище порога. Перевірено фото: ${report.candidatesScanned}; з обличчями: ${report.candidatesWithFaces}. Переглянь джерела вручну."
                }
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
        exactImageDuplicate = false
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
            exactImageDuplicate = false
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
                                            IndexedFace(face.index, face.x, face.y, face.width, face.height, face.confidence, face.embedding, face.modelSha256)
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
                        FaceSearchEngine.rankAll(
                            library,
                            analysis.faces.map { it.embedding },
                            topK = 100,
                            expectedModelSha256 = CalibrationConfig.load(context.applicationContext).embeddingProfileId()
                        )
                    }
                    hits = found
                    val aboveProvisionalCutoff = found.count { it.similarity >= CalibrationConfig.load(context.applicationContext).similarityThreshold }
                    status = if (found.isEmpty()) {
                        "У локальній бібліотеці немає сумісних індексованих векторів для ранжування."
                    } else {
                        "Облич на еталонному фото: ${analysis.faces.size}. Найближчих кандидатів у локальній бібліотеці: ${found.size}; вище поточного порога ${"%.2f".format(CalibrationConfig.load(context.applicationContext).similarityThreshold)}: ${aboveProvisionalCutoff}. Поріг не відкалібрований; оцінка не підтверджує особу."
                    }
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
            exactImageDuplicate = false
            try {
                val identicalPixels = withContext(Dispatchers.Default) {
                    first.width == second.width && first.height == second.height && first.sameAs(second)
                }
                if (identicalPixels) {
                    exactImageDuplicate = true
                    comparisonAnalysis = null
                    comparisonReport = null
                    status = "Зображення ідентичні: однакові розміри та пікселі після декодування. Це точний збіг вмісту зображень, а не біометрична оцінка."
                    return@launch
                }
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

            Spacer(Modifier.height(16.dp))
            Text("ПОРІВНЯТИ ДВА ЛОКАЛЬНІ ФОТО", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
            Text(
                "Оберіть друге фото. Обидва зображення аналізуються локально на телефоні; на екрані буде показано алгоритмічний бал схожості.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                fontSize = 11.sp
            )
            Button(
                onClick = { comparisonPicker.launch(arrayOf("image/*")) },
                enabled = !working,
                modifier = Modifier.fillMaxWidth()
            ) { Text("ВИБРАТИ ДРУГЕ ФОТО") }
            comparisonBitmap?.let { bitmap ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Друге фото для локального порівняння",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(160.dp).clip(RoundedCornerShape(8.dp))
                )
            }
            Button(
                onClick = { runComparison() },
                enabled = queryBitmap != null && comparisonBitmap != null && modelsReady && !working,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (working) "ПОРІВНЯННЯ…" else "ПОРІВНЯТИ ОБЛИЧЧЯ") }
            if (exactImageDuplicate) {
                Spacer(Modifier.height(8.dp))
                Text("ТОЧНИЙ ЗБІГ ЗОБРАЖЕНЬ: 100%", color = MaterialTheme.colorScheme.primary, fontSize = 18.sp)
                Text("Піксельний вміст і розміри двох декодованих зображень однакові. Біометричний алгоритм для цього висновку не використовувався.", color = MaterialTheme.colorScheme.onSurface, fontSize = 11.sp)
            }
            comparisonReport?.let { report ->
                Spacer(Modifier.height(8.dp))
                Text(
                    "АЛГОРИТМІЧНА СХОЖІСТЬ: ${report.similarityPercent}%",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 18.sp
                )
                Text(
                    "Виявлено облич: фото 1 — ${report.faceCount1}; фото 2 — ${report.faceCount2}. Якість: ${report.qualityScore1}% / ${report.qualityScore2}%.",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.sp
                )
                Text(
                    "Оцінка надійності алгоритму: ${report.reliability}",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.sp
                )
                Text(report.explanation, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f), fontSize = 10.sp)
                report.warnings.forEach { warning ->
                    Text("• $warning", color = MaterialTheme.colorScheme.error, fontSize = 10.sp)
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("2. ПОШУК ЦЬОГО ФОТО В ІНТЕРНЕТІ", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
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
                "SerpApi / Google Lens знаходить лише кандидатні фото. Далі кожне фото завантажується, RetinaFace шукає обличчя, а ArcFace порівнює вектори на цьому телефоні. У галереї показуються тільки фото з косинусною схожістю від 0,50. Це алгоритмічний бал, не ймовірність особи. Еталонне фото передається SerpApi; сервіс може зберігати завантаження до 30 днів.",
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                fontSize = 10.sp
            )
            Button(
                onClick = { runOnlineSearch() },
                enabled = queryBitmap != null && serpApiKey.isNotBlank() && modelsReady && !working,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (working) "ПЕРЕВІРКА ОБЛИЧ…" else "ШУКАТИ ОБЛИЧЧЯ В ІНТЕРНЕТІ") }
            onlineScanReport?.let { report ->
                Text(
                    "БІОМЕТРИЧНА ПЕРЕВІРКА: ${report.candidatesScanned} фото · ${report.candidatesWithFaces} з обличчями · ${report.candidatesWithoutFaces} без облич · ${report.downloadFailures} помилок · ${report.skippedPages} сторінок без фото пропущено",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 10.sp
                )
            }
            if (onlineFaceMatches.isNotEmpty()) {
                Text("КАНДИДАТИ ЗІ ЗБІГОМ ОБЛИЧЧЯ: ${onlineFaceMatches.size}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                onlineFaceMatches.chunked(3).forEach { rowItems ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        rowItems.forEach { match ->
                            val item = match.result
                            Column(
                                modifier = Modifier.weight(1f).clickable {
                                    val target = item.snippet ?: item.url
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
                                    }.onFailure { error = "Не вдалося відкрити джерело: ${it.message ?: "невідома помилка"}" }
                                }
                            ) {
                                AsyncImage(
                                    model = item.url,
                                    contentDescription = item.title,
                                    modifier = Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(7.dp))
                                )
                                Text(item.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 10.sp, maxLines = 2)
                                Text(
                                    "Обличчя #${match.matchedFaceIndex} · косинус ${(match.similarity * 100).roundToInt()}%",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 9.sp,
                                    maxLines = 2
                                )
                                Text(item.source, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 9.sp, maxLines = 1)
                            }
                        }
                        repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(status, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }

            if (hits.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("НАЙБЛИЖЧІ КАНДИДАТИ З ЛОКАЛЬНОЇ ФОТОТЕКИ", color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                Text("Список ранжовано за косинусною схожістю. Значення нижче 0,50 — лише кандидати; сам бал не є ймовірністю або підтвердженням особи.", color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f), fontSize = 10.sp)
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
                            Text(
                                "Обличчя #${hit.face.faceIndex} · косинус ${(hit.similarity * 100).roundToInt()}% · ${if (hit.similarity >= CalibrationConfig.load(context.applicationContext).similarityThreshold) "вище попереднього порога" else "нижче порога — кандидат"}",
                                color = if (hit.similarity >= CalibrationConfig.load(context.applicationContext).similarityThreshold) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                                fontSize = 11.sp
                            )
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
