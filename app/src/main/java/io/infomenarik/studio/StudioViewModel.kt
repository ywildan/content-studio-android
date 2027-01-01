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
import io.infomenarik.studio.data.DELIVERY_MODE_AGY
import io.infomenarik.studio.data.DELIVERY_MODE_OPENBOT
import io.infomenarik.studio.data.OPENBOT_WEBHOOK_ACCEPTED
import io.infomenarik.studio.data.OPENBOT_WEBHOOK_CONFIG_ERROR
import io.infomenarik.studio.data.OPENBOT_WEBHOOK_PENDING
import io.infomenarik.studio.data.OpenBotWebhookDelivery
import io.infomenarik.studio.data.OpenBotWebhookOutcome
import io.infomenarik.studio.data.buildOpenBotTestPayload
import io.infomenarik.studio.data.classifyOpenBotWebhookStatus
import io.infomenarik.studio.data.cleanupOpenBotDeliveries
import io.infomenarik.studio.data.isTerminalJobStatus
import io.infomenarik.studio.data.newOpenBotDelivery
import io.infomenarik.studio.data.normalizeDeliveryMode
import io.infomenarik.studio.data.openBotWebhookConfigError
import io.infomenarik.studio.data.shouldRetryOpenBotWebhook
import io.infomenarik.studio.data.upsertOpenBotDelivery
import io.infomenarik.studio.data.AutoFlowState
import io.infomenarik.studio.data.PendingApproval
import io.infomenarik.studio.data.Project
import io.infomenarik.studio.data.duplicateTitleMatches
import io.infomenarik.studio.data.mergeApprovalQueue
import io.infomenarik.studio.data.recordApprovalDecision
import io.infomenarik.studio.data.removeApproval
import io.infomenarik.studio.data.ProjectStore
import io.infomenarik.studio.data.SettingsStore
import io.infomenarik.studio.data.StorageInfo
import io.infomenarik.studio.data.RouterPhase
import io.infomenarik.studio.data.RouterState
import io.infomenarik.studio.net.GetSharedClient
import io.infomenarik.studio.net.Http
import io.infomenarik.studio.net.OpenBotClient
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

    companion object {
        const val VO_BATCH_DELAY_MS = 120_000L
    }

    private val app: Context = application
    private val settingsStore = SettingsStore(application)
    private val projectStore = ProjectStore(application)
    private val ttsClient = TtsClient()
    private val getSharedClient = GetSharedClient()
    private val promptDropClient = PromptDropClient()
    private val telegramClient = TelegramClient()
    private val openBotClient = OpenBotClient()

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

    var pendingApprovals by mutableStateOf(settingsStore.pendingApprovals())
        private set

    var approvalRetryBusy by mutableStateOf(false)
        private set

    val currentApproval: PendingApproval?
        get() {
            if (!settings.autoPromptDrop || autoProjectId != null) return null
            if (settings.uiMode == "V2" && autoFlow != null) return null
            return pendingApprovals.firstOrNull()
        }

    var agyJobs by mutableStateOf<List<AgyJob>>(emptyList())
        private set

    var agySubmitBusy by mutableStateOf(false)
        private set

    var openBotDeliveries by mutableStateOf(settingsStore.openBotWebhookDeliveries())
        private set

    var testingOpenBot by mutableStateOf(false)
        private set

    var openBotTestResult by mutableStateOf<String?>(null)
        private set

    var openBotWebhookBusy by mutableStateOf(false)
        private set

    var storageInfo by mutableStateOf(StorageInfo())
        private set

    private var arenaLinkJob: Job? = null
    private var autoSyncJob: Job? = null
    private var autoCheckJob: Job? = null
    private var openBotRetryJob: Job? = null
    private var forceOpenBotRetryOnSync = false

    private val healthClient = Http.client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private var routerCheckJob: Job? = null
    private var routerMonitorJob: Job? = null

    private var saveJob: Job? = null

    init {
        if (pendingApprovals.isNotEmpty()) {
            autoNotice = "Menunggu persetujuanmu · ${pendingApprovals.size} entri PromptDrop belum di-generate."
        }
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
            if (file.extension == "wav") {
                val ownerId = file.nameWithoutExtension.removeSuffix("-batch2")
                if (ownerId !in ids) file.delete()
            }
        }
    }

    private fun dirBytes(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun computeStorageInfo(): StorageInfo {
        var audioBytes = 0L
        var audioCount = 0
        for (project in projectStore.list()) {
            for (path in listOf(project.audioFile, project.audioFile2)) {
                if (path.isBlank()) continue
                val file = File(path)
                if (file.exists()) {
                    audioBytes += file.length()
                    audioCount += 1
                }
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

    /** Hapus WAV lokal per batch yang sudah punya link VO. */
    private suspend fun cleanUploadedAudioFiles(): Long {
        val snapshot = projectStore.list()
        val updatedProjects = mutableListOf<Project>()
        var freed = 0L
        withContext(Dispatchers.IO) {
            for (project in snapshot) {
                var updated = project
                if (project.voLink.isNotBlank() && project.audioFile.isNotBlank()) {
                    val file = File(project.audioFile)
                    val size = if (file.exists()) file.length() else 0L
                    if (!file.exists() || file.delete()) {
                        freed += size
                        updated = updated.copy(audioFile = "", audioBytes = 0L)
                    }
                }
                if (project.voLink2.isNotBlank() && project.audioFile2.isNotBlank()) {
                    val file = File(project.audioFile2)
                    val size = if (file.exists()) file.length() else 0L
                    if (!file.exists() || file.delete()) {
                        freed += size
                        updated = updated.copy(audioFile2 = "", audioBytes2 = 0L)
                    }
                }
                if (updated != project) updatedProjects += updated
            }
        }
        if (updatedProjects.isNotEmpty()) {
            updatedProjects.forEach { projectStore.save(it) }
            projects = projectStore.list()
            current = current?.let { c -> projects.firstOrNull { it.id == c.id } ?: c }
        }
        return freed
    }

    /** Dipanggil setelah upload VO sukses bila autoCleanAudio aktif. */
    private suspend fun cleanUploadedAudioFor(projectId: String) {
        val fresh = projectStore.list().firstOrNull { it.id == projectId } ?: return
        var updated = fresh
        if (fresh.voLink.isNotBlank() && fresh.audioFile.isNotBlank()) {
            withContext(Dispatchers.IO) { runCatching { File(fresh.audioFile).delete() } }
            updated = updated.copy(audioFile = "", audioBytes = 0L)
        }
        if (fresh.voLink2.isNotBlank() && fresh.audioFile2.isNotBlank()) {
            withContext(Dispatchers.IO) { runCatching { File(fresh.audioFile2).delete() } }
            updated = updated.copy(audioFile2 = "", audioBytes2 = 0L)
        }
        if (updated == fresh) return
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
        val normalized = newSettings.copy(
            routerBase = Http.normalizeBase(newSettings.routerBase),
            deliveryMode = normalizeDeliveryMode(newSettings.deliveryMode),
            openBotWebhookUrl = newSettings.openBotWebhookUrl.trim(),
            openBotWebhookSecret = newSettings.openBotWebhookSecret.trim()
        )
        settingsStore.save(normalized)
        settings = normalized
        val promptDropChanged = previous.promptDropBase != normalized.promptDropBase ||
            previous.promptDropSyncKey != normalized.promptDropSyncKey
        if (promptDropChanged) {
            settingsStore.resetPromptDropState()
            pendingApprovals = emptyList()
            autoNotice = null
        }
        if (!normalized.autoPromptDrop) {
            autoNotice = if (pendingApprovals.isEmpty()) null else
                "Auto nonaktif · ${pendingApprovals.size} entri tetap menunggu persetujuan."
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
        val openBotChanged = previous.deliveryMode != normalized.deliveryMode ||
            previous.openBotWebhookUrl != normalized.openBotWebhookUrl ||
            previous.openBotWebhookSecret != normalized.openBotWebhookSecret
        if (openBotChanged && normalized.deliveryMode == DELIVERY_MODE_OPENBOT) {
            retryOpenBotWebhooks(force = true)
        }
    }

    fun testOpenBotWebhook(url: String, secret: String) {
        if (testingOpenBot) return
        val configError = openBotWebhookConfigError(url, secret)
        if (configError != null) {
            openBotTestResult = configError
            return
        }
        testingOpenBot = true
        openBotTestResult = null
        viewModelScope.launch {
            try {
                val now = System.currentTimeMillis()
                val sentAt = java.time.Instant.ofEpochMilli(now).toString()
                val status = openBotClient.sendWebhook(
                    url = url,
                    secret = secret,
                    body = buildOpenBotTestPayload(sentAt),
                    idempotencyKey = "content-studio-test-$now"
                )
                openBotTestResult = when (classifyOpenBotWebhookStatus(status)) {
                    OpenBotWebhookOutcome.ACCEPTED ->
                        "Webhook OpenBot diterima (HTTP $status). Event tes tidak membuat job/render."
                    OpenBotWebhookOutcome.RETRYABLE ->
                        "OpenBot belum siap (HTTP $status). Cek VM/OpenBot hidup, lalu tes lagi."
                    OpenBotWebhookOutcome.CONFIG_ERROR ->
                        "Webhook OpenBot ditolak (HTTP $status). Cek URL dan secret trigger."
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                openBotTestResult = error.message ?: "Tes webhook OpenBot gagal."
            } finally {
                testingOpenBot = false
            }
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
        forceOpenBotRetryOnSync = true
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
                    val ids = settingsStore.processedPromptIdList().toMutableList()
                    entries.forEach { if (it.id !in ids) ids.add(it.id) }
                    settingsStore.saveProcessedPromptIds(ids)
                    settingsStore.setPromptDropBaselineDone(true)
                    autoNotice = if (pendingApprovals.isEmpty()) {
                        "Auto aktif · menunggu entri baru PromptDrop."
                    } else {
                        "Menunggu persetujuanmu · ${pendingApprovals.size} entri PromptDrop belum di-generate."
                    }
                    return@launch
                }

                val decided = settingsStore.processedPromptIds()
                val queuedIds = pendingApprovals.map { it.entryId }.toSet()
                val fresh = entries
                    .filter { it.id !in decided && it.id !in queuedIds }
                    .sortedBy { it.createdAt.ifBlank { it.updatedAt } }

                if (fresh.isEmpty()) {
                    autoNotice = if (pendingApprovals.isEmpty()) {
                        if (autoNotice == null || autoNotice!!.startsWith("Auto aktif") ||
                            autoNotice!!.startsWith("Menunggu persetujuanmu")
                        ) {
                            "Auto aktif · menunggu entri baru PromptDrop."
                        } else {
                            autoNotice
                        }
                    } else {
                        "Menunggu persetujuanmu · ${pendingApprovals.size} entri PromptDrop belum di-generate."
                    }
                    return@launch
                }

                val incoming = mutableListOf<PendingApproval>()
                for (entry in fresh) {
                    val latest = settings
                    if (!latest.autoPromptDrop ||
                        Http.normalizeBase(latest.promptDropBase) != base ||
                        latest.promptDropSyncKey.trim() != syncKey
                    ) {
                        break
                    }
                    if (entry.id in settingsStore.processedPromptIds()) continue
                    if (pendingApprovals.any { it.entryId == entry.id }) continue

                    val approval = try {
                        val content = promptDropClient.fetchContent(base, entry.id)
                        val master = content.master.trim()
                        val narator = content.narator.trim()
                        val naratorBatch2 = content.naratorBatch2.trim()
                        if (isNeuralyStudioPackage(entry.title, master)) {
                            val skipped = recordApprovalDecision(
                                settingsStore.processedPromptIdList(), entry.id
                            )
                            settingsStore.saveProcessedPromptIds(skipped)
                            autoNotice = "Auto: entri \"${entry.title.ifBlank { entry.id }}\" diabaikan karena paket order Neuraly Studio, bukan kiriman pribadi."
                            continue
                        }
                        val problems = mutableListOf<String>()
                        if (master.isBlank()) problems.add("master prompt kosong")
                        if (narator.isBlank()) problems.add("narator kosong")
                        if (content.isLongVideo && naratorBatch2.isBlank()) {
                            problems.add("narator batch 2 kosong")
                        }
                        PendingApproval(
                            entryId = entry.id,
                            title = entry.title,
                            createdAt = entry.createdAt,
                            updatedAt = entry.updatedAt,
                            source = entry.source,
                            videoFormat = content.videoFormat.ifBlank { entry.videoFormat },
                            master = master,
                            narator = narator,
                            naratorBatch2 = naratorBatch2,
                            error = if (problems.isEmpty()) "" else
                                "Entri belum bisa di-generate: ${problems.joinToString(", ")}."
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        PendingApproval(
                            entryId = entry.id,
                            title = entry.title,
                            createdAt = entry.createdAt,
                            updatedAt = entry.updatedAt,
                            source = entry.source,
                            videoFormat = entry.videoFormat,
                            error = "Gagal mengambil isi entri: ${error.message ?: "jaringan"}"
                        )
                    }
                    incoming.add(approval)
                }

                if (incoming.isNotEmpty()) {
                    pendingApprovals = mergeApprovalQueue(
                        current = pendingApprovals,
                        incoming = incoming,
                        decidedIds = settingsStore.processedPromptIds()
                    )
                    settingsStore.savePendingApprovals(pendingApprovals)
                }
                if (pendingApprovals.isNotEmpty()) {
                    autoNotice = "Menunggu persetujuanmu · ${pendingApprovals.size} entri PromptDrop belum di-generate."
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                autoNotice = "Auto: gagal cek PromptDrop (${error.message ?: "jaringan"})."
            }
        }
    }

    fun duplicateWarningFor(approval: PendingApproval): String? {
        val matches = duplicateTitleMatches(
            approval = approval,
            queue = pendingApprovals,
            projectTitles = projects.map { it.id to it.title },
            jobTitles = agyJobs.map { "job ${workerName()} ${it.id} (${workerStatusText(it.status)})" to it.title }
        )
        if (matches.isEmpty()) return null
        return "Judul sama sudah ada: ${matches.joinToString("; ")}. " +
            "Ini bisa jadi entry dobel. Tolak bila tidak mau render ulang."
    }

    fun workerName(): String = when (normalizeDeliveryMode(settings.deliveryMode)) {
        DELIVERY_MODE_OPENBOT -> "OpenBot"
        DELIVERY_MODE_AGY -> "agy"
        else -> "agy"
    }

    fun workerStatusText(status: String): String = when (status) {
        "waiting" -> "menunggu ${workerName()}"
        "processing" -> "sedang dikerjakan ${workerName()}"
        "done" -> "selesai, belum di-upload"
        "uploaded" -> "sudah di-upload"
        "failed" -> "gagal"
        "cancelled" -> "dibatalkan"
        else -> status.ifBlank { "menunggu ${workerName()}" }
    }

    fun rejectApproval(approval: PendingApproval) {
        if (pendingApprovals.none { it.entryId == approval.entryId }) return
        pendingApprovals = removeApproval(pendingApprovals, approval.entryId)
        settingsStore.savePendingApprovals(pendingApprovals)
        settingsStore.saveProcessedPromptIds(
            recordApprovalDecision(settingsStore.processedPromptIdList(), approval.entryId)
        )
        autoNotice = if (pendingApprovals.isEmpty()) {
            "Entri \"${approval.title.ifBlank { approval.entryId }}\" ditolak. Auto aktif · menunggu entri baru PromptDrop."
        } else {
            "Entri ditolak. Menunggu persetujuanmu · ${pendingApprovals.size} entri lagi."
        }
        notify("Entri ditolak, tidak di-generate.")
    }

    fun acceptApproval(approval: PendingApproval) {
        if (!approval.canGenerate) {
            notify("Entri ini belum bisa di-generate. Coba ambil lagi atau tolak.")
            return
        }
        if (pendingApprovals.none { it.entryId == approval.entryId }) return
        if (autoProjectId != null) {
            notify("Auto sedang memproses project lain. Tunggu sampai selesai.")
            return
        }

        // Catat keputusan dan keluarkan dari antrean sebelum pipeline jalan,
        // supaya restart/sync berikutnya tidak memunculkan entry yang sama lagi.
        pendingApprovals = removeApproval(pendingApprovals, approval.entryId)
        settingsStore.savePendingApprovals(pendingApprovals)
        settingsStore.saveProcessedPromptIds(
            recordApprovalDecision(settingsStore.processedPromptIdList(), approval.entryId)
        )

        val entry = PromptDropEntry(
            id = approval.entryId,
            title = approval.title,
            createdAt = approval.createdAt,
            updatedAt = approval.updatedAt,
            hasMaster = approval.master.isNotBlank(),
            hasNarator = approval.narator.isNotBlank(),
            hasNaratorBatch2 = approval.naratorBatch2.isNotBlank(),
            videoFormat = approval.videoFormat,
            source = approval.source
        )
        val project = createAutoProject(
            entry = entry,
            master = approval.master,
            narator = approval.narator,
            naratorBatch2 = approval.naratorBatch2,
            videoFormat = approval.videoFormat
        )
        autoFlow = AutoFlowState(
            projectId = project.id,
            title = project.title,
            step = 1,
            label = "Mengecek 9Router",
            running = true,
            videoFormat = project.videoFormat
        )
        autoNotice = "Auto: memproses \"${project.title}\"..."
        viewModelScope.launch { processAutoProject(project.id) }
    }

    fun retryApprovalContent(approval: PendingApproval) {
        if (approvalRetryBusy) return
        val base = Http.normalizeBase(settings.promptDropBase)
        if (base.isBlank()) {
            notify("URL PromptDrop belum diisi.")
            return
        }
        approvalRetryBusy = true
        viewModelScope.launch {
            try {
                val content = promptDropClient.fetchContent(base, approval.entryId)
                val master = content.master.trim()
                val narator = content.narator.trim()
                val naratorBatch2 = content.naratorBatch2.trim()
                if (isNeuralyStudioPackage(approval.title, master)) {
                    pendingApprovals = removeApproval(pendingApprovals, approval.entryId)
                    settingsStore.savePendingApprovals(pendingApprovals)
                    settingsStore.saveProcessedPromptIds(
                        recordApprovalDecision(settingsStore.processedPromptIdList(), approval.entryId)
                    )
                    autoNotice = "Auto: entri \"${approval.title.ifBlank { approval.entryId }}\" diabaikan karena paket order Neuraly Studio, bukan kiriman pribadi."
                    return@launch
                }
                val problems = mutableListOf<String>()
                if (master.isBlank()) problems.add("master prompt kosong")
                if (narator.isBlank()) problems.add("narator kosong")
                if (content.isLongVideo && naratorBatch2.isBlank()) {
                    problems.add("narator batch 2 kosong")
                }
                pendingApprovals = pendingApprovals.map {
                    if (it.entryId != approval.entryId) it else it.copy(
                        videoFormat = content.videoFormat.ifBlank { it.videoFormat },
                        master = master,
                        narator = narator,
                        naratorBatch2 = naratorBatch2,
                        error = if (problems.isEmpty()) "" else
                            "Entri belum bisa di-generate: ${problems.joinToString(", ")}."
                    )
                }
                settingsStore.savePendingApprovals(pendingApprovals)
                if (problems.isEmpty()) notify("Isi entri berhasil diambil. Sekarang bisa diterima.")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                pendingApprovals = pendingApprovals.map {
                    if (it.entryId != approval.entryId) it else it.copy(
                        error = "Gagal mengambil isi entri: ${error.message ?: "jaringan"}"
                    )
                }
                settingsStore.savePendingApprovals(pendingApprovals)
            } finally {
                approvalRetryBusy = false
            }
        }
    }

    private fun createAutoProject(
        entry: PromptDropEntry,
        master: String,
        narator: String,
        naratorBatch2: String = "",
        videoFormat: String = "short"
    ): Project {
        val fallbackTitle = narator.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() }
            ?.take(60)
            ?: "Project ${entry.id}"
        val project = Project(
            title = entry.title.trim().ifBlank { fallbackTitle },
            narration = narator,
            narrationBatch2 = naratorBatch2,
            videoFormat = if (naratorBatch2.isNotBlank()) "long" else videoFormat.ifBlank { "short" },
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

    private fun Project.withBatchAudio(
        batch: Int,
        file: File,
        bytes: ByteArray,
        model: String,
        voice: String,
        text: String
    ): Project {
        val now = System.currentTimeMillis()
        return if (batch == 2) {
            copy(
                audioFile2 = file.absolutePath,
                audioBytes2 = bytes.size.toLong(),
                audioAt2 = now,
                audioModel = model,
                audioVoice = voice,
                audioTextHash2 = text.sha256(),
                stage = 2,
                updatedAt = now
            )
        } else {
            copy(
                audioFile = file.absolutePath,
                audioBytes = bytes.size.toLong(),
                audioAt = now,
                audioModel = model,
                audioVoice = voice,
                audioTextHash = text.sha256(),
                voBatch1CompletedAt = now,
                stage = 2,
                updatedAt = now
            )
        }
    }

    private fun Project.withBatchUpload(
        batch: Int,
        voLink: String,
        transcriptLink: String,
        text: String,
        cleanAudio: Boolean
    ): Project {
        val now = System.currentTimeMillis()
        return if (batch == 2) {
            copy(
                audioFile2 = if (cleanAudio) "" else audioFile2,
                audioBytes2 = if (cleanAudio) 0L else audioBytes2,
                voLink2 = voLink,
                transcriptLink2 = transcriptLink,
                transcriptTextHash2 = text.sha256(),
                stage = 2,
                updatedAt = now
            )
        } else {
            copy(
                audioFile = if (cleanAudio) "" else audioFile,
                audioBytes = if (cleanAudio) 0L else audioBytes,
                voLink = voLink,
                transcriptLink = transcriptLink,
                transcriptTextHash = text.sha256(),
                // Jeda batch 2 dihitung setelah batch 1 benar-benar selesai
                // (VO ter-generate dan ter-upload), bukan sejak TTS mulai.
                voBatch1CompletedAt = now,
                stage = 2,
                updatedAt = now
            )
        }
    }

    private fun batchAudioDisplayName(project: Project, batch: Int): String =
        if (project.isLongVideo) "${slugify(project.title)}-vo-$batch.wav"
        else "${slugify(project.title)}.wav"

    private fun batchTranscriptDisplayName(project: Project, batch: Int): String =
        if (project.isLongVideo) "${slugify(project.title)}-batch$batch-transcript.txt"
        else "${slugify(project.title)}-transcript.txt"

    private suspend fun waitForVoBatchDelay(
        completedAt: Long,
        onTick: (remainingSeconds: Long) -> Unit
    ) {
        if (completedAt <= 0L) return
        while (true) {
            val remainingMs = completedAt + VO_BATCH_DELAY_MS - System.currentTimeMillis()
            if (remainingMs <= 0L) return
            val remainingSeconds = (remainingMs + 999L) / 1000L
            onTick(remainingSeconds)
            delay(minOf(1_000L, remainingMs))
        }
    }

    private fun formatCountdown(totalSeconds: Long): String {
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "%d:%02d".format(minutes, seconds)
    }

    private suspend fun processAutoProjectInner(projectId: String) {
        var updated = projectStore.list().firstOrNull { it.id == projectId } ?: return
        val cfg = settings
        val batchCount = updated.voBatchCount
        val texts = (1..batchCount).map { updated.narrationForBatch(it).trim() }
        if (texts.any { it.isBlank() }) {
            val missing = texts.indexOfFirst { it.isBlank() } + 1
            val message = if (updated.isLongVideo) {
                "Narator batch $missing kosong."
            } else {
                "Narasi kosong."
            }
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: $message Project \"${updated.title}\" sudah dibuat."
            return
        }
        if (cfg.apiKey.isBlank()) {
            val message = "API key 9Router belum diisi. Buka Pengaturan."
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: API key 9Router belum diisi. Project \"${updated.title}\" sudah dibuat."
            notify("Auto: project \"${updated.title}\" dibuat, tapi API key 9Router belum diisi.")
            return
        }
        autoNotice = "Auto: mengecek 9Router untuk \"${updated.title}\"..."
        if (!ensureRouterReady()) {
            val message = "9Router belum merespons. Cek koneksi/Pengaturan lalu coba lagi."
            finishAutoFlow(projectId, error = message)
            autoNotice = "Auto: 9Router belum merespons untuk \"${updated.title}\". Buka project untuk coba lagi."
            notify("Auto: \"${updated.title}\" dibuat, tapi 9Router belum merespons.")
            return
        }

        val model = updated.ttsModel.ifBlank { cfg.ttsModel }
        val voice = updated.voice.ifBlank { cfg.voice }
        val base = Http.normalizeBase(settings.promptDropBase)
        val syncKey = settings.promptDropSyncKey.trim()

        for (batch in 1..batchCount) {
            val text = texts[batch - 1]
            if (batch == 2) {
                updateAutoFlowStep(projectId, 4, "Jeda 2 menit sebelum VO batch 2")
                waitForVoBatchDelay(updated.voBatch1CompletedAt) { remaining ->
                    val label = "Jeda VO batch 2 · ${formatCountdown(remaining)}"
                    updateAutoFlowStep(projectId, 4, label)
                    autoNotice = "Auto: VO batch 1 selesai. Jeda ${formatCountdown(remaining)} sebelum batch 2 \"${updated.title}\"..."
                }
            }

            val generateStep = if (updated.isLongVideo && batch == 2) 5 else 2
            val generateLabel = if (updated.isLongVideo) {
                "Membuat VO batch $batch (Gemini TTS)"
            } else {
                "Membuat VO (Gemini TTS)"
            }
            updateAutoFlowStep(projectId, generateStep, generateLabel)
            autoNotice = if (updated.isLongVideo) {
                "Auto: membuat VO batch $batch \"${updated.title}\"..."
            } else {
                "Auto: membuat VO \"${updated.title}\"..."
            }
            if (current?.id == projectId) ttsError = null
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
                val detail = error.message ?: "TTS gagal"
                val message = if (updated.isLongVideo) {
                    "VO batch $batch gagal: $detail"
                } else {
                    "VO gagal: $detail"
                }
                if (current?.id == projectId) ttsError = detail
                finishAutoFlow(projectId, error = message)
                autoNotice = "Auto: $message Buka project untuk coba lagi."
                notify("Auto: $message Buka project untuk coba lagi.")
                return
            }

            val audioFile = projectStore.audioFile(projectId, batch)
            withContext(Dispatchers.IO) { audioFile.writeBytes(bytes) }
            updated = updated.withBatchAudio(batch, audioFile, bytes, model, voice, text)
            projectStore.save(updated)
            syncProjectCollections(updated)

            val uploadStep = if (updated.isLongVideo && batch == 2) 5 else 3
            val uploadLabel = if (updated.isLongVideo) {
                "Upload VO + transkrip batch $batch"
            } else {
                "Upload VO + transkrip ke PromptDrop"
            }
            updateAutoFlowStep(projectId, uploadStep, uploadLabel)
            autoNotice = if (updated.isLongVideo) {
                "Auto: upload VO + transkrip batch $batch \"${updated.title}\"..."
            } else {
                "Auto: upload VO + transkrip \"${updated.title}\"..."
            }
            try {
                if (base.isBlank() || syncKey.isBlank()) {
                    throw IllegalStateException("Kunci sinkron PromptDrop belum diisi.")
                }
                val audioUpload = promptDropClient.uploadFile(
                    baseUrl = base,
                    syncKey = syncKey,
                    file = audioFile,
                    displayName = batchAudioDisplayName(updated, batch),
                    mime = "audio/wav"
                )
                val transcriptName = batchTranscriptDisplayName(updated, batch)
                val transcript = File(app.cacheDir, transcriptName)
                val transcriptUpload = try {
                    withContext(Dispatchers.IO) { transcript.writeText(text + "\r\n") }
                    promptDropClient.uploadFile(
                        baseUrl = base,
                        syncKey = syncKey,
                        file = transcript,
                        displayName = transcriptName,
                        mime = "text/plain"
                    )
                } finally {
                    withContext(Dispatchers.IO) { transcript.delete() }
                }
                if (settings.autoCleanAudio) {
                    withContext(Dispatchers.IO) { runCatching { audioFile.delete() } }
                }
                updated = updated.withBatchUpload(
                    batch = batch,
                    voLink = audioUpload.link,
                    transcriptLink = transcriptUpload.link,
                    text = text,
                    cleanAudio = settings.autoCleanAudio
                )
                projectStore.save(updated)
                syncProjectCollections(updated)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val detail = error.message ?: "upload gagal"
                val message = if (updated.isLongVideo) {
                    "VO batch $batch jadi, tapi upload PromptDrop gagal: $detail"
                } else {
                    "VO jadi, tapi upload PromptDrop gagal: $detail"
                }
                finishAutoFlow(projectId, error = message)
                autoNotice = "Auto: $message"
                notify("Auto: $message")
                return
            }
        }

        val deliveryMode = normalizeDeliveryMode(settings.deliveryMode)
        val workerMode = deliveryMode == DELIVERY_MODE_AGY || deliveryMode == DELIVERY_MODE_OPENBOT
        val arenaStep = if (updated.isLongVideo) 6 else 4
        updateAutoFlowStep(
            projectId, arenaStep,
            if (workerMode) {
                "Membuat link arena + menitipkan job ke ${workerName()}"
            } else {
                "Membuat link arena"
            }
        )
        autoNotice = "Auto: membuat link arena \"${updated.title}\"..."
        try {
            val fullBlock = buildArenaBlock(updated.voLink, updated.voLink2, updated.masterPrompt)
            val arenaHash = fullBlock.sha256()
            val arenaLink = uploadArenaBlock(updated)
            updated = updated.copy(
                arenaLink = arenaLink,
                arenaLinkHash = arenaHash,
                stage = 3,
                updatedAt = System.currentTimeMillis()
            )
            var agyJob: AgyJob? = null
            if (workerMode) {
                agyJob = promptDropClient.createJob(
                    baseUrl = base,
                    syncKey = syncKey,
                    title = updated.title,
                    block = fullBlock,
                    voLink = updated.voLink,
                    transcriptLink = updated.transcriptLink,
                    voLink2 = updated.voLink2,
                    transcriptLink2 = updated.transcriptLink2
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
                if (deliveryMode == DELIVERY_MODE_OPENBOT) {
                    queueAndSendOpenBotWebhook(agyJob)
                }
                refreshAgyJobs()
                autoNotice = if (deliveryMode == DELIVERY_MODE_OPENBOT) {
                    "Auto selesai: \"${updated.title}\" dititipkan ke OpenBot (job ${agyJob.id}). " +
                        "Webhook hanya membawa job_id; link arena juga tetap siap."
                } else {
                    "Auto selesai: \"${updated.title}\" dititipkan ke agy (job ${agyJob.id}). " +
                        "Chat agy \"cek job\" untuk mengerjakannya. Link arena juga tetap siap."
                }
                notify(
                    if (deliveryMode == DELIVERY_MODE_OPENBOT) {
                        "Auto: \"${updated.title}\" dititipkan ke OpenBot."
                    } else {
                        "Auto: \"${updated.title}\" dititipkan ke agy. Chat agy \"cek job\"."
                    }
                )
            } else {
                val sendText = buildLinkMessage(arenaLink, settings.linkSuffix)
                val telegramNote = sendTelegramArenaText(projectId, sendText)
                autoNotice = if (updated.isLongVideo) {
                    "Auto selesai: \"${updated.title}\" (VO 1 + VO 2 + transkrip + link arena siap)."
                } else {
                    "Auto selesai: \"${updated.title}\" (VO + transkrip + link arena siap)."
                }
                notify(
                    "Auto: \"${updated.title}\" siap." +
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

    /**
     * Setor manual satu project ke antrean worker. Mode 3 memakai job yang sama
     * lalu mengirim webhook OpenBot; Mode 1/2 mempertahankan perilaku setor agy.
     * Link arena tidak diubah.
     */
    fun submitProjectToAgy(project: Project) {
        if (agySubmitBusy) return
        val cfg = settings
        val deliveryMode = normalizeDeliveryMode(cfg.deliveryMode)
        val worker = workerName()
        val base = Http.normalizeBase(cfg.promptDropBase)
        val syncKey = cfg.promptDropSyncKey.trim()
        if (base.isBlank() || syncKey.isBlank()) {
            notify("Kunci sinkron PromptDrop belum diisi di Pengaturan.")
            return
        }
        if (project.voLink.isBlank() || project.masterPrompt.isBlank() ||
            (project.isLongVideo && project.voLink2.isBlank())
        ) {
            notify(
                if (project.isLongVideo) "VO batch 1/2 atau master prompt belum siap untuk disetor ke $worker."
                else "VO/master prompt belum siap untuk disetor ke $worker."
            )
            return
        }
        agySubmitBusy = true
        viewModelScope.launch {
            try {
                val job = promptDropClient.createJob(
                    baseUrl = base,
                    syncKey = syncKey,
                    title = project.title,
                    block = buildArenaBlock(project.voLink, project.voLink2, project.masterPrompt),
                    voLink = project.voLink,
                    transcriptLink = project.transcriptLink,
                    voLink2 = project.voLink2,
                    transcriptLink2 = project.transcriptLink2
                )
                val updated = project.copy(
                    agyJobId = job.id,
                    updatedAt = System.currentTimeMillis()
                )
                projectStore.save(updated)
                syncProjectCollections(updated)
                if (deliveryMode == DELIVERY_MODE_OPENBOT) {
                    // Klik lagi pada job yang sama adalah retry manual webhook,
                    // bukan render/job baru. Body + delivery ID tetap sama.
                    queueAndSendOpenBotWebhook(job, force = true)
                    val delivery = openBotDeliveryFor(job.id)
                    notify(
                        when {
                            delivery?.isAccepted == true ->
                                "Job ${job.id} dititipkan ke OpenBot. Webhook diterima."
                            delivery?.isConfigError == true ->
                                "Job ${job.id} aman di antrean, tapi webhook OpenBot gagal konfigurasi. Cek Pengaturan Mode 3."
                            else ->
                                "Job ${job.id} aman di antrean. Webhook OpenBot menunggu terkirim; APK akan retry."
                        }
                    )
                } else {
                    notify("Job ${job.id} dititipkan ke agy. Chat agy \"cek job\".")
                }
                refreshAgyJobs()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                notify("Gagal setor ke $worker: ${error.message ?: "jaringan"}")
            } finally {
                agySubmitBusy = false
            }
        }
    }

    fun openBotDeliveryFor(jobId: String): OpenBotWebhookDelivery? =
        openBotDeliveries.firstOrNull { it.jobId == jobId }

    fun retryOpenBotWebhook(jobId: String) {
        retryOpenBotWebhooks(force = true, onlyJobId = jobId)
    }

    private fun saveOpenBotDeliveries(deliveries: List<OpenBotWebhookDelivery>) {
        openBotDeliveries = deliveries.distinctBy { it.jobId }.takeLast(100)
        settingsStore.saveOpenBotWebhookDeliveries(openBotDeliveries)
    }

    private suspend fun queueAndSendOpenBotWebhook(job: AgyJob, force: Boolean = false) {
        if (normalizeDeliveryMode(settings.deliveryMode) != DELIVERY_MODE_OPENBOT) return
        val incoming = newOpenBotDelivery(
            jobId = job.id,
            title = job.title,
            createdAt = job.createdAt,
            now = System.currentTimeMillis()
        )
        saveOpenBotDeliveries(upsertOpenBotDelivery(openBotDeliveries, incoming))
        sendOpenBotWebhook(job.id, force = force)
    }

    fun retryOpenBotWebhooks(force: Boolean = false, onlyJobId: String? = null) {
        if (normalizeDeliveryMode(settings.deliveryMode) != DELIVERY_MODE_OPENBOT) return
        if (openBotRetryJob?.isActive == true) return
        openBotRetryJob = viewModelScope.launch {
            val statuses = agyJobs.associate { it.id to it.status }
            val candidates = openBotDeliveries.filter { delivery ->
                (onlyJobId == null || delivery.jobId == onlyJobId) &&
                    shouldRetryOpenBotWebhook(
                        delivery = delivery,
                        jobStatus = statuses[delivery.jobId],
                        now = System.currentTimeMillis(),
                        force = force
                    )
            }
            candidates.forEach { delivery ->
                sendOpenBotWebhook(delivery.jobId, force = force)
            }
        }
    }

    private suspend fun sendOpenBotWebhook(jobId: String, force: Boolean = false) {
        if (normalizeDeliveryMode(settings.deliveryMode) != DELIVERY_MODE_OPENBOT) return
        val delivery = openBotDeliveryFor(jobId) ?: return
        val knownStatus = agyJobs.firstOrNull { it.id == jobId }?.status
        if (knownStatus != null && isTerminalJobStatus(knownStatus)) {
            saveOpenBotDeliveries(openBotDeliveries.filterNot { it.jobId == jobId })
            return
        }
        if (!shouldRetryOpenBotWebhook(
                delivery = delivery,
                jobStatus = knownStatus,
                now = System.currentTimeMillis(),
                force = force
            )
        ) {
            return
        }

        val configError = openBotWebhookConfigError(
            settings.openBotWebhookUrl,
            settings.openBotWebhookSecret
        )
        if (configError != null) {
            updateOpenBotDelivery(
                delivery.copy(
                    state = OPENBOT_WEBHOOK_CONFIG_ERROR,
                    lastError = configError,
                    updatedAt = System.currentTimeMillis()
                )
            )
            return
        }

        openBotWebhookBusy = true
        try {
            val status = openBotClient.sendWebhook(
                url = settings.openBotWebhookUrl,
                secret = settings.openBotWebhookSecret,
                body = delivery.body,
                idempotencyKey = delivery.idempotencyKey
            )
            val now = System.currentTimeMillis()
            when (classifyOpenBotWebhookStatus(status)) {
                OpenBotWebhookOutcome.ACCEPTED -> updateOpenBotDelivery(
                    delivery.copy(
                        state = OPENBOT_WEBHOOK_ACCEPTED,
                        lastError = "",
                        attempts = delivery.attempts + 1,
                        updatedAt = now
                    )
                )
                OpenBotWebhookOutcome.RETRYABLE -> updateOpenBotDelivery(
                    delivery.copy(
                        state = OPENBOT_WEBHOOK_PENDING,
                        lastError = "HTTP $status, OpenBot/VM belum siap",
                        attempts = delivery.attempts + 1,
                        updatedAt = now
                    )
                )
                OpenBotWebhookOutcome.CONFIG_ERROR -> updateOpenBotDelivery(
                    delivery.copy(
                        state = OPENBOT_WEBHOOK_CONFIG_ERROR,
                        lastError = "HTTP $status, cek URL/secret/event type routine",
                        attempts = delivery.attempts + 1,
                        updatedAt = now
                    )
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            updateOpenBotDelivery(
                delivery.copy(
                    state = OPENBOT_WEBHOOK_PENDING,
                    lastError = error.message ?: "OpenBot belum terjangkau",
                    attempts = delivery.attempts + 1,
                    updatedAt = System.currentTimeMillis()
                )
            )
        } finally {
            openBotWebhookBusy = false
        }
    }

    private fun updateOpenBotDelivery(updated: OpenBotWebhookDelivery) {
        saveOpenBotDeliveries(
            openBotDeliveries.map { if (it.jobId == updated.jobId) updated else it }
        )
    }

    fun refreshAgyJobs() {
        val cfg = settings
        val base = Http.normalizeBase(cfg.promptDropBase)
        val syncKey = cfg.promptDropSyncKey.trim()
        if (base.isBlank() || syncKey.isBlank()) return
        viewModelScope.launch {
            try {
                val jobs = promptDropClient.listJobs(base, syncKey)
                agyJobs = jobs
                val cleaned = cleanupOpenBotDeliveries(
                    openBotDeliveries,
                    jobs.associate { it.id to it.status }
                )
                if (cleaned != openBotDeliveries) {
                    saveOpenBotDeliveries(cleaned)
                }
                val force = forceOpenBotRetryOnSync
                forceOpenBotRetryOnSync = false
                retryOpenBotWebhooks(force = force)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Polling status gagal diam saja; daftar lama tetap ditampilkan.
                // Webhook pending tetap dicoba menurut jadwal backoff.
                val force = forceOpenBotRetryOnSync
                forceOpenBotRetryOnSync = false
                retryOpenBotWebhooks(force = force)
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
        val fullBlock = buildArenaBlock(project.voLink, project.voLink2, project.masterPrompt)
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
        if (project.voLink.isBlank() || project.masterPrompt.isBlank() ||
            (project.isLongVideo && project.voLink2.isBlank())
        ) return
        val fullBlock = buildArenaBlock(project.voLink, project.voLink2, project.masterPrompt)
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

    private fun isBatchAudioReady(project: Project, batch: Int): Boolean {
        val text = project.narrationForBatch(batch).trim()
        if (text.isBlank()) return false
        val hash = text.sha256()
        val localPath = if (batch == 2) project.audioFile2 else project.audioFile
        val localHash = if (batch == 2) project.audioTextHash2 else project.audioTextHash
        if (localPath.isNotBlank() && File(localPath).exists() && localHash == hash) return true
        val voLink = if (batch == 2) project.voLink2 else project.voLink
        val transcriptHash = if (batch == 2) project.transcriptTextHash2 else project.transcriptTextHash
        return voLink.isNotBlank() && (localHash == hash || transcriptHash == hash)
    }

    fun synthesize() {
        if (busy != null) return
        val project = current ?: return
        if (autoProjectId == project.id) {
            notify("Auto sedang membuat VO untuk project ini. Tunggu sampai selesai.")
            return
        }
        val batchCount = project.voBatchCount
        val texts = (1..batchCount).map { project.narrationForBatch(it).trim() }
        val missing = texts.indexOfFirst { it.isBlank() }
        if (missing >= 0) {
            notify(
                if (project.isLongVideo) "Narator batch ${missing + 1} masih kosong."
                else "Narasi masih kosong."
            )
            return
        }
        if (settings.apiKey.isBlank()) {
            notify("Isi API key 9Router di Pengaturan dulu.")
            return
        }
        val model = project.ttsModel.ifBlank { settings.ttsModel }
        val voice = project.voice.ifBlank { settings.voice }
        val ready = (1..batchCount).map { isBatchAudioReady(project, it) }
        // Bila semua batch sudah siap, tombol berarti buat ulang semuanya.
        // Bila baru batch 1 yang siap (mis. auto gagal di batch 2), batch 1
        // tidak di-generate ulang; cukup tunggu sisa jeda lalu batch 2.
        val regenerateAll = ready.all { it }

        ttsError = null
        busy = if (project.isLongVideo) "Menyintesis VO batch 1..." else "Menyintesis VO Gemini..."
        viewModelScope.launch {
            var updated = project
            var generatedAny = false
            try {
                for (batch in 1..batchCount) {
                    if (!regenerateAll && ready[batch - 1]) continue
                    if (batch == 2) {
                        waitForVoBatchDelay(updated.voBatch1CompletedAt) { remaining ->
                            busy = "Jeda VO batch 2 · ${formatCountdown(remaining)}"
                        }
                    }
                    busy = if (updated.isLongVideo) {
                        "Menyintesis VO batch $batch..."
                    } else {
                        "Menyintesis VO Gemini..."
                    }
                    val text = texts[batch - 1]
                    val bytes = ttsClient.synthesize(
                        baseUrl = settings.routerBase,
                        apiKey = settings.apiKey,
                        modelBase = model,
                        voice = voice,
                        text = text,
                        language = settings.language
                    )
                    val file = projectStore.audioFile(updated.id, batch)
                    withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                    updated = updated.withBatchAudio(batch, file, bytes, model, voice, text)
                    // Audio lokal baru belum ter-upload; link arena lama tidak
                    // lagi mewakili pasangan VO terbaru sampai upload ulang.
                    updated = updated.copy(arenaLink = "", arenaLinkHash = "")
                    projectStore.save(updated)
                    syncProjectCollections(updated)
                    generatedAny = true
                }
                ttsError = null
                notify(
                    when {
                        updated.isLongVideo && generatedAny -> "VO batch 1 + batch 2 selesai. Upload keduanya untuk membuat link arena."
                        updated.isLongVideo -> "VO batch 1 + batch 2 sudah siap."
                        else -> "VO selesai (${formatBytes(updated.audioBytes)})."
                    }
                )
            } catch (error: CancellationException) {
                throw error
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
        val batchCount = project.voBatchCount
        for (batch in 1..batchCount) {
            val text = project.narrationForBatch(batch).trim()
            if (text.isBlank()) {
                notify(
                    if (project.isLongVideo) "Narator batch $batch masih kosong."
                    else "Narasi masih kosong."
                )
                return
            }
            val localPath = if (batch == 2) project.audioFile2 else project.audioFile
            val localHash = if (batch == 2) project.audioTextHash2 else project.audioTextHash
            val voLink = if (batch == 2) project.voLink2 else project.voLink
            val transcriptLink = if (batch == 2) project.transcriptLink2 else project.transcriptLink
            val transcriptHash = if (batch == 2) project.transcriptTextHash2 else project.transcriptTextHash
            val alreadyUploaded = voLink.isNotBlank() && transcriptLink.isNotBlank() &&
                transcriptHash == text.sha256()
            val localReady = localPath.isNotBlank() && File(localPath).exists() &&
                localHash == text.sha256()
            if (!alreadyUploaded && !localReady) {
                notify(
                    if (project.isLongVideo) {
                        "VO batch $batch belum siap atau naratornya berubah. Buat VO dulu."
                    } else {
                        "Buat VO dulu sebelum upload."
                    }
                )
                return
            }
        }

        val pdBase = Http.normalizeBase(settings.promptDropBase)
        val pdKey = settings.promptDropSyncKey.trim()
        val usePromptDrop = pdBase.isNotBlank() && pdKey.isNotBlank()
        busy = if (usePromptDrop) "Mengunggah VO ke PromptDrop..." else "Mengunggah VO ke GetShared..."
        viewModelScope.launch {
            var updated = project
            try {
                var verified = true
                for (batch in 1..batchCount) {
                    val text = updated.narrationForBatch(batch).trim()
                    val localPath = if (batch == 2) updated.audioFile2 else updated.audioFile
                    val voLink = if (batch == 2) updated.voLink2 else updated.voLink
                    val transcriptLink = if (batch == 2) updated.transcriptLink2 else updated.transcriptLink
                    val transcriptHash = if (batch == 2) {
                        updated.transcriptTextHash2
                    } else {
                        updated.transcriptTextHash
                    }
                    if (voLink.isNotBlank() && transcriptLink.isNotBlank() &&
                        transcriptHash == text.sha256() &&
                        (localPath.isBlank() || !File(localPath).exists())
                    ) {
                        continue
                    }
                    val audio = File(localPath)
                    busy = if (updated.isLongVideo) {
                        "Mengunggah VO batch $batch..."
                    } else if (usePromptDrop) {
                        "Mengunggah VO ke PromptDrop..."
                    } else {
                        "Mengunggah VO ke GetShared..."
                    }
                    val audioName = batchAudioDisplayName(updated, batch)
                    val audioResult = if (usePromptDrop) {
                        val result = promptDropClient.uploadFile(
                            baseUrl = pdBase,
                            syncKey = pdKey,
                            file = audio,
                            displayName = audioName,
                            mime = "audio/wav"
                        )
                        result.link to true
                    } else {
                        val result = getSharedClient.upload(
                            file = audio,
                            displayName = audioName,
                            email = settings.email,
                            mime = "audio/wav"
                        )
                        result.link to result.verified
                    }
                    verified = verified && audioResult.second

                    busy = if (updated.isLongVideo) {
                        "Mengunggah transkrip batch $batch..."
                    } else {
                        "Mengunggah transkrip..."
                    }
                    val transcriptName = batchTranscriptDisplayName(updated, batch)
                    val transcript = File(app.cacheDir, transcriptName)
                    val transcriptResult = try {
                        withContext(Dispatchers.IO) { transcript.writeText(text + "\r\n") }
                        if (usePromptDrop) {
                            val result = promptDropClient.uploadFile(
                                baseUrl = pdBase,
                                syncKey = pdKey,
                                file = transcript,
                                displayName = transcriptName,
                                mime = "text/plain"
                            )
                            result.link to true
                        } else {
                            val result = getSharedClient.upload(
                                file = transcript,
                                displayName = transcriptName,
                                email = settings.email,
                                mime = "text/plain"
                            )
                            result.link to result.verified
                        }
                    } finally {
                        withContext(Dispatchers.IO) { transcript.delete() }
                    }
                    verified = verified && transcriptResult.second
                    updated = updated.withBatchUpload(
                        batch = batch,
                        voLink = audioResult.first,
                        transcriptLink = transcriptResult.first,
                        text = text,
                        cleanAudio = false
                    ).copy(arenaLink = "", arenaLinkHash = "")
                    projectStore.save(updated)
                    syncProjectCollections(updated)
                }

                if (settings.autoCleanAudio) {
                    cleanUploadedAudioFor(updated.id)
                    refreshStorageInfo()
                }
                notify(
                    when {
                        updated.isLongVideo && usePromptDrop -> "VO 1 + VO 2 + transkrip terupload ke PromptDrop."
                        updated.isLongVideo && verified -> "VO 1 + VO 2 + transkrip terupload."
                        updated.isLongVideo -> "Terupload, tapi verifikasi unduhan gagal."
                        usePromptDrop -> "VO + transkrip terupload ke PromptDrop."
                        verified -> "VO + transkrip terupload."
                        else -> "Terupload, tapi verifikasi unduhan gagal."
                    }
                )
            } catch (error: CancellationException) {
                throw error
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
