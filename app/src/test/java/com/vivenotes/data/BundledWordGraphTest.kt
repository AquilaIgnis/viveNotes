package com.vivenotes.data

import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

/**
 * The bundled word graph is `src/spelling/en_US.txt` compiled. After the list changes, this test
 * fails, writes the new graph under `build/spelling/` and says where to copy it.
 */
class BundledWordGraphTest {
    private val source = File("src/spelling/en_US.txt")
    private val asset = File("src/main/assets/$ENGLISH_WORDS_ASSET")

    @Test fun theAssetIsTheCompiledList() {
        val compiled = source.bufferedReader().use(WordGraph::compile)
        if (!asset.isFile || !asset.readBytes().contentEquals(compiled)) {
            val fresh = File("build/spelling/${asset.name}")
            fresh.parentFile!!.mkdirs()
            fresh.writeBytes(compiled)
            fail("${asset.path} is not ${source.path} compiled. Copy ${fresh.absolutePath} over it.")
        }
    }

    @Test fun everyListedWordReadsBackWithItsLevel() {
        val listed = source.readLines().map { it.substringBefore(' ') to it.substringAfter(' ').toInt() }
        val graph = WordGraph(ByteBuffer.wrap(asset.readBytes()))
        graph.verify()
        val read = ArrayList<Pair<String, Int>>(listed.size)
        graph.forEachWord { word, level -> read += word to level }
        assertEquals(listed, read)
        assertEquals(listed.size, graph.wordCount)
        assertTrue(listed.all { graph.contains(it.first) })
    }
}
