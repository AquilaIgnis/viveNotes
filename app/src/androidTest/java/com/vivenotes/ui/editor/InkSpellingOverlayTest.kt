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
import com.vivenotes.data.SpellingChoice
import com.vivenotes.data.SpellingIssue
import com.vivenotes.ui.theme.ViveNotesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class InkSpellingOverlayTest {
    @get:Rule val compose = createComposeRule()

    @Test fun tappingTheWordOffersCorrectionIgnoreAndDictionary() {
        val issue = SpellingIssue("page", 1, "layout", InkWord("recieve", 24f, 60f, 140f, 90f, listOf("stroke"), true))
        val actions = mutableListOf<String>()
        compose.setContent {
            var selected by remember { mutableStateOf<SpellingIssue?>(null) }
            ViveNotesTheme {
                InkSpellingOverlay(listOf(issue), selected, { selected = it },
                    suggestions = { listOf(SpellingChoice("receive", true)) },
                    correct = { _, text -> actions += text },
                    dismiss = { _, all -> actions += if (all) "dictionary" else "once" },
                    directTaps = true, zoom = 1f, density = LocalDensity.current.density,
                    modifier = Modifier.size(280.dp))
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (label in listOf("receive", context.getString(R.string.spelling_ignore), context.getString(R.string.spelling_add))) {
            compose.onNodeWithContentDescription(context.getString(R.string.spelling_word, "recieve")).performClick()
            compose.onNodeWithText(label).performClick()
        }
        compose.runOnIdle { assertEquals(listOf("receive", "once", "dictionary"), actions) }
    }
}
