package io.github.ragnorrs.mainbrain.domain.privacy

/** What the dictionaries of this machine say of a word. */
fun interface Words {

    /** About [word], in lower case, whatever script it is in. */
    fun about(word: String): WordFacts
}

/**
 * [ordinary] where some dictionary holds the word as something other than a name, and [noun] where that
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

/** What the stored messages say of a word, which is how a word no dictionary has comes to be sent. */
interface CommonWords {

    /** Whether so many people write [word] small, and so few with a capital, that it is no name. */
    fun allows(word: String): Boolean

    /** Whether [word], which is both a name and an ordinary word, is mostly written as the second. */
    fun mostlySmall(word: String): Boolean

    companion object {

        /** Nothing is known of any word, so nothing is allowed. */
        val NONE: CommonWords = object : CommonWords {
            override fun allows(word: String) = false
            override fun mostlySmall(word: String) = false
        }
    }
}
