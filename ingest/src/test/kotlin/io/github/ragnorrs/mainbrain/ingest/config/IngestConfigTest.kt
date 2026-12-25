package io.github.ragnorrs.mainbrain.ingest.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.createDirectory
import kotlin.io.path.writeText
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

/**
 * What this process refuses to start without, and what it fills in.
 *
 * The distinction is the whole of this file. A required value that is absent has to stop the
 * process with its own name in the message, because the alternative — an empty credential handed
 * to a platform — comes back as a refusal that reads like the source being unreachable. A value
 * with a sensible default is one a reader of the deployment should not have to set.
 */
class IngestConfigTest {

    private val environment = mapOf(
        "DATABASE_URL" to "jdbc:postgresql://postgres:5432/mainbrain",
        "DATABASE_USER" to "mainbrain",
        "DATABASE_PASSWORD" to "a password",
    )

    private val credential = mapOf(
        "TELEGRAM_API_ID" to "12345",
        "TELEGRAM_API_HASH" to "a hash",
        "TELEGRAM_PHONE" to "+995555000000",
    )

    private val main = file(credential)

    private fun file(settings: Map<String, String>) = settings.entries.joinToString("\n") { "${it.key}=${it.value}" }

    /** [files] are named by account, each being one of Telegram's. */
    private fun read(
        environment: Map<String, String?> = this.environment,
        files: Map<String, String> = mapOf("main" to main),
    ) = listed(environment, files.mapKeys { "telegram/${it.key}.env" })

    private fun listed(environment: Map<String, String?>, files: Map<String, String>) =
        IngestConfig.fromEnv({ environment[it] }, { files })

    private fun reading(vararg settings: Pair<String, String>) =
        read(files = mapOf("main" to file(credential + settings)))

    @Test
    fun `the required values are read, and the rest have defaults`() {
        val config = read()

        assertEquals("mainbrain", config.store.user)
        assertEquals(12_345, config.accounts.single().session.apiId)
        assertEquals(Path.of("/var/lib/mainbrain/sessions/telegram/main"), config.accounts.single().session.directory)
        assertEquals("main", config.accounts.single().account.name)
        assertTrue(config.accounts.single().excludedChats.isEmpty())
        assertEquals(2.seconds, config.limits.betweenPages)
        assertNull(config.limits.reachBackTo)
        assertEquals(true, config.ingesting)
    }

    /**
     * The switch, and its default is the one value here that is a product decision.
     *
     * Continuous capture is what this system is, so an installation never told about the switch
     * has to read its source as before. Off is operational and asked for explicitly: every
     * deployment pointed at one session directory competes for one session, because the client
     * library locks the directory it is given.
     */
    @Test
    fun `ingestion can be switched off, and is on unless it is`() {
        assertEquals(false, read(environment + ("INGEST_ENABLED" to "false")).ingesting)
        assertEquals(false, read(environment + ("INGEST_ENABLED" to "FALSE")).ingesting)
        assertEquals(true, read(environment + ("INGEST_ENABLED" to "true")).ingesting)
        // Empty rather than whitespace is what every real container is handed: Compose
        // interpolates a variable nobody set to `""`, which has to read as unset and so as on.
        assertEquals(true, read(environment + ("INGEST_ENABLED" to "")).ingesting)
        assertEquals(true, read(environment + ("INGEST_ENABLED" to "   ")).ingesting)
    }

    /**
     * A switch spelled some other way must not read as on.
     *
     * This is the exclusion's failure mode again, pointing the other way. `no`, `0` and `off` all
     * mean off to whoever typed them; read leniently as unset, they would leave the process
     * reading the source — and whoever set the variable would have no way to tell that from the
     * switch not working at all.
     */
    @Test
    fun `a switch that is neither true nor false stops the process`() {
        listOf("no", "0", "off", "yes").forEach { value ->
            val failure = assertFailsWith<IllegalStateException>("'$value' was accepted") {
                read(environment + ("INGEST_ENABLED" to value))
            }
            assertTrue("INGEST_ENABLED" in failure.message.orEmpty()) {
                "The failure for '$value' did not name the variable: ${failure.message}"
            }
            assertTrue(value in failure.message.orEmpty()) {
                "The failure for '$value' did not name it: ${failure.message}"
            }
        }
    }

    /**
     * Compose interpolates an unset variable to an empty string, so this is the ordinary case
     * rather than the exotic one: a `.env` with the line present and nothing after the `=`.
     */
    @Test
    fun `a blank value is missing, and the message names what was wanted`() {
        val failure = assertFailsWith<IllegalStateException> { reading("TELEGRAM_API_HASH" to "   ") }

        assertTrue("TELEGRAM_API_HASH" in failure.message.orEmpty())
    }

