package io.infomenarik.studio.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class OpenBotClient {
    private val client: OkHttpClient = Http.client.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * Mengirim webhook routine OpenBot dengan format resmi:
     * HMAC-SHA256 atas `<timestamp>.<deliveryId>.<body>`, kunci adalah teks
     * secret utuh termasuk `whsec_`. Delivery ID stabil per job, jadi retry
     * dengan body yang sama tidak memulai run kedua. Secret tidak masuk body,
     * log, atau pesan error.
     */
    suspend fun sendWebhook(
        url: String,
        secret: String,
        body: String,
        idempotencyKey: String
    ): Int = withContext(Dispatchers.IO) {
        val timestamp = (System.currentTimeMillis() / 1000L).toString()
        val signature = openBotSignature(secret.trim(), timestamp, idempotencyKey, body)
        val request = Request.Builder()
            .url(url.trim())
            .header("X-OpenBot-Timestamp", timestamp)
            .header("X-OpenBot-Delivery-Id", idempotencyKey)
            .header("X-OpenBot-Signature", "sha256=$signature")
            .header("Idempotency-Key", idempotencyKey)
            .header("User-Agent", Http.UA)
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        try {
            client.newCall(request).execute().use { response ->
                // Body respons tidak dibaca/ditampilkan: status saja cukup dan
                // menghindari detail server/secret ikut bocor ke UI atau log.
                response.code
            }
        } catch (error: IOException) {
            throw IOException("OpenBot belum terjangkau: ${error.message ?: "jaringan"}", error)
        }
    }
}

internal fun openBotSignature(
    secret: String,
    timestamp: String,
    deliveryId: String,
    body: String
): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    val digest = mac.doFinal("$timestamp.$deliveryId.$body".toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { byte -> "%02x".format(byte) }
}
