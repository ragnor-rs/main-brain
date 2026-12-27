package io.github.ragnorrs.mainbrain.backend.presentation

import io.github.ragnorrs.mainbrain.contract.AccountsHeld
import io.github.ragnorrs.mainbrain.contract.Failure
import io.github.ragnorrs.mainbrain.contract.MessageKey
import io.github.ragnorrs.mainbrain.contract.SeparationRequest
import io.github.ragnorrs.mainbrain.contract.SeparationView
import io.github.ragnorrs.mainbrain.data.SecureCredentials
import io.github.ragnorrs.mainbrain.domain.access.SignIn
import io.github.ragnorrs.mainbrain.domain.answer.Candidate
import io.github.ragnorrs.mainbrain.domain.answer.Referent
import io.github.ragnorrs.mainbrain.domain.answer.ScopeResolver
import io.github.ragnorrs.mainbrain.domain.answer.SubjectKind
import io.github.ragnorrs.mainbrain.domain.answer.SubjectSearch
import io.github.ragnorrs.mainbrain.domain.entity.CandidateMerge
import io.github.ragnorrs.mainbrain.domain.entity.Cluster
import io.github.ragnorrs.mainbrain.domain.entity.Contact
import io.github.ragnorrs.mainbrain.domain.entity.ContactRepository
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.entity.MergeLink
import io.github.ragnorrs.mainbrain.domain.entity.Separation
import io.github.ragnorrs.mainbrain.domain.entity.Split
import io.github.ragnorrs.mainbrain.domain.recognition.Accounts
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Identifier
import io.github.ragnorrs.mainbrain.domain.record.IdentifierType
import io.github.ragnorrs.mainbrain.domain.record.ObservedIdentifier
import io.github.ragnorrs.mainbrain.domain.record.ObservedPerson
import io.github.ragnorrs.mainbrain.domain.record.Person
import io.github.ragnorrs.mainbrain.domain.record.PersonRepository
import io.github.ragnorrs.mainbrain.domain.record.RecordTimes
import io.github.ragnorrs.mainbrain.domain.record.Source
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class AccountRoutesTest {

    @Test
    fun `neither route answers without the secret`(): Unit = testApplication {
        val store = Store()
        serving(store)
        val client = jsonClient()

        val listed = client.get(ACCOUNTS) { parameter("name", "A Name") }
        val separated = client.post(SEPARATE_ACCOUNTS) {
            contentType(ContentType.Application.Json)
            setBody(SeparationRequest("100", "200", confirmed = true))
        }

        assertEquals(HttpStatusCode.Unauthorized, listed.status)
        assertEquals(HttpStatusCode.Unauthorized, separated.status)
        store.assertUnchanged()
    }

    @Test
    fun `one match lists every account of that human`(): Unit = testApplication {
        serving(Store())

        val held = listing("A Name").body<AccountsHeld>()

        assertEquals(listOf(listOf("100", "200")), held.humans.map { human -> human.map { it.number } })
        assertEquals("first", held.humans.single().first().username)
        assertFalse(held.more)
    }

    @Test
    fun `several matches list each human apart, and say when more matched than are listed`(): Unit = testApplication {
        val store = Store()
        (1..11).forEach { store.account("30$it", "Common") }
        serving(store)

        val held = listing("Common").body<AccountsHeld>()

        assertEquals(10, held.humans.size)
        assertTrue(held.humans.all { it.size == 1 })
        assertTrue(held.more)
    }

    @Test
    fun `a blank name is malformed, and one nobody carries is not found`(): Unit = testApplication {
        serving(Store())

        assertRefused(HttpStatusCode.BadRequest, MessageKey.REQUEST_MALFORMED, listing("  "))
        assertRefused(HttpStatusCode.NotFound, MessageKey.SUBJECT_NOT_FOUND, listing("Nobody"))
        assertRefused(HttpStatusCode.NotFound, MessageKey.SUBJECT_NEAREST_NAMES, listing("Nearly"))
    }

    @Test
    fun `a separation is shown first and changes nothing until it is confirmed`(): Unit = testApplication {
        val store = Store()
        serving(store)

        val shown = separating("200", "first").body<SeparationView>()

        assertEquals(listOf("200"), shown.one.map { it.number })
        assertEquals(listOf("100"), shown.other.map { it.number })
        assertFalse(shown.made)
        store.assertUnchanged()

        assertTrue(separating("200", "first", confirmed = true).body<SeparationView>().made)
        assertTrue(store.contacts.links.isEmpty())
        assertRefused(
            HttpStatusCode.Conflict,
            MessageKey.ACCOUNTS_ALREADY_APART,
            separating("200", "first", confirmed = true),
        )
    }

    @Test
    fun `each separation that cannot be made is refused by its own key`(): Unit = testApplication {
        val store = Store()
        store.contacts.links += MergeLink(store.account("300", "A Name", "first"), store.head, 0.8, emptyList())
        serving(store)

        assertRefused(HttpStatusCode.BadRequest, MessageKey.REQUEST_MALFORMED, separating(" ", "200", true))
        assertRefused(HttpStatusCode.NotFound, MessageKey.ACCOUNT_NOT_FOUND, separating("999", "200", true))
        assertRefused(HttpStatusCode.Conflict, MessageKey.ACCOUNTS_THE_SAME, separating("200", "200", true))
        assertRefused(HttpStatusCode.Conflict, MessageKey.ACCOUNT_AMBIGUOUS, separating("first", "200", true))
        assertTrue(store.contacts.separated.isEmpty())
    }

    private suspend fun assertRefused(status: HttpStatusCode, key: MessageKey, response: HttpResponse) {
        assertEquals(status, response.status)
        assertEquals(key, response.body<Failure>().key)
    }

    private suspend fun ApplicationTestBuilder.listing(name: String): HttpResponse = jsonClient().get(ACCOUNTS) {
        header(SECRET_HEADER, SECRET)
        parameter("name", name)
    }

    private suspend fun ApplicationTestBuilder.separating(
        one: String,
        other: String,
        confirmed: Boolean = false,
    ): HttpResponse = jsonClient().post(SEPARATE_ACCOUNTS) {
        header(SECRET_HEADER, SECRET)
        contentType(ContentType.Application.Json)
        setBody(SeparationRequest(one, other, confirmed))
    }

    private fun ApplicationTestBuilder.jsonClient() = createClient { install(ContentNegotiation) { json() } }

    private fun ApplicationTestBuilder.serving(store: Store) {
        application {
            api(
                secret = SECRET,
                runner = null,
                serving = { true },
                samplingFloor = 0.0,
                unresolved = { _, _ -> emptyList() },
                signIn = SignIn(InMemoryAccessStore(), SecureCredentials(), admitted = { false }),
            )
            accounts(Accounts(store.contacts, FakePersons(store.people)), ScopeResolver(FakeSearch(store)))
        }
    }

    private class Store {
        val people = mutableListOf<ObservedPerson>()
        val contacts = FakeContacts()
        val head = account("100", "A Name", "first")

        private val joined = MergeLink(account("200", "A Name"), head, 0.8, emptyList())

        init {
            contacts.links += joined
        }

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

        fun assertUnchanged() {
            assertEquals(listOf(joined), contacts.links.toList())
            assertTrue(contacts.separated.isEmpty())
        }
    }

    private class FakeSearch(private val store: Store) : SubjectSearch {
        override val covers = setOf(SubjectKind.CONTACT)

        override suspend fun matching(name: String): List<Candidate> {
            val named = store.contacts.stored.filter { it.displayName == name }
            return store.contacts.clusters(named.map { it.id }).map { candidate(it.head, name) }
        }

        override suspend fun nearest(name: String): List<Candidate> =
            if (name == "Nearly") listOf(candidate(store.head, "A Name")) else emptyList()

        override suspend fun within(referent: Referent): List<Candidate> = emptyList()

        private fun candidate(contact: EntityId, name: String) =
            Candidate(referent = Referent.OfContact(contact), name = name, score = 1.0, exact = true)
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
        private const val SECRET = "a-shared-secret"

        private val SEEN: Instant = Instant.parse("2031-01-01T00:00:00Z")
    }
}
