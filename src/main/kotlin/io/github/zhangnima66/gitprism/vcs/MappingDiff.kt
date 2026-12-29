package io.github.zhangnima66.gitprism.vcs

import git4idea.GitVcs
import io.github.zhangnima66.gitprism.git.GitLinkedWorktreeValidator
import io.github.zhangnima66.gitprism.util.normalized
import io.github.zhangnima66.gitprism.util.realOrNormalized
import java.nio.file.Files
import java.nio.file.Path

object MappingDiff {
    fun compute(
        current: List<VcsRootMapping>,
        desiredLinked: Set<Path>,
        invalidPaths: Set<Path> = emptySet(),
        isValidRepository: (Path) -> Boolean = { it.isValidGitRepository() },
    ): List<VcsRootMapping>? {
        // Validate the scan result once for both retention and additions. A stale linked
        // mapping must not be re-added in the same diff that removed it.
        val explicitlyInvalidPaths = canonicalPaths(invalidPaths)
        val desiredPaths = canonicalPaths(desiredLinked).filterTo(linkedSetOf()) {
            it !in explicitlyInvalidPaths && isValidRepository(it)
        }
        val retained = retainMappings(current, desiredPaths)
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
    ): RetainedMappings {
        val presentPaths = linkedSetOf<Path>()
        val mappings = current.filter { mapping ->
            retainMapping(mapping, desiredPaths, presentPaths)
        }.toMutableList()
        return RetainedMappings(mappings, presentPaths)
    }

    private fun retainMapping(
        mapping: VcsRootMapping,
        desiredPaths: Set<Path>,
        presentPaths: MutableSet<Path>,
    ): Boolean {
        if (mapping.vcs != GitVcs.NAME || mapping.directory.isEmpty()) return true

        // An unreadable or unparseable path is not evidence that the mapping target is gone.
        val path = mapping.normalizedPathOrNull() ?: return true
        if (Files.notExists(path)) return false

        val canonicalPath = path.realOrNormalized()
        if (canonicalPath !in desiredPaths && GitLinkedWorktreeValidator.isWorktreeGitDir(path)) return false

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
