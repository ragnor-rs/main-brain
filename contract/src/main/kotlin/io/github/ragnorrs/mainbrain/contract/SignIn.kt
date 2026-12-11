package io.github.ragnorrs.mainbrain.contract

import kotlinx.serialization.Serializable

/**
 * An interface that already admits [person] asking for a sign-in code to hand them.
 *
 * Sent with the shared secret, so only an interface on the host can ask, and [person] is whatever
 * that interface admits the person by — the bot sends the sender identifier its allowlist holds.
 * The backend cannot check it and does not try: an interface holding the secret is already trusted
 * with everything else.
 */
@Serializable
data class SignInCodeRequest(val person: String)

/** The code, and the instant it stops working, in the form every instant on the wire is written. */
@Serializable
data class SignInCode(val code: String, val expiresAt: String)

/**
 * An interface that admits [person] asking for every app session they hold to end — how a lost
 * device is cut off. Sent with the shared secret, as a code request is.
 */
@Serializable
data class SignOutEverywhereRequest(val person: String)

/** A client off the host trading a code for a session. Sent with no credential at all. */
@Serializable
data class SignInRequest(val code: String)

/**
 * The session the client presents from then on, as `Authorization: Bearer <token>`.
 *
 * It holds no shared secret and stands in for none: a session reaches what a person asks, and
 * cannot ask for a code.
 */
@Serializable
data class SignedIn(val token: String, val expiresAt: String)
