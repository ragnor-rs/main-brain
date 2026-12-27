package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.PictureReaderUnavailable
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Picture
import io.github.ragnorrs.mainbrain.domain.record.Source
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

/** The vision model's client, answered from a script: the wire contract and what each refusal means. */
class LocalPictureReaderTest {

    private val asked = mutableListOf<String>()

    @Test
    fun `the version names the model that answers and the instruction it was given`(): Unit = runBlocking {
        val reader = answering("""{"data":[{"id":"a-model"}]}""")

        assertEquals("a-model+${LocalPictureReader.PROMPT_VERSION}", reader.version())
    }

    @Test
    fun `the image travels in the request and its cost comes back with the reading`(): Unit = runBlocking {
        val reader = answering(
            """{"choices":[{"message":{"content":" A chart. "}}],""" +
                """"usage":{"prompt_tokens":700,"completion_tokens":60}}""",
        )

        val reading = reader.read(PICTURE)

        assertEquals("A chart.", reading.text)
        assertEquals(700L to 60L, reading.cost.inputTokens to reading.cost.outputTokens)
        assertTrue("data:image/jpeg;base64,AQID" in asked.single()) { asked.single() }
    }

    @Test
    fun `a description cut at its ceiling says so`(): Unit = runBlocking {
        val reader = answering(
            """{"choices":[{"message":{"content":"Total: 1"},"finish_reason":"length"}]}""",
        )

        assertEquals(
            "Total: 1 [The description was cut off here; the image shows more.]",
            reader.read(PICTURE).text,
        )
    }

    @Test
    fun `an image it cannot decode is a reading of nothing, and a server that is not up is a failure`(): Unit =
        runBlocking {
            assertNull(answering("{}", HttpStatusCode.BadRequest).read(PICTURE).text)
            assertFailsWith<PictureReaderUnavailable> {
                answering("{}", HttpStatusCode.ServiceUnavailable).read(PICTURE)
            }
            assertFailsWith<PictureReaderUnavailable> {
                answering("{}", HttpStatusCode.ServiceUnavailable).version()
            }
        }

    private fun answering(body: String, status: HttpStatusCode = HttpStatusCode.OK) = LocalPictureReader(
        "http://vision:8080",
        MockEngine { request ->
            asked += request.body.toByteArray().decodeToString()
            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
        },
    )

    private companion object {
        val PICTURE = Picture(ExternalId(Source.TELEGRAM, "1/2"), "image/jpeg", byteArrayOf(1, 2, 3))
    }
}
