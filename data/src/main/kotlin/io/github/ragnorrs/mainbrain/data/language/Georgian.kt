package io.github.ragnorrs.mainbrain.data.language

import io.github.ragnorrs.mainbrain.domain.language.Language
import io.github.ragnorrs.mainbrain.domain.language.LanguageName
import io.github.ragnorrs.mainbrain.domain.language.WordFacts

/**
 * Georgian, by a short list of common words and no dictionary.
 *
 * The lists that exist hold first names and surnames among their ordinary words with nothing to tell
 * them by, so nearly every Georgian word is unknown here and withheld.
 */
internal class Georgian : Language {

    override val name = LanguageName.GEORGIAN

    private val common = name.lines("common-words").toSet()

    /** It has no capitals. */
    override val capitalsTell = false

    override fun about(word: String): WordFacts =
        if (word in common) WordFacts(ordinary = true, noun = true) else WordFacts.UNKNOWN
}
