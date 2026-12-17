package io.infomenarik.studio.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.infomenarik.studio.StudioViewModel
import io.infomenarik.studio.data.AutoFlowState
import io.infomenarik.studio.data.VmPhase
import io.infomenarik.studio.util.buildLinkMessage

@Composable
fun V2HomeScreen(viewModel: StudioViewModel, modifier: Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val settings = viewModel.settings
    val vmState = viewModel.vmState
    val keepaliveNotice = viewModel.keepaliveNotice

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.startVmMonitor()
                Lifecycle.Event.ON_PAUSE -> viewModel.stopVmMonitor()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.startVmMonitor()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopVmMonitor()
        }
    }

    var showStopDialog by remember { mutableStateOf(false) }
    val autoReady = settings.autoPromptDrop && settings.promptDropSyncKey.isNotBlank()
    val transitional = vmState.phase == VmPhase.CHECKING || vmState.phase == VmPhase.STARTING ||
        vmState.phase == VmPhase.WAITING_ROUTER || vmState.phase == VmPhase.STOPPING

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        AppHeader(
            title = "Content Studio",
            kicker = "Mode V2 · Simpel",
            actions = {
                IconButton(onClick = { viewModel.openSettings() }) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Pengaturan")
                }
            }
        )

        SectionCard {
            FieldLabel("Status mesin")
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        when (vmState.phase) {
                            VmPhase.READY -> "Mesin aktif · 9Router siap"
                            VmPhase.IDLE -> "Mengecek status mesin..."
                            VmPhase.CHECKING -> "Mengecek mesin..."
                            VmPhase.STARTING -> "Menyalakan mesin..."
                            VmPhase.WAITING_ROUTER -> "Menunggu 9Router..."
                            VmPhase.STOPPING -> "Mematikan mesin..."
                            VmPhase.STOPPED -> "Mesin mati"
                            VmPhase.PAUSED -> "Mesin dijeda (pause)"
                            VmPhase.ERROR -> "Gagal disiapkan"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = when (vmState.phase) {
                            VmPhase.READY -> StudioColors.Lime
                            VmPhase.ERROR, VmPhase.PAUSED -> MaterialTheme.colorScheme.error
                            VmPhase.STOPPED -> StudioColors.Muted
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                    if (transitional || vmState.phase == VmPhase.PAUSED || vmState.phase == VmPhase.STOPPED || vmState.phase == VmPhase.ERROR) {
                        if (vmState.detail.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                vmState.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioColors.Muted
                            )
                        }
                    }
                }
                if (transitional) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else if (vmState.phase == VmPhase.READY) {
                    Surface(shape = RoundedCornerShape(2.dp), color = StudioColors.Lime) {
                        Text(
                            "SIAP",
                            color = StudioColors.Ink,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    text = "Hidupkan mesin",
                    onClick = { viewModel.powerOnVm() },
                    modifier = Modifier.weight(1f),
                    enabled = !transitional && vmState.phase != VmPhase.READY
                )
                SecondaryButton(
                    text = "Jalankan anti-idle",
                    onClick = { viewModel.runKeepalive() },
                    modifier = Modifier.weight(1f),
                    enabled = vmState.phase != VmPhase.STOPPING
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Skrip anti-idle mengirim request tiap 60 detik dan berhenti sendiri setelah 30 menit. Setelah itu mesin boleh mati sendiri.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
            if (!keepaliveNotice.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    keepaliveNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
            }
            if (vmState.phase == VmPhase.READY) {
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = { showStopDialog = true }) {
                    Text("Matikan mesin VM", color = MaterialTheme.colorScheme.error)
                }
            }
            if (vmState.phase == VmPhase.ERROR) {
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = "Buka Pengaturan",
                    onClick = { viewModel.openSettings() },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("Status auto neuraly")
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    !settings.autoPromptDrop -> "Auto PromptDrop nonaktif."
                    settings.promptDropSyncKey.isBlank() -> "Kunci sinkron APK belum diisi."
                    viewModel.autoFlow?.running == true -> viewModel.autoNotice ?: "Memproses kiriman neuraly..."
                    else -> viewModel.autoNotice ?: "Menunggu kiriman dari neuraly..."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (autoReady) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
            )
            if (!autoReady) {
                Spacer(Modifier.height(8.dp))
                WarningBox(listOf("Aktifkan PromptDrop Auto dan isi kunci sinkron APK di Pengaturan supaya kiriman dari neuraly diproses otomatis."))
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = "Buka Pengaturan",
                    onClick = { viewModel.openSettings() },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Biarkan aplikasi terbuka di layar ini. Entri baru dari neuraly akan memunculkan popup progres sampai link arena siap.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        val latest = viewModel.projects.firstOrNull { it.arenaLink.isNotBlank() }
        if (latest != null) {
            val sendText = buildLinkMessage(latest.arenaLink, settings.linkSuffix)
            SectionCard {
                FieldLabel("Hasil terakhir")
                Spacer(Modifier.height(4.dp))
                Text(
                    latest.title.ifBlank { "Tanpa judul" },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                SelectionBlock(sendText, height = 110.dp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LimeButton(
                        text = "Salin link",
                        onClick = {
                            clipboard.setText(AnnotatedString(sendText))
                            viewModel.notify("Link + instruksi disalin.")
                        },
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryButton(
                        text = "Buka arena.ai",
                        onClick = {
                            clipboard.setText(AnnotatedString(sendText))
                            viewModel.notify("Link + instruksi disalin.")
                            openArenaInChrome(context, settings.arenaUrl)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        } else {
            InfoBox("Belum ada hasil. Kirim judul dari ChatGPT/neuraly dan tunggu popup progres muncul.")
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showStopDialog) {
        AlertDialog(
            onDismissRequest = { showStopDialog = false },
            title = { Text("Matikan mesin VM?") },
            text = { Text("Mesin VM akan dihentikan. Kamu bisa menyalakannya lagi dari tombol Hidupkan mesin.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showStopDialog = false
                        viewModel.stopVm()
                    }
                ) {
                    Text("Matikan", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showStopDialog = false }) { Text("Batal") }
            },
            containerColor = StudioColors.Panel
        )
    }

    val flow = viewModel.autoFlow
    if (flow != null) {
        AutoProgressDialog(
            flow = flow,
            viewModel = viewModel,
            arenaUrl = settings.arenaUrl,
            linkSuffix = settings.linkSuffix,
            onDismiss = { viewModel.dismissAutoFlow() }
        )
    }
}

@Composable
private fun AutoProgressDialog(
    flow: AutoFlowState,
    viewModel: StudioViewModel,
    arenaUrl: String,
    linkSuffix: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val sendText = buildLinkMessage(flow.arenaLink, linkSuffix)
    val commands = listOf(
        "vm up --wait-router",
        "tts synth --out vo.wav",
        "promptdrop upload vo + transkrip",
        "promptdrop make-arena-link"
    )
    val outputs = listOf(
        "Menyiapkan VM & 9Router",
        "Membuat VO (Gemini TTS)",
        "Upload VO + transkrip ke PromptDrop",
        "Membuat link arena"
    )
    Dialog(onDismissRequest = { if (!flow.running) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(2.dp),
            color = StudioColors.Panel,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                FieldLabel("Auto dari neuraly")
                Spacer(Modifier.height(4.dp))
                Text(
                    flow.title.ifBlank { "Project baru" },
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "neuraly@content-studio:~$ ./auto-run --from neuraly",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Lime,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                commands.forEachIndexed { index, command ->
                    val number = index + 1
                    val done = number < flow.step || (!flow.running && flow.error == null)
                    val active = flow.running && flow.step == number
                    val failed = !flow.running && flow.error != null && flow.step == number
                    val tag = when {
                        done -> "ok "
                        active -> "run"
                        failed -> "err"
                        else -> "   "
                    }
                    Text(
                        "[$tag] $ $command",
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            active -> StudioColors.Lime
                            failed -> MaterialTheme.colorScheme.error
                            done -> StudioColors.SoftWhite
                            else -> StudioColors.Muted
                        },
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                    )
                    if (done || active || failed) {
                        val arrow = when {
                            done -> "ok"
                            active -> "..."
                            else -> "gagal"
                        }
                        Text(
                            "       -> ${outputs[index]} [$arrow]",
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                failed -> MaterialTheme.colorScheme.error
                                active -> StudioColors.Lime
                                else -> StudioColors.Muted
                            }
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                when {
                    flow.running -> {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = StudioColors.Lime
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "> ${flow.label}_",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioColors.Lime
                        )
                    }
                    flow.error != null -> {
                        WarningBox(listOf(flow.error))
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton("Tutup", onDismiss, Modifier.weight(1f))
                            SecondaryButton(
                                "Buka Pengaturan",
                                {
                                    onDismiss()
                                    viewModel.openSettings()
                                },
                                Modifier.weight(1f)
                            )
                        }
                    }
                    else -> {
                        Text(
                            "> selesai: link arena siap dikirim.",
                            color = StudioColors.Lime,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        SelectionBlock(sendText, height = 110.dp)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LimeButton(
                                text = "Salin link",
                                onClick = {
                                    clipboard.setText(AnnotatedString(sendText))
                                    viewModel.notify("Link + teks disalin.")
                                },
                                modifier = Modifier.weight(1f)
                            )
                            PrimaryButton(
                                text = "Buka arena.ai",
                                onClick = {
                                    clipboard.setText(AnnotatedString(sendText))
                                    viewModel.notify("Link + teks disalin.")
                                    openArenaInChrome(context, arenaUrl)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        flow.telegramStatus?.let { status ->
                            val sending = status.startsWith("Mengirim")
                            val failed = status.startsWith("Gagal")
                            val tag = when {
                                sending -> "run"
                                failed -> "err"
                                else -> "ok "
                            }
                            val color = when {
                                failed -> MaterialTheme.colorScheme.error
                                sending -> StudioColors.Lime
                                else -> StudioColors.SoftWhite
                            }
                            Text(
                                "[$tag] $ telegram send --link",
                                style = MaterialTheme.typography.bodySmall,
                                color = color,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "       -> $status",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (failed) MaterialTheme.colorScheme.error else StudioColors.Muted
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                        SecondaryButton(
                            "Tutup",
                            onDismiss,
                            Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
