package com.vivenotes.ai

import com.vivenotes.ink.InkBounds
import kotlin.math.abs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class InkWord(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val strokeIds: List<String>,
    // Keep the wire name used by existing on-device recognition caches.
    @SerialName("replaceable") val wholeStrokeBounds: Boolean,
    val sourceHash: String? = null,
    val punctuatedToken: String? = null,
    val confidence: Float? = null,
    /**
     * Other ways to read the same ink, each one or more space-separated words: the pieces the
     * recognizer read it as, a split at a gap in the strokes, the thinner rendering's reading and
     * the word joined with a close neighbour. If one of them is spelled correctly, so may the ink be.
     */
    val alternatives: List<String> = emptyList(),
    /** The recognizer's score for each character of [text]. */
    val characterScores: List<Float>? = null,
)

internal data class WordStrokes(val bounds: InkBounds, val ids: List<String>, val sourceHash: String? = null)

private val proseToken = Regex("""[("'“‘]*([A-Za-z]+(?:['’][A-Za-z]+)*)[,.!?:;)"'”’]*""")

private val nonspace = Regex("""\S+""")

// The recognizer can read a comma with no space after it ("things,until"). Periods stay joined so
// that addresses and abbreviations are skipped rather than taken apart.
private val runOnComma = Regex("""(?<=[A-Za-z][,;])(?=[A-Za-z])""")

/** One piece of a reading, in offsets of the trimmed text. [letters] is null when it is not prose. */
private class Token(val range: IntRange, val letters: IntRange?) {
    /** What the ink under it should be: its letters, or all of it when it is not a word. */
    val content: IntRange get() = letters ?: range
}

private fun tokens(text: String): List<Token> = buildList {
    for (match in nonspace.findAll(text)) {
        var start = 0
        val ends = runOnComma.findAll(match.value).map { it.range.first }.toList() + match.value.length
        for (end in ends) {
            val piece = match.value.substring(start, end)
            val offset = match.range.first + start
            val letters = proseToken.matchEntire(piece)?.groups?.get(1)?.range
            add(Token(offset until offset + piece.length, letters?.let { (it.first + offset)..(it.last + offset) }))
            start = end
        }
    }
}

/** A reading laid over the region it was rendered from. Its character spans tile the raster. */
private class Strip(
    val text: String,
    private val start: Int,
    private val edges: List<Float>,
    private val scores: List<Float>,
    private val left: Float,
    private val width: Float,
) {
    val tokens = tokens(text)

    fun x(edge: Int) = left + edges[edge] * width
    fun score(index: Int) = scores[start + index]
    fun spelled(indices: Iterable<Int>) = indices.joinToString("") { text[it].toString() }
    fun width(indices: IntRange) = x(indices.last + 1) - x(indices.first)

    /** How much of [from]..[to] lies over the characters in [indices]. */
    fun over(indices: IntRange, from: Float, to: Float) =
        (minOf(to, x(indices.last + 1)) - maxOf(from, x(indices.first))).coerceAtLeast(0f)

    companion object {
        fun of(bounds: InkBounds, reading: TextRecognitionResult): Strip? {
            val text = reading.text.trim()
            if (text.isEmpty() || reading.edges.size != text.length + 1 || reading.scores.size != reading.text.length) return null
            val margin = (bounds.bottom - bounds.top).coerceAtLeast(1f) * HandwritingRecognizer.QUIET_MARGIN_FRACTION
            return Strip(text, reading.text.indexOf(text), reading.edges, reading.scores,
                bounds.left - margin, bounds.right - bounds.left + 2 * margin)
        }
    }
}

/**
 * Words whose ink can be named: the reading's character positions are laid over the gap-separated
 * stroke groups, and each word keeps the groups under its letters.
 *
 * Handwriting spacing and the recognizer's spaces disagree in both directions, so the two are
 * matched word by word rather than by count. A comma written apart is not part of its word. Pieces
 * the recognizer read inside one stroke group are one word, and a word over two groups keeps the
 * split as an alternative reading. A doubtful word is skipped on its own; the rest of the line is
 * still checked.
 */
internal fun spellingWords(
    bounds: InkBounds,
    ink: List<WordStrokes>,
    reading: TextRecognitionResult,
    alternate: TextRecognitionResult?,
): List<InkWord> {
    val strip = Strip.of(bounds, reading) ?: return emptyList()
    if (strip.text.any { it in "=×÷^{}" }) return emptyList()
    val tokens = strip.tokens
    val owned = Array(tokens.size) { mutableListOf<Int>() }
    // Set where the recognizer split one stroke group into several pieces.
    val sameWordAsPrevious = BooleanArray(tokens.size)
    for ((g, group) in ink.withIndex()) {
        val from = group.bounds.left
        val to = group.bounds.right
        val width = (to - from).coerceAtLeast(1f)
        fun letters(t: Int) = strip.over(tokens[t].content, from, to)
        fun marks(t: Int) = strip.over(tokens[t].range, from, to) - letters(t)
        val owners = tokens.indices.filter { t ->
            val overlap = letters(t)
            overlap > 0f && overlap >= marks(t) &&
                (overlap >= 0.5f * strip.width(tokens[t].content) || overlap >= 0.25f * width)
        }.ifEmpty {
            // Nothing is clearly under it: a stray mark, or punctuation written apart from its word.
            val t = tokens.indices.maxByOrNull { strip.over(tokens[it].range, from, to) }
            if (t == null || letters(t) <= 0f || letters(t) < marks(t)) emptyList() else listOf(t)
        }
        owners.forEach { owned[it] += g }
        if (owners.size > 1) for (t in owners.first() + 1..owners.last()) sameWordAsPrevious[t] = true
    }

    val other = alternate?.let { Strip.of(bounds, it) }
    val words = mutableListOf<InkWord>()
    var first = 0
    while (first < tokens.size) {
        var last = first
        while (last + 1 < tokens.size && sameWordAsPrevious[last + 1]) last++
        word(strip, first..last, owned, ink, bounds, other)?.let(words::add)
        first = last + 1
    }
    return words
}

