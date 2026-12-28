package io.github.zhangnima66.gitprism.sync

import git4idea.GitVcs
import io.github.zhangnima66.gitprism.vcs.VcsRootMappingStore
import java.nio.file.Path

/** Lifecycle callbacks run on the EDT. Background scans also check paused before applying a plan. */
internal class WorktreeMappingLifecycle(
    private val store: VcsRootMappingStore,
    private val linkedRoots: () -> Set<Path>,
) {
    @Volatile
    var paused = false
        private set
    private var unloading = false

    fun beforePluginUnload(pluginId: String, isUpdate: Boolean) {
        if (isUpdate || pluginId != "io.github.zhangnima66.gitprism") return
        unloading = true
        pauseAndClean()
    }

    fun beforeProjectClose() = pauseAndClean()

    fun closeCancelled() {
        if (!unloading) paused = false
    }

    private fun pauseAndClean() {
        paused = true
        val snapshot = store.getMappings()
        val linked = linkedRoots()
        if (linked.isEmpty()) return

        // Unlike a normal reconciliation, leave every unclassified path alone.
        val retained = snapshot.filterNot { mapping ->
            mapping.vcs == GitVcs.NAME && mapping.directory.isNotEmpty() &&
                runCatching { Path.of(mapping.directory).normalize() }.getOrNull() in linked
        }
        if (retained.size != snapshot.size && store.getMappings() == snapshot) {
            store.replaceMappings(retained)
        }
    }
}
