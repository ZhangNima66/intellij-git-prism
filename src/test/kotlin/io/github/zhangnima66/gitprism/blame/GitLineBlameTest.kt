package io.github.zhangnima66.gitprism.blame

import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitLineBlameTest {
    private val hash = "a".repeat(40)
    private val record = listOf(
        "$hash 3 5 1", "author 李 四", "author-time 1000", "committer-time 5000",
        "summary 修复: #123 保留 空格", "boundary", "filename A.java", "\tauthor other",
    )

    @Test
    fun usesAuthorTimeAndIgnoresSourceTextAndOtherFields() {
        val line = parseBlame(record)!!
        val now = ZonedDateTime.parse("1970-01-01T12:00:00Z")
        assertEquals("李 四, Today 00:16 • 修复: #123 保留 空格", line.text(now))
        assertEquals("李 四, 1970-01-01 • 修复: #123 保留 空格", line.text(now.plusDays(2)))
        assertEquals(line, parseBlame(record.map { it.replace(hash, "b".repeat(64)) }))
    }

    @Test
    fun datesUseTheReadersLocalCalendarEvenAcrossMidnightAndNewYear() {
        val now = ZonedDateTime.parse("2026-01-01T00:02:00+08:00")
        val commit = ZonedDateTime.parse("2025-12-31T15:59:00Z")
        val line = BlameLine("Alex", commit.toEpochSecond(), "添加房间等级")
        assertEquals("Alex, Yesterday 23:59 • 添加房间等级", line.text(now))
        assertEquals("Alex, Today 15:59 • 添加房间等级", line.text(now.withZoneSameInstant(commit.zone)))
        assertEquals("Alex, 2025-12-31 • 添加房间等级", line.text(now.plusDays(1)))
    }

    @Test
    fun handlesNewContentWithoutLeakingGitPlaceholderText() {
        assertEquals("You • Uncommitted changes", parseBlame(listOf("${"0".repeat(40)} 1 1 1"))?.text())
        assertNull(parseBlame(emptyList()))
        assertNull(parseBlame(listOf("bad 1 1 1") + record.drop(1)))
        assertNull(parseBlame(record.filterNot { it.startsWith("author-time ") }))
        assertNull(parseBlame(record.filterNot { it.startsWith("author ") }))
        assertNull(parseBlame(record.map { it.replace("author-time 1000", "author-time ${Long.MAX_VALUE}") }))
    }

    @Test
    fun clipsOnlyThePresentationAndPreservesUnicode() {
        assertEquals("你好…", clipBlame("你好世界", 3))
        assertEquals("a😃…", clipBlame("a😃bcd", 4))
        assertEquals("a…", clipBlame("a😃bcd", 3))
        assertEquals("ok", clipBlame("ok", 5))
    }

    @Test
    fun onlyThe120CharacterCapShortensTheLabel() {
        val line = BlameLine("Alex", 1742358179, "添加房间等级")
        val now = ZonedDateTime.parse("2026-01-01T00:02:00+08:00")
        assertEquals("Alex, 2025-03-19 • 添加房间等级", line.text(now))
        val exact = line.copy(subject = "x".repeat(120 - line.copy(subject = "").text(now).length))
        assertEquals(120, exact.text(now).length)
        assertTrue(exact.text(now).endsWith("x"))
        assertEquals(exact.text(now).dropLast(1) + "…", exact.copy(subject = "x".repeat(2000)).text(now))
    }

    @Test
    fun usesOneBasedNumbersAndTreatsFileAsOnePath() {
        assertEquals(listOf("--line-porcelain", "--encoding=UTF-8", "-L", "6,6",
            "--contents", "-", "--", "src/中文 文件.kt"), blameArguments(5, "src/中文 文件.kt"))
    }
}
