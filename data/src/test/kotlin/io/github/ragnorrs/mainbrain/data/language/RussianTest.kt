package io.github.ragnorrs.mainbrain.data.language

import io.github.ragnorrs.mainbrain.domain.language.Gender
import io.github.ragnorrs.mainbrain.domain.language.NameCase
import io.github.ragnorrs.mainbrain.domain.language.NameRole
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Invented names over the six cases, from `declined-names.txt`: role, gender, then the six forms. */
class RussianTest {

    @Test
    fun `a name declines as its ending says`() {
        val names = requireNotNull(javaClass.getResourceAsStream("/language/russian/declined-names.txt"))
        val rows = names.bufferedReader().readLines()
            .filterNot { it.startsWith("#") }.map { it.split('|') }

        rows.forEach { (role, gender, listed) ->
            val forms = listed.split(' ')
            NameCase.entries.forEach { case ->
                assertEquals(
                    forms[case.ordinal],
                    Russian().declined(forms.first(), NameRole.valueOf(role), Gender.valueOf(gender), case),
                    "$case of ${forms.first()}",
                )
            }
        }
        assertEquals(true, rows.size > 1, "Nothing was read.")
    }

    @Test
    fun `a Latin name is left as it is`() {
        val said = packagedLanguages().declined("Grushin", NameRole.FAMILY, Gender.MASCULINE, NameCase.DATIVE)

        assertEquals("Grushin", said)
    }
}
