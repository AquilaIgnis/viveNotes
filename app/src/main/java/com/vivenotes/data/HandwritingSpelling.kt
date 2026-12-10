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

data class SpellingIssue(val pageId: String, val word: InkWord)

private fun InkWord.targets(byId: Map<String, List<PageStroke>>, nearby: List<PageStroke>): List<PageStroke> {
    val targets = strokeIds.map { byId[it]?.singleOrNull() ?: return emptyList() }
    val boxes = targets.map { it.pageBounds ?: return emptyList() }
    if (boxes.isEmpty()) return emptyList()
    val bounds = InkBounds(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
    // The live stroke has full precision. Its compressed input samples are quantized on reload.
    val tolerance = 0.5f
    if (abs(top - bounds.top) > tolerance || abs(bottom - bounds.bottom) > tolerance) return emptyList()
    if (wholeStrokeBounds && (abs(left - bounds.left) > tolerance || abs(right - bounds.right) > tolerance)) return emptyList()
    if (targets.any { it.brushFamily == "highlighter" }) return emptyList()
    if (nearby.any { other ->
            other.id !in strokeIds && other.pageBounds?.let {
                it.right > left && it.left < right && it.bottom > top && it.top < bottom
            } == true
        }) return emptyList()
    return targets
}

/** The ink that was on screen when these dictionary verdicts arrived. Validate against that
 * snapshot until the next settled reading. New ink is usually a single stroke, even on a long page.
 */
internal class LiveSpellingMarks(issues: List<SpellingIssue>, live: List<PageStroke>) {
    private val baseline = live.associateBy { it.projection }
    // Sweep down the page once. Only strokes sharing the word's vertical band need the
    // overlap test. Source ids are resolved page-wide so a split row is still ambiguous.
    private val marks: Map<SpellingIssue, List<PageStroke>>
    init {
        val byId = live.groupBy { it.id }
        val ordered = live.filter { it.pageBounds != null }.sortedBy { it.pageBounds!!.top }
        val band = mutableListOf<PageStroke>()
        val matched = mutableMapOf<SpellingIssue, List<PageStroke>>()
        var next = 0
        for (issue in issues.sortedBy { it.word.top }) {
            val word = issue.word
            while (next < ordered.size && ordered[next].pageBounds!!.top < word.bottom) {
                band += ordered[next++]
            }
            band.removeAll { it.pageBounds!!.bottom <= word.top }
            val targets = word.targets(byId, band)
            if (targets.isNotEmpty()) matched[issue] = targets
        }
        marks = issues.filter { it in matched }.associateWith { matched.getValue(it) }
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

        fun misspellings(words: List<InkWord>): List<InkWord> {
            if (words.isEmpty()) return emptyList()
            val english = dictionary ?: return emptyList()
            return words.filter { word ->
                val known = knownWords.get(word.text)
                    ?: english.knows(word.text).also { knownWords.put(word.text, it) }
                !known && !prefs.contains(dictionaryKey(word.text)) && !prefs.contains(occurrence(pageId, word))
            }
        }
    }

    fun suggestions(word: String): List<String> = dictionary?.suggestions(word).orEmpty()
}
