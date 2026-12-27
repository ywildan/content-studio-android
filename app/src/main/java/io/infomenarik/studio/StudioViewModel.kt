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
import io.infomenarik.studio.data.AutoFlowState
import io.infomenarik.studio.data.Project
import io.infomenarik.studio.data.ProjectStore
import io.infomenarik.studio.data.SettingsStore
import io.infomenarik.studio.data.StorageInfo
import io.infomenarik.studio.data.RouterPhase
import io.infomenarik.studio.data.RouterState
import io.infomenarik.studio.net.GetSharedClient
import io.infomenarik.studio.net.Http
import io.infomenarik.studio.net.AgyJob
import io.infomenarik.studio.net.PromptDropClient
import io.infomenarik.studio.net.PromptDropEntry
import io.infomenarik.studio.net.TelegramClient
import io.infomenarik.studio.net.TtsClient
import io.infomenarik.studio.util.buildArenaBlock
import io.infomenarik.studio.util.buildLinkMessage
import io.infomenarik.studio.util.formatBytes
import io.infomenarik.studio.util.isNeuralyStudioPackage
import io.infomenarik.studio.util.sanitizeFileName
import io.infomenarik.studio.util.sha256
import io.infomenarik.studio.util.slugify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app: Context = application
    private val settingsStore = SettingsStore(application)
    private val projectStore = ProjectStore(application)
    private val ttsClient = TtsClient()
    private val getSharedClient = GetSharedClient()
    private val promptDropClient = PromptDropClient()
    private val telegramClient = TelegramClient()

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

    var testingTelegram by mutableStateOf(false)
        private set

    var telegramTestResult by mutableStateOf<String?>(null)
        private set

    var routerState by mutableStateOf(RouterState())
        private set

    var arenaLinkBusy by mutableStateOf(false)
        private set

    var arenaLinkError by mutableStateOf<String?>(null)
        private set

    var autoNotice by mutableStateOf<String?>(null)
        private set

    var autoProjectId by mutableStateOf<String?>(null)
        private set

    var autoFlow by mutableStateOf<AutoFlowState?>(null)
        private set

    var agyJobs by mutableStateOf<List<AgyJob>>(emptyList())
        private set

    var agySubmitBusy by mutableStateOf(false)
        private set

    var storageInfo by mutableStateOf(StorageInfo())
        private set

    private var arenaLinkJob: Job? = null
    private var autoSyncJob: Job? = null
    private var autoCheckJob: Job? = null

    private val healthClient = Http.client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private var routerCheckJob: Job? = null
    private var routerMonitorJob: Job? = null

    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { cleanupStaleTempFiles() }
            if (settings.autoCleanAudio) cleanUploadedAudioFiles()
            refreshStorageInfo()
        }
    }

    /** Hapus sisa berkas sementara: salinan video, transkrip, arena, dan WAV yatim. */
    private fun cleanupStaleTempFiles() {
        val cache = app.cacheDir
        cache.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val name = file.name
            if (name.startsWith("upload-") || name.startsWith("arena-") || name.endsWith("-transcript.txt")) {
                file.delete()
            }
        }
        val dir = File(app.filesDir, "projects")
        val ids = projectStore.list().map { it.id }.toSet()
        dir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            if (file.name.endsWith(".json.tmp")) file.delete()
            if (file.extension == "wav" && file.nameWithoutExtension !in ids) file.delete()
        }
    }

    private fun dirBytes(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun computeStorageInfo(): StorageInfo {
        var audioBytes = 0L
        var audioCount = 0
        for (project in projectStore.list()) {
            if (project.audioFile.isBlank()) continue
            val file = File(project.audioFile)
            if (file.exists()) {
                audioBytes += file.length()
                audioCount += 1
            }
        }
        var cacheBytes = 0L
        var cacheCount = 0
        app.cacheDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                cacheBytes += file.length()
                cacheCount += 1
            }
        }
        return StorageInfo(audioBytes, audioCount, cacheBytes, cacheCount)
    }

    fun refreshStorageInfo() {
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { computeStorageInfo() }
            storageInfo = info
        }
    }

    /** Hapus WAV lokal untuk project yang sudah punya link VO (tanpa menghapus project). */
    private suspend fun cleanUploadedAudioFiles(): Long {
        val snapshot = projectStore.list()
        val clear = mutableListOf<Project>()
        var freed = 0L
        withContext(Dispatchers.IO) {
            for (project in snapshot) {
                if (project.voLink.isBlank() || project.audioFile.isBlank()) continue
                val file = File(project.audioFile)
                if (file.exists()) {
                    val size = file.length()
                    if (!file.delete()) continue
                    freed += size
                }
                clear += project
            }
        }
        if (clear.isNotEmpty()) {
            for (project in clear) {
                projectStore.save(project.copy(audioFile = "", audioBytes = 0L))
            }
            projects = projectStore.list()
            current = current?.let { c -> projects.firstOrNull { it.id == c.id } ?: c }
        }
        return freed
    }

    /** Dipanggil setelah upload VO sukses bila autoCleanAudio aktif. */
    private suspend fun cleanUploadedAudioFor(projectId: String) {
        val fresh = projectStore.list().firstOrNull { it.id == projectId } ?: return
        if (fresh.voLink.isBlank()) return
        val path = fresh.audioFile
        if (path.isNotBlank()) {
            withContext(Dispatchers.IO) { runCatching { File(path).delete() } }
        }
        val updated = fresh.copy(audioFile = "", audioBytes = 0L)
        projectStore.save(updated)
        projects = projectStore.list()
        if (current?.id == projectId) current = updated
    }

    fun cleanCacheNow() {
        if (busy != null) {
            notify("Tunggu proses selesai dulu.")
            return
        }
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) {
                val before = dirBytes(app.cacheDir)
                cleanupStaleTempFiles()
                before - dirBytes(app.cacheDir)
            }
            refreshStorageInfo()
            notify("Cache sementara dibersihkan (${formatBytes(freed)}).")
        }
    }

    fun cleanUploadedAudioNow() {
        if (busy != null) {
            notify("Tunggu proses selesai dulu.")
            return
        }
        viewModelScope.launch {
            val freed = cleanUploadedAudioFiles()
            refreshStorageInfo()
            notify("Audio lokal yang sudah terunggah dihapus (${formatBytes(freed)}).")
        }
    }

    fun notify(message: String) {
        toast = message
    }

    fun consumeToast() {
        toast = null
    }

    fun openProject(id: String) {
        cancelArenaLink()
        current = projects.firstOrNull { it.id == id }
        showSettings = false
    }

    fun newProject(title: String) {
        cancelArenaLink()
        val project = Project(title = title.trim().ifBlank { "Tanpa judul" })
        projectStore.save(project)
        projects = projectStore.list()
        current = project
        showSettings = false
    }

    fun closeProject() {
        saveNow()
        cancelArenaLink()
        projects = projectStore.list()
        current = null
    }

    private fun cancelArenaLink() {
        arenaLinkJob?.cancel()
        arenaLinkJob = null
        arenaLinkBusy = false
        arenaLinkError = null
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
        val previous = settings
        val normalized = newSettings.copy(routerBase = Http.normalizeBase(newSettings.routerBase))
        settingsStore.save(normalized)
        settings = normalized
        val promptDropChanged = previous.promptDropBase != normalized.promptDropBase ||
            previous.promptDropSyncKey != normalized.promptDropSyncKey
        if (promptDropChanged) {
            settingsStore.resetPromptDropState()
            autoNotice = null
        }
        if (!normalized.autoPromptDrop) {
            autoNotice = null
        } else if (promptDropChanged || !previous.autoPromptDrop) {
            checkPromptDrop()
        }
        if (previous.uiMode != normalized.uiMode) {
            autoFlow = null
        }
        if (previous.routerBase != normalized.routerBase) {
            routerCheckJob?.cancel()
            routerCheckJob = null
            routerState = RouterState()
            checkRouterStatus()
        }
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

    fun testTelegram(botToken: String, chatId: String) {
        if (testingTelegram) return
        testingTelegram = true
        telegramTestResult = null
        viewModelScope.launch {
            try {
                telegramClient.sendMessage(botToken, chatId, "Tes dari Content Studio.")
                telegramTestResult = "Telegram OK. Bot token dan Chat ID valid."
            } catch (error: Exception) {
                telegramTestResult = error.message ?: "Tes Telegram gagal."
            } finally {
                testingTelegram = false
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

    /** Cek kesehatan 9Router (selalu online di Altare); tidak ada mesin yang dibangunkan. */
    fun checkRouterStatus() {
        if (routerCheckJob?.isActive == true) return
        val base = Http.normalizeBase(settings.routerBase)
        if (base.isBlank()) {
            routerState = RouterState(RouterPhase.ERROR, "URL 9Router belum diisi. Buka Pengaturan.")
            return
        }
        if (routerState.phase != RouterPhase.READY) {
            routerState = RouterState(RouterPhase.CHECKING, "Mengecek 9Router...")
        }
        routerCheckJob = viewModelScope.launch {
            routerState = if (routerHealthy(base)) {
                RouterState(RouterPhase.READY, "9Router siap.")
            } else {
                RouterState(
                    RouterPhase.ERROR,
                    "9Router belum merespons di $base. Cek koneksi internet lalu coba lagi."
                )
            }
        }
    }

    fun startRouterMonitor() {
        if (routerMonitorJob?.isActive == true) return
        routerMonitorJob = viewModelScope.launch {
            while (true) {
                checkRouterStatus()
                delay(15_000)
            }
        }
    }

    fun stopRouterMonitor() {
        routerMonitorJob?.cancel()
        routerMonitorJob = null
    }

    fun startAutoSync() {
        if (autoSyncJob?.isActive == true) return
        autoSyncJob = viewModelScope.launch {
            while (true) {
                checkPromptDrop()
                refreshAgyJobs()
                delay(10_000)
            }
        }
    }

    fun stopAutoSync() {
        autoSyncJob?.cancel()
        autoSyncJob = null
    }

    fun dismissAutoFlow() {
        if (autoFlow?.running == true) return
        autoFlow = null
    }

    private fun updateAutoFlowStep(projectId: String, step: Int, label: String) {
        val flow = autoFlow ?: return
        if (flow.projectId != projectId) return
        autoFlow = flow.copy(step = step, label = label)
    }

    private fun finishAutoFlow(
        projectId: String,
        error: String? = null,
        arenaLink: String = "",
        agyJobId: String = "",
        agyJobStatus: String = ""
    ) {
        val flow = autoFlow ?: return
        if (flow.projectId != projectId) return
        val sendText = if (arenaLink.isNotBlank()) {
            buildLinkMessage(arenaLink, settings.linkSuffix)
        } else {
            ""
        }
        autoFlow = flow.copy(
            step = flow.step,
            label = if (error == null) "Selesai" else flow.label,
            running = false,
            error = error,
            arenaLink = arenaLink,
            arenaSendText = sendText,
            telegramStatus = null,
            agyJobId = agyJobId,
            agyJobStatus = agyJobStatus
        )
    }

    private fun checkPromptDrop() {
        val cfg = settings
        if (!cfg.autoPromptDrop) return
        val base = Http.normalizeBase(cfg.promptDropBase)
        val syncKey = cfg.promptDropSyncKey.trim()
        if (base.isBlank() || syncKey.isBlank()) {
            autoNotice = "Auto butuh URL PromptDrop dan kunci sinkron APK."
            return
        }
        if (autoCheckJob?.isActive == true) return
        autoCheckJob = viewModelScope.launch {
            try {
                val entries = promptDropClient.inbox(base, syncKey)
                if (!settingsStore.isPromptDropBaselineDone()) {
                    val ids = settingsStore.processedPromptIds().toMutableSet()
                    entries.forEach { ids.add(it.id) }
                    settingsStore.saveProcessedPromptIds(trimProcessed(ids))
                    settingsStore.setPromptDropBaselineDone(true)
                    autoNotice = "Auto aktif · menunggu entri baru PromptDrop."
                    return@launch
                }
                val processed = settingsStore.processedPromptIds()
                val ready = entries
                    .filter { it.hasMaster && it.hasNarator && it.id !in processed }
                    .sortedBy { it.createdAt.ifBlank { it.updatedAt } }
                if (ready.isEmpty()) {
                    if (autoNotice == null || autoNotice!!.startsWith("Auto aktif")) {
                        autoNotice = "Auto aktif · menunggu entri baru PromptDrop."
                    }
                    return@launch
                }
                for (entry in ready) {
                    val latest = settings
                    if (!latest.autoPromptDrop ||
                        Http.normalizeBase(latest.promptDropBase) != base ||
                        latest.promptDropSyncKey.trim() != syncKey
                    ) {
                        break
                    }
                    if (entry.id in settingsStore.processedPromptIds()) continue
                    val content = try {
                        promptDropClient.fetchContent(base, entry.id)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        autoNotice = "Auto: gagal mengambil entri ${entry.id}: ${error.message ?: "jaringan"}"
                        continue
                    }
                    val master = content.master.trim()
                    val narator = content.narator.trim()
                    if (master.isBlank() || narator.isBlank()) continue
                    if (isNeuralyStudioPackage(entry.title, master)) {
                        val skipped = settingsStore.processedPromptIds().toMutableSet()
                        skipped.add(entry.id)
                        settingsStore.saveProcessedPromptIds(trimProcessed(skipped))
                        autoNotice = "Auto: entri \"${entry.title.ifBlank { entry.id }}\" diabaikan karena paket order Neuraly Studio, bukan kiriman pribadi."
                        continue
                    }
                    val ids = settingsStore.processedPromptIds().toMutableSet()
                    ids.add(entry.id)
                    settingsStore.saveProcessedPromptIds(trimProcessed(ids))
                    val project = createAutoProject(entry, master, narator)
                    autoFlow = AutoFlowState(
                        projectId = project.id,
                        title = project.title,
                        step = 1,
                        label = "Mengecek 9Router",
                        running = true
                    )
                    autoNotice = "Auto: memproses \"${project.title}\"..."
                    processAutoProject(project.id)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                autoNotice = "Auto: gagal cek PromptDrop (${error.message ?: "jaringan"})."
            }
        }
    }

    private fun trimProcessed(ids: Set<String>): Set<String> =
        if (ids.size <= 400) ids else ids.toList().takeLast(400).toSet()

    private fun createAutoProject(entry: PromptDropEntry, master: String, narator: String): Project {
        val fallbackTitle = narator.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() }
            ?.take(60)
            ?: "Project ${entry.id}"
        val project = Project(
            title = entry.title.trim().ifBlank { fallbackTitle },
            narration = narator,
            masterPrompt = master,
            ttsModel = settings.ttsModel,
            voice = settings.voice,
            stage = 2
        )
        projectStore.save(project)
        projects = projectStore.list()
        return project
    }

    private suspend fun processAutoProject(projectId: String) {
        autoProjectId = projectId
        try {
            processAutoProjectInner(projectId)
        } finally {
            if (autoProjectId == projectId) autoProjectId = null
        }
    }

    private suspend fun processAutoProjectInner(projectId: String) {
        val project = projectStore.list().firstOrNull { it.id == projectId } ?: return
        val cfg = settings
        val text = project.narration.trim()
        if (text.isBlank()) {
            val message = "Narasi kosong."
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: narasi kosong untuk \"${project.title}\"."
            return
        }
        if (cfg.apiKey.isBlank()) {
            val message = "API key 9Router belum diisi. Buka Pengaturan."
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: API key 9Router belum diisi. Project \"${project.title}\" sudah dibuat."
            notify("Auto: project \"${project.title}\" dibuat, tapi API key 9Router belum diisi.")
            return
        }
        autoNotice = "Auto: mengecek 9Router untuk \"${project.title}\"..."
        if (!ensureRouterReady()) {
            val message = "9Router belum merespons. Cek koneksi/Pengaturan lalu coba lagi."
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: 9Router belum merespons untuk \"${project.title}\". Buka project untuk coba lagi."
            notify("Auto: \"${project.title}\" dibuat, tapi 9Router belum merespons.")
            return
        }

        updateAutoFlowStep(projectId, 2, "Membuat VO (Gemini TTS)")
        autoNotice = "Auto: membuat VO \"${project.title}\"..."
        if (current?.id == projectId) ttsError = null
        val model = project.ttsModel.ifBlank { cfg.ttsModel }
        val voice = project.voice.ifBlank { cfg.voice }
        val bytes = try {
            ttsClient.synthesize(
                baseUrl = cfg.routerBase,
                apiKey = cfg.apiKey,
                modelBase = model,
                voice = voice,
                text = text,
                language = cfg.language
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val message = error.message ?: "TTS gagal"
            if (current?.id == projectId) ttsError = message
            finishAutoFlow(projectId, error = "VO gagal: $message")
            autoNotice = "Auto: VO gagal untuk \"${project.title}\": $message"
            notify("Auto: VO gagal untuk \"${project.title}\". Buka project untuk coba lagi.")
            return
        }

        val audioFile = projectStore.audioFile(projectId)
        withContext(Dispatchers.IO) { audioFile.writeBytes(bytes) }
        var updated = project.copy(
            audioFile = audioFile.absolutePath,
            audioBytes = bytes.size.toLong(),
            audioAt = System.currentTimeMillis(),
            audioModel = model,
            audioVoice = voice,
            audioTextHash = text.sha256(),
            stage = 2,
            updatedAt = System.currentTimeMillis()
        )
        projectStore.save(updated)
        syncProjectCollections(updated)

        updateAutoFlowStep(projectId, 3, "Upload VO + transkrip ke PromptDrop")
        autoNotice = "Auto: upload VO + transkrip \"${updated.title}\"..."
        val latest = settings
        val base = Http.normalizeBase(latest.promptDropBase)
        val syncKey = latest.promptDropSyncKey.trim()
        try {
            if (base.isBlank() || syncKey.isBlank()) {
                throw IllegalStateException("Kunci sinkron PromptDrop belum diisi.")
            }
            val audioUpload = promptDropClient.uploadFile(
                baseUrl = base,
                syncKey = syncKey,
                file = audioFile,
                displayName = slugify(updated.title) + ".wav",
                mime = "audio/wav"
            )
            val transcript = File(app.cacheDir, slugify(updated.title) + "-transcript.txt")
            val transcriptUpload = try {
                withContext(Dispatchers.IO) { transcript.writeText(text + "\r\n") }
                promptDropClient.uploadFile(
                    baseUrl = base,
                    syncKey = syncKey,
                    file = transcript,
                    displayName = transcript.name,
                    mime = "text/plain"
                )
            } finally {
                withContext(Dispatchers.IO) { transcript.delete() }
            }
            if (settings.autoCleanAudio) {
                withContext(Dispatchers.IO) { runCatching { audioFile.delete() } }
                updated = updated.copy(audioFile = "", audioBytes = 0L)
            }
            updated = updated.copy(
                voLink = audioUpload.link,
                transcriptLink = transcriptUpload.link,
                transcriptTextHash = text.sha256(),
                stage = 2,
                updatedAt = System.currentTimeMillis()
            )
            projectStore.save(updated)
            syncProjectCollections(updated)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val message = "VO jadi, tapi upload PromptDrop gagal: ${error.message ?: "upload gagal"}"
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: $message"
            notify("Auto: VO \"${updated.title}\" jadi, tapi upload ke PromptDrop gagal.")
            return
        }

        val agyMode = settings.deliveryMode == "agy"
        updateAutoFlowStep(
            projectId, 4,
            if (agyMode) "Membuat link arena + menitipkan job ke agy" else "Membuat link arena"
        )
        autoNotice = "Auto: membuat link arena \"${updated.title}\"..."
        try {
            val fullBlock = buildArenaBlock(updated.voLink, updated.masterPrompt)
            val arenaHash = fullBlock.sha256()
            val arenaLink = uploadArenaBlock(updated)
            updated = updated.copy(
                arenaLink = arenaLink,
                arenaLinkHash = arenaHash,
                stage = 3,
                updatedAt = System.currentTimeMillis()
            )
            var agyJob: AgyJob? = null
            if (agyMode) {
                agyJob = promptDropClient.createJob(
                    baseUrl = base,
                    syncKey = syncKey,
                    title = updated.title,
                    block = fullBlock,
                    voLink = updated.voLink,
                    transcriptLink = updated.transcriptLink
                )
                updated = updated.copy(agyJobId = agyJob.id, updatedAt = System.currentTimeMillis())
            }
            projectStore.save(updated)
            syncProjectCollections(updated)
            finishAutoFlow(
                projectId,
                arenaLink = arenaLink,
                agyJobId = agyJob?.id ?: "",
                agyJobStatus = agyJob?.status ?: ""
            )
            if (agyJob != null) {
                refreshAgyJobs()
                autoNotice = "Auto selesai: \"${updated.title}\" dititipkan ke agy (job ${agyJob.id}). " +
                    "Chat agy \"cek job\" untuk mengerjakannya. Link arena juga tetap siap."
                notify("Auto: \"${updated.title}\" dititipkan ke agy. Chat agy \"cek job\".")
            } else {
                val sendText = buildLinkMessage(arenaLink, settings.linkSuffix)
                val telegramNote = sendTelegramArenaText(projectId, sendText)
                autoNotice = "Auto selesai: \"${updated.title}\" (VO + transkrip + link arena siap)."
                notify(
                    "Auto: \"${updated.title}\" siap (VO + transkrip + link arena)." +
                        if (telegramNote != null) " Telegram: $telegramNote" else ""
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val message = "VO siap, tapi link arena gagal: ${error.message ?: "upload gagal"}"
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: $message"
            notify("Auto: VO \"${updated.title}\" siap, tapi link arena gagal.")
        }
    }

    /** Setor manual satu project ke antrean agy (tombol di V2). Link arena tidak diubah. */
    fun submitProjectToAgy(project: Project) {
        if (agySubmitBusy) return
        val cfg = settings
        val base = Http.normalizeBase(cfg.promptDropBase)
        val syncKey = cfg.promptDropSyncKey.trim()
        if (base.isBlank() || syncKey.isBlank()) {
            notify("Kunci sinkron PromptDrop belum diisi di Pengaturan.")
            return
        }
        if (project.voLink.isBlank() || project.masterPrompt.isBlank()) {
            notify("VO/master prompt belum siap untuk disetor ke agy.")
            return
        }
        agySubmitBusy = true
        viewModelScope.launch {
            try {
                val job = promptDropClient.createJob(
                    baseUrl = base,
                    syncKey = syncKey,
                    title = project.title,
                    block = buildArenaBlock(project.voLink, project.masterPrompt),
                    voLink = project.voLink,
                    transcriptLink = project.transcriptLink
                )
                val updated = project.copy(
                    agyJobId = job.id,
                    updatedAt = System.currentTimeMillis()
                )
                projectStore.save(updated)
                syncProjectCollections(updated)
                refreshAgyJobs()
                notify("Job ${job.id} dititipkan ke agy. Chat agy \"cek job\".")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                notify("Gagal setor ke agy: ${error.message ?: "jaringan"}")
            } finally {
                agySubmitBusy = false
            }
        }
    }

    fun refreshAgyJobs() {
        val cfg = settings
        val base = Http.normalizeBase(cfg.promptDropBase)
        val syncKey = cfg.promptDropSyncKey.trim()
        if (base.isBlank() || syncKey.isBlank()) return
        viewModelScope.launch {
            try {
                agyJobs = promptDropClient.listJobs(base, syncKey)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Polling status gagal diam saja; daftar lama tetap ditampilkan.
            }
        }
    }

    private suspend fun sendTelegramArenaText(projectId: String, text: String): String? {
        val cfg = settings
        val token = cfg.telegramBotToken.trim()
        val chatId = cfg.telegramChatId.trim()
        if (token.isBlank() || chatId.isBlank()) return null
        val flow = autoFlow
        if (flow?.projectId == projectId) {
            autoFlow = flow.copy(telegramStatus = "Mengirim ke Telegram...")
        }
        return try {
            telegramClient.sendMessage(token, chatId, text)
            val status = "Terkirim ke Telegram."
            val currentFlow = autoFlow
            if (currentFlow?.projectId == projectId) {
                autoFlow = currentFlow.copy(telegramStatus = status)
            }
            status
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val status = "Gagal kirim Telegram: ${error.message ?: "tidak diketahui"}"
            val currentFlow = autoFlow
            if (currentFlow?.projectId == projectId) {
                autoFlow = currentFlow.copy(telegramStatus = status)
            }
            status
        }
    }

    private fun syncProjectCollections(updated: Project) {
        projects = projectStore.list()
        if (current?.id == updated.id) current = updated
    }

    /** Gerbang VO/auto: cukup cek kesehatan 9Router, coba beberapa kali. */
    private suspend fun ensureRouterReady(): Boolean {
        val base = Http.normalizeBase(settings.routerBase)
        if (base.isBlank()) {
            routerState = RouterState(RouterPhase.ERROR, "URL 9Router belum diisi. Buka Pengaturan.")
            return false
        }
        if (routerState.phase != RouterPhase.READY) {
            routerState = RouterState(RouterPhase.CHECKING, "Mengecek 9Router...")
        }
        repeat(3) { attempt ->
            if (routerHealthy(base)) {
                routerState = RouterState(RouterPhase.READY, "9Router siap.")
                return true
            }
            if (attempt < 2) delay(2_000)
        }
        routerState = RouterState(
            RouterPhase.ERROR,
            "9Router belum merespons di $base. Cek koneksi internet lalu coba lagi."
        )
        return false
    }

    fun nextFromScript() {
        viewModelScope.launch {
            if (ensureRouterReady()) {
                setStage(2)
            } else {
                notify("9Router belum merespons. Cek koneksi lalu coba lagi.")
            }
        }
    }

    fun retryRouter() {
        checkRouterStatus()
    }

    private suspend fun uploadArenaBlock(project: Project): String {
        val fullBlock = buildArenaBlock(project.voLink, project.masterPrompt)
        val file = File(app.cacheDir, "arena-${project.id}.txt")
        withContext(Dispatchers.IO) { file.writeText(fullBlock + "\r\n") }
        val pdBase = Http.normalizeBase(settings.promptDropBase)
        val pdKey = settings.promptDropSyncKey.trim()
        return try {
            if (pdBase.isNotBlank() && pdKey.isNotBlank()) {
                promptDropClient.uploadFile(
                    baseUrl = pdBase,
                    syncKey = pdKey,
                    file = file,
                    displayName = slugify(project.title) + "-arena-prompt.txt",
                    mime = "text/plain"
                ).link
            } else {
                getSharedClient.upload(
                    file = file,
                    displayName = slugify(project.title) + "-arena-prompt.txt",
                    email = settings.email,
                    mime = "text/plain"
                ).link
            }
        } finally {
            withContext(Dispatchers.IO) { file.delete() }
        }
    }

    fun ensureArenaLink(force: Boolean = false) {
        val project = current ?: return
        if (project.voLink.isBlank() || project.masterPrompt.isBlank()) return
        val fullBlock = buildArenaBlock(project.voLink, project.masterPrompt)
        val hash = fullBlock.sha256()
        val pdBase = Http.normalizeBase(settings.promptDropBase)
        val pdKey = settings.promptDropSyncKey.trim()
        val usePromptDrop = pdBase.isNotBlank() && pdKey.isNotBlank()
        if (!force && project.arenaLink.isNotBlank() && project.arenaLinkHash == hash &&
            (!usePromptDrop || project.arenaLink.startsWith(pdBase))
        ) return
        if (arenaLinkBusy) return
        arenaLinkBusy = true
        arenaLinkError = null
        val projectId = project.id
        arenaLinkJob = viewModelScope.launch {
            try {
                val link = uploadArenaBlock(project)
                if (current?.id == projectId) {
                    update {
                        it.copy(
                            arenaLink = link,
                            arenaLinkHash = hash,
                            updatedAt = System.currentTimeMillis()
                        )
                    }
                    saveNow()
                    notify("Link arena dibuat.")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (current?.id == projectId) {
                    arenaLinkError = error.message ?: "Gagal membuat link arena."
                }
            } finally {
                if (current?.id == projectId) {
                    arenaLinkBusy = false
                }
            }
        }
    }

    private suspend fun routerHealthy(base: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url("$base/api/health").get().build()
            healthClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                response.isSuccessful && body.contains("\"ok\":true")
            }
        }.getOrDefault(false)
    }

    fun synthesize() {
        if (busy != null) return
        val project = current ?: return
        if (autoProjectId == project.id) {
            notify("Auto sedang membuat VO untuk project ini. Tunggu sampai selesai.")
            return
        }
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
        if (autoProjectId == project.id) {
            notify("Auto sedang memproses project ini. Tunggu sampai selesai.")
            return
        }
        val audio = File(project.audioFile)
        if (project.audioFile.isBlank() || !audio.exists()) {
            notify("Buat VO dulu sebelum upload.")
            return
        }
        if (project.narration.isBlank()) {
            notify("Narasi masih kosong.")
            return
        }

        val pdBase = Http.normalizeBase(settings.promptDropBase)
        val pdKey = settings.promptDropSyncKey.trim()
        val usePromptDrop = pdBase.isNotBlank() && pdKey.isNotBlank()
        busy = if (usePromptDrop) "Mengunggah VO ke PromptDrop..." else "Mengunggah VO ke GetShared..."
        viewModelScope.launch {
            try {
                var verified = true
                if (usePromptDrop) {
                    val audioResult = promptDropClient.uploadFile(
                        baseUrl = pdBase,
                        syncKey = pdKey,
                        file = audio,
                        displayName = slugify(project.title) + ".wav",
                        mime = "audio/wav"
                    )
                    update { it.copy(voLink = audioResult.link) }
                    saveNow()

                    busy = "Mengunggah transkrip..."
                    val transcript = File(app.cacheDir, slugify(project.title) + "-transcript.txt")
                    val transcriptResult = try {
                        withContext(Dispatchers.IO) { transcript.writeText(project.narration + "\r\n") }
                        promptDropClient.uploadFile(
                            baseUrl = pdBase,
                            syncKey = pdKey,
                            file = transcript,
                            displayName = transcript.name,
                            mime = "text/plain"
                        )
                    } finally {
                        withContext(Dispatchers.IO) { transcript.delete() }
                    }
                    update {
                        it.copy(
                            transcriptLink = transcriptResult.link,
                            transcriptTextHash = project.narration.sha256()
                        )
                    }
                    saveNow()
                } else {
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
                    withContext(Dispatchers.IO) { transcript.writeText(project.narration + "\r\n") }
                    val transcriptResult = try {
                        getSharedClient.upload(
                            file = transcript,
                            displayName = transcript.name,
                            email = settings.email,
                            mime = "text/plain"
                        )
                    } finally {
                        withContext(Dispatchers.IO) { transcript.delete() }
                    }
                    update {
                        it.copy(
                            transcriptLink = transcriptResult.link,
                            transcriptTextHash = project.narration.sha256()
                        )
                    }
                    saveNow()
                    verified = audioResult.verified && transcriptResult.verified
                }

                if (settings.autoCleanAudio) {
                    cleanUploadedAudioFor(project.id)
                    refreshStorageInfo()
                }
                notify(
                    when {
                        usePromptDrop -> "VO + transkrip terupload ke PromptDrop."
                        verified -> "VO + transkrip terupload."
                        else -> "Terupload, tapi verifikasi unduhan gagal."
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
        val safeName = ensureVideoExtension(displayName)
        val mime = videoMime(safeName)
        val temp = File(app.cacheDir, "upload-" + System.currentTimeMillis() + "-" + safeName)

        busy = "Menyiapkan video..."
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    resolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException("Tidak bisa membaca file video.")
                }
                val pdBase = Http.normalizeBase(settings.promptDropBase)
                val pdKey = settings.promptDropSyncKey.trim()
                val canPromptDrop = pdBase.isNotBlank() && pdKey.isNotBlank()
                val tooBigForPromptDrop = temp.length() > 95L * 1024 * 1024
                var link = ""
                var verified = true
                var usedPromptDrop = false
                var promptDropError: String? = null
                if (canPromptDrop && !tooBigForPromptDrop) {
                    busy = "Mengunggah video ke PromptDrop..."
                    try {
                        link = promptDropClient.uploadFile(
                            baseUrl = pdBase,
                            syncKey = pdKey,
                            file = temp,
                            displayName = safeName,
                            mime = mime
                        ).link
                        usedPromptDrop = true
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        promptDropError = error.message
                    }
                }
                if (!usedPromptDrop) {
                    busy = if (tooBigForPromptDrop) {
                        "Video >95 MB; mengunggah ke GetShared..."
                    } else {
                        "Mengunggah video ke GetShared..."
                    }
                    val result = getSharedClient.upload(
                        file = temp,
                        displayName = safeName,
                        email = settings.email,
                        mime = "application/octet-stream"
                    )
                    link = result.link
                    verified = result.verified
                }
                update { it.copy(videoLink = link) }
                saveNow()
                notify(
                    when {
                        usedPromptDrop -> "Video final terupload ke PromptDrop."
                        !verified -> "Video terupload, tapi verifikasi gagal."
                        promptDropError != null -> "Video terupload via GetShared (PromptDrop gagal: $promptDropError)."
                        tooBigForPromptDrop -> "Video >95 MB; terupload via GetShared."
                        else -> "Video final terupload via GetShared."
                    }
                )
            } catch (error: Exception) {
                notify(error.message ?: "Upload video gagal.")
            } finally {
                temp.delete()
                busy = null
            }
        }
    }

    private fun ensureVideoExtension(displayName: String): String {
        val safe = sanitizeFileName(displayName)
        val lower = safe.lowercase()
        if (listOf(".mp4", ".mov", ".webm", ".mkv").any { lower.endsWith(it) }) return safe
        val base = safe.substringBeforeLast('.', safe).ifBlank { "video" }
        return "$base.mp4"
    }

    private fun videoMime(name: String): String = when {
        name.lowercase().endsWith(".mov") -> "video/quicktime"
        name.lowercase().endsWith(".webm") -> "video/webm"
        name.lowercase().endsWith(".mkv") -> "video/x-matroska"
        else -> "video/mp4"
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
        cancelArenaLink()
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
