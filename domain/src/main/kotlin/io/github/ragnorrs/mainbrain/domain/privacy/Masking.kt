package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.ModelRequest
import io.github.ragnorrs.mainbrain.domain.record.withSecretsWithheldByLine

/**
 * What finds the people and the unknown words in a text, and puts marks in their place.
 *
 * One for the process. What a request's marks stand for is [Marks], which each call brings its own of.
 */
class Masking(private val people: KnownPeople, private val words: SafeWords) {

    /**
     * [request] as it may be sent, its marks added to [marks].
     *
     * Everything in it is read, this build's own wording along with the material: that wording passes
     * because its words are ordinary ones. So nothing has to say which part is which, and a caller that
     * forgets to cannot let stored text out. The system prompt alone is left, being constant text.
     *
     * **The question of a request that searches the open web is the exception**, and is sent as it was
     * typed: nobody can be searched for by a mark. It covers that range and nothing beside it.
     */
    suspend fun masked(request: ModelRequest, marks: Marks): ModelRequest {
        val seen = people.seenIn(listOfNotNull(request.shared, request.prompt))
        val legend = Legend()
        val shared = request.shared?.let { masked(it, seen, marks, legend) }
        val typed = request.typedAt?.takeIf { request.openWeb && it.last < request.prompt.length }
        val prompt = if (typed == null) {
            masked(request.prompt, seen, marks, legend)
        } else {
            masked(request.prompt.take(typed.first), seen, marks, legend) +
                request.prompt.substring(typed).withSecretsWithheldByLine() +
                masked(request.prompt.drop(typed.last + 1), seen, marks, legend)
        }
        return request.copy(
            system = "${request.system}\n\n${MarkRules.TEXT}",
            shared = shared,
            prompt = prompt + legend.written(marks),
            typedAt = null,
        )
    }

    /** [texts] of a later turn as they may be sent, under the marks the exchange already has. */
    suspend fun masked(texts: List<String>, marks: Marks): List<String> {
        val seen = people.seenIn(texts)
        return texts.map { text ->
            val legend = Legend()
            masked(text, seen, marks, legend) + legend.written(marks)
        }
    }

    private fun masked(text: String, seen: PeopleSeen, marks: Marks, legend: Legend): String {
        val clean = text.withSecretsWithheldByLine()
        val places = Places()
        Mark.PATTERN.findAll(clean).forEach { found ->
            places.take(found.range) { marks.of(MarkKind.WORD, found.value, found.value) }
        }
        Contactables(seen.phones).reachedIn(clean).forEach { found ->
            places.take(found.range) { marks.of(found.kind, found.key, clean.substring(found.range)) }
        }
        seen.mentionsIn(clean).forEach { mention ->
            places.take(mention.range) {
                if (mention.among.isNotEmpty()) legend.add(mention)
                marks.of(mention.key, mention.name, mention.part, mention.cases, clean.substring(mention.range))
            }
        }
        words.hiddenIn(clean, places.taken).forEach { range ->
            places.take(range) { clean.substring(range).let { marks.of(MarkKind.WORD, it, it) } }
        }
        return places.replacedIn(clean)
    }
}

/** What is to be replaced in one text. Marks are issued in the order they stand, not as they are found. */
private class Places {

    private val found = mutableListOf<Pair<IntRange, () -> String>>()

    val taken: List<IntRange> get() = found.map { it.first }

    /** Replace [range], unless something found earlier already covers a part of it. */
    fun take(range: IntRange, mark: () -> String) {
        if (found.none { (other, _) -> range.first <= other.last && other.first <= range.last }) found += range to mark
    }

    fun replacedIn(text: String): String = buildString {
        var from = 0
        found.sortedBy { it.first.first }.forEach { (range, mark) ->
            append(text, from, range.first).append(mark())
            from = range.last + 1
        }
        append(text, from, text.length)
    }
}

/** Which marks may each be one of several people, said once at the end of what is sent. */
private class Legend {

    private val unclear = LinkedHashMap<String, List<String>>()

    fun add(mention: Mention) {
        unclear[mention.key] = mention.among
    }

    fun written(marks: Marks): String = unclear.mapNotNull { (key, among) ->
        val named = among.mapNotNull(marks::given)
        marks.given(key)?.takeIf { named.isNotEmpty() }?.let { "\n$it may be ${named.joinToString(" or ")}." }
    }.joinToString("")
}

/** What the model is told of marks, the same in every request so that what is cached stays the same. */
internal object MarkRules {

    val TEXT = """
        Some words in what you are given are replaced by marks in square brackets that open with a
        letter: [N1] is a person, [E1] an email address, [T1] a telephone number, [L1] a link or
        somebody's handle, which counts as a link wherever you are told about links, and [W1] a word
        withheld because it may be a name: a person, a company, a place, or only a rare word. One mark
        is one and the same thing wherever it stands. [N1 given] and [N1 family] are the given name and
        the surname of the person [N1]. The real words are put back into your answer before anybody
        reads it, so write a mark exactly where the word itself would stand, keep it whole, and never
        mention marks, explain them, or say that something is hidden.

        A mark is not a reference to material: those hold a number alone. Copy a mark as it is wherever
        you are asked to copy a name, a label or a line. Use no mark you were not given.

        In a language with cases, a sentence of your own must say the case of every person's mark,
        because the name is put back in the case the mark names and a mark that names none is put back
        in the nominative. So [N1] stands only where the person is the subject. Everywhere else, after
        a preposition, as an object, or as whose something is, write [N1:gen], [N1:dat], [N1:acc],
        [N1:ins] or [N1:loc], and the same after a part, as in [N1 given:dat]: "a letter from [N1:gen]
        to [N2:dat]", "the number of [N1:gen]", "agreed with [N2:ins]". Before you finish, look at each
        person's mark once more for its case. In a language with no cases leave the case out.

        A withheld word such as [W1] takes no case. It is put back in the very form it had where you
        read it, so build your sentence to need that form.
    """.trimIndent()
}
