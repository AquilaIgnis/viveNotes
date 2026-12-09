package com.vivenotes.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.chaquo.python.PyException
import com.vivenotes.pythonRuntime
import com.vivenotes.ai.InkWord
import com.vivenotes.ink.InkBounds
import com.vivenotes.ink.PageStroke
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SpellingChoice(val text: String, val canReplace: Boolean)

data class SpellingIssue(val pageId: String, val generation: Long, val layoutHash: String, val word: InkWord)

internal fun InkWord.targets(strokes: List<PageStroke>): List<PageStroke> {
    val targets = strokes.filter { it.id in strokeIds }
    if (targets.size != strokeIds.size || targets.map { it.id }.toSet().size != strokeIds.size) return emptyList()
    val boxes = targets.map { it.pageBounds ?: return emptyList() }
    if (boxes.isEmpty()) return emptyList()
    val bounds = InkBounds(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
    // The live stroke has full precision. Its compressed input samples are quantized on reload.
    val tolerance = 0.5f
    if (abs(top - bounds.top) > tolerance || abs(bottom - bounds.bottom) > tolerance) return emptyList()
    if (replaceable && (abs(left - bounds.left) > tolerance || abs(right - bounds.right) > tolerance)) return emptyList()
    if (targets.any { it.brushFamily == "highlighter" }) return emptyList()
    if (strokes.any { other ->
            other.id !in strokeIds && other.pageBounds?.let {
                it.right > left && it.left < right && it.bottom > top && it.top < bottom
            } == true
        }) return emptyList()
    return targets
}

class HandwritingSpelling(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("handwriting_spelling", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", false))
    val enabled = _enabled.asStateFlow()
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()
    internal val alphabet by lazy { app.assets.open("spelling/lettering.txt").bufferedReader().use { StrokeAlphabet(it) } }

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

    /** Called on the recognition dispatcher. Correct words never invoke the suggestion generator. */
    fun misspellings(pageId: String, words: List<InkWord>): List<InkWord> {
        val eligible = words.filter { !prefs.contains(dictionaryKey(it.text)) && !prefs.contains(occurrence(pageId, it)) }
        if (eligible.isEmpty()) return emptyList()
        val unknown = dictionaryCall("unknown", eligible.map { it.text }.distinct().toTypedArray()).toHashSet()
        return eligible.filter { it.text in unknown }
    }

    fun suggestions(word: String): List<String> = dictionaryCall("suggestions", word)

    private fun dictionaryCall(method: String, argument: Any): List<String> = try {
        pythonRuntime(app).getModule("ink_spelling").callAttr(method, argument).asList().map { it.toString() }
    } catch (error: PyException) {
        Log.w("HandwritingSpelling", "Dictionary call failed: $method")
        emptyList()
    }
}
