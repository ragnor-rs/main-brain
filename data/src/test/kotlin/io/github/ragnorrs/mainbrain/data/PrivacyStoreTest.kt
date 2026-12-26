package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.data.language.packagedLanguages
import io.github.ragnorrs.mainbrain.domain.SubmissionId
import io.github.ragnorrs.mainbrain.domain.entity.Contact
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.entity.MergeLink
import io.github.ragnorrs.mainbrain.domain.entity.Signal
import io.github.ragnorrs.mainbrain.domain.entity.SignalKind
import io.github.ragnorrs.mainbrain.domain.language.Gender
import io.github.ragnorrs.mainbrain.domain.language.NameRole
import io.github.ragnorrs.mainbrain.domain.privacy.CommonWords
import io.github.ragnorrs.mainbrain.domain.privacy.KeptMarks
import io.github.ragnorrs.mainbrain.domain.privacy.NameWord
import io.github.ragnorrs.mainbrain.domain.privacy.PersonName
import io.github.ragnorrs.mainbrain.domain.record.Conversation
import io.github.ragnorrs.mainbrain.domain.record.ConversationKind
import io.github.ragnorrs.mainbrain.domain.record.Identifier
import io.github.ragnorrs.mainbrain.domain.record.IdentifierType
import io.github.ragnorrs.mainbrain.domain.record.Person
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What masking reads and keeps, against a real Postgres. */
class PrivacyStoreTest {

    private val roster = JdbcRoster(StoreRig.database)
    private val marks = JdbcSubmittedMarks(StoreRig.database)
    private val contacts = JdbcContactRepository(StoreRig.database)
    private val people = JdbcPersonRepository(StoreRig.database)

    @Test
    fun `accounts merged into one human are one person with every name and number`(): Unit = runBlocking {
        val first = StoreRig.externalId("roster-head")
        val second = StoreRig.externalId("roster-merged")
        people.upsert(Person(first, "Roster Head"))
        people.upsert(Person(second, "Roster Merged", listOf(Identifier(IdentifierType.PHONE, "+15550001122"))))
        val head = Contact(EntityId.mint(), first, "Roster Head")
        val merged = Contact(EntityId.mint(), second, "Roster Merged")
        contacts.upsert(listOf(head, merged))
        contacts.merge(listOf(MergeLink(merged.id, head.id, 1.0, listOf(Signal(SignalKind.PHONE, 1.0)))))

        val known = roster.people().filter { person -> person.names.any { it.startsWith("Roster ") } }

        assertEquals(listOf(listOf("Roster Head", "Roster Merged")), known.map { it.names })
        assertEquals(listOf("+15550001122"), known.single().phones)
    }

    @Test
    fun `somebody not recognised yet and whoever a direct chat is titled after are people`(): Unit = runBlocking {
        people.upsert(Person(StoreRig.externalId("unrecognised"), "Not Recognised Yet"))
        val conversations = JdbcConversationRepository(StoreRig.database)
        val direct = Conversation(StoreRig.externalId("direct"), ConversationKind.DIRECT, "Titled After Somebody")
        conversations.upsert(direct)
        conversations.upsert(direct.copy(StoreRig.externalId("group"), ConversationKind.GROUP, "Titled After Nobody"))

        val names = roster.people().flatMap { it.names }

        assertTrue("Not Recognised Yet" in names && "Titled After Somebody" in names)
        assertFalse("Titled After Nobody" in names)
    }

    @Test
    fun `words are folded as the store folds a name`(): Unit = runBlocking {
        assertEquals(mapOf("Khatia" to "hatia", "Hatia" to "hatia"), roster.folded(setOf("Khatia", "Hatia")))
    }

    @Test
    fun `what marks stand for survives the process that kept it, for a week`(): Unit = runBlocking {
        val old = SubmissionId(StoreRig.externalId("marks-old").nativeId)
        val kept = SubmissionId(StoreRig.externalId("marks").nativeId)
        val name = PersonName(listOf(NameWord("A", NameRole.GIVEN), NameWord("B")), Gender.FEMININE)
        val stored = mapOf("m1" to KeptMarks(mapOf("[N1]" to "A B"), mapOf(1 to name)), "m2" to KeptMarks())

        marks.keep(old, stored)
        StoreRig.database.transaction { connection ->
            connection.prepareStatement(
                "UPDATE model_submission_marks SET kept_at = now() - interval '8 days' WHERE provider_ref = ?",
            ).use {
                it.setString(1, old.value)
                it.executeUpdate()
            }
        }
        marks.keep(kept, stored)

        assertEquals(stored, JdbcSubmittedMarks(StoreRig.database).of(kept))
        assertEquals(emptyMap(), marks.of(old))
    }

    @Test
    fun `a failure to keep marks says nothing of what they stand for`(): Unit = runBlocking {
        val id = SubmissionId(StoreRig.externalId("marks-twice").nativeId)
        val stored = mapOf("m1" to KeptMarks(mapOf("[N1]" to "Somebody Named")))
        marks.keep(id, stored)

        val failure = assertFailsWith<IllegalStateException> { marks.keep(id, stored) }

        assertFalse("Somebody" in failure.stackTraceToString(), failure.stackTraceToString())
    }

    @Test
    fun `a word many people write small in many conversations is allowed once counted`(): Unit = runBlocking {
        val word = "zorvexing"
        val chat = StoreRig.externalId("common").nativeId
        StoreRig.database.transaction { connection ->
            connection.createStatement().use { it.execute(said(chat, word)) }
        }
        val common = JdbcCommonWords(StoreRig.database, packagedLanguages(), CoroutineScope(Dispatchers.Default))

        common.refresh()

        assertTrue(common.allows(word))
        assertFalse(common.allows("neverwritten"))
    }

    @Test
    fun `a word only a model's readings of pictures use is not counted as written`(): Unit = runBlocking {
        val word = "depictedword"
        StoreRig.database.transaction { connection ->
            connection.createStatement().use { it.execute(said("depicted", word, ordinal = 1)) }
        }
        val common = JdbcCommonWords(StoreRig.database, packagedLanguages(), CoroutineScope(Dispatchers.Default))

        common.refresh()

        assertFalse(common.allows(word))
    }

    @Test
    fun `nothing is allowed before a count has finished`() {
        val common: CommonWords =
            JdbcCommonWords(StoreRig.database, packagedLanguages(), CoroutineScope(Dispatchers.Default))

        assertFalse(common.allows("anything"))
    }

    /** [word] written small in five conversations by five people, each message indexed. */
    private fun said(chat: String, word: String, ordinal: Int = 0) = """
        INSERT INTO conversation (source, native_id, kind)
        SELECT 'TELEGRAM', '$chat-' || n, 'GROUP' FROM generate_series(1, 5) n;
        INSERT INTO message (source, native_id, conversation_id, author_source, author_native_id, body, source_time)
        SELECT source, native_id || ':1', id, 'TELEGRAM', native_id || ':author', 'we are $word today', now()
        FROM conversation WHERE native_id LIKE '$chat-%';
        INSERT INTO span (record_kind, record_source, record_native_id, ordinal, body, source_time, dense, sparse)
        SELECT 'message', source, native_id, $ordinal, body, source_time,
               array_fill(0::real, ARRAY[(SELECT atttypmod FROM pg_attribute
                   WHERE attrelid = 'span'::regclass AND attname = 'dense')])::vector, '{}/250002'
        FROM message WHERE native_id LIKE '$chat-%';
    """.trimIndent()
}
