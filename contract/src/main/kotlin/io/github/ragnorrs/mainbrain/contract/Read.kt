package io.github.ragnorrs.mainbrain.contract

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One conversation as the corpus holds it: its latest messages, oldest first.
 *
 * What a model client reads when it asks for a thread by the identifier something else handed it —
 * a finding's [CommitmentView.conversation], a search hit's record. [id] is that identifier in the
 * form every span on this wire is written in, so whatever was handed out reads back.
 *
 * **The tail, and [more] says whether there was anything before it.** A conversation is unbounded
 * and a reply is not; a caller told nothing would read a page as the whole thread.
 *
 * [name] is what the participants call the thread, where it is a room somebody named; absent for a
 * one-to-one thread, whose name would be the counterparty's own.
 *
 * **[held], [withoutText], [attachments] and [unrecorded] are the whole conversation's figure**, not
 * the page's: how many messages it holds, how many of them carry no text, how many of those carried
 * an attachment, and how many record no kind at all — which is unknown, not absent. A thread
 * conducted largely in pictures says so here rather than reading as a quiet one.
 */
@Serializable
data class ConversationRead(
    val id: String,
    val name: String? = null,
    val messages: List<MessageView>,
    val more: Boolean,
    val held: Int,
    val withoutText: Int,
    val attachments: Int,
    val unrecorded: Int,
    val people: Int? = null,
)

/**
 * One message, as the material it is.
 *
 * [id] is the span identifier, the same string a [Cited.span] carries, so a citation and the
 * message it names compare equal without a lookup. [text] is absent where the message carries none
 * — a sticker, a file with no caption — which is a message all the same, and [kind] says what it
 * carried. A caption is the text. [kind] is absent where the record holds none: the source stated
 * no content this build records, or the message was stored before kinds were.
 *
 * [depiction] is what a model read in the picture the message carried, and never its author's words.
 */
@Serializable
data class MessageView(
    val id: String,
    val sourceTime: String,
    val author: String? = null,
    val text: String? = null,
    val kind: ContentKind? = null,
    val depiction: String? = null,
)

/**
 * What a message carried, as its source named it — never what the file holds.
 *
 * Declared again rather than shared, for the reason [SubjectKind] is: the wire and the model move
 * apart.
 */
@Serializable
enum class ContentKind {
    TEXT,
    PHOTO,
    VIDEO,
    ANIMATION,
    AUDIO,
    VOICE_NOTE,
    VIDEO_NOTE,
    DOCUMENT,
    STICKER,
    LOCATION,
    CONTACT,
    POLL,
}

/**
 * How a derived thing came to be held, which decides how a client may phrase it.
 *
 * The same three the domain distinguishes, declared again for the reason [SubjectKind] is: the wire
 * and the model move apart. **An [INFERRED] thing is never a bare fact** — a model read it out of
 * text that may have been hedged — and a client that states one as settled has dropped the one
 * field this exists to carry.
 */
@Serializable
enum class Derivation {
    /** A model read it out of text. */
    INFERRED,

    /** A source stated it as structure: a profile, a conversation's label. */
    LABELLED,

    /** A person said so. */
    CONFIRMED,
}

/**
 * The period a thing held over: from [from], up to but not including [until].
 *
 * [until] absent is *still holding as far as the corpus shows*, never *unknown*: nothing closes a
 * window but later evidence. Both ends are instants in the form every source time here is written.
 */
@Serializable
data class Validity(val from: String, val until: String? = null)

/**
 * A contact a finding names, as an identifier and the corpus's name for it.
 *
 * [name] is absent where neither the account nor the head its human is merged under carries one.
 * A client asked to say who should render the absence rather than invent a name.
 */
@Serializable
data class Party(val id: String, val name: String? = null)

/**
 * A page of one kind of entity, and whether the store holds more than it returned.
 *
 * [more] is answered by asking again with the offset moved past this page.
 */
@Serializable
data class EntityPage(val items: List<EntityView>, val more: Boolean)

