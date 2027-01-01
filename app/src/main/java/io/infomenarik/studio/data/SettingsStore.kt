package io.infomenarik.studio.data

import android.content.Context
import io.infomenarik.studio.util.DEFAULT_LINK_SUFFIX
import org.json.JSONArray
import org.json.JSONObject

const val DEFAULT_ROUTER_BASE = "https://router.neuraly.web.id"
private const val LEGACY_ROUTER_BASE = "https://rmswh74.abc-tunnel.us"

data class AppSettings(
    val routerBase: String = DEFAULT_ROUTER_BASE,
    val apiKey: String = "",
    val ttsModel: String = "gemini/gemini-3.1-flash-tts-preview",
    val voice: String = "Kore",
    val email: String = "ywildan@proton.me",
    val language: String = "Indonesian",
    val arenaUrl: String = "https://arena.ai/chat",
    val arenaMode: String = "Direct",
    val arenaModel: String = "claude-sonnet-5-5-high",
    val instaboxApiKey: String = "",
    val instaboxMachineId: String = "",
    val promptDropBase: String = "https://prompt.neuraly.web.id",
    val promptDropSyncKey: String = "",
    val autoPromptDrop: Boolean = false,
    val uiMode: String = "V1",
    val telegramBotToken: String = "",
    val telegramChatId: String = "",
    val linkSuffix: String = DEFAULT_LINK_SUFFIX,
    val autoCleanAudio: Boolean = true,
    val deliveryMode: String = DELIVERY_MODE_ARENA,
    val openBotWebhookUrl: String = "",
    val openBotWebhookSecret: String = ""
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("studio_settings", Context.MODE_PRIVATE)

    fun load(): AppSettings {
        val storedRouter = prefs.getString("routerBase", null)?.trim().orEmpty()
        val routerBase = if (storedRouter.isBlank() ||
            storedRouter.trimEnd('/').equals(LEGACY_ROUTER_BASE, ignoreCase = true)
        ) {
            DEFAULT_ROUTER_BASE
        } else {
            storedRouter
        }
        return AppSettings(
            routerBase = routerBase,
            apiKey = prefs.getString("apiKey", "").orEmpty(),
            ttsModel = prefs.getString("ttsModel", null) ?: AppSettings().ttsModel,
            voice = prefs.getString("voice", null) ?: AppSettings().voice,
            email = prefs.getString("email", null) ?: AppSettings().email,
            language = prefs.getString("language", null) ?: AppSettings().language,
            arenaUrl = prefs.getString("arenaUrl", null) ?: AppSettings().arenaUrl,
            arenaMode = prefs.getString("arenaMode", null) ?: AppSettings().arenaMode,
            arenaModel = prefs.getString("arenaModel", null) ?: AppSettings().arenaModel,
            instaboxApiKey = prefs.getString("instaboxApiKey", "").orEmpty(),
            instaboxMachineId = prefs.getString("instaboxMachineId", null) ?: AppSettings().instaboxMachineId,
            promptDropBase = prefs.getString("promptDropBase", null) ?: AppSettings().promptDropBase,
            promptDropSyncKey = prefs.getString("promptDropSyncKey", "").orEmpty(),
            autoPromptDrop = prefs.getBoolean("autoPromptDrop", false),
            uiMode = prefs.getString("uiMode", "V1")?.takeIf { it == "V2" } ?: "V1",
            telegramBotToken = prefs.getString("telegramBotToken", "").orEmpty(),
            telegramChatId = prefs.getString("telegramChatId", "").orEmpty(),
            linkSuffix = prefs.getString("linkSuffix", null) ?: DEFAULT_LINK_SUFFIX,
            autoCleanAudio = prefs.getBoolean("autoCleanAudio", true),
            deliveryMode = normalizeDeliveryMode(prefs.getString("deliveryMode", DELIVERY_MODE_ARENA)),
            openBotWebhookUrl = prefs.getString("openBotWebhookUrl", "").orEmpty(),
            openBotWebhookSecret = prefs.getString("openBotWebhookSecret", "").orEmpty()
        )
    }

    fun save(settings: AppSettings) {
        prefs.edit()
            .putString("routerBase", settings.routerBase)
            .putString("apiKey", settings.apiKey)
            .putString("ttsModel", settings.ttsModel)
            .putString("voice", settings.voice)
            .putString("email", settings.email)
            .putString("language", settings.language)
            .putString("arenaUrl", settings.arenaUrl)
            .putString("arenaMode", settings.arenaMode)
            .putString("arenaModel", settings.arenaModel)
            .putString("instaboxApiKey", settings.instaboxApiKey)
            .putString("instaboxMachineId", settings.instaboxMachineId)
            .putString("promptDropBase", settings.promptDropBase)
            .putString("promptDropSyncKey", settings.promptDropSyncKey)
            .putBoolean("autoPromptDrop", settings.autoPromptDrop)
            .putString("uiMode", settings.uiMode)
            .putString("telegramBotToken", settings.telegramBotToken)
            .putString("telegramChatId", settings.telegramChatId)
            .putString("linkSuffix", settings.linkSuffix)
            .putBoolean("autoCleanAudio", settings.autoCleanAudio)
            .putString("deliveryMode", normalizeDeliveryMode(settings.deliveryMode))
            .putString("openBotWebhookUrl", settings.openBotWebhookUrl.trim())
            .putString("openBotWebhookSecret", settings.openBotWebhookSecret.trim())
            .apply()
    }

    fun processedPromptIds(): Set<String> = processedPromptIdList().toSet()

    fun processedPromptIdList(): List<String> {
        val ordered = prefs.getString("promptDropProcessedOrder", null)
        if (!ordered.isNullOrBlank()) {
            val parsed = runCatching {
                val array = JSONArray(ordered)
                buildList {
                    for (index in 0 until array.length()) {
                        val id = array.optString(index).trim()
                        if (id.isNotBlank()) add(id)
                    }
                }
            }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) return parsed.distinct()
        }
        return prefs.getStringSet("promptDropProcessed", emptySet())
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?: emptyList()
    }

    fun saveProcessedPromptIds(ids: Collection<String>) {
        val ordered = ids.filter { it.isNotBlank() }.distinct()
            .let { if (it.size <= 1000) it else it.takeLast(1000) }
        prefs.edit()
            .putString("promptDropProcessedOrder", JSONArray(ordered).toString())
            .putStringSet("promptDropProcessed", ordered.toSet())
            .apply()
    }

    fun pendingApprovals(): List<PendingApproval> {
        val raw = prefs.getString("promptDropPendingApprovals", null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val entryId = item.optString("entryId").trim()
                    if (entryId.isBlank()) continue
                    add(
                        PendingApproval(
                            entryId = entryId,
                            title = item.optString("title"),
                            createdAt = item.optString("createdAt"),
                            updatedAt = item.optString("updatedAt"),
                            source = item.optString("source"),
                            videoFormat = item.optString("videoFormat", "short"),
                            master = item.optString("master"),
                            narator = item.optString("narator"),
                            naratorBatch2 = item.optString("naratorBatch2"),
                            error = item.optString("error"),
                            queuedAt = item.optLong("queuedAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun savePendingApprovals(queue: List<PendingApproval>) {
        val array = JSONArray()
        queue.distinctBy { it.entryId }.forEach { item ->
            array.put(
                JSONObject()
                    .put("entryId", item.entryId)
                    .put("title", item.title)
                    .put("createdAt", item.createdAt)
                    .put("updatedAt", item.updatedAt)
                    .put("source", item.source)
                    .put("videoFormat", item.videoFormat)
                    .put("master", item.master)
                    .put("narator", item.narator)
                    .put("naratorBatch2", item.naratorBatch2)
                    .put("error", item.error)
                    .put("queuedAt", item.queuedAt)
            )
        }
        prefs.edit().putString("promptDropPendingApprovals", array.toString()).apply()
    }

    fun isPromptDropBaselineDone(): Boolean =
        prefs.getBoolean("promptDropBaselineDone", false)

    fun setPromptDropBaselineDone(done: Boolean) {
        prefs.edit().putBoolean("promptDropBaselineDone", done).apply()
    }

    fun openBotWebhookDeliveries(): List<OpenBotWebhookDelivery> {
        val raw = prefs.getString("openBotWebhookDeliveries", null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val jobId = item.optString("jobId").trim()
                    val body = item.optString("body")
                    val idempotencyKey = item.optString("idempotencyKey").trim()
                    if (jobId.isBlank() || body.isBlank() || idempotencyKey.isBlank()) continue
                    add(
                        OpenBotWebhookDelivery(
                            jobId = jobId,
                            title = item.optString("title"),
                            createdAt = item.optString("createdAt"),
                            body = body,
                            idempotencyKey = idempotencyKey,
                            state = item.optString("state", OPENBOT_WEBHOOK_PENDING),
                            lastError = item.optString("lastError"),
                            attempts = item.optInt("attempts", 0),
                            updatedAt = item.optLong("updatedAt", 0L)
                        )
                    )
                }
            }.distinctBy { it.jobId }
        }.getOrDefault(emptyList())
    }

    fun saveOpenBotWebhookDeliveries(deliveries: List<OpenBotWebhookDelivery>) {
        val array = JSONArray()
        deliveries.distinctBy { it.jobId }.takeLast(100).forEach { item ->
            array.put(
                JSONObject()
                    .put("jobId", item.jobId)
                    .put("title", item.title)
                    .put("createdAt", item.createdAt)
                    .put("body", item.body)
                    .put("idempotencyKey", item.idempotencyKey)
                    .put("state", item.state)
                    .put("lastError", item.lastError)
                    .put("attempts", item.attempts)
                    .put("updatedAt", item.updatedAt)
            )
        }
        prefs.edit().putString("openBotWebhookDeliveries", array.toString()).apply()
    }

    fun resetPromptDropState() {
        prefs.edit()
            .remove("promptDropProcessed")
            .remove("promptDropProcessedOrder")
            .remove("promptDropPendingApprovals")
            .putBoolean("promptDropBaselineDone", false)
            .apply()
    }
}
