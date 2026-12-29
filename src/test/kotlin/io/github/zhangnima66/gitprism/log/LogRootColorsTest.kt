package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.LocalFilePath
import com.intellij.ui.NewUiValue
import com.intellij.vcs.log.ui.VcsLogColorManager
import com.intellij.vcs.log.ui.VcsLogColorManagerFactory
import java.awt.Color
import kotlin.test.*

class LogRootColorsTest {
    private class SharedGenerator {
        companion object {
            @JvmField val colorSpace2Colors = linkedMapOf("default" to mapOf("/app" to Color.RED))
        }
    }

    private class Manager(val logColorGenerator: Any) : VcsLogColorManager {
        override fun getPaths() = emptyList<FilePath>()
        override fun getPathColor(path: FilePath, colorId: String) = Color.GRAY
    }

    @Test
    fun `never write shared or malformed color maps or restore over an IDEA refresh`() {
        assertNull(LogRootColors.acquire(Manager(SharedGenerator())))
        assertNull(LogRootColors.acquire(Manager(object {
            val colorSpace2Colors = linkedMapOf("default" to mapOf("/app" to "bad"))
        })))
        assertNull(LogRootColors.acquire(Manager(object {
            val colorSpace2Colors = object : LinkedHashMap<String, Map<String, Color>>() {
                init { super.put("default", mapOf("/app" to Color.RED)) }
                override fun put(key: String, value: Map<String, Color>): Map<String, Color>? =
                    throw UnsupportedOperationException()
            }
        })))
        val generator = object { val colorSpace2Colors = linkedMapOf("default" to mapOf("/app" to Color.RED)) }
        val overlay = assertNotNull(LogRootColors.acquire(Manager(generator)))
        overlay.apply(mapOf("/app" to 5))
        val rebuilt = mapOf("/app" to Color.BLUE)
        generator.colorSpace2Colors["default"] = rebuilt
        overlay.release()
        assertSame(rebuilt, generator.colorSpace2Colors["default"])
    }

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
