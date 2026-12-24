package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.privacy.Gender
import io.github.ragnorrs.mainbrain.domain.privacy.NameCase
import io.github.ragnorrs.mainbrain.domain.privacy.NameRole
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Invented names over the six cases, from `declension.txt`: role, gender, then the six forms. */
class PetrovichDeclensionTest {

    @Test
    fun `a name declines as its ending says`() {
        val rows = requireNotNull(javaClass.getResourceAsStream("/declension.txt")).bufferedReader().readLines()
            .filterNot { it.startsWith("#") }.map { it.split('|') }

        rows.forEach { (role, gender, listed) ->
            val forms = listed.split(' ')
            NameCase.entries.forEach { case ->
                assertEquals(
                    forms[case.ordinal],
                    PetrovichDeclension().declined(forms.first(), NameRole.valueOf(role), Gender.valueOf(gender), case),
                    "$case of ${forms.first()}",
                )
            }
        }
        assertEquals(true, rows.size > 1, "Nothing was read.")
    }

    @Test
    fun `a Latin name is left as it is`() {
        val said = PetrovichDeclension().declined("Grushin", NameRole.FAMILY, Gender.MASCULINE, NameCase.DATIVE)

        assertEquals("Grushin", said)
    }
}
