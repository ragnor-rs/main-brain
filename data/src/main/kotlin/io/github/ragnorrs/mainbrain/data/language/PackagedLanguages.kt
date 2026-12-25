package io.github.ragnorrs.mainbrain.data.language

import io.github.ragnorrs.mainbrain.domain.language.LanguageName
import io.github.ragnorrs.mainbrain.domain.language.Languages

/** Every language this build reads. One that is named and not written here does not compile. */
fun packagedLanguages(): Languages = Languages(
    LanguageName.entries.map { name ->
        when (name) {
            LanguageName.RUSSIAN -> Russian()
            LanguageName.ENGLISH -> English()
            LanguageName.GEORGIAN -> Georgian()
        }
    },
)
