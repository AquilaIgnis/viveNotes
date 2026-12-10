package com.vivenotes.data

import java.io.BufferedReader
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A compiled word list: a minimal acyclic word graph, like the trie with shared nodes that Vim and
 * Neovim compile their `.spl` spelling files into. Words that begin alike share the edges that
 * spell the beginning, and words that end alike share the nodes that spell the ending, so the
 * 123,679 words of the US English list take 108,789 edges of four bytes.
 *
 * It is read where it lies. A memory-mapped asset costs no Java heap, and the system reads in only
 * the pages lookups touch. Lookups allocate nothing and are safe from any thread. A typographic
 * apostrophe (’) spells the same as a straight one.
 *
 * Layout, little-endian:
 * ```
 *  0  8 bytes  "VIVEDAWG"
 *  8  u16      format version, 1
 * 10  u16      symbol count S, at most 128
 * 12  u32      word count
 * 16  u32      edge count E, below 2^20
 * 20  u8       level count L, at most 15
 * 21  L × u8   levels, ascending
 *     S × u16  symbols: the UTF-16 units the words are spelled with, ascending
 *              zero padding to a multiple of four
 *     E × u32  edges
 * ```
 * A node is a run of edges in ascending symbol order, and the root's run starts at edge 0. From
 * bit 0, an edge holds the first edge of the node it leads to (20 bits; 0 when no word continues
 * past it), its symbol (7 bits), 0 or 1 + the index of the level of the word it ends (4 bits), and
 * whether it is the last edge of its node (1 bit). Every edge leads to a later edge, so every walk
 * ends. [verify] checks that for a file read back from storage.
 */
internal class WordGraph(buffer: ByteBuffer) {
    enum class Case { AS_WRITTEN, LOWERCASE, CAPITALIZED }

    private val data: ByteBuffer = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
    val wordCount: Int
    val edgeCount: Int
    private val edgeBase: Int
    private val levels: IntArray
    private val symbols: CharArray
    private val folded: CharArray
    private val asciiSymbols = ByteArray(128) { -1 }
    private val rootEdges: IntArray

    /** Whether the graph is read from outside the Java heap, as a mapped file is. */
    val outsideHeap: Boolean get() = data.isDirect

    init {
        require(data.capacity() >= HEADER_SIZE && MAGIC.indices.all { data.get(it) == MAGIC[it] }) {
            "Not a word graph"
        }
        val version = data.getShort(8).toInt() and 0xFFFF
        require(version == VERSION) { "Word graph version $version, expected $VERSION" }
        val symbolCount = data.getShort(10).toInt() and 0xFFFF
        wordCount = data.getInt(12)
        edgeCount = data.getInt(16)
        val levelCount = data.get(20).toInt() and 0xFF
        require(symbolCount <= MAX_SYMBOLS && levelCount <= MAX_LEVELS && wordCount >= 0 && edgeCount in 0..TARGET_MASK) {
            "Word graph header out of range"
        }
        levels = IntArray(levelCount) { data.get(HEADER_SIZE + it).toInt() and 0xFF }
        val symbolsAt = HEADER_SIZE + levelCount
        symbols = CharArray(symbolCount) { data.getChar(symbolsAt + 2 * it) }
        edgeBase = (symbolsAt + 2 * symbolCount + 3) and 3.inv()
        require(data.capacity() == edgeBase + 4 * edgeCount) { "Word graph is ${data.capacity()} bytes, expected ${edgeBase + 4 * edgeCount}" }
        require((1 until symbolCount).all { symbols[it - 1] < symbols[it] }) { "Word graph symbols out of order" }
        folded = CharArray(symbolCount) { symbols[it].lowercaseChar() }
        for ((symbol, char) in symbols.withIndex()) if (char.code < 128) asciiSymbols[char.code] = symbol.toByte()
        rootEdges = IntArray(symbolCount) { -1 }
        var index = 0
        while (index < edgeCount) {
            val edge = edge(index)
            rootEdges[symbolOf(edge)] = index
            if (edge < 0) break
            index++
        }
    }

