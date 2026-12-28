package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.vcs.LocalFilePath
import com.intellij.ui.NewUiValue
import com.intellij.vcs.log.ui.VcsLogColorManagerFactory
import kotlin.test.*

class LogRootColorsTest {
    @Test
    fun `shared log colors update both native consumers and restore on last tab close`() {
        val app = LocalFilePath("/app", true)
        val lib = LocalFilePath("/lib", true)
        val previous = NewUiValue.isEnabled()
        val manager = try {
            NewUiValue.overrideNewUiForOneRemDevSession(true)
            VcsLogColorManagerFactory.create(listOf(app, lib))
        } finally {
            NewUiValue.overrideNewUiForOneRemDevSession(previous)
        }
        val original = manager.getPathColor(app)
        val untouched = manager.getPathColor(lib)
        val first = assertNotNull(LogRootColors.acquire(manager))
        first.apply(mapOf(app.path to 1))
        val second = assertNotNull(LogRootColors.acquire(manager))
        assertSame(WorktreePalette.color(1), manager.getPathColor(app))
        assertSame(untouched, manager.getPathColor(lib))
        first.release()
        assertSame(WorktreePalette.color(1), manager.getPathColor(app))
        second.apply(emptyMap())
        assertSame(original, manager.getPathColor(app))
        second.apply(mapOf(app.path to 5))
        assertSame(WorktreePalette.color(5), manager.getPathColor(app))
        second.release()
        assertSame(original, manager.getPathColor(app))
    }
}
