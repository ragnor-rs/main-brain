package io.github.ragnorrs.mainbrain.data.language

import io.github.ragnorrs.mainbrain.domain.language.Language
import io.github.ragnorrs.mainbrain.domain.language.LanguageName
import io.github.ragnorrs.mainbrain.domain.language.WordFacts

/** English, by the morphology of the LanguageTool project. */
internal class English : Language {

    override val name = LanguageName.ENGLISH

    private val dictionary = LanguageToolDictionary("en/english")

    override val contractions = name.lines("contractions").toSet()

    override val monthsAlsoNames = name.lines("months-also-names").toSet()

    override val nameEndings = name.nameEndings()

    /**
     * A proper noun is kept under its capital, and nothing there says whose it is. Nearly every small
     * word of grammar is kept so as well, for somebody somewhere, and is not taken for a name by it.
     */
    override fun about(word: String): WordFacts {
        val readings = dictionary.readings(word) + dictionary.readings(word.replaceFirstChar(Char::uppercase))
        val tags = readings.map { it.tag }
        val ordinary = tags.filterNot { it.startsWith(PROPER_NOUN) }
        return WordFacts(
            ordinary = ordinary.isNotEmpty(),
            noun = ordinary.any { it.startsWith("NN") || it.startsWith("JJ") },
            given = tags.size > ordinary.size && tags.none { it in GRAMMAR },
        )
    }

    private companion object {
        const val PROPER_NOUN = "NNP"

        /** Prepositions, articles, conjunctions, pronouns, adverbs and comparisons. */
        val GRAMMAR =
            setOf("IN", "DT", "CC", "PRP", "PRP$", "WRB", "WP", "WDT", "TO", "RB", "RBR", "RBS", "JJR", "JJS")
    }
}
