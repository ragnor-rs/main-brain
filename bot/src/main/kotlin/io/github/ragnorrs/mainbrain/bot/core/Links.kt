package io.github.ragnorrs.mainbrain.bot.core

/**
 * The one element a reply carries whose opening tag holds data: a source's name, with its address
 * behind it.
 *
 * An answer's prose writes a source as `[name](address)`, and this interface decides what that looks
 * like. It is read here rather than sent as a tag because everything a model wrote is escaped on the
 * way out, and only what this interface composes may be markup.
 *
 * **Apart from [MARKUP] on purpose.** That vocabulary is what the splitter closes on one piece and
 * reopens on the next, and what a locale bundle may hold. A link is neither: its opener has no fixed
 * length to reserve room for, so the splitter keeps it whole instead, and no bundle carries one.
 */

/** A link as this interface composes it: its address, then the name it covers. */
internal val LINK = Regex("""<a href="([^"]*)">([^<]*)</a>""")

/**
 * One line somebody else wrote, made safe to send, with each source it names made clickable.
 *
 * The addresses are set aside first and put back last. Emphasis is taken out and the reserved
 * characters are escaped over the words alone, because an address may hold a doubled underscore of
 * its own, while emphasis may wrap a whole link.
 */
internal fun linked(text: String): String {
    val links = mutableListOf<String>()
    val held = WRITTEN.replace(text.replace(HOLDER, "")) { match ->
        links += link(match.groupValues[1], match.groupValues[2])
        HOLDER
    }
    val words = escaped(plain(held)).split(HOLDER)
    return words.first() + links.zip(words.drop(1)) { link, after -> link + after }.joinToString("")
}

/**
 * [body] with every link longer than [longest] written as its name and its address.
 *
 * For where a link cannot be sent: one no message has room for, and with no length allowed at all,
 * one inside a heading, whose emphasis would leave two elements open at once.
 */
internal fun spelledOut(body: String, longest: Int = 0): String = LINK.replace(body) { match ->
    if (match.value.length <= longest) match.value else "${match.groupValues[2]} (${match.groupValues[1]})"
}

/**
 * [name] over [address], or both as text where the platform would not take the address.
 *
 * The platform drops a link it cannot read and delivers the name alone, which is a finding whose
 * source is gone with nothing saying so. Shown as text, a reader still has it.
 */
private fun link(name: String, address: String): String {
    val target = escaped(address).replace("\"", "&quot;")
    val host = ADDRESS.matchEntire(address)?.groupValues?.get(1)
    val said = plain(name).trim()
    return when {
        host == null -> "${escaped(said)} ($target)"
        // A figure points into a list nothing renders, and an address is what the name is there to
        // replace, so neither is shown for a name.
        NAMELESS.matches(said) -> "<a href=\"$target\">${host.removePrefix("www.")}</a>"
        else -> "<a href=\"$target\">${escaped(said)}</a>"
    }
}

/**
 * A link as prose writes one. The name may hold one pair of square brackets and the address one pair
 * of round ones, which titles and encyclopaedia addresses do. Something without a scheme is not an
 * address, so words in brackets beside words in brackets stay as they were written.
 */
private val WRITTEN = Regex(
    """\[((?:[^\[\]]|\[[^\[\]]*])+)]\(([A-Za-z][A-Za-z0-9+.-]*:(?:[^\s()]|\([^\s()]*\))+)\)""",
)

/** An address the platform opens, and its host: the web's two schemes and a host under a domain. */
private val ADDRESS = Regex(
    """https?://((?:[\p{L}\p{N}_-]+\.)+(?:\p{L}{2,}|xn--[a-z0-9-]+))(?::\d{1,5})?(?:[/?#]\S*)?""",
    RegexOption.IGNORE_CASE,
)

/** What names no source: nothing, a figure, or an address. */
private val NAMELESS = Regex("""[\s\d.,\[\]]*|https?://.*""", RegexOption.IGNORE_CASE)

/** Stands where a link was while the words around it are escaped. No prose holds it: it is unassigned. */
private const val HOLDER = "\uE000"
