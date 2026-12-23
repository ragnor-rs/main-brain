package io.github.ragnorrs.mainbrain.domain.record

// The secrets a message announces in words, as `Secrets.kt` has those recognised by their shape.

/** Quotes a value may be wrapped in, which are not part of it. */
private const val QUOTES = "\"'`\u00AB\u00BB\u201C\u201D\u201E"

/** A colon or an equals sign after the word, over whatever emphasis or quoting surrounds the word. */
private val MARK =
    Regex("(?:[ \\t]*[/|][ \\t]*\\p{L}+)?[*_~$QUOTES]*[ \\t]*(?:=>|[:=]+)(?!//)(?:[*_~]+(?=\\s))?")

/** Nothing after the word that would make it part of a longer one, as in a link or a compound. */
private val WORD_ENDS = Regex("[*_~$QUOTES]*,?(?:\\s|$)")

/** One piece of a line: something quoted, spaces and all, or a run with no space in it. */
private val PIECE = "(?=[\\s,.;)}\\]]|$)".let { closed ->
    val quoted = "\"[^\"]+\"$closed|'[^']+'$closed|`[^`]+`"
    Regex("$quoted|\u00AB[^\u00BB]+\u00BB|[\u201C\u201E][^\u201C\u201D]+[\u201C\u201D]|\\S+")
}

/** What stands between a word and its value in a sentence: a dash, or a verb. */
private val DASHES = setOf("-", "\u2013", "\u2014")
private val LINKS = setOf("is", "\u044D\u0442\u043E")

private const val SHORTEST_PASSWORD = 4
private const val SHORTEST_IN_A_SENTENCE = 6
private const val SHORTEST_KEY = 8
private const val LONGER_THAN_A_WORD = 16

/** How far a value is looked for: in pieces after a mark or in a sentence, and in lines below. */
private const val PIECES_AFTER_MARK = 3
private const val PIECES_IN_SENTENCE = 8
private const val LINES_BELOW = 2

/** No line is read further than this, so a long one costs no more than a short one. */
private const val LINE_READ = 400

/** A piece of a line at [range] in the text, without its wrapping; [raw] is with it. */
private class Piece(val raw: String, val range: IntRange, val value: String) {
    val quoted = raw.length > 2 && raw.first() in QUOTES && raw.last() in QUOTES

    /** Whether it names what comes next. Not one that merely ends in `=`, as an encoded key does. */
    val label = !quoted && (value == "=" || value.trimEnd('*', '_', '~').endsWith(':'))
    val saysOutright = label || value in DASHES
    val endsSentence = raw.last() in ".!?;"

    /** Whether nothing goes on from it, so that it is a value rather than how a sentence starts. */
    fun standsAlone(next: Piece?) = quoted || next == null || next.label || raw.last() in ".,;)"
}

/**
 * Secrets recognised by the word before them, which is any of [group] in `secret-words.txt`.
 *
 * What follows the word is read as people lay it out: after a colon, in a sentence, or alone on
 * one of the next lines, two of them because a login and its password are sent that way.
 *
 * @property looksRight whether a value is of the kind these words announce.
 * @property alone whether a value standing alone after a mark is one, whatever it looks like.
 * @property needsMark whether the words mean too many other things to count without a mark.
 * @property wholeLine whether the value is everything to the end of its line.
 */
internal class Announcer(
    group: String,
    private val looksRight: (String) -> Boolean,
    private val alone: Boolean = true,
    private val needsMark: Boolean = false,
    private val wholeLine: Boolean = false,
) {
    private val words = wordsOf(group)

    fun secretsIn(text: String): List<IntRange> =
        words.findAll(text).flatMap { after(text, it.range.last + 1) }.toList()

    private fun after(text: String, end: Int): List<IntRange> {
        val mark = MARK.matchAt(text, end)
        val line = text.lineFrom(end)
        return when {
            mark != null -> marked(text, mark.range.last + 1)
            needsMark || WORD_ENDS.matchAt(text, end) == null -> emptyList()
            line.isEmpty() -> below(text, end, said = false)
            else -> spoken(text, line)
        }
    }

    /** Said outright: the value is what follows on the line, or it is on the lines below. */
    private fun marked(text: String, from: Int): List<IntRange> {
        val line = text.lineFrom(from)
        return if (line.isEmpty()) below(text, from, said = true) else valuesIn(line)
    }

    private fun valuesIn(line: List<Piece>): List<IntRange> {
        if (wholeLine) return listOf(line.first().range.first..line.last().range.last)
        val first = line.first()
        val given = alone && first.standsAlone(line.getOrNull(1)) && first.value.couldBeSecret()
        val upToNextLabel = line.take(1) + line.drop(1).takeWhile { !it.label }
        return upToNextLabel.take(PIECES_AFTER_MARK)
            .filterIndexed { index, piece -> (index == 0 && given) || piece.value.fits() }
            .map { it.range }
    }

    /**
     * In a sentence, up to its end: a colon or a dash further on says the value outright, and
     * without one it is the first piece that looks like it.
     */
    private fun spoken(text: String, line: List<Piece>): List<IntRange> {
        val end = line.indexOfFirst { it.endsSentence }.let { if (it < 0) line.size else it + 1 }
        val sentence = line.take(minOf(end, PIECES_IN_SENTENCE))
        val found = sentence.indices.firstOrNull { sentence[it].saysOutright || isValue(sentence, it) }
        return found?.let { sentence[it] }?.let { piece ->
            if (piece.saysOutright) marked(text, piece.range.last + 1) else listOf(piece.range)
        }.orEmpty()
    }

    private fun isValue(sentence: List<Piece>, index: Int): Boolean {
        val value = sentence[index].value
        val beside = index == 0 || sentence[index - 1].value.lowercase() in LINKS
        return !value.isAddress() && if (beside) value.fits() else value.standsOut()
    }

    /** The next lines with anything on them, each read only where the value is all it holds. */
    private fun below(text: String, from: Int, said: Boolean): List<IntRange> {
        val lines = text.linesBelow(from).take(LINES_BELOW).toList()
        val first = lines.firstOrNull().orEmpty()
        return when {
            first.isEmpty() -> emptyList()
            said && (wholeLine || first.size > 1) -> valuesIn(first)
            else -> lines.takeWhile { it.size == 1 }.flatMapIndexed { index, line ->
                if (said && index == 0) valuesIn(line) else line.filter { it.value.fits() }.map { it.range }
            }
        }
    }

    private fun String.fits() = couldBeSecret() && looksRight(this)

    private fun String.standsOut() = alone && length >= SHORTEST_IN_A_SENTENCE && mixesLettersAndDigits() && fits()
}

