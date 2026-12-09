package com.vivenotes.data

import org.junit.Assert.*
import org.junit.Test

class EnglishSpellingDictionaryTest {
    private val dictionary = EnglishSpellingDictionary("""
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
    """.trimIndent().reader().buffered())

    @Test fun exactLookupRespectsProperNamesAndApostrophes() {
        for (word in listOf("Alice", "Book", "BOOK", "Could’ve", "look")) assertTrue(word, dictionary.knows(word))
        for (word in listOf("alice", "AlIce", "couldve", "booking")) assertFalse(word, dictionary.knows(word))
        assertEquals(listOf("Alice"), dictionary.suggestions("alice"))
        assertTrue(dictionary.suggestions("Book").isEmpty())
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
}