    @Test
    fun `every required value is required`() {
        (environment.keys + credential.keys).forEach { name ->
            val failure = assertFailsWith<IllegalStateException>("$name was not required") {
                read(environment - name, mapOf("main" to file(credential - name)))
            }
            assertTrue(name in failure.message.orEmpty()) {
                "The failure for $name did not name it: ${failure.message}"
            }
        }
    }

    /**
     * The application identifier is a number, and a value that is not one is refused rather than
     * defaulted. A zero would be a registration nobody holds, and the platform's answer to it is
     * a refused request — reported as the source misbehaving.
     */
    @Test
    fun `an application identifier that is not a number is refused`() {
        val failure = assertFailsWith<IllegalStateException> { reading("TELEGRAM_API_ID" to "not a number") }

        assertTrue("TELEGRAM_API_ID" in failure.message.orEmpty())
    }

    @Test
    fun `the excluded chats are read as identifiers, spacing and empty entries aside`() {
        val config = reading("TELEGRAM_EXCLUDED_CHATS" to " 900, -1001234 ,,")

        assertEquals(setOf(900L, -1_001_234L), config.accounts.single().excludedChats)
    }

    /**
     * The exclusion is the one setting whose lenient reading is a silent failure.
     *
     * Dropping an entry that does not parse would mean a typo'd identifier reads as *this chat is
     * no longer excluded* — so the assistant's own chat gets ingested and the assistant can cite
     * itself, with nothing anywhere saying why. Three comments in the codebase say this exclusion
     * must not lapse quietly; this is what makes that true rather than stated.
     */
    @Test
    fun `an excluded chat that is not an identifier stops the process`() {
        val failure = assertFailsWith<IllegalStateException> {
            reading("TELEGRAM_EXCLUDED_CHATS" to "900, a secret")
        }

        assertTrue("TELEGRAM_EXCLUDED_CHATS" in failure.message.orEmpty())
        assertTrue("entry 2" in failure.message.orEmpty()) { "Did not say which: ${failure.message}" }
        assertTrue("secret" !in failure.message.orEmpty()) { "Repeated the entry: ${failure.message}" }
    }

    /** An unreadable pace must not read as an unset one, or the default hides the mistake. */
    @Test
    fun `a pace that is not a number of seconds stops the process`() {
        val failure = assertFailsWith<IllegalStateException> {
            read(environment + ("TELEGRAM_SECONDS_BETWEEN_PAGES" to "two"))
        }

        assertTrue("TELEGRAM_SECONDS_BETWEEN_PAGES" in failure.message.orEmpty())
    }

    /** The platform's own parse failure names the text and not the setting it came from. */
    @Test
    fun `a depth that is not an instant stops the process, naming the variable`() {
        val failure = assertFailsWith<IllegalStateException> {
            read(environment + ("TELEGRAM_REACH_BACK_TO" to "2024-01-01"))
        }

        assertTrue("TELEGRAM_REACH_BACK_TO" in failure.message.orEmpty())
    }

    @Test
    fun `the pace and the depth are read as a duration and a source time`() {
        val config = read(
            environment + mapOf(
                "TELEGRAM_SECONDS_BETWEEN_PAGES" to "30",
                "TELEGRAM_REACH_BACK_TO" to "2024-01-01T00:00:00Z",
            ),
        )

        assertEquals(30.seconds, config.limits.betweenPages)
        assertEquals(Instant.parse("2024-01-01T00:00:00Z"), config.limits.reachBackTo)
    }

    private val second = """
        # The account that reads one group.
        TELEGRAM_API_ID=67890
        TELEGRAM_API_HASH="another hash" # of the "sales" application, not "main"

        TELEGRAM_PHONE=+995555111111   # in international form
        TELEGRAM_ONLY_CHATS=-1001234
    """.trimIndent()

    private val excluding = file(credential + ("TELEGRAM_EXCLUDED_CHATS" to "900"))

    private fun refusal(files: Map<String, String>): String =
        assertFailsWith<IllegalStateException>("$files was accepted") { read(files = files) }.message.orEmpty()

    /** Everything that differs per account differs, and neither is the one the others are measured by. */
    @Test
    fun `each account has its own application, session and scope`() {
        val (main, other) = read(files = mapOf("main" to excluding, "sales" to second)).accounts

        assertEquals(read(files = mapOf("main" to excluding)).accounts.single(), main)
        assertEquals("sales", other.account.name)
        assertEquals(67_890, other.session.apiId)
        assertEquals("another hash", other.session.apiHash)
        assertEquals("+995555111111", other.session.phoneNumber)
        assertEquals(Path.of("/var/lib/mainbrain/sessions/telegram/sales"), other.session.directory)
        assertEquals(emptySet<Long>(), other.excludedChats)
        assertEquals(setOf(-1_001_234L), other.onlyChats)
    }

