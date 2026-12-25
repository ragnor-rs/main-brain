package io.github.ragnorrs.mainbrain.domain.record

import java.time.Instant

/**
 * Who is in a conversation, as one account of its source was told.
 *
 * Independent of who has written anything, which is the whole of what it adds: a person copied into
 * a thread who never answers appears nowhere else in what a source sends.
 *
 * **[account] is part of the statement**, because what each account can see of one group is not the
 * same. One account's list says nothing about another's.
 *
 * [people] is how many the source says are in it. It is the source's own number and not the size of
 * [members], because a source gives it for conversations it will not list.
 *
 * [complete] is whether [members] is everybody. Only a whole list says who has left: a person
 * missing from part of one may simply be in the rest of it.
 */
data class Membership(
    val account: SourceAccount,
    val people: Int,
    val members: Set<ExternalId> = emptySet(),
    val complete: Boolean = false,
) {
    init {
        require(people >= 0) { "A conversation cannot hold $people people." }
        // The account reading it is in it, so a whole list of nobody is a list that did not arrive
        // — and taken at its word it would record everybody as having left.
        require(!complete || members.isNotEmpty()) { "A complete list of a conversation's members is never empty." }
    }
}

/**
 * One stretch of time somebody was in a conversation, as [account] saw it.
 *
 * [endedAt] is when a whole list first came back without them, and `null` while they are in it as
 * far as that account last saw. Somebody who left and came back has a period for each stay, and
 * somebody two accounts can see has one from each.
 */
data class MembershipPeriod(
    val person: ExternalId,
    val account: SourceAccount,
    val firstSeenAt: Instant,
    val lastSeenAt: Instant,
    val endedAt: Instant? = null,
)
