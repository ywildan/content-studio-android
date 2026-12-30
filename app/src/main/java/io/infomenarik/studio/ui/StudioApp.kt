package io.infomenarik.studio.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.infomenarik.studio.StudioViewModel
import io.infomenarik.studio.data.PendingApproval
import io.infomenarik.studio.data.Project
import io.infomenarik.studio.util.wordCount

@Composable
fun StudioApp(viewModel: StudioViewModel) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel.toast) {
        val message = viewModel.toast ?: return@LaunchedEffect
        viewModel.consumeToast()
        snackbarHostState.showSnackbar(message)
    }

    val inV2 = viewModel.settings.uiMode == "V2"
    BackHandler(enabled = viewModel.showSettings || (!inV2 && viewModel.current != null)) {
        viewModel.goBack()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.startAutoSync()
                Lifecycle.Event.ON_PAUSE -> viewModel.stopAutoSync()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.startAutoSync()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopAutoSync()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        when {
            viewModel.showSettings -> SettingsScreen(viewModel, contentModifier)
            viewModel.settings.uiMode == "V2" -> V2HomeScreen(viewModel, contentModifier)
            viewModel.current != null -> ProjectScreen(viewModel, contentModifier)
            else -> ProjectListScreen(viewModel, contentModifier)
        }
    }

    val approval = viewModel.currentApproval
    if (approval != null) {
        EntryApprovalDialog(
            approval = approval,
            queueCount = viewModel.pendingApprovals.size,
            duplicateWarning = viewModel.duplicateWarningFor(approval),
            retryBusy = viewModel.approvalRetryBusy,
            onReject = { viewModel.rejectApproval(approval) },
            onAccept = { viewModel.acceptApproval(approval) },
            onRetry = { viewModel.retryApprovalContent(approval) }
        )
    }
}

@Composable
private fun EntryApprovalDialog(
    approval: PendingApproval,
    queueCount: Int,
    duplicateWarning: String?,
    retryBusy: Boolean,
    onReject: () -> Unit,
    onAccept: () -> Unit,
    onRetry: () -> Unit
) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = StudioColors.Panel,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 720.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                FieldLabel("Entri baru PromptDrop")
                Spacer(Modifier.height(4.dp))
                Text(
                    approval.title.ifBlank { "Tanpa judul" },
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Belum di-generate. Terima untuk mulai membuat VO, atau tolak entry ini.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
                if (queueCount > 1) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Antrean persetujuan: $queueCount entri. Popup berikutnya muncul sesudah keputusan ini.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Amber,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.height(14.dp))
                ApprovalInfoRow("ID entry", approval.entryId)
                ApprovalInfoRow(
                    "Format",
                    if (approval.isLongVideo) "Video panjang · 2 batch VO" else "Shorts · 1 VO"
                )
                if (approval.source.isNotBlank()) {
                    ApprovalInfoRow("Source", approval.source)
                }
                val enteredAt = approval.createdAt.ifBlank { approval.updatedAt }
                if (enteredAt.isNotBlank()) {
                    ApprovalInfoRow("Masuk", enteredAt.replace('T', ' ').removeSuffix("Z") + " UTC")
                }
                ApprovalInfoRow(
                    "Narator",
                    buildString {
                        append("${approval.narator.wordCount()} kata · ${approval.narator.length} karakter")
                        if (approval.isLongVideo) {
                            append(" + batch 2 ${approval.naratorBatch2.wordCount()} kata")
                        }
                    }
                )
                ApprovalInfoRow(
                    "Master prompt",
                    "${approval.master.length} karakter · ${approval.master.lineSequence().count()} baris"
                )

                if (duplicateWarning != null) {
                    Spacer(Modifier.height(12.dp))
                    WarningBox(listOf(duplicateWarning))
                }
                if (approval.error.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    WarningBox(listOf(approval.error))
                }

                val naratorPreview = approval.narator.replace(Regex("\\s+"), " ").trim()
                if (naratorPreview.isNotBlank()) {
                    Spacer(Modifier.height(14.dp))
                    FieldLabel("Awal narator")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        naratorPreview.take(280) + if (naratorPreview.length > 280) "…" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Muted,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val masterPreview = approval.master.replace(Regex("\\s+"), " ").trim()
                if (masterPreview.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    FieldLabel("Awal master prompt")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        masterPreview.take(240) + if (masterPreview.length > 240) "…" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Muted,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (approval.error.isNotBlank()) {
                    Spacer(Modifier.height(14.dp))
                    SecondaryButton(
                        text = if (retryBusy) "Mengambil lagi..." else "Coba ambil lagi",
                        onClick = onRetry,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !retryBusy
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(
                        text = "Tolak",
                        onClick = onReject,
                        modifier = Modifier.weight(1f),
                        enabled = !retryBusy
                    )
                    PrimaryButton(
                        text = "Terima / Generate",
                        onClick = onAccept,
                        modifier = Modifier.weight(1.35f),
                        enabled = approval.canGenerate && !retryBusy
                    )
                }
            }
        }
    }
}

