package io.infomenarik.studio

import io.infomenarik.studio.data.DELIVERY_MODE_AGY
import io.infomenarik.studio.data.DELIVERY_MODE_ARENA
import io.infomenarik.studio.data.DELIVERY_MODE_OPENBOT
import io.infomenarik.studio.data.OPENBOT_WEBHOOK_ACCEPTED
import io.infomenarik.studio.data.OPENBOT_WEBHOOK_CONFIG_ERROR
import io.infomenarik.studio.data.OPENBOT_WEBHOOK_PENDING
import io.infomenarik.studio.data.OpenBotWebhookDelivery
import io.infomenarik.studio.data.OpenBotWebhookOutcome
import io.infomenarik.studio.data.buildOpenBotJobPayload
import io.infomenarik.studio.data.buildOpenBotTestPayload
import io.infomenarik.studio.data.classifyOpenBotWebhookStatus
import io.infomenarik.studio.data.cleanupOpenBotDeliveries
import io.infomenarik.studio.data.newOpenBotDelivery
import io.infomenarik.studio.data.normalizeDeliveryMode
import io.infomenarik.studio.data.openBotIdempotencyKey
import io.infomenarik.studio.data.openBotWebhookConfigError
import io.infomenarik.studio.data.shouldRetryOpenBotWebhook
import io.infomenarik.studio.data.upsertOpenBotDelivery
import io.infomenarik.studio.net.openBotSignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenBotWebhookTest {
    @Test
    fun deliveryModesKeepOldValuesAndAcceptOpenBot() {
        assertEquals(DELIVERY_MODE_ARENA, normalizeDeliveryMode(null))
        assertEquals(DELIVERY_MODE_ARENA, normalizeDeliveryMode("arena"))
        assertEquals(DELIVERY_MODE_AGY, normalizeDeliveryMode("agy"))
        assertEquals(DELIVERY_MODE_OPENBOT, normalizeDeliveryMode("openbot"))
        assertEquals(DELIVERY_MODE_ARENA, normalizeDeliveryMode("tidak-dikenal"))
    }

    @Test
    fun jobPayloadOnlyCarriesSmallJobMetadata() {
        val payload = buildOpenBotJobPayload(
            jobId = "abc12345",
            title = "Judul \"tes\"\nbaru",
            createdAt = "2027-01-01T08:00:00Z"
        )
        assertEquals(
            "{\"type\":\"content-studio.job\",\"occurredAt\":\"2027-01-01T08:00:00Z\"," +
                "\"data\":{\"event\":\"content_studio_job_created\",\"job_id\":\"abc12345\"," +
                "\"title\":\"Judul \\\"tes\\\"\\nbaru\",\"source\":\"content-studio\"," +
                "\"created_at\":\"2027-01-01T08:00:00Z\"}}",
            payload
        )
        assertFalse(payload.contains("master"))
        assertFalse(payload.contains("narator"))
        assertFalse(payload.contains("vo"))
        assertFalse(payload.contains("secret"))
        assertFalse(payload.contains("prompt-key"))
    }

    @Test
    fun testPayloadIsClearlyMarkedAsTest() {
        val payload = buildOpenBotTestPayload("2027-01-01T08:00:00Z")
        assertTrue(payload.contains("\"type\":\"content-studio.job\""))
        assertTrue(payload.contains("\"event\":\"content_studio_webhook_test\""))
        assertTrue(payload.contains("\"test\":true"))
        assertFalse(payload.contains("job_id"))
    }

    @Test
    fun idempotencyKeyAndRetryBodyStayStableForSameJob() {
        val first = newOpenBotDelivery("job42", "Judul", "2027-01-01T08:00:00Z", now = 100L)
        val duplicate = newOpenBotDelivery("job42", "Judul berubah", "2027-01-01T09:00:00Z", now = 200L)
        val merged = upsertOpenBotDelivery(listOf(first), duplicate)

        assertEquals("content-studio-job42", openBotIdempotencyKey("job42"))
        assertEquals(1, merged.size)
        assertEquals(first.body, merged.single().body)
        assertEquals(first.idempotencyKey, merged.single().idempotencyKey)
    }

    @Test
    fun webhookStatusesAreClassifiedForRetryAndConfigErrors() {
        assertEquals(OpenBotWebhookOutcome.ACCEPTED, classifyOpenBotWebhookStatus(202))
        assertEquals(OpenBotWebhookOutcome.ACCEPTED, classifyOpenBotWebhookStatus(200))
        assertEquals(OpenBotWebhookOutcome.RETRYABLE, classifyOpenBotWebhookStatus(429))
        assertEquals(OpenBotWebhookOutcome.RETRYABLE, classifyOpenBotWebhookStatus(500))
        assertEquals(OpenBotWebhookOutcome.RETRYABLE, classifyOpenBotWebhookStatus(503))
        assertEquals(OpenBotWebhookOutcome.CONFIG_ERROR, classifyOpenBotWebhookStatus(401))
        assertEquals(OpenBotWebhookOutcome.CONFIG_ERROR, classifyOpenBotWebhookStatus(403))
        assertEquals(OpenBotWebhookOutcome.CONFIG_ERROR, classifyOpenBotWebhookStatus(404))
        assertEquals(OpenBotWebhookOutcome.CONFIG_ERROR, classifyOpenBotWebhookStatus(409))
    }

    @Test
    fun signatureUsesWholeSecretAndExactBody() {
        assertEquals(
            "5832d113515f8c5ea25664fb47327377a5739c493b703d76413d433832ba8a29",
            openBotSignature(
                secret = "whsec_test",
                timestamp = "1700000000",
                deliveryId = "content-studio-job42",
                body = "{\"type\":\"content-studio.job\"}"
            )
        )
    }

    @Test
    fun configValidationRequiresHttpsUrlAndSecret() {
        assertTrue(openBotWebhookConfigError("", "secret")!!.contains("URL"))
        assertTrue(openBotWebhookConfigError("http://example.com/hook", "secret")!!.contains("https"))
        assertTrue(openBotWebhookConfigError("https://example.com/hook", "")!!.contains("Secret"))
        assertNull(openBotWebhookConfigError("https://example.com/hook", "secret"))
    }

    @Test
    fun pendingRetryUsesBackoffAndConfigErrorNeedsManualRetry() {
        val pending = delivery(state = OPENBOT_WEBHOOK_PENDING, attempts = 1, updatedAt = 1_000L)
        assertFalse(shouldRetryOpenBotWebhook(pending, "waiting", now = 20_000L))
        assertTrue(shouldRetryOpenBotWebhook(pending, "waiting", now = 31_000L))
        assertTrue(shouldRetryOpenBotWebhook(pending, "waiting", now = 20_000L, force = true))

        val config = delivery(state = OPENBOT_WEBHOOK_CONFIG_ERROR, attempts = 1, updatedAt = 1_000L)
        assertFalse(shouldRetryOpenBotWebhook(config, "waiting", now = 999_000L))
        assertTrue(shouldRetryOpenBotWebhook(config, "waiting", now = 999_000L, force = true))

        val accepted = delivery(state = OPENBOT_WEBHOOK_ACCEPTED, attempts = 1, updatedAt = 1_000L)
        assertFalse(shouldRetryOpenBotWebhook(accepted, "waiting", now = 999_000L, force = true))
        assertFalse(shouldRetryOpenBotWebhook(pending, "processing", now = 999_000L, force = true))
    }

    @Test
    fun terminalJobsCleanUpWebhookRecords() {
        val deliveries = listOf(
            delivery(jobId = "waiting"),
            delivery(jobId = "processing"),
            delivery(jobId = "done"),
            delivery(jobId = "unknown")
        )
        val cleaned = cleanupOpenBotDeliveries(
            deliveries,
            mapOf(
                "waiting" to "waiting",
                "processing" to "processing",
                "done" to "done"
            )
        )
        assertEquals(listOf("waiting", "unknown"), cleaned.map { it.jobId })
    }

    private fun delivery(
        jobId: String = "job42",
        state: String = OPENBOT_WEBHOOK_PENDING,
        attempts: Int = 0,
        updatedAt: Long = 0L
    ) = OpenBotWebhookDelivery(
        jobId = jobId,
        title = "Judul",
        createdAt = "2027-01-01T08:00:00Z",
        body = buildOpenBotJobPayload(jobId, "Judul", "2027-01-01T08:00:00Z"),
        idempotencyKey = openBotIdempotencyKey(jobId),
        state = state,
        attempts = attempts,
        updatedAt = updatedAt
    )
}
