package com.vivenotes.ui.editor

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import com.vivenotes.FlakyOnEmulator
import com.vivenotes.data.EditorDefaults
import com.vivenotes.model.Block
import com.vivenotes.model.Orientation
import com.vivenotes.model.Outline
import com.vivenotes.model.PageStyle
import com.vivenotes.model.PaperSize
import com.vivenotes.model.RuleLines
import com.vivenotes.model.newTable
import com.vivenotes.ink.InkPoint
import com.vivenotes.richtext.FormatCommand
import com.vivenotes.richtext.SelectionState
import com.vivenotes.ui.OutlineBox
import com.vivenotes.ui.theme.ViveNotesTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * What the View tab does to the page.
 *
 * The one that matters is the pair of tap tests. Zoom is a layer transform, and a transform that
 * scales what is drawn but not where touches land is the classic way to break an editor: text would
 * appear under the finger while the caret went somewhere else. That is invisible in the code and
 * obvious only when something actually taps the screen.
 *
 * **Needs a large-screen device**, which is what the app targets and what CI
 * runs on. [zoomScalesWhatIsDrawnWithoutRelayingOutThePage] measures the sheet against the window,
 * so on a phone-sized window the sheet is already clipped at 1x and the comparison is meaningless.
 */
class PageViewTest {

    @get:Rule
    val compose = createComposeRule()

    // Held as state and composed once, because a Compose test may only set its content once —
    // tests that compare two settings drive them through here rather than recomposing from scratch.
    private val style = mutableStateOf(PageStyle())
    private val zoom = mutableFloatStateOf(1f)
    private val title = mutableStateOf("A page")
    private val outlines = mutableStateOf(emptyList<OutlineBox>())
    private val tables = mutableStateOf(emptyList<Outline.Table>())
    private val shapes = mutableStateOf(emptyList<Outline.Shape>())
    private var composed = false
    private lateinit var density: Density
    private lateinit var activity: Activity
    private var created: Pair<Float, Float>? = null
    private var pasted: InkPoint? = null
    private var pinched: Float? = null
    private var committed = 0
    private var undone = 0
    private val readMode = mutableStateOf(false)
    private val hasClipboard = mutableStateOf(false)
    private val textArmed = mutableStateOf(true)
    private val commands = MutableSharedFlow<FormatCommand>(extraBufferCapacity = 4)
    private val selection = mutableStateOf(SelectionState())

