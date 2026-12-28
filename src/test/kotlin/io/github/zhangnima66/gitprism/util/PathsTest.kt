package io.github.zhangnima66.gitprism.util

import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class PathsTest {
    @Test
    fun `normalized removes redundant separators`() {
        assertEquals(Path("/foo/bar"), Path("/foo//bar").normalized())
    }

    @Test
    fun `normalized resolves parent references`() {
        assertEquals(Path("/foo"), Path("/foo/bar/..").normalized())
    }

    @Test
    fun `normalized resolves current directory references`() {
        assertEquals(Path("/foo/bar"), Path("/foo/./bar").normalized())
    }

    @Test
    fun `normalized makes paths absolute`() {
        val result = Path("foo/bar").normalized()
        assertNotEquals(Path("foo/bar"), result)
        kotlin.test.assertTrue(result.isAbsolute)
    }
}
