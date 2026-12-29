package io.github.zhangnima66.gitprism.watch

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.StandardWatchEventKinds.OVERFLOW
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Watches one existing directory and returns an idempotent cancellation action. */
fun createDirectoryWatcher(
    directory: Path,
    onChange: () -> Unit,
): () -> Unit = createDirectoryWatcher(directory, true, onChange)

fun createDirectoryWatcher(
    directory: Path,
    watchDeletes: Boolean,
    onChange: () -> Unit,
): () -> Unit {
    val executor = Executors.newSingleThreadExecutor()
    val cancel = tryCreateDirectoryWatcher(directory, executor, onChange, watchDeletes = watchDeletes)
    if (cancel == null) {
        executor.shutdownNow()
        return {}
    }
    return {
        cancel()
        executor.shutdownNow()
    }
}

fun createDirectoryWatcher(
    directory: Path,
    onChange: () -> Unit,
    watchDeletes: Boolean,
): () -> Unit = createDirectoryWatcher(directory, watchDeletes, onChange)

fun createDirectoryWatcher(
    directory: Path,
    executor: ExecutorService,
    onChange: () -> Unit,
): () -> Unit = createDirectoryWatcher(directory, executor, true, onChange)

fun createDirectoryWatcher(
    directory: Path,
    executor: ExecutorService,
    watchDeletes: Boolean,
    onChange: () -> Unit,
): () -> Unit = tryCreateDirectoryWatcher(directory, executor, onChange, watchDeletes = watchDeletes) ?: {}

fun createDirectoryWatcher(
    directory: Path,
    executor: ExecutorService,
    onChange: () -> Unit,
    watchDeletes: Boolean,
): () -> Unit = createDirectoryWatcher(directory, executor, watchDeletes, onChange)

internal fun tryCreateDirectoryWatcher(
    directory: Path,
    executor: ExecutorService,
    onChange: () -> Unit,
    onStopped: () -> Unit = {},
    watchDeletes: Boolean = true,
    awaitedDirectory: Path? = null,
    childFileNames: Set<String> = emptySet(),
): (() -> Unit)? {
    if (!Files.isDirectory(directory)) return null

    val service = try {
        FileSystems.getDefault().newWatchService()
    } catch (_: Exception) {
        return null
    }
    val key = try {
        if (watchDeletes) {
            directory.register(service, ENTRY_CREATE, ENTRY_DELETE, OVERFLOW)
        } else {
            directory.register(service, ENTRY_CREATE, OVERFLOW)
        }
    } catch (_: Exception) {
        runCatching { service.close() }
        return null
    }
    // Register the parent first so creations during enumeration are queued on the same service.
    val children = if (childFileNames.isEmpty()) null else {
        ChildFileWatches(directory, service, childFileNames).apply { registerExisting() }
    }
    val cancelled = AtomicBoolean(false)
    val worker = try {
        executor.submit {
            try {
                while (!cancelled.get()) {
                    val watchKey = try {
                        service.take()
                    } catch (_: InterruptedException) {
                        break
                    } catch (_: java.nio.file.ClosedWatchServiceException) {
                        break
                    }

                    if (watchKey !== key) {
                        if (children?.process(watchKey) == true && !cancelled.get()) onChange()
                        continue
                    }

                    val events = watchKey.pollEvents()
                    children?.update(events)
                    val changed = events.any { event ->
                        when (event.kind()) {
                            OVERFLOW -> true // The expected creation event may have been lost.
                            ENTRY_CREATE -> awaitedDirectory == null ||
                                (event.context() == awaitedDirectory.fileName && Files.isDirectory(awaitedDirectory))
                            ENTRY_DELETE -> watchDeletes
                            else -> false
                        }
                    }
                    if (changed && !cancelled.get()) onChange()
                    if (!watchKey.reset()) break
                }
            } catch (_: Throwable) {
                // A watcher error is equivalent to no event.
            } finally {
                runCatching { service.close() }
                if (!cancelled.get()) runCatching(onStopped)
            }
        }
    } catch (_: Exception) {
        key.cancel()
        runCatching { service.close() }
        return null
    }

    return {
        if (cancelled.compareAndSet(false, true)) {
            key.cancel()
            worker.cancel(true)
            runCatching { service.close() }
        }
    }
}

/** Watches selected files one level down. Only the parent key controls the worker's lifetime. */
private class ChildFileWatches(
    private val directory: Path,
    private val service: WatchService,
    private val fileNames: Set<String>,
) {
    private val keys = mutableMapOf<Path, WatchKey>()

    fun registerExisting() {
        val paths = try {
            Files.newDirectoryStream(directory).use { it.toSet() }
        } catch (_: Exception) {
            return // Keep the parent watch even if the directory became inaccessible.
        }
        for (path in keys.keys - paths) keys.remove(path)?.cancel()
        paths.forEach(::refresh)
    }

    fun update(events: List<WatchEvent<*>>) {
        if (events.any { it.kind() == OVERFLOW }) {
            registerExisting()
            return
        }
        for (event in events) refresh(directory.resolve(event.context() as Path))
    }

    private fun refresh(path: Path) {
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) {
            keys.remove(path)?.cancel()
            return
        }
        val key = try {
            path.register(service, ENTRY_CREATE, ENTRY_DELETE, ENTRY_MODIFY)
        } catch (_: Exception) {
            return // One disappearing child must not stop the other watches.
        }
        val previous = keys.put(path, key)
        if (previous !== key) previous?.cancel()
    }

    fun process(key: WatchKey): Boolean {
        val path = key.watchable() as Path
        if (keys[path] !== key) return false // A cancelled key can still be queued.
        val changed = key.pollEvents().any { event ->
            event.kind() == OVERFLOW || event.context().toString() in fileNames
        }
        if (key.reset()) return changed

        keys.remove(path)
        refresh(path)
        return true
    }
}
