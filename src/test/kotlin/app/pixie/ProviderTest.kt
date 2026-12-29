package app.pixie

import app.pixie.ai.AiRequest
import app.pixie.ai.GeminiProvider
import app.pixie.ai.Http
import app.pixie.ai.OpenAiCompatProvider
import app.pixie.ai.Msg
import app.pixie.data.ProviderIds
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProviderTest {
    private fun fake(code: Int, body: String) {
        Http.client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("text/event-stream".toMediaType())).build()
        }).build()
    }

    private val req = AiRequest("sys", listOf(Msg.User("hi")), false, "m", "k")

    @Test
    fun geminiStreamsTextAndSkipsThoughts() = runBlocking {
        fake(
            200,
            "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Ha\"}]}}]}\n\n" +
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"geheim\",\"thought\":true},{\"text\":\"llo\"}]}}]}\n\n",
        )
        val sb = StringBuilder()
        GeminiProvider().turn(req, { sb.append(it) }, {})
        assertEquals("Hallo", sb.toString())
    }

    @Test
    fun openAiCompatStreams() = runBlocking {
        fake(200, "data: {\"choices\":[{\"delta\":{\"content\":\"Hey\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"!\"}}]}\n\ndata: [DONE]\n\n")
        val sb = StringBuilder()
        OpenAiCompatProvider(ProviderIds.GROQ, "https://x/y").turn(req, { sb.append(it) }, {})
        assertEquals("Hey!", sb.toString())
    }

    @Test
    fun rateLimitIsMapped() = runBlocking {
        fake(429, "{\"error\":{\"message\":\"quota\"}}")
        try {
            GeminiProvider().turn(req, {}, {})
            fail("sollte werfen")
        } catch (e: app.pixie.ai.AiException) {
            assertEquals(app.pixie.ai.ErrorKind.RateLimit, e.kind)
            assertTrue(e.fallbackWorthy)
        }
    }

    @Test
    fun geminiReturnsToolCall() = runBlocking {
        fake(200, "data: {\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"calculate\",\"args\":{\"expression\":\"2+2\"}},\"thoughtSignature\":\"abc\"}]}}]}\n\n")
        val r = GeminiProvider().turn(req, {}, {})
        assertEquals(1, r.calls.size)
        assertEquals("calculate", r.calls[0].name)
        assertTrue(r.raw!!.contains("thoughtSignature"))
    }

    @Test
    fun openAiToolCallsAreAssembledFromDeltas() = runBlocking {
        fake(
            200,
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c1\",\"function\":{\"name\":\"web_search\",\"arguments\":\"{\\\"qu\"}}]}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"ery\\\":\\\"wetter\\\"}\"}}]}}]}\n\ndata: [DONE]\n\n",
        )
        val r = OpenAiCompatProvider(ProviderIds.GROQ, "https://x/y").turn(req, {}, {})
        assertEquals("web_search", r.calls[0].name)
        assertEquals("wetter", (r.calls[0].args["query"] as kotlinx.serialization.json.JsonPrimitive).content)
    }
}
