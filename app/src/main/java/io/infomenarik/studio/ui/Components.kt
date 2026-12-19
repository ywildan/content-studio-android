package io.infomenarik.studio.ui

import android.media.MediaPlayer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.infomenarik.studio.data.GEMINI_VOICES
import io.infomenarik.studio.util.formatTime
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val STAGE_LABELS = listOf("", "Naskah", "VO", "Arena", "Final")

fun stageLabel(stage: Int): String = STAGE_LABELS.getOrElse(stage) { "Naskah" }

fun formatDate(ms: Long): String =
    SimpleDateFormat("d MMM, HH:mm", Locale("id", "ID")).format(Date(ms))

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.scrollOnFocus(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused) {
        if (focused) {
            delay(150)
            requester.bringIntoView()
            delay(300)
            requester.bringIntoView()
        }
    }
    return this
        .bringIntoViewRequester(requester)
        .onFocusChanged { focused = it.isFocused }
}

@Composable
fun AppHeader(
    title: String,
    kicker: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Kembali")
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            if (kicker != null) {
                Text(
                    text = kicker.uppercase(Locale.US),
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp
                )
            }
            Text(
                text = title.ifBlank { "Tanpa judul" },
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
fun StatusDot(color: Color) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .background(color, CircleShape)
    )
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun FieldLabel(text: String) {
    Text(
        text = text.uppercase(Locale.US),
        style = MaterialTheme.typography.labelMedium,
        color = StudioColors.Muted,
        letterSpacing = 0.9.sp
    )
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(50.dp),
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        )
    ) {
        Text(text, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(50.dp),
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = StudioColors.Panel2,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Text(text, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun LimeButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(50.dp),
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    ) {
        Text(text, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun InfoBox(
    text: String,
    action: (@Composable () -> Unit)? = null
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer
            )
            if (action != null) action()
        }
    }
}

@Composable
fun WarningBox(items: List<String>) {
    if (items.isEmpty()) return
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                "Perlu dicek",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onErrorContainer,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(4.dp))
            items.forEach { item ->
                Text(
                    "•  $item",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

@Composable
fun LinkRow(label: String, url: String, onCopy: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label.uppercase(Locale.US), style = MaterialTheme.typography.labelSmall, color = StudioColors.Muted)
            Text(
                url.ifBlank { "-" },
                style = MaterialTheme.typography.bodyMedium,
                color = if (url.isBlank()) StudioColors.Muted else StudioColors.Cobalt,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = { if (url.isNotBlank()) onCopy(url) }, enabled = url.isNotBlank()) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = "Salin", modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun StageBadge(stage: Int) {
    val (container, content) = when (stage) {
        1 -> StudioColors.Panel2 to StudioColors.SoftWhite
        2 -> Color(0xFF17303F) to StudioColors.Cobalt
        3 -> Color(0xFF3A2C14) to StudioColors.Amber
        else -> StudioColors.LimeSoft to StudioColors.Lime
    }
    Surface(shape = RoundedCornerShape(999.dp), color = container) {
        Text(
            stageLabel(stage),
            color = content,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

/** Timeline pipeline horizontal: simpul lingkaran + garis penghubung antar tahap. */
@Composable
fun Stepper(stage: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        for (n in 1..4) {
            val active = n == stage
            val done = n < stage
            Column(
                modifier = Modifier
                    .width(52.dp)
                    .clickable { onSelect(n) },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(
                            color = when {
                                active -> StudioColors.Lime
                                done -> StudioColors.LimeSoft
                                else -> StudioColors.Panel2
                            },
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (done) {
                        Icon(
                            Icons.Rounded.Check,
                            contentDescription = null,
                            tint = StudioColors.Lime,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Text(
                            "$n",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (active) StudioColors.Ink else StudioColors.Muted
                        )
                    }
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    STAGE_LABELS[n],
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    color = when {
                        active -> StudioColors.SoftWhite
                        done -> StudioColors.Lime
                        else -> StudioColors.Muted
                    }
                )
            }
            if (n < 4) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 16.dp)
                        .height(2.dp)
                        .background(
                            if (done) StudioColors.Lime else StudioColors.Line,
                            RoundedCornerShape(999.dp)
                        )
                )
            }
        }
    }
}

@Composable
fun BusyBar(label: String) {
    Surface(color = StudioColors.Panel) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = StudioColors.Line
            )
            Spacer(Modifier.height(8.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = StudioColors.Muted)
        }
    }
}

@Composable
fun AudioPlayer(path: String, version: Long = 0L, modifier: Modifier = Modifier) {
    var player by remember(path, version) { mutableStateOf<MediaPlayer?>(null) }
    var ready by remember(path, version) { mutableStateOf(false) }
    var playing by remember(path, version) { mutableStateOf(false) }
    var position by remember(path, version) { mutableLongStateOf(0L) }
    var duration by remember(path, version) { mutableLongStateOf(0L) }

    DisposableEffect(path, version) {
        val mp = MediaPlayer()
        val ok = runCatching {
            mp.setDataSource(path)
            mp.prepare()
            duration = mp.duration.toLong().coerceAtLeast(0L)
            mp.setOnCompletionListener {
                playing = false
                position = 0L
                runCatching { mp.seekTo(0) }
            }
            player = mp
            ready = true
        }.isSuccess
        if (!ok) {
            ready = false
            player = null
            runCatching { mp.release() }
        }
        onDispose {
            playing = false
            runCatching { mp.release() }
        }
    }

    LaunchedEffect(playing, version) {
        while (playing) {
            position = runCatching { player?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
            delay(250)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = StudioColors.Canvas,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            if (!File(path).exists()) {
                Text("File VO tidak ditemukan.", style = MaterialTheme.typography.bodySmall, color = StudioColors.Muted)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            player?.let { mp ->
                                if (playing) {
                                    runCatching { mp.pause() }
                                    playing = false
                                } else {
                                    runCatching { mp.start() }.onSuccess { playing = true }
                                }
                            }
                        },
                        enabled = ready
                    ) {
                        Icon(
                            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playing) "Pause" else "Play",
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Text(
                        if (ready) "VO siap diputar" else "Menyiapkan audio...",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Muted
                    )
                }
                Slider(
                    value = position.coerceAtMost(duration).toFloat(),
                    onValueChange = { value ->
                        position = value.toLong()
                        runCatching { player?.seekTo(value.toInt()) }
                    },
                    valueRange = 0f..(duration.coerceAtLeast(1L)).toFloat(),
                    enabled = ready,
                    colors = SliderDefaults.colors(
                        thumbColor = StudioColors.Lime,
                        activeTrackColor = StudioColors.Lime,
                        inactiveTrackColor = StudioColors.Line
                    )
                )
                Row {
                    Text(formatTime(position), fontSize = 11.sp, color = StudioColors.Muted)
                    Spacer(Modifier.weight(1f))
                    Text(formatTime(duration), fontSize = 11.sp, color = StudioColors.Muted)
                }
            }
        }
    }
}

@Composable
fun VoiceDropdown(
    value: String,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Text(value.ifBlank { "Pilih voice" }, modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 380.dp)
        ) {
            GEMINI_VOICES.forEach { voice ->
                DropdownMenuItem(
                    text = { Text(voice) },
                    onClick = {
                        expanded = false
                        onSelect(voice)
                    }
                )
            }
        }
    }
}

@Composable
fun SelectionBlock(text: String, modifier: Modifier = Modifier, height: Dp = 310.dp) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = StudioColors.Canvas,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .verticalScroll(rememberScrollState())
                .padding(12.dp)
        ) {
            SelectionContainer {
                Text(
                    text = text,
                    color = StudioColors.SoftWhite,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }
}
