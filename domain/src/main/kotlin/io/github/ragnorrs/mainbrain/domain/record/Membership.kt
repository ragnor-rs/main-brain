package io.github.ragnorrs.mainbrain.domain.record

import java.time.Instant

data class Membership(
    val account: SourceAccount,
    val people: Int,
    val members: Set<ExternalId> = emptySet(),
    val complete: Boolean = false,
) {
    init {
        require(people >= 0) { "A conversation cannot hold $people people." }
        require(!complete || members.isNotEmpty()) { "A complete list of a conversation's members is never empty." }
    }
}

data class MembershipPeriod(
    val person: ExternalId,
    val account: SourceAccount,
    val firstSeenAt: Instant,
    val lastSeenAt: Instant,
    val endedAt: Instant? = null,
)
