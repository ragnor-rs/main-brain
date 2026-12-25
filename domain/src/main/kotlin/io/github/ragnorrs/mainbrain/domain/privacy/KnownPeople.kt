package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.Languages
import io.github.ragnorrs.mainbrain.domain.language.NameCase

/** Somebody named at [range]: under which [key], as which [name], and how the mention is put. */
internal class Mention(
    val range: IntRange,
    val key: String,
    val name: PersonName,
    val part: NamePart?,
    val cases: List<NameCase>,
    /** The keys of those it may be, where the store cannot say which. */
    val among: List<String> = emptyList(),
)

/** Finds the people the store knows in a text, by full name, by either part, and by a short form. */
class KnownPeople(private val roster: Roster, private val languages: Languages) {

    @Volatile
    private var last: Pair<List<KnownPerson>, PeopleIndex>? = null

    /** Everything needed to find people in [texts], read from the store now. */
    internal suspend fun seenIn(texts: List<String>): PeopleSeen {
        val people = roster.people()
        val index = last?.takeIf { it.first == people }?.second
            ?: PeopleIndex.of(people, languages, roster).also { last = people to it }
        val written = texts.flatMap { text -> WordRuns.of(text).map { it.folded } }.toSet()
        return PeopleSeen(index, foldedBy(roster, written), languages)
    }
}

/** [words] folded, each left as it is where the fold has no letters for its script. */
internal suspend fun foldedBy(roster: Roster, words: Set<String>): Map<String, String> {
    if (words.isEmpty()) return emptyMap()
    val folded = roster.folded(words)
    return words.associateWith { word -> folded[word]?.takeIf { it.length * 2 >= word.length } ?: word }
}

/** The index and the folded words of some texts, together enough to read those texts. */
internal class PeopleSeen(
    private val index: PeopleIndex,
    private val folded: Map<String, String>,
    private val languages: Languages,
) {
    val phones: List<String> get() = index.phones

    fun mentionsIn(text: String): List<Mention> {
        val runs = WordRuns.of(text).toList()
        val found = mutableListOf<Mention>()
        var at = 0
        while (at < runs.size) {
            val mention = index.labelAt(text, runs, at, ::fold) ?: fullName(text, runs, at) ?: alone(runs[at])
            if (mention != null) found += mention
            val end = mention?.range?.last ?: runs[at].range.last
            while (at < runs.size && runs[at].range.first <= end) at++
        }
        return found
    }

    private fun fold(run: Written): String = folded[run.folded] ?: run.folded

    /** Two words that are one person's given name and surname, in either order. */
    private fun fullName(text: String, runs: List<Written>, at: Int): Mention? {
        val next = runs.getOrNull(at + 1)?.takeIf { near(text, runs[at], it) && !common(runs[at], it) } ?: return null
        val second = index.held(fold(next))
        val both = index.held(fold(runs[at]))
            .filter { one -> second.any { it.person == one.person && it.role != one.role } }
        val holders = both.map { it.person }.distinct()
        val ends = second.filter { it.person in holders }
        return holders.takeIf { it.isNotEmpty() }
            ?.let { index.mention(runs[at].range.first..next.range.last, it, null, casesOf(both, ends)) }
    }

    /**
     * One word that is somebody's given name or surname.
     *
     * Written small it has to be a name and nothing else, since most such words are not about anybody.
     */
    private fun alone(run: Written): Mention? {
        val held = index.held(fold(run))
        if (held.isEmpty() || (run.style == Style.SMALL && languages.about(run.folded).ordinary)) return null
        val part = held.map { it.role }.distinct().singleOrNull()
        return index.mention(run.range, held.map { it.person }.distinct(), part, casesOf(held))
    }

    /** Whether two words are both written small and both ordinary, so that they name nobody. */
    private fun common(one: Written, other: Written): Boolean =
        listOf(one, other).all { it.style == Style.SMALL && languages.about(it.folded).ordinary }

    /** The cases every word of a mention can stand in, or none where the nominative is one of them. */
    private fun casesOf(vararg words: List<Held>): List<NameCase> {
        val shared = words.map { held -> held.flatMap { it.cases }.toSet() }.reduce(Set<NameCase>::intersect)
        return if (NameCase.NOMINATIVE in shared) emptyList() else shared.sorted().take(2)
    }
}

/** Whether nothing but a space or a stop stands between two words, so that they can be one name. */
internal fun near(text: String, one: Written, other: Written): Boolean {
    val between = text.substring(one.range.last + 1, other.range.first)
    return between.length <= WIDEST_GAP && between.all { it in " \u00A0._" }
}

private const val WIDEST_GAP = 2
