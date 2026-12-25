package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.Gender
import io.github.ragnorrs.mainbrain.domain.language.GivenName
import io.github.ragnorrs.mainbrain.domain.language.Languages
import io.github.ragnorrs.mainbrain.domain.language.NameCase
import io.github.ragnorrs.mainbrain.domain.language.NameEndings
import io.github.ragnorrs.mainbrain.domain.language.NameRole

/** Tells the parts of a stored name apart, and lists every word its bearer may be mentioned by. */
internal class NameReader(
    private val given: Given,
    private val folds: Map<String, String>,
    private val languages: Languages,
) {
    fun folded(word: String): String = folds.getValue(small(word))

    /**
     * [name] with its parts told apart, where one of them is a given name and one is left over.
     *
     * The list of given names is asked first, being the one that knows short forms, and then the
     * dictionary, which holds many more.
     */
    fun told(name: PersonName): PersonName {
        val at = name.words.indexOfFirst { given.named(folded(it.text)).isNotEmpty() }.takeIf { it >= 0 }
            ?: name.words.indexOfFirst { gendersOf(it.text).isNotEmpty() }
        if (at < 0) return name
        val fathers = name.words.indices.filter { it != at && patronymic(name.words[it].text) }.toSet()
        val rest = (name.words.indices - at - fathers).singleOrNull()
        val roles = fathers.associateWith { NameRole.PATRONYMIC } + (at to NameRole.GIVEN) +
            listOfNotNull(rest?.let { it to NameRole.FAMILY })
        val genders = gendersOf(name.words[at].text)
        return PersonName(
            words = name.words.mapIndexed { index, word -> word.copy(role = roles[index]) },
            gender = genders.singleOrNull() ?: rest?.let { genderOf(name.words[it].text) },
        )
    }

    /** Whose given name [word] is, by the list or else by the dictionary where it is nothing but a name. */
    private fun gendersOf(word: String): Set<Gender> =
        given.named(folded(word)).map { it.gender }.toSet()
            .ifEmpty { languages.about(small(word)).takeIf { !it.ordinary }?.firstNameOf.orEmpty() }

    /** Every word [person] may be mentioned by, in each case, with the short forms of the given name. */
    fun formsOf(person: Int, name: PersonName): List<Pair<String, Held>> = name.words.flatMap { word ->
        when (word.role) {
            NameRole.GIVEN -> (given.otherwise(folded(word.text)) + word.text).flatMap { text ->
                declined(text, NameRole.GIVEN, name.gender).map { (form, case) ->
                    form to Held(person, NamePart.GIVEN, setOf(case))
                }
            }
            NameRole.FAMILY -> declined(word.text, NameRole.FAMILY, name.gender).map { (form, case) ->
                form to Held(person, NamePart.FAMILY, setOf(case))
            }
            else -> emptyList()
        }
    }

    /** [word] in every case, as a man's and as a woman's where nothing says which. */
    private fun declined(word: String, role: NameRole, gender: Gender?): List<Pair<String, NameCase>> =
        (gender?.let(::listOf) ?: Gender.entries).flatMap { either ->
            NameCase.entries.map { case ->
                val form = if (case == NameCase.NOMINATIVE) word else languages.declined(word, role, either, case)
                small(form) to case
            }
        }

    private fun patronymic(word: String) = ends(word) { patronymic }

    /** Whether [word] ends in one of [those] its language lists. */
    private fun ends(word: String, those: NameEndings.() -> List<String>): Boolean =
        languages.of(word)?.nameEndings?.those().orEmpty().any(small(word)::endsWith)

    /** What a surname says of a given name both men and women carry. */
    private fun genderOf(surname: String): Gender? = when {
        ends(surname) { woman } -> Gender.FEMININE
        ends(surname) { man } -> Gender.MASCULINE
        else -> null
    }
}

/** [word] as every lookup takes it. */
internal fun small(word: String): String = Written(word.indices, word, false).folded

/** The given names, by the folded form of every way each is written. */
internal class Given private constructor(private val byFold: Map<String, List<GivenName>>) {

    fun named(folded: String): List<GivenName> = byFold[folded].orEmpty()

    /** Every form of the name whose folded form this is, which may be the short form of more than one. */
    fun otherwise(folded: String): List<String> = named(folded).flatMap { it.all }.distinct()

    companion object {
        suspend fun of(languages: Languages, roster: Roster): Given {
            val written = languages.givenNames.flatMap { it.all }.map { it.lowercase() }.toSet()
            val folds = foldedBy(roster, written)
            return Given(
                languages.givenNames.flatMap { name -> name.all.map { folds.getValue(it.lowercase()) to name } }
                    .groupBy({ it.first }, { it.second }).mapValues { it.value.distinct() },
            )
        }
    }
}