@Composable
private fun ApprovalInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted,
            modifier = Modifier.width(112.dp)
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ProjectListScreen(viewModel: StudioViewModel, modifier: Modifier) {
    var showNewDialog by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }

    Column(modifier = modifier.padding(horizontal = 16.dp)) {
        AppHeader(
            title = "Project",
            kicker = "Meja Produksi",
            actions = {
                IconButton(onClick = { showNewDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = "Project baru")
                }
                IconButton(onClick = { viewModel.openSettings() }) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Pengaturan")
                }
            }
        )

        if (viewModel.settings.apiKey.isBlank()) {
            InfoBox(
                text = "API key 9Router belum diisi. VO tidak bisa dibuat sebelum key diisi.",
                action = {
                    TextButton(onClick = { viewModel.openSettings() }) {
                        Text("Isi sekarang", color = MaterialTheme.colorScheme.onTertiaryContainer)
                    }
                }
            )
            Spacer(Modifier.height(12.dp))
        }

        Text(
            "${viewModel.projects.size} project · ${if (viewModel.settings.apiKey.isBlank()) "API key belum ada" else "siap produksi"}",
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted
        )
        if (viewModel.settings.autoPromptDrop) {
            Spacer(Modifier.height(4.dp))
            Text(
                viewModel.autoNotice ?: "Auto PromptDrop aktif · menunggu entri baru...",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }
        Spacer(Modifier.height(10.dp))

        if (viewModel.projects.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = StudioColors.Panel,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Belum ada project",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Mulai dari judul, lalu tempel narasi dan master prompt dari ChatGPT.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Muted
                    )
                    Spacer(Modifier.height(16.dp))
                    PrimaryButton("Buat project pertama", { showNewDialog = true })
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)
            ) {
                items(viewModel.projects, key = { it.id }) { project ->
                    ProjectCard(project) { viewModel.openProject(project.id) }
                }
            }
        }
    }

    if (showNewDialog) {
        AlertDialog(
            onDismissRequest = { showNewDialog = false },
            title = { Text("Project baru") },
            text = {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = { Text("Judul video") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.newProject(newTitle)
                        newTitle = ""
                        showNewDialog = false
                    },
                    enabled = newTitle.isNotBlank()
                ) {
                    Text("Buat")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewDialog = false }) { Text("Batal") }
            },
            containerColor = StudioColors.Panel
        )
    }
}

@Composable
private fun ProjectCard(project: Project, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = StudioColors.Panel,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    project.title.ifBlank { "Tanpa judul" },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(10.dp))
                StageBadge(project.stage)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatDate(project.updatedAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
                Spacer(Modifier.width(10.dp))
                if (project.voLink.isNotBlank()) MiniChip("VO")
                if (project.transcriptLink.isNotBlank()) MiniChip("Transkrip")
                if (project.videoLink.isNotBlank()) MiniChip("Video")
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (n in 1..4) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .background(
                                if (n <= project.stage) StudioColors.Lime else StudioColors.Line,
                                RoundedCornerShape(999.dp)
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniChip(text: String) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = StudioColors.Panel2
    ) {
        Text(
            text,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = if (text == "VO" || text == "Video") StudioColors.Lime else StudioColors.Muted,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
    Spacer(Modifier.width(6.dp))
}
