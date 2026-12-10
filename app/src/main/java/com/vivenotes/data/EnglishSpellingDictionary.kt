package com.vivenotes.data

/**
 * US English: SCOWL's word list compiled into a [WordGraph], and the writer's own words in a graph
 * of their own. SCOWL ranks common forms with smaller levels. Level 0 marks a word that is accepted
 * but never suggested.
 */
internal class EnglishSpellingDictionary(
    private val words: WordGraph,
    /** Lowercase, and accepted in any capitalization. */
    private val personal: WordGraph = WordGraph.EMPTY,
) {
    private data class Match(val word: String, val distance: Int, val level: Int)

    fun withPersonal(graph: WordGraph) = if (graph === personal) this else EnglishSpellingDictionary(words, graph)

    /**
     * Listed as written, or capitalized or in capitals when the listed word is lowercase or
     * capitalized, or a personal word in any case. A proper name stays capitalized: "alice" is not
     * "Alice".
     */
    fun knows(text: String): Boolean {
        if (words.contains(text) || personal.contains(text, WordGraph.Case.LOWERCASE)) return true
        if (text.firstOrNull()?.isUpperCase() != true) return false
        var capitals = true
        var restLowercase = true
        for (i in text.indices) {
            val char = text[i]
            if (char.uppercaseChar() != char) capitals = false
            if (i > 0 && char.lowercaseChar() != char) restLowercase = false
        }
        if (capitals) return words.contains(text, WordGraph.Case.LOWERCASE) || words.contains(text, WordGraph.Case.CAPITALIZED)
        return restLowercase && words.contains(text, WordGraph.Case.LOWERCASE)
    }

    /**
     * Whether a listed word has [text]'s characters everywhere except at the [uncertain] offsets,
     * where any character fits. Case is ignored: this asks whether a misreading could hide a word.
     */
    fun fits(text: String, uncertain: Set<Int>): Boolean = words.fits(text, uncertain) || personal.fits(text, uncertain)

    fun suggestions(text: String): List<String> {
        if (text.length !in 1..32 || knows(text)) return emptyList()
        val matches = mutableListOf<Match>()
        words.near(text, MAX_DISTANCE) { word, distance, level ->
            if (level != 0) matches += Match(word, distance, level)
        }
        personal.near(text, MAX_DISTANCE) { word, distance, _ -> matches += Match(word, distance, PERSONAL_LEVEL) }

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

    private companion object {
        const val MAX_DISTANCE = 2

        /** The writer's own words rank with SCOWL's most common ones. */
        const val PERSONAL_LEVEL = 10
    }
}
