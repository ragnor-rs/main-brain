package io.github.ragnorrs.mainbrain.domain.privacy

/** One given name: its [full] form, and every other it goes by. */
internal class GivenName(val gender: Gender, val full: String, val others: List<String>) {
    val all: List<String> = listOf(full) + others
}

/**
 * The given names whose short forms are known, from `given-names.txt`.
 *
 * What ties a short form to a full one, which no rule of spelling does, and what tells the given name in
 * a label from the rest of it.
 */
object GivenNames {

    internal val all: List<GivenName> = linesOf("given-names.txt").map { line ->
        val (gender, full, others) = (line.split('|') + "").map(String::trim)
        GivenName(
            gender = if (gender == "f") Gender.FEMININE else Gender.MASCULINE,
            full = full,
            others = others.split(',').map(String::trim).filter(String::isNotEmpty),
        )
    }

    private val written: Set<String> by lazy { all.flatMap { it.all }.map(::plain).toSet() }

    /** Whether [word] is a form of some name here, in its nominative. */
    fun holds(word: String): Boolean = plain(word) in written

    /** Lower case, with the letter most people do not write put as they put it. */
    private fun plain(word: String): String = word.lowercase().replace('\u0451', '\u0435')
}
