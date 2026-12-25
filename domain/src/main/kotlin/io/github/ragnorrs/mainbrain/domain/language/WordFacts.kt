package io.github.ragnorrs.mainbrain.domain.language

/**
 * What a language says of one word.
 *
 * [ordinary] where its dictionary holds the word as something other than a name, and [noun] where that
 * is a noun or an adjective, which is what a surname or a firm is made of. [given] and [surname] say it
 * is a name as well, or only that. [firstNameOf] is whose first name it is as it stands, in the
 * nominative, and empty where it is none or an oblique form of one.
 */
data class WordFacts(
    val ordinary: Boolean = false,
    val noun: Boolean = false,
    val given: Boolean = false,
    val surname: Boolean = false,
    val firstNameOf: Set<Gender> = emptySet(),
) {
    val name: Boolean get() = given || surname

    companion object {
        val UNKNOWN = WordFacts()
    }
}
