package io.github.zhangnima66.gitprism.browser

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.events.*
import com.intellij.testFramework.LightVirtualFile
import io.github.zhangnima66.gitprism.log.WorktreeStyle
import kotlin.test.*

class WorktreeBrowserTest {
    private val primary = LightVirtualFile("app")
    private val nested = LightVirtualFile("app/.claude/worktrees/task")
    private val sibling = LightVirtualFile("outside/task")
    private val roots = linkedMapOf<VirtualFile, WorktreeStyle>(
        primary to WorktreeStyle("primary", 1),
        nested to WorktreeStyle("task", 3),
        sibling to WorktreeStyle("outside/task", 5),
    )

    @Test
    fun opensAnotherRootAndKeepsItOnReorderOrRename() {
        val state = BrowserState(primary.path)
        state.update(roots)
        assertEquals<VirtualFile?>(nested, state.selected)
        state.select(sibling)
        state.update(roots.entries.reversed().associate { it.key to WorktreeStyle("new", it.value.slot) })
        assertEquals<VirtualFile?>(sibling, state.selected)
        state.select(LightVirtualFile("stale"))
        assertEquals<VirtualFile?>(sibling, state.selected)
    }

    @Test
    fun retainsExpandedDirectoriesPerRootAndForgetsRemovedRoots() {
        val state = BrowserState(primary.path)
        val dir = LightVirtualFile("app/.claude/worktrees/task/docs")
        state.update(roots)
        state.expanded.add(dir)
        state.select(sibling)
        assertTrue(state.expanded.isEmpty())
        state.select(nested)
        assertTrue(dir in state.expanded)
        state.update(roots - nested)
        assertEquals<VirtualFile?>(sibling, state.selected)
        state.update(roots)
        state.select(nested)
        assertTrue(state.expanded.isEmpty())
        state.update(emptyMap())
        assertNull(state.selected)
    }

    @Test
    fun theWindowMayBeInsideALinkedWorktree() {
        val state = BrowserState(nested.path + "/service")
        state.update(roots)
        assertEquals<VirtualFile?>(primary, state.selected)
    }

    @Test
    fun onlyHidesTheExactProjectDirectoryWhenOptedIn() {
        val folder = "/repo/.claude/worktrees"
        assertFalse(hideClaudeFolder("/repo", folder, enabled = false))
        assertTrue(hideClaudeFolder("/repo", folder, enabled = true))
        for (path in listOf("/repo/.claude", "/repo/.claude/settings.json", "/repo/.worktrees",
            "/repo/.claude/worktrees-old", "/repo/lib/.claude/worktrees", "/other/.claude/worktrees")) {
            assertFalse(hideClaudeFolder("/repo", path, enabled = true))
        }
        assertFalse(hideClaudeFolder(null, folder, enabled = true))
    }

    @Test
    fun onlyStructuralChangesInOpenDirectoriesTriggerOneRefreshPerParent() {
        val file = object : LightVirtualFile("Example.java") {
            override fun getParent(): VirtualFile = nested
        }
        val events = listOf(
            VFileMoveEvent(null, file, sibling),
            VFileCopyEvent(null, file, primary, "copy.java"),
            VFileDeleteEvent(null, file),
            VFilePropertyChangeEvent(null, file, VirtualFile.PROP_NAME, file.name, "Example2.java"),
        )
        assertEquals(setOf<VirtualFile>(nested, sibling), changedParents(events, setOf(nested, sibling)))
        assertEquals(setOf<VirtualFile>(primary), changedParents(events, setOf(primary)))
        assertEquals(setOf<VirtualFile>(nested), changedParents(events.takeLast(1), setOf(nested)))
        assertTrue(changedParents(listOf(VFileContentChangeEvent(null, file, 1, 2)), roots.keys).isEmpty())
    }

    @Test
    fun listingShowsHiddenFilesExceptGitMetadataAndDoesNotWalkGrandchildren() {
        val folder = object : LightVirtualFile("src") {
            override fun isDirectory() = true
            override fun getChildren(): Array<VirtualFile> = error("未展开的目录不应被读取")
        }
        val files = listOf("z10", "z2", ".git", ".gitignore", ".github.txt").map(::LightVirtualFile) + folder
        assertEquals(listOf("src", ".github.txt", ".gitignore", "z2", "z10"), browserFiles(files).map { it.name })
    }
}