    private fun edge(index: Int) = data.getInt(edgeBase + (index shl 2))
    private fun symbolOf(edge: Int) = (edge ushr SYMBOL_SHIFT) and SYMBOL_MASK
    private fun codeOf(edge: Int) = (edge ushr CODE_SHIFT) and CODE_MASK

    private fun symbolOf(char: Char): Int {
        val c = if (char == '’') '\'' else char
        return if (c.code < 128) asciiSymbols[c.code].toInt() else symbols.binarySearch(c).coerceAtLeast(-1)
    }

    /** The edge of the node starting at [node] that spells [symbol], or -1. */
    private fun find(node: Int, symbol: Int): Int {
        var index = node
        while (true) {
            val edge = edge(index)
            val spelled = symbolOf(edge)
            if (spelled == symbol) return index
            if (spelled > symbol || edge < 0) return -1
            index++
        }
    }

    /** Whether [text], spelled as [case] says, is listed. */
    fun contains(text: CharSequence, case: Case = Case.AS_WRITTEN): Boolean {
        if (edgeCount == 0 || text.isEmpty()) return false
        var edge = 0
        for (i in 0 until text.length) {
            val char = text[i]
            val letter = when (case) {
                Case.AS_WRITTEN -> char
                Case.LOWERCASE -> char.lowercaseChar()
                Case.CAPITALIZED -> if (i == 0) char.lowercaseChar().uppercaseChar() else char.lowercaseChar()
            }
            val symbol = symbolOf(letter)
            if (symbol < 0) return false
            val index = if (i == 0) rootEdges[symbol] else {
                val target = edge and TARGET_MASK
                if (target == 0) return false
                find(target, symbol)
            }
            if (index < 0) return false
            edge = edge(index)
        }
        return codeOf(edge) != 0
    }

    private fun fold(char: Char) = if (char == '’') '\'' else char.lowercaseChar()

    /**
     * Whether a listed word as long as [text] has its letters at every offset outside [open], where
     * any letter fits. Case is ignored.
     */
    fun fits(text: CharSequence, open: Set<Int>): Boolean {
        if (edgeCount == 0 || text.isEmpty()) return false
        val wanted = CharArray(text.length) { fold(text[it]) }
        val any = BooleanArray(text.length) { it in open }
        fun search(node: Int, depth: Int): Boolean {
            var index = node
            while (true) {
                val edge = edge(index)
                if (any[depth] || folded[symbolOf(edge)] == wanted[depth]) {
                    if (depth == wanted.lastIndex) {
                        if (codeOf(edge) != 0) return true
                    } else {
                        val target = edge and TARGET_MASK
                        if (target != 0 && search(target, depth + 1)) return true
                    }
                }
                if (edge < 0) return false
                index++
            }
        }
        return search(0, 0)
    }

