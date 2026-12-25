package io.github.ragnorrs.mainbrain.data.language

import morfologik.stemming.Dictionary
import morfologik.stemming.DictionaryLookup

/** One dictionary of the LanguageTool project, by the path it has inside its jar. */
internal class LanguageToolDictionary(name: String) {

    private val dictionary: Dictionary = resource("$name.dict").use { words ->
        resource("$name.info").use { Dictionary.read(words, it) }
    }

    /** One to a thread, because a lookup reuses its buffers. */
    private val lookup = ThreadLocal.withInitial { DictionaryLookup(dictionary) }

    fun readings(word: String): List<Reading> =
        lookup.get().lookup(word).map { Reading(it.stem?.toString().orEmpty(), it.tag?.toString().orEmpty()) }

    private fun resource(file: String) =
        requireNotNull(LanguageToolDictionary::class.java.getResourceAsStream("/org/languagetool/resource/$file")) {
            "The dictionary $file is not packaged."
        }
}

/** One way a dictionary takes a word: the form it lists it under, and what it calls it. */
internal class Reading(val lemma: String, val tag: String)
