package com.vivenotes.ai

import com.vivenotes.data.ENGLISH_WORDS_ASSET
import com.vivenotes.data.EnglishSpellingDictionary
import com.vivenotes.data.WordGraph
import com.vivenotes.data.misspelled
import com.vivenotes.ink.InkBounds
import java.io.File
import java.nio.ByteBuffer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

/**
 * A real handwritten page read on a device: a spaced paragraph, then a paragraph whose lines are
 * about 32 page units apart, so ascenders and descenders reach into the neighbouring lines. Each
 * line holds the recognizer's readings and the line's gap-separated stroke groups.
 */
class TightParagraphWordsTest {
    private class Line(val id: String, val bounds: InkBounds, val ink: List<WordStrokes>, val readings: List<TextRecognitionResult>)

    private val lines = Json.parseToJsonElement(javaClass.getResource("/spelling/tight-paragraph.json")!!.readText())
        .jsonObject.getValue("lines").jsonArray.map { element ->
            val line = element.jsonObject
            Line(
                id = line.getValue("id").jsonPrimitive.content,
                bounds = box(line.getValue("bounds")),
                ink = line.getValue("ink").jsonArray.map { group ->
                    val id = group.jsonObject.getValue("id").jsonPrimitive.content
                    WordStrokes(box(group.jsonObject.getValue("bounds")), listOf(id), "hash $id")
                },
                readings = line.getValue("readings").jsonArray.map { reading ->
                    val fields = reading.jsonObject
                    TextRecognitionResult(
                        fields.getValue("text").jsonPrimitive.content,
                        fields.getValue("confidence").jsonPrimitive.float,
                        fields.getValue("edges").jsonArray.map { it.jsonPrimitive.float },
                        fields.getValue("scores").jsonArray.map { it.jsonPrimitive.float },
                    )
                },
            )
        }

    private val english = EnglishSpellingDictionary(WordGraph(ByteBuffer.wrap(File("src/main/assets/$ENGLISH_WORDS_ASSET").readBytes())))

    private fun words(id: String) = lines.single { it.id == id }.let { line ->
        spellingWords(line.bounds, line.ink, line.readings.first(), line.readings.getOrNull(1))
    }

    private fun InkWord.flagged() = misspelled(english::knows, english::fits)

    @Test fun commasWrittenApartNoLongerHideTheirLine() {
        val mesure = words("line-8.2").single { it.text == "mesure" }
        assertEquals(listOf("line-8.2/2"), mesure.strokeIds)
        assertTrue(mesure.wholeStrokeBounds)
        assertEquals("hash line-8.2/2", mesure.sourceHash)
        assertEquals(listOf("is", "the"), words("line-10.1").map { it.text })
    }

    @Test fun aCommaReadWithoutASpaceStillLeavesTheRestOfTheLine() {
        // Read as "consumation of things,until cil".
        assertEquals(listOf("consumation", "of"), words("line-9.2").map { it.text })
    }

    @Test fun aWordTheRecognizerSplitInsideItsStrokesIsOneWord() {
        val althar = words("line-7.2").first()
        assertEquals("althar", althar.text)
        assertEquals(listOf("line-7.2/0"), althar.strokeIds)
        assertTrue("al thar" in althar.alternatives)
        assertEquals(listOf("althar", "all", "that", "is"), words("line-7.2").map { it.text })
    }

    @Test fun aWordWrittenWithAGapInsideItIsNotTwoMisspellings() {
        val pieces = words("line-10.2").filter { it.text in setOf("dea", "th") }
        assertEquals(2, pieces.size)
        assertTrue(pieces.all { "death" in it.alternatives })
        assertTrue(pieces.none { it.flagged() })
    }

    @Test fun aLetterTheRecognizerDoubtedCanHideAWord() {
        val blve = words("line-5.1").single { it.text == "blve" }
        assertEquals("blve", blve.text)
        assertFalse(blve.flagged())
    }

    @Test fun theWholePageFlagsItsMisspellingsButNotItsMisreadings() {
        val flagged = lines.flatMap { words(it.id) }.filter { it.flagged() }.map { it.text }
        assertEquals(
            listOf("Polinomial", "speling", "polinomial", "sircle", "does't", "bacground", "sugestions",
                "perpetualy", "althar", "mesure", "consumation"),
            flagged,
        )
    }

    private companion object {
        fun box(value: JsonElement) = value.jsonArray.map { it.jsonPrimitive.float }.let { InkBounds(it[0], it[1], it[2], it[3]) }
    }
}
