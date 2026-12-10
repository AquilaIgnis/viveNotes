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
        assertEquals(List(7) { .99f }, found.last().characterScores)
    }

    @Test fun anUncertainWordIsSkippedAndADifferentThinReadingIsKeptAsAnAlternative() {
        val primary = reading("my recieve")
        val scores = primary.scores.toMutableList().apply { for (i in 3 until size) this[i] = .6f }
        assertEquals(listOf("my"), spellingWords(bounds, words, primary.copy(scores = scores), null).map { it.text })
        val found = spellingWords(bounds, words, primary, reading("my receive")).last()
        assertEquals("recieve", found.text)
        assertTrue("receive" in found.alternatives)
    }

    @Test fun aPieceWithNoInkOfItsOwnIsSkippedWithoutTheRestOfTheLine() {
        assertEquals(listOf("my"), spellingWords(bounds, words.take(1), reading("my recieve"), null).map { it.text })
        assertTrue(spellingWords(bounds, words, reading("x= recieve"), null).isEmpty())
    }

    @Test fun piecesReadInsideOneStrokeGroupAreOneWord() {
        val found = spellingWords(bounds, listOf(WordStrokes(bounds, listOf("ink"), "hash")), reading("al thar"), null).single()
        assertEquals("althar", found.text)
        assertEquals(listOf("al thar"), found.alternatives)
        assertEquals("hash", found.sourceHash)
        assertEquals(10f, found.left)
        assertEquals(110f, found.right)
    }

    @Test fun aWordOverTwoStrokeGroupsKeepsTheSplitAsAnAlternative() {
        val found = spellingWords(bounds, words.map { it.copy(sourceHash = it.ids.first()) }, reading("myword"), null).single()
        assertEquals("myword", found.text)
        assertTrue("my word" in found.alternatives)
        assertEquals(listOf("my", "word", "dot"), found.strokeIds)
        // Reading either group again reads the whole word again.
        assertNull(found.sourceHash)
    }

    @Test fun punctuationBelongingToTheGroupIsPreserved() {
        val result = spellingWords(bounds, words, reading("my recieve."), null).last()
        assertEquals("recieve", result.text)
        assertEquals("recieve.", result.punctuatedToken)
        assertFalse(result.wholeStrokeBounds)
    }

    @Test fun punctuationWrittenApartIsNotPartOfTheWord() {
        val apart = listOf(
            WordStrokes(InkBounds(10f, 40f, 90f, 60f), listOf("word"), "word"),
            WordStrokes(InkBounds(104f, 55f, 110f, 62f), listOf("comma"), "comma"),
        )
        val found = spellingWords(bounds, apart, reading("recieve,"), null).single()
        assertEquals("recieve", found.text)
        assertEquals(listOf("word"), found.strokeIds)
        assertTrue(found.wholeStrokeBounds)
        assertNull(found.punctuatedToken)
        assertEquals("word", found.sourceHash)
    }

    @Test fun aCommaReadWithoutASpaceSeparatesTwoWords() {
        val found = spellingWords(bounds, words, reading("my,recieve"), null)
        assertEquals(listOf("my", "recieve"), found.map { it.text })
    }
}
