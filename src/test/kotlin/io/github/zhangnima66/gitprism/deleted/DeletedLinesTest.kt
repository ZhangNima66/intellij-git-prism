package io.github.zhangnima66.gitprism.deleted

import kotlin.test.*

class DeletedLinesTest {
    private val sha = "f".repeat(40)
    private fun diff(vararg body: String): List<Deletion> {
        val old = body.count { !it.startsWith("+") }
        val new = body.count { !it.startsWith("-") }
        return parsePage(listOf("commit:$sha 1742358179 Jane Smith", "subject:删除飘屏",
            "diff --git a/Demo.kt b/Demo.kt", "--- a/Demo.kt", "+++ b/Demo.kt",
            "@@ -1,$old +1,$new @@ method") + body).deletions
    }

    @Test
    fun oneHunkMayContainSeveralChangesButOnlyPureDeletionsAreKept() {
        val changes = diff(" before()", "-// 说明", "-    call()", " middle()", "-old()", "+new()",
            " anchor()", "-   ", " retained()", "-import java.util.List;", " member()", "-again()", " end()")
        assertEquals(listOf(2, 11), changes.map { it.oldStart })
        assertEquals(listOf("// 说明", "    call()"), changes.first().lines)
        assertEquals("Jane Smith", changes.first().commit.author)
        assertEquals("删除飘屏", changes.first().commit.subject)
        assertEquals(listOf(1, 6), locate(changes, "before()\nmiddle()\nnew()\nanchor()\nretained()\nmember()\nend()").map { it.gap })
    }

    @Test
    fun importCleanupInTheSameBlockShouldNotShiftPreviousBlameToTheWrongLine() {
        val change = diff(" package test", "-import com.example.Unused;", "-", "-// 业务说明",
            "-private fun expired() {}", " class Demo").single()
        assertEquals(listOf("// 业务说明", "private fun expired() {}"), change.lines)
        assertEquals(4, change.oldStart)
        assertTrue("4,+2" in previousArguments(change, "Demo.kt"))
        assertTrue(diff(" class Demo", "-import com.example.Unused;", "-", " end()").isEmpty())
    }

    @Test
    fun findsTheGapAfterLineShiftsAndAnAdjacentEditWithoutUsingHistoricalLineNumbers() {
        val removed = diff(" fun upCharmLevel() {", "     clearCache()", "     oldLevel()", "-    show()",
            " ", "     // 发送消息", "     send()", " }")
        val current = "newField\n\nfun upCharmLevel() {\n  clearCache()\n  newLevel()\n\n  // 发送消息\n  send()\n}"
        assertEquals(5, locate(removed, current).single().gap)
        assertEquals(6, locate(removed, "// unsaved\n$current").single().gap)
    }

    @Test
    fun ambiguousMissingAndRestoredContextsRemainInHistoryWithoutAnInlineMarker() {
        val removed = diff(" begin()", "-run()", " end()")
        for (current in listOf("begin()\nend()\nbegin()\nend()", "nothing()", "begin()\nrun()\nend()", "begin()\nother()"))
            assertNull(locate(removed, current).single().gap, current)
        assertNull(locate(diff(" {", "-removed", " }"), "{\n}").single().gap)
        val restored = diff(" begin()", "-run()", " finish()", " finish()")
        assertNull(locate(restored, "begin()\nrun()\nfinish()\nfinish()").single().gap)
    }

    @Test
    fun handlesBothFileEdgesAndDoesNotConfusePatchLikeSourceWithMetadata() {
        val removed = diff("--- title", " first", " last", "-@@ -1,2 +1 @@")
        assertEquals(listOf("-- title", "@@ -1,2 +1 @@"), removed.map { it.lines.single() })
        assertEquals(listOf(0, 2), locate(removed, "first\nlast\n").map { it.gap })
        assertNull(locate(diff("-gone"), "").single().gap)
    }

    @Test
    fun separateCommitsAtOneGapAreKeptNewestFirstAndPagingCountsFileChanges() {
        val history = (1..21).flatMap { listOf("commit:$sha 1742358179 Jane", "subject:change $it",
            "diff --git a/f b/f", "@@ -5,3 +5,2 @@", " left", "-old$it", " right") }
        val page = parsePage(history)
        assertTrue(page.more)
        assertEquals(20, page.count)
        val group = locate(page.deletions, "left\nright").groupBy { it.gap }.getValue(1)
        assertEquals(20, group.size)
        assertEquals("change 1", group.first().deletion.commit.subject)
        assertEquals("change 20", group.last().deletion.commit.subject)
    }

    @Test
    fun stopsAtFileCreationAndRejectsTruncatedHunks() {
        val input = listOf("commit:$sha 1742358179 Jane", "subject:add", "diff --git a/f b/f",
            "new file mode 100644", "@@ -0,0 +1 @@", "+new",
            "commit:$sha 1742358179 Jane", "subject:older", "@@ -1 +0,0 @@", "-older")
        val page = parsePage(input)
        assertEquals(1, page.count)
        assertFalse(page.more)
        assertTrue(page.deletions.isEmpty())
        assertFailsWith<IllegalArgumentException> { parsePage(input.take(3) + listOf("@@ -1,3 +1,2 @@", "-bad")) }
        assertFailsWith<IllegalArgumentException> { parsePage(input.take(1)) }
        assertFailsWith<IllegalArgumentException> { parsePage(listOf("commit:$sha ${Long.MAX_VALUE} Jane", "subject:bad date")) }
    }
}
