package io.github.ragnorrs.mainbrain.ingest.source.telegram

import io.github.ragnorrs.mainbrain.domain.record.Membership
import io.github.ragnorrs.mainbrain.domain.record.SourceAccount
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.toJavaDuration

internal class Memberships(private val every: Duration) {

    private val readAt = mutableMapOf<Long, Instant>()

    private val met = linkedSetOf<Long>()

    fun due(listed: Collection<TelegramConversation>, now: Instant): Long? = listed
        .filter { it.kind != TelegramConversationKind.DIRECT && it.topicId == null }
        .firstOrNull { chat -> readAt[chat.chatId]?.plus(every.toJavaDuration())?.isAfter(now) != true }
        ?.chatId

    fun settled(chatId: Long, now: Instant) {
        readAt[chatId] = now
    }

    fun meet(people: Set<Long>) {
        met += people
    }

    fun unprofiled(known: Set<Long>, limit: Int): Set<Long> {
        met -= known
        return met.take(limit).toSet()
    }

    fun giveUpOn(people: Set<Long>) {
        met -= people
    }

    fun forget() {
        readAt.clear()
        met.clear()
    }
}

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

internal fun TelegramMembership.toRecord(account: SourceAccount) = Membership(
    account = account,
    people = people,
    members = userIds.map(::personId).toSet(),
    complete = complete,
)
