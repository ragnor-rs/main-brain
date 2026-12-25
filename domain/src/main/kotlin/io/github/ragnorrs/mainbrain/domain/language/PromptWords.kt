package io.github.ragnorrs.mainbrain.domain.language

/** What this build itself writes in a prompt, which is in English whatever language the messages are in. */
internal object PromptWords {

    /** What no dictionary has, in the exact spelling. */
    val exact: Set<String> = LanguageName.ENGLISH.lines("prompt-words").toSet()
}
