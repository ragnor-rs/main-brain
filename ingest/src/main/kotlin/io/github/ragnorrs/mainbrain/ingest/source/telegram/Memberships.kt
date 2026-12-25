package io.github.ragnorrs.mainbrain.ingest.source.telegram

import io.github.ragnorrs.mainbrain.domain.record.Membership
import io.github.ragnorrs.mainbrain.domain.record.SourceAccount
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.toJavaDuration

/**
 * Which chats' members are due to be read, and which of the people met there still need a profile.
 *
 * Held in memory only, like every other thing this adapter remembers having sent. A restart reads
 * every list once more, at the pace, which is what makes a restored store whole again.
 *
 * Direct chats are not here: who is in one is known from its identifier, so nothing is asked.
 *
 * @param every how long one chat's list is believed before it is read again.
 */
internal class Memberships(private val every: Duration) {

    private val readAt = mutableMapOf<Long, Instant>()

    /** People a list named whose profile has not been asked for yet, in the order they were met. */
    private val met = linkedSetOf<Long>()

    /** The first of [listed] whose members are owed a reading, or `null` when all are current. */
    fun due(listed: Collection<TelegramConversation>, now: Instant): Long? = listed
        .filter { it.kind != TelegramConversationKind.DIRECT && it.topicId == null }
        .firstOrNull { chat -> readAt[chat.chatId]?.plus(every.toJavaDuration())?.isAfter(now) != true }
        ?.chatId

    /** Record that [chatId] was read at [now], or that the platform would not say who is in it. */
    fun settled(chatId: Long, now: Instant) {
        readAt[chatId] = now
    }

    fun meet(people: Set<Long>) {
        met += people
    }

    /**
     * The next [limit] people to ask a profile for, leaving out everybody [known] already.
     *
     * Bounded because one pass can meet everybody an account has ever written to.
     */
    fun unprofiled(known: Set<Long>, limit: Int): Set<Long> {
        met -= known
        return met.take(limit).toSet()
    }

    /**
     * Stop asking for [people] until a list names them again.
     *
     * For a lookup that was refused: asked again at once, one profile the platform will not give
     * would hold up everybody behind it.
     */
    fun giveUpOn(people: Set<Long>) {
        met -= people
    }

    /** Forget everything, so that a re-read asks for all of it again. */
    fun forget() {
        readAt.clear()
        met.clear()
    }
}

/**
 * Who is in a direct chat, or `null` for any other kind.
 *
 * Read off the identifier and never asked for: a private chat is numbered by the person on the
 * other side, and the other member is the account the session reads through, [self]. Where that
 * account is not known yet the list is short of it, and says so. A chat with oneself holds one.
 */
internal fun TelegramConversation.directMembership(self: Long?): TelegramMembership? =
    if (kind != TelegramConversationKind.DIRECT) {
        null
    } else {
        TelegramMembership(
            people = if (chatId == self) 1 else 2,
            userIds = setOfNotNull(chatId, self),
            complete = self != null,
        )
    }

/** Who is in a chat as a statement [account] makes, naming people by identifier and never by name. */
internal fun TelegramMembership.toRecord(account: SourceAccount) = Membership(
    account = account,
    people = people,
    members = userIds.map(::personId).toSet(),
    complete = complete,
)
