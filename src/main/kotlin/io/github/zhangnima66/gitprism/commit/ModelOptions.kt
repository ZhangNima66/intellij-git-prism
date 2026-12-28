package io.github.zhangnima66.gitprism.commit

import com.google.gson.JsonObject
import io.github.zhangnima66.gitprism.commit.ReasoningEffort.*

internal enum class AiProvider(private val label: String, val defaultProtocol: Protocol) {
    OPENAI("OpenAI", Protocol.RESPONSES),
    DEEPSEEK("DeepSeek", Protocol.CHAT);

    val models get() = AiModel.entries.filter { it.provider == this }

    fun officialUrl(protocol: Protocol) = when (this) {
        OPENAI -> Protocol.RESPONSES.official
        DEEPSEEK -> when (protocol) {
            Protocol.ANTHROPIC -> "https://api.deepseek.com/anthropic/v1"
            else -> "https://api.deepseek.com/" + protocol.route
        }
    }

    override fun toString() = label
}

internal enum class ReasoningEffort(private val label: String) {
    DEFAULT("跟随模型"), OFF("关闭"), LOW("Low"), MEDIUM("Medium"), HIGH("High"), XHIGH("XHigh"), MAX("Max");

    override fun toString() = label
}

internal enum class AiModel(val provider: AiProvider, val id: String, private val label: String) {
    ASTRA(AiProvider.OPENAI, "gpt-6.3-astra", "GPT-6.3 Astra"),
    SOL(AiProvider.OPENAI, "gpt-6.2-sol", "GPT-6.2 Sol"),
    LUNA(AiProvider.OPENAI, "gpt-6-luna", "GPT-6 Luna"),
    FLASH(AiProvider.DEEPSEEK, "deepseek-flash", "DeepSeek Flash"),
    PRO(AiProvider.DEEPSEEK, "deepseek-v4-pro", "DeepSeek V4 Pro");

    fun efforts(protocol: Protocol): List<ReasoningEffort> = when {
        provider == AiProvider.DEEPSEEK -> listOf(DEFAULT, OFF, LOW, HIGH, MAX)
        protocol == Protocol.ANTHROPIC -> listOf(DEFAULT)
        else -> ReasoningEffort.entries.filterNot {
            (it == OFF && this != LUNA) || (it == MAX && protocol == Protocol.CHAT)
        }
    }

    override fun toString() = label

    companion object {
        fun find(id: String) = entries.firstOrNull { it.id == id }
    }
}

private fun String.isOfficial(): Boolean {
    val base = trim().trimEnd('/')
    return base.isEmpty() || listOf("https://api.openai.com", "https://api.deepseek.com", "https://api.anthropic.com")
        .any { base == it || base.startsWith("$it/") }
}

internal fun CommitConfig.switchProvider(provider: AiProvider): CommitConfig {
    val first = provider.models.first()
    val official = baseUrl.isOfficial()
    // 完整中转地址已经指明了协议，保留地址和对应协议。
    val route = Protocol.entries.find { baseUrl.trimEnd('/').endsWith("/" + it.route) }
    val next = if (official) provider.defaultProtocol else route ?: provider.defaultProtocol
    return copy(
        protocol = next,
        baseUrl = if (official) provider.officialUrl(next) else baseUrl,
        model = first.id,
        effort = effort.takeIf { it in first.efforts(next) } ?: DEFAULT,
    )
}

internal fun CommitConfig.addReasoning(body: JsonObject) {
    if (effort == DEFAULT) return
    val selected = AiModel.find(model)
    if (selected == null || effort !in selected.efforts(protocol)) throw CommitError("当前模型或协议不支持所选思考强度。")
    val value = if (effort == OFF) "none" else effort.name.lowercase()
    val level = JsonObject().apply { addProperty("effort", value) }
    when {
        protocol == Protocol.RESPONSES -> body.add("reasoning", level)
        selected.provider == AiProvider.DEEPSEEK && effort == OFF ->
            body.add("thinking", JsonObject().apply { addProperty("type", "disabled") })
        protocol == Protocol.CHAT -> body.addProperty("reasoning_effort", value)
        else -> body.add("output_config", level)
    }
}
