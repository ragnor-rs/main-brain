package io.github.ragnorrs.mainbrain.backend.presentation

import io.github.ragnorrs.mainbrain.contract.Failure
import io.github.ragnorrs.mainbrain.contract.MessageKey
import io.github.ragnorrs.mainbrain.contract.SignInCode
import io.github.ragnorrs.mainbrain.contract.SignInCodeRequest
import io.github.ragnorrs.mainbrain.contract.SignInRequest
import io.github.ragnorrs.mainbrain.contract.SignedIn
import io.github.ragnorrs.mainbrain.domain.access.Person
import io.github.ragnorrs.mainbrain.domain.access.SignIn
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import org.slf4j.LoggerFactory

/** Where an interface holding the secret asks for a code to hand a person it admits. */
internal const val SIGN_IN_CODE = "/sign-in/code"

/** Where a client off the host trades a code for a session. Open, as it has to be. */
internal const val SIGN_IN = "/sign-in"

/** Where a client ends the session it presents. */
internal const val SIGN_OUT = "/sign-out"

private val log = LoggerFactory.getLogger("io.github.ragnorrs.mainbrain.backend.presentation.SignIn")

/**
 * Signing a person in to a client that holds no shared secret — see [SignIn] for the design.
 *
 * **Nothing logged names the person or carries a code or a token.** The person is an identifier the
 * interface's allowlist holds, and a log carrying it is a log carrying the allowlist; the other two
 * are credentials.
 */
internal fun Route.signInRoutes(signIn: SignIn) {
    post(SIGN_IN_CODE) {
        val asked = call.receive<SignInCodeRequest>()
        if (asked.person.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, Failure(MessageKey.REQUEST_MALFORMED))
        }
        val issued = signIn.code(Person(asked.person))
        log.info("Issued a sign-in code, live until {}.", issued.expiresAt)
        call.respond(SignInCode(code = issued.code, expiresAt = issued.expiresAt.toString()))
    }

    post(SIGN_IN) {
        val session = signIn.redeem(call.receive<SignInRequest>().code)
        if (session == null) {
            // Unknown, expired and used are one refusal, so a caller guessing learns nothing.
            log.warn("Refused a sign-in with a code that is not live.")
            return@post call.respond(HttpStatusCode.Unauthorized, Failure(MessageKey.REQUEST_UNAUTHORISED))
        }
        log.info("Signed a person in, until {}.", session.expiresAt)
        call.respond(SignedIn(token = session.token, expiresAt = session.expiresAt.toString()))
    }

    post(SIGN_OUT) {
        // The guard has admitted either a session or the secret. The secret has no session to end.
        val token = bearerToken(call.request.headers[HttpHeaders.Authorization])
            ?: return@post call.respond(HttpStatusCode.BadRequest, Failure(MessageKey.REQUEST_MALFORMED))
        signIn.signOut(token)
        log.info("Ended a session.")
        call.respond(HttpStatusCode.NoContent)
    }
}

/** The token an `Authorization: Bearer <token>` header carries, or `null`. */
internal fun bearerToken(header: String?): String? {
    val (scheme, token) = header?.trim()?.split(' ', limit = 2)?.takeIf { it.size == 2 } ?: return null
    return token.trim().takeIf { scheme.equals(BEARER, ignoreCase = true) && it.isNotEmpty() }
}

private const val BEARER = "Bearer"
