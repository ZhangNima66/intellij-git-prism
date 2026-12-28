package io.github.zhangnima66.gitprism.commit

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.future.await
import kotlinx.coroutines.runInterruptible
import java.io.BufferedReader
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

internal class CommitError(message: String) : Exception(message)

internal enum class Protocol(val label: String, val route: String, val official: String) {
    CHAT("OpenAI Chat Completions", "chat/completions", "https://api.openai.com/v1"),
    RESPONSES("OpenAI Responses", "responses", "https://api.openai.com/v1"),
    ANTHROPIC("Anthropic Messages", "messages", "https://api.anthropic.com/v1");

    override fun toString() = label
}

internal data class CommitConfig(
    var protocol: Protocol = Protocol.CHAT,
    var baseUrl: String = Protocol.CHAT.official,
    var model: String = "",
    var language: String = "简体中文",
    var effort: ReasoningEffort = ReasoningEffort.DEFAULT,
) {
    fun endpoint(): URI {
        val base = baseUrl.trimEnd('/')
        val uri = runCatching { URI(base) }.getOrNull()
        if (uri?.host == null || uri.userInfo != null || uri.query != null || uri.fragment != null ||
            !(uri.scheme == "https" || (uri.scheme == "http" && uri.host in setOf("localhost", "127.0.0.1", "[::1]")))
        ) throw CommitError("请使用 HTTPS 服务地址（本机可使用 HTTP），不要包含凭证、查询参数或片段。")
        if (uri.path.endsWith("/" + protocol.route)) return uri
        if (Protocol.entries.any { uri.path.endsWith("/" + it.route) }) throw CommitError("接口地址与所选协议不一致。")
        return URI(base + (if (uri.path.isEmpty()) "/v1/" else "/") + protocol.route)
    }
}

private fun CommitConfig.request(key: String, input: String): HttpRequest {
    if (key.isBlank() || model.isBlank()) throw CommitError("请先在 Git Prism 设置中配置模型和 API Key。")
    val request = HttpRequest.newBuilder(endpoint()).timeout(Duration.ofSeconds(90))
        .header("Content-Type", "application/json").header("Accept", "text/event-stream")
    val body = JsonObject().apply {
        addProperty("model", model)
        addProperty("stream", true)
        addReasoning(this)
    }
    if (protocol == Protocol.ANTHROPIC) {
        request.header("x-api-key", key).header("anthropic-version", "2023-06-01")
        body.addProperty("max_tokens", 1024)
    } else {
        request.header("Authorization", "Bearer $key")
    }
    if (protocol == Protocol.RESPONSES) {
        body.addProperty("store", false)
        body.addProperty("input", input)
    } else {
        val message = JsonObject().apply {
            addProperty("role", "user")
            addProperty("content", input)
        }
        body.add("messages", JsonArray().apply { add(message) })
    }
    return request.POST(HttpRequest.BodyPublishers.ofString(body.toString())).build()
}

internal fun generate(config: CommitConfig, key: String, input: String) = flow {
    val request = config.request(key, input)
    val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(12)).build()
    try {
        val response = client.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream()).await()
        response.body().bufferedReader().use { reader ->
            if (response.statusCode() !in 200..299) {
                throw CommitError("AI 服务返回 HTTP " + response.statusCode() + "，请检查地址、协议、模型和 API Key。")
            }
            readEvents(config.protocol, reader) { emit(it) }
        }
    } catch (e: IOException) {
        // JDK 的 HTTP 输入流会将取消引发的 InterruptedException 包装成 IOException。
        currentCoroutineContext().ensureActive()
        throw e
    } finally {
        client.shutdownNow()
    }
}.flowOn(Dispatchers.IO)

internal suspend fun readEvents(protocol: Protocol, reader: BufferedReader, consume: suspend (String) -> Unit) {
    var size = 0
    while (true) {
        val line = runInterruptible { reader.readLine() } ?: throw CommitError("AI 响应中断或接口不支持流式输出。")
        if (!line.startsWith("data:")) continue
        val data = line.substring(5).trim()
        if (data == "[DONE]" && protocol == Protocol.CHAT) break
        if (data.isEmpty()) continue
        val event = try {
            JsonParser.parseString(data).asJsonObject
        } catch (_: RuntimeException) {
            throw CommitError("无法解析 AI 流式响应，请检查协议。")
        }
        val type = event.text("type")
        if (event.has("error") || type in listOf("error", "response.failed", "response.incomplete")) {
            throw CommitError("AI 服务未能完成生成，请检查模型或请求额度。")
        }
        val token = when (protocol) {
            Protocol.CHAT -> {
                val choice = event.getAsJsonArray("choices")?.firstOrNull()?.asJsonObject ?: continue
                if (choice.text("finish_reason") in listOf("length", "content_filter")) throw CommitError("AI 输出被截断。")
                choice.getAsJsonObject("delta")?.text("content")
            }
            Protocol.RESPONSES -> when (type) {
                "response.completed" -> break
                "response.output_text.delta" -> event.text("delta")
                else -> null
            }
            Protocol.ANTHROPIC -> when (type) {
                "message_stop" -> break
                "message_delta" -> {
                    if (event.getAsJsonObject("delta")?.text("stop_reason") == "max_tokens") throw CommitError("AI 输出被截断。")
                    null
                }
                "content_block_delta" -> event.getAsJsonObject("delta")?.takeIf { it.text("type") == "text_delta" }?.text("text")
                else -> null
            }
        }
        if (!token.isNullOrEmpty()) {
            size += token.length
            if (size > 8192) throw CommitError("AI 返回的提交信息过长。")
            consume(token)
        }
    }
    if (size == 0) throw CommitError("AI 未返回提交信息。")
}

private fun JsonObject.text(name: String) = get(name)?.takeIf { it.isJsonPrimitive }?.asString
