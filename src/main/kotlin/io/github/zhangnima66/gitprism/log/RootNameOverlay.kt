package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.vfs.VirtualFile
import java.lang.invoke.MethodHandles
import java.lang.invoke.VarHandle
import java.lang.reflect.Modifier

/**
 * IDEA 263 keeps the root labels in one volatile map. Swap a copy only if the exact map
 * read is still current. Never mutate the platform's map or restore over a newer mapping.
 */
internal class RootNameOverlay private constructor(
    private val holder: Any,
    private val field: VarHandle,
) {
    private var original: Map<VirtualFile, String?>? = null
    private var installed: Map<VirtualFile, String?>? = null

    @Suppress("UNCHECKED_CAST")
    private fun read(): Map<VirtualFile, String?>? {
        val map = field.getVolatile(holder) as? Map<*, *> ?: return null
        if (map.any { (k, v) -> k !is VirtualFile || (v != null && v !is String) }) return null
        return map as Map<VirtualFile, String?>
    }

    fun update(aliases: Map<VirtualFile, String>, refreshPopup: () -> Unit) {
        withRollback({ restore() }) {
            if (apply(aliases)) refreshPopup()
        }
    }

    /** Returns true only if Git4Idea needs to rebuild its cached repository names. */
    fun apply(aliases: Map<VirtualFile, String>): Boolean {
        val current = read() ?: return false
        val rebuilt = installed != null && current !== installed
        if (rebuilt) forget()
        val native = original ?: current
        // A project can also contain unrelated VCS roots, including one literally named "primary".
        val taken = native.filterKeys { it !in aliases }.mapTo(mutableSetOf()) { (root, name) -> name ?: root.name }
        val changes = aliases.filterKeys { it in native }.mapValues { (root, alias) ->
            var label = alias
            if (label in taken) label = "${root.name} · $alias"
            if (label in taken) label = root.presentableUrl
            taken.add(label)
            label
        }.filter { (root, name) -> native[root] != name }
        if (changes.isEmpty()) return restore() || rebuilt
        val next = native + changes
        if (current == next || !field.compareAndSet(holder, current, next)) return false
        original = native
        installed = next
        return true
    }

    fun restore(): Boolean {
        val previous = original ?: return false
        val restored = field.compareAndSet(holder, installed, previous)
        forget()
        return restored
    }

    private fun forget() {
        original = null
        installed = null
    }

    companion object {
        fun open(manager: Any): RootNameOverlay? {
            return try {
                val owner = manager.javaClass.getDeclaredField("mappingsHolder")
                if (Modifier.isStatic(owner.modifiers) || !owner.trySetAccessible()) return null
                val holder = owner.get(manager) ?: return null
                val type = holder.javaClass
                val field = type.getDeclaredField("myMappedRootShortNames")
                if (Modifier.isStatic(field.modifiers) || !Modifier.isVolatile(field.modifiers) || field.type != Map::class.java) return null
                val lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup())
                RootNameOverlay(holder, lookup.unreflectVarHandle(field)).takeIf { it.read() != null }
            } catch (_: ReflectiveOperationException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }
}
