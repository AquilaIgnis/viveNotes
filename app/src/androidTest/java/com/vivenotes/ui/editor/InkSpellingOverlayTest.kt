package com.vivenotes.ui.editor

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.vivenotes.R
import androidx.compose.ui.unit.dp
import com.vivenotes.ai.InkWord
import com.vivenotes.data.HandwritingSpelling
import com.vivenotes.data.SpellingChoice
import com.vivenotes.data.SpellingIssue
import com.vivenotes.ui.theme.ViveNotesTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class InkSpellingOverlayTest {
    @get:Rule val compose = createComposeRule()

    @Test fun tappingTheWordOffersCorrectionIgnoreAndDictionary() {
        val issue = SpellingIssue("page", 1, "layout", InkWord("recieve", 24f, 60f, 140f, 90f, listOf("stroke"), true))
        val actions = mutableListOf<String>()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val spelling = HandwritingSpelling(context)
        compose.setContent {
            var selected by remember { mutableStateOf<SpellingIssue?>(null) }
            ViveNotesTheme {
                InkSpellingOverlay(listOf(issue), selected, { selected = it },
                    suggestions = { tapped ->
                        withContext(Dispatchers.Default) {
                            spelling.suggestions(tapped.word.text).map { SpellingChoice(it, true) }
                        }
                    },
                    correct = { _, text -> actions += text },
                    dismiss = { _, all -> actions += if (all) "dictionary" else "once" },
                    directTaps = true, zoom = 1f, density = LocalDensity.current.density,
                    modifier = Modifier.size(280.dp))
            }
        }
        for (label in listOf("receive", context.getString(R.string.spelling_ignore), context.getString(R.string.spelling_add))) {
            compose.onNodeWithContentDescription(context.getString(R.string.spelling_word, "recieve")).performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(label).performClick()
        }
        compose.runOnIdle { assertEquals(listOf("receive", "once", "dictionary"), actions) }
    }
}
