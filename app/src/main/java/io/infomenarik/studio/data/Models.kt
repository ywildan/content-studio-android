package io.infomenarik.studio.data

import org.json.JSONObject
import java.util.UUID

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val narration: String = "",
    val promptNarration: String = "",
    val masterPrompt: String = "",
    val ttsModel: String = "",
    val voice: String = "",
    val voLink: String = "",
    val transcriptLink: String = "",
    val videoLink: String = "",
    val audioFile: String = "",
    val audioBytes: Long = 0L,
    val audioAt: Long = 0L,
    val audioModel: String = "",
    val audioVoice: String = "",
    val audioTextHash: String = "",
    val transcriptTextHash: String = "",
    val arenaLink: String = "",
    val arenaLinkHash: String = "",
    val agyJobId: String = "",
    val stage: Int = 1
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("narration", narration)
        put("promptNarration", promptNarration)
        put("masterPrompt", masterPrompt)
        put("ttsModel", ttsModel)
        put("voice", voice)
        put("voLink", voLink)
        put("transcriptLink", transcriptLink)
        put("videoLink", videoLink)
        put("audioFile", audioFile)
        put("audioBytes", audioBytes)
        put("audioAt", audioAt)
        put("audioModel", audioModel)
        put("audioVoice", audioVoice)
        put("audioTextHash", audioTextHash)
        put("transcriptTextHash", transcriptTextHash)
        put("arenaLink", arenaLink)
        put("arenaLinkHash", arenaLinkHash)
        put("agyJobId", agyJobId)
        put("stage", stage)
    }

    companion object {
        fun fromJson(json: JSONObject): Project = Project(
            id = json.optString("id", UUID.randomUUID().toString()),
            title = json.optString("title"),
            createdAt = json.optLong("createdAt", System.currentTimeMillis()),
            updatedAt = json.optLong("updatedAt", System.currentTimeMillis()),
            narration = json.optString("narration"),
            promptNarration = json.optString("promptNarration"),
            masterPrompt = json.optString("masterPrompt"),
            ttsModel = json.optString("ttsModel"),
            voice = json.optString("voice"),
            voLink = json.optString("voLink"),
            transcriptLink = json.optString("transcriptLink"),
            videoLink = json.optString("videoLink"),
            audioFile = json.optString("audioFile"),
            audioBytes = json.optLong("audioBytes", 0L),
            audioAt = json.optLong("audioAt", 0L),
            audioModel = json.optString("audioModel"),
            audioVoice = json.optString("audioVoice"),
            audioTextHash = json.optString("audioTextHash"),
            transcriptTextHash = json.optString("transcriptTextHash"),
            arenaLink = json.optString("arenaLink"),
            arenaLinkHash = json.optString("arenaLinkHash"),
            agyJobId = json.optString("agyJobId"),
            stage = json.optInt("stage", 1)
        )
    }
}

/** Ringkasan pemakaian penyimpanan lokal yang ditampilkan di Pengaturan. */
data class StorageInfo(
    val audioBytes: Long = 0L,
    val audioCount: Int = 0,
    val cacheBytes: Long = 0L,
    val cacheCount: Int = 0
)