    /**
     * Calls [found] with every listed word within [maxDistance] edits of [text], ignoring case.
     * An edit inserts, deletes or substitutes a letter, or swaps two adjacent ones. Words are
     * reported as listed, with their distance and level.
     */
    fun near(text: CharSequence, maxDistance: Int, found: (word: String, distance: Int, level: Int) -> Unit) {
        if (edgeCount == 0) return
        val wanted = CharArray(text.length) { fold(text[it]) }
        val length = wanted.size
        // One edit-distance row per letter of the path. Words that share a beginning share its
        // rows, and a path whose row has nothing within reach is not followed further.
        val rows = Array(length + maxDistance + 1) { IntArray(length + 1) }
        for (i in 0..length) rows[0][i] = i
        val spelled = CharArray(rows.size)
        val letters = CharArray(rows.size)
        fun search(node: Int, depth: Int) {
            if (depth == rows.lastIndex) return
            val row = rows[depth]
            val next = rows[depth + 1]
            var index = node
            while (true) {
                val edge = edge(index)
                val symbol = symbolOf(edge)
                val letter = folded[symbol]
                next[0] = depth + 1
                var lowest = next[0]
                for (i in 1..length) {
                    var cost = minOf(row[i] + 1, next[i - 1] + 1, row[i - 1] + if (letter == wanted[i - 1]) 0 else 1)
                    if (depth > 0 && i > 1 && letter == wanted[i - 2] && letters[depth - 1] == wanted[i - 1]) {
                        cost = minOf(cost, rows[depth - 1][i - 2] + 1)
                    }
                    next[i] = cost
                    if (cost < lowest) lowest = cost
                }
                spelled[depth] = symbols[symbol]
                letters[depth] = letter
                val code = codeOf(edge)
                if (code != 0 && next[length] <= maxDistance) {
                    found(String(spelled, 0, depth + 1), next[length], levels[code - 1])
                }
                val target = edge and TARGET_MASK
                if (lowest <= maxDistance && target != 0) search(target, depth + 1)
                if (edge < 0) return
                index++
            }
        }
        search(0, 0)
    }

    /** Every word with its level, in ascending order. */
    fun forEachWord(action: (word: String, level: Int) -> Unit) {
        if (edgeCount == 0) return
        val spelled = CharArray(MAX_WORD_LENGTH)
        fun visit(node: Int, depth: Int) {
            var index = node
            while (true) {
                val edge = edge(index)
                spelled[depth] = symbols[symbolOf(edge)]
                val code = codeOf(edge)
                if (code != 0) action(String(spelled, 0, depth + 1), levels[code - 1])
                val target = edge and TARGET_MASK
                if (target != 0) visit(target, depth + 1)
                if (edge < 0) return
                index++
            }
        }
        visit(0, 0)
    }

    /** Throws unless every edge is in range and leads forward, so that no walk can loop. */
    fun verify() {
        for (index in 0 until edgeCount) {
            val edge = edge(index)
            val target = edge and TARGET_MASK
            require(target == 0 || target in index + 1 until edgeCount) { "Edge $index leads to $target" }
            require(symbolOf(edge) < symbols.size && codeOf(edge) <= levels.size) { "Edge $index is out of range" }
        }
        require(edgeCount == 0 || edge(edgeCount - 1) < 0) { "The last node has no end" }
    }

