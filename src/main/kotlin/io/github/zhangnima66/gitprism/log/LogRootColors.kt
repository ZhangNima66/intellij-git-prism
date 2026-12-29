package io.github.zhangnima66.gitprism.log

import com.intellij.vcs.log.ui.VcsLogColorManager
import java.awt.Color
import java.lang.reflect.Modifier
import java.util.IdentityHashMap

/**
 * IDEA 263 的提交详情和文件树都从同一个 Log manager 取色。只替换默认色表的副本，
 * 不修改原始色表、其他颜色空间或其他项目。所有标签页在 EDT 上共享一次覆盖。
 */
internal class LogRootColors private constructor(
    private val manager: VcsLogColorManager,
    private val spaces: MutableMap<String, Map<String, Color>>,
    private val original: Map<String, Color>,
) {
    private var installed = original
    private var tabs = 0

    fun apply(slots: Map<String, Int>) {
        if (spaces["default"] !== installed) return
        val next = if (slots.isEmpty()) original else original.mapValues { (path, color) ->
            slots[path]?.let { WorktreePalette.color(it) } ?: color
        }
        if (next !== installed) {
            spaces["default"] = next
            installed = next
        }
    }

    fun release() {
        if (--tabs > 0) return
        active.remove(manager)
        apply(emptyMap())
    }

    companion object {
        private val active = IdentityHashMap<VcsLogColorManager, LogRootColors>()

        fun acquire(manager: VcsLogColorManager): LogRootColors? {
            val overlay = active[manager] ?: open(manager)?.also { active[manager] = it } ?: return null
            overlay.tabs++
            return overlay
        }

        @Suppress("UNCHECKED_CAST")
        private fun open(manager: VcsLogColorManager): LogRootColors? {
            try {
                fun instanceField(owner: Any, name: String): Any? {
                    val field = owner.javaClass.getDeclaredField(name)
                    if (Modifier.isStatic(field.modifiers) || !field.trySetAccessible()) return null
                    return field.get(owner)
                }
                val generator = instanceField(manager, "logColorGenerator") ?: return null
                val spaces = instanceField(generator, "colorSpace2Colors") as? LinkedHashMap<*, *> ?: return null
                // A custom map can reject writes or publish changes outside this manager.
                if (spaces.javaClass != LinkedHashMap::class.java) return null
                val colors = spaces["default"] as? Map<*, *> ?: return null
                if (colors.any { it.key !is String || it.value !is Color }) return null
                return LogRootColors(manager, spaces as MutableMap<String, Map<String, Color>>, colors as Map<String, Color>)
            } catch (_: ReflectiveOperationException) {
                return null
            } catch (_: SecurityException) {
                return null
            }
        }
    }
}
