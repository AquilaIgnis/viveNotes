package com.vivenotes.data

import java.io.BufferedReader

/** An immutable US English word list. SCOWL ranks common forms with smaller levels. */
internal class EnglishSpellingDictionary(reader: BufferedReader) {
    private data class Entry(val word: String, val level: Int)
    private data class Match(val word: String, val distance: Int, val level: Int)

    private val entries = reader.lineSequence().map { line ->
        val space = line.indexOf(' ')
        Entry(line.substring(0, space), line.substring(space + 1).toInt())
    }.toList()

    private fun containsExact(word: String) = entries.binarySearchBy(word) { it.word } >= 0

    fun knows(text: String): Boolean {
        val word = text.replace('’', '\'')
        if (containsExact(word)) return true
        if (word.firstOrNull()?.isUpperCase() != true) return false
        val lower = word.lowercase()
        if (word == word.uppercase()) {
            return containsExact(lower) || containsExact(lower.replaceFirstChar(Char::uppercaseChar))
        }
        return word.drop(1) == lower.drop(1) && containsExact(lower)
    }

    /**
     * Whether a listed word has [text]'s characters everywhere except at the [uncertain] offsets,
     * where any character fits. Case is ignored: this asks whether a misreading could hide a word.
     */
    fun fits(text: String, uncertain: Set<Int>): Boolean {
        val word = text.replace('’', '\'').lowercase()
        fun search(start: Int, end: Int, depth: Int): Boolean {
            var group = start
            if (entries[group].word.length == depth) {
                if (depth == word.length) return true
                group++
            }
            if (depth == word.length) return false
            while (group < end) {
                val letter = entries[group].word[depth]
                val after = endOfLetterGroup(group, end, depth, letter)
                if ((depth in uncertain || letter.lowercaseChar() == word[depth]) && search(group, after, depth + 1)) {
                    return true
                }
                group = after
            }
            return false
        }
        return entries.isNotEmpty() && word.isNotEmpty() && search(0, entries.size, 0)
    }

    fun suggestions(text: String): List<String> {
        if (text.length !in 1..32 || knows(text)) return emptyList()
        val word = text.replace('’', '\'').lowercase()
        val matches = mutableListOf<Match>()
        // Words with a common prefix share an edit-distance row. Explore each prefix only
        // once and skip its entire sorted range when it cannot lead to a near match.
        val rows = Array(word.length + MAX_DISTANCE + 1) { IntArray(word.length + 1) }
        for (i in 0..word.length) rows[0][i] = i
        fun search(start: Int, end: Int, depth: Int) {
            var group = start
            val row = rows[depth]
            val first = entries[group]
            if (first.word.length == depth) {
                if (row.last() <= MAX_DISTANCE && first.level != 0) {
                    matches += Match(first.word, row.last(), first.level)
                }
                group++
            }
            if (depth == rows.lastIndex) return
            while (group < end) {
                val sample = entries[group].word
                val letter = sample[depth].lowercaseChar()
                val next = rows[depth + 1]
                next[0] = depth + 1
                var lowest = next[0]
                for (i in 1..word.length) {
                    val substitution = row[i - 1] + if (letter == word[i - 1]) 0 else 1
                    var cost = minOf(row[i] + 1, next[i - 1] + 1, substitution)
                    if (depth > 0 && i > 1 && letter == word[i - 2] &&
                        sample[depth - 1].lowercaseChar() == word[i - 1]) {
                        cost = minOf(cost, rows[depth - 1][i - 2] + 1)
                    }
                    next[i] = cost
                    lowest = minOf(lowest, cost)
                }
                val after = endOfLetterGroup(group, end, depth, sample[depth])
                if (lowest <= MAX_DISTANCE) search(group, after, depth + 1)
                group = after
            }
        }
        if (entries.isNotEmpty()) search(0, entries.size, 0)

        val uppercase = text == text.uppercase()
        val capitalized = text.first().isUpperCase()
        return matches.sortedWith(compareBy(Match::distance, Match::level, Match::word))
            .asSequence().map {
                when {
                    uppercase -> it.word.uppercase()
                    capitalized -> it.word.replaceFirstChar(Char::uppercaseChar)
                    else -> it.word
                }
            }.distinctBy { it.lowercase() }.take(3).toList()
    }

    private fun endOfLetterGroup(start: Int, end: Int, depth: Int, letter: Char): Int {
        var low = start + 1
        var high = end
        while (low < high) {
            val mid = (low + high) ushr 1
            if (entries[mid].word[depth] == letter) low = mid + 1 else high = mid
        }
        return low
    }

    private companion object {
        const val MAX_DISTANCE = 2
    }
}