    companion object {
        private val MAGIC = "VIVEDAWG".toByteArray(Charsets.US_ASCII)
        private const val VERSION = 1
        private const val HEADER_SIZE = 21
        private const val MAX_SYMBOLS = 128
        private const val MAX_LEVELS = 15
        const val MAX_WORD_LENGTH = 64
        private const val TARGET_MASK = (1 shl 20) - 1
        private const val SYMBOL_SHIFT = 20
        private const val SYMBOL_MASK = 0x7F
        private const val CODE_SHIFT = 27
        private const val CODE_MASK = 0xF
        private const val LAST = 1 shl 31

        val EMPTY = WordGraph(ByteBuffer.wrap(compile(emptyList())))

        /** Compiles a list of `word level` lines in ascending order, as the bundled list is kept. */
        fun compile(lines: BufferedReader): ByteArray = compile(
            lines.lineSequence().filter(String::isNotBlank).map { line ->
                val space = line.indexOf(' ')
                line.substring(0, space) to line.substring(space + 1).trim().toInt()
            }.toList(),
        )

        /**
         * Compiles [words], in ascending order and without repeats, each with a level from 0 to 255.
         * Words share their beginnings as they arrive in order, and each finished ending is replaced
         * by an equal one already built, as Daciuk, Mihov, Watson and Watson build minimal automata
         * from sorted input.
         */
        fun compile(words: List<Pair<String, Int>>): ByteArray {
            val alphabet = words.flatMapTo(sortedSetOf()) { it.first.asIterable() }.toCharArray()
            val levels = words.mapTo(sortedSetOf()) { it.second }.toIntArray()
            require(alphabet.size <= MAX_SYMBOLS) { "${alphabet.size} distinct characters, at most $MAX_SYMBOLS" }
            require(levels.size <= MAX_LEVELS && levels.all { it in 0..255 }) { "Levels must be 0–255, at most $MAX_LEVELS of them" }

            val root = Node()
            val path = arrayListOf(root)
            val built = HashMap<Ending, Node>()
            fun finish(depth: Int) {
                while (path.size - 1 > depth) {
                    val node = path.removeAt(path.lastIndex)
                    val ending = Ending(node)
                    val same = built[ending]
                    if (same != null) {
                        path.last().edges.last().target = same
                    } else {
                        node.id = built.size
                        built[ending] = node
                    }
                }
            }
            var previous = ""
            for ((word, level) in words) {
                require(word.length in 1..MAX_WORD_LENGTH) { "\"$word\" is not 1 to $MAX_WORD_LENGTH characters" }
                require(word > previous) { "\"$word\" follows \"$previous\": words must ascend without repeats" }
                var shared = 0
                while (shared < minOf(word.length, previous.length) && word[shared] == previous[shared]) shared++
                finish(shared)
                for (i in shared until word.length) {
                    val node = Node()
                    path.last().edges += Edge(alphabet.binarySearch(word[i]), node)
                    path += node
                }
                path[word.length - 1].edges.last().code = levels.binarySearch(level) + 1
                previous = word
            }
            finish(0)

            // Parents before children, so that every edge leads forward.
            val order = ArrayList<Node>()
            fun visit(node: Node) {
                node.placed = true
                for (edge in node.edges) if (edge.target.edges.isNotEmpty() && !edge.target.placed) visit(edge.target)
                order += node
            }
            if (root.edges.isNotEmpty()) visit(root)
            order.reverse()
            var edgeCount = 0
            for (node in order) {
                node.offset = edgeCount
                edgeCount += node.edges.size
            }
            require(edgeCount <= TARGET_MASK) { "$edgeCount edges, at most $TARGET_MASK" }

            val edgeBase = (HEADER_SIZE + levels.size + 2 * alphabet.size + 3) and 3.inv()
            val out = ByteBuffer.allocate(edgeBase + 4 * edgeCount).order(ByteOrder.LITTLE_ENDIAN)
            out.put(MAGIC).putShort(VERSION.toShort()).putShort(alphabet.size.toShort())
                .putInt(words.size).putInt(edgeCount).put(levels.size.toByte())
            for (level in levels) out.put(level.toByte())
            for (char in alphabet) out.putChar(char)
            out.position(edgeBase)
            for (node in order) {
                for ((i, edge) in node.edges.withIndex()) {
                    val target = if (edge.target.edges.isEmpty()) 0 else edge.target.offset
                    out.putInt(
                        target or (edge.symbol shl SYMBOL_SHIFT) or (edge.code shl CODE_SHIFT) or
                            (if (i == node.edges.lastIndex) LAST else 0),
                    )
                }
            }
            return out.array()
        }
    }

    private class Edge(val symbol: Int, var target: Node) {
        var code = 0
    }

    private class Node {
        val edges = ArrayList<Edge>(2)
        var id = -1
        var placed = false
        var offset = -1
    }

    /** What a finished node spells onward: two nodes with equal endings are interchangeable. */
    private class Ending(node: Node) {
        private val key = IntArray(node.edges.size * 3).also { key ->
            for ((i, edge) in node.edges.withIndex()) {
                key[3 * i] = edge.symbol
                key[3 * i + 1] = edge.code
                key[3 * i + 2] = edge.target.id
            }
        }
        private val hash = key.contentHashCode()
        override fun hashCode() = hash
        override fun equals(other: Any?) = other is Ending && key.contentEquals(other.key)
    }
}
