package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.privacy.Gender
import io.github.ragnorrs.mainbrain.domain.privacy.GivenNames
import io.github.ragnorrs.mainbrain.domain.privacy.WordFacts
import io.github.ragnorrs.mainbrain.domain.privacy.WordRuns
import io.github.ragnorrs.mainbrain.domain.privacy.Words
import morfologik.stemming.Dictionary
import morfologik.stemming.DictionaryLookup
import java.lang.Character.UnicodeScript

/**
 * What the dictionaries packaged with this build say of a word.
 *
 * Russian and English are read from the morphology of the LanguageTool project, which tags a name as a
 * name. **Georgian has a short list and no morphology**: the lists that exist hold first names and
 * surnames among their ordinary words with nothing to tell them by, so nearly every Georgian word is
 * unknown here and withheld.
 */
class DictionaryWords : Words {

    private val russian = Morphology("ru/russian")
    private val english = Morphology("en/english")
    private val georgian = listed("/georgian-words.txt")
    private val namesThatAreWords = listed("/names-that-are-words.txt")

    override fun about(word: String): WordFacts = when {
        WordRuns.isIn(word, UnicodeScript.CYRILLIC) -> inRussian(word)
        WordRuns.isIn(word, UnicodeScript.LATIN) -> inEnglish(word)
        word in georgian -> WordFacts(ordinary = true, noun = true)
        else -> WordFacts.UNKNOWN
    }

    /**
     * A word that is a form of a common first name is ordinary only by a reading listed as one, because
     * the dictionary finds some reading for nearly every short name and people write those small.
     */
    private fun inRussian(word: String): WordFacts {
        val readings = russian.readings(word) + russian.readings(word.replace(YO, YE))
        val name = GivenNames.holds(word) || readings.any { GivenNames.holds(it.lemma) }
        val ordinary = readings.filterNot { it.tag.startsWith("NN:") && RUSSIAN_NAMES.any { name -> name in it.tag } }
            .filter { !name || it.lemma in namesThatAreWords }
        return WordFacts(
            ordinary = ordinary.isNotEmpty(),
            noun = ordinary.any { it.tag.startsWith("NN") || it.tag.startsWith("ADJ") },
            given = name || readings.any { ":Name" in it.tag || ":Patr" in it.tag },
            surname = readings.any { ":Fam" in it.tag },
            firstNameOf = FIRST_NAMES.filterKeys { tag -> readings.any { it.tag == tag } }.values.toSet(),
        )
    }

    /**
     * A proper noun is kept under its capital, and nothing there says whose it is. Nearly every small
     * word of grammar is kept so as well, for somebody somewhere, and is not taken for a name by it.
     */
    private fun inEnglish(word: String): WordFacts {
        val tags = (english.readings(word) + english.readings(word.replaceFirstChar(Char::uppercase))).map { it.tag }
        val ordinary = tags.filterNot { it.startsWith(ENGLISH_NAME) }
        return WordFacts(
            ordinary = ordinary.isNotEmpty(),
            noun = ordinary.any { it.startsWith("NN") || it.startsWith("JJ") },
            given = tags.size > ordinary.size && tags.none { it in ENGLISH_GRAMMAR },
        )
    }

    private companion object {
        val RUSSIAN_NAMES = listOf(":Name", ":Patr", ":Fam")
        val FIRST_NAMES = mapOf(
            "NN:Name:Masc:Sin:Nom" to Gender.MASCULINE,
            "NN:Name:Fem:Sin:Nom" to Gender.FEMININE,
        )
        const val ENGLISH_NAME = "NNP"

        /** Prepositions, articles, conjunctions, pronouns, adverbs and comparisons. */
        val ENGLISH_GRAMMAR =
            setOf("IN", "DT", "CC", "PRP", "PRP$", "WRB", "WP", "WDT", "TO", "RB", "RBR", "RBS", "JJR", "JJS")
        const val YO = '\u0451'
        const val YE = '\u0435'
    }
}

/** One dictionary of the LanguageTool project, by the path it has inside its jar. */
private class Morphology(name: String) {

    private val dictionary: Dictionary = resource("/org/languagetool/resource/$name.dict").use { words ->
        resource("/org/languagetool/resource/$name.info").use { Dictionary.read(words, it) }
    }

    /** One to a thread, because a lookup reuses its buffers. */
    private val lookup = ThreadLocal.withInitial { DictionaryLookup(dictionary) }

    fun readings(word: String): List<Reading> =
        lookup.get().lookup(word).map { Reading(it.stem?.toString().orEmpty(), it.tag?.toString().orEmpty()) }
}

/** One way a dictionary takes a word: the form it lists it under, and what it calls it. */
private class Reading(val lemma: String, val tag: String)

private fun resource(path: String) =
    requireNotNull(DictionaryWords::class.java.getResourceAsStream(path)) { "$path is not packaged." }

private fun listed(path: String): Set<String> = resource(path).bufferedReader().useLines { lines ->
    lines.map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()
}
