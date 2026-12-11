package com.vivenotes.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import com.vivenotes.data.EditorDefaults
import com.vivenotes.model.Outline
import com.vivenotes.model.PageStyle
import com.vivenotes.model.ink.ShapeKind
import com.vivenotes.model.ink.seedSegments
import com.vivenotes.ui.theme.ViveNotesTheme
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Read mode, as the whole page assembles it: a tap reaches nothing on the page and a drag scrolls it,
 * whatever is in hand.
 *
 * Each test turns read mode off at the end and repeats the gesture, so a pass cannot come from a tap
 * that simply missed the object it was aimed at.
 */
class ReadModeTest {

    @get:Rule
    val compose = createComposeRule()

    private val readMode = mutableStateOf(true)
    private var created: Pair<Float, Float>? = null
    private var moved: Pair<Float, Float>? = null
    private var strokes = 0

    /** The top of the window, in page dp, as the pane last reported it. */
    private var top = 0f
    private lateinit var density: Density

    @Test
    fun aTapOnAnObjectSelectsNothing() {
        setPage()

        tapPage(120f, 60f)
        compose.onNodeWithTag(OBJECT_TOOLTIP_TAG).assertDoesNotExist()

        leaveReadMode()
        tapPage(120f, 60f)
        compose.onNodeWithTag(OBJECT_TOOLTIP_TAG).assertIsDisplayed()
    }

    @Test
    fun aTapOnBarePageOpensNoTextBoxWithTheTextToolArmed() {
        setPage(textArmed = true)

        tapPage(400f, 400f)
        assertNull("a tap in read mode opened a text box", created)

        leaveReadMode()
        tapPage(400f, 400f)
        assertNotNull(created)
    }

    @Test
    fun aDragOnAnObjectScrollsThePageAndMovesNothing() {
        setPage()

        // From the square's bottom edge, straight up.
        dragPage(SHAPE_LAYER_TAG, 120f, 180f, 120f, 30f)

        assertNull("a drag in read mode moved the shape", moved)
        assertTrue("the page did not scroll: top is $top", top > 100f)
    }

    /**
     * With a pen in hand and a finger allowed to draw, the ink overlay owns every touch. The page
     * scrolling under the same finger is what shows the overlay was never asked.
     */
    @Test
    fun aFingerThatWouldDrawScrollsThePageInstead() {
        setPage(penInHand = true)

        dragPage(INK_OVERLAY_TAG, 300f, 400f, 300f, 250f)

        assertTrue("the page did not scroll: top is $top", top > 100f)
        assertEquals(0, strokes)
    }

    private fun setPage(textArmed: Boolean = false, penInHand: Boolean = false) {
        compose.setContent {
            density = LocalDensity.current
            ViveNotesTheme {
                EditorPane(
                    title = "A page",
                    createdAt = 0L,
                    defaults = EditorDefaults(),
                    style = PageStyle(hideTitle = true),
                    zoom = 1f,
                    onTitleChange = {},
                    outlines = emptyList(),
                    pageRevision = 0,
                    initialBlocksFor = { emptyList() },
                    commands = emptyFlow(),
                    onBlocksChanged = { _, _ -> },
                    onSelectionChanged = {},
                    onMarkArmed = {},
                    onCreateOutline = { x, y -> created = x to y; "outline" },
                    textArmed = textArmed,
                    onMoveOutline = { _, _, _ -> },
                    onResizeOutline = { _, _ -> },
                    onSetOutlineMinHeight = { _, _ -> },
                    onOutlineBlurred = {},
                    shapes = listOf(square()),
                    onMoveShape = { _, dx, dy -> moved = dx to dy },
                    onMoveShapes = { _, dx, dy -> moved = dx to dy },
                    brush = if (penInHand) pen() else null,
                    allowFinger = penInHand,
                    onStrokeFinished = { strokes++ },
                    onViewport = { _, y, _ -> top = y },
                    readMode = readMode.value,
                    onCanvasMeasured = { _, _ -> },
                    showPrintMargins = false,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun leaveReadMode() {
        readMode.value = false
        compose.waitForIdle()
    }

    /**
     * Injected through the shape layer's node, which lies at the page's origin: the event is
     * hit-tested from the root like any other, so it lands on whatever is on top there.
     */
    private fun tapPage(xDp: Float, yDp: Float) {
        val offset = with(density) { Offset(xDp.dp.toPx(), yDp.dp.toPx()) }
        val layer = compose.onNodeWithTag(SHAPE_LAYER_TAG)
        layer.performTouchInput { down(offset) }
        compose.waitForIdle()
        layer.performTouchInput { up() }
        compose.waitForIdle()
    }

    private fun dragPage(tag: String, fromX: Float, fromY: Float, toX: Float, toY: Float) {
        val from = with(density) { Offset(fromX.dp.toPx(), fromY.dp.toPx()) }
        val to = with(density) { Offset(toX.dp.toPx(), toY.dp.toPx()) }
        val node = compose.onNodeWithTag(tag)
        node.performTouchInput { down(from) }
        compose.waitForIdle()
        node.performTouchInput { moveTo(to) }
        compose.waitForIdle()
        node.performTouchInput { up() }
        compose.waitForIdle()
    }

    /** A rectangle whose top edge runs through (120, 60). */
    private fun square(): Outline.Shape {
        var next = 0
        return Outline.Shape(
            id = "square",
            kind = ShapeKind.Rectangle,
            segments = seedSegments(ShapeKind.Rectangle, 60f, 60f, 180f, 180f) { "seg-${next++}" },
        ).withRecomputedBounds()
    }

    private fun pen(): Brush = Brush.createWithColorIntArgb(
        family = StockBrushes.pressurePen(StockBrushes.PressurePenVersion.V1),
        colorIntArgb = android.graphics.Color.BLACK,
        size = 5f,
        epsilon = 0.25f,
    )
}
