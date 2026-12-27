package io.github.ragnorrs.mainbrain.bot.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LinksTest {

    @Test
    fun `a source is its name, and its address is behind it`() {
        assertEquals(
            """The rate is 18% (<a href="https://a.example/vat">Revenue Service</a>).""",
            linked("The rate is 18% ([Revenue Service](https://a.example/vat))."),
        )
    }

    @Test
    fun `several sources on one line each keep their own address`() {
        assertEquals(
            """<a href="https://a.example/1">One</a> and <a href="https://b.example/2">Two</a>""",
            linked("[One](https://a.example/1) and [Two](https://b.example/2)"),
        )
    }

    @Test
    fun `the words are escaped, and so is what an address may hold`() {
        assertEquals(
            """A &lt; B: <a href="https://a.example/?q=1&amp;r=&quot;x&quot;">Smith &amp; Co</a> &amp; more""",
            linked("""A < B: [Smith & Co](https://a.example/?q=1&r="x") & more"""),
        )
    }

    @Test
    fun `emphasis around a link goes, and a doubled underscore inside an address stays`() {
        assertEquals(
            """<a href="https://a.example/__init__.py">Source</a>""",
            linked("**[Source](https://a.example/__init__.py)**"),
        )
    }

    @Test
    fun `brackets inside a name and an address are part of them`() {
        assertEquals(
            """<a href="https://a.example/VAT_(tax)">VAT [PDF]</a>.""",
            linked("[VAT [PDF]](https://a.example/VAT_(tax))."),
        )
    }

    @Test
    fun `an address in another script is one the platform opens`() {
        listOf("https://пример.рф/ставка", "https://xn--e1afmkfd.xn--p1ai/", "http://a.example:8080").forEach {
            assertEquals("""<a href="$it">Source</a>""", linked("[Source]($it)"))
        }
    }

    @Test
    fun `an address the platform would not open is shown beside the name`() {
        listOf(
            "ftp://a.example/x",
            "javascript:alert",
            "https://localhost/x",
            "https://user@a.example/x",
        ).forEach { address ->
            assertEquals("Source ($address)", linked("[Source]($address)"))
        }
    }

    @Test
    fun `a figure or an address is not shown for a name`() {
        listOf("1", "[1]", " ", "https://www.a.example/vat").forEach { name ->
            assertEquals(
                """<a href="https://www.a.example/vat">a.example</a>""",
                linked("[$name](https://www.a.example/vat)"),
            ) { "written as '$name'" }
        }
    }

    @Test
    fun `brackets that hold no address stay as they were written`() {
        listOf("[draft](see below)", "[draft](below)", "[a] (b)", "[open](https://a.example/x", "f[0](x)").forEach {
            assertEquals(it, linked(it))
        }
    }

    @Test
    fun `a very long run after a bracket is read without running out of stack`() {
        val words = "word ".repeat(20_000)

        assertEquals("[$words", linked("[$words"))
        val address = "https://a.example/" + "x".repeat(50_000)
        assertEquals("""<a href="$address">N</a>""", linked("[N]($address)"))
    }

    @Test
    fun `a link is spelled out where it is longer than the room there is`() {
        val body = linked("Rate: [Service](https://a.example/vat).")

        assertEquals("Rate: Service (https://a.example/vat).", spelledOut(body))
        assertEquals(body, spelledOut(body, longest = 100))
    }
}
