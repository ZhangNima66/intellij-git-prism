package io.github.zhangnima66.gitprism.commit

import com.google.gson.JsonObject
import com.intellij.util.xmlb.XmlSerializer
import kotlin.test.*
import io.github.zhangnima66.gitprism.commit.ReasoningEffort.*

class ModelOptionsTest {
    @Test
    fun oldSettingsKeepTheirModelAndProtocolWhenEffortIsAbsent() {
        val old = CommitConfig(Protocol.CHAT, "https://relay.test/v1", "deepseek-flash")
        val xml = XmlSerializer.serialize(old)
        xml.getChildren("option").removeIf { it.getAttributeValue("name") == "effort" }
        val restored = XmlSerializer.deserialize(xml, CommitConfig::class.java)
        assertEquals(old, restored)
        assertEquals(AiModel.FLASH, AiModel.find(restored.model))
        val updated = restored.copy(effort = OFF, protocol = Protocol.RESPONSES)
        assertEquals(updated, XmlSerializer.deserialize(XmlSerializer.serialize(updated), CommitConfig::class.java))
    }

    @Test
    fun catalogAndSupportedEfforts() {
        assertEquals(listOf("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6-luna"), AiProvider.OPENAI.models.map { it.id })
        assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), AiProvider.DEEPSEEK.models.map { it.id })
        val openAI = listOf(DEFAULT, LOW, MEDIUM, HIGH, XHIGH, MAX)
        assertEquals(openAI, AiModel.ASTRA.efforts(Protocol.RESPONSES))
        assertEquals(openAI - MAX, AiModel.SOL.efforts(Protocol.CHAT))
        assertEquals(ReasoningEffort.entries, AiModel.LUNA.efforts(Protocol.RESPONSES))
        for (model in AiProvider.DEEPSEEK.models) {
            assertEquals(listOf(DEFAULT, OFF, LOW, HIGH, MAX), model.efforts(Protocol.CHAT))
        }
    }

    @Test
    fun switchProviderKeepsRelayAndCompatibleEffort() {
        val old = CommitConfig(Protocol.RESPONSES, "https://api.openai.com/v1", "gpt-6.3-astra", "English", MEDIUM)
        val deep = old.switchProvider(AiProvider.DEEPSEEK)
        assertEquals("https://api.deepseek.com/chat/completions", deep.endpoint().toString())
        assertEquals("deepseek-flash", deep.model)
        assertEquals(DEFAULT, deep.effort)
        assertEquals("English", deep.language)
        val relay = old.copy(baseUrl = "https://relay.test/compatible/v1", effort = HIGH)
            .switchProvider(AiProvider.DEEPSEEK)
        assertEquals("https://relay.test/compatible/v1", relay.baseUrl)
        assertEquals(HIGH, relay.effort)
        val full = old.copy(baseUrl = "https://relay.test/v1/responses").switchProvider(AiProvider.DEEPSEEK)
        assertEquals("https://relay.test/v1/responses", full.endpoint().toString())
        assertEquals("https://api.openai.com/v1/responses", deep.switchProvider(AiProvider.OPENAI).endpoint().toString())
    }

    @Test
    fun requestUsesProtocolAndProviderAndOmitsDefault() {
        fun params(model: AiModel, protocol: Protocol, effort: ReasoningEffort) = JsonObject().apply {
            CommitConfig(protocol = protocol, model = model.id, effort = effort).addReasoning(this)
        }.toString()
        for (protocol in Protocol.entries) assertEquals("{}", params(AiModel.FLASH, protocol, DEFAULT))
        assertEquals("""{"reasoning":{"effort":"max"}}""", params(AiModel.ASTRA, Protocol.RESPONSES, MAX))
        assertEquals("""{"reasoning":{"effort":"none"}}""", params(AiModel.LUNA, Protocol.RESPONSES, OFF))
        assertEquals("""{"reasoning_effort":"low"}""", params(AiModel.SOL, Protocol.CHAT, LOW))
        assertEquals("""{"thinking":{"type":"disabled"}}""", params(AiModel.FLASH, Protocol.CHAT, OFF))
        assertEquals("""{"reasoning_effort":"max"}""", params(AiModel.PRO, Protocol.CHAT, MAX))
        assertEquals("""{"output_config":{"effort":"high"}}""", params(AiModel.PRO, Protocol.ANTHROPIC, HIGH))
        assertFailsWith<CommitError> { params(AiModel.ASTRA, Protocol.RESPONSES, OFF) }
    }
}
