package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.access.Credentials
import io.github.ragnorrs.mainbrain.domain.access.SignIn
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Codes and tokens from the platform's secure generator, digested with SHA-256. */
class SecureCredentials(private val random: SecureRandom = SecureRandom()) : Credentials {

    override fun code(): String = buildString(SignIn.CODE_LENGTH) {
        repeat(SignIn.CODE_LENGTH) { append(SignIn.CODE_ALPHABET[random.nextInt(SignIn.CODE_ALPHABET.length)]) }
    }

    override fun token(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(TOKEN_BYTES).also(random::nextBytes))

    override fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {

        /** Two hundred and fifty-six bits. */
        const val TOKEN_BYTES = 32
    }
}
