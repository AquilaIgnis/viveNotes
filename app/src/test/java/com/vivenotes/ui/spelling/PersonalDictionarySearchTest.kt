package com.vivenotes.ui.spelling

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonalDictionarySearchTest {
    private val words = listOf("o'clock", "vivenotes", "zettel", "zettelkasten")

    @Test fun aBlankQueryShowsEveryWord() {
        assertEquals(words, words.matching(""))
        assertEquals(words, words.matching("  "))
    }

    @Test fun matchesAnywhereInTheWordIgnoringCaseAndApostropheShape() {
        assertEquals(listOf("zettel", "zettelkasten"), words.matching(" Zett "))
        assertEquals(listOf("zettelkasten"), words.matching("KASTEN"))
        assertEquals(listOf("o'clock"), words.matching("o’c"))
        assertEquals(emptyList<String>(), words.matching("xyz"))
    }
}
