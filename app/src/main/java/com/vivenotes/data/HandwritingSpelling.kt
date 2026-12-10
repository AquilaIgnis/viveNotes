package com.vivenotes.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.vivenotes.ai.InkWord
import com.vivenotes.ink.InkBounds
import com.vivenotes.ink.PageStroke
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SpellingIssue(
    val pageId: String,
    val word: InkWord,
    /** Page y of the underline: below the descenders, or under the baseline when another line is there. */
    val underline: Float = word.bottom,
)

/** Characters the recognizer scored below this could be any letter. */
private const val UNCERTAIN_CHARACTER = 0.8f
private const val MAX_UNCERTAIN_CHARACTERS = 3

/**
 * Whether no reading of this ink is a word. A reading counts when each of its space-separated
 * pieces is [known]. A character the recognizer was unsure of may be any letter, so a word that
 * [fits] with those positions open is more likely misread than misspelled.
 */
internal fun InkWord.misspelled(known: (String) -> Boolean, fits: (String, Set<Int>) -> Boolean): Boolean {
    if (known(text)) return false
    if (alternatives.any { reading -> reading.split(' ').all { it.isNotEmpty() && known(it) } }) return false
    val scores = characterScores?.takeIf { it.size == text.length } ?: return true
    val uncertain = scores.indices.filterTo(HashSet()) { scores[it] < UNCERTAIN_CHARACTER }
    return uncertain.size <= MAX_UNCERTAIN_CHARACTERS && (uncertain.isEmpty() || !fits(text, uncertain))
}

/** Room for an underline below a word's lowest ink, in page units. */
private const val UNDERLINE_ROOM = 4f

/** How far under the baseline a crowded word's underline sits, in page units. */
private const val BASELINE_GAP = 2f

