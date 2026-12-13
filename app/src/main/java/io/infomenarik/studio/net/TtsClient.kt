package io.infomenarik.studio.net

import android.util.Base64
import io.infomenarik.studio.data.GEMINI_VOICES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import java.io.IOException

class TtsClient {

    suspend fun synthesize(
        baseUrl: String,
        apiKey: String,
        modelBase: String,
        voice: String,
        text: String,
        language: String
    ): ByteArray = withContext(Dispatchers.IO) {
        val base = Http.normalizeBase(baseUrl)
        check(base.isNotEmpty()) { "URL 9Router belum diisi. Buka Pengaturan." }
        check(apiKey.isNotBlank()) { "API key 9Router belum diisi. Buka Pengaturan." }
        check(text.isNotBlank()) { "Narasi masih kosong." }

        val model = buildModel(modelBase, voice)
        var lastError: Exception? = null

        for (attempt in 0..2) {
            if (attempt > 0) delay(if (attempt == 1) 3_000 else 9_000)
            try {
                val payload = JSONObject()
                    .put("model", model)
                    .put("input", text)
                if (language.isNotBlank()) payload.put("language", language)

                val request = Request.Builder()
                    .url(base + "/v1/audio/speech")
                    .header("Authorization", "Bearer " + apiKey.trim())
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()

                Http.client.newCall(request).execute().use { response ->
                    val bytes = response.body?.bytes() ?: ByteArray(0)
                    val contentType = response.header("Content-Type").orEmpty().lowercase()

                    if (!response.isSuccessful) {
                        val message = friendly(Http.jsonError(response.code, bytes.toString(Charsets.UTF_8)))
                        if (response.code == 401 || response.code == 402 ||
                            response.code == 404 || response.code == 429
                        ) {
                            throw IllegalStateException(message)
                        }
                        throw IOException(message)
                    }

                    val audio = if (contentType.contains("json")) {
                        val json = JSONObject(bytes.toString(Charsets.UTF_8))
                        val encoded = json.optString("audio")
                        if (encoded.isBlank()) throw IllegalStateException("Respons TTS tidak berisi audio.")
                        Base64.decode(encoded, Base64.DEFAULT)
                    } else {
                        bytes
                    }

                    if (audio.isEmpty()) throw IOException("9Router mengembalikan audio kosong.")
                    return@withContext audio
                }
            } catch (error: Exception) {
                lastError = error
                if (error is IllegalStateException) throw error
            }
        }
        throw lastError ?: IllegalStateException("TTS gagal.")
    }

    suspend fun testConnection(baseUrl: String, apiKey: String): String = withContext(Dispatchers.IO) {
        val base = Http.normalizeBase(baseUrl)
        check(base.isNotEmpty()) { "URL 9Router belum diisi." }
        val builder = Request.Builder().url(base + "/api/health").get()
        if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer " + apiKey.trim())
        Http.client.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                "9Router terhubung (HTTP ${response.code})."
            } else {
                Http.jsonError(response.code, body)
            }
        }
    }

    private fun buildModel(modelBase: String, voice: String): String {
        var model = modelBase.trim().trimEnd('/')
        if (model.isEmpty()) model = "gemini/gemini-3.1-flash-tts-preview"
        if (!model.contains('/')) model = "gemini/$model"
        val last = model.substringAfterLast('/')
        if (last !in GEMINI_VOICES) {
            model = "$model/${voice.trim().ifBlank { "Kore" }}"
        }
        return model
    }

    private fun friendly(message: String): String = when {
        message.contains("No credentials for provider: gemini", ignoreCase = true) ->
            "Gemini TTS belum terhubung di 9Router. Hubungkan di dashboard TTS. ($message)"
        else -> message
    }
}
