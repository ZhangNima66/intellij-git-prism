package io.github.zhangnima66.gitprism.vcs

import git4idea.GitVcs
import io.github.zhangnima66.gitprism.git.GitLinkedWorktreeValidator
import io.github.zhangnima66.gitprism.util.normalized
import io.github.zhangnima66.gitprism.util.realOrNormalized
import java.nio.file.Path

object MappingDiff {
    fun compute(
        current: List<VcsRootMapping>,
        desiredLinked: Set<Path>,
        invalidPaths: Set<Path> = emptySet(),
        isValidRepository: (Path) -> Boolean = { it.isValidGitRepository() },
    ): List<VcsRootMapping>? {
        val desiredPaths = canonicalPaths(desiredLinked)
        val explicitlyInvalidPaths = canonicalPaths(invalidPaths)
        val retained = retainMappings(
            current,
            desiredPaths,
            explicitlyInvalidPaths,
            isValidRepository,
        )
        val updated = appendMissingMappings(retained.mappings, desiredPaths - retained.presentPaths)

        return if (updated == current) null else updated
    }

    private data class RetainedMappings(
        val mappings: MutableList<VcsRootMapping>,
        val presentPaths: Set<Path>,
    )

    private fun canonicalPaths(paths: Collection<Path>): Set<Path> =
        paths.mapTo(linkedSetOf()) { it.realOrNormalized() }

    private fun retainMappings(
        current: List<VcsRootMapping>,
        desiredPaths: Set<Path>,
        invalidPaths: Set<Path>,
        isValidRepository: (Path) -> Boolean,
    ): RetainedMappings {
        val presentPaths = linkedSetOf<Path>()
        val mappings = current.filter { mapping ->
            retainMapping(mapping, desiredPaths, invalidPaths, presentPaths, isValidRepository)
        }.toMutableList()
        return RetainedMappings(mappings, presentPaths)
    }

    private fun retainMapping(
        mapping: VcsRootMapping,
        desiredPaths: Set<Path>,
        invalidPaths: Set<Path>,
        presentPaths: MutableSet<Path>,
        isValidRepository: (Path) -> Boolean,
    ): Boolean {
        if (mapping.vcs != GitVcs.NAME || mapping.directory.isEmpty()) return true

        val path = mapping.normalizedPathOrNull() ?: return false
        val canonicalPath = path.realOrNormalized()
        val linkedCandidate = GitLinkedWorktreeValidator.isWorktreeGitDir(path)
        if (linkedCandidate) {
            if (canonicalPath in invalidPaths) return false
            if (canonicalPath !in desiredPaths) return false
        }
        if (!isValidRepository(path)) return false

        presentPaths.add(canonicalPath)
        return true
    }

    private fun appendMissingMappings(
        current: MutableList<VcsRootMapping>,
        missingPaths: Set<Path>,
    ): MutableList<VcsRootMapping> {
        missingPaths.sortedBy { it.toString() }.forEach { path ->
            val pathString = path.toString()
            if (current.none { it.directory == pathString }) {
                current += VcsRootMapping(pathString, GitVcs.NAME)
            }
        }
        return current
    }

    private fun VcsRootMapping.normalizedPathOrNull(): Path? =
        runCatching { Path.of(directory).normalized() }.getOrNull()
}
