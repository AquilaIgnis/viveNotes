package com.vivenotes.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.DpSize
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
    private var readMode by mutableStateOf(false)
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
                    readMode = readMode,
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

    @Test fun readModeHidesTheUnderlineAndTheGuideUntilItEnds() {
        val underline = compose.onNodeWithContentDescription(context.getString(R.string.spelling_word, "recieve"))
        openEditor()
        chooseGuide()
        underline.assertExists()

        compose.runOnIdle { readMode = true }
        underline.assertDoesNotExist()
        guideClose.assertDoesNotExist()

        compose.runOnIdle { readMode = false }
        underline.assertExists()
        guideClose.assertIsDisplayed()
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

    @Test fun aTapUnderADescenderOpensTheWordOnTheLineBelow() {
        // Closely spaced lines: the upper word's descender reaches to 140, so its underline sits under
        // its baseline at 122, and the next line's word starts at 128.
        val upper = SpellingIssue("page", InkWord("recieve", 50f, 100f, 150f, 140f, listOf("ink"), false), underline = 122f)
        val lower = SpellingIssue("page", InkWord("wierd", 50f, 128f, 150f, 160f, listOf("next"), true))
        issues = listOf(upper, lower)
        openEditor()
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { click(Offset(100.dp.toPx(), 135.dp.toPx())) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("weird").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("receive").assertDoesNotExist()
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

    @Test fun suggestionsIgnoreAndAddShareOneScrollableRowInANarrowWindow() {
        val choices = listOf("receive", "receiver", "received")
        var added = false
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(DpSize(320.dp, 500.dp))) {
                ViveNotesTheme {
                    SpellingSuggestionMenu(choices, onDismiss = {}, onChoose = {},
                        onIgnore = {}, onAdd = { added = true })
                }
            }
        }
        val ignore = context.getString(R.string.spelling_ignore)
        val add = context.getString(R.string.spelling_add)
        val buttons = (choices + ignore + add).map { compose.onNodeWithText(it) }
        val bounds = buttons.map { it.getUnclippedBoundsInRoot() }
        bounds.zipWithNext().forEach { (previous, next) ->
            assertEquals(previous.top.value, next.top.value, 1f)
            assertTrue(previous.right <= next.left)
        }
        buttons.first().assertIsDisplayed()
        buttons.last().assertIsNotDisplayed().performScrollTo().assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertTrue(added) }
    }

    @Test fun selectedGuideBlursTheInkBehindItAsItChanges() {
        var inkVisible by mutableStateOf(true)
        compose.setContent {
            ViveNotesTheme {
                val density = LocalDensity.current.density
                val pageLayer = rememberGraphicsLayer()
                val inkLayer = rememberGraphicsLayer()
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().recordSpellingBackdrop(pageLayer).drawBehind { drawRect(Color.White) })
                    Box(Modifier.fillMaxSize().recordSpellingBackdrop(inkLayer).drawBehind {
                        if (inkVisible) drawRect(Color.Black, size = Size(100.dp.toPx(), size.height))
                    })
                    SpellingGuideBubble(SpellingGuide(issue.word, "receive"), pageToView = {
                        inkPageToView(1f, density, 0f, 0f)
                    }, backdrop = SpellingGuideBackdrop(pageLayer, inkLayer), onDismiss = {})
                }
            }
        }
        val top = guideClose.getUnclippedBoundsInRoot().top
        val y = with(compose.density) { (top + 5.dp).roundToPx() }
        val center = with(compose.density) { 100.dp.roundToPx() }
        val step = with(compose.density) { 25.dp.roundToPx() }
        compose.waitUntil(5_000) {
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            val mid = pixels[center, y].red
            mid > pixels[center - step, y].red + 0.05f && pixels[center + step, y].red > mid + 0.05f
        }
        compose.runOnIdle { inkVisible = false }
        compose.waitUntil(5_000) {
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            kotlin.math.abs(pixels[center - step, y].red - pixels[center + step, y].red) < 0.02f
        }
    }

    @Test fun menuSoftensASharpEdgeOnThePageBehindIt() {
        var open by mutableStateOf(false)
        compose.setContent {
            ViveNotesTheme {
                Box(Modifier.fillMaxSize().drawBehind {
                    drawRect(Color.White)
                    drawRect(Color.Black, size = Size(size.width / 2, size.height))
                }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(24.dp)) {
                        if (open) SpellingSuggestionMenu(listOf("receive"), onDismiss = {},
                            onChoose = {}, onIgnore = {}, onAdd = {})
                    }
                }
            }
        }
        compose.runOnIdle { open = true }
        compose.waitUntil(5_000) {
            val pixels = compose.onNode(isPopup()).captureToImage().toPixelMap()
            val y = pixels.height / 6
            val dark = pixels[pixels.width / 3, y].red
            val middle = pixels[pixels.width / 2, y].red
            val light = pixels[2 * pixels.width / 3, y].red
            middle > dark + 0.05f && light > middle + 0.05f
        }
    }
}
