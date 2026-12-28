package io.github.zhangnima66.gitprism.log

import com.intellij.testFramework.LightVirtualFile
import com.intellij.vcs.log.VcsLogFilterCollection.BRANCH_FILTER
import com.intellij.vcs.log.VcsLogFilterCollection.DATE_FILTER
import com.intellij.vcs.log.VcsLogFilterCollection.RANGE_FILTER
import com.intellij.vcs.log.VcsLogFilterCollection.REVISION_FILTER
import com.intellij.vcs.log.VcsLogFilterCollection.ROOT_FILTER
import com.intellij.vcs.log.VcsLogFilterCollection.TEXT_FILTER
import com.intellij.vcs.log.visible.filters.VcsLogFilterObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WorktreeFilterTest {
    private val primary = LightVirtualFile("primary")
    private val linked = LightVirtualFile("linked")
    private val dates = VcsLogFilterObject.fromDates(100L, 200L)
    private val text = VcsLogFilterObject.fromPattern("fix", false, false)
    private val initial = VcsLogFilterObject.collection(
        VcsLogFilterObject.fromBranch("test"), VcsLogFilterObject.fromRoot(primary), dates, text,
    )

    @Test
    fun `selection follows checked out branch without mutating another tab`() {
        val selected = initial.withWorktree(linked, "feat/room", null)
        assertEquals(listOf("feat/room"), selected[BRANCH_FILTER]?.textPresentation?.toList())
        assertEquals(linked, selected[ROOT_FILTER]?.roots?.single())
        assertSame(dates, selected[DATE_FILTER])
        assertSame(text, selected[TEXT_FILTER])
        assertTrue(initial[BRANCH_FILTER]!!.matches("test"))
        assertEquals(primary, initial[ROOT_FILTER]?.roots?.single())
        val back = selected.withWorktree(primary, "test", null)
        assertTrue(back[BRANCH_FILTER]!!.matches("test"))
    }

    @Test
    fun `detached revision replaces ranges and is removed on next selection`() {
        val hash = "1234567890abcdef1234567890abcdef12345678"
        val range = VcsLogFilterObject.collection(VcsLogFilterObject.fromRange("old", "new"))
        val detached = range.withWorktree(linked, null, hash)
        assertNull(detached[RANGE_FILTER])
        assertNull(detached[BRANCH_FILTER])
        val head = detached[REVISION_FILTER]!!.heads.single()
        assertEquals(linked, head.root)
        assertEquals(hash, head.hash.asString())
        assertNull(detached.withWorktree(primary, "test", null)[REVISION_FILTER])
        assertSame(detached[REVISION_FILTER], detached.withWorktree(null)[REVISION_FILTER])
    }

    @Test
    fun `clear removes only the root and preserves the current branch dates and search`() {
        val cleared = initial.withWorktree(null)
        assertSame(initial[BRANCH_FILTER], cleared[BRANCH_FILTER])
        assertNull(cleared[ROOT_FILTER])
        assertSame(dates, cleared[DATE_FILTER])
        assertSame(text, cleared[TEXT_FILTER])
    }

    @Test
    fun `clear preserves a branch supplied by the worktree and a manually selected range`() {
        val selected = initial.withWorktree(linked, "feat/room")
        assertSame(selected[BRANCH_FILTER], selected.withWorktree(null)[BRANCH_FILTER])
        val range = VcsLogFilterObject.fromRange("old", "new")
        val manual = VcsLogFilterObject.collection(range, VcsLogFilterObject.fromRoot(linked))
        val cleared = manual.withWorktree(null)
        assertSame(range, cleared[RANGE_FILTER])
        assertNull(cleared[ROOT_FILTER])
    }

    @Test
    fun `empty worktree cannot inherit a stale branch`() {
        val selected = initial.withWorktree(linked, null, null)
        assertNull(selected[BRANCH_FILTER])
        assertNull(selected[REVISION_FILTER])
        assertEquals(linked, selected[ROOT_FILTER]?.roots?.single())
    }
}
