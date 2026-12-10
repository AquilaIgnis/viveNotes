package com.vivenotes.ui.spelling

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vivenotes.ui.theme.ViveNotesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The word list, driven by its inputs as the view model would drive it. */
@RunWith(AndroidJUnit4::class)
class PersonalDictionaryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private var words by mutableStateOf<List<String>?>(null)
    private val removed = mutableListOf<String>()
    private val restored = mutableListOf<String>()

    private fun setScreen() {
        compose.setContent {
            ViveNotesTheme {
                PersonalDictionaryScreen(
                    words = words,
                    onBack = {},
                    // As the view model does: the list comes back without the word.
                    onRemove = { word -> removed += word; words = words?.minus(word) },
                    onRestore = { word -> restored += word; words = words?.plus(word)?.sorted() },
                )
            }
        }
    }

    @Test
    fun aListStillLoadingIsNotShownAsEmpty() {
        setScreen()
        compose.onNodeWithTag(PersonalDictionaryTags.LOADING).assertIsDisplayed()
        compose.onNodeWithTag(PersonalDictionaryTags.EMPTY).assertDoesNotExist()

        words = emptyList()
        compose.onNodeWithTag(PersonalDictionaryTags.EMPTY).assertIsDisplayed()
        compose.onNodeWithTag(PersonalDictionaryTags.COUNT).assertTextEquals("0 words")
    }

    @Test
    fun searchNarrowsTheListAndTheCountSaysHowMany() {
        words = listOf("o'clock", "vivenotes", "zettel", "zettelkasten")
        setScreen()
        compose.onNodeWithTag(PersonalDictionaryTags.COUNT).assertTextEquals("4 words")
        compose.onNodeWithTag(PersonalDictionaryTags.row("vivenotes")).assertIsDisplayed()

        compose.onNodeWithTag(PersonalDictionaryTags.SEARCH).performTextInput("Zett")
        compose.onNodeWithTag(PersonalDictionaryTags.COUNT).assertTextEquals("4 words · 2 matches")
        compose.onNodeWithTag(PersonalDictionaryTags.row("zettel")).assertIsDisplayed()
        compose.onNodeWithTag(PersonalDictionaryTags.row("zettelkasten")).assertIsDisplayed()
        compose.onNodeWithTag(PersonalDictionaryTags.row("vivenotes")).assertDoesNotExist()

        compose.onNodeWithTag(PersonalDictionaryTags.SEARCH).performTextInput("q")
        compose.onNodeWithTag(PersonalDictionaryTags.NO_MATCH).assertIsDisplayed()

        compose.onNodeWithTag(PersonalDictionaryTags.CLEAR_SEARCH).performClick()
        compose.onNodeWithTag(PersonalDictionaryTags.COUNT).assertTextEquals("4 words")
        compose.onNodeWithTag(PersonalDictionaryTags.row("vivenotes")).assertIsDisplayed()
    }

    @Test
    fun removingAWordOffersUndo() {
        words = listOf("vivenotes", "zettel")
        setScreen()

        compose.onNodeWithTag(PersonalDictionaryTags.remove("zettel")).performClick()
        assertEquals(listOf("zettel"), removed)
        compose.onNodeWithTag(PersonalDictionaryTags.row("zettel")).assertDoesNotExist()
        compose.onNodeWithTag(PersonalDictionaryTags.COUNT).assertTextEquals("1 word")

        compose.onNodeWithText("Undo").performClick()
        assertEquals(listOf("zettel"), restored)
        compose.onNodeWithTag(PersonalDictionaryTags.row("zettel")).assertIsDisplayed()
        compose.onNodeWithTag(PersonalDictionaryTags.COUNT).assertTextEquals("2 words")
    }
}
