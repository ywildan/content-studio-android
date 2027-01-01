package io.infomenarik.studio.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.infomenarik.studio.StudioViewModel
import io.infomenarik.studio.data.DELIVERY_MODE_AGY
import io.infomenarik.studio.data.DELIVERY_MODE_OPENBOT
import io.infomenarik.studio.data.Project
import io.infomenarik.studio.data.normalizeDeliveryMode
import io.infomenarik.studio.data.openBotDeliveryStatusText
import io.infomenarik.studio.data.RouterPhase
import io.infomenarik.studio.data.RouterState
import io.infomenarik.studio.net.Http
import io.infomenarik.studio.util.buildArenaBlock
import io.infomenarik.studio.util.buildLinkMessage
import io.infomenarik.studio.util.estimatedSeconds
import io.infomenarik.studio.util.formatBytes
import io.infomenarik.studio.util.sha256
import io.infomenarik.studio.util.wordCount
import java.io.File

@Composable
fun ProjectScreen(viewModel: StudioViewModel, modifier: Modifier) {
    val project = viewModel.current ?: return
    var showDeleteDialog by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize().imePadding()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            AppHeader(
                title = project.title,
                kicker = "Project",
                onBack = { viewModel.closeProject() },
                actions = {
                    IconButton(onClick = { viewModel.openSettings() }) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Pengaturan")
                    }
                }
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            when (project.stage) {
                1 -> StepScript(viewModel, project)
                2 -> StepVoice(viewModel, project)
                3 -> StepArena(viewModel, project)
                else -> StepFinal(viewModel, project) { showDeleteDialog = true }
            }
            Spacer(Modifier.height(28.dp))
        }

        if (viewModel.busy != null) BusyBar(viewModel.busy!!)

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(10.dp))
        Stepper(project.stage) { viewModel.setStage(it) }
        Spacer(Modifier.height(8.dp))
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Hapus project?") },
            text = { Text("Audio, transkrip, dan link project ini akan dihapus. Link GetShared yang sudah terupload tetap ada sampai kedaluwarsa.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.deleteCurrent()
                    }
                ) {
                    Text("Hapus", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("Batal") }
            },
            containerColor = StudioColors.Panel
        )
    }
}

