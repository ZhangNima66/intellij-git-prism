package io.github.zhangnima66.gitprism.vcs

import git4idea.GitVcs
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class ProjectLevelGitRootProviderTest {
    @Test
    fun `normalizes and deduplicates roots returned by idea`() {
        assertEquals(
            listOf(Path("/project"), Path("/other")),
            gitRootPaths(listOf(Path("/project"), Path("/project/"), Path("/other"))),
        )
    }

    @Test
    fun `extracts git roots from mappings only`() {
        assertEquals(
            listOf(Path("/project"), Path("/other")),
            gitRootsFromMappings(
                listOf(
                    VcsRootMapping("/project", GitVcs.NAME),
                    VcsRootMapping("/project/", GitVcs.NAME),
                    VcsRootMapping("/other", GitVcs.NAME),
                    VcsRootMapping("", GitVcs.NAME),
                    VcsRootMapping("/hg", "Mercurial"),
                    VcsRootMapping("not a path\u0000", GitVcs.NAME),
                ),
            ),
        )
    }
}
