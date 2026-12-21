package io.infomenarik.studio.auto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

/**
 * Sesi auto-klik arena.ai di Chrome.
 *
 * Keamanan: service tidak melakukan apa pun kecuali ada sesi yang di-arm
 * eksplisit dari app, sesi kedaluwarsa dalam 3 menit, dan hanya bertindak
 * saat Chrome di foreground dengan halaman arena.ai terdeteksi. Isi layar
 * tidak disimpan; hanya dicocokkan dengan teks target. Field password
 * tidak pernah disentuh.
 */
object ArenaAutoSession {
    private const val PREFS = "arena_auto"
    private const val KEY_STATUS = "status"
    const val TIMEOUT_MS = 180_000L

    @Volatile var block: String = ""
        private set
    @Volatile var model: String = ""
        private set
    @Volatile var armedAt: Long = 0L
        private set
    @Volatile var status: String = "Belum ada sesi auto-klik."
        private set

    val isArmed: Boolean
        get() = armedAt > 0L && System.currentTimeMillis() - armedAt < TIMEOUT_MS

    fun arm(context: Context, block: String, model: String) {
        this.block = block
        this.model = model.trim()
        armedAt = System.currentTimeMillis()
        setStatus(context, "Sesi aktif: membuka Chrome ke arena.ai...")
    }

    fun cancel(context: Context, message: String = "Sesi auto-klik dibatalkan.") {
        armedAt = 0L
        block = ""
        setStatus(context, message)
    }

    fun finish(context: Context, message: String) {
        armedAt = 0L
        block = ""
        setStatus(context, message)
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    fun setStatus(context: Context, message: String) {
        status = message
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_STATUS, message).apply()
    }

    fun lastStatus(context: Context): String =
        if (isArmed) status
        else context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_STATUS, status) ?: status

    fun isServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val component = ComponentName(context, ArenaAutoClickService::class.java)
        return enabled.split(':').any {
            ComponentName.unflattenFromString(it) == component
        }
    }
}

class ArenaAutoClickService : AccessibilityService() {

    private enum class Step { WAIT_COMPOSER, OPEN_MODEL, SELECT_CODE_MODE, SEARCH_MODEL, PICK_MODEL, FILL, SEND }

