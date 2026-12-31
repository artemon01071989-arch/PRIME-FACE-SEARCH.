package ua.prime.facesearch

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class StoredFaceEmbedding(
    val id: String,
    val label: String,
    val sourceDescription: String,
    val createdAtMillis: Long,
    val vector: FloatArray,
    val modelId: String = "legacy-unknown",
    val modelSha256: String = "legacy-unknown"
)

data class FaceSearchHit(
    val face: StoredFaceEmbedding,
    val cosineSimilarity: Double
)

/**
 * Stores only user-enrolled local face vectors. The file is encrypted with an
 * AES-256-GCM key that is generated and retained by Android Keystore.
 */
object EncryptedFaceEmbeddingStore {
    private const val KEY_ALIAS = "prime_face_search_embeddings_v1"
    private const val FILE_NAME = "face_embeddings.enc"
    private const val FILE_MAGIC = 0x50465345 // PFSE
    private const val FORMAT_VERSION = 3
    private const val ACTIVE_MODEL_ID = "insightface-w600k-mbf-arcface-v1"
    private const val LEGACY_MODEL_ID = "legacy-unknown"
    private const val MAX_RECORDS = 5000
    private const val MAX_LABEL_LENGTH = 256
    private const val MAX_VECTOR_LENGTH = 512
    private const val ARCFACE_VECTOR_LENGTH = 512
    private val aadV1 = "PRIME_FACE_SEARCH|encrypted-face-store|v1".toByteArray(Charsets.UTF_8)
    private val aadV2 = "PRIME_FACE_SEARCH|encrypted-face-store|v2".toByteArray(Charsets.UTF_8)
    private val aadV3 = "PRIME_FACE_SEARCH|encrypted-face-store|v3".toByteArray(Charsets.UTF_8)

    fun enroll(
        context: Context,
        label: String,
        sourceDescription: String,
        vector: FloatArray
    ): StoredFaceEmbedding {
        require(label.isNotBlank() && label.length <= MAX_LABEL_LENGTH) { "Вкажіть коротку назву для локального запису." }
        require(vector.isNotEmpty() && vector.size <= MAX_VECTOR_LENGTH && vector.all { it.isFinite() }) { "Некоректний вектор ознак." }
        val records = loadAll(context).toMutableList()
        require(records.size < MAX_RECORDS) { "Досягнуто ліміту локальних записів." }
        val entry = StoredFaceEmbedding(
            id = UUID.randomUUID().toString(),
            label = label.trim(),
            sourceDescription = sourceDescription.take(1024),
            createdAtMillis = System.currentTimeMillis(),
            vector = vector.copyOf(),
            modelId = ACTIVE_MODEL_ID,
            modelSha256 = FaceModelManager.getArcFaceSha256()
        )
        records += entry
        saveAll(context, records)
        return entry
    }

    fun loadAll(context: Context): List<StoredFaceEmbedding> {
        val file = storeFile(context)
        val backup = File(file.parentFile, file.name + ".bak")
        if (!file.isFile && !backup.isFile) return emptyList()
        val atomicFile = AtomicFile(file)
        val envelope = atomicFile.openRead().use { it.readBytes() }
        require(envelope.size in 32..(16 * 1024 * 1024)) { "Файл локальної бази має некоректний розмір." }
        val input = DataInputStream(ByteArrayInputStream(envelope))
        require(input.readInt() == FILE_MAGIC) { "Невідомий формат локальної бази." }
        val formatVersion = input.readUnsignedByte()
        require(formatVersion in 1..FORMAT_VERSION) { "Версія локальної бази не підтримується." }
        val ivLength = input.readUnsignedByte()
        require(ivLength == 12) { "Некоректний nonce AES-GCM." }
        val iv = ByteArray(ivLength)
        input.readFully(iv)
        val ciphertext = ByteArray(input.available())
        input.readFully(ciphertext)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        cipher.updateAAD(when (formatVersion) {
            1 -> aadV1
            2 -> aadV2
            else -> aadV3
        })
        val plaintext = cipher.doFinal(ciphertext)
        return decodeRecords(plaintext, formatVersion)
    }

    /**
     * Persist the app's local photo index in the same AES-256-GCM vault.
     * One encrypted record is stored per detected face; photo URI/name/time
     * are retained so the index can be reconstructed after an app restart.
     */
    fun replacePhotoIndex(context: Context, photos: List<IndexedPhoto>) {
        val records = photos.flatMap { photo ->
            require(photo.uri.isNotBlank() && photo.uri.length <= 1024) {
                "Посилання на фото задовге для зашифрованого індексу."
            }
            require(photo.displayName.isNotBlank() && photo.displayName.length <= MAX_LABEL_LENGTH) {
                "Назва фото задовга для зашифрованого індексу."
            }
            photo.faces.map { face ->
                require(face.embedding.isNotEmpty() && face.embedding.size <= MAX_VECTOR_LENGTH &&
                    face.embedding.all { it.isFinite() }) { "Некоректний вектор обличчя." }
                StoredFaceEmbedding(
                    id = UUID.randomUUID().toString(),
                    label = photo.displayName,
                    sourceDescription = photo.uri,
                    createdAtMillis = photo.importedAtMillis,
                    vector = face.embedding.copyOf(),
                    modelId = ACTIVE_MODEL_ID,
                    modelSha256 = face.modelSha256
                )
            }
        }
        require(records.size <= MAX_RECORDS) { "Досягнуто ліміт облич у зашифрованому індексі." }
        saveAll(context, records)
    }