private fun InkWord.targets(
    byId: Map<String, List<PageStroke>>,
    nearby: List<PageStroke>,
    read: Set<String>,
): List<PageStroke> {
    val targets = strokeIds.map { byId[it]?.singleOrNull() ?: return emptyList() }
    val boxes = targets.map { it.pageBounds ?: return emptyList() }
    if (boxes.isEmpty()) return emptyList()
    val bounds = InkBounds(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
    // The live stroke has full precision. Its compressed input samples are quantized on reload.
    val tolerance = 0.5f
    if (abs(top - bounds.top) > tolerance || abs(bottom - bounds.bottom) > tolerance) return emptyList()
    if (wholeStrokeBounds && (abs(left - bounds.left) > tolerance || abs(right - bounds.right) > tolerance)) return emptyList()
    if (targets.any { it.brushFamily == "highlighter" }) return emptyList()
    // Ink the reading saw belongs to one of its lines, such as an ascender reaching up from the line
    // below. Only ink it never saw can change what the word says.
    if (nearby.any { other ->
            other.id !in strokeIds && other.id !in read && other.pageBounds?.let {
                it.right > left && it.left < right && it.bottom > top && it.top < bottom
            } == true
        }) return emptyList()
    return targets
}

/**
 * Below the descenders when nothing is drawn there. In closely spaced lines that is the next line's
 * ink, so the underline moves up under the baseline: the middle bottom of the word's taller strokes,
 * which leaves out dots, crossbars and commas.
 */
private fun InkWord.underline(targets: List<PageStroke>, nearby: List<PageStroke>): Float {
    // Ink starting inside the word's band or just below it, under its letters. A descender reaching
    // down from the line above starts above the word and is not in the way.
    val crowded = nearby.any { other ->
        val box = other.pageBounds
        other.id !in strokeIds && box != null && box.right > left && box.left < right &&
            box.top > top && box.top < bottom + UNDERLINE_ROOM
    }
    if (!crowded) return bottom
    val bottoms = targets.mapNotNull { it.pageBounds }
        .filter { it.bottom - it.top >= (bottom - top) * 0.25f }
        .map { it.bottom }.sorted()
    if (bottoms.isEmpty()) return bottom
    val baseline = (bottoms[(bottoms.size - 1) / 2] + bottoms[bottoms.size / 2]) / 2
    return minOf(bottom, baseline + BASELINE_GAP)
}

/** The ink that was on screen when these dictionary verdicts arrived. Validate against that
 * snapshot until the next settled reading. New ink is usually a single stroke, even on a long page.
 *
 * [read] holds every stroke id the reading covered, on any line.
 */
internal class LiveSpellingMarks(issues: List<SpellingIssue>, live: List<PageStroke>, read: Set<String>) {
    private val baseline = live.associateBy { it.projection }
    // Sweep down the page once. Only strokes sharing the word's vertical band need the
    // overlap test. Source ids are resolved page-wide so a split row is still ambiguous.
    private val marks: Map<SpellingIssue, List<PageStroke>>
    init {
        val byId = live.groupBy { it.id }
        val ordered = live.filter { it.pageBounds != null }.sortedBy { it.pageBounds!!.top }
        val band = mutableListOf<PageStroke>()
        val matched = mutableMapOf<SpellingIssue, Pair<SpellingIssue, List<PageStroke>>>()
        var next = 0
        for (issue in issues.sortedBy { it.word.top }) {
            val word = issue.word
            while (next < ordered.size && ordered[next].pageBounds!!.top < word.bottom + UNDERLINE_ROOM) {
                band += ordered[next++]
            }
            band.removeAll { it.pageBounds!!.bottom <= word.top }
            val targets = word.targets(byId, band, read)
            if (targets.isNotEmpty()) matched[issue] = issue.copy(underline = word.underline(targets, band)) to targets
        }
        marks = issues.mapNotNull { matched[it] }.toMap()
    }

    fun visible(live: List<PageStroke>): List<SpellingIssue> {
        val current = live.associateBy { it.projection }
        val changes = live.filter { baseline[it.projection] != it }
        return marks.mapNotNull { (issue, sources) ->
            val word = issue.word
            val gap = maxOf(6f, (word.bottom - word.top) * 0.28f)
            issue.takeIf {
                sources.all { current[it.projection] == it } && changes.none { stroke ->
                    stroke.pageBounds?.let { box ->
                        box.right >= word.left - gap && box.left <= word.right + gap &&
                            box.bottom >= word.top - gap && box.top <= word.bottom + gap
                    } == true
                }
            }
        }
    }
}

class HandwritingSpelling(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("handwriting_spelling", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", false))
    val enabled = _enabled.asStateFlow()
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()
    private val dictionary by lazy {
        try {
            app.assets.open("spelling/en_US.txt").bufferedReader().use(::EnglishSpellingDictionary)
        } catch (error: IOException) {
            Log.w("HandwritingSpelling", "Could not read the US English dictionary", error)
            null
        }
    }

    fun setEnabled(value: Boolean) {
        prefs.edit { putBoolean("enabled", value) }
        _enabled.value = value
    }

    private fun dictionaryKey(word: String) = "en-US/" + word.replace('’', '\'').lowercase(Locale.US)
    private fun occurrence(pageId: String, word: InkWord) =
        "ignore/$pageId/" + word.strokeIds.joinToString(",") + "/" + dictionaryKey(word.text)

    fun dismiss(issue: SpellingIssue, all: Boolean) {
        val key = if (all) dictionaryKey(issue.word.text) else occurrence(issue.pageId, issue.word)
        prefs.edit { putBoolean(key, true) }
        _revision.update { it + 1 }
    }

    /** Owned by one editor page. Dropping it releases both positive and negative lookups. */
    internal inner class Page(val pageId: String) {
        private val knownWords = android.util.LruCache<String, Boolean>(8192)
        private val fittingWords = android.util.LruCache<String, Boolean>(1024)

        fun misspellings(words: List<InkWord>): List<InkWord> {
            if (words.isEmpty()) return emptyList()
            val english = dictionary ?: return emptyList()
            fun known(word: String): Boolean =
                (knownWords.get(word) ?: english.knows(word).also { knownWords.put(word, it) }) ||
                    prefs.contains(dictionaryKey(word))
            fun fits(word: String, uncertain: Set<Int>): Boolean {
                val key = word + uncertain.sorted()
                return fittingWords.get(key) ?: english.fits(word, uncertain).also { fittingWords.put(key, it) }
            }
            return words.filter { word -> !prefs.contains(occurrence(pageId, word)) && word.misspelled(::known, ::fits) }
        }
    }

    fun suggestions(word: String): List<String> = dictionary?.suggestions(word).orEmpty()
}
