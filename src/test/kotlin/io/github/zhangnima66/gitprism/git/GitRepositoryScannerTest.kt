package io.github.zhangnima66.gitprism.git

import io.github.zhangnima66.gitprism.testing.RecordingRunner
import io.github.zhangnima66.gitprism.testing.linkWorktree
import io.github.zhangnima66.gitprism.util.normalized
import io.github.zhangnima66.gitprism.util.realOrNormalized
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GitRepositoryScannerTest {

    @Test
    fun `scan primary repository returns common dir and worktrees`() {
        val repo = Files.createTempDirectory("scan-primary-api").also { it.resolve(".git").createDirectories() }
        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, ".git")
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $repo\nHEAD abc\nbranch refs/heads/main\n\n")

        val result = GitRepositoryScanner(runner).scanRepository(repo)

        assertTrue(result is RepositoryInspection.Valid)
        assertEquals(repo.resolve(".git").realOrNormalized(), (result as RepositoryInspection.Valid).commonDir)
        assertEquals(repo, result.worktrees.single().path)
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `scan primary repository turns git failure into invalid result`() {
        val repo = Files.createTempDirectory("scan-primary-invalid").also { it.resolve(".git").createDirectories() }
        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 1, "", "not a repository")

        val result = GitRepositoryScanner(runner).scanRepository(repo)

        assertTrue(result is RepositoryInspection.Invalid)
        assertEquals(repo, result.root)
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `parse block format output`() {
        val out = "worktree /a\nHEAD abc\nbranch refs/heads/main\n\nworktree /b\nprunable\nHEAD def\n\n"
        val r = GitWorktreeListParser.parse(out)
        assertEquals(2, r.size)
        assertFalse(r[0].prunable)
        assertTrue(r[1].prunable)
    }

    @Test
    fun `parse null-terminated format output`() {
        val out = "worktree /a\u0000HEAD abc\u0000\u0000worktree /b\u0000prunable\u0000\u0000"
        val r = GitWorktreeListParser.parse(out)
        assertEquals(2, r.size)
        assertFalse(r[0].prunable)
        assertTrue(r[1].prunable)
    }

    @Test
    fun `empty output returns an empty list`() {
        assertTrue(GitWorktreeListParser.parse("").isEmpty())
    }

    @Test
    fun `malformed NUL output returns an empty list`() {
        assertTrue(GitWorktreeListParser.parse("worktree /a\u0000").isEmpty())
    }

    @Test
    fun `scan primary with linked worktree`() {
        val repo = Files.createTempDirectory("sc-test")
        repo.resolve(".git").createDirectories()
        val worktreesDir = repo.resolve(".git").resolve("worktrees")
        worktreesDir.createDirectories()
        val linked = Files.createTempDirectory("sc-linked").also {
            linkWorktree(it, repo.resolve(".git"), "linked1")
        }

        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, ".git")
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $repo\nHEAD abc\nbranch refs/heads/main\n\nworktree $linked\nHEAD def\nbranch refs/heads/linked1\n\n")

        val scanner = GitRepositoryScanner(runner)
        val result = scanner.scan(listOf(repo))
        assertEquals(1, result.commonDirs.size)
        assertEquals(setOf(repo.realOrNormalized()), result.primaryWorktreePaths)
        assertTrue(result.linkedWorktreePaths.isNotEmpty())
        linked.toFile().deleteRecursively()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `invalid root is skipped and reported`() {
        val errors = mutableListOf<Pair<Path, Exception>>()
        val scanner = GitRepositoryScanner(RecordingRunner.create()) { root, error ->
            errors += root to error
        }
        val result = scanner.scan(listOf(Path.of("/nonexistent")))
        assertTrue(result.linkedWorktreePaths.isEmpty())
        assertEquals(1, errors.size)
    }

    @Test
    fun `linked worktree can be used as scan entry`() {
        val repo = Files.createTempDirectory("sc-primary")
        repo.resolve(".git").createDirectories()
        val worktreesDir = repo.resolve(".git").resolve("worktrees")
        worktreesDir.createDirectories()

        val linked = Files.createTempDirectory("sc-linked2").also {
            linkWorktree(it, repo.resolve(".git"), "linked2")
        }
        val sibling = Files.createTempDirectory("sc-sibling").also {
            linkWorktree(it, repo.resolve(".git"), "sibling")
        }

        val runner = RecordingRunner.create()
            .expect(linked, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $repo\nHEAD a\nbranch refs/heads/main\n\n" +
                    "worktree $linked\nHEAD b\nbranch refs/heads/linked2\n\n" +
                    "worktree $sibling\nHEAD c\nbranch refs/heads/sibling\n\n")
        val scanner = GitRepositoryScanner(runner)
        val result = scanner.scan(listOf(linked))
        assertEquals(1, result.commonDirs.size)
        assertEquals(setOf(linked.toRealPath(), sibling.toRealPath()), result.linkedWorktreePaths)
        assertEquals(1, runner.calls.size)
        sibling.toFile().deleteRecursively()
        linked.toFile().deleteRecursively()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `submodule git file is scanned as a primary root`() {
        val repository = Files.createTempDirectory("sc-submodule-parent")
        val commonDir = repository.resolve(".git/modules/submodule").also { it.createDirectories() }
        val submodule = Files.createTempDirectory("sc-submodule")
        submodule.resolve(".git").writeText("gitdir: $commonDir\n")
        val runner = RecordingRunner.create()
            .expect(submodule, listOf("rev-parse", "--git-common-dir"), 0, commonDir.toString())
            .expect(submodule, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $submodule\nHEAD abc\nbranch refs/heads/main\n\n")

        val result = GitRepositoryScanner(runner).scan(listOf(submodule))

        assertEquals(setOf(submodule.realOrNormalized()), result.primaryWorktreePaths)
        assertEquals(setOf(commonDir.realOrNormalized()), result.commonDirs)
        submodule.toFile().deleteRecursively()
        repository.toFile().deleteRecursively()
    }

    @Test
    fun `fall back to non-z list when z is unsupported`() {
        val repo = Files.createTempDirectory("sc-noz").also { it.resolve(".git").createDirectories() }
        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, ".git")
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 129, "",
                "error: unknown option `z'")
            .expect(repo, listOf("worktree", "list", "--porcelain"), 0,
                "worktree $repo\nHEAD abc\nbranch refs/heads/main\n\n")

        val scanner = GitRepositoryScanner(runner)
        val result = scanner.scan(listOf(repo))
        assertEquals(1, result.commonDirs.size)
        assertEquals(3, runner.calls.size)
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `worktree list failure becomes a valid empty result`() {
        val repo = Files.createTempDirectory("sc-fail")
        repo.resolve(".git").createDirectories()

        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, ".git")
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 1, "error")

        val result = GitRepositoryScanner(runner).scanRepository(repo)

        assertTrue(result is RepositoryInspection.Valid)
        assertTrue((result as RepositoryInspection.Valid).worktrees.isEmpty())
        assertEquals(repo.resolve(".git").realOrNormalized(), result.commonDir)
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `common dir command failure does not invalidate an existing primary root`() {
        val repo = Files.createTempDirectory("sc-common-dir-fail").also { it.resolve(".git").createDirectories() }
        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 1, "", "broken")

        val result = GitRepositoryScanner(runner).scan(listOf(repo))

        assertTrue(result.invalidRootPaths.isEmpty())
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `list worktrees returns an empty list on command failure`() {
        val repo = Files.createTempDirectory("list-fail").also { it.resolve(".git").createDirectories() }
        val runner = RecordingRunner.create()
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 1, "", "broken")

        assertTrue(GitRepositoryScanner(runner).listWorktrees(repo).isEmpty())
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `malformed worktree list follows the normal empty result path`() {
        val repo = Files.createTempDirectory("sc-malformed").also { it.resolve(".git").createDirectories() }

        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, ".git")
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 0, "worktree $repo\u0000")

        val result = GitRepositoryScanner(runner).scan(listOf(repo))

        assertTrue(result.invalidRootPaths.isEmpty())
        assertEquals(setOf(repo.resolve(".git").realOrNormalized()), result.commonDirs)
        assertTrue(result.linkedWorktreePaths.isEmpty())
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `two primaries share common dir scanned once`() {
        val repo = Files.createTempDirectory("sc-shared")
        repo.resolve(".git").createDirectories()
        val subDir = repo.resolve("sub")
        subDir.resolve(".git").createDirectories()

        val output = "worktree $repo\nHEAD a\nbranch refs/heads/main\n\n"
        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, ".git")
            .expect(subDir, listOf("rev-parse", "--git-common-dir"), 0, "../.git")
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 0, output)

        val scanner = GitRepositoryScanner(runner)
        val result = scanner.scan(listOf(repo, subDir))
        assertEquals(1, result.commonDirs.size)
        assertEquals(3, runner.calls.size)
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `empty shared repository result keeps the common dir`() {
        val repo = Files.createTempDirectory("sc-shared-fail")
        repo.resolve(".git").createDirectories()
        val sibling = repo.resolve("sibling")
        sibling.resolve(".git").createDirectories()

        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, ".git")
            .expect(sibling, listOf("rev-parse", "--git-common-dir"), 0, "../.git")
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 1, "", "broken")

        val result = GitRepositoryScanner(runner).scan(listOf(repo, sibling))

        assertTrue(result.invalidRootPaths.isEmpty())
        assertEquals(setOf(repo.resolve(".git").realOrNormalized()), result.commonDirs)
        assertTrue(result.linkedWorktreePaths.isEmpty())
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `one root failure does not affect other root`() {
        val repoA = Files.createTempDirectory("sc-a").also { it.resolve(".git").createDirectories() }
        val repoB = Files.createTempDirectory("sc-b").also { it.resolve(".git").createDirectories() }
        val linkedB = Files.createTempDirectory("sc-linked-b").also { w ->
            linkWorktree(w, repoB.resolve(".git"), "wt1")
        }

        val runner = RecordingRunner.create()
            .expect(repoA, listOf("rev-parse", "--git-common-dir"), 0, ".git")
            .expect(repoA, listOf("worktree", "list", "--porcelain", "-z"), 1, "boom")
            .expect(repoB, listOf("rev-parse", "--git-common-dir"), 0, ".git")
            .expect(repoB, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $repoB\nHEAD a\nbranch refs/heads/main\n\nworktree $linkedB\nHEAD b\nbranch refs/heads/wt1\n\n")

        val scanner = GitRepositoryScanner(runner)
        val result = scanner.scan(listOf(repoA, repoB))
        assertEquals(2, result.commonDirs.size)
        assertTrue(result.invalidRootPaths.isEmpty())
        assertTrue(linkedB.toRealPath() in result.linkedWorktreePaths,
            "healthy root's linked worktree should be found")

        linkedB.toFile().deleteRecursively()
        repoA.toFile().deleteRecursively()
        repoB.toFile().deleteRecursively()
    }

    @Test
    fun `locked field in output is ignored`() {
        val out = "worktree /a\nHEAD abc\nlocked\n\n"
        val r = GitWorktreeListParser.parse(out)
        assertEquals(1, r.size)
        assertFalse(r[0].prunable)
    }
}
