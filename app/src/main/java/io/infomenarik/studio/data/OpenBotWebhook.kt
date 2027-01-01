package io.infomenarik.studio.data

import java.net.URI

const val DELIVERY_MODE_ARENA = "arena"
const val DELIVERY_MODE_AGY = "agy"
const val DELIVERY_MODE_OPENBOT = "openbot"

const val OPENBOT_WEBHOOK_PENDING = "pending"
const val OPENBOT_WEBHOOK_ACCEPTED = "accepted"
const val OPENBOT_WEBHOOK_CONFIG_ERROR = "config_error"

data class OpenBotWebhookDelivery(
    val jobId: String,
    val title: String,
    val createdAt: String,
    val body: String,
    val idempotencyKey: String,
    val state: String = OPENBOT_WEBHOOK_PENDING,
    val lastError: String = "",
    val attempts: Int = 0,
    val updatedAt: Long = 0L
) {
    val isPending: Boolean get() = state == OPENBOT_WEBHOOK_PENDING
    val isAccepted: Boolean get() = state == OPENBOT_WEBHOOK_ACCEPTED
    val isConfigError: Boolean get() = state == OPENBOT_WEBHOOK_CONFIG_ERROR
}

enum class OpenBotWebhookOutcome {
    ACCEPTED,
    RETRYABLE,
    CONFIG_ERROR
}

fun normalizeDeliveryMode(raw: String?): String = when (raw?.trim()?.lowercase()) {
    DELIVERY_MODE_AGY -> DELIVERY_MODE_AGY
    DELIVERY_MODE_OPENBOT -> DELIVERY_MODE_OPENBOT
    else -> DELIVERY_MODE_ARENA
}

fun openBotIdempotencyKey(jobId: String): String =
    "content-studio-${jobId.trim()}"

fun buildOpenBotJobPayload(jobId: String, title: String, createdAt: String): String {
    val dataFields = mutableListOf(
        "\"event\":${jsonString("content_studio_job_created")}",
        "\"job_id\":${jsonString(jobId.trim())}",
        "\"title\":${jsonString(title)}",
        "\"source\":${jsonString("content-studio")}"
    )
    if (createdAt.isNotBlank()) {
        dataFields += "\"created_at\":${jsonString(createdAt)}"
    }
    val data = dataFields.joinToString(prefix = "{", postfix = "}", separator = ",")
    val fields = mutableListOf(
        "\"type\":${jsonString("content-studio.job")}"
    )
    if (createdAt.isNotBlank()) {
        fields += "\"occurredAt\":${jsonString(createdAt)}"
    }
    fields += "\"data\":$data"
    return fields.joinToString(prefix = "{", postfix = "}", separator = ",")
}

fun buildOpenBotTestPayload(sentAt: String): String =
    "{" +
        "\"type\":${jsonString("content-studio.job")}," +
        "\"occurredAt\":${jsonString(sentAt)}," +
        "\"data\":{" +
        "\"event\":${jsonString("content_studio_webhook_test")}," +
        "\"source\":${jsonString("content-studio")}," +
        "\"sent_at\":${jsonString(sentAt)}," +
        "\"test\":true" +
        "}}"

fun newOpenBotDelivery(
    jobId: String,
    title: String,
    createdAt: String,
    now: Long
): OpenBotWebhookDelivery = OpenBotWebhookDelivery(
    jobId = jobId.trim(),
    title = title,
    createdAt = createdAt,
    body = buildOpenBotJobPayload(jobId, title, createdAt),
    idempotencyKey = openBotIdempotencyKey(jobId),
    updatedAt = now
)

fun upsertOpenBotDelivery(
    current: List<OpenBotWebhookDelivery>,
    incoming: OpenBotWebhookDelivery
): List<OpenBotWebhookDelivery> {
    val existing = current.firstOrNull { it.jobId == incoming.jobId }
    if (existing == null) return current + incoming
    // Retry job yang sama wajib memakai body + Idempotency-Key yang sama persis.
    // Record lama dipertahankan supaya klik Setor lagi tidak membuat pengiriman baru.
    return current
}

fun classifyOpenBotWebhookStatus(statusCode: Int): OpenBotWebhookOutcome = when {
    statusCode in 200..299 -> OpenBotWebhookOutcome.ACCEPTED
    statusCode == 429 || statusCode in 500..599 -> OpenBotWebhookOutcome.RETRYABLE
    else -> OpenBotWebhookOutcome.CONFIG_ERROR
}

fun openBotWebhookConfigError(url: String, secret: String): String? {
    val cleanUrl = url.trim()
    if (cleanUrl.isBlank()) return "URL webhook OpenBot belum diisi."
    val uri = runCatching { URI(cleanUrl) }.getOrNull()
        ?: return "URL webhook OpenBot tidak valid."
    if (!uri.scheme.equals("https", ignoreCase = true)) {
        return "URL webhook OpenBot harus memakai https."
    }
    if (uri.host.isNullOrBlank()) return "URL webhook OpenBot tidak valid."
    if (secret.isBlank()) return "Secret webhook OpenBot belum diisi."
    return null
}

fun isTerminalJobStatus(status: String): Boolean =
    status.lowercase() in setOf("processing", "done", "uploaded", "failed", "cancelled")

fun shouldRetryOpenBotWebhook(
    delivery: OpenBotWebhookDelivery,
    jobStatus: String?,
    now: Long,
    force: Boolean = false
): Boolean {
    if (jobStatus != null && isTerminalJobStatus(jobStatus)) return false
    if (delivery.isAccepted) return false
    if (delivery.isConfigError) return force
    if (!delivery.isPending) return false
    if (force || delivery.attempts == 0) return true
    val backoffMs = when (delivery.attempts) {
        1 -> 30_000L
        2 -> 60_000L
        3 -> 120_000L
        else -> 300_000L
    }
    return now - delivery.updatedAt >= backoffMs
}

fun cleanupOpenBotDeliveries(
    deliveries: List<OpenBotWebhookDelivery>,
    jobStatuses: Map<String, String>
): List<OpenBotWebhookDelivery> = deliveries.filterNot { delivery ->
    val status = jobStatuses[delivery.jobId]
    status != null && isTerminalJobStatus(status)
}

fun openBotDeliveryStatusText(delivery: OpenBotWebhookDelivery?): String = when {
    delivery == null -> "Webhook OpenBot belum dikirim"
    delivery.isAccepted -> "Webhook OpenBot diterima"
    delivery.isConfigError -> "Webhook OpenBot gagal konfigurasi" +
        if (delivery.lastError.isNotBlank()) " — ${delivery.lastError}" else ""
    else -> "Webhook OpenBot menunggu terkirim" +
        if (delivery.lastError.isNotBlank()) " — ${delivery.lastError}" else ""
}

private fun jsonString(value: String): String = buildString {
    append('"')
    value.forEach { char ->
        when (char) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> {
                if (char.code < 0x20) {
                    append("\\u")
                    append(char.code.toString(16).padStart(4, '0'))
                } else {
                    append(char)
                }
            }
        }
    }
    append('"')
}
