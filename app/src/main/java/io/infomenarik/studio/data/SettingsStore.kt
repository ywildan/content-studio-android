package io.infomenarik.studio.data

import android.content.Context

data class AppSettings(
    val routerBase: String = "https://rmswh74.abc-tunnel.us",
    val apiKey: String = "",
    val ttsModel: String = "gemini/gemini-3.1-flash-tts-preview",
    val voice: String = "Kore",
    val email: String = "ywildan@proton.me",
    val language: String = "Indonesian"
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("studio_settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        routerBase = prefs.getString("routerBase", null) ?: AppSettings().routerBase,
        apiKey = prefs.getString("apiKey", "").orEmpty(),
        ttsModel = prefs.getString("ttsModel", null) ?: AppSettings().ttsModel,
        voice = prefs.getString("voice", null) ?: AppSettings().voice,
        email = prefs.getString("email", null) ?: AppSettings().email,
        language = prefs.getString("language", null) ?: AppSettings().language
    )

    fun save(settings: AppSettings) {
        prefs.edit()
            .putString("routerBase", settings.routerBase)
            .putString("apiKey", settings.apiKey)
            .putString("ttsModel", settings.ttsModel)
            .putString("voice", settings.voice)
            .putString("email", settings.email)
            .putString("language", settings.language)
            .apply()
    }
}
