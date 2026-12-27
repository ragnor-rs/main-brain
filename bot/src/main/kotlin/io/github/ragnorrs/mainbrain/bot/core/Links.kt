package io.github.ragnorrs.mainbrain.bot.core

internal val LINK = Regex("""<a href="([^"]*)">([^<]*)</a>""")

internal fun linked(text: String): String {
    val links = mutableListOf<String>()
    val held = WRITTEN.replace(text.replace(HOLDER, "")) { match ->
        links += link(match.groupValues[1], match.groupValues[2])
        HOLDER
    }
    val words = escaped(plain(held)).split(HOLDER)
    return words.first() + links.zip(words.drop(1)) { link, after -> link + after }.joinToString("")
}

internal fun spelledOut(body: String, longest: Int = 0): String = LINK.replace(body) { match ->
    if (match.value.length <= longest) match.value else "${match.groupValues[2]} (${match.groupValues[1]})"
}

private fun link(name: String, address: String): String {
    val target = escaped(address).replace("\"", "&quot;")
    val host = ADDRESS.matchEntire(address)?.groupValues?.get(1)
    val said = plain(name).trim()
    return when {
        host == null -> "${escaped(said)} ($target)"
        NAMELESS.matches(said) -> "<a href=\"$target\">${host.removePrefix("www.")}</a>"
        else -> "<a href=\"$target\">${escaped(said)}</a>"
    }
}

private val WRITTEN = Regex(
    """\[((?:[^\[\]]++|\[[^\[\]]*])+)]\(([A-Za-z][A-Za-z0-9+.-]*:(?:[^\s()]++|\([^\s()]*\))+)\)""",
)

private val ADDRESS = Regex(
    """https?://((?:[\p{L}\p{N}_-]+\.)+(?:\p{L}{2,}|xn--[a-z0-9-]+))(?::\d{1,5})?(?:[/?#]\S*)?""",
    RegexOption.IGNORE_CASE,
)

private val NAMELESS = Regex("""[\s\d.,\[\]]*|https?://.*""", RegexOption.IGNORE_CASE)

private const val HOLDER = "\uE000"
