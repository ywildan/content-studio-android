package io.infomenarik.studio.net

import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object Http {
    const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS)
            .writeTimeout(600, TimeUnit.SECONDS)
            .build()
    }

    fun normalizeBase(raw: String): String {
        var value = raw.trim()
        if (value.isEmpty()) return ""
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            value = "https://$value"
        }
        val cut = listOf("/dashboard", "/v1")
            .map { value.indexOf(it) }
            .filter { it > 0 }
            .minOrNull()
        if (cut != null) value = value.substring(0, cut)
        return value.trimEnd('/')
    }

    fun jsonError(code: Int, body: String): String {
        if (body.isBlank()) return "HTTP $code"
        val message = runCatching {
            val obj = JSONObject(body)
            when (val error = obj.opt("error")) {
                is JSONObject -> error.optString("message")
                is String -> error
                else -> obj.optString("message")
            }
        }.getOrNull().orEmpty()
        return (message.ifBlank { body.take(300) }) + " (HTTP $code)"
    }
}
