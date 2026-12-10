package com.vivenotes.data

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PersonalDictionaryTest {
    @get:Rule val folder = TemporaryFolder()

    private val file get() = File(folder.root, "spelling/personal-en_US.dawg")

    private fun PersonalDictionary.words() = buildList { graph.forEachWord { word, _ -> add(word) } }

    @Test fun addedWordsAreSavedInLowercaseAndReadBack() {
        val dictionary = PersonalDictionary(file)
        assertTrue(dictionary.words().isEmpty())
        assertFalse(file.exists())

        assertTrue(dictionary.add(listOf("ViveNotes", "Reader’sword")))
        assertEquals(listOf("reader'sword", "vivenotes"), dictionary.words())
        assertTrue(dictionary.graph.contains("VIVENOTES", WordGraph.Case.LOWERCASE))
        assertTrue(file.isFile)
        assertFalse("the replacement was left behind", File(file.path + ".new").exists())

        assertFalse(dictionary.add(listOf("vivenotes")))
        assertTrue(dictionary.add(listOf("zettel")))
        assertEquals(listOf("reader'sword", "vivenotes", "zettel"), PersonalDictionary(file).words())
    }

    @Test fun onlyWordsTheCheckerReadsAreAdded() {
        val dictionary = PersonalDictionary(file)
        assertFalse(dictionary.add(listOf("", "two words", "x2", "'quoted'", "café", "a".repeat(WordGraph.MAX_WORD_LENGTH + 1))))
        assertFalse(file.exists())
        assertTrue(dictionary.add(listOf("o'clock", "rock'n'roll")))
        assertEquals(listOf("o'clock", "rock'n'roll"), dictionary.words())
    }

    @Test fun anUnreadableFileReadsAsEmptyAndIsReplacedByTheNextWord() {
        file.parentFile!!.mkdirs()
        file.writeText("not a word graph")
        val problems = mutableListOf<Exception>()
        val dictionary = PersonalDictionary(file) { problems += it }
        assertEquals(1, problems.size)
        assertTrue(dictionary.words().isEmpty())

        dictionary.add(listOf("kept"))
        assertEquals(listOf("kept"), PersonalDictionary(file) { fail("$it") }.words())
    }
}
