package io.github.zhangnima66.gitprism.git

import io.github.zhangnima66.gitprism.util.normalized
import io.github.zhangnima66.gitprism.util.realOrNormalized
import java.nio.file.Files
import java.nio.file.Path

data class RepositoryScanResult(
    val commonDirs: Set<Path>,
    val linkedWorktreePaths: Set<Path>,
    val primaryWorktreePaths: Set<Path> = emptySet(),
    val invalidRootPaths: Set<Path> = emptySet(),
    val invalidWorktreePaths: Set<Path> = emptySet(),
    val inspections: List<RepositoryInspection> = emptyList(),
)

sealed interface RepositoryInspection {
    val root: Path

    data class Valid(
        override val root: Path,
        val commonDir: Path,
        val worktrees: List<WorktreeInfo>,
    ) : RepositoryInspection

    data class Invalid(
        override val root: Path,
        val reason: String,
    ) : RepositoryInspection
}

class GitRepositoryScanner(
    private val runner: GitCommandRunner,
    private val onError: (Path, Exception) -> Unit = { _, _ -> },
) {
    fun scanRepository(root: Path): RepositoryInspection {
        val normalizedRoot = root.normalized()
        if (!Files.isDirectory(normalizedRoot) || !hasGitEntry(normalizedRoot)) {
            val error = IllegalArgumentException("Not a valid git root: $normalizedRoot")
            onError(normalizedRoot, error)
            return RepositoryInspection.Invalid(normalizedRoot, error.message.orEmpty())
        }

        return try {
            val commonDir = resolveCommonDir(normalizedRoot)
            scanRepository(normalizedRoot, commonDir)
        } catch (error: Exception) {
            onError(normalizedRoot, error)
            RepositoryInspection.Invalid(normalizedRoot, error.message ?: error::class.simpleName.orEmpty())
        }
    }

    fun listWorktrees(repository: Path): List<WorktreeInfo> {
        return try {
            val primary = runner.run(repository, GIT_WORKTREE_LIST)
            val (arguments, result) = if (primary.exitCode == 129) {
                GIT_WORKTREE_LIST_NO_Z to runner.run(repository, GIT_WORKTREE_LIST_NO_Z)
            } else {
                GIT_WORKTREE_LIST to primary
            }
            requireSuccess(repository, arguments, result)
            GitWorktreeListParser.parse(result.stdout)
        } catch (_: Exception) {
            // A repository-level worktree-list error is intentionally normalized to no linked
            // worktrees; common-dir and primary-root validation remain authoritative.
            emptyList()
        }
    }

    fun scan(ideaGitRoots: Collection<Path>): RepositoryScanResult {
        val roots = ideaGitRoots.map { it.normalized() }.distinct()
        val unresolved = mutableListOf<RepositoryInspection.Invalid>()
        val classifications = roots.map { root ->
            inspectRoot(root) ?: run {
                onError(root, IllegalArgumentException("Invalid git root: $root"))
                unresolved += RepositoryInspection.Invalid(root, "Unable to resolve Git root")
                GitRootClassification(root, null)
            }
        }
        val rootPartition = partitionGitRoots(classifications)
        val repositoryScans = scanRepositories(classifications)
        val structurallyInvalidRoots = rootPartition.invalidRootPaths
            .filterTo(linkedSetOf(), ::isStructurallyInvalidRoot)
        return aggregateRepositoryScans(structurallyInvalidRoots, repositoryScans, unresolved)
    }

    private fun inspectRoot(root: Path): GitRootClassification? = runCatching {
        if (!Files.isDirectory(root) || !hasGitEntry(root)) return@runCatching null

        when {
            Files.isDirectory(root.resolve(".git")) -> {
                val commonDir = resolveCommonDir(root)
                if (Files.isDirectory(commonDir)) {
                    GitRootClassification(root, GitRootKind.PRIMARY, commonDir)
                } else {
                    null
                }
            }
            Files.isRegularFile(root.resolve(".git")) -> {
                val commonDir = GitLinkedWorktreeValidator.discoverCommonDir(root)
                if (commonDir != null && GitLinkedWorktreeValidator.isLinkedWorktree(root, commonDir)) {
                    GitRootClassification(root, GitRootKind.LINKED, commonDir)
                } else if (!GitLinkedWorktreeValidator.isWorktreeGitDir(root)) {
                    val primaryCommonDir = resolveCommonDir(root)
                    if (Files.isDirectory(primaryCommonDir)) {
                        GitRootClassification(root, GitRootKind.PRIMARY, primaryCommonDir)
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
            else -> null
        }
    }.getOrNull()

    private fun scanRepositories(
        classifications: Collection<GitRootClassification>,
    ): List<RepositoryRootGroup> = classifications
        .filter { it.kind != null && it.commonDir != null }
        .groupBy { it.commonDir!! }
        .values
        .map { roots ->
            val commonDir = roots.first().commonDir!!
            val scan = scanRepository(roots.first().path, commonDir)
            RepositoryRootGroup(
                roots = roots.map { it.path },
                primaryRoots = roots.filter { it.kind == GitRootKind.PRIMARY }.map { it.path },
                scan = scan,
            )
        }

    private fun aggregateRepositoryScans(
        invalidRootPaths: Set<Path>,
        scans: Collection<RepositoryRootGroup>,
        unresolved: List<RepositoryInspection.Invalid>,
    ): RepositoryScanResult {
        val commonDirs = linkedSetOf<Path>()
        val primaryWorktreePaths = linkedSetOf<Path>()
        val linkedWorktreePaths = linkedSetOf<Path>()
        val invalidRoots = invalidRootPaths.toMutableSet()
        val invalidWorktreePaths = linkedSetOf<Path>()

        scans.forEach { group ->
            when (val scan = group.scan) {
                is RepositoryInspection.Invalid -> invalidRoots.addAll(group.roots)
                is RepositoryInspection.Valid -> {
                    commonDirs.add(scan.commonDir)
                    primaryWorktreePaths += group.primaryRoots.map { it.realOrNormalized() }
                    val partition = partitionWorktrees(scan.worktrees, scan.commonDir)
                    primaryWorktreePaths += partition.primaryWorktreePaths
                    linkedWorktreePaths += partition.linkedWorktreePaths
                    invalidWorktreePaths += partition.invalidRootPaths
                }
            }
        }

        return RepositoryScanResult(
            commonDirs = commonDirs,
            linkedWorktreePaths = linkedWorktreePaths,
            primaryWorktreePaths = primaryWorktreePaths,
            invalidRootPaths = invalidRoots,
            invalidWorktreePaths = invalidWorktreePaths,
            inspections = scans.map { it.scan } + unresolved,
        )
    }

    private data class RepositoryRootGroup(
        val roots: List<Path>,
        val primaryRoots: List<Path>,
        val scan: RepositoryInspection,
    )

    private fun partitionWorktrees(
        worktrees: Collection<WorktreeInfo>,
        commonDir: Path,
    ): GitRootPartition = partitionGitRoots(
        worktrees.map { worktree ->
            val path = worktree.path.realOrNormalized()
            GitRootClassification(
                path = path,
                kind = if (worktree.prunable) null else GitWorktreeRootClassifier.classify(path, commonDir),
                commonDir = commonDir,
            )
        },
    )

    private fun scanRepository(root: Path, commonDir: Path): RepositoryInspection =
        when {
            !Files.isDirectory(commonDir) ->
                RepositoryInspection.Invalid(root, "Common dir does not exist: $commonDir")
            else -> RepositoryInspection.Valid(root, commonDir, listWorktrees(root))
        }

    private fun resolveCommonDir(repository: Path): Path {
        val result = runner.run(repository, GIT_COMMON_DIR)
        requireSuccess(repository, GIT_COMMON_DIR, result)
        val value = result.stdout.trim()
        require(value.isNotEmpty()) { "Empty common dir output (dir: $repository)" }
        return repository.resolve(value).realOrNormalized()
    }

    private fun hasGitEntry(root: Path): Boolean {
        val gitEntry = root.resolve(".git")
        return Files.isDirectory(gitEntry) || Files.isRegularFile(gitEntry)
    }

    private fun isStructurallyInvalidRoot(root: Path): Boolean {
        if (!Files.isDirectory(root)) return true

        val gitEntry = root.resolve(".git")
        return when {
            Files.isDirectory(gitEntry) -> false
            Files.isRegularFile(gitEntry) ->
                GitLinkedWorktreeValidator.isWorktreeGitDir(root) &&
                    !GitLinkedWorktreeValidator.isValid(root)
            else -> true
        }
    }

    companion object {
        private val GIT_COMMON_DIR = listOf("rev-parse", "--git-common-dir")
        private val GIT_WORKTREE_LIST = listOf("worktree", "list", "--porcelain", "-z")
        private val GIT_WORKTREE_LIST_NO_Z = listOf("worktree", "list", "--porcelain")
    }
}

internal fun requireSuccess(workDirectory: Path, arguments: List<String>, result: GitCommandResult) {
    if (result.exitCode != 0) {
        val details = result.stderr.trim().ifEmpty { "exit code ${result.exitCode}" }
        throw GitOperationException(
            "Git command failed (dir: $workDirectory, args: ${arguments.joinToString(" ")}): $details",
        )
    }
}
