package io.github.zhangnima66.gitprism.browser

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.text.NaturalComparator
import com.intellij.openapi.vfs.VirtualFile
import io.github.zhangnima66.gitprism.log.WorktreeStyle

/** 仅由当前 Project 窗口持有，切换时不保留另一棵文件树。 */
internal class BrowserState(private val base: String?) {
    var roots = emptyMap<VirtualFile, WorktreeStyle>()
        private set
    var selected: VirtualFile? = null
        private set
    private val expansions = mutableMapOf<VirtualFile, MutableSet<VirtualFile>>()
    val expanded get() = expansions.getOrPut(checkNotNull(selected)) { mutableSetOf() }

    fun update(choices: Map<VirtualFile, WorktreeStyle>) {
        roots = choices
        expansions.keys.retainAll(roots.keys)
        if (selected in roots) return
        val current = roots.keys.filter { base != null && FileUtil.isAncestor(it.path, base, false) }
            .maxByOrNull { it.path.length }
        selected = roots.keys.firstOrNull { it != current } ?: current
    }

    fun select(root: VirtualFile) {
        if (root in roots) selected = root
    }
}

internal fun browserFiles(files: List<VirtualFile>): List<VirtualFile> =
    files.filter { it.isValid && it.name != ".git" }.sortedWith(
        compareByDescending<VirtualFile> { it.isDirectory }.thenBy(NaturalComparator.INSTANCE) { it.name },
    )
