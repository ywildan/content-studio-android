package io.infomenarik.studio.data

import android.content.Context

data class AppSettings(
    val routerBase: String = "https://rmswh74.abc-tunnel.us",
    val apiKey: String = "",
    val ttsModel: String = "gemini/gemini-3.1-flash-tts-preview",
    val voice: String = "Kore",
    val email: String = "ywildan@proton.me",
    val language: String = "Indonesian",
    val arenaUrl: String = "https://arena.ai/chat",
    val arenaMode: String = "Direct",
    val arenaModel: String = "claude-sonnet-5-5-high",
    val instaboxApiKey: String = "",
    val instaboxMachineId: String = "m_agrgme5izyurkkq4csjvxb3sye"
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("studio_settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        routerBase = prefs.getString("routerBase", null) ?: AppSettings().routerBase,
        apiKey = prefs.getString("apiKey", "").orEmpty(),
        ttsModel = prefs.getString("ttsModel", null) ?: AppSettings().ttsModel,
        voice = prefs.getString("voice", null) ?: AppSettings().voice,
        email = prefs.getString("email", null) ?: AppSettings().email,
        language = prefs.getString("language", null) ?: AppSettings().language,
        arenaUrl = prefs.getString("arenaUrl", null) ?: AppSettings().arenaUrl,
        arenaMode = prefs.getString("arenaMode", null) ?: AppSettings().arenaMode,
        arenaModel = prefs.getString("arenaModel", null) ?: AppSettings().arenaModel,
        instaboxApiKey = prefs.getString("instaboxApiKey", "").orEmpty(),
        instaboxMachineId = prefs.getString("instaboxMachineId", null) ?: AppSettings().instaboxMachineId
    )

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
            .apply()
    }
}