/**
 * One thing the derived layer holds, with what it rests on.
 *
 * **Every kind carries its [derivation] and its evidence.** A finding's evidence is the spans that
 * state it, each with who wrote it and when; a contact's and a client's is the record it was read
 * off. Nothing here is offered without the way back to the corpus.
 */
@Serializable
sealed interface EntityView {
    val derivation: Derivation

    /**
     * Something somebody said would be done.
     *
     * [validity] opens where the commitment was first stated and closes at the time of [closedBy], the
     * message the corpus records as discharging it, and stays open where there is none. The two
     * always agree; a closing message said no later than the first statement closes the window at
     * its own time all the same. **Open is not outstanding**:
     * a promise kept in silence leaves no closing message, so an open window says only that nothing
     * recorded closed it.
     *
     * [statedBy] is who wrote the message and [obligedParty] who is to do the thing; the two are
     * different facts and either may be absent.
     */
    @Serializable
    @SerialName("commitment")
    data class CommitmentView(
        val id: String,
        val claim: String,
        val conversation: String,
        val hedged: Boolean,
        override val derivation: Derivation,
        val validity: Validity,
        val evidence: List<Cited>,
        val due: String? = null,
        val statedBy: Party? = null,
        val obligedParty: Party? = null,
        val closedBy: Cited? = null,
    ) : EntityView

    /**
     * Something happening, at [occursAt] where the corpus stated a time.
     *
     * [validity] opens where it was first mentioned and nothing closes it; [occursAt] is when the
     * thing happens, which is a different instant and frequently not stated at all.
     */
    @Serializable
    @SerialName("event")
    data class EventView(
        val id: String,
        val claim: String,
        val conversation: String,
        val hedged: Boolean,
        override val derivation: Derivation,
        val validity: Validity,
        val evidence: List<Cited>,
        val occursAt: String? = null,
        val statedBy: Party? = null,
    ) : EntityView

    /**
     * One fact about one contact, over the period it held.
     *
     * **The window is the point.** A value that changed is two statements with adjacent windows,
     * so *what was true when we last spoke* is answered by the one whose window covers that instant
     * and not by whichever is current.
     */
    @Serializable
    @SerialName("statement")
    data class StatementView(
        val subject: Party,
        val predicate: String,
        val value: String,
        override val derivation: Derivation,
        val validity: Validity,
        val evidence: List<Cited>,
    ) : EntityView

    /**
     * One human, however many accounts they wrote from.
     *
     * [records] is every person record behind them, as span identifiers; [statements] is what is
     * recorded as holding about them, most recently stated first, each with its own window.
     * [moreStatements] says the store holds older ones than these, which `/entities/statements` pages
     * through. A contact has no window of its own: a person does not begin or stop being one.
     */
    @Serializable
    @SerialName("contact")
    data class ContactView(
        val id: String,
        val name: String? = null,
        override val derivation: Derivation,
        val records: List<String>,
        val statements: List<StatementView> = emptyList(),
        val moreStatements: Boolean = false,
    ) : EntityView

    /**
     * A body of work, read off the name of the conversation about it.
     *
     * [conversation] is the record it was read off, and the identifier [ConversationRead] answers
     * for. No window, for the reason a contact has none.
     */
    @Serializable
    @SerialName("client")
    data class ClientView(
        val id: String,
        val name: String,
        override val derivation: Derivation,
        val conversation: String,
    ) : EntityView
}

/**
 * The spans the index ranks highest for a question, best first.
 *
 * For a question that names nobody: the same ranked lookup the bot's free-form answer reads, with
 * no model composing anything over it.
 */
@Serializable
data class SearchResult(val hits: List<SearchHit>)

/**
 * One span the index returned, and the conversation it was said in.
 *
 * [conversation] is absent for material that belongs to none — a span of a document read on its
 * own — and is otherwise the identifier [ConversationRead] answers for.
 *
 * [depicted] says [text] is a model's reading of a picture [author] sent, and not their words.
 */
@Serializable
data class SearchHit(
    val span: String,
    val text: String,
    val sourceTime: String,
    val author: String? = null,
    val conversation: String? = null,
    val depicted: Boolean = false,
)
