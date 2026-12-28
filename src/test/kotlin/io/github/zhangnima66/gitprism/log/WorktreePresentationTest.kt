package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.vcs.LocalFilePath
import git4idea.GitWorkingTree
import io.github.zhangnima66.gitprism.git.GitRootClassification
import io.github.zhangnima66.gitprism.git.GitRootKind
import java.awt.Insets
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WorktreePresentationTest {
    private val main = GitRootClassification(Path.of("/projects/app"), GitRootKind.PRIMARY, Path.of("/projects/app/.git"))
    private fun linked(path: String) = GitRootClassification(Path.of(path), GitRootKind.LINKED, main.commonDir)

    @Test
    fun `shorten dated worktrees without changing suffixes or same-name Codex parents`() {
        val names = listOf("PM-20261215-房间统计调整", "fix-20261214-修复抽奖记录-ds", "feat-20261220-日报-01",
            "room-new-user", "PM-1234-name", "PM-20261214-", "a714/app")
        val roots = names.map { linked("/tmp/$it") }
        val labels = worktreeChoices(roots + main)
        assertEquals(listOf("房间统计调整", "修复抽奖记录-ds", "日报-01", "room-new-user", "PM-1234-name",
            "PM-20261214-", "a714"), roots.map { labels[it.path] })
    }

    @Test
    fun `collisions restore date then original name before adding directories`() {
        val a = linked("/a/PM-20261215-任务")
        val b = linked("/b/PM-20261216-任务")
        val c = linked("/c/fix-20261215-任务")
        val labels = worktreeChoices(listOf(a, b, c, main))
        assertEquals("PM-20261215-任务", labels[a.path])
        assertEquals("20261216-任务", labels[b.path])
        assertEquals("fix-20261215-任务", labels[c.path])
    }

    @Test
    fun `primary leads and natural ordering follows displayed labels including numbered tasks`() {
        val two = linked("/z/feat-20261211-task2")
        val ten = linked("/a/task10")
        val codex = linked("/x/a714/app")
        val roots = listOf(ten, main, two, codex)
        assertEquals(listOf("main", "a714", "task2", "task10"), worktreeChoices(roots).values.toList())
        val styles = worktreeStyles(roots)
        assertEquals(styles, worktreeStyles(roots.reversed()))
        assertEquals(1, styles.getValue(main.path).slot)
        assertEquals(4, styles.values.map { it.slot }.distinct().size)
        val order = mutableListOf(codex.path, Path.of("/lib"), ten.path, main.path, two.path)
        orderWorktrees(order, styles) { it }
        assertEquals(listOf(main.path, Path.of("/lib"), codex.path, two.path, ten.path), order)
    }

    @Test
    fun `only real primary roots use green even when the palette wraps`() {
        val roots = (1..30).map { linked("/tmp/$it") } + linked("/tmp/main")
        val styles = worktreeStyles(roots + main)
        assertEquals(listOf(main.path), styles.filterValues { it.slot == 1 }.keys.toList())
        assertTrue(worktreeStyles(roots).values.none { it.slot == 1 })
    }

    @Test
    fun `open uses the requested absolute path and refuses current or stale entries`() {
        val target = GitWorkingTree(LocalFilePath("/x/app", true), null, false, false, false, false, null)
        val current = GitWorkingTree(LocalFilePath("/projects/app", true), null, true, true, false, false, null)
        val trees = listOf(target, current)
        assertSame(target, openTarget(Path.of("/x/app"), trees))
        assertNull(openTarget(Path.of("/y/app"), trees))
        assertNull(openTarget(main.path, trees))
        assertNull(openTarget(Path.of("/x/app"), listOf(target.copy(isPrunable = true))))
        val fromLinked = listOf(current.copy(isCurrent = false), target.copy(isCurrent = true))
        assertEquals(current.path, openTarget(main.path, fromLinked)?.path)
    }
}

class WorktreeColumnTest {
    private val main = DisplayPath(LocalFilePath("/projects/app", true), "main")
    private val short = DisplayPath(LocalFilePath("/a714/app", true), "a714")
    private val long = DisplayPath(LocalFilePath("/PM-20261215-房间统计调整", true), "房间统计调整")
    private val all = listOf(main, short, long, LocalFilePath("/lib", true))

    @Test
    fun `distribute label space evenly without growing the column on repeated measurements`() {
        val original = Insets(1, 2, 1, 2)
        val balanced = labelPadding(original, 8)
        assertEquals(Insets(1, 4, 1, 4), balanced)
        assertEquals(balanced, labelPadding(balanced, 8))
        assertEquals(Insets(1, 3, 1, 3), labelPadding(original, 7))
    }

    @Test
    fun `a single worktree measures only its displayed name even when directories share a basename`() {
        assertSame(short, pathsForWidth(all, short.path).single())
        assertSame(long, pathsForWidth(all, long.path).single())
        assertSame(main, pathsForWidth(all, main.path).single())
    }

    @Test
    fun `all roots and unknown or unrelated selections keep the original measurement set`() {
        assertSame(all, pathsForWidth(all, null))
        assertSame(all, pathsForWidth(all, "/removed"))
        assertSame(all, pathsForWidth(all, "/lib"))
    }

    @Test
    fun `only the name presented to the log renderer changes`() {
        val path = LocalFilePath("/a714/app", true)
        val display = DisplayPath(path, "a714")
        assertEquals("a714", display.name)
        assertEquals(path.path, display.path)
        assertEquals(path.presentableUrl, display.presentableUrl)
        assertEquals(path.hashCode(), display.hashCode())
        assertTrue(display.equals(path))
        assertEquals("app", path.name)
    }

    @Test
    fun `selection cannot change the dot position and names have a maximum width`() {
        assertEquals(58, nameColumnWidth(listOf("a714", "main", "房间统计调整"), 100) { it.length * 9 + 4 })
        assertEquals(100, nameColumnWidth(listOf("main", "x".repeat(200)), 100) { it.length * 10 })
    }
}
