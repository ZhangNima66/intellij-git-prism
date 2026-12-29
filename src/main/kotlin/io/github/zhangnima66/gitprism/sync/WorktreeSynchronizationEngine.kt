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

internal data class MappingPreview(
    val mappings: List<VcsRootMapping>,
    val scan: RepositoryScanResult,
    val plan: List<VcsRootMapping>?,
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
        val (mappings, scan, plan) = scanAndPlan() ?: return SynchronizationOutcome(emptySet(), false, false)
        if (plan == null) return SynchronizationOutcome(scan.commonDirs, false, false)
        // Resolve new paths before setDirectoryMappings asks VFS for them on the EDT.
        gitRootsFromMappings(plan - mappings.toSet()).forEach(prepareNewRoot)
        return applyPlan(mappings, plan, scan.commonDirs)
    }

    /** Read-only, including when the plan contains new roots. */
    internal fun preview(): MappingPreview? {
        val preview = scanAndPlan() ?: return null
        val current = onEdt { if (isDisposed()) null else mappingStore.getMappings() } ?: return null
        check(current == preview.mappings) { "扫描期间 IDEA 目录映射已变化，请刷新诊断。" }
        return preview
    }

    private fun scanAndPlan(): MappingPreview? {
        if (isDisposed()) return null
        val snapshot = captureSnapshot() ?: return null
        val scan = scanRepositories(snapshot.scanRoots)
        if (isDisposed()) return null
        return MappingPreview(snapshot.mappings, scan, buildMappingPlan(snapshot.mappings, scan))
    }

    private fun captureSnapshot(): SynchronizationSnapshot? = onEdt {
        if (isDisposed()) return@onEdt null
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
