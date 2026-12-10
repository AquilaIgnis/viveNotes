package com.vivenotes.data

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import com.vivenotes.ai.InkWord
import java.io.File
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HandwritingSpellingTest {
    @Test fun packagedDictionaryRecognizesAndRanksHandwritingWithoutStartingPython() {
        val pythonWasRunning = Python.isStarted()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = Runtime.getRuntime()
        runtime.gc()
        val heap = runtime.totalMemory() - runtime.freeMemory()
        val started = SystemClock.elapsedRealtimeNanos()
        val graph = context.assets.wordGraph(ENGLISH_WORDS_ASSET)
        val dictionary = EnglishSpellingDictionary(graph)
        val loaded = SystemClock.elapsedRealtimeNanos()
        runtime.gc()
        val heapAfter = runtime.totalMemory() - runtime.freeMemory()
        // Stored uncompressed, so the graph is mapped instead of read into the heap.
        assertTrue(graph.outsideHeap)
        val examples = mapOf(
            "recieve" to "receive", "speling" to "spelling", "misspeled" to "misspelled",
            "seperete" to "separate", "freind" to "friend", "becuase" to "because",
            "necesary" to "necessary", "addres" to "address", "writng" to "writing", "tomorow" to "tomorrow",
        )
        for ((typo, intended) in examples) {
            assertFalse(typo, dictionary.knows(typo))
            assertTrue(intended, dictionary.knows(intended))
            val suggestions = dictionary.suggestions(typo)
            assertTrue("$typo -> $suggestions", intended in suggestions)
            assertTrue(suggestions.size <= 3)
        }
        for (word in listOf("London", "Alice’s", "couldn't", "Couldn’t", "reconsidered", "notebooks", "organizing")) {
            assertTrue(word, dictionary.knows(word))
        }
        assertTrue("Receive" in dictionary.suggestions("Recieve"))
        val checked = SystemClock.elapsedRealtimeNanos()
        val pageOfWords = examples.flatMap { (typo, intended) -> listOf(typo, intended, intended.uppercase()) }
        repeat(1000) { pageOfWords.forEach(dictionary::knows) }
        val looked = SystemClock.elapsedRealtimeNanos()
        assertEquals(pythonWasRunning, Python.isStarted())
        Log.i("HandwritingSpellingTest", "Dictionary load %.2f ms, heap %+d KiB; corpus checks and 11 suggestion requests %.1f ms; %d lookups %.1f ms; Python started before/after: %s/%s"
            .format((loaded - started) / 1e6, (heapAfter - heap) / 1024, (checked - loaded) / 1e6, 1000 * pageOfWords.size,
                (looked - checked) / 1e6, pythonWasRunning, Python.isStarted()))
    }

    @Test fun offlineDictionaryAndBothDismissalsSurviveReopening() {
        val pythonWasRunning = Python.isStarted()
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "ink-spelling-test-" + java.util.UUID.randomUUID()
        val files = File(target.cacheDir, name)
        val isolated = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(requested: String, mode: Int) =
                target.getSharedPreferences(if (requested == "handwriting_spelling") name else requested, mode)
            override fun getFilesDir() = files
        }
        val first = InkWord("recieve", 0f, 0f, 60f, 18f, listOf("one"), true)
        val second = first.copy(strokeIds = listOf("two"))
        val words = listOf(first, second, first.copy(text = "receive"))
        val issue = SpellingIssue("page", first)
        try {
            // Existing installs have these literal keys from the original spelling engine.
            isolated.getSharedPreferences("handwriting_spelling", Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", true)
                .putBoolean("en-US/reader'sword", true)
                .putBoolean("ignore/old page/one/en-US/recieve", true).commit()
            val service = HandwritingSpelling(isolated)
            assertTrue(service.enabled.value)
            assertTrue(service.Page("page").misspellings(listOf(first.copy(text = "Reader’sword"))).isEmpty())
            // The added word moved from its preference key into the personal dictionary's file.
            val prefs = isolated.getSharedPreferences("handwriting_spelling", Context.MODE_PRIVATE)
            assertFalse(prefs.contains("en-US/reader'sword"))
            assertTrue(prefs.contains("ignore/old page/one/en-US/recieve"))
            assertTrue(File(files, "spelling/personal-en_US.dawg").isFile)
            assertEquals(listOf(second), service.Page("old page").misspellings(words))
            assertEquals(listOf(first, second), service.Page("page").misspellings(words))
            assertTrue("receive" in service.suggestions("recieve"))
            service.dismiss(issue, all = false)
            val reopened = HandwritingSpelling(isolated)
            assertEquals(listOf(second), reopened.Page("page").misspellings(words))
            assertEquals(listOf(first, second), reopened.Page("other page").misspellings(words))
            reopened.dismiss(issue.copy(word = second), all = true)
            assertTrue(HandwritingSpelling(isolated).Page("other page").misspellings(words).isEmpty())
            assertEquals(pythonWasRunning, Python.isStarted())
        } finally {
            target.deleteSharedPreferences(name)
            files.deleteRecursively()
        }
    }

    @Test fun checkingIsOnByDefaultOnlyWhenTheAppRunsInEnglish() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "ink-spelling-test-" + java.util.UUID.randomUUID()
        fun inLanguage(locale: Locale): Context {
            val configuration = Configuration(target.resources.configuration).apply { setLocale(locale) }
            return object : ContextWrapper(target.createConfigurationContext(configuration)) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(requested: String, mode: Int) =
                    target.getSharedPreferences(if (requested == "handwriting_spelling") name else requested, mode)
            }
        }
        try {
            assertTrue(HandwritingSpelling(inLanguage(Locale.US)).enabled.value)
            assertTrue(HandwritingSpelling(inLanguage(Locale.UK)).enabled.value)
            assertFalse(HandwritingSpelling(inLanguage(Locale.GERMANY)).enabled.value)
            assertFalse(HandwritingSpelling(inLanguage(Locale.JAPAN)).enabled.value)
            // Once the writer chooses, the choice holds in any language.
            HandwritingSpelling(inLanguage(Locale.US)).setEnabled(false)
            assertFalse(HandwritingSpelling(inLanguage(Locale.US)).enabled.value)
            HandwritingSpelling(inLanguage(Locale.GERMANY)).setEnabled(true)
            assertTrue(HandwritingSpelling(inLanguage(Locale.GERMANY)).enabled.value)
        } finally {
            target.deleteSharedPreferences(name)
        }
    }
}
