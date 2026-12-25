package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.Languages

/**
 * How the stored messages write the words no dictionary settles, counted one message at a time.
 *
 * An occurrence that opens a sentence is not counted, because the capital there says nothing. Only
 * words [languages] do not know, or know as a name as well, are kept, so this holds a small part of the
 * vocabulary.
 */
class WordCount(private val languages: Languages) : CommonWords {

    private class Uses {
        val conversations = mutableSetOf<Long>()
        val authors = mutableSetOf<String>()
        var small = 0
        var capital = 0
    }

    private val uses = mutableMapOf<String, Uses>()

    fun add(text: String, conversation: Long, author: String?) {
        WordRuns.of(text).filterNot { it.opens }.forEach { word ->
            val facts = languages.about(word.folded)
            if (facts.ordinary && !facts.name) return@forEach
            val counted = uses.getOrPut(word.folded, ::Uses)
            if (word.style == Style.SMALL) {
                counted.small++
                if (counted.conversations.size < CONVERSATIONS) counted.conversations += conversation
                if (author != null && counted.authors.size < AUTHORS) counted.authors += author
            } else {
                counted.capital++
            }
        }
    }

    override fun allows(word: String): Boolean = uses[word]?.let {
        it.conversations.size >= CONVERSATIONS && it.authors.size >= AUTHORS &&
            it.capital * ONE_IN <= it.small + it.capital
    } ?: false

    override fun mostlySmall(word: String): Boolean =
        uses[word]?.let { it.small >= CONVERSATIONS && it.small >= it.capital } ?: false

    private companion object {
        const val CONVERSATIONS = 5
        const val AUTHORS = 4

        /** One capital in this many uses is the most an ordinary word may have. */
        const val ONE_IN = 50
    }
}
