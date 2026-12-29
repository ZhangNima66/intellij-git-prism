package io.github.zhangnima66.gitprism.log

import com.intellij.dvcs.rpc.VcsRepositoryColor
import com.intellij.dvcs.rpc.VcsRepositoryColorsState
import com.intellij.dvcs.ui.VcsRepositoryIconsProvider
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.vcs.git.repo.GitRepositoryModel
import java.lang.invoke.MethodHandles
import java.lang.invoke.VarHandle
import java.nio.file.Path

/** The 263 branches widget uses its own frontend color snapshot, separate from Git Log. */
@Service(Service.Level.PROJECT)
internal class BranchPopupColors(project: Project) : Disposable {
    private val provider = project.getService(VcsRepositoryIconsProvider::class.java)
    private val state = popupColors.attempt {
        val type = provider.javaClass
        MethodHandles.privateLookupIn(type, MethodHandles.lookup())
            .findVarHandle(type, "state", VcsRepositoryColorsState::class.java)
            .takeIf { it.isAccessModeSupported(VarHandle.AccessMode.COMPARE_AND_SET) }
    }
    private var saved: VcsRepositoryColorsState? = null
    private var installed: VcsRepositoryColorsState? = null

    fun apply(repositories: List<GitRepositoryModel>, styles: Map<Path, WorktreeStyle>) {
        val field = state ?: return
        val current = field.getVolatile(provider) as? VcsRepositoryColorsState ?: return
        if (current !== installed) {
            installed = null
            saved = current
        }
        val original = saved ?: return
        val colors = original.colors.toMutableMap()
        for (repo in repositories) {
            val style = styles[Path.of(repo.root.path)] ?: continue
            colors[repo.repositoryId] = VcsRepositoryColor.of(WorktreePalette.color(style.slot))
        }
        if (colors == current.colors) return
        val next = VcsRepositoryColorsState(colors)
        if (field.compareAndSet(provider, current, next)) installed = next
    }

    fun restore() {
        val field = state ?: return
        if (installed != null) field.compareAndSet(provider, installed, saved)
        installed = null
        saved = null
    }

    override fun dispose() {
        popupColors.attempt { restore() }
    }
}
