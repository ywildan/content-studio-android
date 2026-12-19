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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.infomenarik.studio.StudioViewModel
import io.infomenarik.studio.data.Project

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
