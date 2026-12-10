package com.vivenotes.data

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.Python
import com.vivenotes.ai.InkWord
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HandwritingSpellingTest {
    @Test fun packagedDictionaryRecognizesAndRanksHandwritingWithoutStartingPython() {
        val pythonWasRunning = Python.isStarted()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val started = SystemClock.elapsedRealtime()
        val dictionary = context.assets.open("spelling/en_US.txt").bufferedReader().use(::EnglishSpellingDictionary)
        val loaded = SystemClock.elapsedRealtime()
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
        assertEquals(pythonWasRunning, Python.isStarted())
        Log.i("HandwritingSpellingTest", "Dictionary load ${loaded - started} ms, " +
            "corpus checks and 11 suggestion requests ${SystemClock.elapsedRealtime() - loaded} ms, " +
            "Python started before/after: $pythonWasRunning/${Python.isStarted()}")
    }

    @Test fun offlineDictionaryAndBothDismissalsSurviveReopening() {
        val pythonWasRunning = Python.isStarted()
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "ink-spelling-test-" + java.util.UUID.randomUUID()
        val isolated = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(requested: String, mode: Int) =
                target.getSharedPreferences(if (requested == "handwriting_spelling") name else requested, mode)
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
        }
    }
}
