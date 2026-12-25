package io.github.ragnorrs.mainbrain.domain.language

enum class Gender { MASCULINE, FEMININE }

enum class NameRole { GIVEN, PATRONYMIC, FAMILY }

/** The grammatical cases a name can be put in, by what a mark writes for each. A language uses those it has. */
enum class NameCase(val written: String) {
    NOMINATIVE("nom"),
    GENITIVE("gen"),
    DATIVE("dat"),
    ACCUSATIVE("acc"),
    INSTRUMENTAL("ins"),
    PREPOSITIONAL("loc"),
}

/** One given name: its [full] form, and every other it goes by, spellings in another script included. */
class GivenName(val gender: Gender, val full: String, val others: List<String>) {
    val all: List<String> = listOf(full) + others
}

/** How a patronymic and a surname end, and which endings are a [woman]'s or a [man]'s. */
class NameEndings(
    val patronymic: List<String> = emptyList(),
    val woman: List<String> = emptyList(),
    val man: List<String> = emptyList(),
    either: List<String> = emptyList(),
) {
    val all: List<String> = patronymic + woman + man + either
}
