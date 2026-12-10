package com.vivenotes.data

import com.vivenotes.ai.InkWord
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class EnglishSpellingDictionaryTest {
    private fun graph(lines: String) = WordGraph(ByteBuffer.wrap(WordGraph.compile(lines.trimIndent().reader().buffered())))

    private val dictionary = EnglishSpellingDictionary(graph("""
        Alice 20
        Bill 50
        bake 35
        bill 10
        book 10
        booked 50
        cook 20
        could've 35
        look 0
        rook 50
    """))

    @Test fun exactLookupRespectsProperNamesAndApostrophes() {
        for (word in listOf("Alice", "Book", "BOOK", "Could’ve", "look")) assertTrue(word, dictionary.knows(word))
        for (word in listOf("alice", "AlIce", "couldve", "booking")) assertFalse(word, dictionary.knows(word))
        assertEquals(listOf("Alice"), dictionary.suggestions("alice"))
        assertTrue(dictionary.suggestions("Book").isEmpty())
    }

    @Test fun uncertainPositionsFitAnyCharacter() {
        assertTrue(dictionary.fits("bxok", setOf(1)))
        assertTrue(dictionary.fits("BXOK", setOf(1)))
        assertTrue(dictionary.fits("alixe", setOf(3)))
        assertTrue(dictionary.fits("couldxve", setOf(5)))
        assertFalse(dictionary.fits("bxok", setOf(0)))
        assertFalse(dictionary.fits("boo", setOf(2)))
        assertFalse(dictionary.fits("bo", setOf(1)))
    }

    @Test fun aWordIsFlaggedOnlyWhenNoReadingOfItIsAWord() {
        fun word(text: String, alternatives: List<String> = emptyList(), scores: List<Float>? = null) = InkWord(
            text, 0f, 0f, 10f, 10f, listOf("ink"), true, alternatives = alternatives, characterScores = scores,
        )
        fun InkWord.flagged() = misspelled(dictionary::knows, dictionary::fits)
        assertFalse(word("book").flagged())
        assertTrue(word("bxok").flagged())
        assertFalse(word("bxok", listOf("book")).flagged())
        assertFalse(word("bookcook", listOf("book cook")).flagged())
        assertTrue(word("bookcxok", listOf("book cxok")).flagged())
        // The second letter was doubtful, and "book" fits; the first was, and nothing does.
        assertFalse(word("bxok", scores = listOf(.99f, .7f, .99f, .99f)).flagged())
        assertTrue(word("bxok", scores = listOf(.7f, .99f, .99f, .99f)).flagged())
        // Too doubtful to say anything about.
        assertFalse(word("bxkx", scores = List(4) { .5f }).flagged())
    }

    @Test fun suggestionsHandleTranspositionsTwoEditsAndSuppressedWords() {
        assertEquals("booked", dictionary.suggestions("bkooed").first())
        assertEquals("could've", dictionary.suggestions("couldve").first())
        assertEquals(listOf("Book", "Cook", "Rook"), dictionary.suggestions("Took"))
        val capitalized = dictionary.suggestions("Bll")
        assertEquals("Bill", capitalized.first())
        assertEquals(capitalized.distinct(), capitalized)
        val lowercase = dictionary.suggestions("bll").map(String::lowercase)
        assertEquals(lowercase.distinct(), lowercase)
        assertTrue(dictionary.suggestions("x".repeat(33)).isEmpty())
    }

    @Test fun personalWordsCountInAnyCaseAndAreSuggested() {
        val personal = dictionary.withPersonal(graph("""
            vivenotes 0
            zed's 0
        """))
        for (word in listOf("vivenotes", "ViveNotes", "VIVENOTES", "Zed’s")) {
            assertFalse(word, dictionary.knows(word))
            assertTrue(word, personal.knows(word))
        }
        assertTrue(personal.fits("vivenotcs", setOf(7)))
        assertFalse(dictionary.fits("vivenotcs", setOf(7)))
        assertEquals(listOf("Vivenotes"), personal.suggestions("VivNotes"))
        // A personal word ranks with the commonest listed words: alphabetically after "book", ahead of "cook".
        assertEquals(listOf("book", "cook", "rook"), dictionary.suggestions("hook"))
        assertEquals(listOf("book", "zook", "cook"), dictionary.withPersonal(graph("zook 0")).suggestions("hook"))
    }
}
