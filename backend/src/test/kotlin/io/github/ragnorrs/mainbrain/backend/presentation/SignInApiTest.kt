package io.github.ragnorrs.mainbrain.backend.presentation

import io.github.ragnorrs.mainbrain.contract.Failure
import io.github.ragnorrs.mainbrain.contract.MessageKey
import io.github.ragnorrs.mainbrain.contract.SignInCode
import io.github.ragnorrs.mainbrain.contract.SignInCodeRequest
import io.github.ragnorrs.mainbrain.contract.SignInRequest
import io.github.ragnorrs.mainbrain.contract.SignOutEverywhereRequest
import io.github.ragnorrs.mainbrain.contract.SignedIn
import io.github.ragnorrs.mainbrain.data.SecureCredentials
import io.github.ragnorrs.mainbrain.domain.access.AccessStore
import io.github.ragnorrs.mainbrain.domain.access.Person
import io.github.ragnorrs.mainbrain.domain.access.SignIn
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * The surface as a client off the host meets it: a code asked for by the bot, traded for a session,
 * the session presented, and ended.
 *
 * The read under test is [UNRESOLVED], because it is the one route here that needs no answer path —
 * what is being established is that the guard admits a session where it admits the secret, and
 * which route answers once admitted is the rest of the suite's business.
 */
class SignInApiTest {

    @Test
    fun `a code from the bot is traded for a session that reaches what the secret reaches`(): Unit = testApplication {
        serving()
        val client = jsonClient()

        val token = signedIn(client)

        assertEquals(HttpStatusCode.OK, client.get(UNRESOLVED) { bearerAuth(token) }.status)
    }

    @Test
    fun `a request with neither the secret nor a session gets nothing`(): Unit = testApplication {
        serving()
        val client = jsonClient()

        val bare = client.get(UNRESOLVED)
        val forged = client.get(UNRESOLVED) { bearerAuth("not-a-session") }

        assertEquals(HttpStatusCode.Unauthorized, bare.status)
        assertEquals(MessageKey.REQUEST_UNAUTHORISED, bare.body<Failure>().key)
        assertEquals(HttpStatusCode.Unauthorized, forged.status)
    }

    @Test
    fun `a signed-out session gets nothing, and the sign-out ends only that session`(): Unit = testApplication {
        serving()
        val client = jsonClient()
        val leaving = signedIn(client)
        val staying = signedIn(client)

        assertEquals(HttpStatusCode.NoContent, client.post(SIGN_OUT) { bearerAuth(leaving) }.status)

        assertEquals(HttpStatusCode.Unauthorized, client.get(UNRESOLVED) { bearerAuth(leaving) }.status)
        assertEquals(HttpStatusCode.OK, client.get(UNRESOLVED) { bearerAuth(staying) }.status)
    }

    @Test
    fun `a code works once and a code nobody issued not at all`(): Unit = testApplication {
        serving()
        val client = jsonClient()
        val code = codeFor(client)

        assertEquals(HttpStatusCode.OK, redeem(client, code).status)
        val again = redeem(client, code)
        val guessed = redeem(client, "ABCDEFGH")

        assertEquals(HttpStatusCode.Unauthorized, again.status)
        assertEquals(MessageKey.REQUEST_UNAUTHORISED, again.body<Failure>().key)
        assertEquals(HttpStatusCode.Unauthorized, guessed.status)
    }

    @Test
    fun `only the secret can ask for a code, so a session cannot mint itself another`(): Unit = testApplication {
        serving()
        val client = jsonClient()
        val token = signedIn(client)

        val bySession = client.post(SIGN_IN_CODE) {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(SignInCodeRequest(PERSON))
        }
        val byNobody = client.post(SIGN_IN_CODE) {
            contentType(ContentType.Application.Json)
            setBody(SignInCodeRequest(PERSON))
        }

        assertEquals(HttpStatusCode.Unauthorized, bySession.status)
        assertEquals(HttpStatusCode.Unauthorized, byNobody.status)
    }

    @Test
    fun `a session cannot reach the code route by spelling its path another way`(): Unit = testApplication {
        serving()
        val client = jsonClient()
        val token = signedIn(client)

        listOf("/sign-in/%63ode", "/sign-in/code/", "/sign-in/./code", "/SIGN-IN/code").forEach { spelled ->
            val response = client.post(spelled) {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(SignInCodeRequest(PERSON))
            }
            assertFalse(response.status == HttpStatusCode.OK) {
                "A session was issued a code at $spelled, so a client that signed in can sign itself in again."
            }
        }
    }

