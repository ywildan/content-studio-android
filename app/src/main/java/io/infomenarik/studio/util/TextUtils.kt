package io.infomenarik.studio.util

import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

fun String.sha256(): String {
    if (isEmpty()) return ""
    val digest = MessageDigest.getInstance("SHA-256")
    return digest.digest(toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

fun String.wordCount(): Int =
    trim().split(Regex("\\s+")).count { it.isNotBlank() }

fun String.estimatedSeconds(): Int =
    (wordCount() / 2.4).roundToInt()

fun slugify(input: String): String {
    val slug = input.lowercase(Locale.US)
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .take(60)
    return slug.ifBlank { "project" }
}

fun sanitizeFileName(input: String): String {
    val name = input.replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "-").trim()
    return name.ifBlank { "file" }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes > 0 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "0 KB"
}

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val minutes = total / 60
    val seconds = total % 60
    return "%d:%02d".format(Locale.US, minutes, seconds)
}

fun stripLeadingVoLink(prompt: String): String {
    var result = prompt.trim()
    repeat(2) {
        result = result.replace(
            Regex("^(?i)\\s*link\\s+vo(?:\\s*[12])?\\s*:[^\\n]*\\n?"),
            ""
        ).trim()
    }
    return result
}

const val DEFAULT_LINK_SUFFIX = "eksekusi perintah yang ada di link tersebut"

fun buildLinkMessage(link: String, suffix: String): String {
    val cleanLink = link.trim()
    if (cleanLink.isBlank()) return ""
    val extra = suffix.trim()
    return if (extra.isBlank()) cleanLink else "$cleanLink $extra"
}

fun buildArenaBlock(voLink: String, masterPrompt: String): String =
    buildArenaBlock(voLink, "", masterPrompt)

fun buildArenaBlock(voLink1: String, voLink2: String, masterPrompt: String): String {
    val link1 = voLink1.trim()
    val link2 = voLink2.trim()
    val prompt = stripLeadingVoLink(masterPrompt)
        .replace("{{VO_LINK_1}}", link1)
        .replace("{{VO_LINK_2}}", link2)
        .replace("{{VO_LINK}}", link1)
        .trim()
    return when {
        link1.isNotBlank() && link2.isNotBlank() ->
            "link vo 1:$link1\nlink vo 2:$link2\n\n$prompt"
        link1.isNotBlank() -> "link vo:$link1\n\n$prompt"
        link2.isNotBlank() -> "link vo 2:$link2\n\n$prompt"
        else -> prompt
    }
}

/**
 * Paket order publik Neuraly Studio tidak boleh diproses auto Content Studio
 * (auto ini hanya untuk kiriman pribadi ChatGPT lewat PromptDrop).
 * Penanda eksplisit dari server, plus pola legacy kuat paket lama.
 */
fun isNeuralyStudioPackage(title: String, master: String): Boolean {
    val text = "$title\n$master"
    if (Regex("(?im)^\\s*SUMBER:\\s*NEURALY_STUDIO_ORDER\\b").containsMatchIn(text)) return true
    if (Regex("(?i)PAKET\\s+(ORDER|BUAT\\s+ULANG)\\s+NEURALY\\s+STUDIO\\s+NS-\\d+").containsMatchIn(text)) return true
    if (Regex("(?i)studio\\.neuraly\\.web\\.id/api/orders/NS-\\d+(/revisions/[^/\\s\"']+)?/result").containsMatchIn(text)) return true
    return false
}