internal val ANNOUNCERS = listOf(
    Announcer("password", String::looksChosen),
    Announcer("short", String::looksChosen, needsMark = true),
    Announcer("phrase", String::looksChosen, wholeLine = true),
    Announcer("key", String::looksGenerated, alone = false),
)

/** The pieces from [from] to the end of its line. */
private fun String.lineFrom(from: Int): List<Piece> {
    val end = indexOf('\n', from).let { if (it < 0) length else it }.coerceAtMost(from + LINE_READ)
    return PIECE.findAll(substring(from, end)).mapNotNull { pieceOf(it.value, from + it.range.first) }.toList()
}

/** The lines after the one [from] is on that hold anything. */
private fun String.linesBelow(from: Int): Sequence<List<Piece>> =
    generateSequence(indexOf('\n', from)) { indexOf('\n', it + 1) }
        .takeWhile { it >= 0 }
        .map { lineFrom(it + 1) }
        .filter { it.isNotEmpty() }

private fun pieceOf(raw: String, at: Int): Piece? {
    val value = raw.trimStart { it in "$QUOTES*(" }
    val start = raw.length - value.length
    val closers = "$QUOTES.,;)}]" + if (raw.startsWith("*")) "*" else ""
    val trimmed = value.trimEnd { it in closers }
    return if (trimmed.isEmpty()) null else Piece(raw, at + start until at + start + trimmed.length, trimmed)
}

private fun String.couldBeSecret() = length >= SHORTEST_PASSWORD && "://" !in this && HIDDEN !in this

/** A site or a mailbox, which a sentence about a password names beside it. */
private fun String.isAddress() = ADDRESS.matches(this)

private val ADDRESS = anyCase("(?:[^\\s@]+@)?(?:[a-z0-9-]+\\.)+[a-z]{2,}(?:/\\S*)?")

/**
 * Whether a person might have chosen this as a password: letters with digits, digits alone, or a
 * symbol no word carries. An ordinary word is not one, so a sentence *about* a password is left
 * as it was written.
 */
private fun String.looksChosen(): Boolean =
    mixesLettersAndDigits() || all(Char::isDigit) || dropLast(1).any { it in "!@#$%^&*+=_~|" }

/** Letters with digits, or a run too long and too mixed in case to be a word. */
private fun String.looksGenerated(): Boolean =
    (length >= SHORTEST_KEY && mixesLettersAndDigits()) ||
        (length >= LONGER_THAN_A_WORD && any(Char::isLowerCase) && drop(1).any(Char::isUpperCase))

/**
 * The words of one group in `secret-words.txt`, as one pattern. A number or another word joined by
 * `_` may follow, which is how several accounts and a settings file name theirs.
 */
private fun wordsOf(group: String): Regex {
    val stream = requireNotNull(object {}.javaClass.getResourceAsStream("/secret-words.txt")) {
        "secret-words.txt is not on the class path, so nothing said to be a secret would be recognised."
    }
    val words = stream.bufferedReader().useLines { lines ->
        lines.filter { it.startsWith("$group ") }.map { it.removePrefix("$group ").trim() }.toList()
    }
    val any = words.joinToString("|") { word ->
        word.removePrefix("=").replace(" ", "[ _-]?") + if (word.startsWith("=")) "" else "\\p{L}*"
    }
    return anyCase("(?<![\\p{L}\\p{N}])(?:$any)(?:_?[0-9]{1,3}(?![0-9])|_\\p{L}+)*(?![\\p{L}\\p{N}])")
}
