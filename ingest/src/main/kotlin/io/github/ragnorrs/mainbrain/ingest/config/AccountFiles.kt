package io.github.ragnorrs.mainbrain.ingest.config

import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.relativeTo

/**
 * The files that describe accounts, as each one's path below [directory] and its text.
 *
 * One file per account, called after it and kept in the directory of its source, so the directories
 * are the list of them. A file left beside those directories is listed too, so that it is refused
 * by name rather than passed over. A directory that is not there holds none.
 */
internal fun accountFiles(directory: Path): Map<String, String> {
    if (!directory.isDirectory()) return emptyMap()
    val sources = directory.listDirectoryEntries().filter { it.isDirectory() && !it.name.startsWith(".") }
    return (listOf(directory) + sources)
        .flatMap { it.listDirectoryEntries("*$ACCOUNT_FILE") }
        .filterNot { it.name.startsWith(".") }
        .associate { it.relativeTo(directory).invariantSeparatorsPathString to it.readText() }
        .toSortedMap()
}

/**
 * One account's settings, out of the text of its file.
 *
 * **A name nothing reads is refused.** A misspelt exclusion would otherwise mean *this chat is no
 * longer excluded*, with nothing saying so. A complaint gives the line's number and never its text,
 * because the line may hold a credential.
 */
internal fun accountSettings(text: String): Map<String, String> {
    val settings = mutableMapOf<String, String>()
    text.lines().forEachIndexed { index, raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
        val at = "line ${index + 1}"
        val name = line.substringBefore('=', missingDelimiterValue = "").trim()
        if (name.isEmpty()) error("$at is not a setting, which is a name, `=` and a value.")
        if (name !in ACCOUNT_SETTINGS) {
            error("$at sets something an account does not have. It has ${ACCOUNT_SETTINGS.joinToString()}.")
        }
        if (settings.put(name, value(line.substringAfter('='))) != null) error("$at sets $name a second time.")
    }
    return settings
}

/** A value as Compose reads one in `.env`: quotes are no part of it, and neither is a comment after it. */
private fun value(written: String): String {
    val value = written.trim()
    return QUOTED.matchEntire(value)?.groupValues?.get(2) ?: value.replace(COMMENT, "")
}

internal const val ACCOUNT_FILE = ".env"

private val ACCOUNT_SETTINGS = listOf(
    "TELEGRAM_API_ID",
    "TELEGRAM_API_HASH",
    "TELEGRAM_PHONE",
    "TELEGRAM_EXCLUDED_CHATS",
    "TELEGRAM_ONLY_CHATS",
)

private val QUOTED = Regex("""(["'])(.*?)\1(?:\s+#.*)?""")

private val COMMENT = Regex("""(?:^|\s+)#.*$""")
