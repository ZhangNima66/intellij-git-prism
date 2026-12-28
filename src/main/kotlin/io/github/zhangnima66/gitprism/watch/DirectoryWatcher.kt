package io.github.zhangnima66.gitprism.watch

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.OVERFLOW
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

                    val changed = watchKey.pollEvents().any { event ->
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
