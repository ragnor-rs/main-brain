package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.Languages
import io.github.ragnorrs.mainbrain.domain.language.NameCase

/** That a word is [person]'s given name or surname, in any of [cases]. */
internal data class Held(val person: Int, val role: NamePart, val cases: Set<NameCase>)

/** Every form of every name the store knows, by the folded word it is written as. */
internal class PeopleIndex private constructor(
    private val people: List<KnownPerson>,
    private val names: List<PersonName>,
    private val words: Map<String, List<Held>>,
    private val labels: Map<String, List<Label>>,
) {
    /** A name taken whole, because it is several words nothing tells the parts of. */
    private class Label(val words: List<String>, val people: List<Int>)

    val phones: List<String> = people.flatMap { it.phones }

    fun held(word: String): List<Held> = words[word].orEmpty()

    /** The longest whole label that starts at [at], which is found only as it is stored. */
    fun labelAt(text: String, runs: List<Written>, at: Int, fold: (Written) -> String): Mention? {
        val label = labels[fold(runs[at])].orEmpty().firstOrNull { label ->
            val written = runs.drop(at).take(label.words.size)
            written.map(fold) == label.words && written.zipWithNext().all { (a, b) -> near(text, a, b) } &&
                (written.first().style != Style.SMALL || written.size > 1)
        }
        return label?.let {
            val range = runs[at].range.first..runs[at + it.words.size - 1].range.last
            mention(range, it.people, null, emptyList())
        }
    }

    /**
     * A mention of [holders], under a key of its own where they are several. What it is then a mention
     * of is the [part] they share and not the whole name of any one, which would be a guess at which.
     */
    fun mention(range: IntRange, holders: List<Int>, part: NamePart?, cases: List<NameCase>): Mention {
        val keys = holders.sorted().map { people[it].id }
        val name = names[holders.min()]
        val shared = name.words.filter { it.role?.name == part?.name }
        return Mention(
            range = range,
            key = keys.joinToString("|"),
            name = if (keys.size > 1 && shared.isNotEmpty()) name.copy(words = shared) else name,
            part = part,
            cases = cases,
            among = if (keys.size > 1) keys else emptyList(),
        )
    }

    companion object {

        suspend fun of(
            people: List<KnownPerson>,
            languages: Languages,
            roster: Roster,
        ): PeopleIndex {
            val parsed = people.map { person -> person.names.map(::nameOf) }
            val words = parsed.flatten().flatMap { it.words }.map { small(it.text) }.toSet()
            val reader = NameReader(Given.of(languages, roster), foldedBy(roster, words), languages)
            val told = parsed.map { names -> names.map(reader::told) }
            val forms = told.flatMapIndexed { person, names -> names.flatMap { reader.formsOf(person, it) } }
            val folds = foldedBy(roster, forms.map { it.first }.toSet())
            return PeopleIndex(
                people = people,
                names = told.map { putBack(it, languages) },
                words = forms.groupBy({ folds.getValue(it.first) }, { it.second }).mapValues { merged(it.value) },
                labels = labelsOf(told, reader),
            )
        }

        /** The name of [names] a person is put back by: one that declines, else the first with a word in it. */
        private fun putBack(names: List<PersonName>, languages: Languages): PersonName =
            names.firstOrNull { name ->
                name.gender != null && name.words.all { languages.of(it.text)?.declines == true }
            } ?: names.firstOrNull { it.words.isNotEmpty() } ?: PersonName(emptyList())

        private fun nameOf(label: String) = PersonName(WordRuns.of(label).map { NameWord(it.written) }.toList())

        private fun merged(held: List<Held>): List<Held> = held.groupBy { it.person to it.role }
            .map { (key, all) -> Held(key.first, key.second, all.flatMap { it.cases }.toSet()) }

        /** The names with no parts told apart, longest first, each with everybody who carries it. */
        private fun labelsOf(told: List<List<PersonName>>, reader: NameReader): Map<String, List<Label>> =
            told.flatMapIndexed { person, names ->
                names.filter { name -> name.words.sumOf { it.text.length } > 1 && name.words.any { it.role == null } }
                    .map { name -> name.words.map { reader.folded(it.text) } to person }
            }
                .groupBy({ it.first }, { it.second })
                .map { (words, holders) -> Label(words, holders.distinct()) }
                .sortedByDescending { it.words.size }
                .groupBy { it.words.first() }
    }
}
