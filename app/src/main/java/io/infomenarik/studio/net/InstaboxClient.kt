package io.infomenarik.studio.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

data class MachineInfo(
    val state: String,
    val runtimeReady: Boolean,
    val operationId: String?
)

data class OperationInfo(
    val id: String,
    val machineId: String,
    val state: String,
    val phase: String,
    val errorCode: String?,
    val errorMessage: String?
) {
    val failed: Boolean get() = state == "failed"
    val done: Boolean get() = state == "succeeded" || state == "failed"
}

data class ExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String
)

class InstaboxException(message: String) : Exception(message)

private class OperationConflictException(val operationId: String) : Exception()

class InstaboxClient(private val apiKey: String) {
    private val base = "https://api.instabox.sh"
    private val client: OkHttpClient = Http.client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun getMachine(id: String): MachineInfo = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$base/v1/machines/${id.trim()}")
            .header("X-API-Key", apiKey.trim())
            .get()
            .build()
        execute(request) { body -> parseMachine(body) }
    }

    suspend fun startMachine(id: String): OperationInfo = postAction(id, "start")

    suspend fun resumeMachine(id: String): OperationInfo = postAction(id, "resume")

    suspend fun stopMachine(id: String): OperationInfo = postAction(id, "stop")

    suspend fun getOperation(id: String): OperationInfo = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$base/v1/operations/${id.trim()}")
            .header("X-API-Key", apiKey.trim())
            .get()
            .build()
        execute(request) { body -> parseOperation(body) }
    }

    suspend fun execCommand(machineId: String, command: String, timeoutSeconds: Int = 30): ExecResult =
        withContext(Dispatchers.IO) {
            val payload = JSONObject()
                .put("cmd", command)
                .put("timeoutSeconds", timeoutSeconds)
                .put("noHistory", true)
                .toString()
            val request = Request.Builder()
                .url("$base/v1/machines/${machineId.trim()}/exec")
                .header("X-API-Key", apiKey.trim())
                .post(payload.toRequestBody(jsonType))
                .build()
            execute(request) { body ->
                val obj = JSONObject(body)
                ExecResult(
                    exitCode = obj.optInt("exitCode", -1),
                    stdout = obj.optString("stdout"),
                    stderr = obj.optString("stderr")
                )
            }
        }

    private suspend fun postAction(id: String, action: String): OperationInfo = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$base/v1/machines/${id.trim()}/$action")
            .header("X-API-Key", apiKey.trim())
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .post("{}".toRequestBody(jsonType))
            .build()
        try {
            execute(request) { body -> parseOperation(body) }
        } catch (error: OperationConflictException) {
            OperationInfo(
                id = error.operationId,
                machineId = id.trim(),
                state = "running",
                phase = "",
                errorCode = null,
                errorMessage = null
            )
        }
    }

    private fun <T> execute(request: Request, parse: (String) -> T): T {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                return parse(body)
            }
            val error = parseError(body)
            if (response.code == 409 && error.code == "operation_conflict" && error.operationId != null) {
                throw OperationConflictException(error.operationId)
            }
            throw InstaboxException(friendlyError(error, response.code))
        }
    }

    private fun parseMachine(body: String): MachineInfo {
        val obj = JSONObject(body)
        val runtime = obj.optJSONObject("runtime")
        return MachineInfo(
            state = obj.optString("state"),
            runtimeReady = runtime?.optBoolean("ready", true) ?: true,
            operationId = obj.optString("operationId").ifBlank { null }
        )
    }

    private fun parseOperation(body: String): OperationInfo {
        val obj = JSONObject(body)
        val err = obj.optJSONObject("error")
        return OperationInfo(
            id = obj.optString("id"),
            machineId = obj.optString("machineId"),
            state = obj.optString("state"),
            phase = obj.optString("phase"),
            errorCode = err?.optString("code")?.ifBlank { null },
            errorMessage = err?.optString("message")?.ifBlank { null }
        )
    }

    private data class ApiError(
        val code: String,
        val message: String,
        val operationId: String?,
        val retryAfterSeconds: Long?
    )

    private fun parseError(body: String): ApiError {
        return runCatching {
            val obj = JSONObject(body).optJSONObject("error")
            if (obj == null) {
                ApiError("", body.take(300), null, null)
            } else {
                ApiError(
                    code = obj.optString("code"),
                    message = obj.optString("message"),
                    operationId = obj.optString("operationId").ifBlank { null },
                    retryAfterSeconds = if (obj.has("retryAfterSeconds") && !obj.isNull("retryAfterSeconds")) {
                        obj.optLong("retryAfterSeconds")
                    } else {
                        null
                    }
                )
            }
        }.getOrElse { ApiError("", body.take(300), null, null) }
    }

    private fun friendlyError(error: ApiError, status: Int): String {
        val message = error.message.ifBlank { "HTTP $status" }
        val wait = error.retryAfterSeconds?.let { " Coba lagi dalam ${it} detik." }.orEmpty()
        return when (error.code) {
            "missing_key", "malformed_key", "invalid_key", "expired_key", "revoked_key" ->
                "API key Instabox tidak valid atau kedaluwarsa. Periksa di Pengaturan."
            "missing_scope" ->
                "API key Instabox tidak punya izin yang dibutuhkan (butuh scope machines:read, machines:write, dan machines:exec)."
            "not_found" -> "Mesin VM tidak ditemukan. Periksa Machine ID di Pengaturan."
            "operation_conflict" -> "Ada operasi lain yang sedang berjalan di mesin. Coba lagi sebentar."
            "quota_exceeded" -> "Kuota Instabox tercapai. $message$wait"
            "no_capacity" -> "Tidak ada kapasitas mesin sekarang. $message$wait"
            "host_unavailable" -> "Host mesin sedang tidak tersedia. $message$wait"
            "machine_cooldown" -> "Mesin sedang cooldown. $message$wait"
            else -> "$message$wait"
        }
    }
}
