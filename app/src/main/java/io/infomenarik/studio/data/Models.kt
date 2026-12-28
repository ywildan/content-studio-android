package io.infomenarik.studio.data

import org.json.JSONObject
import java.util.UUID

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val narration: String = "",
    val narrationBatch2: String = "",
    val videoFormat: String = "short",
    val promptNarration: String = "",
    val masterPrompt: String = "",
    val ttsModel: String = "",
    val voice: String = "",
    val voLink: String = "",
    val voLink2: String = "",
    val transcriptLink: String = "",
    val transcriptLink2: String = "",
    val videoLink: String = "",
    val audioFile: String = "",
    val audioBytes: Long = 0L,
    val audioAt: Long = 0L,
    val audioFile2: String = "",
    val audioBytes2: Long = 0L,
    val audioAt2: Long = 0L,
    val audioModel: String = "",
    val audioVoice: String = "",
    val audioTextHash: String = "",
    val audioTextHash2: String = "",
    val transcriptTextHash: String = "",
    val transcriptTextHash2: String = "",
    val voBatch1CompletedAt: Long = 0L,
    val arenaLink: String = "",
    val arenaLinkHash: String = "",
    val agyJobId: String = "",
    val stage: Int = 1
) {
    val isLongVideo: Boolean
        get() = videoFormat.equals("long", ignoreCase = true) || narrationBatch2.isNotBlank()

    val voBatchCount: Int
        get() = if (isLongVideo) 2 else 1

    fun narrationForBatch(batch: Int): String =
        if (batch == 2) narrationBatch2 else narration

    fun voLinkForBatch(batch: Int): String =
        if (batch == 2) voLink2 else voLink

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("narration", narration)
        put("narrationBatch2", narrationBatch2)
        put("videoFormat", videoFormat)
        put("promptNarration", promptNarration)
        put("masterPrompt", masterPrompt)
        put("ttsModel", ttsModel)
        put("voice", voice)
        put("voLink", voLink)
        put("voLink2", voLink2)
        put("transcriptLink", transcriptLink)
        put("transcriptLink2", transcriptLink2)
        put("videoLink", videoLink)
        put("audioFile", audioFile)
        put("audioBytes", audioBytes)
        put("audioAt", audioAt)
        put("audioFile2", audioFile2)
        put("audioBytes2", audioBytes2)
        put("audioAt2", audioAt2)
        put("audioModel", audioModel)
        put("audioVoice", audioVoice)
        put("audioTextHash", audioTextHash)
        put("audioTextHash2", audioTextHash2)
        put("transcriptTextHash", transcriptTextHash)
        put("transcriptTextHash2", transcriptTextHash2)
        put("voBatch1CompletedAt", voBatch1CompletedAt)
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
            narrationBatch2 = json.optString("narrationBatch2"),
            videoFormat = json.optString("videoFormat")
                .ifBlank { if (json.optString("narrationBatch2").isNotBlank()) "long" else "short" },
            promptNarration = json.optString("promptNarration"),
            masterPrompt = json.optString("masterPrompt"),
            ttsModel = json.optString("ttsModel"),
            voice = json.optString("voice"),
            voLink = json.optString("voLink"),
            voLink2 = json.optString("voLink2"),
            transcriptLink = json.optString("transcriptLink"),
            transcriptLink2 = json.optString("transcriptLink2"),
            videoLink = json.optString("videoLink"),
            audioFile = json.optString("audioFile"),
            audioBytes = json.optLong("audioBytes", 0L),
            audioAt = json.optLong("audioAt", 0L),
            audioFile2 = json.optString("audioFile2"),
            audioBytes2 = json.optLong("audioBytes2", 0L),
            audioAt2 = json.optLong("audioAt2", 0L),
            audioModel = json.optString("audioModel"),
            audioVoice = json.optString("audioVoice"),
            audioTextHash = json.optString("audioTextHash"),
            audioTextHash2 = json.optString("audioTextHash2"),
            transcriptTextHash = json.optString("transcriptTextHash"),
            transcriptTextHash2 = json.optString("transcriptTextHash2"),
            voBatch1CompletedAt = json.optLong("voBatch1CompletedAt", 0L),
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
