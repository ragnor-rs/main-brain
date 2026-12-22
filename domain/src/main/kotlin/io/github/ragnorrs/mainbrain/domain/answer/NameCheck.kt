package io.github.ragnorrs.mainbrain.domain.answer

import io.github.ragnorrs.mainbrain.domain.Effort
import io.github.ragnorrs.mainbrain.domain.ModelOutcome
import io.github.ragnorrs.mainbrain.domain.ModelProvider
import io.github.ragnorrs.mainbrain.domain.ModelRequest

/**
 * People's names in a finished answer, put right after it is written.
 *
 * **A pass of its own because the instruction alone does not hold.** The naming rule every shape is
 * told asks for the stored name in the case its sentence needs, and the answering model mostly
 * complies. Where it does not, it copies a full name over as one block and leaves it in the
 * nominative, or renders a name into the answer's own script. Rewording the rule moved neither rate,
 * so the finished text is read once more with nothing else to attend to.
 *
 * **The model proposes and the code decides.** It writes no answer: it names a phrase and what the
 * phrase should be, and an edit is applied only where the difference is a name's ending or a name
 * going back to a stored form. So a poor reply can misname somebody and can change nothing else.
 */
class NameCheck(private val model: ModelProvider) {

    /**
     * [answer] with its names corrected, spending at most [room] output tokens.
     *
     * [stored] reads the names the material gives people, and is asked only where something in the
     * answer could need one.
     */
    suspend fun corrected(answer: Answer.Composed, room: Int, stored: suspend () -> Set<String>): Answer.Composed {
        val lines = answer.variants.flatMap { it.body }.mapNotNull { it.words() }.distinct()
        // Nothing declines in a text wholly in Latin script, and no name in it was rendered out of it.
        if (lines.none { line -> line.any { it.isLetter() && !NameForms.isLatin(it) } }) return answer
        val names = stored()
        val outcome = model.respond(
            ModelRequest(
                system = SYSTEM,
                prompt = prompt(lines, names),
                maxTokens = minOf(MAX_TOKENS, room),
                effort = Effort.LOW,
            ),
        )
        // Only a finished reply is read: a truncated one can end in half an edit.
        val edited = edited(lines, (outcome as? ModelOutcome.Answered)?.text.orEmpty(), names)
        return if (edited.isEmpty()) answer else answer.copy(variants = answer.variants.map { it.with(edited) })
    }

    /** Each line an accepted edit changed, by what it said before. */
    private fun edited(lines: List<String>, reply: String, stored: Set<String>): Map<String, String> {
        val current = lines.toMutableList()
        reply.lines().mapNotNull { EDIT.matchEntire(it.trim()) }.forEach { match ->
            val (number, written, corrected) = match.destructured
            val at = (number.toIntOrNull() ?: return@forEach) - 1
            val line = current.getOrNull(at) ?: return@forEach
            // Once and as whole words: a phrase found twice does not say which of the two is wrong.
            val found = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(written)}(?![\\p{L}\\p{N}])").findAll(line).toList()
            if (found.size == 1 && NameForms.permitted(written, corrected, stored)) {
                current[at] = line.replaceRange(found.single().range, corrected)
            }
        }
        return lines.zip(current).filter { (before, after) -> before != after }.toMap()
    }

    private fun Piece.words(): String? = when (this) {
        is Piece.Prose -> text
        is Piece.Cited -> claim.text
        is Piece.Heading -> text
    }.takeIf { it.isNotBlank() }

    private fun Variant.with(edited: Map<String, String>): Variant {
        val put = { text: String -> edited[text] ?: text }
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
        lines.forEachIndexed { index, line -> appendLine("${index + 1}: $line") }
    }

    private companion object {

        val EDIT = Regex("(\\d+): (.+?) => (.+)")

        /** Room for a line per name and for the thinking that counts against it. */
        const val MAX_TOKENS = 8_192

        val SYSTEM = """
            You proofread how people are named in a finished text. You change nothing else.

            You are given the names as they are stored and the text, one numbered line at a time.
            Read every line, find each place a person is named, and report the ones that are wrong
            in one of these two ways.

            1. The case is wrong. The text's language declines names, the name is written in that
               language's script, and it stands in a case its sentence does not call for. Look
               first for a full name left in the nominative: the person who was asked, told or
               given something, the person something came from, is about or belongs to. Work out
               what the verb, preposition or noun beside the name governs, and put every word of
               the name in that case, the given name and the surname alike. This holds for any
               person's name, stored or not. A word the language leaves unchanged stays unchanged,
               and a name that is the subject of its verb stays in the nominative.

            2. The name is not the stored one. A person on the list is written in another script
               than their stored name, or by a short or familiar form of it. Write the stored name
               instead. A stored name in a script the language does not decline is written exactly
               as stored, with no ending, wherever it stands. A stored name in the language's own
               script takes the case its place needs. Do this only where it is certain which stored
               person is meant: where two could be, or none is, leave the text as it is.

            Leave alone an account handle, an address, a link, the name of a company, a product or
            a place, and anything between quotation marks.

            Reply with one line for each correction and nothing else:

            <line number>: <phrase as written> => <phrase corrected>

            Copy the phrase from the line exactly, with a word or two beside the name so that the
            phrase stands only once in that line, and repeat those words unchanged in the corrected
            phrase. Where one line holds two wrong names, write two lines. Where nothing is wrong,
            reply with the one word: none
        """.trimIndent()
    }
}
