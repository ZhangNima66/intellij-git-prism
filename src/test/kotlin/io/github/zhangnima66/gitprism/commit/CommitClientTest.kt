package io.github.zhangnima66.gitprism.commit

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.*

class CommitClientTest {
    @Test
    fun `stop cancels a stream while the provider is silent`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val release = CountDownLatch(1)
        server.createContext("/") { exchange ->
            exchange.requestBody.readBytes()
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.bufferedWriter().use {
                it.write("data: {\"choices\":[{\"delta\":{\"content\":\"fix: \"}}]}\n\n")
                it.flush()
                release.await(8, TimeUnit.SECONDS)
            }
        }
        server.start()
        try {
            val config = CommitConfig(baseUrl = "http://127.0.0.1:${server.address.port}/v1", model = "test")
            runBlocking {
                val received = CompletableDeferred<String>()
                val job = launch { generate(config, "test-key", "diff").collect { received.complete(it) } }
                withTimeout(4000) {
                    assertEquals("fix: ", received.await())
                    job.cancelAndJoin()
                }
            }
        } finally {
            release.countDown()
            server.stop(0)
        }
    }

    @Test
    fun `official and relay endpoints accept base or complete URL`() {
        assertEquals("https://api.openai.com/v1/chat/completions", CommitConfig().endpoint().toString())
        assertEquals("https://relay.test/api/v1/responses", CommitConfig(
            Protocol.RESPONSES, "https://relay.test/api/v1/responses/",
        ).endpoint().toString())
        assertEquals("https://api.anthropic.com/v1/messages", CommitConfig(
            Protocol.ANTHROPIC, "https://api.anthropic.com",
        ).endpoint().toString())
        for (url in listOf("http://relay.test", "https://key@example.test", "file:///x", "https://x.test?key=token")) {
            assertFailsWith<CommitError> { CommitConfig(baseUrl = url).endpoint() }
        }
    }

    @Test
    fun `stream only visible content from all three protocols`() {
        val chat = listOf(
            """{"choices":[{"delta":{"reasoning_content":"hidden"}}]}""",
            """{"choices":[{"delta":{"content":"feat: "}}]}""",
            """{"choices":[{"delta":{"content":"增加筛选"}}]}""", "[DONE]",
        )
        val responses = listOf(
            """{"type":"response.output_text.delta","delta":"feat: "}""",
            """{"type":"response.output_text.delta","delta":"增加筛选"}""",
            """{"type":"response.completed"}""",
        )
        val anthropic = listOf(
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"feat: "}}""",
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"增加筛选"}}""",
            """{"type":"message_stop"}""",
        )
        for ((protocol, events) in Protocol.entries.zip(listOf(chat, responses, anthropic))) {
            val received = AtomicReference<List<String>>()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                val headers = exchange.requestHeaders
                received.set(listOf(exchange.requestURI.path,
                    headers.getFirst("Authorization") ?: headers.getFirst("x-api-key"),
                    exchange.requestBody.bufferedReader().readText()))
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                exchange.responseBody.bufferedWriter().use { out ->
                    out.write(": ping\n\n")
                    for (event in events) {
                        out.write("data: $event\n\n")
                        out.flush()
                    }
                }
            }
            server.start()
            try {
                val config = CommitConfig(
                    protocol, "http://127.0.0.1:${server.address.port}/v1", AiModel.FLASH.id, effort = ReasoningEffort.LOW,
                )
                val tokens = runBlocking { generate(config, "test-key", "selected-diff").toList() }
                assertEquals(listOf("feat: ", "增加筛选"), tokens)
                val (path, auth, body) = received.get()
                assertEquals("/v1/" + listOf("chat/completions", "responses", "messages")[protocol.ordinal], path)
                assertEquals(if (protocol == Protocol.ANTHROPIC) "test-key" else "Bearer test-key", auth)
                val json = JsonParser.parseString(body).asJsonObject
                assertTrue(json["stream"].asBoolean)
                assertEquals("deepseek-flash", json["model"].asString)
                val effort = when (protocol) {
                    Protocol.CHAT -> json["reasoning_effort"]
                    Protocol.RESPONSES -> json.getAsJsonObject("reasoning")["effort"]
                    Protocol.ANTHROPIC -> json.getAsJsonObject("output_config")["effort"]
                }
                assertEquals("low", effort.asString)
                assertContains(body, "selected-diff")
                assertFalse(body.contains("test-key"))
            } finally {
                server.stop(0)
            }
        }
    }

    @Test
    fun `reject missing output interrupted streams and provider errors without leaking payloads`() {
        for (event in listOf("[DONE]", """{"error":{"message":"secret"}}""", "secret",
            """{"choices":[{"delta":{"content":"feat: partial"}}]}""")) {
            val error = assertFailsWith<CommitError> {
                runBlocking { readEvents(Protocol.CHAT, "data: $event\n\n".reader().buffered()) {} }
            }
            assertFalse(error.message.orEmpty().contains("secret"))
        }
    }
}
