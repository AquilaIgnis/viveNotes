package com.vivenotes.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vivenotes.ai.InkWord
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HandwritingSpellingTest {
    @Test fun offlineDictionaryAndBothDismissalsSurviveReopening() {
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
        val issue = SpellingIssue("page", 1L, "", first)
        try {
            val service = HandwritingSpelling(isolated)
            assertEquals(listOf(first, second), service.misspellings("page", words))
            assertTrue("receive" in service.suggestions("recieve"))
            service.dismiss(issue, all = false)
            val reopened = HandwritingSpelling(isolated)
            assertEquals(listOf(second), reopened.misspellings("page", words))
            assertEquals(listOf(first, second), reopened.misspellings("other page", words))
            reopened.dismiss(issue.copy(word = second), all = true)
            assertTrue(HandwritingSpelling(isolated).misspellings("other page", words).isEmpty())
        } finally {
            target.deleteSharedPreferences(name)
        }
    }
}
