package io.github.zhangnima66.gitprism.commit

import com.intellij.openapi.actionSystem.KeepPopupOnPerform
import com.intellij.util.xmlb.XmlSerializer
import kotlin.test.*

class CommitProfilesTest {
    private class Vault : ProfileKeys {
        val entries = mutableMapOf<String, String>()
        var failOn: String? = null
        val lens = mutableMapOf<String, String>()
        override fun read(key: String, lensKey: Boolean) = if (lensKey) lens[key] else entries[key]
        override fun write(key: String, value: String?) {
            if (key == failOn) error("write failed")
            if (value == null) entries.remove(key) else entries[key] = value
        }
    }

    private val old = CommitConfig(Protocol.CHAT, "https://relay.test/v1", "custom-model", "English")
    private val previous = XmlSerializer.deserialize(XmlSerializer.serialize(old), CommitProfiles::class.java).normalized()

    @Test
    fun importedProfilesKeepSelectionAndReadOnlyAccessToOldKeysUntilSaved() {
        val a = CommitProfile(name = "A")
        val b = CommitProfile(name = "B")
        val source = CommitProfiles(listOf(a, b), b.id, "English")
        val imported = source.fromWorktreeLens()
        val reloaded = XmlSerializer.deserialize(XmlSerializer.serialize(imported), CommitProfiles::class.java)
        assertEquals(b.id, reloaded.activeId)
        assertEquals("English", reloaded.language)
        assertTrue(reloaded.profiles.all { it.lensKey })
        val keys = Vault()
        keys.lens[a.keyName()] = "keep"
        keys.lens[b.keyName()] = "forget"
        val drafts = reloaded.profiles.map(::ProfileDraft)
        assertEquals("forget", drafts.last().resolveKey(keys))
        drafts.last().forget = true
        val saved = saveProfiles(reloaded, drafts, b.id, "English", keys)
        assertEquals(source, saved)
        assertEquals(mapOf(a.keyName() to "keep"), keys.entries)
        assertEquals("", ProfileDraft(saved.active()).resolveKey(keys))
        assertEquals(mapOf(a.keyName() to "keep", b.keyName() to "forget"), keys.lens)
    }

    @Test
    fun oldSingleProfileNeverTransfersAKeyToADifferentEndpoint() {
        val imported = previous.fromWorktreeLens()
        val keys = Vault()
        keys.lens[old.endpoint().toString()] = "old-secret"
        val draft = ProfileDraft(imported.active())
        assertEquals("old-secret", draft.resolveKey(keys))
        draft.update(draft.profile.copy(baseUrl = "https://other.test"))
        assertEquals("", draft.resolveKey(keys))
        val saved = saveProfiles(imported, listOf(draft), imported.activeId, "English", keys)
        assertFalse(saved.active().lensKey)
        assertTrue(keys.entries.isEmpty())
        assertEquals("old-secret", keys.lens[old.endpoint().toString()])
    }

    @Test
    fun profileMenuUsesLiteralNamesAndClosesOnSelection() {
        val profile = CommitProfile(name = "A_B & C", effort = ReasoningEffort.HIGH)
        val entry = SelectCommitProfileAction(profile).templatePresentation
        assertEquals(profile.name, entry.text)
        assertEquals(KeepPopupOnPerform.Never, entry.keepPopupOnPerform)
    }

    @Test
    fun legacyConfigAndKeyAreAvailableBeforeAndAfterFirstSave() {
        val profile = previous.active()
        assertEquals("默认配置", profile.name)
        assertEquals(old, profile.config(previous.language))
        val keys = Vault()
        keys.entries[old.endpoint().toString()] = "old-secret"
        val draft = ProfileDraft(profile)
        assertEquals("old-secret", draft.resolveKey(keys))
        val saved = saveProfiles(previous, listOf(draft), profile.id, previous.language, keys)
        assertEquals("old-secret", keys.read(saved.active().keyName()))
        assertNotEquals(old.endpoint().toString(), saved.active().keyName())
        assertEquals(1, keys.entries.size)
        val xml = XmlSerializer.serialize(saved)
        assertEquals(saved, XmlSerializer.deserialize(xml, CommitProfiles::class.java).normalized())
    }

    @Test
    fun abbreviatedLegacyXmlUsesOldDefaultsAndDoesNotLoseCustomSettings() {
        val oldConfig = CommitConfig(model = "private-alias", language = "繁體中文")
        val xml = XmlSerializer.serialize(oldConfig)
        xml.getChildren("option").removeIf { it.getAttributeValue("name") !in listOf("model", "language") }
        val settings = CommitSettings()
        settings.loadState(XmlSerializer.deserialize(xml, CommitProfiles::class.java))
        val state = settings.state
        assertEquals(oldConfig, state.active().config(state.language))
        assertEquals(oldConfig.endpoint().toString(), state.active().keyName())
        assertEquals(Protocol.RESPONSES, CommitSettings().state.active().protocol)
    }

