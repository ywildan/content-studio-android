package io.infomenarik.studio.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.LaunchedEffect
import io.infomenarik.studio.StudioViewModel
import io.infomenarik.studio.auto.ArenaAutoSession
import io.infomenarik.studio.util.buildArenaBlock
import kotlinx.coroutines.delay
import org.json.JSONObject

class StudioBridge(private val onMessage: (String) -> Unit) {
    @JavascriptInterface
    fun post(message: String) {
        onMessage(message)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArenaScreen(viewModel: StudioViewModel, modifier: Modifier) {
    val project = viewModel.current ?: return
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val appSettings = viewModel.settings
    val block = buildArenaBlock(project.voLink, project.masterPrompt)
    val arenaUrl = normalizeArenaUrl(appSettings.arenaUrl)

    var status by remember { mutableStateOf("Login di halaman ini, atur mode/model, lalu tap Isi & Kirim.") }
    val handler = remember { Handler(Looper.getMainLooper()) }
    val bridge = remember { StudioBridge { message -> handler.post { status = message } } }

    val webView = remember {
        WebView(context).apply {
            setBackgroundColor(0xFF0D1114.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.setSupportMultipleWindows(false)
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(bridge, "StudioBridge")
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    handler.post {
                        status = "Halaman siap. Login, cek mode/model, lalu tap Isi & Kirim."
                    }
                }
            }
            loadUrl(arenaUrl)
        }
    }

    DisposableEffect(webView) {
        onDispose { webView.destroy() }
    }

    fun goBackInArena() {
        if (webView.canGoBack()) webView.goBack() else viewModel.closeArena()
    }

    BackHandler { goBackInArena() }

    fun copyBlock() {
        clipboard.setText(AnnotatedString(block))
        viewModel.notify("Blok arena disalin.")
    }

    fun openInChrome() {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalizeArenaUrl(arenaUrl))))
        }
    }

    fun sendToArena() {
        if (block.isBlank()) {
            viewModel.notify("Blok arena masih kosong.")
            return
        }
        status = "Mengisi prompt dan mengirim..."
        val script = buildArenaSendScript(block, appSettings.arenaMode, appSettings.arenaModel)
        webView.evaluateJavascript(script, null)
    }

    Column(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            AppHeader(
                title = "Arena",
                kicker = "WebView",
                onBack = { goBackInArena() },
                actions = {
                    IconButton(onClick = { webView.reload() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Muat ulang")
                    }
                }
            )
        }

        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            ArenaAutoClickControls(
                block = block,
                arenaUrl = arenaUrl,
                arenaModel = appSettings.arenaModel,
                notify = { viewModel.notify(it) }
            )
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PrimaryButton(
                text = "Isi & Kirim (WebView)",
                onClick = { sendToArena() },
                modifier = Modifier.weight(1f),
                enabled = block.isNotBlank()
            )
            LimeButton(
                text = "Salin blok",
                onClick = { copyBlock() },
                modifier = Modifier.weight(1f),
                enabled = block.isNotBlank()
            )
        }

        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SecondaryButton(
                text = "Buka di Chrome",
                onClick = { openInChrome() },
                modifier = Modifier.weight(1f)
            )
            SecondaryButton(
                text = "Kembali",
                onClick = { viewModel.closeArena() },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            status,
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(8.dp))

        AndroidView(
            factory = { webView },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )
    }
}


/**
 * Arm sesi auto-klik dan buka arena.ai di Chrome. Dipakai tombol manual
 * maupun mode auto V2. Pemanggil memastikan aksesibilitas aktif dan blok
 * tidak kosong.
 */
fun startArenaAutoSend(
    context: Context,
    clipboard: ClipboardManager,
    block: String,
    arenaUrl: String,
    arenaModel: String,
    notify: (String) -> Unit
) {
    clipboard.setText(AnnotatedString(block))
    ArenaAutoSession.arm(context, block, arenaModel)
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalizeArenaUrl(arenaUrl))).apply {
        setPackage("com.android.chrome")
    }
    runCatching { context.startActivity(intent) }
        .onFailure {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalizeArenaUrl(arenaUrl))))
            }.onFailure {
                ArenaAutoSession.cancel(context, "Chrome tidak bisa dibuka.")
                notify("Chrome tidak bisa dibuka.")
            }
        }
}

