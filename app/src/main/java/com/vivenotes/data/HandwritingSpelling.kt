package com.vivenotes.data

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import androidx.core.content.edit
import com.vivenotes.ai.InkWord
import com.vivenotes.ink.InkBounds
import com.vivenotes.ink.PageStroke
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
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

/** The bundled US English word graph. The build stores it uncompressed so that it can be mapped. */
internal const val ENGLISH_WORDS_ASSET = "spelling/en_US.dawg"

/**
 * Maps a word graph asset into memory, off the Java heap. A compressed asset cannot be mapped and
 * is read into the heap instead.
 */
internal fun AssetManager.wordGraph(path: String): WordGraph {
    val buffer = try {
        openFd(path).use { asset ->
            FileInputStream(asset.fileDescriptor).channel.use { channel ->
                channel.map(FileChannel.MapMode.READ_ONLY, asset.startOffset, asset.length)
            }
        }
    } catch (compressed: FileNotFoundException) {
        Log.w("HandwritingSpelling", "$path is compressed in the APK; reading it into memory", compressed)
        ByteBuffer.wrap(open(path).use { it.readBytes() })
    }
    return WordGraph(buffer)
}

class HandwritingSpelling(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("handwriting_spelling", Context.MODE_PRIVATE)
    /**
     * The checker is English-only, so until the writer flips the switch it is on exactly when the
     * app runs in English. Unset, the default follows a later change of the device's language.
     */
    private val _enabled = MutableStateFlow(
        prefs.getBoolean(ENABLED, app.resources.configuration.locales[0].language == Locale.ENGLISH.language))
    val enabled = _enabled.asStateFlow()
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()
    private val dictionary by lazy {
        try {
            EnglishSpellingDictionary(app.assets.wordGraph(ENGLISH_WORDS_ASSET))
        } catch (error: IOException) {
            Log.w(TAG, "Could not read the US English dictionary", error)
            null
        } catch (error: IllegalArgumentException) {
            Log.w(TAG, "Could not read the US English dictionary", error)
            null
        }
    }
    private val personal by lazy {
        PersonalDictionary(File(app.filesDir, PERSONAL_WORDS)) { error ->
            Log.w(TAG, "Could not read the personal dictionary", error)
        }.also(::adoptPreferenceWords)
    }

    /** Words added before the personal dictionary had a file were preference keys. */
    private fun adoptPreferenceWords(dictionary: PersonalDictionary) {
        val keys = prefs.all.keys.filter { it.startsWith(PREFERENCE_WORD) }
        if (keys.isEmpty()) return
        try {
            dictionary.add(keys.map { it.removePrefix(PREFERENCE_WORD) })
            prefs.edit(commit = true) { keys.forEach(::remove) }
        } catch (error: IOException) {
            Log.w(TAG, "Could not save the personal dictionary; keeping the preference keys", error)
        }
    }

    fun setEnabled(value: Boolean) {
        prefs.edit { putBoolean(ENABLED, value) }
        _enabled.value = value
    }

    private fun occurrence(pageId: String, word: InkWord) =
        "ignore/$pageId/" + word.strokeIds.joinToString(",") + "/en-US/" +
            word.text.replace('’', '\'').lowercase(Locale.US)

    /** Adding to the dictionary rewrites its file, so call this off the main thread. */
    fun dismiss(issue: SpellingIssue, all: Boolean) {
        if (all) {
            addPersonalWords(listOf(issue.word.text))
        } else {
            prefs.edit { putBoolean(occurrence(issue.pageId, issue.word), true) }
            _revision.update { it + 1 }
        }
    }

    /**
     * The words the writer added, lowercase and in order. The first call reads the file, so call
     * this off the main thread.
     */
    fun personalWords(): List<String> = personal.words()

    /** Rewrites the personal dictionary's file, so call this off the main thread. */
    fun addPersonalWords(words: Collection<String>) {
        try {
            personal.add(words)
        } catch (error: IOException) {
            Log.w(TAG, "Could not save the personal dictionary", error)
        }
        _revision.update { it + 1 }
    }

    /**
     * Takes [words] out of the personal dictionary, so they are flagged again. Rewrites its file, so
     * call this off the main thread.
     */
    fun removePersonalWords(words: Collection<String>) {
        try {
            personal.remove(words)
        } catch (error: IOException) {
            Log.w(TAG, "Could not save the personal dictionary", error)
        }
        _revision.update { it + 1 }
    }

    /**
     * Checks one editor page's words. A lookup walks the compiled word graphs in about a microsecond
     * and allocates nothing, so verdicts are not cached.
     */
    internal inner class Page(val pageId: String) {
        fun misspellings(words: List<InkWord>): List<InkWord> {
            if (words.isEmpty()) return emptyList()
            val english = dictionary?.withPersonal(personal.graph) ?: return emptyList()
            return words.filter { word ->
                !prefs.contains(occurrence(pageId, word)) && word.misspelled(english::knows, english::fits)
            }
        }
    }

    fun suggestions(word: String): List<String> = dictionary?.withPersonal(personal.graph)?.suggestions(word).orEmpty()

    private companion object {
        const val TAG = "HandwritingSpelling"
        const val ENABLED = "enabled"

        /** In the app's files, which backups leave out: the list stays on this device. */
        const val PERSONAL_WORDS = "spelling/personal-en_US.dawg"
        const val PREFERENCE_WORD = "en-US/"
    }
}
