package io.github.ragnorrs.mainbrain.backend.presentation

import io.github.ragnorrs.mainbrain.contract.AccountView
import io.github.ragnorrs.mainbrain.contract.AccountsHeld
import io.github.ragnorrs.mainbrain.contract.Failure
import io.github.ragnorrs.mainbrain.contract.MessageKey
import io.github.ragnorrs.mainbrain.contract.SeparationRequest
import io.github.ragnorrs.mainbrain.contract.SeparationView
import io.github.ragnorrs.mainbrain.domain.answer.Candidate
import io.github.ragnorrs.mainbrain.domain.answer.Referent
import io.github.ragnorrs.mainbrain.domain.answer.Scope
import io.github.ragnorrs.mainbrain.domain.answer.ScopeResolver
import io.github.ragnorrs.mainbrain.domain.answer.SubjectKind
import io.github.ragnorrs.mainbrain.domain.answer.SubjectName
import io.github.ragnorrs.mainbrain.domain.recognition.Account
import io.github.ragnorrs.mainbrain.domain.recognition.Accounts
import io.github.ragnorrs.mainbrain.domain.recognition.Separating
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import org.slf4j.LoggerFactory

internal const val ACCOUNTS = "/accounts"

internal const val SEPARATE_ACCOUNTS = "/accounts/separate"

private const val HUMANS_LISTED = 10

private val log = LoggerFactory.getLogger("io.github.ragnorrs.mainbrain.backend.presentation.Accounts")

internal fun Application.accounts(accounts: Accounts, scope: ScopeResolver) {
    routing {
        get(ACCOUNTS) { listAccounts(accounts, scope) }
        post(SEPARATE_ACCOUNTS) { separateAccounts(accounts) }
    }
}

private suspend fun RoutingContext.listAccounts(accounts: Accounts, scope: ScopeResolver) {
    val name = call.request.queryParameters["name"]?.trim().orEmpty()
    if (name.isEmpty()) return refuse(HttpStatusCode.BadRequest, MessageKey.REQUEST_MALFORMED)
    when (val found = scope.resolve(SubjectName.Given(name), setOf(SubjectKind.CONTACT))) {
        is Scope.Resolved -> list(accounts, listOf(found.subject.focus))
        is Scope.Ask -> list(accounts, found.options)
        is Scope.Nearest -> refuse(HttpStatusCode.NotFound, MessageKey.SUBJECT_NEAREST_NAMES)
        is Scope.NotFound, Scope.SubjectMissing, Scope.Unread ->
            refuse(HttpStatusCode.NotFound, MessageKey.SUBJECT_NOT_FOUND)
    }
}

private suspend fun RoutingContext.list(accounts: Accounts, matched: List<Candidate>) {
    val contacts = matched.map { it.referent }.filterIsInstance<Referent.OfContact>().map { it.contact }
    val humans = accounts.held(contacts.take(HUMANS_LISTED))
    log.info("Listed the accounts of {} human(s).", humans.size)
    call.respond(
        AccountsHeld(humans = humans.map { it.toViews() }, more = contacts.size > HUMANS_LISTED),
    )
}

private suspend fun RoutingContext.separateAccounts(accounts: Accounts) {
    val asked = call.receive<SeparationRequest>()
    val one = asked.one.trim()
    val other = asked.other.trim()
    if (one.isEmpty() || other.isEmpty()) return refuse(HttpStatusCode.BadRequest, MessageKey.REQUEST_MALFORMED)
    when (val separating = accounts.separate(one, other, asked.confirmed)) {
        is Separating.Groups -> {
            log.info(if (separating.made) "Separated two accounts." else "Showed a separation of two accounts.")
            call.respond(
                SeparationView(
                    one = separating.one.toViews(),
                    other = separating.other.toViews(),
                    made = separating.made,
                ),
            )
        }
        Separating.NotFound -> refuse(HttpStatusCode.NotFound, MessageKey.ACCOUNT_NOT_FOUND)
        Separating.Ambiguous -> refuse(HttpStatusCode.Conflict, MessageKey.ACCOUNT_AMBIGUOUS)
        Separating.SameAccount -> refuse(HttpStatusCode.Conflict, MessageKey.ACCOUNTS_THE_SAME)
        Separating.AlreadyApart -> refuse(HttpStatusCode.Conflict, MessageKey.ACCOUNTS_ALREADY_APART)
    }
}

private suspend fun RoutingContext.refuse(status: HttpStatusCode, key: MessageKey) =
    call.respond(status, Failure(key))

private fun List<Account>.toViews(): List<AccountView> =
    map { AccountView(number = it.number, label = it.label, username = it.username) }
