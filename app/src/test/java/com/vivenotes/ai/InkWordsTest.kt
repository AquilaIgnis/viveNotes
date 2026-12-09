package com.vivenotes.ai

import com.vivenotes.ink.InkBounds
import org.junit.Assert.*
import org.junit.Test

class InkWordsTest {
    private val bounds = InkBounds(10f, 40f, 110f, 60f)
    private val words = listOf(
        WordStrokes(bounds.copy(right = 36f), listOf("my")),
        WordStrokes(bounds.copy(left = 45f), listOf("word", "dot")),
    )

    private fun reading(text: String): TextRecognitionResult = TextRecognitionResult(
        text, .99f, (0..text.trim().length).map { it.toFloat() / text.trim().length }, List(text.length) { .99f },
    )

    @Test fun trimmedReadingSelectsOnlyTheStrokesOfEachWord() {
        val found = spellingWords(bounds, words, reading("  my recieve  "), null)
        assertEquals(listOf("my", "recieve"), found.map { it.text })
        assertEquals(listOf("word", "dot"), found.last().strokeIds)
        assertEquals(45f, found.last().left)
        assertTrue(found.last().wholeStrokeBounds)
    }

    @Test fun uncertainWordAndDisagreeingAlternateAreSkippedIndividually() {
        val primary = reading("my recieve")
        val scores = primary.scores.toMutableList().apply { for (i in 3 until size) this[i] = .6f }
        assertEquals(listOf("my"), spellingWords(bounds, words, primary.copy(scores = scores), null).map { it.text })
        assertEquals(listOf("my"), spellingWords(bounds, words, primary, reading("my receive")).map { it.text })
    }

    @Test fun joinedWordsAndMathDoNotProduceSpellingUnderlines() {
        assertTrue(spellingWords(bounds, words.take(1), reading("my recieve"), null).isEmpty())
        assertTrue(spellingWords(bounds, words, reading("x= recieve"), null).isEmpty())
    }

    @Test fun punctuationBelongingToTheGroupIsPreserved() {
        val result = spellingWords(bounds, words, reading("my recieve."), null).last()
        assertEquals("recieve", result.text)
        assertFalse(result.wholeStrokeBounds)
    }
}
