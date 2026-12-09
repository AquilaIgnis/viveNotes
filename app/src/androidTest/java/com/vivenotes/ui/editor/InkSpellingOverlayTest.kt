package com.vivenotes.ui.editor

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.platform.app.InstrumentationRegistry
import com.vivenotes.R
import com.vivenotes.ai.InkWord
import com.vivenotes.data.EditorDefaults
import com.vivenotes.data.HandwritingSpelling
import com.vivenotes.data.PenPreset
import com.vivenotes.data.SpellingIssue
import com.vivenotes.ink.InkCodec
import com.vivenotes.model.PageStyle
import com.vivenotes.ui.theme.ViveNotesTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class InkSpellingOverlayTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    // The recognition bounds omit punctuation that shares this word's ink strokes.
    private val issue = SpellingIssue("page", InkWord("recieve", 50f, 100f, 150f, 125f, listOf("ink"), false))
    private var issues by mutableStateOf(listOf(issue))
    private var page by mutableStateOf("page")
    private var enabled by mutableStateOf(true)
    private var drawing by mutableStateOf(false)
    private var erasing by mutableStateOf(false)
    private var zoom by mutableFloatStateOf(1f)
    private var written by mutableIntStateOf(0)
    private val dismissals = mutableListOf<Boolean>()
    private val guideClose get() = compose.onNodeWithContentDescription(context.getString(R.string.spelling_dismiss_guide))

    private fun openEditor() {
        val spelling = HandwritingSpelling(context)
        val pen = InkCodec.brushFor(PenPreset())
        compose.setContent {
            ViveNotesTheme {
                EditorPane(
                    title = "", createdAt = 0L, defaults = EditorDefaults(), style = PageStyle(hideTitle = true),
                    zoom = zoom, pageId = page, pageRevision = 0, outlines = emptyList(), textArmed = false,
                    onTitleChange = {}, initialBlocksFor = { emptyList() }, commands = emptyFlow(),
                    onBlocksChanged = { _, _ -> }, onSelectionChanged = {}, onMarkArmed = {},
                    onCreateOutline = { _, _ -> error("unexpected text input") }, onMoveOutline = { _, _, _ -> },
                    onResizeOutline = { _, _ -> }, onSetOutlineMinHeight = { _, _ -> }, onOutlineBlurred = {},
                    onCanvasMeasured = { _, _ -> }, showPrintMargins = false,
                    brush = pen.takeUnless { erasing }, erasing = erasing, allowFinger = drawing,
                    onPartialErase = { issues = emptyList() }, onStrokeFinished = { written++ },
                    spellingEnabled = enabled, spellingIssues = issues.filter { it.pageId == page },
                    spellingSuggestions = { withContext(Dispatchers.Default) { spelling.suggestions(it.word.text) } },
                    onDismissSpelling = { _, all -> dismissals += all },
                )
            }
        }
    }

    private fun openMenu() {
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { click(Offset(100.dp.toPx(), 112.dp.toPx())) }
    }

    private fun chooseGuide() {
        openMenu()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("receive").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("receive").performClick()
        guideClose.assertIsDisplayed()
    }

    @Test fun guideStaysAboveTheWordThroughRewritingAndCanBeDismissed() {
        openEditor()
        chooseGuide()
        val original = guideClose.getUnclippedBoundsInRoot()
        assertTrue(original.bottom <= 100.dp)
        compose.runOnIdle {
            assertEquals(0, written)
            erasing = true
            drawing = true
        }

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            swipe(Offset(55.dp.toPx(), 112.dp.toPx()), Offset(140.dp.toPx(), 112.dp.toPx()))
        }
        compose.waitUntil(5_000) { issues.isEmpty() }
        guideClose.assertIsDisplayed()
        compose.runOnIdle { erasing = false }
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(60.dp.toPx(), 112.dp.toPx()))
            moveTo(Offset(75.dp.toPx(), 105.dp.toPx()))
            moveTo(Offset(95.dp.toPx(), 118.dp.toPx()))
            up()
        }
        compose.waitUntil(5_000) { written == 1 }
        compose.onNodeWithText("receive").assertIsDisplayed()
        compose.runOnIdle { zoom = 1.5f }
        val zoomed = guideClose.getUnclippedBoundsInRoot()
        assertEquals(original.width.value, zoomed.width.value, 1f)
        assertEquals(50f, (zoomed.top - original.top).value, 2f)
        guideClose.performTouchInput { click() }
        compose.onNodeWithText("receive").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, written)
            assertTrue(dismissals.isEmpty())
        }
    }

    @Test fun guideIsScopedToTheOpenPageAndSpellingSetting() {
        openEditor()
        chooseGuide()
        compose.runOnIdle { page = "other page" }
        guideClose.assertDoesNotExist()
        compose.runOnIdle { page = "page" }
        guideClose.assertDoesNotExist()
        chooseGuide()
        compose.runOnIdle { enabled = false }
        guideClose.assertDoesNotExist()
        compose.runOnIdle { enabled = true }
        guideClose.assertDoesNotExist()
    }

    @Test fun scrollingMovesTheGuideBelowTheWordAtTheTopAndHidesItOffscreen() {
        var scroll by mutableFloatStateOf(0f)
        compose.setContent {
            val density = LocalDensity.current.density
            ViveNotesTheme {
                SpellingGuideBubble(SpellingGuide(issue.word, "receive"), pageToView = {
                    inkPageToView(1f, density, 0f, scroll * density)
                }, onDismiss = {})
            }
        }
        val initial = guideClose.getUnclippedBoundsInRoot()
        compose.runOnIdle { scroll = 95f }
        assertTrue(guideClose.getUnclippedBoundsInRoot().top >= 30.dp)
        compose.runOnIdle { scroll = 150f }
        guideClose.assertIsNotDisplayed()
        compose.runOnIdle { scroll = 0f }
        assertEquals(initial, guideClose.getUnclippedBoundsInRoot())
    }

    @Test fun ignoreAndAddRemainIndependentOfTheGuide() {
        openEditor()
        for (action in listOf(R.string.spelling_ignore, R.string.spelling_add)) {
            openMenu()
            compose.onNodeWithText(context.getString(action)).performClick()
            guideClose.assertDoesNotExist()
        }
        compose.runOnIdle { assertEquals(listOf(false, true), dismissals) }
    }
}
