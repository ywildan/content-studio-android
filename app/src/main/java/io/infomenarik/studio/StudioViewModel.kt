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
import io.infomenarik.studio.data.VmPhase
import io.infomenarik.studio.data.VmState
import io.infomenarik.studio.net.GetSharedClient
import io.infomenarik.studio.net.Http
import io.infomenarik.studio.net.InstaboxClient
import io.infomenarik.studio.net.InstaboxException
import io.infomenarik.studio.net.MachineInfo
import io.infomenarik.studio.net.OperationInfo
import io.infomenarik.studio.net.PromptDropClient
import io.infomenarik.studio.net.PromptDropEntry
import io.infomenarik.studio.net.TelegramClient
import io.infomenarik.studio.net.TtsClient
import io.infomenarik.studio.util.buildArenaBlock
import io.infomenarik.studio.util.buildLinkMessage
import io.infomenarik.studio.util.formatBytes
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

    var vmState by mutableStateOf(VmState())
        private set

    var keepaliveNotice by mutableStateOf<String?>(null)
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

    private var vmJob: Job? = null
    private var vmRefreshJob: Job? = null
    private var vmMonitorJob: Job? = null
    private var vmPollClient: InstaboxClient? = null
    private var vmPollKey: String = ""
    private var pendingStage: Int? = null
    private var pendingKeepalive = false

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
        if (previous.instaboxApiKey != normalized.instaboxApiKey ||
            previous.instaboxMachineId != normalized.instaboxMachineId ||
            previous.routerBase != normalized.routerBase
        ) {
            vmJob?.cancel()
            vmJob = null
            vmRefreshJob?.cancel()
            vmRefreshJob = null
            pendingStage = null
            pendingKeepalive = false
            keepaliveNotice = null
            vmState = VmState()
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

    fun startVmIfNeeded() {
        if (vmJob?.isActive == true) return
        if (vmState.phase == VmPhase.READY) {
            refreshVmStatus()
            return
        }
        launchVmPrepare(null)
    }

    fun startVmMonitor() {
        if (vmMonitorJob?.isActive == true) return
        vmMonitorJob = viewModelScope.launch {
            while (true) {
                refreshVmStatus()
                delay(10_000)
            }
        }
    }

    fun stopVmMonitor() {
        vmMonitorJob?.cancel()
        vmMonitorJob = null
    }

    fun refreshVmStatus() {
        if (vmJob?.isActive == true) return
        if (vmRefreshJob?.isActive == true) return
        val cfg = settings
        val apiKey = cfg.instaboxApiKey.trim()
        val machineId = cfg.instaboxMachineId.trim()
        if (apiKey.isBlank() || machineId.isBlank()) return
        val client = vmPollClient?.takeIf { vmPollKey == apiKey }
            ?: InstaboxClient(apiKey).also {
                vmPollClient = it
                vmPollKey = apiKey
            }
        vmRefreshJob = viewModelScope.launch {
            val machine = try {
                client.getMachine(machineId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                return@launch
            }
            if (vmJob?.isActive == true) return@launch
            when (machine.state) {
                "running" -> {
                    if (vmState.phase == VmPhase.PAUSED || vmState.phase == VmPhase.STOPPED ||
                        vmState.phase == VmPhase.IDLE || vmState.phase == VmPhase.STARTING
                    ) {
                        launchVmPrepare(null)
                    }
                }
                "suspended", "suspending" -> {
                    if (vmState.phase != VmPhase.PAUSED && vmState.phase != VmPhase.ERROR) {
                        vmState = VmState(
                            VmPhase.PAUSED,
                            "Mesin VM dijeda (pause). Tekan \"Hidupkan VM + skrip anti-idle\" untuk melanjutkan."
                        )
                    }
                }
                "stopped", "stopping" -> {
                    if (vmState.phase != VmPhase.STOPPED && vmState.phase != VmPhase.ERROR) {
                        vmState = VmState(
                            VmPhase.STOPPED,
                            "Mesin VM mati. Tekan \"Hidupkan VM + skrip anti-idle\" untuk menyalakan."
                        )
                    }
                }
                "error", "deleted" -> {
                    val detail = "Mesin VM dalam state ${machine.state}. Cek dashboard Instabox."
                    if (vmState.phase != VmPhase.ERROR || vmState.detail != detail) {
                        vmState = VmState(VmPhase.ERROR, detail)
                    }
                }
                "starting", "resuming", "creating" -> {
                    if (vmState.phase == VmPhase.READY || vmState.phase == VmPhase.PAUSED || vmState.phase == VmPhase.STOPPED) {
                        vmState = VmState(VmPhase.STARTING, "Mesin VM sedang dinyalakan...")
                    }
                }
                else -> {
                    if (vmState.phase == VmPhase.READY) {
                        vmState = VmState(VmPhase.PAUSED, "Mesin VM dalam kondisi ${machine.state}.")
                    }
                }
            }
        }
    }

    fun startAutoSync() {
        if (autoSyncJob?.isActive == true) return
        autoSyncJob = viewModelScope.launch {
            while (true) {
                checkPromptDrop()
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

    private fun finishAutoFlow(projectId: String, error: String? = null, arenaLink: String = "") {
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
            telegramStatus = null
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
                    val ids = settingsStore.processedPromptIds().toMutableSet()
                    ids.add(entry.id)
                    settingsStore.saveProcessedPromptIds(trimProcessed(ids))
                    val project = createAutoProject(entry, master, narator)
                    autoFlow = AutoFlowState(
                        projectId = project.id,
                        title = project.title,
                        step = 1,
                        label = "Menyiapkan VM & 9Router",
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
        autoNotice = "Auto: menyiapkan VM/9Router untuk \"${project.title}\"..."
        if (!ensureVmReadyForAuto()) {
            val message = "VM/9Router belum siap. Cek Pengaturan/Instabox lalu coba lagi."
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: VM/9Router belum siap untuk \"${project.title}\". Buka project untuk coba lagi."
            notify("Auto: \"${project.title}\" dibuat, tapi VM/9Router belum siap.")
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

        updateAutoFlowStep(projectId, 4, "Membuat link arena")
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
            projectStore.save(updated)
            syncProjectCollections(updated)
            finishAutoFlow(projectId, arenaLink = arenaLink)
            val sendText = buildLinkMessage(arenaLink, settings.linkSuffix)
            val telegramNote = sendTelegramArenaText(projectId, sendText)
            autoNotice = "Auto selesai: \"${updated.title}\" (VO + transkrip + link arena siap)."
            notify(
                "Auto: \"${updated.title}\" siap (VO + transkrip + link arena)." +
                    if (telegramNote != null) " Telegram: $telegramNote" else ""
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val message = "VO siap, tapi link arena gagal: ${error.message ?: "upload gagal"}"
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: $message"
            notify("Auto: VO \"${updated.title}\" siap, tapi link arena gagal.")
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

    private suspend fun ensureVmReadyForAuto(): Boolean {
        val cfg = settings
        val base = Http.normalizeBase(cfg.routerBase)
        if (base.isBlank()) return false
        if (routerHealthy(base)) return true
        if (cfg.instaboxApiKey.isBlank() || cfg.instaboxMachineId.isBlank()) return false
        if (vmJob?.isActive != true) launchVmPrepare(null)
        val deadline = System.currentTimeMillis() + 9 * 60_000
        while (System.currentTimeMillis() < deadline) {
            if (routerHealthy(base) && vmState.phase == VmPhase.READY) return true
            if (vmJob?.isActive != true) return routerHealthy(base)
            delay(1500)
        }
        return routerHealthy(base)
    }

    fun nextFromScript() {
        if (vmState.phase == VmPhase.STOPPING) {
            notify("Mesin sedang dimatikan. Tunggu sebentar.")
            return
        }
        if (vmJob?.isActive == true) {
            pendingStage = 2
            return
        }
        pendingStage = 2
        launchVmPrepare(2)
    }

    fun retryVm() {
        if (vmJob?.isActive == true) return
        launchVmPrepare(pendingStage)
    }

    fun runKeepalive() {
        if (vmState.phase == VmPhase.STOPPING) {
            notify("Mesin sedang dimatikan. Tunggu sebentar.")
            return
        }
        if (vmJob?.isActive == true) {
            pendingKeepalive = true
            keepaliveNotice = "Skrip anti-idle akan dijalankan setelah mesin siap..."
            return
        }
        pendingKeepalive = true
        keepaliveNotice = "Menyiapkan mesin dan skrip anti-idle..."
        launchVmPrepare(null)
    }

    fun powerOnVm() {
        if (vmState.phase == VmPhase.STOPPING) {
            notify("Mesin sedang dimatikan. Tunggu sebentar.")
            return
        }
        if (vmJob?.isActive == true) return
        pendingStage = null
        pendingKeepalive = false
        keepaliveNotice = null
        launchVmPrepare(null, runKeepaliveAfter = false)
    }

    fun stopVm() {
        if (vmState.phase == VmPhase.STOPPING || vmState.phase == VmPhase.STOPPED) return
        val cfg = settings
        if (cfg.instaboxApiKey.isBlank()) {
            vmState = VmState(VmPhase.ERROR, "API key Instabox belum diisi. Buka Pengaturan untuk mengisinya.")
            return
        }
        if (cfg.instaboxMachineId.isBlank()) {
            vmState = VmState(VmPhase.ERROR, "Machine ID Instabox belum diisi. Buka Pengaturan.")
            return
        }
        vmJob?.cancel()
        vmJob = null
        pendingStage = null
        pendingKeepalive = false
        keepaliveNotice = null
        val apiKey = cfg.instaboxApiKey
        val machineId = cfg.instaboxMachineId
        vmJob = viewModelScope.launch {
            try {
                val client = InstaboxClient(apiKey)
                vmState = VmState(VmPhase.STOPPING, "Mengecek status mesin VM...")
                var machine = client.getMachine(machineId)
                var guard = 0
                while (machine.state !in listOf("running", "suspended", "stopped") && guard < 60) {
                    vmState = VmState(VmPhase.STOPPING, "Menunggu operasi mesin selesai...")
                    delay(1500)
                    machine = client.getMachine(machineId)
                    guard++
                }
                if (machine.state == "stopped") {
                    vmState = VmState(VmPhase.STOPPED, "Mesin VM sudah mati.")
                    return@launch
                }
                if (machine.state == "suspended") {
                    vmState = VmState(VmPhase.STOPPING, "Melanjutkan mesin untuk dimatikan...")
                    val resumeOp = client.resumeMachine(machineId)
                    followOperation(client, resumeOp) { detail -> vmState = VmState(VmPhase.STOPPING, detail) }
                    waitMachineRunning(client, machineId) { detail -> vmState = VmState(VmPhase.STOPPING, detail) }
                }
                val current = client.getMachine(machineId)
                if (current.state != "running") {
                    throw IllegalStateException("Mesin VM tidak bisa dimatikan dari state ${current.state}.")
                }
                vmState = VmState(VmPhase.STOPPING, "Mematikan mesin VM...")
                val stopOp = client.stopMachine(machineId)
                followOperation(client, stopOp) { detail -> vmState = VmState(VmPhase.STOPPING, detail) }
                waitMachineStopped(client, machineId) { detail -> vmState = VmState(VmPhase.STOPPING, detail) }
                vmState = VmState(VmPhase.STOPPED, "Mesin VM dimatikan.")
                notify("Mesin VM dimatikan.")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                vmState = VmState(VmPhase.ERROR, friendlyVmError(error))
            }
        }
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

    private fun launchVmPrepare(advanceToStage: Int?, runKeepaliveAfter: Boolean = true) {
        val cfg = settings
        if (cfg.instaboxApiKey.isBlank()) {
            pendingStage = null
            pendingKeepalive = false
            keepaliveNotice = null
            vmState = VmState(VmPhase.ERROR, "API key Instabox belum diisi. Buka Pengaturan untuk mengisinya.")
            return
        }
        if (cfg.instaboxMachineId.isBlank()) {
            pendingStage = null
            pendingKeepalive = false
            keepaliveNotice = null
            vmState = VmState(VmPhase.ERROR, "Machine ID Instabox belum diisi. Buka Pengaturan.")
            return
        }
        if (advanceToStage != null) pendingStage = advanceToStage
        val apiKey = cfg.instaboxApiKey
        val machineId = cfg.instaboxMachineId
        val routerBase = cfg.routerBase
        vmJob = viewModelScope.launch {
            try {
                val client = InstaboxClient(apiKey)
                vmState = VmState(VmPhase.CHECKING, "Mengecek status mesin VM...")
                var startedFresh = false
                val machine = client.getMachine(machineId)
                when (machine.state) {
                    "running" -> vmState = VmState(VmPhase.CHECKING, "Mesin VM sudah aktif. Mengecek 9Router...")
                    "stopped" -> {
                        startedFresh = true
                        vmState = VmState(VmPhase.STARTING, "Menyalakan mesin VM...")
                        val op = client.startMachine(machineId)
                        followOperation(client, op) { detail -> vmState = VmState(VmPhase.STARTING, detail) }
                    }
                    "suspended" -> {
                        vmState = VmState(VmPhase.STARTING, "Melanjutkan mesin VM...")
                        val op = client.resumeMachine(machineId)
                        followOperation(client, op) { detail -> vmState = VmState(VmPhase.STARTING, detail) }
                    }
                    "starting", "resuming", "creating", "stopping", "suspending" -> {
                        vmState = VmState(VmPhase.STARTING, "Menunggu mesin VM...")
                    }
                    "error", "deleted" -> {
                        throw IllegalStateException("Mesin VM dalam state ${machine.state}. Cek dashboard Instabox.")
                    }
                    else -> vmState = VmState(VmPhase.STARTING, "Menunggu mesin VM (${machine.state})...")
                }
                waitMachineRunning(client, machineId) { detail -> vmState = VmState(VmPhase.STARTING, detail) }
                if (!startedFresh) {
                    val base = Http.normalizeBase(routerBase)
                    if (base.isBlank()) throw IllegalStateException("URL 9Router belum diisi. Buka Pengaturan.")
                    vmState = VmState(VmPhase.WAITING_ROUTER, "Mengecek tunnel 9Router...")
                    if (!quickRouterHealthy(base, 12_000)) {
                        vmState = VmState(VmPhase.STARTING, "Tunnel 9Router basi; me-restart 9Router...")
                        runCatching {
                            client.execCommand(
                                machineId,
                                "sudo systemctl restart --no-block 9router",
                                30
                            )
                        }
                    }
                }
                vmState = VmState(VmPhase.WAITING_ROUTER, "Mesin VM aktif. Menunggu 9Router siap...")
                waitRouterHealth(routerBase) { detail -> vmState = VmState(VmPhase.WAITING_ROUTER, detail) }
                vmState = VmState(VmPhase.READY, "Mesin VM aktif dan 9Router siap.")
                val requestedKeepalive = pendingKeepalive
                val shouldRunKeepalive = runKeepaliveAfter || pendingKeepalive
                pendingKeepalive = false
                if (shouldRunKeepalive) {
                    keepaliveNotice = "Menjalankan skrip anti-idle (30 menit)..."
                    val result = runCatching {
                        client.execCommand(machineId, "sudo systemctl restart 9router-keepalive", 45)
                    }
                    val exec = result.getOrNull()
                    if (exec == null) {
                        keepaliveNotice = "Gagal menjalankan skrip anti-idle: " +
                            friendlyVmError(result.exceptionOrNull() ?: Exception("tidak diketahui"))
                    } else if (exec.exitCode != 0) {
                        val detail = exec.stderr.ifBlank { exec.stdout }.trim().take(160)
                        keepaliveNotice = "Gagal menjalankan skrip anti-idle (exit ${exec.exitCode})" +
                            if (detail.isNotBlank()) ": $detail" else ""
                    } else {
                        keepaliveNotice = "Skrip anti-idle aktif (berhenti otomatis setelah 30 menit)."
                        if (requestedKeepalive) notify("Skrip anti-idle dijalankan (30 menit).")
                    }
                }
                pendingKeepalive = false
                val target = pendingStage
                pendingStage = null
                if (target != null && current?.stage == 1) {
                    setStage(target)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                pendingStage = null
                pendingKeepalive = false
                keepaliveNotice = null
                vmState = VmState(VmPhase.ERROR, friendlyVmError(error))
            }
        }
    }

    private suspend fun followOperation(
        client: InstaboxClient,
        initial: OperationInfo,
        onProgress: (String) -> Unit
    ) {
        var op = initial
        val deadline = System.currentTimeMillis() + 4 * 60_000
        while (!op.done) {
            if (System.currentTimeMillis() >= deadline) {
                throw IllegalStateException("Operasi mesin VM belum selesai setelah 4 menit.")
            }
            onProgress(
                when (op.state) {
                    "queued" -> "Menunggu antrean mesin VM..."
                    "running" -> if (op.phase.isNotBlank()) "Menyiapkan mesin VM (${op.phase})..." else "Menyiapkan mesin VM..."
                    else -> "Memproses mesin VM..."
                }
            )
            delay(1500)
            if (op.id.isBlank()) break
            op = client.getOperation(op.id)
        }
        if (op.failed) {
            throw IllegalStateException(friendlyOperationError(op) ?: "Operasi mesin VM gagal.")
        }
    }

    private suspend fun waitMachineRunning(
        client: InstaboxClient,
        machineId: String,
        onProgress: (String) -> Unit
    ): MachineInfo {
        val deadline = System.currentTimeMillis() + 4 * 60_000
        while (System.currentTimeMillis() < deadline) {
            val machine = client.getMachine(machineId)
            when (machine.state) {
                "running" -> {
                    if (machine.runtimeReady) return machine
                    onProgress("Mesin VM aktif, menunggu runtime siap...")
                }
                "suspended" -> {
                    onProgress("Mesin VM suspended, mencoba resume...")
                    val op = client.resumeMachine(machineId)
                    followOperation(client, op, onProgress)
                }
                "stopped" -> {
                    onProgress("Mesin VM berhenti, mencoba nyalakan...")
                    val op = client.startMachine(machineId)
                    followOperation(client, op, onProgress)
                }
                "error", "deleted" -> throw IllegalStateException("Mesin VM dalam state ${machine.state}.")
                else -> onProgress("Menunggu mesin VM (${machine.state})...")
            }
            delay(2000)
        }
        throw IllegalStateException("Mesin VM belum siap setelah 4 menit.")
    }

    private suspend fun waitRouterHealth(routerBase: String, onProgress: (String) -> Unit) {
        val base = Http.normalizeBase(routerBase)
        if (base.isBlank()) throw IllegalStateException("URL 9Router belum diisi. Buka Pengaturan.")
        val started = System.currentTimeMillis()
        val deadline = started + 5 * 60_000
        var lastReport = -1
        while (System.currentTimeMillis() < deadline) {
            if (routerHealthy(base)) return
            val elapsed = ((System.currentTimeMillis() - started) / 1000).toInt()
            if (elapsed / 5 != lastReport) {
                lastReport = elapsed / 5
                onProgress("Menunggu 9Router siap... (${elapsed}s)")
            }
            delay(3000)
        }
        throw IllegalStateException("Mesin VM aktif, tapi 9Router belum merespons di $base setelah 5 menit.")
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

    private suspend fun quickRouterHealthy(base: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (routerHealthy(base)) return true
            if (System.currentTimeMillis() >= deadline) return false
            delay(2000)
        }
    }

    private suspend fun waitMachineStopped(
        client: InstaboxClient,
        machineId: String,
        onProgress: (String) -> Unit
    ): MachineInfo {
        val deadline = System.currentTimeMillis() + 4 * 60_000
        while (System.currentTimeMillis() < deadline) {
            val machine = client.getMachine(machineId)
            when (machine.state) {
                "stopped" -> return machine
                "stopping" -> onProgress("Mematikan mesin VM...")
                "running" -> onProgress("Menunggu mesin berhenti...")
                "error", "deleted" -> throw IllegalStateException("Mesin VM dalam state ${machine.state}.")
                else -> onProgress("Menunggu mesin berhenti (${machine.state})...")
            }
            delay(1500)
        }
        throw IllegalStateException("Mesin VM belum berhenti setelah 4 menit.")
    }

    private fun friendlyOperationError(op: OperationInfo): String? {
        val message = op.errorMessage?.ifBlank { null }
        if (!message.isNullOrBlank()) return message
        return op.errorCode?.let { code ->
            when (code) {
                "no_capacity" -> "Tidak ada kapasitas mesin sekarang. Coba lagi nanti."
                "host_unavailable" -> "Host mesin tidak tersedia. Coba lagi nanti."
                "quota_exceeded" -> "Kuota Instabox tercapai."
                "host_oom" -> "Mesin VM kehabisan memori saat start."
                "vmm_crashed" -> "VM crash saat start. Coba lagi."
                else -> "Operasi mesin VM gagal ($code)."
            }
        }
    }

    private fun friendlyVmError(error: Throwable): String = when (error) {
        is InstaboxException -> error.message ?: "Gagal menyiapkan mesin VM."
        is UnknownHostException -> "Tidak ada koneksi internet / host tidak ditemukan."
        is SocketTimeoutException -> "Koneksi ke Instabox/9Router timeout. Coba lagi."
        is IOException -> "Gagal konek: ${error.message ?: "jaringan bermasalah"}"
        else -> error.message ?: "Gagal menyiapkan mesin VM."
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