    @Test
    fun `ten accounts are ten files`() {
        val files = (1..10).associate { "team$it" to second.replace("67890", "6789$it") }

        assertEquals(files.keys.toList(), read(files = files).accounts.map { it.account.name })
    }

    /** One of its values missing must not borrow another account's, which would read as working. */
    @Test
    fun `an account's own credential is required, and the file is named`() {
        listOf("TELEGRAM_API_ID", "TELEGRAM_API_HASH", "TELEGRAM_PHONE").forEach { name ->
            val without = second.lines().filterNot { it.startsWith(name) }.joinToString("\n")
            listOf(without, "$without\n$name=", "$without\n$name=  # to fill in").forEach { text ->
                val said = refusal(mapOf("main" to main, "sales" to text))
                assertTrue("telegram/sales.env" in said && name in said) { "Did not name the file and $name: $said" }
            }
        }
    }

    @Test
    fun `two accounts given one application are refused`() {
        val said = refusal(mapOf("main" to main, "sales" to second.replace("67890", "12345")))

        assertTrue("TELEGRAM_API_ID" in said && "sales" in said) { said }
    }

    @Test
    fun `a file whose name cannot be an account's stops the process`() {
        listOf("2nd", "Sales", "sales team").forEach { label ->
            val said = refusal(mapOf(label to second))
            assertTrue("$label.env" in said) { "Did not name $label.env: $said" }
        }
    }

    /**
     * A misspelt exclusion read leniently is a chat that is no longer excluded, and a line may hold a
     * credential, so what is refused is told by its number.
     */
    @Test
    fun `a line that is no setting of an account is refused by number, without its text`() {
        listOf("TELEGRAM_EXCLUDED_CHAT=900", "a secret pasted alone", "=900", "TELEGRAM_PHONE=900").forEach { line ->
            val said = refusal(mapOf("sales" to "$second\n$line"))
            assertTrue("sales.env: line 7" in said) { "Did not name the line: $said" }
            assertTrue("900" !in said && "secret" !in said) { "Repeated the line: $said" }
        }
    }

    /** The credential of an account is read from its file alone, so one left in the environment adds none. */
    @Test
    fun `every account is a file, and an installation with none says so`() {
        assertEquals("sales", read(environment + credential, mapOf("sales" to second)).accounts.single().account.name)

        val failure = assertFailsWith<IllegalStateException> { read(environment + credential, emptyMap()) }
        assertTrue("telegram/main.env" in failure.message.orEmpty()) { "Did not say where: ${failure.message}" }
    }

    /** Passed over, either would be an account somebody configured and nothing reads. */
    @Test
    fun `a file outside the directory of a source read here stops the process, naming it`() {
        listOf("sales.env", "post/sales.env", "telegram/team/sales.env").forEach { path ->
            val failure = assertFailsWith<IllegalStateException>("$path was accepted") {
                listed(environment, mapOf("telegram/main.env" to main, path to second))
            }
            assertTrue(failure.message.orEmpty().startsWith("$path: ")) { "Did not name $path: ${failure.message}" }
        }
    }

    @Test
    fun `the directories are the list of accounts, and one that is not there lists none`(@TempDir directory: Path) {
        val names = listOf("sales.env", "ops.env", "account.env.example", "sales.env~", ".env")
        listOf("telegram", "post", ".hidden", "telegram/team").forEach { source ->
            directory.resolve(source).createDirectory()
            names.forEach { directory.resolve(source).resolve(it).writeText(second) }
        }
        directory.resolve("stray.env").writeText(second)

        assertEquals(
            listOf(
                "post/ops.env",
                "post/sales.env",
                "stray.env",
                "telegram/ops.env",
                "telegram/sales.env",
                "telegram/team/ops.env",
                "telegram/team/sales.env",
            ),
            accountFiles(directory).keys.toList(),
        )
        assertEquals(setOf(second), accountFiles(directory).values.toSet())
        assertEquals(emptyMap<String, String>(), accountFiles(directory.resolve("missing")))
    }

    /** A sign-in for a guessed account spends an attempt on the wrong one. */
    @Test
    fun `the account is named where there are several, and need not be where there is one`() {
        assertEquals("main", read().account(null).account.name)
        val two = read(files = mapOf("main" to main, "sales" to second))
        assertEquals("sales", two.account("sales").account.name)
        listOf(null, "third").forEach { name ->
            val failure = assertFailsWith<IllegalStateException> { two.account(name) }
            assertTrue("main, sales" in failure.message.orEmpty()) { "Did not list them: ${failure.message}" }
        }
    }
}
