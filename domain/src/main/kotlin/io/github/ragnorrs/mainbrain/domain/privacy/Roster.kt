package io.github.ragnorrs.mainbrain.domain.privacy

/**
 * Somebody the store knows: every name their accounts carry, the one to call them by first, and their
 * telephone numbers. Accounts recognised as one person are one of these.
 */
data class KnownPerson(val id: String, val names: List<String>, val phones: List<String> = emptyList())

/** Who the store knows. A failure is thrown and never read as nobody: a request is then not sent. */
interface Roster {

    suspend fun people(): List<KnownPerson>

    /**
     * Each of [words] in the form two spellings of one name share, whichever script each is in.
     *
     * Asked of the store because the store defines it, for the read that resolves a typed name.
     */
    suspend fun folded(words: Set<String>): Map<String, String>
}
