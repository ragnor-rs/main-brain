package io.github.ragnorrs.mainbrain.domain.record

/**
 * One account a source is read through, which is what operational state is kept under.
 *
 * A source can be read through several accounts at once, and their sign-in, their access and how
 * far each has walked are different facts. **It is not part of a record's identity**: a record is
 * keyed by [ExternalId], and which account observed it is provenance.
 *
 * [name] is a label chosen in configuration. It outlives a sign-in, so progress survives one, and
 * it carries nothing about whoever holds the account — a telephone number or a handle would do
 * neither. A label belongs to one account for good: its rows describe what that account read.
 */
data class SourceAccount(val source: Source, val name: String) {
    init {
        require(NAME.matches(name)) {
            "An account name is a lower-case letter followed by lower-case letters, digits or underscores."
        }
    }

    override fun toString() = "$source/$name"

    companion object {
        /** The account read when a deployment names none, and the one whose identifiers carry no label. */
        const val MAIN = "main"

        private val NAME = Regex("[a-z][a-z0-9_]*")
    }
}
