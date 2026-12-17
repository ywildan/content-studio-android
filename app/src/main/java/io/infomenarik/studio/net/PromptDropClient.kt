package io.infomenarik.studio.net

import io.infomenarik.studio.util.sanitizeFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class PromptDropEntry(
    val id: String,
    val title: String,
    val createdAt: String,
    val updatedAt: String,
    val hasMaster: Boolean,
    val hasNarator: Boolean
)

data class PromptDropContent(
    val master: String,
    val narator: String
)

data class PromptDropUpload(
    val link: String,
    val bytes: Long
)

class PromptDropClient {
    private val client: OkHttpClient = Http.client.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .callTimeout(330, TimeUnit.SECONDS)
        .build()

    suspend fun inbox(baseUrl: String, syncKey: String): List<PromptDropEntry> =
        withContext(Dispatchers.IO) {
            val base = Http.normalizeBase(baseUrl)
            if (base.isBlank()) throw IOException("URL PromptDrop belum diisi.")
            val request = Request.Builder()
                .url("$base/api/inbox")
                .header("x-prompt-key", syncKey.trim())
                .header("User-Agent", Http.UA)
                .get()
                .build()
            executeJson(request) { obj ->
                val array = obj.optJSONArray("prompts") ?: JSONArray()
                buildList {
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val id = item.optString("id").trim()
                        if (id.isBlank()) continue
                        add(
                            PromptDropEntry(
                                id = id,
                                title = item.optString("title"),
                                createdAt = item.optString("createdAt"),
                                updatedAt = item.optString("updatedAt"),
                                hasMaster = item.optBoolean("hasMaster", item.optInt("masterChars", 0) > 0),
                                hasNarator = item.optBoolean("hasNarator", item.optInt("naratorChars", 0) > 0)
                            )
                        )
                    }
                }
            }
        }

    suspend fun fetchContent(baseUrl: String, id: String): PromptDropContent =
        withContext(Dispatchers.IO) {
            val base = Http.normalizeBase(baseUrl)
            if (base.isBlank()) throw IOException("URL PromptDrop belum diisi.")
            val request = Request.Builder()
                .url("$base/$id.json")
                .header("User-Agent", Http.UA)
                .get()
                .build()
            executeJson(request) { obj ->
                PromptDropContent(
                    master = obj.optString("text"),
                    narator = obj.optString("naratorText")
                )
            }
        }

    suspend fun uploadFile(
        baseUrl: String,
        syncKey: String,
        file: File,
        displayName: String,
        mime: String
    ): PromptDropUpload = withContext(Dispatchers.IO) {
        val base = Http.normalizeBase(baseUrl)
        if (base.isBlank()) throw IOException("URL PromptDrop belum diisi.")
        if (!file.exists() || file.length() <= 0L) {
            throw IOException("File kosong atau tidak ditemukan.")
        }
        val name = sanitizeFileName(displayName.ifBlank { file.name })
            .replace("+", "%20")
        val encodedName = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        val request = Request.Builder()
            .url("$base/api/file?name=$encodedName&keep=1")
            .header("x-prompt-key", syncKey.trim())
            .header("User-Agent", Http.UA)
            .post(file.asRequestBody(mime.toMediaType()))
            .build()
        executeJson(request) { obj ->
            val rawLink = obj.optString("absoluteUrl").ifBlank { obj.optString("url") }
            if (rawLink.isBlank()) throw IOException("PromptDrop tidak mengembalikan link berkas.")
            val link = if (rawLink.startsWith("http://") || rawLink.startsWith("https://")) {
                rawLink
            } else {
                base + (if (rawLink.startsWith("/")) rawLink else "/$rawLink")
            }
            PromptDropUpload(link = link, bytes = obj.optLong("bytes", file.length()))
        }
    }

    private fun <T> executeJson(request: Request, parse: (JSONObject) -> T): T {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(Http.jsonError(response.code, body))
            val obj = runCatching { JSONObject(body) }.getOrElse {
                throw IOException("Respons PromptDrop tidak valid.")
            }
            if (!obj.optBoolean("ok", false)) {
                throw IOException(obj.optString("error").ifBlank { "PromptDrop menolak permintaan." })
            }
            return parse(obj)
        }
    }
}
