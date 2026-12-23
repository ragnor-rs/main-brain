package io.github.ragnorrs.mainbrain.domain.answer

import io.github.ragnorrs.mainbrain.domain.Effort
import io.github.ragnorrs.mainbrain.domain.ModelOutcome
import io.github.ragnorrs.mainbrain.domain.ModelProvider
import io.github.ragnorrs.mainbrain.domain.ModelRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * People's names in a finished answer, put right after it is written.
 *
 * **A pass of its own because the instruction alone does not hold.** The naming rule every shape is
 * told asks for the stored name in the case its sentence needs, and the answering model mostly
 * complies. Where it does not, it copies a full name over as one block and leaves it in the
 * nominative, or renders a name into the answer's own script. Rewording the rule moved neither rate,
 * so the finished text is read once more with nothing else to attend to.
 *
 * **It lists every name rather than the wrong ones.** Asked only for what is wrong, the model passes
 * over in one reading what it reports in the next. Listing each name with whose it is and the case
 * its place calls for makes both a thing it has to settle before it says what the name should be.
 *
 * **It is asked twice at once, and an edit from either reply is taken.** What goes wrong in a reply is
 * nearly always a name passed over or taken for right, and the same request asked again catches it.
 *
 * **The model proposes and the code decides.** It writes no answer, and an edit is applied only where
 * the difference is a name's ending or a name going back to a stored form. A stored name that does not
 * decline is written by the code, whatever form of it the model gave. So the most a poor reply does is
 * misname somebody, or take a capitalised word standing before a name for part of it.
 */
class NameCheck(private val model: ModelProvider) {

    /**
     * [answer] with its names corrected, spending at most [room] output tokens over both readings.
     *
     * [stored] reads the names the material gives people, and is asked only where something in the
     * answer could need one.
     */
    suspend fun corrected(answer: Answer.Composed, room: Int, stored: suspend () -> Set<String>): Answer.Composed {
        val lines = answer.variants.flatMap { it.body }.mapNotNull { it.words() }.distinct()
        // Nothing declines in a text wholly in Latin script, and no name in it was rendered out of it.
        val declines = lines.any { line -> line.any { it.isLetter() && !NameForms.isLatin(it) } }
        if (!declines || room / READINGS < Budget.FLOOR) return answer
        val names = stored()
        val request = ModelRequest(
            system = SYSTEM,
            prompt = prompt(lines, names),
            maxTokens = minOf(MAX_TOKENS, room / READINGS),
            effort = Effort.MEDIUM,
        )
        val outcomes = coroutineScope { List(READINGS) { async { model.respond(request) } }.awaitAll() }
        // Only a finished reply is read: a truncated one can end in half an edit.
        val edited = edited(lines, outcomes.mapNotNull { (it as? ModelOutcome.Answered)?.text }, names)
        return if (edited.isEmpty()) answer else answer.copy(variants = answer.variants.map { it.with(edited) })
    }

    /** Each line an accepted edit changed, by what it said before. */
    private fun edited(lines: List<String>, replies: List<String>, stored: Set<String>): Map<String, String> {
        val listed = replies.map { reply ->
            reply.lines().mapNotNull { listing(it.trim(), stored) }.groupBy { it.line }
        }
        return lines.mapIndexedNotNull { index, line ->
            val edits = listed.flatMap { names -> placed(line, names[label(index)].orEmpty()).entries }
            val wanted = edits.filter { (at, name) ->
                // The name may stand there whole already, the reply having listed the front of it.
                val stands = line.startsWith(name, at.first) && name.length > at.last - at.first
                !stands && !halves(line, at, name)
            }
            val changed = apart(wanted)
                .fold(line) { text, (at, name) -> text.replaceRange(at, name).replace("$name ($name)", name) }
            (line to changed).takeIf { changed != line }
        }.toMap()
    }

    /**
     * Whether what stands at [at] may be half of a name, which [name] would then say in full beside
     * its other half. A capitalised neighbour is taken for that half: it can be in any spelling, so
     * nothing tells it from another word, and a name left as it was is the smaller mistake.
     */
    private fun halves(line: String, at: IntRange, name: String): Boolean {
        val before = line.take(at.first).takeIf { it.endsWith(' ') }.orEmpty().trimEnd()
            .takeLastWhile { it.isLetter() }
        val after = line.drop(at.last + 1).takeIf { it.startsWith(' ') }.orEmpty().trimStart()
        return name.count { it == ' ' } > line.substring(at).count { it == ' ' } &&
            listOf(before, after).any { it.firstOrNull()?.isUpperCase() == true }
    }

    /**
     * [edits] with one for each place, last place first.
     *
     * Where two replies take one place differently the longer name is kept, since it holds the shorter,
     * and of two the same length the first.
     */
    private fun apart(edits: List<Map.Entry<IntRange, String>>): List<Map.Entry<IntRange, String>> =
        edits.sortedByDescending { it.key.last - it.key.first }
            .fold(emptyList<Map.Entry<IntRange, String>>()) { kept, edit ->
                val free = kept.none { it.key.first <= edit.key.last && edit.key.first <= it.key.last }
                if (free) kept + edit else kept
            }
            .sortedByDescending { it.key.first }

    /** One place the reply lists: the name [written] on a [line], and what may stand there instead. */
    private data class Listing(val line: Int, val written: String, val settled: String?)

