package io.infomenarik.studio.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.infomenarik.studio.StudioViewModel
import io.infomenarik.studio.data.AppSettings
import io.infomenarik.studio.data.DELIVERY_MODE_AGY
import io.infomenarik.studio.data.DELIVERY_MODE_ARENA
import io.infomenarik.studio.data.DELIVERY_MODE_OPENBOT
import io.infomenarik.studio.data.normalizeDeliveryMode
import io.infomenarik.studio.data.openBotWebhookConfigError
import io.infomenarik.studio.data.TTS_MODELS
import io.infomenarik.studio.net.Http
import io.infomenarik.studio.util.DEFAULT_LINK_SUFFIX
import io.infomenarik.studio.util.formatBytes

@Composable
fun SettingsScreen(viewModel: StudioViewModel, modifier: Modifier) {
    val context = LocalContext.current
    val initial = viewModel.settings

    var routerBase by remember { mutableStateOf(initial.routerBase) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var ttsModel by remember { mutableStateOf(initial.ttsModel) }
    var voice by remember { mutableStateOf(initial.voice) }
    var email by remember { mutableStateOf(initial.email) }
    var language by remember { mutableStateOf(initial.language) }
    var arenaUrl by remember { mutableStateOf(initial.arenaUrl) }
    var showKey by remember { mutableStateOf(false) }
    var promptDropBase by remember { mutableStateOf(initial.promptDropBase) }
    var promptDropSyncKey by remember { mutableStateOf(initial.promptDropSyncKey) }
    var autoPromptDrop by remember { mutableStateOf(initial.autoPromptDrop) }
    var showPromptDropKey by remember { mutableStateOf(false) }
    var uiMode by remember { mutableStateOf(initial.uiMode) }
    var telegramBotToken by remember { mutableStateOf(initial.telegramBotToken) }
    var telegramChatId by remember { mutableStateOf(initial.telegramChatId) }
    var showTelegramToken by remember { mutableStateOf(false) }
    var linkSuffix by remember { mutableStateOf(initial.linkSuffix) }
    var autoCleanAudio by remember { mutableStateOf(initial.autoCleanAudio) }
    var deliveryMode by remember { mutableStateOf(normalizeDeliveryMode(initial.deliveryMode)) }
    var openBotWebhookUrl by remember { mutableStateOf(initial.openBotWebhookUrl) }
    var openBotWebhookSecret by remember { mutableStateOf(initial.openBotWebhookSecret) }

    fun draft() = AppSettings(
        routerBase = routerBase,
        apiKey = apiKey,
        ttsModel = ttsModel.ifBlank { "gemini/gemini-3.1-flash-tts-preview" },
        voice = voice,
        email = email.ifBlank { "ywildan@proton.me" },
        language = language.ifBlank { "Indonesian" },
        arenaUrl = arenaUrl.ifBlank { "https://arena.ai/chat" },
        arenaMode = initial.arenaMode,
        arenaModel = initial.arenaModel,
        instaboxApiKey = initial.instaboxApiKey,
        instaboxMachineId = initial.instaboxMachineId,
        promptDropBase = promptDropBase.ifBlank { "https://prompt.neuraly.web.id" },
        promptDropSyncKey = promptDropSyncKey.trim(),
        autoPromptDrop = autoPromptDrop,
        uiMode = uiMode,
        telegramBotToken = telegramBotToken.trim(),
        telegramChatId = telegramChatId.trim(),
        linkSuffix = linkSuffix.trim(),
        autoCleanAudio = autoCleanAudio,
        deliveryMode = deliveryMode,
        openBotWebhookUrl = openBotWebhookUrl.trim(),
        openBotWebhookSecret = openBotWebhookSecret.trim()
    )

    val latestDraft = rememberUpdatedState(draft())
    DisposableEffect(Unit) {
        viewModel.refreshStorageInfo()
        onDispose { viewModel.saveSettingsSilently(latestDraft.value) }
    }

    Column(
        modifier = modifier
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        AppHeader(
            title = "Pengaturan",
            kicker = "9Router + GetShared",
            onBack = { viewModel.closeSettings() }
        )

        SectionCard {
            FieldLabel("API key 9Router")
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it.trim() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                placeholder = { Text("Tempel API key dari dashboard 9Router") },
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showKey) "Sembunyikan" else "Tampilkan"
                        )
                    }
                }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Ambil dari dashboard 9Router menu API Keys. Ini key akses 9Router, bukan key provider TokenHarbor. Disimpan lokal di HP dan tidak dikirim ke mana pun selain 9Router.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
            if (apiKey.startsWith("AIza")) {
                Spacer(Modifier.height(10.dp))
                WarningBox(listOf("Ini terlihat key Google (AIza...). Yang dibutuhkan key akses 9Router, bukan key Google."))
            }
            if (apiKey.startsWith("thk_")) {
                Spacer(Modifier.height(10.dp))
                WarningBox(listOf("Ini key provider TokenHarbor. Yang dibutuhkan key akses 9Router dari menu API Keys."))
            }
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("URL 9Router")
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = routerBase,
                onValueChange = { routerBase = it.trim() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                placeholder = { Text("https://router.neuraly.web.id") }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "9Router selalu online di Altare. Pakai URL tanpa /v1.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
            Spacer(Modifier.height(6.dp))
            Row {
                SecondaryButton(
                    text = "Tes koneksi",
                    onClick = { viewModel.testRouter(routerBase, apiKey) },
                    modifier = Modifier.weight(1f),
                    enabled = !viewModel.testing
                )
                Spacer(Modifier.size(8.dp))
                SecondaryButton(
                    text = "Buka dashboard",
                    onClick = {
                        val base = Http.normalizeBase(routerBase)
                        if (base.isNotBlank()) {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(base + "/dashboard")))
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = routerBase.isNotBlank()
                )
            }
            if (viewModel.testing) {
                Spacer(Modifier.height(10.dp))
                Row {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(8.dp))
                    Text("Menguji koneksi...", style = MaterialTheme.typography.bodySmall, color = StudioColors.Muted)
                }
            }
            viewModel.testResult?.let { result ->
                Spacer(Modifier.height(10.dp))
                Text(result, style = MaterialTheme.typography.bodySmall, color = StudioColors.Muted)
            }
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = "Tes TTS (teks pendek)",
                onClick = {
                    viewModel.testTts(
                        baseUrl = Http.normalizeBase(routerBase),
                        apiKey = apiKey,
                        model = ttsModel,
                        voice = voice,
                        language = language
                    )
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = apiKey.isNotBlank() && !viewModel.testingTts
            )
            if (viewModel.testingTts) {
                Spacer(Modifier.height(10.dp))
                Row {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(8.dp))
                    Text("Menguji TTS...", style = MaterialTheme.typography.bodySmall, color = StudioColors.Muted)
                }
            }
            viewModel.ttsTestResult?.let { result ->
                Spacer(Modifier.height(10.dp))
                Text(result, style = MaterialTheme.typography.bodySmall, color = StudioColors.Muted)
            }
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("Gemini TTS")
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = ttsModel,
                onValueChange = { ttsModel = it.trim() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                label = { Text("Model TTS") },
                placeholder = { Text("gemini/gemini-3.1-flash-tts-preview") }
            )
            Spacer(Modifier.height(4.dp))
            Text(
                TTS_MODELS.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
            Spacer(Modifier.height(12.dp))
            FieldLabel("Voice default")
            Spacer(Modifier.height(6.dp))
            VoiceDropdown(value = voice, enabled = true) { voice = it }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = language,
                onValueChange = { language = it },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                label = { Text("Bahasa") }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Voice ditempel otomatis ke model (contoh: gemini/…-tts-preview/Kore).",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("Mode Tampilan")
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                if (uiMode == "V1") {
                    PrimaryButton("V1 · Lengkap", { uiMode = "V1" }, Modifier.weight(1f))
                } else {
                    SecondaryButton("V1 · Lengkap", { uiMode = "V1" }, Modifier.weight(1f))
                }
                if (uiMode == "V2") {
                    PrimaryButton("V2 · Simpel", { uiMode = "V2" }, Modifier.weight(1f))
                } else {
                    SecondaryButton("V2 · Simpel", { uiMode = "V2" }, Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "V1 = tampilan lengkap 4 tahap seperti sekarang. V2 = tampilan simpel; saat entri baru masuk, muncul popup Terima/Tolak dulu. Sesudah diterima, popup progres berjalan sampai link arena siap dengan tombol Salin link + Buka arena.ai.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("Mode Pengiriman Video")
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                if (deliveryMode == DELIVERY_MODE_ARENA) {
                    PrimaryButton("Mode 1 · Arena", { deliveryMode = DELIVERY_MODE_ARENA }, Modifier.weight(1f))
                } else {
                    SecondaryButton("Mode 1 · Arena", { deliveryMode = DELIVERY_MODE_ARENA }, Modifier.weight(1f))
                }
                if (deliveryMode == DELIVERY_MODE_AGY) {
                    PrimaryButton("Mode 2 · Agy", { deliveryMode = DELIVERY_MODE_AGY }, Modifier.weight(1f))
                } else {
                    SecondaryButton("Mode 2 · Agy", { deliveryMode = DELIVERY_MODE_AGY }, Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(8.dp))
            if (deliveryMode == DELIVERY_MODE_OPENBOT) {
                PrimaryButton(
                    "Mode 3 · OpenBot",
                    { deliveryMode = DELIVERY_MODE_OPENBOT },
                    Modifier.fillMaxWidth()
                )
            } else {
                SecondaryButton(
                    "Mode 3 · OpenBot",
                    { deliveryMode = DELIVERY_MODE_OPENBOT },
                    Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Mode 1: link arena siap dikirim ke arena.ai. Mode 2: link arena tetap dibuat, job juga dititipkan ke antrean agy. Mode 3: link arena tetap dibuat, job dititipkan ke PromptDrop lalu APK memanggil webhook routine OpenBot dengan job_id saja; OpenBot claim job lewat MCP. Tombol Buka arena.ai tetap ada di semua mode.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )

            if (deliveryMode == DELIVERY_MODE_OPENBOT) {
                Spacer(Modifier.height(14.dp))
                FieldLabel("Webhook routine OpenBot")
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = openBotWebhookUrl,
                    onValueChange = { openBotWebhookUrl = it.trim() },
                    modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                    singleLine = true,
                    label = { Text("URL webhook OpenBot") },
                    placeholder = { Text("https://hooks.openbot.run/...") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = openBotWebhookSecret,
                    onValueChange = { openBotWebhookSecret = it.trim() },
                    modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                    singleLine = true,
                    label = { Text("Secret webhook OpenBot") },
                    placeholder = { Text("whsec_...") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Salin URL + secret langsung dari routine OpenBot ke sini. Secret hanya tersimpan lokal di HP dan dipakai menandatangani webhook; jangan kirim lewat chat/screenshot. Event type routine: content-studio.job.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioColors.Muted
                )
                val openBotConfigError = openBotWebhookConfigError(
                    openBotWebhookUrl,
                    openBotWebhookSecret
                )
                if (openBotConfigError != null) {
                    Spacer(Modifier.height(8.dp))
                    WarningBox(listOf(openBotConfigError))
                }
                Spacer(Modifier.height(10.dp))
                SecondaryButton(
                    text = if (viewModel.testingOpenBot) "Mengirim tes..." else "Tes webhook",
                    onClick = {
                        viewModel.saveSettingsSilently(draft())
                        viewModel.testOpenBotWebhook(openBotWebhookUrl, openBotWebhookSecret)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !viewModel.testingOpenBot
                )
                viewModel.openBotTestResult?.let { result ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        result,
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Muted
                    )
                }
                if (viewModel.openBotDeliveries.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Webhook job tersimpan: ${viewModel.openBotDeliveries.size}. " +
                            "Pending ${viewModel.openBotDeliveries.count { it.isPending }}, " +
                            "gagal konfigurasi ${viewModel.openBotDeliveries.count { it.isConfigError }}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Muted
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("PromptDrop Auto (neuraly)")
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Aktifkan auto project", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Shorts: master prompt + narator jadi satu VO. Video panjang: master prompt + narator batch 1/2 dibuatkan VO 1, jeda 2 menit, lalu VO 2; semua VO + transkrip diunggah ke PromptDrop.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Muted
                    )
                }
                Spacer(Modifier.size(10.dp))
                Switch(checked = autoPromptDrop, onCheckedChange = { autoPromptDrop = it })
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = promptDropBase,
                onValueChange = { promptDropBase = it.trim() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                label = { Text("URL PromptDrop") },
                placeholder = { Text("https://prompt.neuraly.web.id") }
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = promptDropSyncKey,
                onValueChange = { promptDropSyncKey = it.trim() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                label = { Text("Kunci sinkron APK") },
                placeholder = { Text("Salin dari halaman kontrol PromptDrop") },
                visualTransformation = if (showPromptDropKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPromptDropKey = !showPromptDropKey }) {
                        Icon(
                            if (showPromptDropKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showPromptDropKey) "Sembunyikan" else "Tampilkan"
                        )
                    }
                }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Buka https://prompt.neuraly.web.id/ dengan kunci admin, salin \"Kunci sinkron APK\". Auto aktif hanya saat aplikasi terbuka. Entri lama saat Auto pertama diaktifkan tidak diproses; entri yang dibuat setelahnya yang diproses.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
            if (autoPromptDrop && promptDropSyncKey.isBlank()) {
                Spacer(Modifier.height(8.dp))
                WarningBox(listOf("Kunci sinkron APK belum diisi. Auto belum bisa mengambil entri PromptDrop."))
            }
            viewModel.autoNotice?.let { notice ->
                Spacer(Modifier.height(8.dp))
                Text(notice, style = MaterialTheme.typography.bodySmall, color = StudioColors.Muted)
            }
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("Teks Setelah Link Arena")
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = linkSuffix,
                onValueChange = { linkSuffix = it },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                minLines = 2,
                maxLines = 4,
                label = { Text("Teks tambahan setelah link") },
                placeholder = { Text(DEFAULT_LINK_SUFFIX) }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Dipakai saat Salin link, Buka arena.ai, kartu Hasil terakhir, dan auto kirim Telegram. Kosongkan kalau hanya ingin link polos. Bisa diubah kapan saja tanpa update APK.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { linkSuffix = DEFAULT_LINK_SUFFIX }) {
                Text("Pakai teks default")
            }
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("Auto Kirim Telegram")
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = telegramBotToken,
                onValueChange = { telegramBotToken = it.trim() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                label = { Text("Bot Token Telegram") },
                placeholder = { Text("123456:ABC...") },
                visualTransformation = if (showTelegramToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showTelegramToken = !showTelegramToken }) {
                        Icon(
                            if (showTelegramToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showTelegramToken) "Sembunyikan" else "Tampilkan"
                        )
                    }
                }
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = telegramChatId,
                onValueChange = { telegramChatId = it.trim() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                label = { Text("Chat ID / @channel") },
                placeholder = { Text("-1001234567890 atau @channel") }
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Saat auto selesai dan link arena + teks instruksi sudah siap, pesan otomatis dikirim ke chat Telegram ini. Kosongkan Bot Token untuk menonaktifkan.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = "Tes kirim Telegram",
                onClick = { viewModel.testTelegram(telegramBotToken, telegramChatId) },
                modifier = Modifier.fillMaxWidth(),
                enabled = telegramBotToken.isNotBlank() && telegramChatId.isNotBlank() && !viewModel.testingTelegram
            )
            if (viewModel.testingTelegram) {
                Spacer(Modifier.height(10.dp))
                Row {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(8.dp))
                    Text("Mengirim tes Telegram...", style = MaterialTheme.typography.bodySmall, color = StudioColors.Muted)
                }
            }
            viewModel.telegramTestResult?.let { result ->
                Spacer(Modifier.height(8.dp))
                Text(result, style = MaterialTheme.typography.bodySmall, color = StudioColors.Muted)
            }
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("GetShared")
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = email,
                onValueChange = { email = it.trim() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                label = { Text("Email pengirim") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Dipakai saat upload video final ke GetShared. Upload VO + transkrip memakai PromptDrop bila kunci sinkron APK diisi; kalau kosong, fallback ke GetShared.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("Arena.ai")
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = arenaUrl,
                onValueChange = { arenaUrl = it.trim() },
                modifier = Modifier.fillMaxWidth().scrollOnFocus(),
                singleLine = true,
                label = { Text("URL Arena") }
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Alur Arena memakai Chrome Custom Tabs: login Chrome-mu otomatis terpakai. Tombol Buka Arena + Salin akan menyalin blok dan membuka arena.ai di Chrome; tinggal paste lalu Send. Auto-send tidak didukung arena.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }

        Spacer(Modifier.height(12.dp))

        SectionCard {
            FieldLabel("Pembersih penyimpanan")
            Spacer(Modifier.height(6.dp))
            val info = viewModel.storageInfo
            Text(
                "Audio VO lokal: ${formatBytes(info.audioBytes)} (${info.audioCount} project) · Cache sementara: ${formatBytes(info.cacheBytes)} (${info.cacheCount} file)",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Hapus audio lokal setelah upload", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "VO tersimpan di PromptDrop/GetShared; file .wav di HP dihapus otomatis supaya penyimpanan tidak menumpuk. Matikan bila ingin tetap bisa memutar VO dari HP.",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioColors.Muted
                    )
                }
                Spacer(Modifier.size(10.dp))
                Switch(checked = autoCleanAudio, onCheckedChange = { autoCleanAudio = it })
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                SecondaryButton(
                    text = "Bersihkan cache",
                    onClick = { viewModel.cleanCacheNow() },
                    modifier = Modifier.weight(1f)
                )
                SecondaryButton(
                    text = "Hapus audio terunggah",
                    onClick = { viewModel.cleanUploadedAudioNow() },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Cache berisi salinan video sementara dan transkrip yang ditinggalkan upload gagal. Tombol hapus audio hanya menyentuh project yang sudah punya link VO.",
                style = MaterialTheme.typography.bodySmall,
                color = StudioColors.Muted
            )
        }

        Spacer(Modifier.height(16.dp))

        PrimaryButton(
            text = "Simpan pengaturan",
            onClick = {
                viewModel.saveSettings(
                    AppSettings(
                        routerBase = routerBase,
                        apiKey = apiKey,
                        ttsModel = ttsModel.ifBlank { "gemini/gemini-3.1-flash-tts-preview" },
                        voice = voice,
                        email = email.ifBlank { "ywildan@proton.me" },
                        language = language.ifBlank { "Indonesian" },
                        arenaUrl = arenaUrl.ifBlank { "https://arena.ai/chat" },
                        arenaMode = initial.arenaMode,
                        arenaModel = initial.arenaModel,
                        instaboxApiKey = initial.instaboxApiKey,
                        instaboxMachineId = initial.instaboxMachineId,
                        promptDropBase = promptDropBase.ifBlank { "https://prompt.neuraly.web.id" },
                        promptDropSyncKey = promptDropSyncKey.trim(),
                        autoPromptDrop = autoPromptDrop,
                        uiMode = uiMode,
                        telegramBotToken = telegramBotToken.trim(),
                        telegramChatId = telegramChatId.trim(),
                        linkSuffix = linkSuffix.trim(),
                        autoCleanAudio = autoCleanAudio,
                        deliveryMode = deliveryMode,
                        openBotWebhookUrl = openBotWebhookUrl.trim(),
                        openBotWebhookSecret = openBotWebhookSecret.trim()
                    )
                )
            },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))
        TextButton(onClick = { viewModel.closeSettings() }) {
            Text("Kembali", fontSize = 13.sp)
        }
        Spacer(Modifier.height(28.dp))
    }
}