@Composable
private fun StepScript(viewModel: StudioViewModel, project: Project) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val routerState = viewModel.routerState
    var title by rememberSaveable(project.id) { mutableStateOf(project.title) }
    var narration by rememberSaveable(project.id) { mutableStateOf(project.narration) }
    var narrationBatch2 by rememberSaveable(project.id) { mutableStateOf(project.narrationBatch2) }
    var videoFormat by rememberSaveable(project.id) {
        mutableStateOf(if (project.isLongVideo) "long" else "short")
    }
    var masterPrompt by rememberSaveable(project.id) { mutableStateOf(project.masterPrompt) }
    var promptNarration by rememberSaveable(project.id) { mutableStateOf(project.promptNarration) }
    var showOptional by rememberSaveable(project.id) { mutableStateOf(project.promptNarration.isNotBlank()) }

    fun persist() {
        viewModel.update {
            it.copy(
                title = title,
                narration = narration,
                narrationBatch2 = narrationBatch2,
                videoFormat = videoFormat,
                masterPrompt = masterPrompt,
                promptNarration = promptNarration
            )
        }
    }

    LaunchedEffect(project.id) {
        viewModel.checkRouterStatus()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, project.id) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.startRouterMonitor()
                Lifecycle.Event.ON_PAUSE -> viewModel.stopRouterMonitor()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.startRouterMonitor()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopRouterMonitor()
        }
    }

    RouterStatusCard(
        state = routerState,
        onRetry = { viewModel.retryRouter() },
        onOpenSettings = { viewModel.openSettings() }
    )
    Spacer(Modifier.height(12.dp))

    SectionCard {
        FieldLabel("Judul video")
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = title,
            onValueChange = { title = it; persist() },
            modifier = Modifier.fillMaxWidth().scrollOnFocus(),
            singleLine = true
        )

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(
                text = "Buka ChatGPT",
                onClick = { openUrl(context, "https://chatgpt.com/") },
                modifier = Modifier.weight(1f)
            )
            SecondaryButton(
                text = "Tempel narasi",
                onClick = {
                    val text = clipboard.getText()?.text.orEmpty()
                    if (text.isBlank()) {
                        viewModel.notify("Clipboard kosong.")
                    } else {
                        narration = text
                        persist()
                        viewModel.notify("Narasi ditempel.")
                    }
                },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            FieldLabel(if (videoFormat == "long") "Narator batch 1 / VO 1" else "Narasi / Voice-over")
            Spacer(Modifier.weight(1f))
            Text(
                "${narration.wordCount()} kata · ±${narration.estimatedSeconds()} detik",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = narration,
            onValueChange = { narration = it; persist() },
            modifier = Modifier.fillMaxWidth().scrollOnFocus(),
            minLines = 3,
            maxLines = 6,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            placeholder = { Text("Tempel narasi dari ChatGPT di sini...") }
        )

        if (videoFormat == "long") {
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                FieldLabel("Narator batch 2 / VO 2")
                Spacer(Modifier.weight(1f))
                Text(
                    "${narrationBatch2.wordCount()} kata · ±${narrationBatch2.estimatedSeconds()} detik",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = narrationBatch2,
                onValueChange = { narrationBatch2 = it; persist() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                minLines = 3,
                maxLines = 6,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                placeholder = { Text("Lanjutan narator batch 1, tanpa label Batch 2...") }
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "VO batch 2 dibuat 2 menit setelah batch 1 selesai. Hasilnya link vo 1 + link vo 2.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
            TextButton(onClick = {
                narrationBatch2 = ""
                videoFormat = "short"
                persist()
            }) {
                Text("Kembali ke Shorts (1 batch)")
            }
        } else {
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = "Video panjang: tambah narator batch 2",
                onClick = {
                    videoFormat = "long"
                    persist()
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            FieldLabel("Master prompt arena")
            Spacer(Modifier.weight(1f))
            Text(
                "${masterPrompt.wordCount()} kata",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }
        Spacer(Modifier.height(6.dp))
        SecondaryButton(
            text = "Tempel master prompt",
            onClick = {
                val text = clipboard.getText()?.text.orEmpty()
                if (text.isBlank()) {
                    viewModel.notify("Clipboard kosong.")
                } else {
                    masterPrompt = text
                    persist()
                    viewModel.notify("Master prompt ditempel.")
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = masterPrompt,
            onValueChange = { masterPrompt = it; persist() },
            modifier = Modifier.fillMaxWidth().scrollOnFocus(),
            minLines = 4,
            maxLines = 7,
            placeholder = { Text("Tempel MASTER PROMPT dari ChatGPT di sini...") }
        )

        Spacer(Modifier.height(10.dp))
        TextButton(onClick = { showOptional = !showOptional }) {
            Text(if (showOptional) "Sembunyikan prompt narasi" else "Prompt narasi (opsional)")
        }
        if (showOptional) {
            OutlinedTextField(
                value = promptNarration,
                onValueChange = { promptNarration = it; persist() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                minLines = 2,
                maxLines = 3,
                placeholder = { Text("Kalau ada prompt narasi terpisah...") }
            )
        }
    }

    Spacer(Modifier.height(12.dp))
    val warnings = buildList {
        if (narration.isBlank()) {
            add(if (videoFormat == "long") "Narator batch 1 masih kosong." else "Narasi masih kosong.")
        }
        if (videoFormat == "long" && narrationBatch2.isBlank()) {
            add("Narator batch 2 masih kosong.")
        }
        if (masterPrompt.isBlank()) add("Master prompt arena masih kosong.")
        if (videoFormat != "long") {
            val words = narration.wordCount()
            if (words in 1..99) add("Narasi masih pendek ($words kata). Target 110-150 kata.")
            if (words > 180) add("Narasi panjang ($words kata), bisa lewat 60 detik.")
        }
    }
    WarningBox(warnings)

    Spacer(Modifier.height(12.dp))
    PrimaryButton(
        text = "Lanjut ke Voice-over",
        onClick = {
            viewModel.saveNow()
            viewModel.nextFromScript()
        },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun RouterStatusCard(
    state: RouterState,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit
) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(
                when (state.phase) {
                    RouterPhase.READY -> StudioColors.Lime
                    RouterPhase.ERROR -> MaterialTheme.colorScheme.error
                    else -> StudioColors.Amber
                }
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                FieldLabel("9Router (Altare)")
                Spacer(Modifier.height(4.dp))
                Text(
                    when (state.phase) {
                        RouterPhase.READY -> "Aktif · 9Router siap"
                        RouterPhase.IDLE, RouterPhase.CHECKING -> "Mengecek 9Router..."
                        RouterPhase.ERROR -> "9Router belum merespons"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = when (state.phase) {
                        RouterPhase.READY -> StudioColors.Lime
                        RouterPhase.ERROR -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
            }
            when (state.phase) {
                RouterPhase.READY -> {
                    Surface(shape = RoundedCornerShape(999.dp), color = StudioColors.Lime) {
                        Text(
                            "SIAP",
                            color = StudioColors.Ink,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
                RouterPhase.ERROR -> Unit
                else -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
        if (state.phase == RouterPhase.ERROR) {
            Spacer(Modifier.height(8.dp))
            WarningBox(listOf(state.detail.ifBlank { "9Router belum merespons." }))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Coba lagi", onRetry, Modifier.weight(1f))
                SecondaryButton("Buka Pengaturan", onOpenSettings, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StepVoice(viewModel: StudioViewModel, project: Project) {
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    var model by rememberSaveable(project.id) {
        mutableStateOf(project.ttsModel.ifBlank { viewModel.settings.ttsModel })
    }
    var voice by rememberSaveable(project.id) {
        mutableStateOf(project.voice.ifBlank { viewModel.settings.voice })
    }

    val busy = viewModel.busy != null
    val autoWorking = viewModel.autoProjectId == project.id
    val audioExists = project.audioFile.isNotBlank() && File(project.audioFile).exists()
    val audio2Exists = project.audioFile2.isNotBlank() && File(project.audioFile2).exists()
    val narrationHash = project.narration.sha256()
    val narration2Hash = project.narrationBatch2.sha256()
    val staleAudio = project.audioTextHash.isNotBlank() && project.audioTextHash != narrationHash
    val staleAudio2 = project.isLongVideo && project.audioTextHash2.isNotBlank() &&
        project.audioTextHash2 != narration2Hash
    val staleTranscript = project.transcriptTextHash.isNotBlank() && project.transcriptTextHash != narrationHash
    val staleTranscript2 = project.isLongVideo && project.transcriptTextHash2.isNotBlank() &&
        project.transcriptTextHash2 != narration2Hash
    val apiKey = viewModel.settings.apiKey
    val keyBlank = apiKey.isBlank()

    fun copy(text: String) {
        clipboard.setText(AnnotatedString(text))
        viewModel.notify("Disalin.")
    }

    SectionCard {
        Text(
            "9Router: ${viewModel.settings.routerBase}",
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted
        )
        Text(
            if (keyBlank) "API key: belum diisi" else "API key: terisi",
            style = MaterialTheme.typography.bodySmall,
            color = if (keyBlank) MaterialTheme.colorScheme.error else StudioColors.Lime
        )
        if (keyBlank) {
            Spacer(Modifier.height(8.dp))
            WarningBox(listOf("API key 9Router belum diisi. Buka Pengaturan dan tap Simpan pengaturan."))
        }
        if (apiKey.startsWith("AIza")) {
            Spacer(Modifier.height(8.dp))
            WarningBox(listOf("Ini key Google (AIza...). VO butuh key akses 9Router, bukan key Google."))
        }
        if (apiKey.startsWith("thk_")) {
            Spacer(Modifier.height(8.dp))
            WarningBox(listOf("Ini key provider TokenHarbor. VO butuh key akses 9Router dari menu API Keys."))
        }
        viewModel.ttsError?.let { error ->
            Spacer(Modifier.height(8.dp))
            WarningBox(listOf(error))
        }
        if (busy) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "${viewModel.busy ?: "Menyintesis VO..."} Jangan tutup layar.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }
        if (autoWorking) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = StudioColors.Lime
            )
            Spacer(Modifier.height(6.dp))
            Text(
                viewModel.autoNotice ?: "Auto sedang memproses project ini...",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Lime
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "VO sedang dibuat otomatis. Tombol Buat VO dinonaktifkan sampai auto selesai.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }
        if (keyBlank || viewModel.ttsError != null) {
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = "Buka Pengaturan",
                onClick = { viewModel.openSettings() },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(14.dp))
        FieldLabel("Model TTS")
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = model,
            onValueChange = { value ->
                model = value
                viewModel.update { it.copy(ttsModel = value) }
            },
            modifier = Modifier.fillMaxWidth().scrollOnFocus(),
            enabled = !busy && !autoWorking,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            placeholder = { Text("gemini/gemini-3.1-flash-tts-preview") }
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Voice otomatis ditempel di belakang model.",
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted
        )

        Spacer(Modifier.height(12.dp))
        FieldLabel("Voice")
        Spacer(Modifier.height(6.dp))
        VoiceDropdown(value = voice, enabled = !busy && !autoWorking) { value ->
            voice = value
            viewModel.update { it.copy(voice = value) }
        }

        Spacer(Modifier.height(14.dp))
        PrimaryButton(
            text = when {
                autoWorking -> "Auto sedang membuat VO..."
                busy -> viewModel.busy ?: "Menyintesis..."
                project.isLongVideo && audioExists && audio2Exists -> "Buat ulang VO 1 + VO 2"
                project.isLongVideo && (audioExists || project.voLink.isNotBlank()) &&
                    !audio2Exists && project.voLink2.isBlank() -> "Buat VO batch 2"
                project.isLongVideo -> "Buat VO 1 + jeda 2 menit + VO 2"
                audioExists -> "Buat ulang VO"
                else -> "Buat VO"
            },
            onClick = { viewModel.synthesize() },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && !autoWorking
        )
        Spacer(Modifier.height(8.dp))
        SecondaryButton(
            text = when {
                autoWorking -> "Auto sedang memproses..."
                project.isLongVideo -> "Upload VO 1 + VO 2 + transkrip"
                else -> "Upload VO + transkrip"
            },
            onClick = { viewModel.uploadVoAndTranscript() },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && !autoWorking && (audioExists || audio2Exists)
        )

        if (project.narration.isBlank() || (project.isLongVideo && project.narrationBatch2.isBlank())) {
            Spacer(Modifier.height(10.dp))
            WarningBox(
                listOf(
                    if (project.isLongVideo) {
                        "Narator batch 1/2 belum lengkap. Kembali ke tahap Naskah."
                    } else {
                        "Narasi masih kosong. Kembali ke tahap Naskah."
                    }
                )
            )
        }
        if (staleAudio || staleAudio2) {
            Spacer(Modifier.height(10.dp))
            WarningBox(listOf("Narator berubah setelah VO dibuat. Buat ulang VO supaya sinkron."))
        }
        if (staleTranscript || staleTranscript2) {
            Spacer(Modifier.height(10.dp))
            WarningBox(listOf("Transkrip berbeda dari narator terbaru. Upload VO + transkrip lagi."))
        }
    }

    if (audioExists) {
        Spacer(Modifier.height(12.dp))
        if (project.isLongVideo) FieldLabel("VO batch 1")
        AudioPlayer(
            path = project.audioFile,
            version = project.audioAt
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "${formatBytes(project.audioBytes)} · ${project.audioModel.ifBlank { "VO" }}",
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted
        )
    }

    if (project.isLongVideo && audio2Exists) {
        Spacer(Modifier.height(12.dp))
        FieldLabel("VO batch 2")
        AudioPlayer(
            path = project.audioFile2,
            version = project.audioAt2
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "${formatBytes(project.audioBytes2)} · ${project.audioModel.ifBlank { "VO" }}",
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted
        )
    }

    Spacer(Modifier.height(12.dp))
    SectionCard {
        FieldLabel("Link hasil upload")
        Spacer(Modifier.height(6.dp))
        if (project.isLongVideo) {
            LinkRow("Link VO 1", project.voLink) { text -> copy(text) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link VO 2", project.voLink2) { text -> copy(text) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link transkrip 1", project.transcriptLink) { text -> copy(text) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link transkrip 2", project.transcriptLink2) { text -> copy(text) }
        } else {
            LinkRow("Link VO", project.voLink) { text -> copy(text) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link transkrip", project.transcriptLink) { text -> copy(text) }
        }
    }

    Spacer(Modifier.height(12.dp))
    InfoBox("Kalau muncul limit atau credential Gemini, buka dashboard TTS lewat Pengaturan.")
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(
            text = "Kembali",
            onClick = { viewModel.setStage(1) },
            modifier = Modifier.weight(1f)
        )
        PrimaryButton(
            text = "Lanjut ke Arena",
            onClick = {
                viewModel.saveNow()
                viewModel.setStage(3)
            },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun StepArena(viewModel: StudioViewModel, project: Project) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val fullBlock = buildArenaBlock(project.voLink, project.voLink2, project.masterPrompt)
    val blockHash = fullBlock.sha256()
    val linkFresh = project.arenaLink.isNotBlank() && project.arenaLinkHash == blockHash
    val linkBusy = viewModel.arenaLinkBusy
    val linkError = viewModel.arenaLinkError
    val arenaSendText = if (project.arenaLink.isNotBlank()) {
        buildLinkMessage(project.arenaLink, viewModel.settings.linkSuffix)
    } else {
        ""
    }

    fun copy(text: String) {
        clipboard.setText(AnnotatedString(text))
        viewModel.notify("Disalin.")
    }

    LaunchedEffect(project.id, project.voLink, project.voLink2, project.masterPrompt, project.arenaLinkHash) {
        val pdBase = Http.normalizeBase(viewModel.settings.promptDropBase)
        val pdKey = viewModel.settings.promptDropSyncKey.trim()
        val usePromptDrop = pdBase.isNotBlank() && pdKey.isNotBlank()
        val linkNeedsPromptDrop = usePromptDrop && project.arenaLink.isNotBlank() &&
            !project.arenaLink.startsWith(pdBase)
        if (project.voLink.isNotBlank() && project.masterPrompt.isNotBlank() &&
            (!project.isLongVideo || project.voLink2.isNotBlank()) &&
            (project.arenaLinkHash != blockHash || linkNeedsPromptDrop)
        ) {
            viewModel.ensureArenaLink()
        }
    }

    val warnings = buildList {
        if (project.voLink.isBlank()) add("Link VO belum ada. Upload VO dulu di tahap Voice-over.")
        if (project.isLongVideo && project.voLink2.isBlank()) {
            add("Link VO 2 belum ada. Selesaikan batch 2 di tahap Voice-over.")
        }
        if (project.masterPrompt.isBlank()) add("Master prompt arena masih kosong.")
        if (fullBlock.isNotBlank() && fullBlock.wordCount() in 1..599) {
            add("Prompt terlihat pendek (${fullBlock.wordCount()} kata). Biasanya 1800-2600 kata.")
        }
        if (!project.isLongVideo && fullBlock.isNotBlank() &&
            !Regex("9\\s*:\\s*16").containsMatchIn(fullBlock)
        ) {
            add("Prompt belum menyebut rasio 9:16.")
        }
        if (fullBlock.isNotBlank() && !fullBlock.contains("1080")) add("Prompt belum menyebut resolusi 1080.")
        if (fullBlock.isNotBlank() && !Regex("\\b60\\b").containsMatchIn(fullBlock)) add("Prompt belum menyebut 60 FPS.")
        if (fullBlock.isNotBlank() && !Regex("subtitle|subjudul|caption", RegexOption.IGNORE_CASE).containsMatchIn(fullBlock)) {
            add("Prompt belum memuat larangan subtitle.")
        }
        if (fullBlock.isNotBlank() && !Regex("progress|loading|timeline", RegexOption.IGNORE_CASE).containsMatchIn(fullBlock)) {
            add("Prompt belum memuat larangan progress bar.")
        }
    }

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                FieldLabel("Link untuk arena.ai")
                Text(
                    if (project.isLongVideo) {
                        "Satu link berisi link vo 1 + link vo 2 + master prompt"
                    } else {
                        "Satu link berisi link VO + master prompt"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
            }
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = StudioColors.Panel2,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Text(
                    if (linkFresh) "1 link" else "${fullBlock.wordCount()} kata",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = StudioColors.Muted
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        when {
            project.voLink.isBlank() || project.masterPrompt.isBlank() ||
                (project.isLongVideo && project.voLink2.isBlank()) -> {
                Text(
                    if (project.isLongVideo) {
                        "Link arena dibuat otomatis setelah link VO 1, link VO 2, dan master prompt tersedia."
                    } else {
                        "Link arena dibuat otomatis setelah link VO dan master prompt tersedia."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
            }
            linkBusy -> {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (project.isLongVideo) {
                        "Membuat link arena... blok VO 1 + VO 2 + master prompt di-upload."
                    } else {
                        "Membuat link arena... blok VO + master prompt di-upload."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
            }
            linkFresh -> {
                SelectionBlock(arenaSendText, height = 110.dp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LimeButton(
                        text = "Salin pesan",
                        onClick = { copy(arenaSendText) },
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryButton(
                        text = "Buka Arena + Salin",
                        onClick = {
                            clipboard.setText(AnnotatedString(arenaSendText))
                            viewModel.notify("Link + instruksi disalin. Paste di Chrome, lalu Send.")
                            openArenaInChrome(context, viewModel.settings.arenaUrl)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (project.isLongVideo) {
                        "Tempel pesan ini di arena.ai. Link vo 1, link vo 2, dan master prompt lengkap ada di dalam link."
                    } else {
                        "Tempel pesan ini di arena.ai. Link VO dan master prompt lengkap ada di dalam link."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
                TextButton(onClick = { copy(project.arenaLink) }) {
                    Text("Salin link saja")
                }
                if (linkError != null) {
                    Spacer(Modifier.height(8.dp))
                    WarningBox(listOf(linkError))
                }
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = { viewModel.ensureArenaLink(force = true) }) {
                    Text("Buat ulang link")
                }
                TextButton(onClick = { copy(fullBlock) }) {
                    Text("Cadangan: salin teks lengkap")
                }
            }
            linkError != null -> {
                WarningBox(listOf(linkError))
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = "Coba buat link lagi",
                    onClick = { viewModel.ensureArenaLink(force = true) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            else -> {
                Text(
                    "Menyiapkan link arena...",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
            }
        }
    }

    val deliveryMode = normalizeDeliveryMode(viewModel.settings.deliveryMode)
    val workerJob = viewModel.agyJobs.firstOrNull { it.id == project.agyJobId }
    if (deliveryMode == DELIVERY_MODE_AGY || deliveryMode == DELIVERY_MODE_OPENBOT ||
        project.agyJobId.isNotBlank()
    ) {
        Spacer(Modifier.height(12.dp))
        SectionCard {
            FieldLabel(
                if (deliveryMode == DELIVERY_MODE_OPENBOT) "Job OpenBot" else "Job agy"
            )
            Spacer(Modifier.height(6.dp))
            if (project.agyJobId.isNotBlank()) {
                Text(
                    "${project.agyJobId} · ${viewModel.workerStatusText(workerJob?.status.orEmpty())}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = when (workerJob?.status) {
                        "done", "uploaded" -> StudioColors.Lime
                        "failed", "cancelled" -> MaterialTheme.colorScheme.error
                        else -> StudioColors.Amber
                    }
                )
                val openBotDelivery = viewModel.openBotDeliveryFor(project.agyJobId)
                if (deliveryMode == DELIVERY_MODE_OPENBOT || openBotDelivery != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        openBotDeliveryStatusText(openBotDelivery),
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            openBotDelivery?.isAccepted == true -> StudioColors.Lime
                            openBotDelivery?.isConfigError == true ->
                                MaterialTheme.colorScheme.error
                            else -> StudioColors.Amber
                        }
                    )
                    if (openBotDelivery != null && !openBotDelivery.isAccepted &&
                        (workerJob == null || workerJob.status == "waiting")
                    ) {
                        TextButton(
                            onClick = { viewModel.retryOpenBotWebhook(project.agyJobId) },
                            enabled = !viewModel.openBotWebhookBusy
                        ) {
                            Text("Kirim ulang webhook")
                        }
                    }
                }
                workerJob?.resultLinks?.forEach { link ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        link,
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Cobalt,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
            } else {
                Text(
                    if (deliveryMode == DELIVERY_MODE_OPENBOT) {
                        "Belum disetor ke OpenBot. Job dibuat di PromptDrop, lalu webhook hanya membawa job_id."
                    } else {
                        "Belum disetor ke agy."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
                Spacer(Modifier.height(8.dp))
            }
            SecondaryButton(
                text = if (viewModel.agySubmitBusy) {
                    "Menitipkan job..."
                } else if (deliveryMode == DELIVERY_MODE_OPENBOT) {
                    "Setor ke OpenBot"
                } else {
                    "Setor ke agy"
                },
                onClick = { viewModel.submitProjectToAgy(project) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !viewModel.agySubmitBusy
            )
        }
    }

    Spacer(Modifier.height(12.dp))
    WarningBox(warnings)

    Spacer(Modifier.height(12.dp))
    SectionCard {
        if (project.isLongVideo) {
            LinkRow("Link VO 1", project.voLink) { text -> copy(text) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link VO 2", project.voLink2) { text -> copy(text) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link transkrip 1", project.transcriptLink) { text -> copy(text) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link transkrip 2", project.transcriptLink2) { text -> copy(text) }
        } else {
            LinkRow("Link VO", project.voLink) { text -> copy(text) }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link transkrip", project.transcriptLink) { text -> copy(text) }
        }
    }

    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(
            text = "Kembali",
            onClick = { viewModel.setStage(2) },
            modifier = Modifier.weight(1f)
        )
        PrimaryButton(
            text = "Lanjut ke Final",
            onClick = {
                viewModel.saveNow()
                viewModel.setStage(4)
            },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun StepFinal(
    viewModel: StudioViewModel,
    project: Project,
    onDelete: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    var manualLink by rememberSaveable(project.id) { mutableStateOf(project.videoLink) }
    val busy = viewModel.busy != null

    LaunchedEffect(project.videoLink) {
        if (project.videoLink.isNotBlank()) manualLink = project.videoLink
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) viewModel.uploadVideo(uri)
    }

    fun copyAll() {
        val text = buildList {
            if (project.isLongVideo) {
                if (project.voLink.isNotBlank()) add("link vo 1:" + project.voLink)
                if (project.voLink2.isNotBlank()) add("link vo 2:" + project.voLink2)
                if (project.transcriptLink.isNotBlank()) add("Link transkrip 1: " + project.transcriptLink)
                if (project.transcriptLink2.isNotBlank()) add("Link transkrip 2: " + project.transcriptLink2)
            } else {
                if (project.voLink.isNotBlank()) add("Link VO: " + project.voLink)
                if (project.transcriptLink.isNotBlank()) add("Link transkrip: " + project.transcriptLink)
            }
            if (project.videoLink.isNotBlank()) add("Link video final: " + project.videoLink)
        }.joinToString("\n")
        if (text.isBlank()) {
            viewModel.notify("Belum ada link untuk disalin.")
        } else {
            clipboard.setText(AnnotatedString(text))
            viewModel.notify("Semua link disalin.")
        }
    }

    SectionCard {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                FieldLabel("Video final")
                Text(
                    "Upload langsung dari HP ke PromptDrop (fallback GetShared)",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
            }
            if (project.videoLink.isNotBlank()) {
                Surface(shape = RoundedCornerShape(999.dp), color = StudioColors.Lime) {
                    Text(
                        "SELESAI",
                        color = StudioColors.Ink,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            text = "Pilih video & upload",
            onClick = { picker.launch(arrayOf("video/*")) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "File MP4/MOV dari arena di-upload apa adanya. Tidak ada batas 100 MB seperti versi web.",
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted
        )
        Spacer(Modifier.height(10.dp))
        LinkRow("Link video", project.videoLink) { text ->
            clipboard.setText(AnnotatedString(text))
            viewModel.notify("Disalin.")
        }
    }

    Spacer(Modifier.height(12.dp))
    SectionCard {
        FieldLabel("Atau tempel link video")
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = manualLink,
            onValueChange = { manualLink = it },
            modifier = Modifier.fillMaxWidth().scrollOnFocus(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    viewModel.setVideoLink(manualLink)
                    focusManager.clearFocus()
                }
            ),
            placeholder = { Text("https://getshared.com/d/...") }
        )
        Spacer(Modifier.height(8.dp))
        SecondaryButton(
            text = "Simpan link",
            onClick = { viewModel.setVideoLink(manualLink) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy
        )
    }

    Spacer(Modifier.height(12.dp))
    SectionCard {
        FieldLabel("Ringkasan link")
        Spacer(Modifier.height(6.dp))
        if (project.isLongVideo) {
            LinkRow("Link VO 1", project.voLink) { text ->
                clipboard.setText(AnnotatedString(text))
                viewModel.notify("Disalin.")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link VO 2", project.voLink2) { text ->
                clipboard.setText(AnnotatedString(text))
                viewModel.notify("Disalin.")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link transkrip 1", project.transcriptLink) { text ->
                clipboard.setText(AnnotatedString(text))
                viewModel.notify("Disalin.")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link transkrip 2", project.transcriptLink2) { text ->
                clipboard.setText(AnnotatedString(text))
                viewModel.notify("Disalin.")
            }
        } else {
            LinkRow("Link VO", project.voLink) { text ->
                clipboard.setText(AnnotatedString(text))
                viewModel.notify("Disalin.")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
            LinkRow("Link transkrip", project.transcriptLink) { text ->
                clipboard.setText(AnnotatedString(text))
                viewModel.notify("Disalin.")
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        LinkRow("Link video", project.videoLink) { text ->
            clipboard.setText(AnnotatedString(text))
            viewModel.notify("Disalin.")
        }
        Spacer(Modifier.height(10.dp))
        LimeButton(
            text = "Salin semua link",
            onClick = { copyAll() },
            modifier = Modifier.fillMaxWidth(),
            enabled = project.voLink.isNotBlank() || project.videoLink.isNotBlank()
        )
    }

    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(
            text = "Kembali",
            onClick = { viewModel.setStage(3) },
            modifier = Modifier.weight(1f)
        )
        SecondaryButton(
            text = "Hapus project",
            onClick = onDelete,
            modifier = Modifier.weight(1f),
            enabled = !busy
        )
    }
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

internal fun openArenaInChrome(context: Context, rawUrl: String) {
    var value = rawUrl.trim()
    if (value.isEmpty()) value = "https://arena.ai/chat"
    if (!value.startsWith("http://") && !value.startsWith("https://")) {
        value = "https://$value"
    }
    val uri = Uri.parse(value)
    val chrome = "com.android.chrome"
    val chromeInstalled = runCatching { context.packageManager.getPackageInfo(chrome, 0) }.isSuccess
    val customTabsIntent = CustomTabsIntent.Builder()
        .setShowTitle(true)
        .build()
    if (chromeInstalled) customTabsIntent.intent.setPackage(chrome)
    runCatching {
        customTabsIntent.launchUrl(context, uri)
    }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