    private var step = Step.WAIT_COMPOSER
    private var stepDeadline = 0L
    private var lastRunAt = 0L
    private var sessionStartedAt = 0L
    private var codeTabClickedAt = 0L
    private var codeTapAttempt = 0
    private var lastCodeStrategy = "belum dicoba"

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!ArenaAutoSession.isArmed) {
            if (ArenaAutoSession.armedAt > 0L) {
                ArenaAutoSession.finish(this, "Sesi auto-klik kedaluwarsa (3 menit). Coba lagi dari app.")
            }
            return
        }
        val pkg = event?.packageName?.toString() ?: return
        if (pkg !in CHROME_PACKAGES) return

        val now = System.currentTimeMillis()
        if (now - lastRunAt < 400L) return
        lastRunAt = now

        if (sessionStartedAt != ArenaAutoSession.armedAt) {
            sessionStartedAt = ArenaAutoSession.armedAt
            step = Step.WAIT_COMPOSER
            codeTabClickedAt = 0L
            codeTapAttempt = 0
            lastCodeStrategy = "belum dicoba"
            stepDeadline = now + STEP_TIMEOUT_MS
        }
        if (now > stepDeadline) {
            if (step == Step.SELECT_CODE_MODE) {
                fail("Tab mode code (</>) tidak terverifikasi terbuka (strategi terakhir: $lastCodeStrategy), jadi model tidak dipilih di mode teks. Pilih mode code + model manual di Chrome; blok prompt ada di clipboard.")
            } else {
                fail("Langkah ${step.name} timeout. Lanjutkan manual di Chrome; blok prompt ada di clipboard.")
            }
            return
        }

        val root = rootInActiveWindow ?: return
        val nodes = flatten(root)
        if (!isArenaPage(nodes)) return

        when (step) {
            Step.WAIT_COMPOSER -> {
                if (findComposer(nodes) != null) {
                    if (modelAlreadySelected(nodes)) {
                        goto(Step.FILL, "Model sudah sesuai. Mengisi prompt...")
                    } else {
                        goto(Step.OPEN_MODEL, "Composer ketemu. Membuka pemilih model...")
                    }
                } else {
                    ArenaAutoSession.setStatus(this, "Menunggu halaman arena.ai siap...")
                }
            }
            Step.OPEN_MODEL -> {
                if (findSearchField(nodes) != null) {
                    goto(Step.SELECT_CODE_MODE, "Sheet model terbuka. Memilih mode code (</>) dulu...")
                    return
                }
                val button = findModelButton(nodes)
                if (button != null && clickNode(button)) {
                    goto(Step.SELECT_CODE_MODE, "Pemilih model diklik. Memilih mode code (</>) dulu...")
                }
            }
            Step.SELECT_CODE_MODE -> {
                when {
                    isCodeModeSheet(nodes) ->
                        goto(Step.SEARCH_MODEL, "Mode code aktif. Mencari model...")
                    findSearchField(nodes) == null && findComposer(nodes) != null ->
                        goto(Step.OPEN_MODEL, "Sheet model tertutup, membuka lagi...")
                    codeTabClickedAt == 0L || now - codeTabClickedAt > CODE_TAB_RETRY_MS -> {
                        // ACTION_CLICK saja terbukti tidak mengaktifkan tab
                        // code di perangkat nyata; pakai gesture tap
                        // sungguhan, bergantian tiga strategi tiap retry.
                        if (tapCodeTab(nodes)) {
                            codeTabClickedAt = now
                            ArenaAutoSession.setStatus(
                                this,
                                "Tab code (</>) di-tap ($lastCodeStrategy). Memverifikasi mode code..."
                            )
                        }
                    }
                }
            }
            Step.SEARCH_MODEL -> {
                if (!isCodeModeSheet(nodes) && isTextModeSheet(nodes)) {
                    goto(Step.SELECT_CODE_MODE, "Masih mode teks. Memilih mode code (</>) dulu...")
                    return
                }
                val target = findExactText(nodes, ArenaAutoSession.model)
                if (target != null && !isEditable(target)) {
                    goto(Step.PICK_MODEL, "Model ketemu di daftar. Memilih...")
                    return
                }
                val search = findSearchField(nodes)
                if (search != null && ArenaAutoSession.model.isNotBlank()) {
                    if (nodeText(search) != ArenaAutoSession.model) {
                        setNodeText(search, ArenaAutoSession.model)
                    }
                    goto(Step.PICK_MODEL, "Mencari \"${ArenaAutoSession.model}\"...")
                } else if (search == null && findComposer(nodes) != null) {
                    // Sheet belum terbuka; coba klik pemilih model lagi.
                    goto(Step.OPEN_MODEL, "Sheet model belum terbuka, mencoba lagi...")
                }
            }
            Step.PICK_MODEL -> {
                val target = findExactText(nodes, ArenaAutoSession.model)
                when {
                    target != null && !isEditable(target) -> {
                        if (clickNode(target)) {
                            goto(Step.FILL, "Model dipilih. Mengisi prompt...")
                        }
                    }
                    findComposer(nodes) != null && findSearchField(nodes) == null -> {
                        // Sheet tertutup sendiri; anggap model terpilih.
                        goto(Step.FILL, "Kembali ke composer. Mengisi prompt...")
                    }
                }
            }
            Step.FILL -> {
                val composer = findComposer(nodes)
                if (composer == null) {
                    if (findSearchField(nodes) != null) {
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                    return
                }
                if (isPasswordNode(composer)) {
                    fail("Composer terdeteksi sebagai field password; berhenti demi keamanan.")
                    return
                }
                clickNode(composer)
                val filled = setNodeText(composer, ArenaAutoSession.block) ||
                    composer.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                if (filled) {
                    goto(Step.SEND, "Prompt terisi. Mencari tombol kirim...")
                }
            }
            Step.SEND -> {
                val composer = findComposer(nodes)
                val send = findSendButton(nodes, composer)
                if (send == null) {
                    // Beri waktu UI memunculkan tombol kirim, lalu menyerah manual.
                    if (System.currentTimeMillis() > stepDeadline - STEP_TIMEOUT_MS + SEND_GRACE_MS) {
                        fail("Prompt sudah terisi, tapi tombol kirim tidak yakin ketemu. Tekan kirim manual ya.")
                    }
                    return
                }
                if (clickNode(send)) {
                    ArenaAutoSession.finish(this, "Terkirim ke arena.ai. Cek hasilnya di Chrome.")
                }
            }
        }
    }

    private fun goto(next: Step, message: String) {
        step = next
        stepDeadline = System.currentTimeMillis() + STEP_TIMEOUT_MS
        ArenaAutoSession.setStatus(this, message)
    }

    private fun fail(message: String) {
        ArenaAutoSession.finish(this, message)
    }

    // --- pencocokan node -------------------------------------------------

    private fun flatten(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty() && out.size < MAX_NODES) {
            val node = stack.removeLast()
            out.add(node)
            for (i in node.childCount - 1 downTo 0) {
                node.getChild(i)?.let { stack.add(it) }
            }
        }
        return out
    }

    private fun nodeText(node: AccessibilityNodeInfo): String =
        (node.text?.toString() ?: "").trim()

    private fun nodeLabel(node: AccessibilityNodeInfo): String =
        listOf(nodeText(node), node.contentDescription?.toString()?.trim().orEmpty())
            .filter { it.isNotBlank() }.joinToString(" ")

    private fun isArenaPage(nodes: List<AccessibilityNodeInfo>): Boolean =
        nodes.any { node ->
            val label = nodeLabel(node).lowercase()
            "arena.ai" in label ||
                "what would you like to do" in label ||
                "search models" in label ||
                "ask anything" in label ||
                "describe the website" in label
        }

    private fun isEditable(node: AccessibilityNodeInfo): Boolean =
        node.isEditable || node.className?.toString()?.contains("EditText") == true

    private fun isPasswordNode(node: AccessibilityNodeInfo): Boolean =
        node.isPassword

    private fun findComposer(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val editables = nodes.filter { isEditable(it) && !isPasswordNode(it) }
        return editables.firstOrNull { node ->
            val label = nodeLabel(node).lowercase()
            "ask anything" in label || "describe" in label || "message" in label
        } ?: editables
            .filter { node ->
                val rect = Rect().also { node.getBoundsInScreen(it) }
                rect.top > 0 && "search models" !in nodeLabel(node).lowercase()
            }
            .maxByOrNull { node -> Rect().also { node.getBoundsInScreen(it) }.top }
    }

    private fun findSearchField(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? =
        nodes.firstOrNull { node ->
            isEditable(node) && "search models" in nodeLabel(node).lowercase()
        } ?: nodes.firstOrNull { node ->
            "search models" in nodeLabel(node).lowercase()
        }

    private fun modelAlreadySelected(nodes: List<AccessibilityNodeInfo>): Boolean {
        val model = ArenaAutoSession.model
        if (model.isBlank()) return true
        // Nama model tampil di bar composer (bukan di sheet daftar model).
        if (findSearchField(nodes) != null) return false
        // Chip composer mode code menampilkan "</>" + nama model; tanpa
        // penanda code, model yang sama di mode teks tidak boleh dilewati.
        val codeChip = nodes.any { "</>" in nodeLabel(it) }
        return codeChip && findExactText(nodes, model) != null
    }

    private fun isCodeModeSheet(nodes: List<AccessibilityNodeInfo>): Boolean =
        nodes.any { "top code models" in nodeLabel(it).lowercase() }

    private fun isTextModeSheet(nodes: List<AccessibilityNodeInfo>): Boolean =
        nodes.any { "top text models" in nodeLabel(it).lowercase() }

    /**
     * Tap tab kategori code "</>" di sheet model (tab kedua dari empat tab
     * sejajar: teks, code, gambar, web, di bawah Search models + kotak Tip).
     * Tiga strategi bergantian tiap retry, semuanya gesture tap sungguhan
     * di titik tengah target:
     *  (a) node berlabel "</>"/"code",
     *  (b) heuristik baris tab (tab kedua),
     *  (c) koordinat relatif: x=38% lebar layar, y tepat di atas teks
     *      "Top Text Models" (baris tab berada persis di atasnya).
     * Keberhasilan tetap hanya diakui bila "Top Code Models" muncul.
     */
    private fun tapCodeTab(nodes: List<AccessibilityNodeInfo>): Boolean {
        val strategy = codeTapAttempt % 3
        codeTapAttempt++
        val tapped = when (strategy) {
            0 -> {
                lastCodeStrategy = "node berlabel"
                findLabelledCodeTab(nodes)?.let { gestureTapNode(it) } ?: false
            }
            1 -> {
                lastCodeStrategy = "heuristik baris tab"
                findTabRowCodeTab(nodes)?.let { gestureTapNode(it) } ?: false
            }
            else -> {
                lastCodeStrategy = "koordinat relatif"
                val metrics = resources.displayMetrics
                val heading = nodes.firstOrNull {
                    "top text models" in nodeLabel(it).lowercase()
                }
                val y = if (heading != null) {
                    Rect().also { heading.getBoundsInScreen(it) }.top -
                        metrics.heightPixels * 0.04f
                } else {
                    val search = findSearchField(nodes) ?: return false
                    Rect().also { search.getBoundsInScreen(it) }.bottom +
                        metrics.heightPixels * 0.16f
                }
                gestureTap(metrics.widthPixels * 0.38f, y)
            }
        }
        // Strategi yang targetnya tidak ketemu jangan membuang satu siklus
        // retry penuh; langsung coba strategi berikutnya di event berikut.
        if (!tapped) codeTabClickedAt = 0L
        return tapped
    }

    private fun gestureTapNode(node: AccessibilityNodeInfo): Boolean {
        var rect = Rect().also { node.getBoundsInScreen(it) }
        if (rect.isEmpty) {
            val ancestor = clickableAncestor(node) ?: return false
            rect = Rect().also { ancestor.getBoundsInScreen(it) }
            if (rect.isEmpty) return false
        }
        return gestureTap(rect.exactCenterX(), rect.exactCenterY())
    }

    private fun gestureTap(x: Float, y: Float): Boolean {
        if (x <= 0f || y <= 0f) return false
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 80L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun findLabelledCodeTab(
        nodes: List<AccessibilityNodeInfo>
    ): AccessibilityNodeInfo? {
        val search = findSearchField(nodes) ?: return null
        val searchRect = Rect().also { search.getBoundsInScreen(it) }
        return nodes.firstOrNull { node ->
            val label = nodeLabel(node).lowercase()
            ("</>" in label || label == "code" || "code models" in label) &&
                clickableAncestor(node) != null &&
                Rect().also { node.getBoundsInScreen(it) }.top >= searchRect.bottom - 20
        }
    }

    private fun findTabRowCodeTab(
        nodes: List<AccessibilityNodeInfo>
    ): AccessibilityNodeInfo? {
        val search = findSearchField(nodes) ?: return null
        val searchRect = Rect().also { search.getBoundsInScreen(it) }
        val metrics = resources.displayMetrics
        val candidates = nodes.filter { node ->
            if (!node.isClickable || !node.isEnabled) return@filter false
            val label = nodeLabel(node)
            if (label.length > 2) return@filter false
            val rect = Rect().also { node.getBoundsInScreen(it) }
            rect.width() > metrics.widthPixels * 0.15 &&
                rect.height() in 60..300 &&
                rect.top > searchRect.bottom &&
                rect.top < searchRect.bottom + metrics.heightPixels * 0.35
        }
        // Kelompokkan per baris (top berdekatan), ambil baris berisi >=3 tab.
        val rows = candidates.groupBy { node ->
            Rect().also { node.getBoundsInScreen(it) }.top / 60
        }.values.filter { it.size >= 3 }
        val row = rows.minByOrNull { group ->
            group.minOf { Rect().also { r -> it.getBoundsInScreen(r) }.top }
        } ?: return null
        return row.sortedBy { Rect().also { r -> it.getBoundsInScreen(r) }.left }
            .getOrNull(1)
    }

    private fun findModelButton(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        findExactText(nodes, "Model")?.let { return it }
        val hints = listOf("claude", "sonnet", "gpt", "gemini", "mimo", "kimi", "max")
        return nodes.firstOrNull { node ->
            val label = nodeLabel(node).lowercase()
            label.isNotBlank() && hints.any { it in label } &&
                findSearchField(nodes) == null
        }
    }

    private fun findExactText(
        nodes: List<AccessibilityNodeInfo>,
        wanted: String
    ): AccessibilityNodeInfo? {
        if (wanted.isBlank()) return null
        return nodes.firstOrNull { nodeText(it).equals(wanted, ignoreCase = true) }
            ?: nodes.firstOrNull {
                it.contentDescription?.toString()?.trim().equals(wanted, ignoreCase = true)
            }
    }

    private fun findSendButton(
        nodes: List<AccessibilityNodeInfo>,
        composer: AccessibilityNodeInfo?
    ): AccessibilityNodeInfo? {
        val labelled = nodes.firstOrNull { node ->
            val label = nodeLabel(node).lowercase()
            (label == "send" || label == "submit" || label == "kirim" ||
                "send message" in label || "send prompt" in label) &&
                clickableAncestor(node) != null
        }
        if (labelled != null) return labelled

        // Tombol ikon polos di kanan bawah dekat composer, bukan tombol "+"
        // di kiri dan bukan tombol berteks (Chat/Model).
        val composerRect = composer?.let { Rect().also { r -> it.getBoundsInScreen(r) } }
            ?: return null
        val screenWidth = resources.displayMetrics.widthPixels
        val candidates = nodes.filter { node ->
            if (!node.isClickable || !node.isEnabled) return@filter false
            if (nodeLabel(node).isNotBlank()) return@filter false
            val rect = Rect().also { node.getBoundsInScreen(it) }
            rect.width() in 1..220 && rect.height() in 1..220 &&
                rect.centerX() > screenWidth * 0.78 &&
                rect.centerY() > composerRect.top - 40
        }
        return candidates.maxByOrNull { node ->
            Rect().also { node.getBoundsInScreen(it) }.centerY()
        }
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable && current.isEnabled) return current
            current = current.parent
            depth++
        }
        return null
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        val target = clickableAncestor(node) ?: node
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun setNodeText(node: AccessibilityNodeInfo, text: String): Boolean {
        if (isPasswordNode(node)) return false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text
            )
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    companion object {
        private const val STEP_TIMEOUT_MS = 25_000L
        private const val SEND_GRACE_MS = 8_000L
        private const val CODE_TAB_RETRY_MS = 3_000L
        private const val MAX_NODES = 900
        private val CHROME_PACKAGES = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary"
        )
    }
}
