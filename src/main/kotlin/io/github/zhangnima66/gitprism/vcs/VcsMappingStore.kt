package io.github.zhangnima66.gitprism.vcs

import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import com.intellij.openapi.vcs.VcsDirectoryMapping
import com.intellij.openapi.vcs.VcsRootSettings

data class VcsRootMapping(
    val directory: String,
    val vcs: String,
    val rootSettings: VcsRootSettings? = null,
)

interface VcsRootMappingStore {
    fun getMappings(): List<VcsRootMapping>
    fun replaceMappings(mappings: List<VcsRootMapping>)
}

class ProjectLevelVcsMappingStore(private val project: Project) : VcsRootMappingStore {
    private val manager: ProjectLevelVcsManager
        get() = ProjectLevelVcsManager.getInstance(project)

    override fun getMappings(): List<VcsRootMapping> =
        manager.getDirectoryMappings().map { it.toVcsRootMapping() }

    override fun replaceMappings(mappings: List<VcsRootMapping>) {
        manager.setDirectoryMappings(mappings.map { it.toVcsDirectoryMapping() })
    }
}

private fun VcsDirectoryMapping.toVcsRootMapping(): VcsRootMapping =
    VcsRootMapping(directory, vcs.orEmpty(), rootSettings)

private fun VcsRootMapping.toVcsDirectoryMapping(): VcsDirectoryMapping =
    VcsDirectoryMapping(directory, vcs, rootSettings)
