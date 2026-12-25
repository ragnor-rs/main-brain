package io.github.ragnorrs.mainbrain.domain.privacy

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
