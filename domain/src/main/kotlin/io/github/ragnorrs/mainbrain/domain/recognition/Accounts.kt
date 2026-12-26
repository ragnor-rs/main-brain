package io.github.ragnorrs.mainbrain.domain.recognition

import io.github.ragnorrs.mainbrain.domain.entity.Cluster
import io.github.ragnorrs.mainbrain.domain.entity.Contact
import io.github.ragnorrs.mainbrain.domain.entity.ContactRepository
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.entity.Split
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Identifier
import io.github.ragnorrs.mainbrain.domain.record.IdentifierType
import io.github.ragnorrs.mainbrain.domain.record.PersonRepository
import io.github.ragnorrs.mainbrain.domain.record.Source
import io.github.ragnorrs.mainbrain.domain.record.withSecretsWithheld

data class Account(val id: EntityId, val label: String?, val username: String?, val number: String)

sealed interface Separating {

    data class Groups(val one: List<Account>, val other: List<Account>, val made: Boolean) : Separating

    data object NotFound : Separating

    data object Ambiguous : Separating

    data object SameAccount : Separating

    data object AlreadyApart : Separating
}

class Accounts(private val contacts: ContactRepository, private val persons: PersonRepository) {

    suspend fun held(among: List<EntityId>): List<List<Account>> {
        val clusters = contacts.clusters(among)
        val inOrder = among.mapNotNull { id -> clusters.find { it.holds(id) } }.distinct()
        return described(inOrder.map { human -> human.members.leading(human.head) })
    }

    suspend fun separate(one: String, other: String, confirmed: Boolean): Separating {
        val ones = named(one)
        val others = named(other)
        val pairs = ones.flatMap { first -> others.map { first to it } }.filter { (a, b) -> a != b }
        val clusters = contacts.clusters((ones + others).distinct())
        val joined = pairs.filter { (a, b) -> clusters.any { it.holds(a) && it.holds(b) } }
        return when {
            ones.isEmpty() || others.isEmpty() -> Separating.NotFound
            pairs.isEmpty() -> Separating.SameAccount
            joined.isEmpty() -> Separating.AlreadyApart
            joined.size > 1 -> Separating.Ambiguous
            confirmed -> part(joined.single())
            else -> show(joined.single(), clusters)
        }
    }

    private suspend fun named(word: String): List<EntityId> {
        val byNumber = contacts.of(Source.entries.map { ExternalId(it, word) })
        val found = byNumber.ifEmpty {
            val username = Identifier.of(IdentifierType.HANDLE, word)
            contacts.of(persons.claimants(listOfNotNull(username)).map { it.externalId })
        }
        return found.map { it.id }.distinct()
    }

    private suspend fun part(pair: Pair<EntityId, EntityId>): Separating {
        val (one, other) = pair
        if (!contacts.separate(one, other)) return Separating.AlreadyApart
        val clusters = contacts.clusters(listOf(one, other))
        return groups(pair, clusters.first { it.holds(one) }.members, clusters.first { it.holds(other) }.members, true)
    }

    private suspend fun show(pair: Pair<EntityId, EntityId>, clusters: List<Cluster>): Separating {
        val (one, other) = pair
        val members = clusters.first { it.holds(one) }.members
        val split = Split.between(contacts.links(members.map { it.id }), one, other) ?: return Separating.AlreadyApart
        val (below, above) = members.partition { it.id in split.below }
        return if (one in split.below) groups(pair, below, above, false) else groups(pair, above, below, false)
    }

    private suspend fun groups(
        pair: Pair<EntityId, EntityId>,
        withOne: List<Contact>,
        withOther: List<Contact>,
        made: Boolean,
    ): Separating.Groups {
        val (one, other) = described(listOf(withOne.leading(pair.first), withOther.leading(pair.second)))
        return Separating.Groups(one = one, other = other, made = made)
    }

    private suspend fun described(humans: List<List<Contact>>): List<List<Account>> {
        val records = humans.flatten().map { it.record }
        val usernames = persons.persons(records).associate { person ->
            person.externalId to person.claims.map { it.identifier }
                .filter { it.type == IdentifierType.HANDLE }
                .map { it.value }
                .toSortedSet()
        }
        val carriers = usernames.values.flatten().groupingBy { it }.eachCount()
        return humans.map { human ->
            human.map { contact ->
                Account(
                    id = contact.id,
                    label = contact.displayName?.withSecretsWithheld()?.takeIf { it.isNotBlank() },
                    username = usernames[contact.record]?.firstOrNull { carriers[it] == 1 },
                    number = contact.record.nativeId,
                )
            }
        }
    }

    private fun Cluster.holds(contact: EntityId): Boolean = members.any { it.id == contact }

    private fun List<Contact>.leading(first: EntityId): List<Contact> =
        sortedWith(compareBy({ it.id != first }, { it.record.nativeId }))
}
