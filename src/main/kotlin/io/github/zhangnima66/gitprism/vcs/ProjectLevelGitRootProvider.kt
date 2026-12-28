package io.github.zhangnima66.gitprism.vcs

import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.ProjectLevelVcsManager
import git4idea.GitVcs
import io.github.zhangnima66.gitprism.util.normalized
import java.nio.file.Path

fun gitRootPaths(paths: Collection<Path>): List<Path> = paths
    .asSequence()
    .map { it.normalized() }
    .distinct()
    .toList()

fun gitRootsFromMappings(mappings: Collection<VcsRootMapping>): List<Path> = gitRootPaths(
    mappings.asSequence()
        .filter { it.vcs == GitVcs.NAME && it.directory.isNotEmpty() }
        .mapNotNull { mapping -> runCatching { Path.of(mapping.directory) }.getOrNull() }
        .toList(),
)

class ProjectLevelGitRootProvider(private val project: Project) {
    private val manager: ProjectLevelVcsManager
        get() = ProjectLevelVcsManager.getInstance(project)

    fun getRoots(): List<Path> = gitRootPaths(
        manager.getRootsUnderVcs(GitVcs.getInstance(project)).map { Path.of(it.path) },
    )
}
