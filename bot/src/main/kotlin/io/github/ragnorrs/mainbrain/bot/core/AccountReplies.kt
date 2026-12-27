package io.github.ragnorrs.mainbrain.bot.core

import io.github.ragnorrs.mainbrain.bot.i18n.BotKey
import io.github.ragnorrs.mainbrain.bot.i18n.Catalogue
import io.github.ragnorrs.mainbrain.bot.port.Reply
import io.github.ragnorrs.mainbrain.contract.AccountView
import io.github.ragnorrs.mainbrain.contract.AccountsHeld
import io.github.ragnorrs.mainbrain.contract.SeparationView

private const val PARAGRAPH = "\n\n"

internal fun Catalogue.accountsHeld(held: AccountsHeld, locale: String?): Reply {
    val single = held.humans.singleOrNull()
    val listed = if (single != null) {
        listOf(text(BotKey.ACCOUNTS_HELD, locale) + "\n" + lines(single, locale))
    } else {
        listOf(text(BotKey.ACCOUNTS_OF_SEVERAL, locale)) + groups(held.humans, locale)
    }
    val more = text(BotKey.ACCOUNTS_MORE, locale).takeIf { held.more }
    val next = text(BotKey.ACCOUNTS_HOW_TO_SEPARATE, locale).takeIf { held.humans.any { it.size > 1 } }
    return Reply((listed + listOfNotNull(more, next)).joinToString(PARAGRAPH))
}

internal fun Catalogue.separation(asked: Asked.Separate, separation: SeparationView, locale: String?): Reply {
    val parted = groups(listOf(separation.one, separation.other), locale).joinToString(PARAGRAPH)
    val command = "/${Commands.SEPARATE} ${asked.one} ${asked.other} ${Commands.CONFIRM}"
    val said = if (separation.made) {
        listOf(text(BotKey.ACCOUNTS_PARTED, locale), parted)
    } else {
        listOf(
            text(BotKey.ACCOUNTS_WOULD_PART, locale),
            parted,
            text(BotKey.ACCOUNTS_CONFIRM, locale, escaped(command)),
        )
    }
    return Reply(said.joinToString(PARAGRAPH))
}

private fun Catalogue.groups(humans: List<List<AccountView>>, locale: String?): List<String> =
    humans.mapIndexed { index, human ->
        text(BotKey.ACCOUNT_GROUP, locale, "${index + 1}") + "\n" + lines(human, locale)
    }

private fun Catalogue.lines(accounts: List<AccountView>, locale: String?): String =
    accounts.joinToString("\n") { account ->
        val label = account.label?.let(::escaped) ?: text(BotKey.ACCOUNT_UNNAMED, locale)
        val number = escaped(account.number)
        val username = account.username?.let(::escaped)
        if (username == null) {
            text(BotKey.ACCOUNT_BY_NUMBER, locale, number, label)
        } else {
            text(BotKey.ACCOUNT_BY_USERNAME, locale, number, username, label)
        }
    }
