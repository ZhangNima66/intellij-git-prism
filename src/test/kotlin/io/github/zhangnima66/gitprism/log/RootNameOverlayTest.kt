package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RootNameOverlayTest {
    private val primary = LightVirtualFile("app")
    private val linked = LightVirtualFile("linked")
    private val other = LightVirtualFile("other")
    private val original = mapOf<VirtualFile, String>(primary to "app", linked to "Users/.../app", other to "lib")
    private val aliases = mapOf<VirtualFile, String>(primary to "primary", linked to "a714")
    private class Holder(@Volatile var myMappedRootShortNames: Map<VirtualFile, String>)
    private class Manager(val mappingsHolder: Holder)
    private class SharedHolder {
        companion object {
            @JvmField @Volatile var myMappedRootShortNames: Map<VirtualFile, String> = emptyMap()
        }
    }
    private val holder = Holder(original)
    private val overlay = RootNameOverlay.open(Manager(holder))!!

    @Test
    fun `failed frontend synchronization does not leave aliases installed`() {
        assertFailsWith<NoSuchMethodError> {
            overlay.update(aliases) { throw NoSuchMethodError("forceSync") }
        }
        assertSame(original, holder.myMappedRootShortNames)
        val rebuilt = original + (other to "fresh")
        assertFailsWith<NoSuchMethodError> {
            overlay.update(aliases) {
                holder.myMappedRootShortNames = rebuilt
                throw NoSuchMethodError("forceSync")
            }
        }
        assertSame(rebuilt, holder.myMappedRootShortNames)
    }

    @Test
    fun `changes only participating roots once and restores the exact original on unload`() {
        assertTrue(overlay.apply(aliases))
        val active = holder.myMappedRootShortNames
        assertEquals(original + aliases, active)
        assertEquals("app", original[primary])
        assertFalse(overlay.apply(aliases))
        assertSame(active, holder.myMappedRootShortNames)
        assertTrue(overlay.restore())
        assertSame(original, holder.myMappedRootShortNames)
        assertFalse(overlay.restore())
    }

    @Test
    fun `an unrelated repository named primary keeps its name without creating duplicate labels`() {
        val native = original + (other to "primary")
        holder.myMappedRootShortNames = native
        assertTrue(overlay.apply(aliases))
        val active = holder.myMappedRootShortNames
        assertEquals("primary", active[other])
        assertEquals("a714", active[linked])
        assertEquals(active.size, active.values.distinct().size)
        assertFalse(overlay.apply(aliases))
        assertTrue(overlay.restore())
        assertSame(native, holder.myMappedRootShortNames)
    }

    @Test
    fun `never restores a stale snapshot over a map rebuilt by IDEA`() {
        overlay.apply(aliases)
        val replacement = original + (other to "changed")
        holder.myMappedRootShortNames = replacement
        assertFalse(overlay.restore())
        assertSame(replacement, holder.myMappedRootShortNames)
    }

    @Test
    fun `rebuild re-applies names and removal restores the latest native names`() {
        overlay.apply(aliases)
        val replacement = original + (primary to "new/app")
        holder.myMappedRootShortNames = replacement
        assertTrue(overlay.apply(aliases))
        assertTrue(overlay.apply(emptyMap()))
        assertSame(replacement, holder.myMappedRootShortNames)
        assertFalse(overlay.apply(emptyMap()))
    }

    @Test
    fun `last linked root disappearing needs a frontend refresh even after native map replacement`() {
        overlay.apply(aliases)
        val single = original - linked
        holder.myMappedRootShortNames = single
        assertTrue(overlay.apply(emptyMap()))
        assertSame(single, holder.myMappedRootShortNames)
        assertFalse(overlay.apply(emptyMap()))
    }

    @Test
    fun `unknown platform layout or unexpected key types are left alone`() {
        assertNull(RootNameOverlay.open(Any()))
        assertNull(RootNameOverlay.open(object { val mappingsHolder = SharedHolder() }))
        val wrong = object { val mappingsHolder = object {
            @Volatile var myMappedRootShortNames = mapOf("bad" to "value")
        } }
        assertNull(RootNameOverlay.open(wrong))
    }
}
