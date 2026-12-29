package io.github.zhangnima66.gitprism.browser

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import io.github.zhangnima66.gitprism.log.UiFeature
import kotlinx.coroutines.*
import java.awt.Color
import java.util.WeakHashMap

private val fileColors = UiFeature("worktree file colors")

/** 仅在当前工作树可见时存在。绘制只读缓存，VCS 状态提供者只能在后台调用。 */
internal class WorktreeFileColors(
    private val scope: CoroutineScope,
    private val lookup: (VirtualFile) -> Color?,
    private val repaint: () -> Unit,
) {
    private class Entry(var color: Color? = null)

    private val entries = WeakHashMap<VirtualFile, Entry>()
    private val pending = linkedMapOf<VirtualFile, Entry>()
    private var worker: Job? = null

    fun appendName(cell: SimpleColoredComponent, file: VirtualFile) {
        val color = if (file.isDirectory) null else entries[file]?.color
        cell.append(file.name, SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, color))
        if (file.isDirectory || file in entries) return
        val entry = Entry()
        entries[file] = entry
        pending[file] = entry
        if (worker?.isActive != true) worker = scope.launch { loadPending() }
    }

    fun invalidate(file: VirtualFile? = null) {
        if (file == null) {
            entries.clear()
            pending.clear()
        } else {
            if (entries.remove(file) == null) return
            pending.remove(file)
        }
        repaint()
    }

    private suspend fun loadPending() {
        while (pending.isNotEmpty()) {
            val batch = pending.keys.take(64).associateWith { pending.remove(it)!! }
            val colors = withContext(Dispatchers.Default) {
                batch.keys.associateWith { file ->
                    ensureActive()
                    fileColors.attempt { if (file.isValid) lookup(file) else null }
                }
            }
            // 状态刷新会换掉对应的 Entry，旧查询不能覆盖新结果。
            for ((file, entry) in batch) entry.color = colors[file]
            repaint()
        }
    }
}
