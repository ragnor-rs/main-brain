package io.github.ragnorrs.mainbrain.domain.entity

/**
 * The people and the bodies of work the derived layer holds, read without naming any of them.
 *
 * **The one entity read that starts from nobody.** Every other read of contacts and clients is
 * keyed by something the caller already holds — a record, an identifier, a name to match — because
 * a derivation pass and a resolved subject both arrive holding one. A model client asking who is in
 * the network holds nothing, so this lists rather than looks up.
 *
 * **A human, not an account.** A contact is one per person record and merging is a link beside the
 * rows, so a list of contacts would show one person once per account they wrote from. What comes
 * back is each human's [Cluster] — the head and every account resolving to it — which is the unit
 * every answer is already given.
 *
 * **Only the admitted clients**, as every reader but the write path sees them: a conversation
 * judged a thematic track rather than a body of work is not a client to anybody asking.
 *
 * Both reads are bounded and ordered in the store, by name and then by identifier, so a page is the
 * same page on every call against the same corpus.
 */
interface Directory {

    /**
     * Up to [limit] humans after the first [offset], each as the cluster its accounts form, ordered
     * by the head's name.
     */
    suspend fun humans(limit: Int, offset: Int = 0): List<Cluster>

    /** Up to [limit] admitted clients after the first [offset], ordered by name. */
    suspend fun clients(limit: Int, offset: Int = 0): List<Client>
}
