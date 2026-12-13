package io.infomenarik.studio

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.infomenarik.studio.data.AppSettings
import io.infomenarik.studio.data.Project
import io.infomenarik.studio.data.ProjectStore
import io.infomenarik.studio.data.SettingsStore
import io.infomenarik.studio.net.GetSharedClient
import io.infomenarik.studio.net.Http
import io.infomenarik.studio.net.TtsClient
import io.infomenarik.studio.util.formatBytes
import io.infomenarik.studio.util.sanitizeFileName
import io.infomenarik.studio.util.sha256
import io.infomenarik.studio.util.slugify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app: Context = application
    private val settingsStore = SettingsStore(application)
    private val projectStore = ProjectStore(application)
    private val ttsClient = TtsClient()
    private val getSharedClient = GetSharedClient()

    var settings by mutableStateOf(settingsStore.load())
        private set

    var projects by mutableStateOf(projectStore.list())
        private set

    var current by mutableStateOf<Project?>(null)
        private set

    var showSettings by mutableStateOf(false)
        private set

    var busy by mutableStateOf<String?>(null)
        private set

    var toast by mutableStateOf<String?>(null)
        private set

    var testing by mutableStateOf(false)
        private set

    var testResult by mutableStateOf<String?>(null)
        private set

    var showArena by mutableStateOf(false)
        private set

    var ttsError by mutableStateOf<String?>(null)
        private set

    var ttsTestResult by mutableStateOf<String?>(null)
        private set

    var testingTts by mutableStateOf(false)
        private set

    private var saveJob: Job? = null

    fun notify(message: String) {
        toast = message
    }

    fun consumeToast() {
        toast = null
    }

    fun openProject(id: String) {
        current = projects.firstOrNull { it.id == id }
        showSettings = false
    }

    fun newProject(title: String) {
        val project = Project(title = title.trim().ifBlank { "Tanpa judul" })
        projectStore.save(project)
        projects = projectStore.list()
        current = project
        showSettings = false
    }

    fun closeProject() {
        saveNow()
        projects = projectStore.list()
        current = null
    }

    fun openSettings() {
        saveNow()
        showSettings = true
    }

    fun closeSettings() {
        showSettings = false
    }

    fun openArena() {
        if (current == null) return
        saveNow()
        showArena = true
    }

    fun closeArena() {
        showArena = false
    }

    fun goBack() {
        when {
            showArena -> showArena = false
            showSettings -> showSettings = false
            current != null -> closeProject()
        }
    }

    fun update(transform: (Project) -> Project) {
        val project = current ?: return
        val next = transform(project).copy(updatedAt = System.currentTimeMillis())
        current = next
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(400)
            if (current?.id == next.id) {
                current?.let { projectStore.save(it) }
                projects = projectStore.list()
            }
        }
    }

    fun saveNow() {
        val project = current ?: return
        saveJob?.cancel()
        projectStore.save(project)
        projects = projectStore.list()
    }

    fun setStage(stage: Int) {
        update { it.copy(stage = stage.coerceIn(1, 4)) }
        saveNow()
    }

    fun saveSettings(newSettings: AppSettings) {
        saveSettingsSilently(newSettings)
        notify("Pengaturan disimpan")
    }

    fun saveSettingsSilently(newSettings: AppSettings) {
        val normalized = newSettings.copy(routerBase = Http.normalizeBase(newSettings.routerBase))
        settingsStore.save(normalized)
        settings = normalized
    }

    fun testRouter(baseUrl: String, apiKey: String) {
        if (testing) return
        testing = true
        testResult = null
        viewModelScope.launch {
            testResult = try {
                ttsClient.testConnection(baseUrl, apiKey)
            } catch (error: Exception) {
                error.message ?: "Gagal menghubungi 9Router."
            } finally {
                testing = false
            }
        }
    }

    fun testTts(baseUrl: String, apiKey: String, model: String, voice: String, language: String) {
        if (testingTts) return
        testingTts = true
        ttsTestResult = null
        viewModelScope.launch {
            try {
                ttsClient.synthesize(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    modelBase = model,
                    voice = voice,
                    text = "Tes suara Content Studio.",
                    language = language
                )
                ttsTestResult = "TTS OK. Key, URL, dan model valid."
            } catch (error: Exception) {
                ttsTestResult = error.message ?: "TTS gagal."
            } finally {
                testingTts = false
            }
        }
    }

    fun synthesize() {
        if (busy != null) return
        val project = current ?: return
        val text = project.narration.trim()
        if (text.isEmpty()) {
            notify("Narasi masih kosong.")
            return
        }
        if (settings.apiKey.isBlank()) {
            notify("Isi API key 9Router di Pengaturan dulu.")
            return
        }
        val model = project.ttsModel.ifBlank { settings.ttsModel }
        val voice = project.voice.ifBlank { settings.voice }

        ttsError = null
        busy = "Menyintesis VO Gemini..."
        viewModelScope.launch {
            try {
                val bytes = ttsClient.synthesize(
                    baseUrl = settings.routerBase,
                    apiKey = settings.apiKey,
                    modelBase = model,
                    voice = voice,
                    text = text,
                    language = settings.language
                )
                withContext(Dispatchers.IO) {
                    projectStore.audioFile(project.id).writeBytes(bytes)
                }
                val file = projectStore.audioFile(project.id)
                update {
                    it.copy(
                        audioFile = file.absolutePath,
                        audioBytes = bytes.size.toLong(),
                        audioAt = System.currentTimeMillis(),
                        audioModel = model,
                        audioVoice = voice,
                        audioTextHash = text.sha256()
                    )
                }
                saveNow()
                ttsError = null
                notify("VO selesai (" + formatBytes(bytes.size.toLong()) + ").")
            } catch (error: Exception) {
                val message = error.message ?: "TTS gagal."
                ttsError = message
                notify(message)
            } finally {
                busy = null
            }
        }
    }

    fun uploadVoAndTranscript() {
        if (busy != null) return
        val project = current ?: return
        val audio = File(project.audioFile)
        if (project.audioFile.isBlank() || !audio.exists()) {
            notify("Buat VO dulu sebelum upload.")
            return
        }
        if (project.narration.isBlank()) {
            notify("Narasi masih kosong.")
            return
        }

        busy = "Mengunggah VO ke GetShared..."
        viewModelScope.launch {
            try {
                val audioResult = getSharedClient.upload(
                    file = audio,
                    displayName = slugify(project.title) + ".wav",
                    email = settings.email,
                    mime = "audio/wav"
                )
                update { it.copy(voLink = audioResult.link) }
                saveNow()

                busy = "Mengunggah transkrip..."
                val transcript = File(app.cacheDir, slugify(project.title) + "-transcript.txt")
                transcript.writeText(project.narration + "\r\n")
                val transcriptResult = try {
                    getSharedClient.upload(
                        file = transcript,
                        displayName = transcript.name,
                        email = settings.email,
                        mime = "text/plain"
                    )
                } finally {
                    transcript.delete()
                }
                update {
                    it.copy(
                        transcriptLink = transcriptResult.link,
                        transcriptTextHash = project.narration.sha256()
                    )
                }
                saveNow()

                notify(
                    if (audioResult.verified && transcriptResult.verified) {
                        "VO + transkrip terupload."
                    } else {
                        "Terupload, tapi verifikasi unduhan gagal."
                    }
                )
            } catch (error: Exception) {
                notify(error.message ?: "Upload gagal.")
            } finally {
                busy = null
            }
        }
    }

    fun uploadVideo(uri: Uri) {
        if (busy != null) return
        val project = current ?: return
        val resolver = app.contentResolver
        val displayName = queryDisplayName(uri) ?: "video.mp4"
        val safeName = sanitizeFileName(displayName)
        val temp = File(app.cacheDir, "upload-" + System.currentTimeMillis() + "-" + safeName)

        busy = "Menyiapkan video..."
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Tidak bisa membaca file video.")
                }
                busy = "Mengunggah video ke GetShared... (bisa beberapa menit)"
                val result = getSharedClient.upload(
                    file = temp,
                    displayName = safeName,
                    email = settings.email,
                    mime = "application/octet-stream"
                )
                update { it.copy(videoLink = result.link) }
                saveNow()
                notify(
                    if (result.verified) "Video final terupload."
                    else "Video terupload, tapi verifikasi gagal."
                )
            } catch (error: Exception) {
                notify(error.message ?: "Upload video gagal.")
            } finally {
                temp.delete()
                busy = null
            }
        }
    }

    fun setVideoLink(link: String) {
        val value = link.trim()
        if (!value.startsWith("https://")) {
            notify("Link harus dimulai https://")
            return
        }
        update { it.copy(videoLink = value) }
        saveNow()
        notify("Link video disimpan.")
    }

    fun deleteCurrent() {
        if (busy != null) {
            notify("Tunggu proses selesai dulu.")
            return
        }
        val project = current ?: return
        projectStore.delete(project)
        projects = projectStore.list()
        current = null
        notify("Project dihapus.")
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }
}
