package io.github.ragnorrs.mainbrain.domain.record

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What reads as a secret, from both sides.
 *
 * **Both, because either alone passes for a broken detector.** One that masks everything satisfies
 * the first half, and one that masks nothing satisfies the second.
 *
 * Every text here is invented. The corpus's own scripts are written as escapes, as everywhere in
 * Kotlin here, and an issuer's key is assembled so that no line of this file is shaped like one.
 */
class SecretsTest {

    @Test
    fun `a value said to be a secret is withheld and the rest of the message stays`() {
        listOf(
            "password: hunter" to
                "password: $WITHHELD",
            "Password is Tr0ub4dor, thanks" to
                "Password is $WITHHELD, thanks",
            "the server is up, password: Tr0ub4dor, check it by Friday" to
                "the server is up, password: $WITHHELD, check it by Friday",
            "password for the guest network: summer2024" to
                "password for the guest network: $WITHHELD",
            "DB_PASSWORD=pa\$\$word" to
                "DB_PASSWORD=$WITHHELD",
            "password:\nqwerty123" to
                "password:\n$WITHHELD",
            "PIN 4821" to
                "PIN $WITHHELD",
            "\u043F\u0430\u0440\u043E\u043B\u044C: \u0440\u043E\u043C\u0430\u0448\u043A\u0430" to
                "\u043F\u0430\u0440\u043E\u043B\u044C: $WITHHELD",
            "\u041F\u0430\u0440\u043E\u043B\u044C \u043E\u0442 \u0441\u0435\u0442\u0438: qwerty123. \u0414\u0430" to
                "\u041F\u0430\u0440\u043E\u043B\u044C \u043E\u0442 \u0441\u0435\u0442\u0438: $WITHHELD. \u0414\u0430",
            "\u0441 \u043F\u0430\u0440\u043E\u043B\u0435\u043C qwerty123" to
                "\u0441 \u043F\u0430\u0440\u043E\u043B\u0435\u043C $WITHHELD",
            "\u043F\u0430\u0440\u043E\u043B\u044C \u2014 \u00ABZima!2024\u00BB" to
                "\u043F\u0430\u0440\u043E\u043B\u044C \u2014 \u00AB$WITHHELD\u00BB",
            "\u043F\u0438\u043D-\u043A\u043E\u0434 4821" to
                "\u043F\u0438\u043D-\u043A\u043E\u0434 $WITHHELD",
            "API \u043A\u043B\u044E\u0447: a1b2c3d4e5" to
                "API \u043A\u043B\u044E\u0447: $WITHHELD",
            "\u10DE\u10D0\u10E0\u10DD\u10DA\u10D8: zamtari7" to
                "\u10DE\u10D0\u10E0\u10DD\u10DA\u10D8: $WITHHELD",
            "access_token = 9f8e7d6c5b4a" to
                "access_token = $WITHHELD",
            "postgres://app:s3cr3t@db.internal/main" to
                "postgres://app:$WITHHELD@db.internal/main",
            "https://files.example/a?id=7&token=Ab12Cd34Ef56Gh78Ij&x=1" to
                "https://files.example/a?id=7&token=$WITHHELD&x=1",
        ).forEach { (text, expected) -> assertEquals(expected, text.withSecretsWithheld()) }
    }

    @Test
    fun `a key in its issuer's own shape is withheld with nothing beside it`() {
        val run = "aB3dE5gH7jK9mN1pQ2sT4vW6xY8zA0cD2fG"
        listOf(
            "sk-" + "ant-" + run,
            "sk_" + "live_" + run,
            "gh" + "p_" + run,
            "glpat" + "-" + run,
            "xox" + "b-" + run,
            "AK" + "IA" + "ABCDEFGH12345678",
            "AI" + "za" + run,
            "123456789" + ":" + run,
            "ey" + "J" + run + "." + run + "." + run,
        ).forEach { key ->
            assertEquals("here it is $WITHHELD ok", "here it is $key ok".withSecretsWithheld(), "missed $key")
        }
    }

    @Test
    fun `a private key is withheld whole, and to the end where it was cut short`() {
        val begin = "-----BEGIN " + "PRIVATE KEY-----"
        val end = "-----END " + "PRIVATE KEY-----"

        assertEquals("a\n$WITHHELD\nb", "a\n$begin\nMIIE\nabcd\n$end\nb".withSecretsWithheld())
        assertEquals("a\n$WITHHELD", "a\n$begin\nMIIE\nabcd".withSecretsWithheld())
    }

    @Test
    fun `what only looks like an identifier, and talk about a password, are left alone`() {
        listOf(
            "the password has changed, ask me tomorrow",
            "I forgot the password again",
            "password: see https://docs.example/reset for the steps",
            "we spent 24000 tokens on this",
            "the token price rose",
            "secret santa: everybody brings something",
            "\u043F\u0430\u0440\u043E\u043B\u044C \u043F\u043E\u043C\u0435\u043D\u044F\u043B\u0438",
            "\u043A\u043B\u044E\u0447 \u043E\u0442 \u043E\u0444\u0438\u0441\u0430",
            "password: same as before",
            "\u043A\u043B\u044E\u0447\u0435\u0432\u043E\u0439: 24 %",
            "\u043F\u0430\u0441\u0441\u0430\u0436\u0438\u0440\u044B: 120 \u0447\u0435\u043B\u043E\u0432\u0435\u043A",
            "passport 4510 123456",
            "invoice INV-2024-000123 for 12500 USD",
            "order 7f3c2a1b-9d4e-4c6f-8a2b-1e5d7c9b0a3f",
            "commit 9fceb02d0ae598e95dc970b74767f19372d61af8",
            "https://docs.example/document/d/1A2b3C4d5E6f7G8h9I0jKlMnOpQrStUv/edit",
            "MESSAGE:TELEGRAM:-1001234567890/12345678#0",
            "+995 555 12 34 56, call after 18:30",
            "https://host.example:8080/path",
        ).forEach { text -> assertEquals(text, text.withSecretsWithheld()) }
    }

    @Test
    fun `withholding twice is withholding once`() {
        val once = "password: hunter, token: a1b2c3d4e5".withSecretsWithheld()

        assertEquals("password: $WITHHELD, token: $WITHHELD", once)
        assertEquals(once, once.withSecretsWithheld())
    }
}