    @Test
    fun editingLanguageAndActiveProfileDoesNotReadUnchangedKeys() {
        val profiles = listOf(CommitProfile(name = "A"), CommitProfile(name = "B"))
        val original = CommitProfiles(profiles, profiles.first().id)
        val keys = object : ProfileKeys {
            override fun read(key: String, lensKey: Boolean): String? = fail("无需读取凭证")
            override fun write(key: String, value: String?) = fail("无需修改凭证")
        }
        val saved = saveProfiles(original, profiles.map { ProfileDraft(it) }, profiles.last().id, "English", keys)
        assertEquals(profiles.last(), saved.active())
        assertEquals("English", saved.language)
    }

    @Test
    fun globalSwitchSurvivesReloadAndLeavesRunningSnapshotAndLanguageAlone() {
        val first = previous.active()
        val second = CommitProfile(name = "快速").copy(effort = ReasoningEffort.LOW)
        val settings = CommitSettings()
        settings.loadState(CommitProfiles(listOf(first, second), first.id, "日本語"))
        val snapshot = settings.state
        settings.select(second.id)
        assertEquals(first, snapshot.active())
        assertEquals(second, settings.state.active())
        assertEquals("日本語", settings.state.active().config(settings.state.language).language)
        settings.select("deleted")
        val stored = XmlSerializer.serialize(settings.state)
        val reloaded = CommitSettings()
        reloaded.loadState(XmlSerializer.deserialize(stored, CommitProfiles::class.java))
        assertEquals(settings.state, reloaded.state)
        assertEquals(second, reloaded.state.active())
    }

    @Test
    fun copyReadsOriginalBeforeChangesAndKeysAreIndependentAtSameEndpoint() {
        val keys = Vault()
        val first = ProfileDraft(CommitProfile(name = "A"))
        keys.entries[first.profile.keyName()] = "original"
        val before = CommitProfiles(listOf(first.profile), first.profile.id)
        val copy = first.duplicate("B")
        assertNotEquals(first.profile.id, copy.profile.id)
        first.entered = "new"
        assertEquals("original", copy.resolveKey(keys))
        assertEquals("original", keys.read(first.profile.keyName()))
        val state = saveProfiles(before, listOf(first, copy), copy.profile.id, "English", keys)
        assertEquals("original", keys.read(state.active().keyName()))
        assertEquals("new", keys.read(first.profile.keyName()))
        val renamed = ProfileDraft(copy.profile.copy(name = "重命名"))
        saveProfiles(state, listOf(renamed), renamed.profile.id, state.language, keys)
        assertEquals(mapOf(renamed.profile.keyName() to "original"), keys.entries)
    }

    @Test
    fun copyOfPendingKeySurvivesSourceDeletionAndForgetOnlyClearsOneKey() {
        val keys = Vault()
        val first = ProfileDraft(previous.active())
        first.entered = "pending"
        val second = first.duplicate("B")
        val third = first.duplicate("C")
        val saved = saveProfiles(previous, listOf(second, third), second.profile.id, "English", keys)
        assertEquals("pending", keys.read(second.profile.keyName()))
        val edits = saved.profiles.map { ProfileDraft(it) }
        edits.first().forget = true
        saveProfiles(saved, edits, third.profile.id, "English", keys)
        assertEquals(mapOf(third.profile.keyName() to "pending"), keys.entries)
    }

    @Test
    fun newProfileAndChangedEndpointNeverBorrowCredentials() {
        val keys = Vault()
        keys.entries[old.endpoint().toString()] = "original"
        val edit = ProfileDraft(previous.active())
        val fresh = ProfileDraft(CommitProfile(name = "B", protocol = old.protocol, baseUrl = old.baseUrl))
        assertEquals("", fresh.resolveKey(keys))
        edit.entered = "pending"
        edit.update(edit.profile.copy(baseUrl = "https://other.test"))
        assertEquals("", edit.resolveKey(keys))
        assertEquals("", edit.duplicate("C").resolveKey(keys))
        assertEquals("original", keys.read(old.endpoint().toString()))
        saveProfiles(previous, listOf(edit, fresh), fresh.profile.id, "English", keys)
        assertTrue(keys.entries.isEmpty())
    }

    @Test
    fun invalidNamesOrEndpointDoNotPartiallyUpdateKeys() {
        val keys = Vault()
        val first = ProfileDraft(previous.active())
        first.entered = "new"
        for (invalid in listOf(first.duplicate(" "), first.duplicate(first.profile.name),
            ProfileDraft(CommitProfile(name = "B", baseUrl = "bad")))) {
            assertFailsWith<CommitError> {
                saveProfiles(previous, listOf(first, invalid), first.profile.id, "English", keys)
            }
            assertTrue(keys.entries.isEmpty())
        }
        assertFailsWith<CommitError> { saveProfiles(previous, emptyList(), "", "English", keys) }
    }

    @Test
    fun failedWritePreservesEarlierCredentials() {
        val keys = Vault()
        val a = ProfileDraft(CommitProfile(name = "A"))
        val b = ProfileDraft(CommitProfile(name = "B"))
        val before = CommitProfiles(listOf(a.profile, b.profile), a.profile.id)
        keys.entries[a.profile.keyName()] = "saved"
        a.entered = "changed"
        b.entered = "second"
        keys.failOn = b.profile.keyName()
        assertFails { saveProfiles(before, listOf(a, b), a.profile.id, "English", keys) }
        assertEquals(mapOf(a.profile.keyName() to "saved"), keys.entries)
    }
}
