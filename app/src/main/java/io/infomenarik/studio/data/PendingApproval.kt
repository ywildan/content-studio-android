package io.infomenarik.studio.data

import java.util.Locale

/**
 * Entri PromptDrop yang sudah masuk inbox tetapi belum diputuskan Yusuf.
 * Isi master/narator ikut disimpan supaya popup tetap muncul dan keputusan
 * tetap bisa diambil sesudah aplikasi ditutup, tanpa generate apa pun dulu.
 */
data class PendingApproval(
    val entryId: String,
    val title: String,
    val createdAt: String = "",
    val updatedAt: String = "",
    val source: String = "",
    val videoFormat: String = "short",
    val master: String = "",
    val narator: String = "",
    val naratorBatch2: String = "",
    val error: String = "",
    val queuedAt: Long = System.currentTimeMillis()
) {
    val isLongVideo: Boolean
        get() = videoFormat.equals("long", ignoreCase = true) || naratorBatch2.isNotBlank()

    val canGenerate: Boolean
        get() = error.isBlank() && master.isNotBlank() && narator.isNotBlank() &&
            (!isLongVideo || naratorBatch2.isNotBlank())
}

fun normalizeApprovalTitle(title: String): String =
    title.lowercase(Locale.US)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

/**
 * Gabungkan entri baru ke antrean persetujuan tanpa mengubah urutan masuk.
 * Entri yang sudah diproses/diputuskan atau sudah mengantre tidak didobel.
 */
fun mergeApprovalQueue(
    current: List<PendingApproval>,
    incoming: List<PendingApproval>,
    decidedIds: Set<String>
): List<PendingApproval> {
    val seen = current.map { it.entryId }.toMutableSet()
    val merged = current.toMutableList()
    for (item in incoming) {
        if (item.entryId.isBlank() || item.entryId in decidedIds || item.entryId in seen) continue
        seen.add(item.entryId)
        merged.add(item)
    }
    return merged
}

/** Keputusan persisten: ID yang diterima/ditolak masuk daftar processed. */
fun recordApprovalDecision(decidedIds: Collection<String>, entryId: String): List<String> {
    val ordered = decidedIds.filter { it.isNotBlank() }.distinct().toMutableList()
    ordered.remove(entryId)
    ordered.add(entryId)
    return if (ordered.size <= 1000) ordered else ordered.takeLast(1000)
}

fun removeApproval(
    queue: List<PendingApproval>,
    entryId: String
): List<PendingApproval> = queue.filterNot { it.entryId == entryId }

fun duplicateTitleMatches(
    approval: PendingApproval,
    queue: List<PendingApproval>,
    projectTitles: List<Pair<String, String>>,
    jobTitles: List<Pair<String, String>>
): List<String> {
    val normalized = normalizeApprovalTitle(approval.title)
    if (normalized.isBlank()) return emptyList()
    val matches = mutableListOf<String>()
    queue.filter {
        it.entryId != approval.entryId && normalizeApprovalTitle(it.title) == normalized
    }.forEach { matches.add("entri ${it.entryId} juga menunggu persetujuan") }
    projectTitles.filter { normalizeApprovalTitle(it.second) == normalized }
        .forEach { matches.add("project ${it.first}") }
    jobTitles.filter { normalizeApprovalTitle(it.second) == normalized }
        .forEach { matches.add(it.first) }
    return matches.distinct()
}