@Composable
fun ArenaAutoClickControls(
    block: String,
    arenaUrl: String,
    arenaModel: String,
    notify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var autoStatus by remember { mutableStateOf(ArenaAutoSession.lastStatus(context)) }
    var serviceEnabled by remember { mutableStateOf(ArenaAutoSession.isServiceEnabled(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            serviceEnabled = ArenaAutoSession.isServiceEnabled(context)
            autoStatus = ArenaAutoSession.lastStatus(context)
            delay(1000)
        }
    }

    fun openAccessibilitySettings() {
        runCatching {
            context.startActivity(
                Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
            )
        }.onFailure { notify("Pengaturan Aksesibilitas tidak bisa dibuka.") }
    }

    fun sendViaChromeAuto() {
        if (block.isBlank()) {
            notify("Blok arena masih kosong.")
            return
        }
        if (!ArenaAutoSession.isServiceEnabled(context)) {
            notify("Aktifkan dulu layanan aksesibilitas Content Studio.")
            openAccessibilitySettings()
            return
        }
        startArenaAutoSend(context, clipboard, block, arenaUrl, arenaModel, notify)
        autoStatus = ArenaAutoSession.lastStatus(context)
    }

    Column(modifier = modifier) {
        PrimaryButton(
            text = "Kirim otomatis via Chrome",
            onClick = { sendViaChromeAuto() },
            modifier = Modifier.fillMaxWidth(),
            enabled = block.isNotBlank()
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (serviceEnabled) {
                "Aksesibilitas aktif. App membuka arena.ai di Chrome (sudah login Google), " +
                    "memilih model $arenaModel, mengisi prompt, lalu mengirim. " +
                    "Izin hanya dipakai selama sesi ini (maks 3 menit)."
            } else {
                "Perlu izin aksesibilitas sekali: aktifkan \"Content Studio — auto-klik Arena\" " +
                    "di Pengaturan Aksesibilitas. Izin hanya dipakai saat sesi kirim otomatis " +
                    "di arena.ai lewat Chrome."
            },
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(
                text = "Pengaturan Aksesibilitas",
                onClick = { openAccessibilitySettings() },
                modifier = Modifier.weight(1f)
            )
            SecondaryButton(
                text = "Batalkan sesi",
                onClick = {
                    ArenaAutoSession.cancel(context)
                    autoStatus = ArenaAutoSession.lastStatus(context)
                },
                modifier = Modifier.weight(1f),
                enabled = ArenaAutoSession.isArmed
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            autoStatus,
            style = MaterialTheme.typography.bodySmall,
            color = StudioColors.Muted,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun normalizeArenaUrl(raw: String): String {
    var value = raw.trim()
    if (value.isEmpty()) value = "https://arena.ai/chat"
    if (!value.startsWith("http://") && !value.startsWith("https://")) {
        value = "https://$value"
    }
    return value
}

private fun buildArenaSendScript(prompt: String, mode: String, model: String): String {
    val qPrompt = JSONObject.quote(prompt)
    val qMode = JSONObject.quote(mode)
    val qModel = JSONObject.quote(model)
    return """
(function() {
  const text = $qPrompt;
  const desiredMode = $qMode;
  const desiredModel = $qModel;
  const report = function(message) {
    try { StudioBridge.post(message); } catch (e) {}
  };
  const sleep = function(ms) { return new Promise(function(resolve) { setTimeout(resolve, ms); }); };
  const visible = function(el) {
    if (!el) return false;
    const rect = el.getBoundingClientRect();
    const style = window.getComputedStyle(el);
    return rect.width > 0 && rect.height > 0 && style.visibility !== 'hidden' && style.display !== 'none';
  };
  const all = function(selector) {
    return Array.prototype.slice.call(document.querySelectorAll(selector)).filter(visible);
  };
  const byText = function(value) {
    const wanted = String(value || '').trim().toLowerCase();
    return all('button, [role="button"], [role="option"], [role="menuitem"]').find(function(el) {
      return String(el.textContent || '').trim().toLowerCase() === wanted;
    });
  };
  const containsText = function(value) {
    const wanted = String(value || '').toLowerCase();
    return all('button, [role="button"], [role="option"], [role="menuitem"]').find(function(el) {
      return String(el.textContent || '').toLowerCase().indexOf(wanted) !== -1;
    });
  };
  (async function() {
    try {
      if (!document.body) { report('Halaman belum siap.'); return; }

      if (desiredMode) {
        if (!byText(desiredMode)) {
          const modeButton = byText('Direct') || byText('Compare') || byText('Battle');
          if (modeButton) { modeButton.click(); await sleep(450); }
          const modeTarget = byText(desiredMode);
          if (modeTarget) { modeTarget.click(); await sleep(450); }
        }
      }

      if (desiredModel) {
        if (!byText(desiredModel)) {
          const modelButton = containsText('claude') || containsText('sonnet') || containsText('gpt') || containsText('gemini');
          if (modelButton) { modelButton.click(); await sleep(500); }
          const modelTarget = byText(desiredModel) || containsText(desiredModel);
          if (modelTarget) { modelTarget.click(); await sleep(500); }
        }
      }

      const editor = all('textarea, [contenteditable="true"]')[0];
      if (!editor) {
        report('Composer tidak ketemu. Pastikan sudah login dan berada di halaman chat.');
        return;
      }
      editor.focus();
      if (editor.tagName === 'TEXTAREA' || editor.tagName === 'INPUT') {
        const proto = editor.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
        const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
        setter.call(editor, text);
        editor.dispatchEvent(new Event('input', { bubbles: true }));
        editor.dispatchEvent(new Event('change', { bubbles: true }));
      } else {
        const selection = window.getSelection();
        const range = document.createRange();
        range.selectNodeContents(editor);
        selection.removeAllRanges();
        selection.addRange(range);
        document.execCommand('insertText', false, text);
        editor.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: text }));
      }

      await sleep(700);
      let sendButton = all('button').find(function(button) {
        const label = (button.getAttribute('aria-label') || '') + ' ' + (button.getAttribute('data-testid') || '') + ' ' + String(button.textContent || '');
        return /send|submit|kirim|arrow/i.test(label);
      });
      if (!sendButton) {
        const form = editor.closest('form');
        if (form) sendButton = all('form button').slice(-1)[0];
      }
      if (!sendButton) {
        report('Tombol kirim tidak ketemu. Prompt sudah terisi; tekan kirim manual.');
        return;
      }
      if (sendButton.disabled) { await sleep(900); }
      if (sendButton.disabled) {
        report('Tombol kirim masih disabled. Cek prompt/mode lalu kirim manual.');
        return;
      }
      sendButton.click();
      report('Terkirim. Cek hasilnya di halaman ini.');
    } catch (error) {
      report('Error: ' + (error && error.message ? error.message : error));
    }
  })();
})();
""".trimIndent()
}
