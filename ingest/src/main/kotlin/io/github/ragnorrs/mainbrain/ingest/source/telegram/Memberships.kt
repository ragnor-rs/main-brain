package io.github.ragnorrs.mainbrain.ingest.source.telegram

import io.github.ragnorrs.mainbrain.domain.record.Membership
import io.github.ragnorrs.mainbrain.domain.record.SourceAccount
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.toJavaDuration

internal class Memberships(private val every: Duration, private val largestPage: Int) {

    private val readAt = mutableMapOf<Long, Instant>()

    private val met = linkedSetOf<Long>()

    private val refusedAt = mutableMapOf<Long, Instant>()

    private var page = largestPage

    fun due(listed: Collection<TelegramConversation>, now: Instant): Long? = listed
        .filter { it.kind != TelegramConversationKind.DIRECT && it.topicId == null }
        .firstOrNull { chat -> !readAt[chat.chatId].isRecent(now) }
        ?.chatId

    fun settled(chatId: Long, now: Instant) {
        readAt[chatId] = now
    }

    fun meet(people: Set<Long>) {
        met += people
    }

    fun unprofiled(known: Set<Long>, now: Instant): Set<Long> {
        met -= known
        return met.asSequence().filterNot { refusedAt[it].isRecent(now) }.take(page).toSet()
    }

    fun answered() {
        page = minOf(largestPage, page * 2)
    }

    fun refused(people: Set<Long>, now: Instant) {
        if (people.size == 1) refusedAt[people.single()] = now else page = maxOf(1, people.size / 2)
    }

    fun forget() {
        readAt.clear()
        met.clear()
        refusedAt.clear()
        page = largestPage
    }

    private fun Instant?.isRecent(now: Instant) = this != null && plus(every.toJavaDuration()).isAfter(now)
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