    private fun listing(text: String, stored: Set<String>): Listing? {
        val (number, written, rest) = LISTING.matchEntire(text)?.destructured ?: return null
        val correct = rest.substringAfterLast(BETWEEN)
        // Matched whole rather than split off, since a stored name may hold the mark between two parts.
        val person = stored.filter { rest.startsWith(it + BETWEEN) }.maxByOrNull { it.length }
        return number.toIntOrNull()?.let { Listing(it, written, NameForms.settled(written, correct, person)) }
    }

    /**
     * Where on [line] each accepted name goes.
     *
     * A name standing more than once is told apart by order, which holds only where the reply lists it
     * as often as it stands. Anywhere else nothing says which place was meant, and all are left.
     */
    private fun placed(line: String, names: List<Listing>): Map<IntRange, String> {
        val found = names.map { it.written }.distinct().associateWith { standing(it, line) }
        return names.groupBy { it.written }.flatMap { (written, listings) ->
            // A given name inside a full one listed apart is part of that one and no place of its own.
            val within = found.filterKeys { it.length > written.length }.values.flatten()
            val own = found.getValue(written)
                .filter { at -> within.none { at.first >= it.first && at.last <= it.last } }
            if (own.size == listings.size) own.zip(listings) else emptyList()
        }.mapNotNull { (at, listing) -> listing.settled?.let { at to it } }.toMap()
    }

    /** Every place [name] stands on [line] as whole words. */
    private fun standing(name: String, line: String): List<IntRange> =
        Regex("(?<![\\p{L}\\p{N}])${Regex.escape(name)}(?![\\p{L}\\p{N}])").findAll(line).map { it.range }.toList()

    private fun Piece.words(): String? = when (this) {
        is Piece.Prose -> text
        is Piece.Cited -> claim.text
        is Piece.Heading -> text
    }.trim().takeIf { it.isNotEmpty() }

    private fun Variant.with(edited: Map<String, String>): Variant {
        // By what the line says, since the prose and the body keep the blanks around one differently.
        val put = { text: String -> edited[text.trim()]?.let { text.replace(text.trim(), it) } ?: text }
        val restated = { claim: Claim -> claim.copy(text = put(claim.text)) }
        return copy(
            prose = prose.lines().joinToString("\n", transform = put),
            claims = claims.map(restated),
            body = body.map { piece ->
                when (piece) {
                    is Piece.Prose -> Piece.Prose(put(piece.text))
                    is Piece.Cited -> Piece.Cited(restated(piece.claim))
                    is Piece.Heading -> Piece.Heading(put(piece.text))
                }
            },
        )
    }

    private fun prompt(lines: List<String>, stored: Set<String>): String = buildString {
        appendLine("Stored names:")
        stored.sorted().forEach { appendLine("- $it") }
        appendLine()
        appendLine("Text:")
        lines.forEachIndexed { index, line -> appendLine("${label(index)}: $line") }
    }

    private companion object {

        const val BETWEEN = " | "
        val LISTING = Regex("(\\d+): *(\\S.*?) +\\| +(.+)")

        /**
         * What the line at [index] is called. Out of order, because a model given lines numbered in
         * turn counts them instead of copying the number, and a miscount puts a name on another line.
         */
        fun label(index: Int): Int = LABELS + index * STEP % SPREAD + index / SPREAD * SPREAD

        /** Three digits each; the step shares no factor with the spread, so no two lines share one. */
        const val LABELS = 100
        const val SPREAD = 900
        const val STEP = 377

        /** How many times one text is read. */
        const val READINGS = 2

        /** Room for a line per name and for the thinking that counts against it. */
        const val MAX_TOKENS = 8_192

        val SYSTEM = """
            You proofread how people are named in a finished text. You change nothing else.

            You are given the names as they are stored and the text. Each line of the text opens with a
            number of its own; the numbers are in no order, so copy a line's number and never count.
            Go through the text line by line and list every place where a person is named in the
            script of the text's own language, whether it is right or wrong: a full name, a given
            name alone, a surname alone, a short or familiar form. Skip none, and skip no line. A name
            in another script than the text's is listed only where it is not written as a stored name is.

            Reply with one line for each place, in the order the places stand in the text, and nothing
            else. Each has four parts:

            <number>: <written> | <stored> | <case> | <correct>

            <number> is the one the line holding the name opens with, copied from it.

            <written> is the name exactly as the line has it, with no word beside it.

            <stored> is the stored name of the person meant, copied exactly from the list. Compare
            across scripts: a stored name in another script may be written in the text by its sound,
            or by a short or familiar form of its given name. Where two stored people could be meant,
            or none is, write a hyphen.

            <case> is the case the place calls for, whatever case the name now stands in. Work it out
            from the verb, preposition or noun that governs the name. The second of two names joined
            by a conjunction takes the same case as the first. The subject of a verb is nominative.
            A name right after a preposition is never nominative, even where the two people act
            together and the verb is plural: in "A with B came", B takes the case "with" governs.

            <correct> is the name as that place should have it. Where the stored name is in another
            script than the text's, it is the stored name, letter for letter, with no ending.
            Otherwise it is the name in the case you gave, every word of it, the given name and the
            surname alike: the stored name where there is one, and the written name where there is a
            hyphen. It is often the same as <written>.

            Leave out an account handle, an address, a link, the name of a company, a product or a
            place, and anything between quotation marks. Where there is no place to list, reply with
            the one word: none
        """.trimIndent()
    }
}
