package io.github.ragnorrs.mainbrain.domain.privacy

enum class Gender { MASCULINE, FEMININE }

enum class NameRole { GIVEN, PATRONYMIC, FAMILY }

/** One word of a name, and what it is in it where that is known. */
data class NameWord(val text: String, val role: NameRole? = null)

/** A name as it is stored, in the nominative. With no [gender] it is never declined. */
data class PersonName(val words: List<NameWord>, val gender: Gender? = null) {

    /** This name, or the [part] of it, in [case]. The whole of it where it has no such part. */
    fun written(part: NamePart?, case: NameCase, declension: Declension): String {
        val asked = words.filter { part == null || it.role?.name == part.name }.ifEmpty { words }
        return asked.joinToString(" ") { word ->
            if (word.role == null || gender == null || case == NameCase.NOMINATIVE) {
                word.text
            } else {
                declension.declined(word.text, word.role, gender, case)
            }
        }
    }
}

/** Russian declension of one word of a name given in the nominative. */
fun interface Declension {

    /** [word] in [case], or as it is where it does not decline: a Latin name never does. */
    fun declined(word: String, role: NameRole, gender: Gender, case: NameCase): String
}
