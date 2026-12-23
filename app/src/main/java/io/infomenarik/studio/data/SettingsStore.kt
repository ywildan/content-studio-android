package io.infomenarik.studio.data

import android.content.Context
import io.infomenarik.studio.util.DEFAULT_LINK_SUFFIX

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
    val deliveryMode: String = "arena"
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
            deliveryMode = prefs.getString("deliveryMode", "arena")?.takeIf { it == "agy" } ?: "arena"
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
            .putString("deliveryMode", settings.deliveryMode)
            .apply()
    }

    fun processedPromptIds(): Set<String> =
        prefs.getStringSet("promptDropProcessed", emptySet())?.toSet() ?: emptySet()

    fun saveProcessedPromptIds(ids: Set<String>) {
        prefs.edit().putStringSet("promptDropProcessed", ids.toSet()).apply()
    }

    fun isPromptDropBaselineDone(): Boolean =
        prefs.getBoolean("promptDropBaselineDone", false)

    fun setPromptDropBaselineDone(done: Boolean) {
        prefs.edit().putBoolean("promptDropBaselineDone", done).apply()
    }

    fun resetPromptDropState() {
        prefs.edit()
            .remove("promptDropProcessed")
            .putBoolean("promptDropBaselineDone", false)
            .apply()
    }
}
