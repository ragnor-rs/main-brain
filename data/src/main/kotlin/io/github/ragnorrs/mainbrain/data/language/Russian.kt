package io.github.ragnorrs.mainbrain.data.language

import com.github.petrovich4j.Case
import com.github.petrovich4j.NameType
import com.github.petrovich4j.Petrovich
import io.github.ragnorrs.mainbrain.domain.language.Gender
import io.github.ragnorrs.mainbrain.domain.language.Language
import io.github.ragnorrs.mainbrain.domain.language.LanguageName
import io.github.ragnorrs.mainbrain.domain.language.NameCase
import io.github.ragnorrs.mainbrain.domain.language.NameRole
import io.github.ragnorrs.mainbrain.domain.language.WordFacts

/**
 * Russian, by the morphology of the LanguageTool project, which tags a name as a name.
 *
 * Names decline by the rules of their endings, so a name no dictionary holds declines too.
 */
internal class Russian : Language {

    override val name = LanguageName.RUSSIAN

    private val dictionary = LanguageToolDictionary("ru/russian")
    private val firstNamesAlsoWords = name.lines("first-names-also-words").toSet()
    private val petrovich = Petrovich()

    override val givenNames = name.givenNames()

    override val nameEndings = name.nameEndings()

    override val declines = true

    private val givenForms: Set<String> = givenNames.flatMap { it.all }.map(::plain).toSet()

    /**
     * A word that is a form of a common first name is ordinary only by a reading listed as one, because
     * the dictionary finds some reading for nearly every short name and people write those small.
     */
    override fun about(word: String): WordFacts {
        val readings = dictionary.readings(word) + dictionary.readings(word.replace(YO, YE))
        val given = plain(word) in givenForms || readings.any { plain(it.lemma) in givenForms }
        val ordinary = readings.filterNot { it.tag.startsWith("NN:") && NAMES.any { name -> name in it.tag } }
            .filter { !given || it.lemma in firstNamesAlsoWords }
        return WordFacts(
            ordinary = ordinary.isNotEmpty(),
            noun = ordinary.any { it.tag.startsWith("NN") || it.tag.startsWith("ADJ") },
            given = given || readings.any { ":Name" in it.tag || ":Patr" in it.tag },
            surname = readings.any { ":Fam" in it.tag },
            firstNameOf = FIRST_NAMES.filterKeys { tag -> readings.any { it.tag == tag } }.values.toSet(),
        )
    }

    override fun declined(word: String, role: NameRole, gender: Gender, case: NameCase): String =
        CASES[case]?.let { petrovich.say(word, ROLES.getValue(role), GENDERS.getValue(gender), it) } ?: word

    /** Lower case, with the letter most people do not write put as they put it. */
    private fun plain(word: String): String = word.lowercase().replace(YO, YE)

    private companion object {
        const val YO = '\u0451'
        const val YE = '\u0435'

        val NAMES = listOf(":Name", ":Patr", ":Fam")
        val FIRST_NAMES = mapOf(
            "NN:Name:Masc:Sin:Nom" to Gender.MASCULINE,
            "NN:Name:Fem:Sin:Nom" to Gender.FEMININE,
        )

        /** Every case but the nominative, which a name is given in. */
        val CASES = mapOf(
            NameCase.GENITIVE to Case.Genitive,
            NameCase.DATIVE to Case.Dative,
            NameCase.ACCUSATIVE to Case.Accusative,
            NameCase.INSTRUMENTAL to Case.Instrumental,
            NameCase.PREPOSITIONAL to Case.Prepositional,
        )
        val ROLES = mapOf(
            NameRole.GIVEN to NameType.FirstName,
            NameRole.PATRONYMIC to NameType.PatronymicName,
            NameRole.FAMILY to NameType.LastName,
        )
        val GENDERS = mapOf(
            Gender.MASCULINE to com.github.petrovich4j.Gender.Male,
            Gender.FEMININE to com.github.petrovich4j.Gender.Female,
        )
    }
}
