package io.github.zhangnima66.gitprism.blame

import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlameCacheTest {
    private val cache = BlameCache("/repo/Example.java", 42, "abc")
    private val value = BlameLine("Author", 1000, "Subject")

    @Test
    fun onlyMatchesTheSameFileDocumentVersionAndHead() {
        assertTrue(cache.matches("/repo/Example.java", 42, "abc"))
        assertFalse(cache.matches("/other/Example.java", 42, "abc"))
        assertFalse(cache.matches("/repo/Example.java", 43, "abc"))
        assertFalse(cache.matches("/repo/Example.java", 42, "def"))
    }

    @Test
    fun keepsTheHundredMostRecentlyAccessedLines() {
        repeat(100) { cache[it] = value.copy(subject = it.toString()) }
        assertEquals("0", cache[0]?.subject)
        cache[100] = value
        assertNull(cache[1])
        assertEquals("0", cache[0]?.subject)
        assertEquals(value, cache[100])
    }

    @Test
    fun cachedBlameIsFormattedAgainOnTheNextCalendarDay() {
        val now = ZonedDateTime.parse("1970-01-01T23:59:00Z")
        cache[1] = value
        assertEquals("Author, Today 00:16 • Subject", cache[1]?.text(now))
        assertEquals("Author, Yesterday 00:16 • Subject", cache[1]?.text(now.plusMinutes(1)))
    }
}
