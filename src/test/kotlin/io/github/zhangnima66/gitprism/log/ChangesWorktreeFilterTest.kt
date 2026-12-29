package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.vcs.LocalFilePath
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.SimpleContentRevision
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import kotlin.test.*

class ChangesWorktreeFilterTest {
    private val primary = LightVirtualFile("app")
    private val a = LightVirtualFile("app/.claude/worktrees/task")
    private val b = LightVirtualFile("app/.claude/worktrees/task-b")
    private val styles = linkedMapOf<VirtualFile, WorktreeStyle>(
        primary to WorktreeStyle("primary", 1),
        a to WorktreeStyle("公会分级体系", 3),
        b to WorktreeStyle("靓号券缩略图", 5),
    )

    @Test
    fun togglesInDisplayOrderAndDistinguishesNoneFromReset() {
        val all = ChangesWorktreeFilter(styles)
        assertNull(all.selected)
        val one = all.toggle(b, only = true)
        assertEquals("靓号券缩略图", one.text)
        val two = one.toggle(a)
        assertEquals("公会分级体系 +1", two.text)
        assertEquals(setOf<VirtualFile>(a, b), two.selected)
        assertEquals(all, two.toggle(primary))
        val none = one.toggle(b)
        assertEquals(emptySet(), none.selected)
        assertEquals("No roots", none.text)
        assertEquals(all, none.reset())
    }

    @Test
    fun refreshDropsOnlyMissingChoicesAndDoesNotBroadenAnExplicitSelection() {
        val all = ChangesWorktreeFilter(styles)
        val one = all.toggle(b, only = true)
        val two = one.toggle(a)
        assertEquals(setOf<VirtualFile>(a), two.refresh(styles - b).selected)
        assertNull(one.refresh(styles - b).selected)
        assertNull(one.refresh(emptyMap()).selected)
        assertEquals(emptySet(), one.toggle(b).refresh(styles - a).selected)
        assertEquals(one, one.refresh(styles - a).refresh(styles))
        assertEquals(one, one.toggle(LightVirtualFile("stale")))
    }

    private fun change(path: String, deleted: Boolean = false): ChangesBrowserNode<Change> {
        val revision = SimpleContentRevision("content", LocalFilePath(path, false), "1")
        val change = if (deleted) Change(revision, null) else Change(null, revision)
        return object : ChangesBrowserNode<Change>(change) {
            override fun isFile() = true
        }
    }

    private fun group(tag: Any) = object : ChangesBrowserNode<Any>(tag) {}.apply { markAsHelperNode() }

    @Test
    fun filtersNativeChangesAndUnversionedPathsWithoutRepositoryGrouping() {
        val root = ChangesBrowserNode.createRoot()
        val changes = group("Changes")
        val added = group(ChangesBrowserNode.UNVERSIONED_FILES_TAG)
        val kept = change("/app/.claude/worktrees/task/deleted.kt", deleted = true)
        val folder = group("src")
        folder.add(kept)
        folder.add(change("/app/.claude/worktrees/task-b/src/hidden.kt"))
        changes.add(folder)
        changes.add(change("/app/src/unrelated.kt"))
        val empty = group("other")
        empty.add(change("/app/.claude/worktrees/task-b/other.kt"))
        changes.add(empty)
        val file = LocalFilePath("/app/.claude/worktrees/task/new.sql", false)
        added.add(ChangesBrowserNode.createFilePath(file))
        added.add(ChangesBrowserNode.createFilePath(LocalFilePath("/app/new.sql", false)))
        root.add(changes)
        root.add(added)

        ChangesWorktreeFilter(styles).toggle(a, only = true).filterTree(root)

        assertSame(kept.userObject, root.allChangesUnder.single())
        assertSame(kept, folder.getChildAt(0))
        assertEquals(listOf(file), added.iterateFilePathsUnder().toList())
        assertEquals(1, changes.fileCount)
        assertEquals(1, added.fileCount)
        assertNull(empty.parent)
    }

    @Test
    fun primaryDoesNotIncludeNestedLinkedOrIndependentRepositories() {
        val root = ChangesBrowserNode.createRoot()
        val main = change("/app/main.kt")
        root.add(main)
        root.add(change("/app/.claude/worktrees/task/src/main.kt"))
        root.add(change("/app/vendor/other/src/main.kt"))
        root.add(change("/app-other/src/main.kt"))
        val filter = ChangesWorktreeFilter(styles, rootPaths = styles.keys.map { it.path } + "/app/vendor/other")
        filter.filterTree(root)
        assertEquals(4, root.childCount)
        filter.toggle(primary, only = true).filterTree(root)
        assertSame(main.userObject, root.allChangesUnder.single())
    }

    @Test
    fun popupUsesTheSameNamesOrderAndSearchableBranchesAsLog() {
        var filter = ChangesWorktreeFilter(styles)
        val popup = changesWorktreeActions({ filter }, { "branch-${it.name}" }) { filter = it }
        val actions = popup.childActionsOrStubs.map { it as ToggleAction }
        assertEquals(listOf("primary", "公会分级体系", "靓号券缩略图"), actions.map { it.templateText })
        assertEquals("branch-app", actions.first().templatePresentation.getClientProperty(ActionUtil.SECONDARY_TEXT))
        assertTrue(actions.first().synonyms.any { it.get() == "branch-app" })
        assertEquals(styles.keys.map { it.presentableUrl }, actions.map { it.templatePresentation.description })
    }

    @Test
    fun emptySelectionHidesBothSectionsButPreservesUnrelatedNativeSections() {
        val root = ChangesBrowserNode.createRoot()
        val ignored = group(ChangesBrowserNode.IGNORED_FILES_TAG)
        ignored.add(ChangesBrowserNode.createFilePath(LocalFilePath("/app/build/out", false)))
        root.add(ignored)
        val positives = group("Changes")
        positives.add(change("/app/a.kt"))
        root.add(positives)
        val files = group(ChangesBrowserNode.UNVERSIONED_FILES_TAG)
        files.add(ChangesBrowserNode.createFilePath(LocalFilePath("/app/new.txt", false)))
        root.add(files)

        ChangesWorktreeFilter(styles).toggle(primary, only = true).toggle(primary).filterTree(root)

        assertEquals(1, root.childCount)
        assertSame(ignored, root.getChildAt(0))
        assertEquals(1, ignored.fileCount)
    }
}