private fun word(
    strip: Strip,
    span: IntRange,
    owned: Array<MutableList<Int>>,
    ink: List<WordStrokes>,
    bounds: InkBounds,
    other: Strip?,
): InkWord? {
    val members = strip.tokens.slice(span)
    if (members.any { it.letters == null }) return null
    val groups = span.flatMap { owned[it] }.distinct().sorted()
    if (groups.isEmpty()) return null
    val letters = members.flatMap { it.letters!! }
    val text = strip.spelled(letters)
    if (text.length !in 2..32 || text.drop(1).any(Char::isUpperCase)) return null
    val scores = letters.map(strip::score)
    val confidence = scores.average()
    if (confidence < 0.90) return null

    val box = ink.union(groups)
    val from = strip.x(letters.first())
    val to = strip.x(letters.last() + 1)
    val left = maxOf(from, box.left)
    val right = minOf(to, box.right)
    // The optical letters and the strokes have to describe the same stretch of ink.
    if (right - left < (box.right - box.left) * 0.72f) return null
    // Punctuation drawn inside the word's strokes narrows the box to the letters.
    val attached = members.any { token ->
        token.range.any { it !in token.letters!! && (strip.x(it) + strip.x(it + 1)) / 2 in box.left..box.right }
    }
    val punctuated = strip.text.substring(members.first().range.first, members.first().letters!!.first) + text +
        strip.text.substring(members.last().letters!!.last + 1, members.last().range.last + 1)

    val alternatives = buildList {
        if (members.size > 1) add(members.joinToString(" ") { strip.spelled(it.letters!!) })
        if (groups.size > 1) {
            val cuts = groups.zipWithNext { a, b -> (ink[a].bounds.right + ink[b].bounds.left) / 2 }
                .map { gap -> (1 until letters.size).minBy { abs(strip.x(letters[it]) - gap) } }
                .toSet()
            add(buildString {
                text.forEachIndexed { index, char -> if (index in cuts) append(' '); append(char) }
            })
        }
        if (other != null) {
            val read = other.tokens.filter { token ->
                val word = token.letters ?: return@filter false
                val width = other.width(word)
                width > 0f && other.over(word, from, to) >= 0.5f * width
            }
            if (read.isNotEmpty()) {
                add(read.joinToString("") { other.spelled(it.letters!!) })
                add(read.joinToString(" ") { other.spelled(it.letters!!) })
            }
        }
        // A word written with a wide gap inside it reads as two: "dea th".
        val close = 0.5f * (bounds.bottom - bounds.top)
        neighbour(strip, span.first - 1, owned, ink)?.let { (spelled, beside) ->
            if (box.left - beside.right < close) add(spelled + text)
        }
        neighbour(strip, span.last + 1, owned, ink)?.let { (spelled, beside) ->
            if (beside.left - box.right < close) add(text + spelled)
        }
    }.distinct().filter { it != text }

    return InkWord(
        text = text,
        left = if (attached) left else box.left,
        top = box.top,
        right = if (attached) right else box.right,
        bottom = box.bottom,
        strokeIds = groups.flatMap { ink[it].ids }.distinct(),
        wholeStrokeBounds = !attached,
        // A word over several groups is read again whenever any of them is.
        sourceHash = groups.singleOrNull()?.let { ink[it].sourceHash },
        punctuatedToken = punctuated.takeIf { attached && it != text },
        confidence = confidence.toFloat(),
        alternatives = alternatives,
        characterScores = scores,
    )
}

/** The letters of token [index] and the strokes under them, when it is a word with ink of its own. */
private fun neighbour(
    strip: Strip,
    index: Int,
    owned: Array<MutableList<Int>>,
    ink: List<WordStrokes>,
): Pair<String, InkBounds>? {
    val letters = strip.tokens.getOrNull(index)?.letters ?: return null
    val groups = owned[index].ifEmpty { return null }
    return strip.spelled(letters) to ink.union(groups)
}

private fun List<WordStrokes>.union(indices: List<Int>) = InkBounds(
    indices.minOf { this[it].bounds.left },
    indices.minOf { this[it].bounds.top },
    indices.maxOf { this[it].bounds.right },
    indices.maxOf { this[it].bounds.bottom },
)
