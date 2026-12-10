package com.vivenotes.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class WordGraphTest {
    private fun graph(vararg words: Pair<String, Int>) = WordGraph(ByteBuffer.wrap(WordGraph.compile(words.toList())))

    private fun WordGraph.words() = buildList { forEachWord { word, level -> add(word to level) } }

    @Test fun everyWordReadsBackWithItsLevel() {
        val words = listOf("Alice" to 20, "a" to 10, "an" to 10, "and" to 10, "could've" to 35, "look" to 0)
            .sortedBy { it.first }
        val graph = WordGraph(ByteBuffer.wrap(WordGraph.compile(words)))
        assertEquals(words, graph.words())
        assertEquals(words.size, graph.wordCount)
        for ((word, _) in words) assertTrue(word, graph.contains(word))
        for (word in listOf("", "Al", "alice", "ands", "couldve", "looks", "é")) assertFalse(word, graph.contains(word))
    }

    @Test fun caseIsAppliedWhileWalking() {
        val graph = graph("Alice" to 20, "book" to 10)
        assertTrue(graph.contains("BOOK", WordGraph.Case.LOWERCASE))
        assertFalse(graph.contains("BOOK"))
        assertTrue(graph.contains("aLICE", WordGraph.Case.CAPITALIZED))
        assertFalse(graph.contains("ALICE", WordGraph.Case.LOWERCASE))
    }

    @Test fun aTypographicApostropheSpellsAStraightOne() {
        val graph = graph("could've" to 35)
        assertTrue(graph.contains("could’ve"))
        assertTrue(graph.fits("could’ve", emptySet()))
        val near = mutableListOf<String>()
        graph.near("couldv’e", 2) { word, _, _ -> near += word }
        assertEquals(listOf("could've"), near)
    }

    @Test fun wordsThatEndAlikeShareTheirEndings() {
        // The root's s, t and w, then s's t. All three lead to one "alk", "alked", "alking".
        val shared = graph("stalk" to 10, "stalked" to 10, "stalking" to 10, "talk" to 10, "talked" to 10,
            "talking" to 10, "walk" to 10, "walked" to 10, "walking" to 10)
        assertEquals(3 + 1 + "alk".length + "ei".length + "d".length + "ng".length, shared.edgeCount)
        // A different level is a different ending.
        val split = graph("talked" to 10, "walked" to 50)
        assertEquals(2 + 5 + 5, split.edgeCount)
    }

    @Test fun inputMustAscendWithinTheFormatsLimits() {
        fun rejects(vararg words: Pair<String, Int>) {
            try {
                WordGraph.compile(words.toList())
                fail("compiled ${words.toList()}")
            } catch (_: IllegalArgumentException) {
            }
        }
        rejects("b" to 1, "a" to 1)
        rejects("a" to 1, "a" to 2)
        rejects("ab" to 1, "a" to 1)
        rejects("" to 1)
        rejects("x".repeat(WordGraph.MAX_WORD_LENGTH + 1) to 1)
        rejects("a" to 256)
        rejects(*(0..15).map { "a" + 'a' + it to it }.toTypedArray())
        rejects(*(0..128).map { (0x100 + it).toChar().toString() to 1 }.toTypedArray())
    }

    @Test fun anEmptyListKnowsNothing() {
        val empty = WordGraph.EMPTY
        assertEquals(0, empty.wordCount)
        assertFalse(empty.contains("a"))
        assertFalse(empty.fits("a", setOf(0)))
        empty.near("a", 2) { word, _, _ -> fail(word) }
        assertTrue(empty.words().isEmpty())
        empty.verify()
    }

    @Test fun verifyRejectsAnEdgeThatLeadsBack() {
        // The root's a and b, then a's b at edge 2, the last.
        val bytes = WordGraph.compile(listOf("ab" to 1, "b" to 1))
        WordGraph(ByteBuffer.wrap(bytes)).verify()
        val looped = bytes.copyOf()
        val edges = ByteBuffer.wrap(looped).order(ByteOrder.LITTLE_ENDIAN)
        edges.putInt(looped.size - 4, edges.getInt(looped.size - 4) or 1)
        try {
            WordGraph(ByteBuffer.wrap(looped)).verify()
            fail("verified an edge that leads back")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun aTruncatedOrForeignFileIsRefused() {
        val bytes = WordGraph.compile(listOf("ab" to 1))
        for (bad in listOf(bytes.copyOf(bytes.size - 1), "Not a graph at all, honestly".toByteArray())) {
            try {
                WordGraph(ByteBuffer.wrap(bad))
                fail("read ${bad.size} bytes")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test fun lookupsMatchABruteForceSearchOfRandomWords() {
        val random = Random(7)
        val letters = "abcdeABC'"
        val words = (1..3000).map {
            String(CharArray(random.nextInt(1, 9)) { letters[random.nextInt(letters.length)] })
        }.toSortedSet().map { it to random.nextInt(4) * 10 }
        val graph = WordGraph(ByteBuffer.wrap(WordGraph.compile(words)))
        graph.verify()
        assertEquals(words, graph.words())
        val listed = words.toMap()
        repeat(2000) {
            val query = String(CharArray(random.nextInt(1, 10)) { letters[random.nextInt(letters.length)] })
            assertEquals(query, query in listed, graph.contains(query))

            val open = (query.indices).filterTo(HashSet()) { random.nextInt(4) == 0 }
            val fits = listed.keys.any { word ->
                word.length == query.length && word.indices.all { it in open || word[it].lowercaseChar() == query[it].lowercaseChar() }
            }
            assertEquals("$query $open", fits, graph.fits(query, open))

            val expected = listed.mapNotNull { (word, level) ->
                distance(word.lowercase(), query.lowercase()).takeIf { it <= 2 }?.let { Triple(word, it, level) }
            }.toSet()
            val found = mutableSetOf<Triple<String, Int, Int>>()
            graph.near(query, 2) { word, distance, level -> assertTrue(found.add(Triple(word, distance, level))) }
            assertEquals(query, expected, found)
        }
    }

    /** Optimal string alignment distance: insertions, deletions, substitutions and adjacent swaps. */
    private fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }
}
