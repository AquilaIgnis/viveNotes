package com.vivenotes.ai

import com.vivenotes.ink.InkBounds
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
)

internal data class WordStrokes(val bounds: InkBounds, val ids: List<String>, val sourceHash: String? = null)

// Keep whole ink words only when two independent boundaries agree: the optical reading
// and a gap in the actual pen strokes. Ambiguous cursive and mixed symbol runs are skipped.
private val proseToken = Regex("""[("'“‘]*([A-Za-z]+(?:['’][A-Za-z]+)*)[,.!?:;)"'”’]*""")

private val nonspace = Regex("""\S+""")
private val whitespace = Regex("""\s+""")

internal fun spellingWords(
    bounds: InkBounds,
    ink: List<WordStrokes>,
    reading: TextRecognitionResult,
    alternate: TextRecognitionResult?,
): List<InkWord> {
    val text = reading.text.trim()
    if (text.isEmpty() || reading.edges.size != text.length + 1 || reading.scores.size != reading.text.length) return emptyList()
    if (text.any { it in "=×÷^{}" }) return emptyList()
    val tokens = nonspace.findAll(text).toList()
    if (ink.size != tokens.size) return emptyList()
    val other = alternate?.text?.trim()?.split(whitespace)
    val start = reading.text.indexOf(text)
    val margin = (bounds.bottom - bounds.top).coerceAtLeast(1f) * HandwritingRecognizer.QUIET_MARGIN_FRACTION
    val rasterWidth = bounds.right - bounds.left + 2 * margin
    fun x(edge: Int) = bounds.left - margin + reading.edges[edge] * rasterWidth
    return tokens.mapIndexedNotNull { index, token ->
        val match = proseToken.matchEntire(token.value) ?: return@mapIndexedNotNull null
        val value = match.groupValues[1]
        if (value.length !in 2..32 || value.drop(1).any(Char::isUpperCase)) return@mapIndexedNotNull null
        if (other != null && other.getOrNull(index) != token.value) return@mapIndexedNotNull null
        val range = match.groups[1]!!.range
        val first = token.range.first + range.first
        val end = first + value.length
        val confidence = reading.scores.subList(start + first, start + end).average()
        if (confidence < 0.90) return@mapIndexedNotNull null
        val box = ink[index].bounds
        val left = maxOf(x(first), box.left)
        val right = minOf(x(end), box.right)
        if (right - left < (box.right - box.left) * 0.72f) return@mapIndexedNotNull null
        val plain = value == token.value
        InkWord(value, if (plain) box.left else left, box.top, if (plain) box.right else right, box.bottom,
            ink[index].ids, plain, ink[index].sourceHash, token.value.takeUnless { plain }, confidence.toFloat())
    }
}
