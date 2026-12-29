package io.github.zhangnima66.gitprism.watch

import com.intellij.openapi.Disposable
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException

private typealias DirectoryWatchFactory =
    (Path, ExecutorService, () -> Unit, () -> Unit) -> (() -> Unit)?

interface WorktreeWatchUpdater {
    fun update(activeCommonDirs: Set<Path>)
    fun start()
}

class WorktreeWatcher(
    private val watchExecutor: ExecutorService,
    private val sync: () -> Unit,
    private val createWatcher: DirectoryWatchFactory? = null,
) : WorktreeWatchUpdater, Disposable {
    private val lock = Any()
    private val entries = linkedMapOf<Path, Entry>()
    private val pendingDirs = linkedSetOf<Path>()
    private var started = false
    @Volatile private var disposed = false

    /** Registration snapshot only. A missing entry is not evidence of a working watch. */
    internal fun registeredTargets(): Map<Path, Path>? = synchronized(lock) {
        if (!started || disposed) return null
        entries.mapValues { (commonDir, entry) ->
            if (entry.watchingWorktrees) commonDir.resolve("worktrees") else commonDir
        }
    }

    override fun update(activeCommonDirs: Set<Path>) {
        val normalizedActive = activeCommonDirs.mapTo(linkedSetOf()) { it.toAbsolutePath().normalize() }
        synchronized(lock) {
            if (disposed) return

            removeDeletedEntries(normalizedActive)
            if (!started) queuePendingDirectories(normalizedActive) else registerActiveDirectories(normalizedActive)
        }
    }

    override fun start() {
        synchronized(lock) {
            if (disposed || started) return
            started = true
            val initialDirs = (entries.keys + pendingDirs).distinct()
            pendingDirs.clear()
            initialDirs.forEach(::registerEntry)
        }
    }

    private fun registerEntry(commonDir: Path) {
        if (commonDir in entries) return
        val target = watchTarget(commonDir) ?: return
        val awaitedDirectory = if (target.watchingWorktrees) null else commonDir.resolve("worktrees")
        val cancel = (createWatcher ?: { directory, executor, onChange, onStopped ->
            tryCreateDirectoryWatcher(
                directory,
                executor,
                onChange,
                onStopped,
                watchDeletes = target.watchingWorktrees,
                awaitedDirectory = awaitedDirectory,
                // A move rewrites <id>/gitdir without changing the entry in worktrees/.
                childFileNames = if (target.watchingWorktrees) setOf("gitdir", "commondir", "locked") else emptySet(),
            )
        })(
            target.path,
            watchExecutor,
            { onDirectoryChange(commonDir, target.watchingWorktrees) },
            { onWatcherStopped(commonDir, target.watchingWorktrees) },
        ) ?: return
        entries[commonDir] = Entry(cancel, target.watchingWorktrees)
        // The directory may have appeared between selecting the parent and registering it.
        if (awaitedDirectory != null && Files.isDirectory(awaitedDirectory)) {
            onDirectoryChange(commonDir, watchingWorktrees = false)
        }
    }

    private fun removeDeletedEntries(activeDirs: Set<Path>) {
        entries.keys
            .filter { it !in activeDirs && !Files.isDirectory(it) }
            .forEach(::removeEntry)
    }

    private fun queuePendingDirectories(activeDirs: Set<Path>) {
        pendingDirs.clear()
        pendingDirs += activeDirs
    }

    private fun registerActiveDirectories(activeDirs: Set<Path>) {
        pendingDirs.clear()
        activeDirs.forEach(::registerEntry)
    }

    private fun watchTarget(commonDir: Path): WatchTarget? {
        if (!Files.isDirectory(commonDir)) return null
        val worktreesDir = commonDir.resolve("worktrees")
        return if (Files.isDirectory(worktreesDir)) {
            WatchTarget(worktreesDir, true)
        } else {
            WatchTarget(commonDir, false)
        }
    }

    private fun onDirectoryChange(commonDir: Path, watchingWorktrees: Boolean) {
        if (disposed) return

        if (!watchingWorktrees) scheduleWorktreesHandoff(commonDir)
        if (!disposed) sync()
    }

    private fun scheduleWorktreesHandoff(commonDir: Path) {
        try {
            // Do not close the WatchService from its own event callback. On macOS
            // that can leave the native FileSystemWatcher thread alive until the
            // callback returns, so perform the handoff in a separate task.
            watchExecutor.execute {
                synchronized(lock) {
                    val entry = entries[commonDir]
                    if (!disposed && entry != null && !entry.watchingWorktrees &&
                        watchTarget(commonDir)?.watchingWorktrees == true) {
                        removeEntry(commonDir)
                        registerEntry(commonDir)
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            // Disposal can race with an event. The disposed state prevents any
            // further synchronization and the service owns executor shutdown.
        }
    }

    private fun removeEntry(commonDir: Path) {
        entries.remove(commonDir)?.cancel?.invoke()
    }

    private fun onWatcherStopped(commonDir: Path, watchingWorktrees: Boolean) {
        synchronized(lock) {
            val entry = entries[commonDir] ?: return
            if (disposed || entry.watchingWorktrees != watchingWorktrees) return

            entries.remove(commonDir)
            if (!started || !watchingWorktrees) return
            if (!Files.isDirectory(commonDir.resolve("worktrees"))) registerEntry(commonDir)
        }
        // Removing the last worktree can invalidate the watch key without a child DELETE.
        // Rescan even if Git has already recreated the directory at the same path.
        if (!disposed) sync()
    }

    override fun dispose() {
        synchronized(lock) {
            if (disposed) return
            disposed = true
            entries.values.forEach { it.cancel() }
            entries.clear()
            pendingDirs.clear()
        }
    }

    private data class Entry(
        val cancel: () -> Unit,
        val watchingWorktrees: Boolean,
    )

    private data class WatchTarget(
        val path: Path,
        val watchingWorktrees: Boolean,
    )
}
