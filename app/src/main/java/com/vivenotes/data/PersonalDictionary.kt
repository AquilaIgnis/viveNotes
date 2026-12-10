package com.vivenotes.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * The words the writer added, compiled into a [WordGraph] file of their own beside the bundled list,
 * as Vim compiles `zg` words into a separate `.add.spl`. Words are kept in lowercase with straight
 * apostrophes, so a word added once is accepted in any capitalization.
 *
 * Adding a word recompiles the list and replaces the file with one rename, so a crash leaves either
 * the old list or the new one. An unreadable file reads as an empty list and is reported to
 * [onUnreadable].
 */
internal class PersonalDictionary(private val file: File, onUnreadable: (Exception) -> Unit = {}) {
    @Volatile
    var graph: WordGraph = try {
        if (file.isFile) WordGraph(ByteBuffer.wrap(file.readBytes())).also(WordGraph::verify) else WordGraph.EMPTY
    } catch (error: IOException) {
        onUnreadable(error)
        WordGraph.EMPTY
    } catch (error: IllegalArgumentException) {
        onUnreadable(error)
        WordGraph.EMPTY
    }
        private set

    /**
     * Adds those of [words] spelled the way the checker reads words, with letters and apostrophes,
     * and saves the list. They are accepted from the moment this returns, even when saving throws.
     *
     * @return whether any of them was new.
     */
    @Synchronized
    @Throws(IOException::class)
    fun add(words: Collection<String>): Boolean {
        val current = graph
        val added = words.mapNotNull(::normalized).filterNot { current.contains(it) }
        if (added.isEmpty()) return false
        val all = sortedSetOf<String>()
        current.forEachWord { word, _ -> all += word }
        all += added
        val bytes = WordGraph.compile(all.map { it to 0 })
        graph = WordGraph(ByteBuffer.wrap(bytes))
        file.parentFile?.mkdirs()
        val pending = File(file.path + ".new")
        FileOutputStream(pending).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        return true
    }

    private companion object {
        val spelling = Regex("""[a-z]+(?:'[a-z]+)*""")

        fun normalized(word: String): String? =
            word.replace('’', '\'').lowercase(Locale.US)
                .takeIf { it.length <= WordGraph.MAX_WORD_LENGTH && spelling.matches(it) }
    }
}
