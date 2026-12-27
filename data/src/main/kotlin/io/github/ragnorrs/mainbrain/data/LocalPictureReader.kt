package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.PictureCost
import io.github.ragnorrs.mainbrain.domain.PictureReader
import io.github.ragnorrs.mainbrain.domain.PictureReaderUnavailable
import io.github.ragnorrs.mainbrain.domain.PictureReading
import io.github.ragnorrs.mainbrain.domain.record.Picture
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.Base64
import kotlin.time.measureTimedValue

/** The vision model the stack runs beside itself, over the chat route its server offers. */
class LocalPictureReader(private val baseUrl: String, engine: HttpClientEngine) : PictureReader {

    private val client = HttpClient(engine) {
        expectSuccess = false
        install(ContentNegotiation) { json(JSON) }
        install(HttpTimeout) {
            requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
            connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
            // The engine's own gap between bytes is ten seconds, and the reply comes whole at the end.
            socketTimeoutMillis = REQUEST_TIMEOUT_MILLIS
        }
    }

    override suspend fun version(): String {
        val response = landing { client.get("$baseUrl/v1/models") }
        if (response.status != HttpStatusCode.OK) throw unavailable("its models route returned ${response.status}")
        val model = response.body<Models>().data.firstOrNull()?.id ?: throw unavailable("it holds no model")
        return "$model+$PROMPT_VERSION"
    }

    override suspend fun read(picture: Picture): PictureReading {
        val (response, took) = measureTimedValue {
            landing {
                client.post("$baseUrl/v1/chat/completions") {
                    contentType(ContentType.Application.Json)
                    setBody(asked(picture))
                }
            }
        }
        return when (response.status) {
            HttpStatusCode.OK -> {
                val reply = response.body<Reply>()
                val choice = reply.choices.firstOrNull()
                val text = choice?.message?.content?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { if (choice.finishReason == CUT_AT_THE_CEILING) it + CUT_SHORT else it }
                PictureReading(text, PictureCost(reply.usage.promptTokens, reply.usage.completionTokens, took))
            }
            // The server's answer to an image it cannot decode, which no later attempt changes.
            HttpStatusCode.BadRequest -> PictureReading(text = null, cost = PictureCost(0, 0, took))
            else -> throw unavailable("reading a picture returned ${response.status}")
        }
    }

    private fun asked(picture: Picture): Asked {
        val data = Base64.getEncoder().encodeToString(picture.bytes)
        return Asked(
            messages = listOf(
                Turn(
                    listOf(
                        Part(type = "image_url", image = ImageUrl("data:${picture.mediaType};base64,$data")),
                        Part(type = "text", text = PROMPT),
                    ),
                ),
            ),
            maxTokens = MAX_TOKENS,
            temperature = 0.0,
        )
    }

    private suspend fun <T> landing(request: suspend () -> T): T = try {
        request()
    } catch (failure: IOException) {
        throw unavailable("it could not be reached (${failure.message})", failure)
    }

    private fun unavailable(detail: String, cause: Throwable? = null) =
        PictureReaderUnavailable("The vision model: $detail.", cause)

    @Serializable
    private data class Models(val data: List<Model> = emptyList())

    @Serializable
    private data class Model(val id: String)

    @Serializable
    private data class Asked(
        val messages: List<Turn>,
        @SerialName("max_tokens") val maxTokens: Int,
        val temperature: Double,
    )

    @Serializable
    private data class Turn(val content: List<Part>, val role: String = "user")

    @Serializable
    private data class Part(
        val type: String,
        val text: String? = null,
        @SerialName("image_url") val image: ImageUrl? = null,
    )

    @Serializable
    private data class ImageUrl(val url: String)

    @Serializable
    private data class Reply(val choices: List<Choice> = emptyList(), val usage: Usage = Usage())

    @Serializable
    private data class Choice(val message: Said, @SerialName("finish_reason") val finishReason: String? = null)

    @Serializable
    private data class Said(val content: String? = null)

    @Serializable
    private data class Usage(
        @SerialName("prompt_tokens") val promptTokens: Long = 0,
        @SerialName("completion_tokens") val completionTokens: Long = 0,
    )

    companion object {
        /** Changes with [PROMPT] or [MAX_TOKENS], because either changes every description. */
        const val PROMPT_VERSION = "describe-1"

        /** Georgian is left uncopied because the model writes other words in its place, and quotes them. */
        private const val PROMPT =
            "Describe what this image shows, in at most four sentences. Say what kind of image it is: a photo, " +
                "a screenshot, a scanned document, a chart. Copy out the text that matters exactly as written, " +
                "in its own language: titles, names, amounts, dates. Text in Georgian letters is the exception: say " +
                "that there is Georgian text, and do not copy, translate or explain it. Say only what is " +
                "visible. Do not guess who a person is, what happened before or after, or why it was sent."

        private const val MAX_TOKENS = 400
        private const val CUT_AT_THE_CEILING = "length"
        private const val CUT_SHORT = " [The description was cut off here; the image shows more.]"
        private const val REQUEST_TIMEOUT_MILLIS = 600_000L
        private const val CONNECT_TIMEOUT_MILLIS = 10_000L

        private val JSON = Json {
            ignoreUnknownKeys = true
            // The server reads the role, which is a default here.
            encodeDefaults = true
            explicitNulls = false
        }

        fun reaching(baseUrl: String) = LocalPictureReader(baseUrl, OkHttp.create())
    }
}
