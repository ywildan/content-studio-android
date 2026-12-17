package io.infomenarik.studio.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class TelegramClient {
    private val client: OkHttpClient = Http.client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun sendMessage(botToken: String, chatId: String, text: String): Long =
        withContext(Dispatchers.IO) {
            val token = botToken.trim()
            val chat = chatId.trim()
            if (token.isBlank()) throw IOException("Bot token Telegram belum diisi.")
            if (chat.isBlank()) throw IOException("Chat ID Telegram belum diisi.")
            val payload = JSONObject()
                .put("chat_id", chat)
                .put("text", text)
                .put("disable_web_page_preview", true)
                .toString()
            val request = Request.Builder()
                .url("https://api.telegram.org/bot$token/sendMessage")
                .header("User-Agent", Http.UA)
                .post(payload.toRequestBody(jsonType))
                .build()
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val obj = runCatching { JSONObject(body) }.getOrNull()
                if (!response.isSuccessful || obj?.optBoolean("ok", false) != true) {
                    val description = obj?.optString("description")?.trim().orEmpty()
                    throw IOException(description.ifBlank { Http.jsonError(response.code, body) })
                }
                obj.optJSONObject("result")?.optLong("message_id", 0L) ?: 0L
            }
        }
}
