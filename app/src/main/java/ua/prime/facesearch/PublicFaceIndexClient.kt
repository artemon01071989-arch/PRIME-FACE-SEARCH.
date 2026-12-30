package ua.prime.facesearch

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.concurrent.TimeUnit

data class PublicIndexedImage(
    val id: Long,
    val imageUrl: String,
    val sourcePageUrl: String
)

/**
 * Authenticated client for the PRIME public-photo URL index.
 * Access/refresh tokens are encrypted with a non-exportable Android Keystore AES key.
 * Face embeddings and reference photos are never sent to this service.
 */
object PublicFaceIndexClient {
    private const val KEY_ALIAS = "prime_face_index_session_v1"
    private const val PREFS = "prime_face_index_session"
    private const val ACCESS = "access"
    private const val REFRESH = "refresh"
    private const val EXPIRY = "expiry"
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    @Synchronized
    private fun accessToken(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis() / 1000
        val savedAccess = decrypt(prefs.getString(ACCESS, null))
        val expiry = prefs.getLong(EXPIRY, 0L)
        if (!savedAccess.isNullOrBlank() && expiry > now + 90) return savedAccess

        val savedRefresh = decrypt(prefs.getString(REFRESH, null))
        if (!savedRefresh.isNullOrBlank()) {
            val refreshed = runCatching { refreshSession(savedRefresh) }.getOrNull()
            if (refreshed != null) {
                saveSession(prefs, refreshed)
                return refreshed.getString("access_token")
            }
        }

        val request = Request.Builder()
            .url(BuildConfig.SUPABASE_URL + "/auth/v1/signup")
            .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .header("Content-Type", "application/json")
            .post("{}".toRequestBody(jsonType))
            .build()
        val session = executeJson(request, "Не вдалося створити анонімну сесію. Увімкніть Anonymous Sign-ins у Supabase Auth.")
        val token = session.optString("access_token")
        if (token.isBlank()) throw IOException("Supabase не повернув access token.")
        saveSession(prefs, session)
        return token
    }

    private fun refreshSession(refreshToken: String): JSONObject {
        val request = Request.Builder()
            .url(BuildConfig.SUPABASE_URL + "/auth/v1/token?grant_type=refresh_token")
            .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .header("Content-Type", "application/json")
            .post(JSONObject().put("refresh_token", refreshToken).toString().toRequestBody(jsonType))
            .build()
        return executeJson(request, "Не вдалося оновити сесію.")
    }

    private fun saveSession(prefs: android.content.SharedPreferences, session: JSONObject) {
        val access = session.optString("access_token")
        val refresh = session.optString("refresh_token")
        val expires = session.optLong("expires_in", 3600L)
        if (access.isBlank() || refresh.isBlank()) throw IOException("Некоректна відповідь Supabase Auth.")
        prefs.edit()
            .putString(ACCESS, encrypt(access))
            .putString(REFRESH, encrypt(refresh))
            .putLong(EXPIRY, System.currentTimeMillis() / 1000 + expires)
            .apply()
    }

    fun initialize(context: Context) {
        accessToken(context.applicationContext)
    }

    fun crawlPage(context: Context, pageUrl: String): JSONObject {
        return invoke(context, JSONObject().put("action", "crawl_page").put("url", pageUrl))
    }

    fun pendingImages(context: Context, limit: Int = 100): List<PublicIndexedImage> {
        val response = invoke(context, JSONObject().put("action", "pending_images").put("limit", limit))
        val array = response.optJSONArray("images") ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val imageUrl = item.optString("image_url")
            val sourceUrl = item.optString("source_page_url")
            if (!imageUrl.startsWith("https://", true) || !sourceUrl.startsWith("https://", true)) null
            else PublicIndexedImage(item.optLong("image_id"), imageUrl, sourceUrl)
        }
    }


    fun markImageScanned(context: Context, imageId: Long, status: String) {
        require(status in setOf("scanned", "no_face", "blocked", "failed", "skipped"))
        invoke(context, JSONObject()
            .put("action", "mark_scanned")
            .put("image_id", imageId)
            .put("status", status))
    }

    fun storeEmbedding(
        context: Context,
        imageId: Long,
        embedding: FloatArray,
        faceQuality: Float,
        modelVersion: String = "w600k_mbf.onnx"
    ): JSONObject {
        require(embedding.size == 512 && embedding.all { it.isFinite() }) {
            "ArcFace embedding must contain 512 finite values."
        }
        val array = JSONArray()
        embedding.forEach { array.put(it.toDouble()) }
        return invoke(context, JSONObject()
            .put("action", "store_embedding")
            .put("image_id", imageId)
            .put("embedding", array)
            .put("face_quality", faceQuality.coerceIn(0f, 1f).toDouble())
            .put("model_version", modelVersion))
    }

    fun search(
        context: Context,
        embedding: FloatArray,
        threshold: Double = 0.50,
        limit: Int = 30
    ): List<PublicIndexedImage> {
        require(embedding.size == 512 && embedding.all { it.isFinite() }) {
            "ArcFace embedding must contain 512 finite values."
        }
        val array = JSONArray()
        embedding.forEach { array.put(it.toDouble()) }
        val response = invoke(context, JSONObject()
            .put("action", "search")
            .put("embedding", array)
            .put("threshold", threshold.coerceIn(0.3, 0.95))
            .put("limit", limit.coerceIn(1, 100)))
        val matches = response.optJSONArray("matches") ?: JSONArray()
        return (0 until matches.length()).mapNotNull { index ->
            val item = matches.optJSONObject(index) ?: return@mapNotNull null
            val imageUrl = item.optString("image_url")
            val sourceUrl = item.optString("source_page_url")
            if (!imageUrl.startsWith("https://", true) || !sourceUrl.startsWith("https://", true)) null
            else PublicIndexedImage(item.optLong("image_id"), imageUrl, sourceUrl)
        }
    }

    private fun invoke(context: Context, body: JSONObject): JSONObject {
        val token = accessToken(context.applicationContext)
        val request = Request.Builder()
            .url(BuildConfig.SUPABASE_URL + "/functions/v1/public-face-index")
            .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        return executeJson(request, "Помилка публічного індексу.")
    }

    private fun executeJson(request: Request, fallback: String): JSONObject {
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val payload = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
            if (!response.isSuccessful) {
                val message = payload.optString("error").ifBlank { payload.optString("msg") }.ifBlank { fallback }
                throw IOException("HTTP ${response.code}: ${message.take(220)}")
            }
            return payload
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(value: String?): String? {
        if (value.isNullOrBlank()) return null
        return try {
            val all = Base64.decode(value, Base64.NO_WRAP)
            val iv = all.copyOfRange(0, 12)
            val encrypted = all.copyOfRange(12, all.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }
}
