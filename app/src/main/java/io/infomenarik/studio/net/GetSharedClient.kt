package io.infomenarik.studio.net

import io.infomenarik.studio.util.sanitizeFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException

data class UploadResult(
    val link: String,
    val verified: Boolean,
    val bytes: Long,
    val verifyError: String?
)

class GetSharedClient {

    suspend fun upload(
        file: File,
        displayName: String,
        email: String,
        mime: String = "application/octet-stream"
    ): UploadResult = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() <= 0L) {
            throw IOException("File kosong atau tidak ditemukan.")
        }
        val name = sanitizeFileName(displayName.ifBlank { file.name })
        val client = Http.client.newBuilder().cookieJar(MemoryCookieJar()).build()

        client.newCall(getRequest("$BASE/")).execute().use { /* warmup */ }

        val uploadId = genId(client)
        register(client, uploadId, email)
        uploadFile(client, uploadId, file, name, mime)
        complete(client, uploadId)

        val link = "$BASE/d/$uploadId"
        val verification = verify(client, uploadId, file.length())
        UploadResult(
            link = link,
            verified = verification.first,
            bytes = file.length(),
            verifyError = verification.second
        )
    }

    private fun genId(client: OkHttpClient): String {
        client.newCall(getRequest("$BASE/upload/genid")).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(Http.jsonError(response.code, body))
            val id = runCatching { JSONObject(body).optString("upload_id") }.getOrNull()
            if (id.isNullOrBlank()) throw IOException("GetShared genid gagal.")
            return id
        }
    }

    private fun register(client: OkHttpClient, uploadId: String, email: String) {
        val form = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("upload_id", uploadId)
            .addFormDataPart("email_from", email.ifBlank { "ywildan@proton.me" })
            .addFormDataPart("message", "")
            .addFormDataPart("password", "")
            .addFormDataPart("destruct", "no")
            .addFormDataPart("share", "link")
            .addFormDataPart("expire", "2592000")
            .addFormDataPart("preview", "0")
            .build()
        val text = post(client, "$BASE/upload/register?src=home", form)
        if (!text.contains("\"response\"") || !text.contains("ok")) {
            throw IOException("GetShared register gagal: " + text.take(200))
        }
    }

    private fun uploadFile(client: OkHttpClient, uploadId: String, file: File, name: String, mime: String) {
        val size = file.length()
        val body: RequestBody = file.asRequestBody(mime.toMediaType())
        val form = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("upload_id", uploadId)
            .addFormDataPart("file_uid", uploadId + "_" + size)
            .addFormDataPart("files[]", name, body)
            .build()

        val request = Request.Builder()
            .url("$BASE/upload")
            .header("User-Agent", Http.UA)
            .header("Referer", "$BASE/")
            .header("Content-Range", "bytes 0-" + (size - 1) + "/" + size)
            .post(form)
            .build()

        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful || !text.contains("\"files\"")) {
                throw IOException("GetShared upload gagal: " + text.take(300))
            }
        }
    }

    private fun complete(client: OkHttpClient, uploadId: String) {
        val form = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("upload_id", uploadId)
            .build()
        val text = post(client, "$BASE/upload/complete", form)
        if (!text.contains("\"status\"") || !text.contains("success")) {
            throw IOException("GetShared complete gagal: " + text.take(200))
        }
    }

    private fun verify(client: OkHttpClient, uploadId: String, expectedSize: Long): Pair<Boolean, String?> {
        val url = "$BASE/handler/download?action=download&download_id=$uploadId&private_id=0"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", Http.UA)
            .header("Referer", "$BASE/d/$uploadId")
            .header("Range", "bytes=0-0")
            .get()
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                val range = response.header("Content-Range")
                val total = range?.substringAfterLast('/')?.toLongOrNull()
                val length = when {
                    response.code == 200 -> response.body?.contentLength() ?: -1L
                    else -> total ?: -1L
                }
                if (response.isSuccessful && length == expectedSize) {
                    true to null
                } else {
                    false to ("verifikasi ukuran gagal (" + length + " vs " + expectedSize + ")")
                }
            }
        }.getOrElse { error ->
            false to "verifikasi gagal: " + (error.message ?: "unknown")
        }
    }

    private fun getRequest(url: String): Request = Request.Builder()
        .url(url)
        .header("User-Agent", Http.UA)
        .header("Referer", "$BASE/")
        .get()
        .build()

    private fun post(client: OkHttpClient, url: String, body: RequestBody): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", Http.UA)
            .header("Referer", "$BASE/")
            .post(body)
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(Http.jsonError(response.code, text))
            return text
        }
    }

    private class MemoryCookieJar : CookieJar {
        private val store = mutableMapOf<String, MutableList<Cookie>>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val list = store.getOrPut(url.host) { mutableListOf() }
            for (cookie in cookies) {
                list.removeAll { it.name == cookie.name && it.path == cookie.path }
                list.add(cookie)
            }
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            store[url.host]?.filter { it.matches(url) } ?: emptyList()
    }

    companion object {
        private const val BASE = "https://getshared.com"
    }
}
