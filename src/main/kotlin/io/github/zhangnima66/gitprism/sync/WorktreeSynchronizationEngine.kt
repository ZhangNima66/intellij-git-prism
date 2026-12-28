package io.github.zhangnima66.gitprism.sync

import io.github.zhangnima66.gitprism.git.RepositoryScanResult
import io.github.zhangnima66.gitprism.vcs.MappingDiff
import io.github.zhangnima66.gitprism.vcs.gitRootsFromMappings
import io.github.zhangnima66.gitprism.vcs.VcsRootMapping
import io.github.zhangnima66.gitprism.vcs.VcsRootMappingStore
import io.github.zhangnima66.gitprism.vcs.isValidGitRepository
import java.nio.file.Path

data class SynchronizationOutcome(
    val commonDirs: Set<Path>,
    val applied: Boolean,
    val rescanRequired: Boolean,
)

class WorktreeSynchronizationEngine(
    private val mappingStore: VcsRootMappingStore,
    private val discoverGitRoots: () -> List<Path>,
    private val scanRepositories: (Collection<Path>) -> RepositoryScanResult,
    private val runOnEdt: (() -> Unit) -> Unit,
    private val isDisposed: () -> Boolean = { false },
    private val isValidRepository: (Path) -> Boolean = { it.isValidGitRepository() },
    private val onApplyStateChanged: (Boolean) -> Unit = {},
    private val prepareNewRoot: (Path) -> Unit = {},
) {
    fun synchronize(): SynchronizationOutcome {
        if (isDisposed()) return SynchronizationOutcome(emptySet(), false, false)

        val snapshot = captureSnapshot()
        val scan = scanRepositories(snapshot.scanRoots)
        val plan = buildMappingPlan(snapshot.mappings, scan)
            ?: return SynchronizationOutcome(scan.commonDirs, false, false)
        // Resolve new paths before setDirectoryMappings asks VFS for them on the EDT.
        gitRootsFromMappings(plan - snapshot.mappings.toSet()).forEach(prepareNewRoot)
        return applyPlan(snapshot.mappings, plan, scan.commonDirs)
    }

    private fun captureSnapshot(): SynchronizationSnapshot = onEdt {
        // IDEA VCS API 遵循平台线程约定，roots 发现与 mappings 快照在同一 EDT 块内读取。
        val discoveredRoots = discoverGitRoots().toList()
        val mappings = mappingStore.getMappings().toList()
        SynchronizationSnapshot(
            mappings = mappings,
            scanRoots = discoveredRoots + gitRootsFromMappings(mappings),
        )
    }

    private fun buildMappingPlan(
        mappings: List<VcsRootMapping>,
        scan: RepositoryScanResult,
    ): List<VcsRootMapping>? = MappingDiff.compute(
        current = mappings,
        desiredLinked = scan.linkedWorktreePaths,
        invalidPaths = scan.invalidRootPaths + scan.invalidWorktreePaths,
        isValidRepository = isValidRepository,
    )

    private fun applyPlan(
        snapshotMappings: List<VcsRootMapping>,
        plan: List<VcsRootMapping>,
        commonDirs: Set<Path>,
    ): SynchronizationOutcome {
        var applied = false
        var rescanRequired = false
        onEdt {
            if (isDisposed() || mappingStore.getMappings() != snapshotMappings) {
                rescanRequired = true
                return@onEdt
            }
            onApplyStateChanged(true)
            try {
                mappingStore.replaceMappings(plan)
                applied = true
            } finally {
                onApplyStateChanged(false)
            }
        }
        return SynchronizationOutcome(commonDirs, applied, rescanRequired)
    }

    private data class SynchronizationSnapshot(
        val mappings: List<VcsRootMapping>,
        val scanRoots: Collection<Path>,
    )

    private fun <T> onEdt(action: () -> T): T {
        var result: Result<T>? = null
        runOnEdt { result = runCatching(action) }
        return checkNotNull(result) { "EDT executor did not run synchronously" }.getOrThrow()
    }

}
