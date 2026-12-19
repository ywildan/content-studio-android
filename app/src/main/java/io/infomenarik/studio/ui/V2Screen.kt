package io.infomenarik.studio.ui

import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.infomenarik.studio.StudioViewModel
import io.infomenarik.studio.data.AutoFlowState
import io.infomenarik.studio.data.VmPhase
import io.infomenarik.studio.util.buildLinkMessage
import kotlinx.coroutines.delay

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
                StatusDot(
                    when (vmState.phase) {
                        VmPhase.READY -> StudioColors.Lime
                        VmPhase.ERROR, VmPhase.PAUSED -> MaterialTheme.colorScheme.error
                        VmPhase.STOPPED -> StudioColors.Muted
                        else -> StudioColors.Amber
                    }
                )
                Spacer(Modifier.size(10.dp))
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
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vmState.phase == VmPhase.READY) {
                    PrimaryButton(
                        text = "Matikan mesin",
                        onClick = { showStopDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    PrimaryButton(
                        text = "Hidupkan mesin",
                        onClick = { viewModel.powerOnVm() },
                        modifier = Modifier.weight(1f),
                        enabled = !transitional
                    )
                }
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
    val steps = listOf(
        "Menyiapkan mesin & 9Router",
        "Membuat VO (Gemini TTS)",
        "Upload VO + transkrip",
        "Membuat link arena"
    )
    var visible by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var pendingCloseAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(Unit) { visible = true }
    LaunchedEffect(closing) {
        if (closing) {
            delay(180)
            pendingCloseAction?.invoke()
        }
    }
    fun requestClose(action: () -> Unit = onDismiss) {
        if (!closing) {
            pendingCloseAction = action
            closing = true
            visible = false
        }
    }
    Dialog(onDismissRequest = { if (!flow.running) requestClose() }) {
        val dialogView = LocalView.current
        SideEffect {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            window?.let {
                it.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                it.setDimAmount(0.5f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    it.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    it.attributes = it.attributes.apply { blurBehindRadius = 28 }
                }
            }
        }
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(260)),
            exit = fadeOut(tween(160)) + scaleOut(targetScale = 0.97f, animationSpec = tween(160))
        ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = StudioColors.Panel,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                StaggerReveal(visible, 0) {
                    Column {
                        FieldLabel("Auto dari neuraly")
                        Spacer(Modifier.height(4.dp))
                        Text(
                            flow.title.ifBlank { "Project baru" },
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                steps.forEachIndexed { index, label ->
                    val number = index + 1
                    val done = number < flow.step || (!flow.running && flow.error == null)
                    val active = flow.running && flow.step == number
                    val failed = !flow.running && flow.error != null && flow.step == number
                    StaggerReveal(visible, index + 1) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .background(
                                    color = when {
                                        done -> StudioColors.LimeSoft
                                        active -> StudioColors.Lime
                                        failed -> MaterialTheme.colorScheme.errorContainer
                                        else -> StudioColors.Panel2
                                    },
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                done -> Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = StudioColors.Lime,
                                    modifier = Modifier.size(16.dp)
                                )
                                active -> CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = StudioColors.Ink
                                )
                                else -> Text(
                                    "$number",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (failed) MaterialTheme.colorScheme.error else StudioColors.Muted
                                )
                            }
                        }
                        Spacer(Modifier.size(10.dp))
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = when {
                                failed -> MaterialTheme.colorScheme.error
                                done || active -> StudioColors.SoftWhite
                                else -> StudioColors.Muted
                            },
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            when {
                                done -> "Selesai"
                                active -> "Berjalan"
                                failed -> "Gagal"
                                else -> "Menunggu"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                done -> StudioColors.Lime
                                active -> StudioColors.Amber
                                failed -> MaterialTheme.colorScheme.error
                                else -> StudioColors.Muted
                            }
                        )
                    }
                    }
                }
                Spacer(Modifier.height(14.dp))
                StaggerReveal(visible, 5) {
                Column {
                when {
                    flow.running -> {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = StudioColors.Lime,
                            trackColor = StudioColors.Line
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            flow.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioColors.Muted
                        )
                    }
                    flow.error != null -> {
                        WarningBox(listOf(flow.error))
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton("Tutup", { requestClose() }, Modifier.weight(1f))
                            SecondaryButton(
                                "Buka Pengaturan",
                                {
                                    requestClose {
                                        onDismiss()
                                        viewModel.openSettings()
                                    }
                                },
                                Modifier.weight(1f)
                            )
                        }
                    }
                    else -> {
                        Text(
                            "Selesai — link arena siap dikirim.",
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
                        flow.telegramStatus?.let { status ->
                            val failed = status.startsWith("Gagal")
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "Telegram · $status",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (failed) MaterialTheme.colorScheme.error else StudioColors.Muted
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        SecondaryButton(
                            "Tutup",
                            { requestClose() },
                            Modifier.fillMaxWidth()
                        )
                    }
                }
                }
                }
            }
        }
        }
    }
}

@Composable
private fun StaggerReveal(visible: Boolean, order: Int, content: @Composable () -> Unit) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (visible) 260 else 140,
            delayMillis = if (visible) 70 + order * 80 else 0
        ),
        label = "staggerReveal"
    )
    Box(
        modifier = Modifier.graphicsLayer {
            alpha = progress
            translationY = (1f - progress) * 28f
        }
    ) { content() }
}