    /** Reconstruct the face-search library from the encrypted local vault. */
    fun loadPhotoIndex(context: Context): List<IndexedPhoto> =
        loadAll(context)
            // Only vectors produced by the active 512-dimensional ArcFace model are searchable.
            .filter {
                it.modelId == ACTIVE_MODEL_ID &&
                    it.modelSha256 == FaceModelManager.getArcFaceSha256() &&
                    it.vector.size == ARCFACE_VECTOR_LENGTH
            }
            .groupBy { it.sourceDescription }
            .map { (uri, records) ->
                val first = records.first()
                IndexedPhoto(
                    id = uri,
                    uri = uri,
                    displayName = first.label,
                    importedAtMillis = first.createdAtMillis,
                    faces = records.mapIndexed { index, record ->
                        IndexedFace(
                            faceIndex = index + 1,
                            x = 0f,
                            y = 0f,
                            width = 0f,
                            height = 0f,
                            confidence = 0f,
                            embedding = record.vector.copyOf(),
                            modelSha256 = record.modelSha256
                        )
                    },
                    indexed = records.isNotEmpty()
                )
            }

    /** Number of saved vectors that must be recreated with the currently active ArcFace model. */
    fun countIncompatibleVectors(context: Context): Int =
        loadAll(context).count {
            it.modelId != ACTIVE_MODEL_ID ||
                it.modelSha256 != FaceModelManager.getArcFaceSha256() ||
                it.vector.size != ARCFACE_VECTOR_LENGTH
        }

    fun search(context: Context, queryVector: FloatArray, topK: Int = 20): List<FaceSearchHit> {
        require(queryVector.isNotEmpty() && queryVector.all { it.isFinite() }) { "Некоректний пошуковий вектор." }
        require(topK in 1..100) { "Top-K має бути від 1 до 100." }
        return loadAll(context)
            .asSequence()
            .filter {
                it.modelId == ACTIVE_MODEL_ID &&
                    it.modelSha256 == FaceModelManager.getArcFaceSha256() &&
                    it.vector.size == queryVector.size
            }
            .map { FaceSearchHit(it, LocalFaceAnalyzer.cosineSimilarity(queryVector, it.vector)) }
            .sortedByDescending { it.cosineSimilarity }
            .take(topK)
            .toList()
    }

    fun deleteAll(context: Context) {
        // Remove both the committed vault and any interrupted-write temporary file
        // before deleting the key. Never report success if file deletion failed.
        val files = listOf(
            storeFile(context),
            File(context.filesDir, "$FILE_NAME.tmp")
        )
        files.forEach { file ->
            if (file.exists()) {
                check(file.delete()) { "Не вдалося видалити файл локальної бази: ${file.name}." }
            }
        }

        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) {
            keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    private fun saveAll(context: Context, records: List<StoredFaceEmbedding>) {
        require(records.size <= MAX_RECORDS) { "Забагато локальних записів." }
        val plaintext = encodeRecords(records)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(aadV3)
        val ciphertext = cipher.doFinal(plaintext)
        val iv = cipher.iv
        require(iv.size == 12) { "Android Keystore повернув некоректний nonce AES-GCM." }

        val envelope = ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(FILE_MAGIC)
                output.writeByte(FORMAT_VERSION)
                output.writeByte(iv.size)
                output.write(iv)
                output.write(ciphertext)
            }
            bytes.toByteArray()
        }

        val atomicFile = AtomicFile(storeFile(context))
        var output: java.io.FileOutputStream? = null
        try {
            output = atomicFile.startWrite()
            output.write(envelope)
            output.flush()
            atomicFile.finishWrite(output)
            output = null
        } catch (failure: Exception) {
            if (output != null) {
                try {
                    atomicFile.failWrite(output)
                } catch (cleanupFailure: Exception) {
                    failure.addSuppressed(cleanupFailure)
                }
            }
            throw failure
        }
    }

    private fun encodeRecords(records: List<StoredFaceEmbedding>): ByteArray {
        return ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(records.size)
                records.forEach { record ->
                    require(record.vector.isNotEmpty() && record.vector.size <= MAX_VECTOR_LENGTH)
                    output.writeUTF(record.id)
                    output.writeUTF(record.label.take(MAX_LABEL_LENGTH))
                    output.writeUTF(record.sourceDescription.take(1024))
                    output.writeLong(record.createdAtMillis)
                    output.writeUTF(record.modelId)
                    output.writeUTF(record.modelSha256)
                    output.writeInt(record.vector.size)
                    record.vector.forEach(output::writeFloat)
                }
            }
            bytes.toByteArray()
        }
    }

    private fun decodeRecords(plaintext: ByteArray, formatVersion: Int): List<StoredFaceEmbedding> {
        val input = DataInputStream(ByteArrayInputStream(plaintext))
        val count = input.readInt()
        require(count in 0..MAX_RECORDS) { "Некоректна кількість записів у локальній базі." }
        val records = ArrayList<StoredFaceEmbedding>(count)
        repeat(count) {
            val id = input.readUTF()
            val label = input.readUTF()
            val source = input.readUTF()
            val created = input.readLong()
            val modelId = if (formatVersion >= 2) input.readUTF() else LEGACY_MODEL_ID
            val modelSha256 = if (formatVersion >= 3) input.readUTF() else "legacy-unknown"
            val vectorSize = input.readInt()
            require(vectorSize in 1..MAX_VECTOR_LENGTH) { "Некоректний розмір вектора в локальній базі." }
            val vector = FloatArray(vectorSize) { input.readFloat() }
            records += StoredFaceEmbedding(id, label, source, created, vector, modelId, modelSha256)
        }
        require(input.available() == 0) { "У локальній базі знайдено зайві або пошкоджені дані." }
        return records
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun storeFile(context: Context): File = File(context.filesDir, FILE_NAME)
}
