package io.github.zhangnima66.gitprism.watch

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DirectoryWatcherTest {

    @Test
    fun `missing directory returns a harmless cancellation action`() {
        val directory = Files.createTempDirectory("directory-watcher-missing")
        directory.toFile().deleteRecursively()

        val cancel = createDirectoryWatcher(directory) { error("callback must not run") }

        cancel()
    }

    @Test
    fun `creates watcher with directory and callback only`() {
        val directory = Files.createTempDirectory("directory-watcher-default")
        val callback = CountDownLatch(1)
        val cancel = createDirectoryWatcher(directory) { callback.countDown() }

        directory.resolve("child").createDirectory()

        assertTrue(callback.await(3, TimeUnit.SECONDS))
        cancel()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun `watch directory invokes callback for child creation`() {
        val directory = Files.createTempDirectory("directory-watcher")
        val executor = Executors.newSingleThreadExecutor()
        val callbackCount = AtomicInteger()
        val callback = CountDownLatch(1)
        val cancel = createDirectoryWatcher(directory, executor) {
            callbackCount.incrementAndGet()
            callback.countDown()
        }

        directory.resolve("child").createDirectory()

        assertTrue(callback.await(3, TimeUnit.SECONDS))
        assertTrue(callbackCount.get() >= 1)

        cancel()
        executor.shutdownNow()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun `create-only watcher ignores child deletion`() {
        val directory = Files.createTempDirectory("directory-watcher-create-only")
        val executor = Executors.newSingleThreadExecutor()
        val callbackCount = AtomicInteger()
        val created = CountDownLatch(1)
        val cancel = createDirectoryWatcher(directory, executor, false) {
            callbackCount.incrementAndGet()
            created.countDown()
        }

        val child = directory.resolve("child").also { it.createDirectory() }
        assertTrue(created.await(3, TimeUnit.SECONDS))
        callbackCount.set(0)
        child.toFile().delete()
        Thread.sleep(300)

        assertEquals(0, callbackCount.get())

        cancel()
        executor.shutdownNow()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun `cancel prevents later callbacks and is idempotent`() {
        val directory = Files.createTempDirectory("directory-watcher-cancel")
        val executor = Executors.newSingleThreadExecutor()
        val callbackCount = AtomicInteger()
        val cancel = createDirectoryWatcher(directory, executor) { callbackCount.incrementAndGet() }

        cancel()
        cancel()
        directory.resolve("child").createDirectory()
        Thread.sleep(300)

        assertEquals(0, callbackCount.get())

        executor.shutdownNow()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun `cancel does not wait for callback completion`() {
        val directory = Files.createTempDirectory("directory-watcher-nonblocking-cancel")
        val executor = Executors.newSingleThreadExecutor()
        val callbackStarted = CountDownLatch(1)
        val releaseCallback = CountDownLatch(1)
        val cancelFinished = CountDownLatch(1)
        val cancel = createDirectoryWatcher(executor = executor, directory = directory) {
            callbackStarted.countDown()
            while (true) {
                try {
                    if (releaseCallback.await(25, TimeUnit.MILLISECONDS)) break
                } catch (_: InterruptedException) {
                    // Keep the callback alive to prove cancellation is non-blocking.
                }
            }
        }

        directory.resolve("child").createDirectory()
        assertTrue(callbackStarted.await(3, TimeUnit.SECONDS))

        Thread { cancel(); cancelFinished.countDown() }.start()
        assertTrue(cancelFinished.await(500, TimeUnit.MILLISECONDS), "cancel should return immediately")

        releaseCallback.countDown()
        executor.shutdownNow()
        directory.toFile().deleteRecursively()
    }
}
