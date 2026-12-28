package io.github.zhangnima66.gitprism.git

import io.github.zhangnima66.gitprism.sync.WorktreeSynchronizationEngine
import io.github.zhangnima66.gitprism.testing.RecordingRunner
import io.github.zhangnima66.gitprism.testing.SequenceRunner
import io.github.zhangnima66.gitprism.testing.linkWorktree
import io.github.zhangnima66.gitprism.util.realOrNormalized
import io.github.zhangnima66.gitprism.vcs.VcsRootMapping
import io.github.zhangnima66.gitprism.vcs.VcsRootMappingStore
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GitPrismIntegrationTest {

    @Test
    fun `empty worktree result removes linked mapping and keeps primary`() {
        val repo = Files.createTempDirectory("e2e-empty-repo").also { it.resolve(".git").createDirectories() }
        val linked = Files.createTempDirectory("e2e-empty-linked").also { worktree ->
            linkWorktree(worktree, repo.resolve(".git"), "linked")
        }
        var mappings = listOf(
            VcsRootMapping(repo.toString(), "Git"),
            VcsRootMapping(linked.toString(), "Git"),
        )
        val runner = RecordingRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, repo.resolve(".git").toString())
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 1, "", "broken")
        val engine = WorktreeSynchronizationEngine(
            mappingStore = object : VcsRootMappingStore {
                override fun getMappings() = mappings
                override fun replaceMappings(newMappings: List<VcsRootMapping>) {
                    mappings = newMappings
                }
            },
            discoverGitRoots = { listOf(repo) },
            scanRepositories = { GitRepositoryScanner(runner).scan(it) },
            runOnEdt = { it() },
        )

        val outcome = engine.synchronize()

        assertTrue(outcome.applied)
        assertEquals(listOf(repo.toString()), mappings.map { it.directory })
        assertEquals(setOf(repo.resolve(".git").realOrNormalized()), outcome.commonDirs)
        linked.toFile().deleteRecursively()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `full scan-add-remove round trip`() {
        val repo = Files.createTempDirectory("e2e-repo").also { it.resolve(".git").createDirectories() }
        val linked = Files.createTempDirectory("e2e-linked").also { w ->
            linkWorktree(w, repo.resolve(".git"), "linked")
        }
        val linkedResolved = linked.toRealPath().toString()

        var mappings = emptyList<VcsRootMapping>()
        val mappingStore = object : VcsRootMappingStore {
            override fun getMappings() = mappings
            override fun replaceMappings(m: List<VcsRootMapping>) { mappings = m }
        }

        val runner = SequenceRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, repo.resolve(".git").toString())
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $repo\nHEAD a\nbranch refs/heads/main\n\nworktree $linked\nHEAD b\nbranch refs/heads/linked\n\n")
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, repo.resolve(".git").toString())
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $repo\nHEAD a\nbranch refs/heads/main\n\n")

        val engine = WorktreeSynchronizationEngine(
            mappingStore = mappingStore,
            discoverGitRoots = { listOf(repo) },
            scanRepositories = { GitRepositoryScanner(runner).scan(it) },
            runOnEdt = { it() },
        )

        engine.synchronize()
        assertTrue(mappings.any { it.directory == linkedResolved }, "linked should be added: $mappings")

        linked.toFile().deleteRecursively()
        engine.synchronize()
        assertFalse(mappings.any { it.directory == linkedResolved }, "linked should be removed: $mappings")

        repo.toFile().deleteRecursively()
    }

    @Test
    fun `idempotent sync`() {
        val repo = Files.createTempDirectory("e2e-idem").also { it.resolve(".git").createDirectories() }
        val runner = SequenceRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, repo.resolve(".git").toString())
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $repo\nHEAD a\nbranch refs/heads/main\n\n")

        val engine = WorktreeSynchronizationEngine(
            mappingStore = object : VcsRootMappingStore {
                override fun getMappings(): List<VcsRootMapping> = emptyList()
                override fun replaceMappings(m: List<VcsRootMapping>) {}
            },
            discoverGitRoots = { listOf(repo) },
            scanRepositories = { GitRepositoryScanner(runner).scan(it) },
            runOnEdt = { it() },
        )
        assertFalse(engine.synchronize().applied, "no changes, no write")
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `worktree move removes old mapping and adds new`() {
        val repo = Files.createTempDirectory("e2e-move").also { it.resolve(".git").createDirectories() }
        val oldLinked = Files.createTempDirectory("e2e-old").also { w ->
            linkWorktree(w, repo.resolve(".git"), "old")
        }
        val newLinked = Files.createTempDirectory("e2e-new").also { w ->
            linkWorktree(w, repo.resolve(".git"), "new")
        }

        var mappings = listOf(VcsRootMapping(oldLinked.toRealPath().toString(), "Git"))
        val runner = SequenceRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, repo.resolve(".git").toString())
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $repo\nHEAD a\nbranch refs/heads/main\n\nworktree $newLinked\nHEAD b\nbranch refs/heads/new\n\n")

        val engine = WorktreeSynchronizationEngine(
            mappingStore = object : VcsRootMappingStore {
                override fun getMappings() = mappings
                override fun replaceMappings(m: List<VcsRootMapping>) { mappings = m }
            },
            discoverGitRoots = { listOf(repo) },
            scanRepositories = { GitRepositoryScanner(runner).scan(it) },
            runOnEdt = { it() },
        )

        oldLinked.toFile().deleteRecursively() // move = 旧目录删除 + 新目录出现
        engine.synchronize()
        assertTrue(mappings.none { it.directory.contains("e2e-old") }, "old mapping removed: $mappings")
        assertTrue(mappings.any { it.directory.contains("e2e-new") }, "new mapping added: $mappings")

        newLinked.toFile().deleteRecursively()
        repo.toFile().deleteRecursively()
    }

    @Test
    fun `non-git mappings preserved`() {
        val repo = Files.createTempDirectory("e2e-preserve").also { it.resolve(".git").createDirectories() }
        val runner = SequenceRunner.create()
            .expect(repo, listOf("rev-parse", "--git-common-dir"), 0, repo.resolve(".git").toString())
            .expect(repo, listOf("worktree", "list", "--porcelain", "-z"), 0,
                "worktree $repo\nHEAD a\nbranch refs/heads/main\n\n")

        var mappings = listOf(VcsRootMapping("/some/hg", "Mercurial"))
        val engine = WorktreeSynchronizationEngine(
            mappingStore = object : VcsRootMappingStore {
                override fun getMappings() = mappings
                override fun replaceMappings(m: List<VcsRootMapping>) { mappings = m }
            },
            discoverGitRoots = { listOf(repo) },
            scanRepositories = { GitRepositoryScanner(runner).scan(it) },
            runOnEdt = { it() },
        )
        engine.synchronize()
        assertTrue(mappings.any { it.vcs == "Mercurial" }, "non-git mappings preserved")
        repo.toFile().deleteRecursively()
    }
}
