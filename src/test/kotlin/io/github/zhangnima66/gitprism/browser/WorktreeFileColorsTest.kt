package io.github.zhangnima66.gitprism.browser

import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.SimpleColoredComponent
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.awt.Color
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class WorktreeFileColorsTest {
    private fun paint(colors: WorktreeFileColors, file: LightVirtualFile): Color? {
        val cell = SimpleColoredComponent()
        colors.appendName(cell, file)
        val fragment = cell.iterator()
        assertEquals(file.name, fragment.next())
        return fragment.textAttributes.fgColor
    }

    @Test
    fun firstPaintShowsTheNameBeforeOneBackgroundLookupCompletes() = runBlocking {
        val uiThread = Thread.currentThread()
        val calls = AtomicInteger()
        val repaint = CompletableDeferred<Unit>()
        val file = LightVirtualFile("公会等级.sql")
        val colors = WorktreeFileColors(this, {
            assertNotSame(uiThread, Thread.currentThread())
            calls.incrementAndGet()
            Color.BLUE
        }) { repaint.complete(Unit) }
        repeat(3) { assertNull(paint(colors, file)) }
        withTimeout(5000) { repaint.await() }
        assertEquals(Color.BLUE, paint(colors, file))
        assertEquals(1, calls.get())
    }

    @Test
    fun failingStatusDoesNotHideNamesOrKeepRetryingDuringPaint() = runBlocking {
        val failed = LightVirtualFile("spec.md")
        val other = LightVirtualFile("plan.md")
        val redraw = Channel<Unit>(Channel.UNLIMITED)
        val calls = AtomicInteger()
        val colors = WorktreeFileColors(this, {
            if (it == failed && calls.incrementAndGet() == 1) error("Status unavailable")
            Color.RED
        }) { redraw.trySend(Unit) }
        assertNull(paint(colors, failed))
        assertNull(paint(colors, other))
        withTimeout(5000) { redraw.receive() }
        repeat(3) { assertNull(paint(colors, failed)) }
        assertEquals(Color.RED, paint(colors, other))
        assertEquals(1, calls.get())
        colors.invalidate(failed)
        assertNull(paint(colors, failed))
        assertEquals(Color.RED, paint(colors, other))
        withTimeout(5000) { while (paint(colors, failed) == null) redraw.receive() }
        assertEquals(2, calls.get())
        colors.invalidate()
        assertNull(paint(colors, other))
    }

    @Test
    fun anInvalidatedLookupCannotRecolorTheNextPaint() = runBlocking {
        val file = LightVirtualFile("compiler.xml")
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val draws = Channel<Color?>(Channel.UNLIMITED)
        lateinit var colors: WorktreeFileColors
        colors = WorktreeFileColors(this, {
            if (started.complete(Unit)) {
                check(release.await(5, TimeUnit.SECONDS))
                Color.RED
            } else Color.BLUE
        }) { draws.trySend(paint(colors, file)) }
        assertNull(paint(colors, file))
        withTimeout(5000) {
            started.await()
            colors.invalidate(file)
            release.countDown()
            while (true) {
                val color = draws.receive() ?: continue
                assertEquals(Color.BLUE, color)
                break
            }
        }
    }

    @Test
    fun switchingWorktreesDiscardsAnOutstandingLookup() = runBlocking {
        val lifetime = Job(coroutineContext.job)
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        var redraws = 0
        val colors = WorktreeFileColors(CoroutineScope(coroutineContext + lifetime), {
            started.complete(Unit)
            check(release.await(5, TimeUnit.SECONDS))
            Color.RED
        }) { redraws++ }
        assertNull(paint(colors, LightVirtualFile("plan.md")))
        withTimeout(5000) {
            started.await()
            lifetime.cancel()
            release.countDown()
            lifetime.join()
        }
        assertEquals(0, redraws)
    }
}