    private fun setPage(
        style: PageStyle = PageStyle(),
        zoom: Float = 1f,
        title: String = "A page",
        outlines: List<OutlineBox> = emptyList(),
        tables: List<Outline.Table> = emptyList(),
        shapes: List<Outline.Shape> = emptyList(),
        hasClipboard: Boolean = false,
        textArmed: Boolean = true,
        readMode: Boolean = false,
    ) {
        created = null
        pasted = null
        pinched = null
        committed = 0
        undone = 0
        this.readMode.value = readMode
        this.hasClipboard.value = hasClipboard
        this.textArmed.value = textArmed
        this.style.value = style
        this.zoom.floatValue = zoom
        this.title.value = title
        this.outlines.value = outlines
        this.tables.value = tables
        this.shapes.value = shapes
        if (!composed) {
            composed = true
            compose.setContent {
                density = LocalDensity.current
                activity = checkNotNull(LocalActivity.current)
                ViveNotesTheme {
                    EditorPane(
                        title = this.title.value,
                        createdAt = 0L,
                        defaults = EditorDefaults(),
                        style = this.style.value,
                        zoom = this.zoom.floatValue,
                        // Fed straight back in, the way the ViewModel does it: a pinch that does not
                        // reach the page it is zooming would pass a test and do nothing on screen.
                        onZoomPinched = {
                            pinched = it
                            this.zoom.floatValue = it
                        },
                        onZoomCommitted = { committed++ },
                        onTwoFingerDoubleTap = { undone++ },
                        onTitleChange = {},
                        outlines = this.outlines.value,
                        pageRevision = 0,
                        initialBlocksFor = { listOf(Block.empty()) },
                        commands = commands,
                        onBlocksChanged = { _, _ -> },
                        onSelectionChanged = { selection.value = it },
                        onMarkArmed = {},
                        onCreateOutline = { x, y -> created = x to y; "new-outline" },
                        textArmed = this.textArmed.value,
                        onMoveOutline = { _, _, _ -> },
                        onResizeOutline = { _, _ -> },
                        onSetOutlineMinHeight = { _, _ -> },
                        onOutlineBlurred = {},
                        tables = this.tables.value,
                        shapes = this.shapes.value,
                        onCanvasMeasured = { _, _ -> },
                        hasClipboard = this.hasClipboard.value,
                        onPaste = { pasted = it },
                        showPrintMargins = false,
                        readMode = this.readMode.value,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    /** Taps the canvas at a point measured from the top-left of the window. */
    private fun tapScreen(xDp: Float, yDp: Float) {
        val offset = with(density) { Offset(xDp.dp.toPx(), yDp.dp.toPx()) }
        compose.onRoot().performTouchInput { click(offset) }
        compose.waitForIdle()
    }

    /** Taps a point measured from the page canvas, independent of where the tablet centres it. */
    private fun tapCanvas(xDp: Float, yDp: Float) {
        val offset = with(density) { Offset(xDp.dp.toPx(), yDp.dp.toPx()) }
        compose.onNodeWithTag(PageTags.CANVAS).performTouchInput { click(offset) }
        compose.waitForIdle()
    }

    private fun pageSize() = compose.onNodeWithTag(PageTags.SURFACE).fetchSemanticsNode().size

    @Test
    fun tappingBareCanvasCreatesAContainerOnlyWhileTheTextToolIsArmed() {
        // The T button had no off state because `DrawTool.None` *was*
        // text mode; with the two separated, putting the tool down has to actually stop the taps.
        setPage(style = PageStyle(hideTitle = true), textArmed = false)

        tapScreen(200f, 300f)

        assertNull("a tap opened a container with the text tool put down", created)

        setPage(style = PageStyle(hideTitle = true), textArmed = true)
        tapScreen(200f, 300f)

        assertNotNull("a tap did not open a container with the text tool armed", created)
    }

    @Test
    fun pickingADrawToolDismissesTheActiveTextCursor() {
        setPage(
            style = PageStyle(hideTitle = true),
            outlines = listOf(OutlineBox("text", 80f, 100f, 360f)),
        )
        compose.onNodeWithTag(OutlineTags.EDITOR).performClick()
        compose.waitUntil(timeoutMillis = 2_000) { selection.value.editorFocused }

        var emitted = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            emitted = commands.tryEmit(FormatCommand.DeactivateTextInput)
        }
        assertTrue(emitted)

        compose.waitUntil(timeoutMillis = 2_000) { !selection.value.editorFocused }
    }

    /**
     * A tap on bare canvas ends text input, wherever it was.
     *
     * The table is the case that made this a bug worth a test. Clearing the *selection* through
     * `ShapeLayer`, which knows nothing about editors, so the table stopped showing a single handle
     * while the cell it had gone on holding kept the caret and the keyboard. Nothing else would have
     * taken them: a cell is a real `EditText` and Compose does not touch the focus of a View it is
     * only hosting.
     */
    @Test
    fun tappingBareCanvasEndsTextInputInATableCell() {
        var next = 0
        val table = newTable(columns = 2, rows = 2, x = 60f, y = 60f) { "cell-${next++}" }
        setPage(
            style = PageStyle(hideTitle = true),
            tables = listOf(table),
            textArmed = false,
        )

        compose.onNodeWithTag(TableTags.cell(table.cellAt(0, 0)!!.id)).performClick()
        compose.waitUntil(timeoutMillis = 2_000) { selection.value.editorFocused }

        // Well below the grid: two default rows and the gutter reach about 160dp down the page.
        tapCanvas(200f, 420f)

        compose.waitUntil(timeoutMillis = 2_000) { !selection.value.editorFocused }
    }

    // --- zoom ------------------------------------------------------------------------------------

    @Test
    fun aTapLandsWhereItWasAimed() {
        // The title is hidden so the canvas starts at the top of the window and the arithmetic is
        // the transform alone, not the transform plus a header height.
        setPage(style = PageStyle(hideTitle = true))

        tapScreen(200f, 300f)

        val (x, y) = created ?: error("tapping empty canvas created no container")
        assertEquals(192f, x, 1f)
        assertEquals(292f, y, 1f)
    }

    /**
     * At 2x, a page point is half as far from the corner as the pixel that shows it. If the tap
     * were not transformed, this would report the same coordinates as the test above.
     */
    @Test
    fun aTapIsInterpretedInPageCoordinatesNotScreenOnes() {
        setPage(style = PageStyle(hideTitle = true), zoom = 2f)

        tapScreen(200f, 300f)

        val (x, y) = created ?: error("tapping empty canvas created no container")
        assertEquals(92f, x, 1f)
        assertEquals(142f, y, 1f)
    }

    @Test
    fun aFingerDoubleTapOffersPasteAtThatPagePositionWithoutCreatingText() {
        setPage(style = PageStyle(hideTitle = true), hasClipboard = true)
        val offset = with(density) { Offset(220.dp.toPx(), 310.dp.toPx()) }

        compose.onRoot().performTouchInput { doubleClick(offset) }
        compose.onNodeWithTag(PageTags.PASTE).assertIsDisplayed()
        assertNull("the first tap of a paste gesture created a text container", created)

        compose.onNodeWithTag(PageTags.PASTE).performClick()

        assertEquals(220f, pasted?.x ?: Float.NaN, 1f)
        assertEquals(310f, pasted?.y ?: Float.NaN, 1f)
        compose.onNodeWithTag(PageTags.PASTE_MENU).assertDoesNotExist()
    }

    /**
     * The menu is placed in view coordinates while the tap that summoned it is in page ones, so at
     * any zoom but 1 the two disagree unless the page transform is applied. It was not, which put
     * the menu at the page coordinate read as a screen one — at 2x, half as far from the corner as
     * the ink it was offering to paste beside, and further still once the page had been scrolled.
     */
    @Test
    fun thePasteMenuIsPlacedAtTheTapRatherThanAtItsUntransformedPageCoordinate() {
        setPage(style = PageStyle(hideTitle = true), hasClipboard = true, zoom = 2f)
        val tap = with(density) { Offset(300.dp.toPx(), 220.dp.toPx()) }
        // Read before the tap: once the menu is up there are two roots and `onRoot` is ambiguous.
        val rootOnScreen = compose.onRoot().fetchSemanticsNode().positionOnScreen

        compose.onRoot().performTouchInput { doubleClick(tap) }
        compose.onNodeWithTag(PageTags.PASTE).assertIsDisplayed()

        // The menu lives in its own Popup window, so root-relative bounds are always (0, 0) for it.
        // Screen coordinates are the only space the two can be compared in.
        val menuOnScreen = compose.onNodeWithTag(PageTags.PASTE_MENU).fetchSemanticsNode().positionOnScreen
        val menuInRoot = Offset(menuOnScreen.x - rootOnScreen.x, menuOnScreen.y - rootOnScreen.y)
        // A dropdown adds its own padding and may shift to stay on screen, so this asserts the menu
        // is *near* the tap rather than exactly on it. The bug it guards missed by 150dp in x.
        val tolerance = with(density) { 96.dp.toPx() }
        assertTrue(
            "paste menu at $menuInRoot is nowhere near the tap at $tap",
            abs(menuInRoot.x - tap.x) < tolerance && abs(menuInRoot.y - tap.y) < tolerance,
        )
    }

    @Test
    fun aDoubleTapHasNoPasteActionWhenTheInkClipboardIsEmpty() {
        setPage(style = PageStyle(hideTitle = true), hasClipboard = false)
        val offset = with(density) { Offset(220.dp.toPx(), 310.dp.toPx()) }

        compose.onRoot().performTouchInput { doubleClick(offset) }

        compose.onNodeWithTag(PageTags.PASTE).assertDoesNotExist()
    }

    /**
     * Zoom is a projection, not a resize: the sheet covers twice the screen at 2x while its layout
     * keeps the size the paper says. That distinction is the design — it is what lets outline
     * coordinates, hit testing and the stored document all stay in page units at any zoom — so both
     * halves are asserted, and the drawn width has to be measured off the pixels because layout
     * geometry is by definition the half that does not move.
     */
    @Test
    fun zoomScalesWhatIsDrawnWithoutRelayingOutThePage() {
        val sheet = PageStyle(hideTitle = true, paper = PaperSize.Billfold, ruleLines = RuleLines.None)
        setPage(style = sheet)
        val natural = sheetWidthOnScreen()
        val laidOut = pageSize().width

        setPage(style = sheet, zoom = 2f)

        assertClose("drawn sheet width", expected = natural * 2, actual = sheetWidthOnScreen(), tolerance = 4)
        assertEquals("the page itself must not be re-laid out", laidOut, pageSize().width)
    }

    // --- two-finger double tap -------------------------------------------------------------------

    /**
     * Two fingers tapped about the middle of the window, [taps] times, [gapMillis] apart. The fingers
     * land a few milliseconds apart, as real ones do.
     */
    private fun twoFingerTaps(taps: Int, gapMillis: Long = 120L) {
        compose.onRoot().performTouchInput {
            repeat(taps) { index ->
                if (index > 0) advanceEventTime(gapMillis)
                down(0, Offset(centerX - 80f, centerY))
                advanceEventTime(15L)
                down(1, Offset(centerX + 80f, centerY))
                advanceEventTime(60L)
                up(0)
                advanceEventTime(10L)
                up(1)
            }
        }
        compose.waitForIdle()
    }

    /**
     * The gesture is the page's, and nothing under the fingers acts on it: with the text tool armed a
     * tap would open a container, and with ink on the clipboard a double tap would offer to paste.
     */
    @Test
    fun twoFingersTappedTwiceUndoAndNothingUnderThemActs() {
        setPage(style = PageStyle(hideTitle = true), hasClipboard = true, textArmed = true)

        twoFingerTaps(2)

        assertEquals("a two-finger double tap is one undo", 1, undone)
        assertNull("a two-finger tap opened a text container", created)
        compose.onNodeWithTag(PageTags.PASTE).assertDoesNotExist()
    }

    @Test
    fun oneTwoFingerTapDoesNothing() {
        setPage(style = PageStyle(hideTitle = true), textArmed = true)

        twoFingerTaps(1)

        assertEquals(0, undone)
        assertNull("a two-finger tap opened a text container", created)
    }

    @Test
    fun twoFingerTapsTooFarApartAreNotADoubleTap() {
        setPage(style = PageStyle(hideTitle = true))

        twoFingerTaps(2, gapMillis = 600L)

        assertEquals(0, undone)
    }

    /** A pinch is not a tap, so a pinch and then a tap is not a double tap either. */
    @Test
    fun aPinchFollowedByATwoFingerTapIsNotAnUndo() {
        setPage(style = PageStyle(hideTitle = true))

        pinch(from = 100f, to = 300f)
        twoFingerTaps(1)

        assertEquals(0, undone)
        assertNotNull("the pinch did not zoom", pinched)
    }

    @Test
    fun readModeIgnoresTheTwoFingerDoubleTap() {
        setPage(style = PageStyle(hideTitle = true), readMode = true)

        twoFingerTaps(2)

        assertEquals(0, undone)
    }

    // --- pinch to zoom ---------------------------------------------------------------------------

    /**
     * Spreads or closes two fingers about the middle of the window, by [from] and [to] half-widths
     * in pixels, and lifts them.
     */
    private fun pinch(from: Float, to: Float) {
        compose.onRoot().performTouchInput {
            down(0, Offset(centerX - from, centerY))
            down(1, Offset(centerX + from, centerY))
            moveTo(0, Offset(centerX - to, centerY))
            moveTo(1, Offset(centerX + to, centerY))
            up(0)
            up(1)
        }
        compose.waitForIdle()
    }

    @Test
    fun twoFingersSpreadingZoomInAndClosingZoomOut() {
        setPage(style = PageStyle(hideTitle = true))

        pinch(from = 100f, to = 300f)
        val spread = pinched ?: error("a two-finger spread reported no zoom")
        assertTrue("spreading did not zoom in: $spread", spread > 1.5f)

        setPage(style = PageStyle(hideTitle = true), zoom = spread)
        pinch(from = 300f, to = 100f)
        val closed = pinched ?: error("a two-finger pinch reported no zoom")
        assertTrue("closing did not zoom out: $closed vs $spread", closed < spread)
    }

    /**
     * One gesture is one preference write. The live steps go somewhere transient precisely so that
     * dragging a pinch across the screen is not sixty writes to DataStore.
     */
    @Test
    fun aPinchIsWrittenDownOnceWhenTheFingersLeave() {
        setPage(style = PageStyle(hideTitle = true))

        pinch(from = 100f, to = 300f)

        assertEquals(1, committed)
    }

    /**
     * The reason this detector is hand-written rather than `detectTransformGestures`: that one zooms
     * with a single finger, which on this page is the scroll and the ink overlay's pan.
     */
    @Test
    fun oneFingerNeverZooms() {
        setPage(style = PageStyle(hideTitle = true))

        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertNull("a one-finger drag zoomed the page", pinched)
        assertEquals(0, committed)
    }

    /** A pinch is not a tap, so it must not leave an empty text container behind it. */
    @Test
    fun aPinchDoesNotOpenATextContainer() {
        setPage(style = PageStyle(hideTitle = true), textArmed = true)

        pinch(from = 100f, to = 300f)

        assertNull("a pinch opened a text container", created)
    }

    /** How far the sheet reaches across the window, in pixels, read off the rendered frame. */
    private fun sheetWidthOnScreen(): Int {
        val image = compose.onRoot().captureToImage()
        val pixels = IntArray(image.width * image.height)
        image.readPixels(pixels)
        val row = image.height / 4
        val paper = pixels[row * image.width]
        var x = 0
        while (x < image.width && pixels[row * image.width + x] == paper) x++
        return x
    }

    // --- paper size ------------------------------------------------------------------------------

    @Test
    fun paperSizeGivesThePageRealBounds() {
        setPage(style = PageStyle(hideTitle = true, paper = PaperSize.A6))

        val size = pageSize()
        val expected = with(density) {
            (PaperSize.A6.widthInches * PageStyle.DP_PER_INCH).dp.roundToPx() to
                (PaperSize.A6.heightInches * PageStyle.DP_PER_INCH).dp.roundToPx()
        }
        assertClose("sheet width", expected = expected.first, actual = size.width)
        assertClose("sheet height", expected = expected.second, actual = size.height)
    }

    @Test
    fun landscapeTurnsTheSheetOnItsSide() {
        setPage(
            style = PageStyle(
                hideTitle = true,
                paper = PaperSize.A6,
                orientation = Orientation.Landscape,
            ),
        )

        val size = pageSize()

        assertTrue("a landscape sheet should be wider than it is tall", size.width > size.height)
    }

    // --- the page's origin -------------------------------------------------------------------------

    /**
     * One coordinate space: an outline at `(0, 0)` is at the sheet's own top-left corner.
     *
     * It used to be measured from a box sitting *below* the title header, so the same y meant one
     * thing to an outline and another to the ruling and the margin guides drawn on the sheet — the
     * guides could not line up with the content they exist to describe.
     *
     * Asserted with the title shown, because that is the case where the two origins came apart.
     */
    @Test
    fun anOutlineAtTheOriginSitsAtThePagesTopLeft() {
        setPage(
            style = PageStyle(paper = PaperSize.A4),
            outlines = listOf(OutlineBox(id = "o", x = 0f, y = 0f, width = 300f)),
        )

        val sheet = compose.onNodeWithTag(PageTags.SURFACE).fetchSemanticsNode().positionInRoot
        val container = compose.onNodeWithTag(OutlineTags.CONTAINER).fetchSemanticsNode().positionInRoot

        assertClose("outline x against the sheet", expected = 0, actual = (container.x - sheet.x).toInt())
        assertClose("outline y against the sheet", expected = 0, actual = (container.y - sheet.y).toInt())
    }

    // --- the sheet binds, or marks -----------------------------------------------------------------

    /**
     * A chosen size hard-sizes the page only while the page can hold what is on it. That is the
     * whole rule: a sheet is a bound when the content fits and a guide when it does not, so choosing
     * A4 can never put work out of reach.
     */
    @Test
    fun aSheetTheContentFitsInsideBindsThePage() {
        setPage(
            style = PageStyle(hideTitle = true, paper = PaperSize.A6),
            outlines = listOf(OutlineBox(id = "o", x = 0f, y = 40f, width = 300f)),
        )

        val sheet = pageSize()
        val expectedHeight = with(density) { (PaperSize.A6.heightInches * PageStyle.DP_PER_INCH).dp.roundToPx() }
        assertClose("the writable area is the sheet", expected = expectedHeight, actual = sheet.height)
        compose.onNodeWithTag(PageTags.SHEET_GUIDE).assertDoesNotExist()
    }

    @Test
    fun contentPastTheSheetMarksItInsteadOfClippingIt() {
        val past = PaperSize.A6.heightInches * PageStyle.DP_PER_INCH + 200f
        setPage(
            style = PageStyle(hideTitle = true, paper = PaperSize.A6),
            outlines = listOf(OutlineBox(id = "o", x = 0f, y = past, width = 300f)),
        )

        val sheetHeight = with(density) { (PaperSize.A6.heightInches * PageStyle.DP_PER_INCH).dp.roundToPx() }
        assertTrue(
            "the page must still reach the content that spilled past the sheet",
            pageSize().height > sheetHeight,
        )
        compose.onNodeWithTag(PageTags.SHEET_GUIDE).assertExists()
    }

    /** A page bound by a sheet has edges: there is nowhere outside it to put anything. */
    @Test
    fun aTapBesideABoundSheetCreatesNothing() {
        setPage(style = PageStyle(hideTitle = true, paper = PaperSize.A6, ruleLines = RuleLines.None))
        val beyond = PaperSize.A6.widthInches * PageStyle.DP_PER_INCH + 80f

        tapScreen(beyond, 200f)
        assertNull("a tap off the sheet started a container", created)

        tapScreen(120f, 200f)
        assertNotNull("a tap on the sheet should still start one", created)
    }

    /** The title owns the band at the top of the page, now that content shares its coordinates. */
    @Test
    fun aTapOnTheTitleBandCreatesNothing() {
        setPage(style = PageStyle(paper = PaperSize.A4))

        tapScreen(300f, PageStyle.TITLE_BAND_DP / 2f)

        assertNull("a tap on the title started a container", created)
    }

    // --- an unbounded page keeps going ---------------------------------------------------------

    /**
     * `Auto` is an endless canvas, not "content plus a margin": scrolling to the bottom has to find
     * more page rather than the end of it. Grown a screenful at a time, so this asserts the step.
     */
    @Test
    fun anAutoPageExtendsAsItIsScrolled() {
        setPage(style = PageStyle(hideTitle = true))
        val before = canvasHeight()

        repeat(3) {
            compose.onRoot().performTouchInput { swipeUp() }
            compose.waitForIdle()
        }

        assertTrue(
            "scrolling to the bottom of an endless page should find more of it: was $before, still $before",
            canvasHeight() > before,
        )
    }

    /** Regression for the first 5% fix, which avoided a crash by cutting the page off at 16,383dp. */
    @Test
    fun fivePercentZoomKeepsContentBelowThePairedConstraintReachable() {
        val bottom = 18_685f + 600f
        setPage(
            style = PageStyle(hideTitle = true),
            zoom = 0.05f,
            outlines = listOf(
                OutlineBox(id = "far", x = 212f, y = 18_685f, width = 1_642f, minHeight = 600f),
            ),
        )

        val bottomPx = with(density) { bottom.dp.roundToPx() }
        assertTrue("the canvas was cut off before the far container", canvasHeight() >= bottomPx)

        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithTag(OutlineTags.CONTAINER).assertIsDisplayed()
    }

    /**
     * A real imported page can be wide and tall at the same time. That pair cannot be encoded as
     * one fixed Compose `Constraints` value even though each coordinate is otherwise valid; the
     * document-space layout must keep both axes rather than cap one or crash.
     */
    @Test
    fun fivePercentZoomKeepsWideAndTallContentReachable() {
        val right = 7_561f + 500f
        val bottom = 18_685f + 600f
        setPage(
            style = PageStyle(hideTitle = true),
            zoom = 0.05f,
            outlines = listOf(
                OutlineBox(id = "far", x = 7_561f, y = 18_685f, width = 500f, minHeight = 600f),
            ),
        )

        val rightPx = with(density) { right.dp.roundToPx() }
        val bottomPx = with(density) { bottom.dp.roundToPx() }
        assertTrue("the canvas was cut off before the far-right content", canvasWidth() >= rightPx)
        assertTrue("the canvas was cut off before the far-bottom content", canvasHeight() >= bottomPx)

        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onNodeWithTag(OutlineTags.CONTAINER).assertIsDisplayed()
    }

    @Test
    fun nonTextContentAlsoDefinesTheRequiredCanvasBounds() {
        val bottom = 18_685f + 600f
        setPage(
            style = PageStyle(hideTitle = true),
            zoom = 0.05f,
            shapes = listOf(
                Outline.Shape(id = "far-shape", x = 212f, y = 18_685f, width = 1_642f, height = 600f),
            ),
        )

        val bottomPx = with(density) { bottom.dp.roundToPx() }
        assertTrue("non-text content was left outside the canvas", canvasHeight() >= bottomPx)
    }

    private fun canvasHeight() = compose.onNodeWithTag(PageTags.CANVAS).fetchSemanticsNode().size.height
    private fun canvasWidth() = compose.onNodeWithTag(PageTags.CANVAS).fetchSemanticsNode().size.width

    // --- title and ruling ------------------------------------------------------------------------

    @Test
    fun hidePageTitleRemovesTheTitleFromThePage() {
        setPage(style = PageStyle(hideTitle = false))
        compose.onNodeWithText("A page").assertIsDisplayed()

        setPage(style = PageStyle(hideTitle = true))

        compose.onNodeWithText("A page").assertDoesNotExist()
    }

    // Asserting on the pixels rather than on state: the ruling is drawn straight to a Canvas, so
    // there is nothing else to inspect, and "the setting changed but nothing was painted" is
    // exactly the failure worth catching. One render per test, because comparing two renders means
    // capturing a frame right after a state change, which is a race the assertion cannot see.

    // **Flatness is measured by how much of the sheet one colour covers, not by a count of one.**
    // `InkOverlay` holds its authoring view for as long as the page is open now, and that view
    // brings a `SurfaceView` with it — which switches `captureToImage` off the render-node path and
    // onto a capture of the screen. Whatever system UI floats over the sheet comes back as paint:
    // the status bar's clock, the app handle, and on a tablet left on its home screen the floating
    // taskbar, which alone covers 7% of an A6 sheet and is in no inset. So this test puts the bars
    // away first, and keeps capturing while they animate off.
    @Test
    fun anUnruledPageIsOneFlatColour() {
        setPage(style = PageStyle(hideTitle = true, paper = PaperSize.A6, ruleLines = RuleLines.None))
        hideSystemBars()

        var flattest = 0f
        try {
            compose.waitUntil(5_000) { largestColourShareInsideThePage().also { flattest = it } > 0.99f }
        } catch (_: ComposeTimeoutException) {
            // Reported below, with the share the last capture found.
        }
        assertTrue("an unruled page should be one flat colour, was $flattest of it", flattest > 0.99f)
    }

    @Test
    fun aSquaredPageIsActuallyRuled() {
        setPage(style = PageStyle(hideTitle = true, paper = PaperSize.A6, ruleLines = RuleLines.GridMedium))

        assertTrue("nothing was painted on a squared page", distinctColoursInsideThePage() > 1)
    }

    @Test
    fun aDottedPageActuallyPaintsDots() {
        setPage(style = PageStyle(hideTitle = true, paper = PaperSize.A6, ruleLines = RuleLines.Dotted))

        assertTrue("nothing was painted on a dotted page", distinctColoursInsideThePage() > 1)
    }

    @Test
    fun aHexagonalPageActuallyPaintsItsGrid() {
        setPage(style = PageStyle(hideTitle = true, paper = PaperSize.A6, ruleLines = RuleLines.Hexagonal))

        assertTrue("nothing was painted on a hexagonal page", distinctColoursInsideThePage() > 1)
    }

    @Test
    @FlakyOnEmulator
    fun aHexagonalPageUsesPointyTopCellsWithVerticalSides() {
        setPage(style = PageStyle(hideTitle = true, paper = PaperSize.A6, ruleLines = RuleLines.Hexagonal))

        val image = compose.onNodeWithTag(PageTags.SURFACE).captureToImage()
        val pixels = IntArray(image.width * image.height)
        image.readPixels(pixels)
        val side = RuleLines.Hexagonal.spacingDp * density.density
        val width = sqrt(3f) * side
        // Row 2 is not offset. Column 2 is far enough inside the page to avoid the sheet border.
        val centerX = width / 2f + 2f * width
        val centerY = side + 2f * side * 1.5f
        val edgeX = (centerX + width / 2f).roundToInt()
        val margin = 3f * density.density
        val firstY = (centerY - side / 2f + margin).roundToInt()
        val lastY = (centerY + side / 2f - margin).roundToInt()
        val background = pixels[centerY.roundToInt() * image.width + centerX.roundToInt()]

        val paintedRows = (firstY..lastY).count { y ->
            ((edgeX - 2)..(edgeX + 2)).any { x -> pixels[y * image.width + x] != background }
        }
        val sampledRows = lastY - firstY + 1

        assertTrue(
            "hexagonal paper has no continuous vertical side: $paintedRows/$sampledRows rows painted",
            paintedRows >= sampledRows * 3 / 4,
        )
    }

    /** Takes the status bar, the taskbar and the app handle off the screen, for this test's window only. */
    private fun hideSystemBars() {
        compose.runOnIdle {
            WindowCompat.getInsetsController(activity.window, activity.window.decorView).run {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    /** The share of the sheet held by its commonest colour — 1f for a page nothing is painted on. */
    private fun largestColourShareInsideThePage(): Float {
        val image = compose.onNodeWithTag(PageTags.SURFACE).captureToImage()
        val pixels = IntArray(image.width * image.height)
        image.readPixels(pixels)
        val inset = 8
        val counts = HashMap<Int, Int>()
        var total = 0
        for (y in inset until image.height - inset) {
            for (x in inset until image.width - inset) {
                val colour = pixels[y * image.width + x]
                counts[colour] = (counts[colour] ?: 0) + 1
                total++
            }
        }
        return (counts.values.maxOrNull() ?: 0).toFloat() / total
    }

    /** Colours within the sheet, kept clear of its own border. */
    private fun distinctColoursInsideThePage(): Int {
        val image = compose.onNodeWithTag(PageTags.SURFACE).captureToImage()
        val pixels = IntArray(image.width * image.height)
        image.readPixels(pixels)
        val inset = 8
        val seen = HashSet<Int>()
        for (y in inset until image.height - inset) {
            for (x in inset until image.width - inset) {
                seen += pixels[y * image.width + x]
            }
        }
        return seen.size
    }

    private fun assertClose(what: String, expected: Int, actual: Int, tolerance: Int = 2) {
        assertTrue("$what: expected about $expected px, was $actual", abs(expected - actual) <= tolerance)
    }
}