    @Test
    fun `nobody the backend does not admit is issued a code`(): Unit = testApplication {
        serving()

        val response = jsonClient().post(SIGN_IN_CODE) {
            header(SECRET_HEADER, SECRET)
            contentType(ContentType.Application.Json)
            setBody(SignInCodeRequest("999"))
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertEquals(MessageKey.REQUEST_UNAUTHORISED, response.body<Failure>().key)
    }

    @Test
    fun `a person taken off the allowlist holds a session that opens nothing`(): Unit = testApplication {
        serving()
        val client = jsonClient()
        val token = signedIn(client)

        admitted -= PERSON

        assertEquals(HttpStatusCode.Unauthorized, client.get(UNRESOLVED) { bearerAuth(token) }.status)
    }

    @Test
    fun `signing out everywhere ends every session of that person and nobody else's`(): Unit = testApplication {
        serving()
        val client = jsonClient()
        val lost = signedIn(client)
        val kept = signedIn(client)
        val other = signedIn(client, OTHER)

        val response = signOutEverywhere(client, PERSON) { header(SECRET_HEADER, SECRET) }

        assertEquals(HttpStatusCode.NoContent, response.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get(UNRESOLVED) { bearerAuth(lost) }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.get(UNRESOLVED) { bearerAuth(kept) }.status)
        assertEquals(HttpStatusCode.OK, client.get(UNRESOLVED) { bearerAuth(other) }.status)
    }

    @Test
    fun `only the secret can sign a person out everywhere, however the path is spelled`(): Unit = testApplication {
        serving()
        val client = jsonClient()
        val token = signedIn(client)
        val victim = signedIn(client, OTHER)

        listOf(SIGN_OUT_EVERYWHERE, "/sign-out/%65verywhere").forEach { spelled ->
            val response = client.post(spelled) {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(SignOutEverywhereRequest(OTHER))
            }
            assertEquals(HttpStatusCode.Unauthorized, response.status) { "A session signed somebody out at $spelled." }
        }
        assertEquals(HttpStatusCode.OK, client.get(UNRESOLVED) { bearerAuth(victim) }.status)
    }

    @Test
    fun `a wrong secret is refused even beside a live session`(): Unit = testApplication {
        serving()
        val client = jsonClient()
        val token = signedIn(client)

        val response = client.get(UNRESOLVED) {
            header(SECRET_HEADER, "wrong")
            bearerAuth(token)
        }

        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `a code for nobody is malformed`(): Unit = testApplication {
        serving()

        val response = jsonClient().post(SIGN_IN_CODE) {
            header(SECRET_HEADER, SECRET)
            contentType(ContentType.Application.Json)
            setBody(SignInCodeRequest(" "))
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `nothing the store keeps is the code or the token`(): Unit = testApplication {
        val store = InMemoryAccessStore()
        serving(store)
        val client = jsonClient()
        val code = codeFor(client)
        val token = redeem(client, code).body<SignedIn>().token

        assertFalse(code in store.codes.keys || token in store.sessions.keys)
    }

    @Test
    fun `a bearer header is read by its scheme and nothing else`() {
        assertEquals("abc", bearerToken("Bearer abc"))
        assertEquals("abc", bearerToken("bearer  abc "))
        assertEquals(null, bearerToken("Basic abc"))
        assertEquals(null, bearerToken("Bearer "))
        assertEquals(null, bearerToken(null))
    }

    /** Who the backend admits, which a case may change while the application runs. */
    private val admitted = mutableSetOf(PERSON, OTHER)

    private fun ApplicationTestBuilder.serving(store: InMemoryAccessStore = InMemoryAccessStore()) {
        application {
            api(
                secret = SECRET,
                runner = null,
                serving = { true },
                samplingFloor = 0.5,
                unresolved = { _, _ -> emptyList() },
                signIn = SignIn(store, SecureCredentials(), admitted = { it.value in admitted }),
            )
        }
    }

    private fun ApplicationTestBuilder.jsonClient() = createClient { install(ContentNegotiation) { json() } }

    private suspend fun codeFor(client: HttpClient, person: String = PERSON): String =
        client.post(SIGN_IN_CODE) {
            header(SECRET_HEADER, SECRET)
            contentType(ContentType.Application.Json)
            setBody(SignInCodeRequest(person))
        }.body<SignInCode>().code

    private suspend fun redeem(client: HttpClient, code: String) =
        client.post(SIGN_IN) {
            contentType(ContentType.Application.Json)
            setBody(SignInRequest(code))
        }

    private suspend fun signedIn(client: HttpClient, person: String = PERSON): String =
        redeem(client, codeFor(client, person)).body<SignedIn>().token

    private suspend fun signOutEverywhere(client: HttpClient, person: String, block: HttpRequestBuilder.() -> Unit) =
        client.post(SIGN_OUT_EVERYWHERE) {
            block()
            contentType(ContentType.Application.Json)
            setBody(SignOutEverywhereRequest(person))
        }

    private companion object {

        const val SECRET = "a-secret"

        const val PERSON = "421"

        const val OTHER = "422"
    }
}

/** The store as two maps, holding what the real one holds: digests, never values. */
internal class InMemoryAccessStore : AccessStore {

    data class Kept(val person: Person, val expiresAt: Instant, var closedAt: Instant? = null)

    val codes = mutableMapOf<String, Kept>()

    val sessions = mutableMapOf<String, Kept>()

    override suspend fun keepCode(digest: String, person: Person, expiresAt: Instant) {
        codes[digest] = Kept(person, expiresAt)
    }

    override suspend fun redeemCode(digest: String, at: Instant): Person? =
        codes[digest]?.takeIf { it.closedAt == null && at < it.expiresAt }?.also { it.closedAt = at }?.person

    override suspend fun keepSession(digest: String, person: Person, expiresAt: Instant) {
        sessions[digest] = Kept(person, expiresAt)
    }

    override suspend fun sessionHolder(digest: String, at: Instant): Person? =
        sessions[digest]?.takeIf { it.closedAt == null && at < it.expiresAt }?.person

    override suspend fun endSession(digest: String, at: Instant): Boolean =
        sessions[digest]?.takeIf { it.closedAt == null }?.also { it.closedAt = at } != null

    override suspend fun endSessionsOf(person: Person, at: Instant): Int =
        sessions.values.filter { it.person == person && it.closedAt == null }.onEach { it.closedAt = at }.size
}
