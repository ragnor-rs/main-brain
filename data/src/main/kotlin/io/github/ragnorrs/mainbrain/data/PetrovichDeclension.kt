package io.github.ragnorrs.mainbrain.data

import com.github.petrovich4j.Case
import com.github.petrovich4j.NameType
import com.github.petrovich4j.Petrovich
import io.github.ragnorrs.mainbrain.domain.privacy.Declension
import io.github.ragnorrs.mainbrain.domain.privacy.Gender
import io.github.ragnorrs.mainbrain.domain.privacy.NameCase
import io.github.ragnorrs.mainbrain.domain.privacy.NameRole
import io.github.ragnorrs.mainbrain.domain.privacy.WordRuns

/** Russian declension of names by the rules of their endings, so a name no dictionary holds declines too. */
class PetrovichDeclension : Declension {

    private val petrovich = Petrovich()

    override fun declined(word: String, role: NameRole, gender: Gender, case: NameCase): String {
        val asked = CASES[case]?.takeIf { WordRuns.isIn(word, Character.UnicodeScript.CYRILLIC) }
        return if (asked == null) {
            word
        } else {
            petrovich.say(word, ROLES.getValue(role), GENDERS.getValue(gender), asked)
        }
    }

    private companion object {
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
