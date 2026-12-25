package io.github.ragnorrs.mainbrain.ingest.source.telegram

import it.tdlight.jni.TdApi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** When a list may say who has left, which is the one reading of it that can lose somebody. */
class MembershipShapeTest {

    @Test
    fun `a list as long as the platform's number is whole`() {
        val shape = arrayOf(user(1), user(2)).toShape(counted = 2)

        assertEquals(TelegramMembership(people = 2, userIds = setOf(1, 2), complete = true), shape)
    }

    @Test
    fun `a list shorter than the number is not`() {
        assertFalse(arrayOf(user(1), user(2)).toShape(counted = 3).complete)
    }

    @Test
    fun `somebody who left or was banned is not in it, and does not make up the number`() {
        val listed = arrayOf(
            user(1),
            user(2, TdApi.ChatMemberStatusLeft()),
            user(3, TdApi.ChatMemberStatusBanned(0)),
            user(4, TdApi.ChatMemberStatusRestricted(false, 0, null)),
        )

        val shape = listed.toShape(counted = 2)

        assertEquals(setOf(1L), shape.userIds)
        assertFalse(shape.complete)
        assertEquals(1, listed.toShape(counted = null).people)
    }

    @Test
    fun `a chat that is a member counts and names nobody`() {
        val channel = TdApi.ChatMember(TdApi.MessageSenderChat(-5), 0, 0, TdApi.ChatMemberStatusMember())

        val shape = arrayOf(user(1), channel).toShape(counted = 2)

        assertEquals(setOf(1L), shape.userIds)
        assertTrue(shape.complete)
    }

    private fun user(id: Long, status: TdApi.ChatMemberStatus = TdApi.ChatMemberStatusMember()) =
        TdApi.ChatMember(TdApi.MessageSenderUser(id), 0, 0, status)
}
