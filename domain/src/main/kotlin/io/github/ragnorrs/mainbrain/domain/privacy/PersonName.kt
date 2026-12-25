package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.Gender
import io.github.ragnorrs.mainbrain.domain.language.Languages
import io.github.ragnorrs.mainbrain.domain.language.NameCase
import io.github.ragnorrs.mainbrain.domain.language.NameRole

/** One word of a name, and what it is in it where that is known. */
data class NameWord(val text: String, val role: NameRole? = null)

/** A name as it is stored, in the nominative. With no [gender] it is never declined. */
data class PersonName(val words: List<NameWord>, val gender: Gender? = null) {

    /** This name, or the [part] of it, in [case]. The whole of it where it has no such part. */
    fun written(part: NamePart?, case: NameCase, languages: Languages): String {
        val asked = words.filter { part == null || it.role?.name == part.name }.ifEmpty { words }
        return asked.joinToString(" ") { word ->
            if (word.role == null || gender == null || case == NameCase.NOMINATIVE) {
                word.text
            } else {
                languages.declined(word.text, word.role, gender, case)
            }
        }
    }
}
