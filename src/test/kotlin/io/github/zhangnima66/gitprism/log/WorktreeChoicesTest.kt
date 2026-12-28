package io.github.zhangnima66.gitprism.log

import io.github.zhangnima66.gitprism.git.GitRootClassification
import io.github.zhangnima66.gitprism.git.GitRootKind
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorktreeChoicesTest {
    private val repo = Path.of("/projects/app")
    private val main = GitRootClassification(repo, GitRootKind.PRIMARY, repo.resolve(".git"))
    private fun linked(path: String) = GitRootClassification(Path.of(path), GitRootKind.LINKED, main.commonDir)

    @Test
    fun `single root and unrelated repositories do not show the filter`() {
        val other = GitRootClassification(Path.of("/other"), GitRootKind.PRIMARY, Path.of("/other/.git"))
        assertTrue(worktreeChoices(listOf(main)).isEmpty())
        assertTrue(worktreeChoices(listOf(main, other)).isEmpty())
        assertTrue(worktreeChoices(listOf(linked("/x/app"), other)).isEmpty())
    }

    @Test
    fun `primary is first and duplicate project names use parent directory`() {
        val codex = linked("/.codex/worktrees/a714/app")
        val task = linked("/.claude/worktrees/feature")
        val choices = worktreeChoices(listOf(codex, task, main))
        assertEquals(repo, choices.keys.first())
        assertEquals("primary", choices[repo])
        assertEquals("a714", choices[codex.path])
        assertEquals("feature", choices[task.path])
    }

    @Test
    fun `longer paths resolve duplicate short labels even without a mapped primary`() {
        val roots = listOf(linked("/one/a714/app"), linked("/two/a714/app"))
        assertEquals(setOf("one/a714", "two/a714"), worktreeChoices(roots).values.toSet())
    }

    @Test
    fun `only participating repositories are listed and their primary labels are distinct`() {
        val second = GitRootClassification(Path.of("/other/app"), GitRootKind.PRIMARY, Path.of("/other/app/.git"))
        val unrelated = GitRootClassification(Path.of("/lib"), GitRootKind.PRIMARY, Path.of("/lib/.git"))
        val roots = listOf(main, linked("/a/app"), second, linked("/b/app").copy(commonDir = second.commonDir), unrelated)
        val choices = worktreeChoices(roots)
        assertEquals(4, choices.values.toSet().size)
        assertTrue(choices.getValue(repo).endsWith(" · primary"))
        assertTrue(choices.getValue(second.path).endsWith(" · primary"))
        assertTrue(unrelated.path !in choices)
    }

    @Test
    fun `a generated parent alias cannot shadow another worktree or the primary`() {
        val roots = listOf(main, linked("/x/feature/app"), linked("/x/feature"), linked("/y/primary"), linked("/y/main"))
        val choices = worktreeChoices(roots)
        assertEquals(roots.size, choices.values.toSet().size)
        assertEquals("main", choices[Path.of("/y/main")])
        assertEquals("primary", choices[repo])
    }

    @Test
    fun `detached head is identified by a short revision and branch takes precedence`() {
        assertEquals("Detached HEAD · 12345678", branchLabel(null, "123456789abc"))
        assertEquals("feature/test", branchLabel("feature/test", "123456789abc"))
        assertEquals("无提交", branchLabel(null, null))
    }
}
