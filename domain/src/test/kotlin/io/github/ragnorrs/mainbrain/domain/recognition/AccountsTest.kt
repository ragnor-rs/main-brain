package io.github.ragnorrs.mainbrain.domain.recognition

import io.github.ragnorrs.mainbrain.domain.entity.CandidateMerge
import io.github.ragnorrs.mainbrain.domain.entity.Cluster
import io.github.ragnorrs.mainbrain.domain.entity.Contact
import io.github.ragnorrs.mainbrain.domain.entity.ContactRepository
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.entity.MergeLink
import io.github.ragnorrs.mainbrain.domain.entity.Separation
import io.github.ragnorrs.mainbrain.domain.entity.Split
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Identifier
import io.github.ragnorrs.mainbrain.domain.record.IdentifierType
import io.github.ragnorrs.mainbrain.domain.record.ObservedIdentifier
import io.github.ragnorrs.mainbrain.domain.record.ObservedPerson
import io.github.ragnorrs.mainbrain.domain.record.Person
import io.github.ragnorrs.mainbrain.domain.record.PersonRepository
import io.github.ragnorrs.mainbrain.domain.record.RecordTimes
import io.github.ragnorrs.mainbrain.domain.record.Source
import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AccountsTest {

    @Test
    fun `a human is listed as every account held, each by its own username or by its number`(): Unit = runBlocking {
        val store = Store()
        val head = store.account("100", "One Name", "first")
        val merged = store.account("200", "Another Name")
        store.join(merged, head)

        val human = store.accounts.held(listOf(merged)).single()

        assertEquals(listOf("100" to "first", "200" to null), human.map { it.number to it.username })
        assertEquals(listOf<String?>("One Name", "Another Name"), human.map { it.label })
    }

    @Test
    fun `a username two listed accounts share is shown for neither`(): Unit = runBlocking {
        val store = Store()
        val head = store.account("100", "A Name", "shared")
        val merged = store.account("200", "A Name", "shared", "its_own")
        store.join(merged, head)

        val human = store.accounts.held(listOf(head)).single()

        assertEquals(listOf("100" to null, "200" to "its_own"), human.map { it.number to it.username })
    }

    @Test
    fun `humans are listed in the order asked for, and one named by two accounts once`(): Unit = runBlocking {
        val store = Store()
        val later = store.account("300", "A Name")
        val head = store.account("100", "A Name")
        val merged = store.account("200", "A Name")
        store.join(merged, head)

        val humans = store.accounts.held(listOf(later, merged, head))

        assertEquals(listOf(listOf("300"), listOf("100", "200")), humans.map { human -> human.map { it.number } })
    }

    @Test
    fun `a credential in a display name is withheld`(): Unit = runBlocking {
        val store = Store()
        val secret = "ghp_" + "a1B2".repeat(9)
        val held = store.account("100", "A Name $secret")

        val label = store.accounts.held(listOf(held)).single().single().label

        assertTrue(label != null && secret !in label, "The label carries the credential: $label")
    }

    @Test
    fun `an unconfirmed separation shows both groups and writes nothing`(): Unit = runBlocking {
        val store = Store()
        val head = store.account("100", "A Name", "first")
        val merged = store.account("200", "A Name")
        val third = store.account("300", "A Name")
        store.join(merged, head, score = 0.7)
        store.join(third, merged, score = 0.9)

        val shown = assertIs<Separating.Groups>(store.accounts.separate("300", "@First", confirmed = false))

        assertEquals(listOf("300", "200"), shown.one.map { it.number })
        assertEquals(listOf("100"), shown.other.map { it.number })
        assertEquals(false, shown.made)
        store.assertUnchanged()
    }

    @Test
    fun `a confirmed separation is made between the two named, and shows them apart`(): Unit = runBlocking {
        val store = Store()
        val head = store.account("100", "A Name")
        val middle = store.account("200", "A Name")
        val third = store.account("300", "A Name")
        store.join(middle, head, score = 0.9)
        store.join(third, middle, score = 0.7)

        val parted = assertIs<Separating.Groups>(store.accounts.separate("100", "300", confirmed = true))

        assertEquals(listOf("100", "200"), parted.one.map { it.number })
        assertEquals(listOf("300"), parted.other.map { it.number })
        assertTrue(parted.made)
        assertEquals(listOf(Separation.of(head, third)), store.contacts.separated)
    }

    @Test
    fun `a request naming no such account, one account, or two already apart writes nothing`(): Unit = runBlocking {
        val store = Store()
        val head = store.account("100", "A Name", "first")
        val merged = store.account("200", "A Name")
        store.account("300", "A Name")
        store.join(merged, head)

        assertEquals(Separating.NotFound, store.accounts.separate("100", "20", confirmed = true))
        assertEquals(Separating.NotFound, store.accounts.separate("nobody", "200", confirmed = true))
        assertEquals(Separating.SameAccount, store.accounts.separate("100", "@first", confirmed = true))
        assertEquals(Separating.AlreadyApart, store.accounts.separate("200", "300", confirmed = true))
        store.assertUnchanged()
    }

    @Test
    fun `a username that fits two accounts of the human is refused, and a number tells them apart`(): Unit =
        runBlocking {
            val store = Store()
            val head = store.account("100", "A Name", "shared")
            val merged = store.account("200", "A Name", "shared")
            val third = store.account("300", "A Name")
            store.join(merged, head)
            store.join(third, head)

            assertEquals(Separating.Ambiguous, store.accounts.separate("shared", "300", confirmed = true))
            assertEquals(Separating.Ambiguous, store.accounts.separate("shared", "shared", confirmed = true))
            store.assertUnchanged()

            assertIs<Separating.Groups>(store.accounts.separate("200", "300", confirmed = true))
        }

    @Test
    fun `a username another human also carries still names the account held with the other one`(): Unit = runBlocking {
        val store = Store()
        val head = store.account("100", "A Name", "shared")
        val merged = store.account("200", "A Name")
        store.account("300", "Somebody Else", "shared")
        store.join(merged, head)

        val shown = assertIs<Separating.Groups>(store.accounts.separate("shared", "200", confirmed = false))

        assertEquals(listOf("100"), shown.one.map { it.number })
    }

    @Test
    fun `a word that is one account's number and another's username names the number`(): Unit = runBlocking {
        val store = Store()
        val head = store.account("100", "A Name")
        val merged = store.account("200", "A Name")
        val other = store.account("300", "A Name", "200")
        store.join(merged, head)
        store.join(other, head)

        val shown = assertIs<Separating.Groups>(store.accounts.separate("200", "100", confirmed = false))

        assertEquals(listOf("200"), shown.one.map { it.number })
    }

    private class Store {
        val people = mutableListOf<ObservedPerson>()
        val contacts = FakeContacts()
        val accounts = Accounts(contacts, FakePersons(people))
        private var joined = emptyList<MergeLink>()

        fun account(number: String, name: String, vararg usernames: String): EntityId {
            val record = ExternalId(Source.TELEGRAM, number)
            val contact = Contact(EntityId.mint(), record, name)
            contacts.stored += contact
            people += ObservedPerson(
                externalId = record,
                displayName = name,
                claims = usernames.map { ObservedIdentifier(Identifier(IdentifierType.HANDLE, it), SEEN, SEEN) },
            )
            return contact.id
        }

        fun join(merged: EntityId, canonical: EntityId, score: Double = 0.8) {
            contacts.links += MergeLink(merged, canonical, score, emptyList())
            joined = contacts.links.toList()
        }

        fun assertUnchanged() {
            assertEquals(joined, contacts.links.toList())
            assertTrue(contacts.separated.isEmpty(), "A separation was recorded: ${contacts.separated}")
        }
    }

    private class FakeContacts : ContactRepository {
        val stored = mutableListOf<Contact>()
        val links = mutableListOf<MergeLink>()
        val separated = mutableListOf<Separation>()

        override suspend fun of(records: List<ExternalId>): List<Contact> = stored.filter { it.record in records }

        override suspend fun links(among: List<EntityId>): List<MergeLink> = links.filter { it.merged in among }

        override suspend fun separate(one: EntityId, other: EntityId): Boolean {
            val split = Split.between(links, one, other) ?: return false
            links -= split.cut
            separated += Separation.of(one, other)
            return true
        }

        override suspend fun heads(contacts: List<EntityId>): Map<EntityId, EntityId> = contacts.associateWith { from ->
            generateSequence(from) { at -> links.firstOrNull { it.merged == at }?.canonical }.last()
        }

        override suspend fun clusters(contacts: List<EntityId>): List<Cluster> {
            val everyone = heads(stored.map { it.id })
            return heads(contacts).values.distinct().map { head ->
                Cluster(head, stored.filter { everyone[it.id] == head })
            }
        }

        override suspend fun upsert(contacts: List<Contact>) = Unit
        override suspend fun merge(links: List<MergeLink>) = Unit
        override suspend fun separations(among: List<EntityId>): List<Separation> = separated
        override suspend fun keep(candidates: List<CandidateMerge>) = Unit
        override suspend fun candidates(among: List<EntityId>): List<CandidateMerge> = emptyList()
    }

    private class FakePersons(private val people: List<ObservedPerson>) : PersonRepository {
        override suspend fun persons(externalIds: List<ExternalId>): List<ObservedPerson> =
            people.filter { it.externalId in externalIds }

        override suspend fun claimants(claims: List<Identifier>): List<ObservedPerson> =
            people.filter { person -> person.claims.any { it.identifier in claims } }

        override suspend fun upsert(person: Person) = Unit
        override suspend fun find(externalId: ExternalId): Person? = null
        override suspend fun timesOf(externalId: ExternalId): RecordTimes? = null
        override suspend fun identifiersOf(externalId: ExternalId): List<ObservedIdentifier> = emptyList()
        override suspend fun namesakes(names: List<String>, carriedByAtMost: Int): List<ObservedPerson> = emptyList()
        override suspend fun nameFrequency(names: List<String>): Map<String, Int> = emptyMap()
    }

    private companion object {
        private val SEEN: Instant = Instant.parse("2031-01-01T00:00:00Z")
    }
}
