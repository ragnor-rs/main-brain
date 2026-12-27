package io.github.ragnorrs.mainbrain.contract

import kotlinx.serialization.Serializable

@Serializable
data class AccountView(val number: String, val label: String? = null, val username: String? = null)

@Serializable
data class AccountsHeld(val humans: List<List<AccountView>>, val more: Boolean = false)

@Serializable
data class SeparationRequest(val one: String, val other: String, val confirmed: Boolean = false)

@Serializable
data class SeparationView(val one: List<AccountView>, val other: List<AccountView>, val made: Boolean)
