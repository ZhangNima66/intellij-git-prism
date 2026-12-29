package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vcs.FilePath
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vfs.VirtualFile

/** Commit 的独立筛选快照。null 跟随所有根，空集合表示用户取消了全部勾选。 */
internal data class ChangesWorktreeFilter(
    val styles: Map<VirtualFile, WorktreeStyle> = emptyMap(),
    val selected: Set<VirtualFile>? = null,
    private val rootPaths: List<String> = styles.keys.map { it.path },
) {
    // 同时考虑没有参与工作树命名的嵌套仓库。构建树时只读路径快照，不访问 VFS。
    private val roots = rootPaths.sortedByDescending { it.length }
    private val included = selected?.mapTo(hashSetOf()) { it.path }

    val text: String
        get() {
            val roots = selected ?: return ""
            val first = styles.entries.firstOrNull { it.key in roots } ?: return "No roots"
            return if (roots.size == 1) first.value.name else "${first.value.name} +${roots.size - 1}"
        }

    fun toggle(root: VirtualFile, only: Boolean = false): ChangesWorktreeFilter {
        if (root !in styles) return this
        val current = selected ?: styles.keys
        val next = when {
            only -> setOf(root)
            root in current -> current - root
            else -> current + root
        }
        return copy(selected = next.takeUnless { it == styles.keys })
    }

    fun reset() = copy(selected = null)

    fun matches(file: FilePath): Boolean =
        included == null || roots.firstOrNull { FileUtil.isAncestor(it, file.path, false) } in included

    // 在原生构建器排序、合并目录之前裁剪。保留原 Change（包含部分提交信息）和原生勾选模型。
    fun filterTree(root: ChangesBrowserNode<*>) {
        if (included == null) return

        fun prune(node: ChangesBrowserNode<*>, unversioned: Boolean): Boolean {
            val value = node.userObject
            if (value is Change) return (value.afterRevision ?: value.beforeRevision)?.file?.let(::matches) == false
            if (unversioned && node.isMeaningfulNode && value is FilePath) return !matches(value)
            if (node.isLeaf) return false
            val files = unversioned || value == ChangesBrowserNode.UNVERSIONED_FILES_TAG
            for (index in node.childCount - 1 downTo 0) {
                if (prune(node.getChildAt(index) as ChangesBrowserNode<*>, files)) node.remove(index)
            }
            return node.isLeaf
        }
        prune(root, false)
    }

    fun refresh(next: Map<VirtualFile, WorktreeStyle>, paths: List<String> = next.keys.map { it.path }): ChangesWorktreeFilter {
        val retained = selected?.intersect(next.keys)
        return ChangesWorktreeFilter(next, retained?.takeUnless {
            next.isEmpty() || (it.isEmpty() && selected.isNotEmpty())
        }, paths)
    }
}
