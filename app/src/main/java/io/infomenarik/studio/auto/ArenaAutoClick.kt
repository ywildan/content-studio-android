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
        if (status == message) return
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

    private enum class Step { WAIT_COMPOSER, OPEN_MODEL, SELECT_CODE_MODE, DESELECT_ALL, SEARCH_MODEL, PICK_MODEL, FILL, SEND }

    private var step = Step.WAIT_COMPOSER
    private var stepDeadline = 0L
    private var stepStartedAt = 0L
    private var lastRunAt = 0L
    private var sessionStartedAt = 0L
    private var codeTapAttempt = 0
    private var lastCodeStrategy = "belum dicoba"
    private var lastGestureResult = "belum ada gesture"
    private var gestureInFlight = false
    private var gestureStartedAt = 0L
    private var lastTapStep: Step? = null
    private var lastTapAt = 0L
    private var lastMarkers = "belum ada penanda"
    private var fillAttempts = 0
    private var lastFillAt = 0L
    private var sendTapAt = 0L
    private var pickTapAttempt = 0
    private var keyboardBackAt = 0L
    // Anti-deselect: picker arena multi-select, tap baris model kedua kali
    // membatalkan pilihan. Sekali model di-tap, jangan tap lagi dan jangan
    // buka sheet lagi hanya karena chip tidak terbaca.
    private var modelTapped = false
    private var modelTappedAt = 0L
    private var modelTapCount = 0
    private var deselectTappedAt = 0L
    private var searchFilledAt = 0L
    private var sheetCloseBackAt = 0L

    // Bounds target terakhir per kunci langkah, untuk memastikan sheet/tab
    // sudah berhenti bergerak (animasi naik) sebelum di-tap.
    private val stableBounds = HashMap<String, Pair<Rect, Int>>()

    // Halaman yang diam tidak selalu mengirim event aksesibilitas baru, dan
    // Chrome bisa menahan/menggabungkan event. Tanpa polling, retry tap dan
    // timeout hanya berjalan bila event kebetulan datang sehingga sesi bisa
    // terlihat stuck. Polling hanya berjalan selama sesi di-arm; event
    // aksesibilitas tetap dipakai sebagai pemicu tambahan/penyala polling.
    private val pollHandler = Handler(Looper.getMainLooper())
    private var polling = false
    private val pollRunnable = object : Runnable {
        override fun run() {
            if (ArenaAutoSession.armedAt > 0L) {
                processWindow()
                pollHandler.postDelayed(this, POLL_INTERVAL_MS)
            } else {
                polling = false
            }
        }
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        pollHandler.removeCallbacks(pollRunnable)
        pollHandler.post(pollRunnable)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        startPolling()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        pollHandler.removeCallbacks(pollRunnable)
        polling = false
        return super.onUnbind(intent)
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg !in CHROME_PACKAGES) return
        startPolling()
        processWindow()
    }

    private fun processWindow() {
        if (!ArenaAutoSession.isArmed) {
            if (ArenaAutoSession.armedAt > 0L) {
                ArenaAutoSession.finish(this, "Sesi auto-klik kedaluwarsa (3 menit). Coba lagi dari app.")
            }
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastRunAt < PROCESS_THROTTLE_MS) return
        lastRunAt = now

        if (sessionStartedAt != ArenaAutoSession.armedAt) {
            sessionStartedAt = ArenaAutoSession.armedAt
            step = Step.WAIT_COMPOSER
            stepStartedAt = now
            stepDeadline = now + STEP_TIMEOUT_MS
            codeTapAttempt = 0
            lastCodeStrategy = "belum dicoba"
            lastGestureResult = "belum ada gesture"
            gestureInFlight = false
            lastTapStep = null
            lastTapAt = 0L
            lastMarkers = "belum ada penanda"
            fillAttempts = 0
            lastFillAt = 0L
            sendTapAt = 0L
            pickTapAttempt = 0
            keyboardBackAt = 0L
            modelTapped = false
            modelTappedAt = 0L
            modelTapCount = 0
            deselectTappedAt = 0L
            searchFilledAt = 0L
            sheetCloseBackAt = 0L
            stableBounds.clear()
        }
        if (gestureInFlight && now - gestureStartedAt > GESTURE_STUCK_MS) {
            // Callback hilang (mis. service di-restart sistem); jangan kunci
            // sesi selamanya.
            gestureInFlight = false
            lastGestureResult = "gesture tanpa callback, dianggap selesai"
        }
        if (now > stepDeadline) {
            fail(timeoutMessage())
            return
        }

        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() !in CHROME_PACKAGES) return
        val nodes = flatten(root)
        if (!isArenaPage(nodes)) return
        lastMarkers = describeMarkers(nodes)

        when (step) {
            Step.WAIT_COMPOSER -> {
                when {
                    isSheetOpen(nodes) ->
                        goto(Step.SELECT_CODE_MODE, "Sheet model terbuka. Memilih mode code (</>) dulu...")
                    findComposer(nodes) != null && ArenaAutoSession.model.isBlank() ->
                        goto(Step.FILL, "Mengisi prompt...")
                    findComposer(nodes) != null ->
                        goto(Step.OPEN_MODEL, "Composer ketemu. Membuka pemilih model...")
                    else ->
                        ArenaAutoSession.setStatus(this, "Menunggu halaman arena.ai siap...")
                }
            }
            Step.OPEN_MODEL -> {
                if (modelTapped && !isSheetOpen(nodes)) {
                    // Model sudah di-tap sekali; sheet tertutup = anggap
                    // terpilih. Jangan buka lagi (tap ulang = deselect).
                    goto(Step.FILL, "Model terpilih. Mengisi prompt...")
                    return
                }
                if (isSheetOpen(nodes)) {
                    goto(Step.SELECT_CODE_MODE, "Sheet model terbuka. Memilih mode code (</>) dulu...")
                    return
                }
                // Gesture-first: ACTION_CLICK pada node web Chrome bisa
                // no-op diam-diam sambil mengembalikan true. Keberhasilan
                // hanya diakui bila sheet benar-benar terbuka (poll
                // berikutnya), bukan dari nilai balik klik/tap.
                val button = findModelButton(nodes)
                if (button != null && tapNode(button, "model-button", now)) {
                    ArenaAutoSession.setStatus(this, "Tombol Model di-tap. Menunggu sheet terbuka...")
                }
            }
            Step.SELECT_CODE_MODE -> {
                when {
                    isCodeModeSheet(nodes) ->
                        goto(Step.DESELECT_ALL, "Mode code aktif. Memastikan hanya model tujuan yang terpilih...")
                    !isSheetOpen(nodes) && findComposer(nodes) != null ->
                        goto(Step.OPEN_MODEL, "Sheet model tertutup, membuka lagi...")
                    else -> {
                        if (tapCodeTab(nodes, now)) {
                            ArenaAutoSession.setStatus(
                                this,
                                "Tab code (</>) di-tap ($lastCodeStrategy). Memverifikasi mode code..."
                            )
                        }
                    }
                }
            }
            Step.DESELECT_ALL -> {
                // Picker arena multi-select: model bawaan (mis. Max) tetap
                // terpilih saat model tujuan ditambah. Tap "Deselect all"
                // SEKALI agar hasil akhir hanya model tujuan. Bila tombol
                // tidak ketemu, lanjut saja ke search.
                if (!isSheetOpen(nodes) && findComposer(nodes) != null) {
                    goto(Step.OPEN_MODEL, "Sheet model tertutup, membuka lagi...")
                    return
                }
                if (isTextModeSheet(nodes) && !isCodeModeSheet(nodes)) {
                    goto(Step.SELECT_CODE_MODE, "Masih mode teks. Memilih mode code (</>) dulu...")
                    return
                }
                val deselect = findDeselectAll(nodes)
                when {
                    deselectTappedAt > 0L && now - deselectTappedAt >= DESELECT_SETTLE_MS ->
                        goto(Step.SEARCH_MODEL, "Pilihan lain dibersihkan. Mencari model...")
                    deselect != null && deselectTappedAt == 0L -> {
                        if (tapNode(deselect, "deselect-all", now)) {
                            deselectTappedAt = now
                            ArenaAutoSession.setStatus(
                                this, "Deselect all di-tap agar hanya model tujuan terpilih..."
                            )
                        }
                    }
                    deselect == null && now - stepStartedAt >= DESELECT_WAIT_MS ->
                        goto(Step.SEARCH_MODEL, "Mencari model...")
                }
            }
            Step.SEARCH_MODEL -> {
                // Alur search: isi nama model, baris hasil pertama adalah
                // model tujuan. Keyboard yang muncul itu wajar; koordinat
                // baris dihitung dari heading yang terlihat. Bila search
                // atau baris gagal terdeteksi, fallback tap dari daftar.
                if (modelTapped) {
                    goto(Step.PICK_MODEL, "Model sudah di-tap. Menutup sheet...")
                    return
                }
                if (!isSheetOpen(nodes) && findComposer(nodes) != null) {
                    goto(Step.OPEN_MODEL, "Sheet model tertutup, membuka lagi...")
                    return
                }
                if (isTextModeSheet(nodes) && !isCodeModeSheet(nodes)) {
                    goto(Step.SELECT_CODE_MODE, "Masih mode teks. Memilih mode code (</>) dulu...")
                    return
                }
                val row = findModelRow(nodes)
                val search = findSearchField(nodes)
                when {
                    searchFilledAt > 0L && row != null ->
                        goto(Step.PICK_MODEL, "Model ketemu di hasil search. Memilihnya...")
                    searchFilledAt > 0L && now - searchFilledAt >= SEARCH_ROW_WAIT_MS ->
                        goto(Step.PICK_MODEL, "Baris hasil search tidak terdeteksi, memilih dari posisi baris pertama...")
                    searchFilledAt == 0L && search != null -> {
                        if (setNodeText(search, ArenaAutoSession.model)) {
                            searchFilledAt = now
                            ArenaAutoSession.setStatus(
                                this, "Search model diisi. Menunggu baris model muncul..."
                            )
                        } else if (now - stepStartedAt >= SEARCH_WAIT_MS) {
                            goto(Step.PICK_MODEL, "Search tidak bisa diisi, memilih model dari daftar...")
                        }
                    }
                    search == null && now - stepStartedAt >= SEARCH_WAIT_MS ->
                        goto(Step.PICK_MODEL, "Kotak search tidak terdeteksi, memilih model dari daftar...")
                }
            }
            Step.PICK_MODEL -> {
                if (isTextModeSheet(nodes) && !isCodeModeSheet(nodes) && !modelTapped) {
                    goto(Step.SELECT_CODE_MODE, "Masih mode teks. Memilih mode code (</>) dulu...")
                    return
                }
                if (!isSheetOpen(nodes) && findComposer(nodes) != null) {
                    // Sheet tertutup setelah tap = anggap terpilih, walau
                    // chip tidak terbaca. Membuka lagi berisiko tap ulang
                    // yang men-deselect model.
                    goto(Step.FILL, "Model terpilih. Mengisi prompt...")
                    return
                }
                if (modelTapped) {
                    // Sheet multi-select biasanya tetap terbuka setelah
                    // memilih; tutup sendiri dengan BACK (BACK pertama bisa
                    // hanya menutup keyboard dari search).
                    val row = findModelRow(nodes)
                    val provenUnselected = row != null && rowExplicitlyUnselected(row) &&
                        now - modelTappedAt >= MODEL_RETRY_WAIT_MS && modelTapCount < 2
                    if (provenUnselected) {
                        modelTapped = false
                        ArenaAutoSession.setStatus(
                            this, "Model terbukti belum terpilih, mencoba tap sekali lagi..."
                        )
                        return
                    }
                    if (now - modelTappedAt >= MODEL_SETTLE_MS &&
                        now - sheetCloseBackAt >= SHEET_CLOSE_BACK_COOLDOWN_MS
                    ) {
                        sheetCloseBackAt = now
                        performGlobalAction(GLOBAL_ACTION_BACK)
                        ArenaAutoSession.setStatus(this, "Model dipilih. Menutup sheet...")
                    }
                    return
                }
                val row = findModelRow(nodes)
                val tapped = when {
                    row != null -> tapNode(row, "model-row", now)
                    isCodeModeSheet(nodes) -> tapModelRowCoordinate(nodes, now)
                    else -> false
                }
                if (tapped) {
                    pickTapAttempt++
                    modelTapCount++
                    modelTapped = true
                    modelTappedAt = now
                    ArenaAutoSession.setStatus(
                        this, "Baris model di-tap sekali. Menutup sheet..."
                    )
                }
            }
            Step.FILL -> {
                if (isSheetOpen(nodes)) {
                    // Sheet masih menutupi composer; tutup dulu, jangan isi
                    // composer di belakang sheet. BACK ber-cooldown agar
                    // tidak menutup halaman setelah sheet/keyboard tertutup.
                    if (now - sheetCloseBackAt >= SHEET_CLOSE_BACK_COOLDOWN_MS) {
                        sheetCloseBackAt = now
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                    return
                }
                val composer = findComposer(nodes) ?: return
                if (maybeHideKeyboard(composer, now)) return
                if (isPasswordNode(composer)) {
                    fail("Composer terdeteksi sebagai field password; berhenti demi keamanan. ${diagnostics()}")
                    return
                }
                if (composerContainsBlock(composer)) {
                    goto(Step.SEND, "Prompt terisi. Mencari tombol kirim...")
                    return
                }
                if (now - lastFillAt >= TAP_COOLDOWN_MS) {
                    lastFillAt = now
                    tapNode(composer, "composer", now)
                    val filled = setNodeText(composer, ArenaAutoSession.block) ||
                        composer.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    fillAttempts++
                    ArenaAutoSession.setStatus(
                        this,
                        if (filled) "Prompt ditulis, memverifikasi isi composer..."
                        else "Menulis prompt belum berhasil, mencoba lagi..."
                    )
                }
            }
            Step.SEND -> {
                val composer = findComposer(nodes)
                if (sendTapAt > 0L && composer != null && !composerContainsBlock(composer)) {
                    // Postcondition terkirim: blok prompt hilang dari composer.
                    ArenaAutoSession.finish(this, "Terkirim ke arena.ai. Cek hasilnya di Chrome.")
                    return
                }
                if (composer != null && maybeHideKeyboard(composer, now)) return
                val send = findSendButton(nodes, composer)
                if (send == null) {
                    if (now - stepStartedAt > SEND_GRACE_MS && sendTapAt == 0L) {
                        fail("Prompt sudah terisi, tapi tombol kirim tidak yakin ketemu. Tekan kirim manual ya. ${diagnostics()}")
                    }
                    return
                }
                if (tapNode(send, "send-button", now)) {
                    sendTapAt = now
                    ArenaAutoSession.setStatus(this, "Tombol kirim di-tap. Memverifikasi terkirim...")
                }
            }
        }
    }

    private fun goto(next: Step, message: String) {
        // Goto ke langkah yang sama tidak boleh memperpanjang deadline:
        // itu menyembunyikan macet tanpa kemajuan.
        if (next == step) {
            ArenaAutoSession.setStatus(this, message)
            return
        }
        step = next
        stepStartedAt = System.currentTimeMillis()
        stepDeadline = stepStartedAt + STEP_TIMEOUT_MS
        lastTapStep = null
        lastTapAt = 0L
        ArenaAutoSession.setStatus(this, message)
    }

    private fun fail(message: String) {
        ArenaAutoSession.finish(this, message)
    }

    private fun timeoutMessage(): String =
        if (step == Step.SELECT_CODE_MODE) {
            "Tab mode code (</>) tidak terverifikasi terbuka (percobaan: $codeTapAttempt, " +
                "strategi terakhir: $lastCodeStrategy), jadi model tidak dipilih di mode teks. " +
                "Pilih mode code + model manual di Chrome; blok prompt ada di clipboard. ${diagnostics()}"
        } else {
            "Langkah ${step.name} timeout. Lanjutkan manual di Chrome; " +
                "blok prompt ada di clipboard. ${diagnostics()}"
        }

    /** Penanda layar yang terdeteksi, tanpa menyimpan isi layar/prompt. */
    private fun describeMarkers(nodes: List<AccessibilityNodeInfo>): String {
        val marks = mutableListOf<String>()
        if (findComposer(nodes) != null) marks += "composer"
        if (findSearchField(nodes) != null) marks += "search-models"
        if (isTextModeSheet(nodes)) marks += "top-text"
        if (isCodeModeSheet(nodes)) marks += "top-code"
        if (findModelRow(nodes) != null) marks += "model-row"
        if (modelAlreadySelected(nodes)) marks += "chip-model-code"
        if (findDeselectAll(nodes) != null) marks += "deselect-all"
        return if (marks.isEmpty()) "tidak ada penanda" else marks.joinToString(",")
    }

    private fun diagnostics(): String =
        "[langkah ${step.name}; penanda: $lastMarkers; gesture: $lastGestureResult; " +
            "modelDiTap: $modelTapCount]"

    private fun composerContainsBlock(composer: AccessibilityNodeInfo): Boolean {
        val block = ArenaAutoSession.block.trim()
        if (block.isEmpty()) return false
        val text = nodeText(composer)
        if (text.isEmpty()) return false
        val probe = block.take(48)
        return text.contains(probe) || text.length >= block.length / 2
    }

    // --- tap gesture -----------------------------------------------------

    /**
     * Tap node dengan gesture sungguhan di tengah irisan bounds-nya dengan
     * layar, setelah bounds stabil dalam 2 poll berurutan. Menghormati
     * cooldown per langkah dan serialisasi gesture (gesture baru membatalkan
     * gesture yang sedang berjalan). Mengembalikan true hanya bila gesture
     * benar-benar di-dispatch; keberhasilan langkah tetap diverifikasi dari
     * perubahan layar, bukan nilai balik ini.
     */
    private fun tapNode(node: AccessibilityNodeInfo, key: String, now: Long): Boolean {
        if (gestureInFlight) return false
        if (lastTapStep == step && now - lastTapAt < TAP_COOLDOWN_MS) return false
        val rect = tapBounds(node) ?: return false
        if (!boundsStable(key, rect)) return false
        val center = visibleCenter(rect) ?: return false
        if (!gestureTap(center.first, center.second)) return false
        lastTapStep = step
        lastTapAt = now
        return true
    }

    /** Bounds yang di-tap: ancestor clickable bila masuk akal, else node. */
    private fun tapBounds(node: AccessibilityNodeInfo): Rect? {
        val nodeRect = Rect().also { node.getBoundsInScreen(it) }
        val ancestor = clickableAncestor(node)
        if (ancestor != null && ancestor !== node) {
            val ancestorRect = Rect().also { ancestor.getBoundsInScreen(it) }
            val metrics = resources.displayMetrics
            // Ancestor sebesar sheet/container bukan target; pakai node.
            if (!ancestorRect.isEmpty &&
                ancestorRect.height() < metrics.heightPixels * 0.6 &&
                ancestorRect.width() <= metrics.widthPixels
            ) {
                return ancestorRect
            }
        }
        return if (nodeRect.isEmpty) null else nodeRect
    }

    private fun boundsStable(key: String, rect: Rect): Boolean {
        val previous = stableBounds[key]
        val count = if (previous != null && previous.first == rect) previous.second + 1 else 1
        stableBounds[key] = Rect(rect) to count
        return count >= 2
    }

    /** Tengah irisan bounds dengan layar; null bila tidak terlihat. */
    private fun visibleCenter(rect: Rect): Pair<Float, Float>? {
        val metrics = resources.displayMetrics
        val visible = Rect(rect)
        if (!visible.intersect(0, 0, metrics.widthPixels, metrics.heightPixels)) return null
        if (visible.isEmpty) return null
        return visible.exactCenterX() to visible.exactCenterY()
    }

    /**
     * Tap tab kategori code "</>" di sheet model (tab kedua dari empat tab
     * sejajar: teks, code, gambar, web, di bawah Search models + kotak Tip).
     * Tiga strategi bergantian tiap percobaan, semuanya gesture tap:
     *  (a) UTAMA koordinat dari heading "Top Text Models": x=38% lebar
     *      layar, y tepat di atas heading (baris tab persis di atasnya);
     *      tidak bergantung kotak search yang bisa tidak terdeteksi,
     *  (b) node berlabel "</>"/"code" (ancestor clickable-nya),
     *  (c) heuristik baris tab (tab kedua).
     * Keberhasilan tetap hanya diakui bila "Top Code Models" muncul.
     */
    private fun tapCodeTab(nodes: List<AccessibilityNodeInfo>, now: Long): Boolean {
        if (gestureInFlight) return false
        if (lastTapStep == step && now - lastTapAt < TAP_COOLDOWN_MS) return false
        val strategy = codeTapAttempt % 3
        val tapped = when (strategy) {
            1 -> {
                lastCodeStrategy = "node berlabel"
                findLabelledCodeTab(nodes)?.let { tapNode(it, "code-tab-label", now) } ?: false
            }
            2 -> {
                lastCodeStrategy = "heuristik baris tab"
                findTabRowCodeTab(nodes)?.let { tapNode(it, "code-tab-row", now) } ?: false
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
                    val search = findSearchField(nodes)
                    if (search == null) {
                        null
                    } else {
                        Rect().also { search.getBoundsInScreen(it) }.bottom +
                            metrics.heightPixels * 0.16f
                    }
                }
                if (y == null) {
                    false
                } else if (gestureTap(metrics.widthPixels * 0.38f, y)) {
                    lastTapStep = step
                    lastTapAt = now
                    true
                } else {
                    false
                }
            }
        }
        // Hanya percobaan yang benar-benar men-tap yang menggeser strategi;
        // target yang belum ketemu/belum stabil dicoba lagi poll berikutnya.
        if (tapped) codeTapAttempt++
        return tapped
    }

    private fun gestureTap(x: Float, y: Float): Boolean {
        if (gestureInFlight) return false
        val metrics = resources.displayMetrics
        if (x <= 0f || y <= 0f || x >= metrics.widthPixels || y >= metrics.heightPixels) {
            lastGestureResult = "koordinat di luar layar"
            return false
        }
        // Stroke satu titik 120ms: tap sungguhan tanpa gerakan.
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 120L))
            .build()
        lastGestureResult = "gesture dikirim, menunggu hasil"
        gestureInFlight = true
        gestureStartedAt = System.currentTimeMillis()
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    gestureInFlight = false
                    lastGestureResult = "gesture selesai"
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    gestureInFlight = false
                    lastGestureResult = "gesture dibatalkan sistem"
                }
            },
            pollHandler
        )
        if (!dispatched) {
            gestureInFlight = false
            lastGestureResult = "dispatch gesture ditolak"
        }
        return dispatched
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
                "top text models" in label ||
                "top code models" in label ||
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

    private fun findSearchField(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        nodes.firstOrNull { node ->
            isEditable(node) && "search models" in nodeLabel(node).lowercase()
        }?.let { return it }
        nodes.firstOrNull { node ->
            "search models" in nodeLabel(node).lowercase()
        }?.let { return it }
        // Di perangkat nyata label/editable kotak "Search models" bisa tidak
        // cocok sama sekali. Bila penanda sheet (Top Text/Code Models) ada,
        // kotak search adalah editable lebar di bagian atas sheet, di atas
        // heading dan bukan composer (composer berlabel ask/describe dan
        // berada di bawah sheet).
        val heading = sheetHeading(nodes) ?: return null
        val headingRect = Rect().also { heading.getBoundsInScreen(it) }
        val metrics = resources.displayMetrics
        return nodes
            .filter { node ->
                if (!isEditable(node) || isPasswordNode(node)) return@filter false
                val label = nodeLabel(node).lowercase()
                if ("ask anything" in label || "describe" in label) return@filter false
                val rect = Rect().also { node.getBoundsInScreen(it) }
                rect.width() > metrics.widthPixels * 0.5 &&
                    rect.bottom <= headingRect.top &&
                    rect.top > metrics.heightPixels * 0.2
            }
            .maxByOrNull { node -> Rect().also { node.getBoundsInScreen(it) }.top }
    }

    private fun sheetHeading(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? =
        nodes.firstOrNull { node ->
            val label = nodeLabel(node).lowercase()
            "top text models" in label || "top code models" in label
        }

    /**
     * Sheet model terbuka bila salah satu penandanya ada. Kotak search saja
     * tidak cukup: di perangkat nyata labelnya bisa tidak terdeteksi padahal
     * sheet jelas terbuka (penanda top-text), dan langkah tidak boleh macet
     * menunggu search field.
     */
    private fun isSheetOpen(nodes: List<AccessibilityNodeInfo>): Boolean =
        findSearchField(nodes) != null || isTextModeSheet(nodes) || isCodeModeSheet(nodes)

    private fun modelAlreadySelected(nodes: List<AccessibilityNodeInfo>): Boolean {
        val model = ArenaAutoSession.model
        if (model.isBlank()) return true
        // Nama model tampil di bar composer (bukan di sheet daftar model).
        if (isSheetOpen(nodes)) return false
        // Chip composer mode code menampilkan "</>" + nama model; tanpa
        // penanda code, model yang sama di mode teks tidak boleh dilewati.
        val codeChip = nodes.any { "</>" in nodeLabel(it) }
        val normalized = normalizeForMatch(model)
        return codeChip && nodes.any { node ->
            !isEditable(node) && normalized in normalizeForMatch(nodeLabel(node))
        }
    }

    private fun isCodeModeSheet(nodes: List<AccessibilityNodeInfo>): Boolean =
        nodes.any { "top code models" in nodeLabel(it).lowercase() }

    private fun isTextModeSheet(nodes: List<AccessibilityNodeInfo>): Boolean =
        nodes.any { "top text models" in nodeLabel(it).lowercase() }

    private fun findLabelledCodeTab(
        nodes: List<AccessibilityNodeInfo>
    ): AccessibilityNodeInfo? {
        val metrics = resources.displayMetrics
        val searchRect = findSearchField(nodes)?.let { Rect().also { r -> it.getBoundsInScreen(r) } }
        val headingRect = sheetHeading(nodes)?.let { Rect().also { r -> it.getBoundsInScreen(r) } }
        if (searchRect == null && headingRect == null) return null
        val minTop = searchRect?.bottom?.minus(20)
            ?: (headingRect!!.top - metrics.heightPixels * 0.25).toInt()
        return nodes.firstOrNull { node ->
            val label = nodeLabel(node).lowercase()
            val rect = Rect().also { node.getBoundsInScreen(it) }
            ("</>" in label || label == "code" || "code models" in label) &&
                clickableAncestor(node) != null &&
                rect.top >= minTop &&
                (headingRect == null || rect.bottom <= headingRect.top + 20)
        }
    }

    private fun findTabRowCodeTab(
        nodes: List<AccessibilityNodeInfo>
    ): AccessibilityNodeInfo? {
        val metrics = resources.displayMetrics
        val searchRect = findSearchField(nodes)?.let { Rect().also { r -> it.getBoundsInScreen(r) } }
        val headingRect = sheetHeading(nodes)?.let { Rect().also { r -> it.getBoundsInScreen(r) } }
        if (searchRect == null && headingRect == null) return null
        // Baris tab: di bawah kotak search, atau tepat di atas heading.
        val minTop = searchRect?.bottom
            ?: (headingRect!!.top - metrics.heightPixels * 0.25).toInt()
        val maxTop = headingRect?.top
            ?: (searchRect!!.bottom + metrics.heightPixels * 0.35).toInt()
        val candidates = nodes.filter { node ->
            if (!node.isClickable || !node.isEnabled) return@filter false
            val label = nodeLabel(node)
            if (label.length > 2) return@filter false
            val rect = Rect().also { node.getBoundsInScreen(it) }
            rect.width() > metrics.widthPixels * 0.15 &&
                rect.height() in 60..300 &&
                rect.top > minTop &&
                rect.top < maxTop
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

    /** Normalisasi untuk pencocokan longgar: huruf kecil, hanya alfanumerik. */
    private fun normalizeForMatch(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Baris model di sheet daftar code. Pencocokan longgar (normalisasi
     * huruf kecil, buang spasi/tanda hubung, contains) karena teks node
     * baris model di perangkat nyata tidak persis sama dengan nama model
     * (letter-spacing/font mono), sehingga penanda model-row tidak pernah
     * muncul dengan pencocokan persis. Node editable dikecualikan (kotak
     * search), diutamakan yang di bawah heading dan berlabel terpendek
     * (bukan kontainer daftar yang memuat semua nama model), tetapi tidak
     * gagal hanya karena bounds heading.
     */
    private fun findModelRow(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val model = normalizeForMatch(ArenaAutoSession.model)
        if (model.isBlank() || !isSheetOpen(nodes)) return null
        val headingRect = sheetHeading(nodes)?.let { Rect().also { r -> it.getBoundsInScreen(r) } }
        val candidates = nodes.filter { node ->
            !isEditable(node) && model in normalizeForMatch(nodeLabel(node))
        }
        if (candidates.isEmpty()) return null
        val belowHeading = if (headingRect == null) candidates else candidates.filter { node ->
            Rect().also { node.getBoundsInScreen(it) }.top >= headingRect.bottom - 20
        }
        val pool = belowHeading.ifEmpty { candidates }
        return pool.minWithOrNull(
            compareBy<AccessibilityNodeInfo> { nodeLabel(it).length }
                .thenBy { Rect().also { r -> it.getBoundsInScreen(r) }.top }
        )
    }

    /**
     * Tap koordinat baris model di sheet Top Code Models: x=40% lebar,
     * y di bawah heading yang terlihat. Setelah search terisi model tujuan
     * adalah baris pertama hasil search; tanpa search baris kedua setelah
     * Max. Tap hanya sekali (anti-deselect); retry hanya bila baris
     * terbukti belum terpilih dari state node.
     */
    private fun tapModelRowCoordinate(nodes: List<AccessibilityNodeInfo>, now: Long): Boolean {
        if (gestureInFlight) return false
        if (lastTapStep == step && now - lastTapAt < TAP_COOLDOWN_MS) return false
        val heading = nodes.firstOrNull {
            "top code models" in nodeLabel(it).lowercase()
        } ?: return false
        val metrics = resources.displayMetrics
        val headingRect = Rect().also { heading.getBoundsInScreen(it) }
        // Hasil search: model tujuan baris pertama di bawah heading.
        // Tanpa search: baris kedua setelah Max.
        val offsets = if (searchFilledAt > 0L) {
            listOf(0.06f, 0.085f, 0.04f)
        } else {
            listOf(0.11f, 0.085f, 0.135f, 0.06f)
        }
        val offset = offsets[pickTapAttempt % offsets.size]
        val y = headingRect.bottom + metrics.heightPixels * offset
        if (!gestureTap(metrics.widthPixels * 0.40f, y)) return false
        lastTapStep = step
        lastTapAt = now
        return true
    }

    /**
     * Keyboard dari kotak search bisa tetap terbuka setelah sheet tertutup
     * dan menutupi composer/tombol kirim. Bila composer berada jauh di
     * bawah layar (tertutup keyboard), tekan BACK sekali per cooldown
     * untuk menyembunyikan keyboard. BACK saat keyboard terbuka tidak
     * keluar halaman; syarat posisi composer menjaga agar BACK tidak
     * ditekan saat keyboard sebenarnya sudah tertutup.
     */
    private fun maybeHideKeyboard(composer: AccessibilityNodeInfo, now: Long): Boolean {
        val metrics = resources.displayMetrics
        val rect = Rect().also { composer.getBoundsInScreen(it) }
        val obscured = rect.centerY() > metrics.heightPixels * 0.62f
        if (!obscured) return false
        if (now - keyboardBackAt < KEYBOARD_BACK_COOLDOWN_MS) return true
        keyboardBackAt = now
        performGlobalAction(GLOBAL_ACTION_BACK)
        ArenaAutoSession.setStatus(this, "Menutup keyboard agar composer terlihat...")
        return true
    }

    private fun findDeselectAll(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? =
        nodes.firstOrNull { node ->
            !isEditable(node) && "deselect all" in nodeLabel(node).lowercase()
        }

    /**
     * True hanya bila state node secara eksplisit menunjukkan baris belum
     * terpilih (checked/selected false pada node yang memang checkable).
     * State yang tidak terekspos bukan bukti belum terpilih, jadi tidak
     * boleh memicu tap ulang yang bisa men-deselect.
     */
    private fun rowExplicitlyUnselected(row: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = row
        var depth = 0
        while (current != null && depth < 4) {
            if (current.isCheckable) return !current.isChecked
            current = current.parent
            depth++
        }
        return false
    }

    private fun findModelButton(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        findExactText(nodes, "Model")?.let { return it }
        val hints = listOf("claude", "sonnet", "gpt", "gemini", "mimo", "kimi", "max")
        return nodes.firstOrNull { node ->
            val label = nodeLabel(node).lowercase()
            label.isNotBlank() && hints.any { it in label } &&
                !isSheetOpen(nodes)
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
        private const val POLL_INTERVAL_MS = 300L
        private const val PROCESS_THROTTLE_MS = 200L
        private const val TAP_COOLDOWN_MS = 1_200L
        private const val GESTURE_STUCK_MS = 2_000L
        private const val KEYBOARD_BACK_COOLDOWN_MS = 3_000L
        private const val DESELECT_SETTLE_MS = 1_500L
        private const val DESELECT_WAIT_MS = 4_000L
        private const val SEARCH_WAIT_MS = 6_000L
        private const val SEARCH_ROW_WAIT_MS = 8_000L
        private const val MODEL_SETTLE_MS = 1_200L
        private const val MODEL_RETRY_WAIT_MS = 3_000L
        private const val SHEET_CLOSE_BACK_COOLDOWN_MS = 1_500L
        private const val MAX_NODES = 900
        private val CHROME_PACKAGES = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary"
        )
    }
}
