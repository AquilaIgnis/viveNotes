package com.vivenotes.ui.panel

import com.vivenotes.R
import com.vivenotes.keyboard.KeyBindings
import com.vivenotes.keyboard.ShortcutAction
import com.vivenotes.model.search.FuzzyMatcher
import com.vivenotes.model.search.MatchSpan

/** A shortcut the Hardware pane's search found; [nameSpans] are where the query landed in its name. */
internal data class ShortcutHit(val action: ShortcutAction, val nameSpans: List<MatchSpan>)

/**
 * The shortcuts [query] finds, best first, or null for a blank query, when the pane lists every
 * group. [text] resolves a string resource. Each is matched by its name, the keys the pane shows
 * for it ("Disabled" when it has none) and its group, with the notebook search's typo-tolerant
 * [FuzzyMatcher]: "eras" finds Eraser and Pen / eraser, "hilighter" the Highlighter, "draw" the
 * Draw tab's tools.
 *
 * Keys are typed as printed or spelt out: "ctrl+z", "ctrl z" and "Ctrl-Z" are all Ctrl+Z, and the
 * shortcut on exactly those keys comes first, so a key typed alone says what it does. Only the keys
 * shown count: an unlisted alternate (Redo's Ctrl+Shift+Z) would list a row whose keys do not show
 * why. Equal scores put the name matched nearer its start first, then the shorter name — Eraser
 * before Pen / eraser — then the pane's own order, which alone orders rows found by keys or group.
 */
internal fun searchShortcuts(
    query: String,
    bindings: KeyBindings,
    text: (Int) -> String,
): List<ShortcutHit>? {
    val terms = keyTerms(query)
    if (terms.isEmpty()) return null
    val spelled = terms.joinToString(" ")
    val disabled = text(R.string.hardware_shortcut_disabled)
    return ShortcutAction.entries.mapNotNull { action ->
        val name = text(action.label)
        val keys = bindings.primary(action)?.label ?: disabled
        val match = FuzzyMatcher.match(spelled, searchable(name, keys.replace('−', '-'), text(action.group.label)))
            ?: return@mapNotNull null
        val nameSpans = match.spans.mapNotNull { span ->
            if (span.start < name.length) MatchSpan(span.start, minOf(span.end, name.length)) else null
        }
        val score = match.score + if (keyTerms(keys) == terms) EXACT_KEYS else 0
        Ranked(ShortcutHit(action, nameSpans), score, nameSpans.firstOrNull()?.start ?: Int.MAX_VALUE,
            if (nameSpans.isEmpty()) 0 else name.length)
    }.sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.nameStart }.thenBy { it.nameLength })
        .map { it.hit }
}

/**
 * The name, the keys and the group as one text, the keys and the group starting [PART_WIDTH] apart:
 * the matcher favours a match near the start of its text, and that should be the name's alone, not
 * a short name's keys over a long name's. A term never holds whitespace, so no match runs on from
 * one part into the next.
 */
private fun searchable(name: String, keys: String, group: String): String = buildString {
    append(name).append('\n')
    while (length < PART_WIDTH) append(' ')
    append(keys).append('\n')
    while (length < 2 * PART_WIDTH) append(' ')
    append(group)
}

/** Past where [FuzzyMatcher] still gives a match a bonus for being near the start (10 − offset / 8). */
private const val PART_WIDTH = 96

private class Ranked(val hit: ShortcutHit, val score: Int, val nameStart: Int, val nameLength: Int)

/** Far above any [FuzzyMatcher] score: the shortcut on exactly the keys typed. */
private const val EXACT_KEYS = 1000

/**
 * A query or a printed chord as the keys it names, lower case: "Ctrl+Shift+Z", "ctrl shift z" and
 * "ctrl-shift-z" are all ctrl, shift, z. The printed "−" is the minus key's "-". A + or - joins two
 * keys only between them, so "Ctrl++" is ctrl and +, and a "ctrl+" still being typed stays whole.
 */
private fun keyTerms(text: String): List<String> =
    text.lowercase().replace('−', '-').split(WHITESPACE).flatMap(::splitJoined).filter { it.isNotEmpty() }

private fun splitJoined(term: String): List<String> {
    val parts = mutableListOf<String>()
    var start = 0
    var at = 1
    while (at < term.length - 1) {
        if (term[at] == '+' || term[at] == '-') {
            parts += term.substring(start, at)
            start = at + 1
            at += 2
        } else {
            at++
        }
    }
    parts += term.substring(start)
    return parts
}

private val WHITESPACE = Regex("\\s+")
