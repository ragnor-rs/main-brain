package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.Languages
import io.github.ragnorrs.mainbrain.domain.language.NameCase
import io.github.ragnorrs.mainbrain.domain.record.WITHHELD

/**
 * The marks of one request, or of one exchange of turns, and what each stands for.
 *
 * Numbers follow first appearance and are only ever added to, so two requests that open with the same
 * text open with the same marks and the provider's cache still holds.
 */
class Marks(private val languages: Languages, kept: KeptMarks = KeptMarks()) {

    private val numbers = mutableMapOf<Pair<MarkKind, String>, Int>()
    private val shown = LinkedHashMap(kept.shown)
    private val people = LinkedHashMap(kept.people)
    private val used = mutableMapOf<MarkKind, Int>()

    /** How many marks came back that were never issued, each of them withheld. */
    var unissued: Int = 0
        private set

    /** The mark for [text], which is [key] whoever writes it and however. */
    fun of(kind: MarkKind, key: String, text: String): String = issue(Mark(kind, number(kind, key)), text)

    /**
     * The mark for a mention of somebody, written [text] and stored as [name].
     *
     * Of several spellings one mark stands for, the stored one is put back, since that is the label a
     * reply is asked to copy.
     */
    fun of(key: String, name: PersonName, part: NamePart?, cases: List<NameCase>, text: String): String {
        val number = number(MarkKind.PERSON, key)
        people.putIfAbsent(number, name)
        val mark = Mark(MarkKind.PERSON, number, part, cases)
        if (cases.isEmpty() && text == name.written(part, NameCase.NOMINATIVE, languages)) shown[mark.written] = text
        return issue(mark, text)
    }

    /** The mark [key] was given, or null where nothing here has mentioned them. */
    fun given(key: String): String? = numbers[MarkKind.PERSON to key]?.let { Mark(MarkKind.PERSON, it).written }

    /**
     * [text] with every mark replaced by what it stands for, and a source's name that only looks like one
     * left as it is. [loose] forgives a lost bracket, and what is not [final] is seen again whole, so a
     * mark nobody issued is not counted in it.
     */
    fun restored(text: String, loose: Boolean = false, final: Boolean = true): String {
        val before = unissued
        val whole = restoredAround(text, ::standsFor) { between ->
            val apart = Mark.JOINED.replace(between) { it.value.replace(BETWEEN, "], [") }
            (if (loose) Mark.LOOSE else Mark.PATTERN).replace(apart) { found ->
                standsFor(Mark.of(found)) ?: WITHHELD.also { unissued++ }
            }
        }
        if (!final) unissued = before
        return whole
    }

    /** What was replaced and what came back unissued since this was last asked. */
    fun counted(): Counted {
        val counted = Counted(MarkKind.entries.associateWith { used[it] ?: 0 }, unissued)
        used.clear()
        unissued = 0
        return counted
    }

    /** What has to outlive this process for a reply to be restored by another. */
    fun kept(): KeptMarks = KeptMarks(shown.toMap(), people.toMap())

    private fun issue(mark: Mark, text: String): String {
        used.merge(mark.kind, 1, Int::plus)
        shown.putIfAbsent(mark.written, text)
        return mark.written
    }

    private fun number(kind: MarkKind, key: String): Int =
        numbers.getOrPut(kind to key) { numbers.keys.count { it.first == kind } + 1 }

    /**
     * The spelling the request showed, where the mark came back as it went out, because what reads a
     * reply compares a label with the one it sent. Otherwise the stored name in the case asked for.
     */
    private fun standsFor(mark: Mark): String? {
        val exact = shown[mark.written] ?: shown[mark.copy(part = null, cases = emptyList()).written]
            .takeIf { mark.kind != MarkKind.PERSON }
        return exact ?: people[mark.number]?.takeIf { mark.kind == MarkKind.PERSON }?.let { named(it, mark) }
    }

    private fun named(name: PersonName, mark: Mark): String {
        val case = mark.cases.firstOrNull() ?: NameCase.NOMINATIVE
        val sent = shown.entries.firstOrNull { (written, _) ->
            val other = Mark.PATTERN.matchEntire(written)?.let(Mark::of)
            other != null && other.kind == mark.kind && other.number == mark.number &&
                other.part == mark.part && case in other.cases
        }
        return sent?.value ?: name.written(mark.part, case, languages)
    }
}

private val BETWEEN = Regex("\\s*[,;]\\s*")

private fun restoredAround(text: String, issued: (Mark) -> String?, between: (String) -> String): String {
    val restored = StringBuilder()
    var from = 0
    Mark.SOURCE_NAME.findAll(text).forEach { source ->
        restored.append(between(text.substring(from, source.range.first)))
        restored.append('[').append(sourceName(source.groupValues[1], issued)).append(']')
        from = source.range.last + 1
    }
    return restored.append(between(text.substring(from))).toString()
}

private fun sourceName(name: String, issued: (Mark) -> String?): String {
    val names = name.split(BETWEEN).map { part -> Mark.EXACT.matchEntire(part.trim())?.let(Mark::of)?.let(issued) }
    return if (null in names) name else names.joinToString(", ")
}

/** The whole of a reply restored, without what is left of a mark it was cut off inside. */
internal fun Marks.restoredReply(text: String): String = restored(text.replace(Mark.CUT, ""))

/** What a set of marks stands for, in a shape a store can hold. */
data class KeptMarks(
    val shown: Map<String, String> = emptyMap(),
    val people: Map<Int, PersonName> = emptyMap(),
)

/**
 * A reply restored while it is being written.
 *
 * Only a tail that could still open a mark, or name a source, is held back, so a reader never sees half
 * of one and waits for nothing else.
 */
class StreamedMarks(private val marks: Marks, private val written: (String) -> Unit) {

    private var held = ""

    fun feed(piece: String) {
        val text = held + piece
        held = Mark.OPENING.find(text)?.value.orEmpty()
        send(text.dropLast(held.length))
    }

    /** Send what is held, once nothing more is coming, but never what is left of a mark. */
    fun flush() {
        send(held.replace(Mark.CUT, ""))
        held = ""
    }

    private fun send(text: String) {
        if (text.isNotEmpty()) written(marks.restored(text, final = false))
    }
}
