package io.github.zhangnima66.gitprism.blame

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val clockTime = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val maxAuthorTime = LocalDateTime.MAX.toEpochSecond(ZoneOffset.MAX)

internal fun parseAuthorTime(value: String?): Long? = value?.toLongOrNull()?.takeIf { it in 0..maxAuthorTime }

internal fun blameArguments(line: Int, path: String) = listOf(
    "--line-porcelain", "--encoding=UTF-8", "-L", "${line + 1},${line + 1}", "--contents", "-", "--", path,
)

internal data class BlameLine(val author: String, val time: Long?, val subject: String) {
    fun text(now: ZonedDateTime = ZonedDateTime.now()): String {
        if (time == null) return "You • Uncommitted changes"
        val authored = Instant.ofEpochSecond(time).atZone(now.zone)
        val today = now.toLocalDate()
        val date = when (val day = authored.toLocalDate()) {
            today -> "Today ${authored.format(clockTime)}"
            today.minusDays(1) -> "Yesterday ${authored.format(clockTime)}"
            else -> day.toString()
        }
        return clipBlame("$author, $date • $subject", 120)
    }
}

private val revision = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

internal fun parseBlame(output: List<String>): BlameLine? {
    val hash = output.firstOrNull()?.substringBefore(' ') ?: return null
    if (!revision.matches(hash)) return null
    if (hash.all { it == '0' }) return BlameLine("You", null, "")
    fun field(key: String) = output.firstOrNull { it.startsWith("$key ") }?.substringAfter(' ')?.trim()
    val author = field("author")?.takeIf { it.isNotBlank() } ?: return null
    val seconds = parseAuthorTime(field("author-time")) ?: return null
    return BlameLine(author, seconds, field("summary") ?: return null)
}

internal fun clipBlame(text: String, limit: Int): String {
    if (text.length <= limit) return text
    if (limit <= 0) return ""
    var end = limit - 1
    if (end > 0 && text[end - 1].isHighSurrogate()) end--
    return text.take(end) + "…"
}
