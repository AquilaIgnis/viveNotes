package com.vivenotes.ui.editor

import android.graphics.Matrix
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipe
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import com.vivenotes.data.EraserMode
import com.vivenotes.data.EraserSettings
import com.vivenotes.data.LassoSettings
import com.vivenotes.data.HighlighterSettings
import com.vivenotes.ink.InkCodec
import com.vivenotes.ink.InkLassoMove
import com.vivenotes.ink.InkLassoResize
import com.vivenotes.ink.InkPoint
import com.vivenotes.ink.PageStroke
import com.vivenotes.data.RulerKind
import com.vivenotes.ink.Ruler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.vivenotes.ink.CanvasSelection
import com.vivenotes.ink.InkBounds
import com.vivenotes.ink.TableBounds
import com.vivenotes.model.Outline
import com.vivenotes.model.PageSpace
import com.vivenotes.model.SpaceCut
import com.vivenotes.model.ink.seedSegments
import com.vivenotes.model.ink.ShapeKind
import com.vivenotes.ui.theme.CanvasColors
import com.vivenotes.ui.theme.DarkCanvasColors
import com.vivenotes.ui.theme.LightCanvasColors
import com.vivenotes.ui.theme.LocalCanvasColors
import com.vivenotes.ui.theme.ViveNotesTheme
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Who gets a gesture on the drawing surface.
 *
 * This is the seam that broke twice, both times silently. A hit pointer node blocks its siblings
 * from seeing the event at all, so the overlay declining a touch does not hand it to the scroll
 * container underneath — it hands it to nobody, and the page stops panning the moment a pen is in
 * hand. The overlay therefore has to pan the page itself, and this checks that it does.
 */
class InkOverlayTest {

    @get:Rule
    val compose = createComposeRule()

    private var dragged = 0f
    private var flung = false
    private var strokes = 0
    /** Finished by InProgressStrokesView's renderer thread, observed by the test thread. */
    @Volatile
    private var lastStroke: Stroke? = null
    private var partialErases = 0
    private var objectEraseCalls = 0
    private var lassoMove: InkLassoMove? = null
    private var lassoResize: InkLassoResize? = null
    private var deletedIds = emptySet<String>()
    private var recolorArgb: Int? = null
    private var requestedPaste: InkPoint? = null
    private var fingerTapped: InkPoint? = null
    private var spaceCut: SpaceCut? = null
    private var straightened: Pair<InkPoint, InkPoint>? = null

    private val recordingPan = object : CanvasPan {
        override fun by(dx: Float, dy: Float) {
            dragged += dy
        }

        override fun fling(vx: Float, vy: Float) {
            flung = true
        }
    }

    private fun setOverlay(
        allowFinger: Boolean,
        erasing: Boolean = false,
        lassoing: Boolean = false,
        lassoSettings: LassoSettings = LassoSettings(),
        insertingSpace: Boolean = false,
        laserPointing: Boolean = false,
        eraser: EraserSettings = EraserSettings(),
        pageStrokes: List<PageStroke> = emptyList(),
        hasClipboard: Boolean = false,
        ruler: Ruler? = null,
        straightenOnHold: Boolean = false,
    ) {
        compose.setContent {
            ViveNotesTheme {
                Box(Modifier.fillMaxSize()) {
                    // The page owns the selection, the gesture and the tooltip now, so the test plays
                    // that part — the same three lines `EditorPane` has.
                    var selection by remember { mutableStateOf<CanvasSelection?>(null) }
                    val lasso = remember { LassoGesture() }
                    InkOverlay(
                        strokes = pageStrokes,
                        selection = selection,
                        onSelect = { selection = it },
                        lassoGesture = lasso,
                        brush = if (lassoing || insertingSpace || laserPointing) null else Brush.createWithColorIntArgb(
                            family = StockBrushes.pressurePen(StockBrushes.PressurePenVersion.V1),
                            colorIntArgb = android.graphics.Color.BLACK,
                            size = 5f,
                            epsilon = 0.25f,
                        ),
                        erasing = erasing,
                        lassoing = lassoing,
                        lassoSettings = lassoSettings,
                        shaping = null,
                        insertingSpace = insertingSpace,
                        laserPointing = laserPointing,
                        ruler = ruler,
                        eraser = eraser,
                        allowFinger = allowFinger,
                        pageToView = { Matrix() },
                        onStrokeFinished = {
                            strokes++
                            lastStroke = it
                        },
                        straightenOnHold = straightenOnHold,
                        onStraightenStroke = { start, end -> straightened = start to end },
                        onObjectErase = { objectEraseCalls++ },
                        onPartialErase = { partialErases++ },
                        onInsertSpace = { spaceCut = it },
                        onMoveSelection = { lassoMove = it },
                        onResizeSelection = { lassoResize = it },
                        onDeleteSelection = { deletedIds = it.targetIds },
                        onRecolorSelection = { _, color -> recolorArgb = color },
                        hasClipboard = hasClipboard,
                        onRequestPaste = { requestedPaste = it },
                        onFingerTap = { fingerTapped = it },
                        pan = recordingPan,
                        modifier = Modifier.fillMaxSize(),
                    )
                    selection?.takeIf { !it.isEmpty }?.let { held ->
                        ObjectTooltip(
                            swatch = Color.White,
                            selectionBoundsInView = { lasso.previewBoundsInView(held, Matrix()) },
                            viewportSize = IntSize(1000, 1000),
                            onDelete = {
                                deletedIds = held.inkIds
                                selection = null
                            },
                            onCopy = {},
                            onRecolor = { recolorArgb = it },
                            // The bar without its lock: these cases are about the kind's own half of it.
                            locked = null,
                            onToggleLock = {},
                            extras = {
                                if (held.isInkOnly && held.inkIds.size > 1) {
                                    GroupAction(isOneGroup = false, onGroup = {}, onUngroup = {})
                                }
                            },
                        )
                    }
                }
            }
        }
    }


    // --- Insert Space -----------------------------------------------------------------------
    //
    // The overlay's transform is identity in these, so view pixels and page units are the same
    // number and the assertions can be read straight off the gesture.

    @Test
    fun aDownwardDragInsertsVerticalSpaceAtWhereItBegan() {
        setOverlay(allowFinger = true, insertingSpace = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(200f, 300f))
            moveTo(Offset(200f, 360f))
            moveTo(Offset(200f, 420f))
            up()
        }
        compose.waitForIdle()

        val cut = spaceCut ?: error("the drag committed no cut")
        assertEquals(PageSpace.Axis.Vertical, cut.axis)
        assertEquals("the line is where the drag began, not where it ended", 300f, cut.at, 0.5f)
        assertEquals(120f, cut.amount, 0.5f)
    }

    /** Dragging back the other way takes space away, which is the same gesture with a sign. */
    @Test
    fun anUpwardDragClosesSpace() {
        setOverlay(allowFinger = true, insertingSpace = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(200f, 400f))
            moveTo(Offset(200f, 320f))
            up()
        }
        compose.waitForIdle()

        val cut = spaceCut ?: error("the drag committed no cut")
        assertEquals(PageSpace.Axis.Vertical, cut.axis)
        assertEquals(-80f, cut.amount, 0.5f)
    }

    /** The other axis, reached by travelling that way rather than by starting near a page edge. */
    @Test
    fun aSidewaysDragInsertsHorizontalSpace() {
        setOverlay(allowFinger = true, insertingSpace = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(200f, 300f))
            moveTo(Offset(280f, 302f))
            moveTo(Offset(350f, 305f))
            up()
        }
        compose.waitForIdle()

        val cut = spaceCut ?: error("the drag committed no cut")
        assertEquals(PageSpace.Axis.Horizontal, cut.axis)
        assertEquals("a sideways line is placed by x", 200f, cut.at, 0.5f)
        assertEquals(150f, cut.amount, 0.5f)
    }

    /**
     * Once the direction is settled it stays settled. A gesture that could still change its mind
     * halfway would turn a long downward drag into a sideways one on a wobble, and shove the whole
     * page across instead of down.
     */
    @Test
    fun theAxisLocksOnceTheDragHasChosenOne() {
        setOverlay(allowFinger = true, insertingSpace = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(200f, 300f))
            moveTo(Offset(200f, 500f))
            // Further sideways than it ever went down, and far too late to matter.
            moveTo(Offset(600f, 500f))
            up()
        }
        compose.waitForIdle()

        val cut = spaceCut ?: error("the drag committed no cut")
        assertEquals(PageSpace.Axis.Vertical, cut.axis)
        assertEquals(200f, cut.amount, 0.5f)
    }

    /**
     * The band is the affordance: it shows the gap that is about to appear, in the place it will
     * appear, while the pointer is still down. And it is a preview rather than a mark, so it must be
     * gone the moment the gesture ends.
     */
    @Test
    fun theGuideShowsTheGapItIsAboutToOpenAndThenGoes() {
        setInsertSpaceOnWhite()
        val overlay = compose.onNodeWithTag(INK_OVERLAY_TAG)

        overlay.performTouchInput {
            down(Offset(200f, 200f))
            moveTo(Offset(200f, 300f))
        }
        compose.waitForIdle()

        assertTrue("nothing was drawn between the line and the pointer", inkPixels(150, 220, 250, 280) > 0)
        assertEquals("the guide reached back past the line", 0, inkPixels(150, 100, 250, 180))

        overlay.performTouchInput { up() }
        compose.waitForIdle()

        assertEquals("the guide outlived the gesture", 0, inkPixels(150, 220, 250, 280))
    }

    private fun setInsertSpaceOnWhite() {
        compose.setContent {
            ViveNotesTheme {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    InkOverlay(
                        strokes = emptyList(),
                        lassoGesture = remember { LassoGesture() },
                        brush = null,
                        erasing = false,
                        lassoing = false,
                        shaping = null,
                        insertingSpace = true,
                        eraser = EraserSettings(),
                        allowFinger = true,
                        pageToView = { Matrix() },
                        onStrokeFinished = {},
                        onInsertSpace = { spaceCut = it },
                        onPartialErase = {},
                        onObjectErase = {},
                        onMoveSelection = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    /** A tap says where but not how much, and how much is the entire question. */
    @Test
    fun aTapInsertsNothing() {
        setOverlay(allowFinger = true, insertingSpace = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performClick()
        compose.waitForIdle()

        assertEquals(null, spaceCut)
    }

    /**
     * The same bargain the lasso and the shape tool strike: a finger that is not allowed to draw
     * moves the page instead, so it can still be scrolled one-handed with the tool in hand.
     */
    @Test
    fun aDisallowedFingerPansRatherThanInsertingSpace() {
        setOverlay(allowFinger = false, insertingSpace = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertEquals(null, spaceCut)
        assertTrue("the page did not pan", abs(dragged) > 0f)
    }

    // --- the laser pointer -----------------------------------------------------------------------

    /**
     * The dot is under the pen while it touches, and it is light rather than ink: nothing reaches
     * the page, and once the pen lifts it goes out. Waiting for idle waits out the trace and the
     * fade, since the overlay keeps asking for frames until both are spent.
     */
    @Test
    fun theLaserLightsWhereItPointsThenGoesOutLeavingNoInk() {
        setLaserOnWhite()
        val overlay = compose.onNodeWithTag(INK_OVERLAY_TAG)

        overlay.performTouchInput {
            down(Offset(200f, 200f))
            moveTo(Offset(300f, 200f))
        }
        compose.waitForIdle()

        assertTrue("no dot under the pen", inkPixels(290, 190, 310, 210) > 0)
        assertEquals("the dot was left where the pen started", 0, inkPixels(180, 180, 220, 220))

        overlay.performTouchInput { up() }
        compose.waitForIdle()

        assertEquals("the dot outlived the gesture", 0, inkPixels(150, 150, 350, 250))
        assertEquals("the laser laid down ink", 0, strokes)
    }

    /**
     * The trace outlives the pen: lifting it puts the dot out, but what was drawn stays up for its
     * second. Captured on a held clock straight after the lift, which is well inside that second.
     */
    @Test
    fun theLaserTraceStaysUpAfterThePenLifts() {
        setLaserOnWhite()
        val overlay = compose.onNodeWithTag(INK_OVERLAY_TAG)
        compose.mainClock.autoAdvance = false

        // Real milliseconds apart, as a pen's samples are: inputs sharing one timestamp are a
        // single instant to Ink's time window, which averages them to one point.
        overlay.performTouchInput { down(Offset(200f, 200f)) }
        Thread.sleep(30)
        overlay.performTouchInput { moveTo(Offset(300f, 200f)) }
        Thread.sleep(30)
        overlay.performTouchInput { moveTo(Offset(400f, 200f)) }
        Thread.sleep(30)
        overlay.performTouchInput { up() }
        compose.mainClock.advanceTimeByFrame()

        assertTrue("the trace went with the pen", inkPixels(240, 190, 260, 210) > 0)

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertEquals("the trace never went", 0, inkPixels(150, 150, 450, 250))
        assertEquals("the laser laid down ink", 0, strokes)
    }

    /** Circling something twice leaves both circles up: the next press does not wipe the last. */
    @Test
    fun aSecondPressLeavesTheFirstTraceUp() {
        setLaserOnWhite()
        val overlay = compose.onNodeWithTag(INK_OVERLAY_TAG)
        compose.mainClock.autoAdvance = false

        overlay.performTouchInput {
            down(Offset(200f, 200f))
            moveTo(Offset(400f, 200f))
            up()
        }
        overlay.performTouchInput {
            down(Offset(200f, 400f))
            moveTo(Offset(400f, 400f))
        }
        compose.mainClock.advanceTimeByFrame()

        assertTrue("the second press wiped the first trace", inkPixels(290, 190, 310, 210) > 0)
        assertTrue("the second trace is missing", inkPixels(290, 390, 310, 410) > 0)

        overlay.performTouchInput { up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertEquals(0, inkPixels(150, 150, 450, 450))
    }

    private fun setLaserOnWhite() {
        compose.setContent {
            ViveNotesTheme {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    InkOverlay(
                        strokes = emptyList(),
                        lassoGesture = remember { LassoGesture() },
                        brush = null,
                        erasing = false,
                        lassoing = false,
                        shaping = null,
                        laserPointing = true,
                        eraser = EraserSettings(),
                        allowFinger = true,
                        pageToView = { Matrix() },
                        onStrokeFinished = { strokes++ },
                        onPartialErase = { partialErases++ },
                        onObjectErase = { objectEraseCalls++ },
                        onMoveSelection = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    /** The bargain every other tool strikes: a finger that may not draw moves the page instead. */
    @Test
    fun aDisallowedFingerPansRatherThanPointing() {
        setOverlay(allowFinger = false, laserPointing = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertTrue("the page did not pan", abs(dragged) > 0f)
        assertEquals(0, strokes)
    }

    /** And one that may draw points, which must not also scroll or erase anything. */
    @Test
    fun aFingerThatMayDrawPointsWithoutPanningOrMarking() {
        setOverlay(allowFinger = true, laserPointing = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertEquals("pointing scrolled the page", 0f, dragged, 0.001f)
        assertEquals(0, strokes)
        assertEquals(0, partialErases)
    }

    // --- the ruler -------------------------------------------------------------------------------

    /**
     * A ruled stroke comes out straight however badly the hand wobbles.
     *
     * The one assertion that says the feature works. The gesture below wanders 30px either side of
     * the ruler's edge as it travels; unruled, the recorded stroke follows that wander, and the
     * cross product below is nowhere near zero.
     *
     * The overlay's transform is identity here, so view pixels and page units are the same thing.
     */
    @Test
    fun aWobblingStrokeAlongTheRulerIsRecordedStraight() {
        val ruler = Ruler(
            centerX = 400f,
            centerY = 300f,
            angleRadians = 0f,
            kind = RulerKind.Straight,
            sizeDp = 800f,
        )
        setOverlay(allowFinger = true, ruler = ruler)
        val edge = 300f - Ruler.BAND_DP / 2f

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(120f, edge - 6f))
            (1..8).forEach { step ->
                moveTo(Offset(120f + step * 60f, edge - 6f + if (step % 2 == 0) 26f else -22f))
            }
            up()
        }
        val inputs = awaitLastStroke("the ruled gesture recorded no stroke").inputs
        assertTrue("a stroke needs more than one point to be straight", inputs.size >= 2)

        val first = inputs.get(0)
        val last = inputs.get(inputs.size - 1)
        val length = hypot(last.x - first.x, last.y - first.y)
        assertTrue("the stroke went nowhere", length > 100f)
        (0 until inputs.size).forEach { index ->
            val point = inputs.get(index)
            val cross = (last.x - first.x) * (point.y - first.y) -
                (last.y - first.y) * (point.x - first.x)
            assertEquals("point $index is off the ruler's line", 0f, cross / length, 1.5f)
        }
    }

    /** Start away from it and the ruler is not involved at all. */
    @Test
    fun aStrokeStartedAwayFromTheRulerIsNotSnapped() {
        val ruler = Ruler(400f, 300f, 0f, RulerKind.Straight, 800f)
        setOverlay(allowFinger = true, ruler = ruler)

        // Well below the band, and travelling further away.
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(200f, 700f))
            moveTo(Offset(300f, 780f))
            moveTo(Offset(400f, 860f))
            up()
        }
        val inputs = awaitLastStroke("the gesture recorded no stroke").inputs
        val onTheRuler = (0 until inputs.size).count {
            abs(inputs.get(it).y - (300f - Ruler.BAND_DP / 2f)) < 1f
        }
        assertEquals("freehand ink was dragged onto the ruler", 0, onTheRuler)
    }

    /** The semicircle bends a stroke onto its arc instead of a line — every point at the radius. */
    @Test
    fun theSemicircleRecordsItsStrokeOnTheArc() {
        val ruler = Ruler(400f, 500f, 0f, RulerKind.Protractor, 600f)
        setOverlay(allowFinger = true, ruler = ruler)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(150f, 480f))
            moveTo(Offset(300f, 300f))
            moveTo(Offset(430f, 260f))
            moveTo(Offset(600f, 400f))
            up()
        }
        val inputs = awaitLastStroke("the ruled gesture recorded no stroke").inputs
        (0 until inputs.size).forEach { index ->
            val point = inputs.get(index)
            assertEquals(
                "point $index is off the arc",
                300f,
                hypot(point.x - 400f, point.y - 500f),
                1.5f,
            )
        }
    }

    /** Stylus-only is the default, and it is the setting that has to leave the page scrollable. */
    @Test
    fun aFingerPansThePageWhenItMayNotDraw() {
        setOverlay(allowFinger = false)
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertTrue("a finger that cannot draw did not pan the page", dragged != 0f)
        assertEquals("a finger that cannot draw laid down ink", 0, strokes)
    }

    /** Compose idleness does not include InProgressStrokesView's renderer-thread callback. */
    private fun awaitLastStroke(failure: String): Stroke {
        compose.waitUntil(timeoutMillis = 5_000) { lastStroke != null }
        return lastStroke ?: error(failure)
    }

    @Test
    fun releasingAPanFlingsIt() {
        setOverlay(allowFinger = false)
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertTrue("letting go of a pan should fling it", flung)
    }

    @Test
    fun aFingerDoubleTapRequestsPasteWhileThePenOverlayOwnsTouch() {
        setOverlay(allowFinger = false, hasClipboard = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            doubleClick(Offset(160f, 180f))
        }
        compose.waitForIdle()

        assertEquals(160f, requestedPaste?.x ?: Float.NaN, 1f)
        assertEquals(180f, requestedPaste?.y ?: Float.NaN, 1f)
        assertEquals("the paste gesture drew ink", 0, strokes)
    }

    // --- The free hand: a tap is not a touch ------------------------------------------------
    //
    // With a pen armed and finger drawing off, a finger used to do one thing, which was pan. These
    // hold the line between the press that points and the press that moves the page.

    @Test
    fun aFingerTapPointsAtThePageWhileAPenIsInHand() {
        setOverlay(allowFinger = false)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { click(Offset(160f, 180f)) }
        compose.waitForIdle()

        assertEquals(160f, fingerTapped?.x ?: Float.NaN, 1f)
        assertEquals(180f, fingerTapped?.y ?: Float.NaN, 1f)
        assertEquals("pointing at the page drew on it", 0, strokes)
    }

    @Test
    fun aFingerDragMovesThePageAndPointsAtNothing() {
        setOverlay(allowFinger = false)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertTrue("the drag did not pan", dragged != 0f)
        assertNull("a drag across the page was read as a tap on it", fingerTapped)
    }

    /** A finger that draws puts a dot down with its tap, so the same tap must not also select. */
    @Test
    fun aFingerThatMayDrawDoesNotPoint() {
        setOverlay(allowFinger = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { click(Offset(160f, 180f)) }
        compose.waitForIdle()

        assertNull("a drawing finger's tap was also read as pointing", fingerTapped)
    }

    /**
     * The lasso selects for itself, and what it holds is about to be dragged by the pen. A resting
     * hand brushing the glass must not be read as a tap on bare page that drops it.
     */
    @Test
    fun aFingerTapUnderTheLassoIsOnlyAPanThatWentNowhere() {
        setOverlay(allowFinger = false, lassoing = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { click(Offset(160f, 180f)) }
        compose.waitForIdle()

        assertNull("a finger pointed while the lasso owned selecting", fingerTapped)
    }

    /** One press through [FingerTapGesture]: where it was aimed, or null when it was not a tap. */
    private fun pressWith(
        toolType: Int,
        vararg steps: Triple<Int, Float, Long>,
    ): InkPoint? {
        val gesture = FingerTapGesture(timeoutMillis = 400L, touchSlop = 8f)
        var aimed: InkPoint? = null
        steps.forEach { (action, x, at) ->
            val event = toolMotion(action, x, 140f, toolType, at)
            gesture.observe(event) { Matrix() }?.let { aimed = it }
            event.recycle()
        }
        return aimed
    }

    @Test
    fun aPressThatLandsAndLiftsIsATapAimedWhereItLanded() {
        // Lifted a few pixels from where it came down, as a real finger does: the aim is the down.
        val aimed = pressWith(
            MotionEvent.TOOL_TYPE_FINGER,
            Triple(MotionEvent.ACTION_DOWN, 120f, 0L),
            Triple(MotionEvent.ACTION_MOVE, 123f, 40L),
            Triple(MotionEvent.ACTION_UP, 124f, 90L),
        )

        assertEquals(120f, aimed?.x ?: Float.NaN, 0.01f)
        assertEquals(140f, aimed?.y ?: Float.NaN, 0.01f)
    }

    @Test
    fun aPressThatTravelsIsNotATapEvenIfItComesBack() {
        assertNull(
            pressWith(
                MotionEvent.TOOL_TYPE_FINGER,
                Triple(MotionEvent.ACTION_DOWN, 120f, 0L),
                Triple(MotionEvent.ACTION_MOVE, 160f, 40L),
                Triple(MotionEvent.ACTION_UP, 120f, 90L),
            ),
        )
    }

    /** A hand laid on the glass and lifted again has not travelled either. */
    @Test
    fun aPressHeldPastTheLongPressTimeoutIsNotATap() {
        assertNull(
            pressWith(
                MotionEvent.TOOL_TYPE_FINGER,
                Triple(MotionEvent.ACTION_DOWN, 120f, 0L),
                Triple(MotionEvent.ACTION_UP, 120f, 900L),
            ),
        )
    }

    /** A second contact is a pinch or a pen landing, and either way the first was not pointing. */
    @Test
    fun aSecondPointerEndsTheTap() {
        assertNull(
            pressWith(
                MotionEvent.TOOL_TYPE_FINGER,
                Triple(MotionEvent.ACTION_DOWN, 120f, 0L),
                Triple(MotionEvent.ACTION_POINTER_DOWN, 120f, 30L),
                Triple(MotionEvent.ACTION_UP, 120f, 90L),
            ),
        )
    }

    /** A press on what is selected takes hold of it; lifting without moving must not let go. */
    @Test
    fun aPressOnTheSelectionIsNotATap() {
        val gesture = FingerTapGesture(timeoutMillis = 400L, touchSlop = 8f)
        val down = toolMotion(MotionEvent.ACTION_DOWN, 120f, 140f, MotionEvent.TOOL_TYPE_FINGER, 0L)
        val up = toolMotion(MotionEvent.ACTION_UP, 120f, 140f, MotionEvent.TOOL_TYPE_FINGER, 90L)

        assertNull(gesture.observe(down) { Matrix() })
        gesture.onSelection = true
        assertNull("a press on the selection lifted as a tap", gesture.observe(up) { Matrix() })

        down.recycle()
        up.recycle()
    }

    /** The pen's tap is a mark on the page, and is never the free hand's. */
    @Test
    fun aStylusTapIsNotThePointingHand() {
        assertNull(
            pressWith(
                MotionEvent.TOOL_TYPE_STYLUS,
                Triple(MotionEvent.ACTION_DOWN, 120f, 0L),
                Triple(MotionEvent.ACTION_UP, 120f, 90L),
            ),
        )
    }

    /** With finger drawing on, the same gesture is ink — so it must *not* also move the page. */
    @Test
    fun aFingerThatMayDrawDoesNotPanThePage() {
        setOverlay(allowFinger = true)
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertEquals("drawing with a finger also scrolled the page", 0f, dragged, 0.001f)
    }

    /** The eraser is not a pen, but it is still a tool: a finger holding it must not pan either. */
    @Test
    fun anErasingFingerThatMayDrawDoesNotPanThePage() {
        setOverlay(allowFinger = true, erasing = true)
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertEquals(0f, dragged, 0.001f)
        assertEquals("normal erase should finish as one geometric mask", 1, partialErases)
        assertEquals(0, objectEraseCalls)
    }

    @Test
    fun eraserPublishesItsExactCursorAndCutGeometryBeforePointerUp() {
        val ink = PageStroke(
            "stroke",
            InkCodec.eraseMask(
                MutableStrokeInputBatch().apply {
                    add(InputToolType.UNKNOWN, 40f, 100f, 0L)
                    add(InputToolType.UNKNOWN, 160f, 100f, 10L)
                }.toImmutable(),
                6f,
            ),
        )
        val gesture = EraseGesture()
        var finished = 0
        val identity = Matrix()

        gesture.handle(motion(MotionEvent.ACTION_DOWN, 100f, 75f), identity, 18f) { finished++ }
        gesture.handle(motion(MotionEvent.ACTION_MOVE, 100f, 125f), identity, 18f) { finished++ }

        val indicator = gesture.indicator
        assertNotNull("eraser size cursor was not visible during contact", indicator)
        assertEquals(100f, indicator!!.center.x, 0.001f)
        assertEquals(125f, indicator.center.y, 0.001f)
        assertEquals(18f, indicator.diameterDp, 0.001f)
        val liveMask = gesture.previewMask
        assertNotNull("eraser did not expose geometry until release", liveMask)
        val normalPreview = listOf(ink).previewErase(liveMask!!, EraserMode.Normal)
        assertTrue("normal eraser did not cut the stroke during the drag", normalPreview.size >= 2)
        assertTrue(
            "object eraser did not remove the touched object during the drag",
            listOf(ink).previewErase(liveMask, EraserMode.Object).isEmpty(),
        )
        assertEquals("live preview persisted before release", 0, finished)

        gesture.handle(motion(MotionEvent.ACTION_UP, 100f, 125f), identity, 18f) { finished++ }

        assertEquals("one drag must still persist as one undoable erase", 1, finished)
        assertFalse("finger cursor remained after release", gesture.indicator != null)
    }

    /**
     * The half of this bug that geometry cannot see. A cut highlighter kept correct bounds and a
     * correct hole, and drew as nothing: it is path-rendered, `split` returns pieces with no
     * outlines, and the path renderer draws from outlines. So read the screen, not the mesh.
     */
    @Test
    fun aPartlyErasedHighlighterIsStillOnThePage() {
        val ink = Stroke(
            brush = InkCodec.brushFor(HighlighterSettings()),
            inputs = strokeInputs(60f to 200f, 400f to 200f),
        )
        val mask = InkCodec.eraseMask(strokeInputs(230f to 160f, 230f to 240f), sizeDp = 24f)

        setInkOnWhite(listOf(PageStroke("highlighter", ink)).previewErase(mask, EraserMode.Normal))

        assertTrue("the cut highlighter vanished", inkPixels(60, 185, 200, 215) > 0)
        assertTrue("its far end vanished", inkPixels(260, 185, 400, 215) > 0)
        assertEquals("the eraser cut nothing", 0, inkPixels(224, 185, 236, 215))
    }

    /**
     * A straight band swings about where the pen came down and is kept from there to where it
     * lifted — whatever the hand did in between — levelled when it ends up nearly horizontal. Nothing
     * reaches the page until the lift.
     */
    @Test
    fun aStraightBandRunsFromThePressToTheLift() {
        val gesture = StraightStrokeGesture()
        val brush = InkCodec.brushFor(HighlighterSettings())
        val finished = mutableListOf<Stroke>()
        val identity = Matrix()

        gesture.handle(motion(MotionEvent.ACTION_DOWN, 60f, 200f), identity, brush) { finished += it }
        gesture.handle(motion(MotionEvent.ACTION_MOVE, 200f, 320f), identity, brush) { finished += it }

        val swung = gesture.band
        assertNotNull("no band while the pen was down", swung)
        assertEquals(200f, swung!!.inputs.get(1).x, 0.001f)
        assertEquals(320f, swung.inputs.get(1).y, 0.001f)
        assertTrue("the band reached the page before the lift", finished.isEmpty())

        gesture.handle(motion(MotionEvent.ACTION_UP, 400f, 210f), identity, brush) { finished += it }

        assertEquals(1, finished.size)
        val inputs = finished.single().inputs
        assertEquals(2, inputs.size)
        assertEquals(60f, inputs.get(0).x, 0.001f)
        assertEquals(200f, inputs.get(0).y, 0.001f)
        assertEquals(200f, inputs.get(1).y, 0.001f)
        assertEquals(hypot(340f, 10f), inputs.get(1).x - 60f, 0.01f)
        assertNull("the preview outlived the lift", gesture.band)
    }

    /** Through the overlay: a curved drag with the switch on lands as one straight band, drawn. */
    @Test
    fun aCurvedDragWithStraightLinesOnCommitsAStraightBand() {
        val committed = mutableListOf<PageStroke>()
        compose.setContent {
            ViveNotesTheme {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    InkOverlay(
                        strokes = emptyList(),
                        drawStrokes = { committed.toList() },
                        lassoGesture = remember { LassoGesture() },
                        brush = InkCodec.brushFor(HighlighterSettings()),
                        erasing = false,
                        lassoing = false,
                        shaping = null,
                        eraser = EraserSettings(),
                        allowFinger = true,
                        pageToView = { Matrix() },
                        onStrokeFinished = { committed += PageStroke("band", it) },
                        straightLines = true,
                        onPartialErase = {},
                        onObjectErase = {},
                        onMoveSelection = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(80f, 200f))
            moveTo(Offset(200f, 320f))
            moveTo(Offset(300f, 120f))
            moveTo(Offset(350f, 200f))
            up()
        }
        compose.waitForIdle()

        compose.runOnIdle {
            assertEquals(1, committed.size)
            assertEquals(2, committed.single().stroke.inputs.size)
        }
        assertTrue("the band was not drawn", inkPixels(100, 190, 330, 210) > 0)
        assertEquals("the detour left ink", 0, inkPixels(190, 300, 210, 330))
    }

    @Test
    fun completedInkDrawsWithoutWaitingForTheComposedList() {
        // Plain UI-thread storage: intentionally never update the composed strokes parameter.
        // The finished callback must make the new list visible to the dry canvas itself.
        var committed = emptyList<PageStroke>()
        val finished = java.util.concurrent.atomic.AtomicBoolean()
        val drawn = java.util.concurrent.atomic.AtomicBoolean()
        compose.setContent {
            ViveNotesTheme {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    InkOverlay(
                        strokes = emptyList(),
                        drawStrokes = {
                            committed.also { if (it.isNotEmpty()) drawn.set(true) }
                        },
                        lassoGesture = remember { LassoGesture() },
                        brush = InkCodec.brushFor(HighlighterSettings()),
                        erasing = false,
                        lassoing = false,
                        shaping = null,
                        eraser = EraserSettings(),
                        allowFinger = true,
                        pageToView = { Matrix() },
                        onStrokeFinished = {
                            committed = committed + PageStroke("finished", it)
                            finished.set(true)
                        },
                        onPartialErase = {},
                        onObjectErase = {},
                        onMoveSelection = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
                swipe(Offset(80f, 200f), Offset(350f, 200f), durationMillis = 300)
            }
            compose.waitUntil(timeoutMillis = 5_000) { finished.get() && drawn.get() }
            assertTrue("the dry canvas did not draw the completed ink", inkPixels(100, 185, 330, 215) > 0)
            compose.runOnIdle { assertEquals(1, committed.size) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun setInkOnWhite(pageStrokes: List<PageStroke>) {
        compose.setContent {
            ViveNotesTheme {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    InkOverlay(
                        strokes = pageStrokes,
                        lassoGesture = remember { LassoGesture() },
                        brush = null,
                        erasing = false,
                        lassoing = false,
                        shaping = null,
                        eraser = EraserSettings(),
                        allowFinger = true,
                        pageToView = { Matrix() },
                        onStrokeFinished = {},
                        onPartialErase = {},
                        onObjectErase = {},
                        onMoveSelection = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    /** Ink pixels inside a page-space rectangle, the page being drawn 1:1 onto the screen here. */
    private fun inkPixels(left: Int, top: Int, right: Int, bottom: Int): Int {
        val pixels = compose.onNodeWithTag(INK_OVERLAY_TAG).captureToImage().toPixelMap()
        var count = 0
        for (x in left until minOf(right, pixels.width)) {
            for (y in top until minOf(bottom, pixels.height)) {
                if (pixels[x, y] != Color.White) count++
            }
        }
        return count
    }

    private fun strokeInputs(vararg points: Pair<Float, Float>) = MutableStrokeInputBatch().apply {
        points.forEachIndexed { index, (x, y) ->
            add(InputToolType.UNKNOWN, x, y, index * 10L)
        }
    }.toImmutable()

    // -----------------------------------------------------------------------------------------
    // Highlighter layers
    // -----------------------------------------------------------------------------------------

    /** Two strokes of one highlighter that cross make one flat band, not a darker patch. */
    @Test
    fun crossingHighlightersStayOneFlatBand() {
        setInkOnCanvas(
            listOf(
                highlighter("across", 100f to 200f, 500f to 200f),
                highlighter("down", 300f to 50f, 300f to 350f),
            ),
            LightCanvasColors,
        )
        val pixels = capturePixels()
        val alone = pixels[150, 200]
        assertTrue("the highlighter was not drawn: $alone", alone.blue < 0.85f)
        assertColorsClose("the crossing darkened", alone, pixels[300, 200])
    }

    /** Pen ink written before a highlighter keeps its colour: the highlighter goes under it. */
    @Test
    fun aHighlighterGoesUnderPenInkWrittenBeforeIt() {
        setInkOnCanvas(
            listOf(
                PageStroke(
                    "pen",
                    Stroke(
                        Brush.createWithColorIntArgb(
                            family = StockBrushes.marker(StockBrushes.MarkerVersion.V1),
                            colorIntArgb = android.graphics.Color.BLACK,
                            size = 12f,
                            epsilon = 0.25f,
                        ),
                        strokeInputs(100f to 200f, 500f to 200f),
                    ),
                ),
                highlighter("over", 300f to 50f, 300f to 350f),
            ),
            LightCanvasColors,
        )
        assertDark("the highlighter tinted the pen ink", capturePixels()[300, 200])
    }

    /**
     * What lies under the overlay — a text box's glyphs, a picture — keeps its dark marks. The black
     * square stands in for them: it is drawn by a sibling under the overlay, as the page is.
     */
    @Test
    fun aHighlighterKeepsWhatLiesUnderTheOverlayDark() {
        setInkOnCanvas(listOf(highlighter("over", 100f to 200f, 500f to 200f)), LightCanvasColors) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color.Black, topLeft = Offset(250f, 150f), size = Size(100f, 100f))
            }
        }
        val pixels = capturePixels()
        assertTrue("the highlighter was not drawn beside it", pixels[150, 200].blue < 0.85f)
        assertDark("the highlighter tinted what lies under it", pixels[300, 200])
    }

    /** On a dark canvas a highlighter lightens. Darkening there would leave the canvas as it was. */
    @Test
    fun aHighlighterShowsOnADarkCanvas() {
        setInkOnCanvas(listOf(highlighter("over", 100f to 200f, 500f to 200f)), DarkCanvasColors)
        val pixel = capturePixels()[300, 200]
        assertTrue(
            "the highlighter vanished on the dark canvas: $pixel",
            pixel.red > DarkCanvasColors.background.red + 0.2f,
        )
    }

    private fun highlighter(id: String, vararg points: Pair<Float, Float>) = PageStroke(
        id,
        Stroke(InkCodec.brushFor(HighlighterSettings(thickness = 40)), strokeInputs(*points)),
        brushFamily = InkCodec.FAMILY_HIGHLIGHTER,
    )

    /**
     * [pageStrokes] on a canvas of [canvas]'s colours, with [underlay] drawn beneath the overlay.
     *
     * The backdrop and the colours the overlay reads have to agree, as they do in the editor: a
     * highlighter blends one way on a light canvas and the other on a dark one.
     */
    private fun setInkOnCanvas(
        pageStrokes: List<PageStroke>,
        canvas: CanvasColors,
        underlay: @Composable () -> Unit = {},
    ) {
        compose.setContent {
            ViveNotesTheme {
                CompositionLocalProvider(LocalCanvasColors provides canvas) {
                    Box(Modifier.fillMaxSize().background(canvas.background)) {
                        underlay()
                        InkOverlay(
                            strokes = pageStrokes,
                            lassoGesture = remember { LassoGesture() },
                            brush = null,
                            erasing = false,
                            lassoing = false,
                            shaping = null,
                            eraser = EraserSettings(),
                            allowFinger = true,
                            pageToView = { Matrix() },
                            onStrokeFinished = {},
                            onPartialErase = {},
                            onObjectErase = {},
                            onMoveSelection = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** The screen under the overlay, page units being pixels here. */
    private fun capturePixels() = compose.onNodeWithTag(INK_OVERLAY_TAG).captureToImage().toPixelMap()

    /** Near black and still grey: the light canvas's own ink is #1B1B1B, not pure black. */
    private fun assertDark(message: String, color: Color) = assertTrue(
        "$message: $color",
        color.red < 0.15f && color.green < 0.15f && color.blue < 0.15f,
    )

    private fun assertColorsClose(message: String, expected: Color, actual: Color) = assertTrue(
        "$message: $expected became $actual",
        abs(expected.red - actual.red) < 0.02f &&
            abs(expected.green - actual.green) < 0.02f &&
            abs(expected.blue - actual.blue) < 0.02f,
    )

    @Test
    fun lassoSelectsThenMovesInkWhenFingerInputIsEnabled() {
        val inputs = MutableStrokeInputBatch().apply {
            add(InputToolType.UNKNOWN, 90f, 100f, 0L)
            add(InputToolType.UNKNOWN, 110f, 100f, 10L)
        }.toImmutable()
        val ink = PageStroke("stroke", InkCodec.eraseMask(inputs, 6f))
        setOverlay(
            allowFinger = true,
            lassoing = true,
            pageStrokes = listOf(ink),
        )
        val overlay = compose.onNodeWithTag(INK_OVERLAY_TAG)

        overlay.performTouchInput {
            down(Offset(70f, 70f))
            moveTo(Offset(130f, 70f))
            moveTo(Offset(130f, 130f))
            moveTo(Offset(70f, 130f))
            moveTo(Offset(70f, 70f))
            up()
        }
        overlay.performTouchInput {
            swipe(Offset(100f, 100f), Offset(180f, 150f), durationMillis = 200L)
        }
        compose.waitForIdle()

        assertEquals(setOf("stroke"), lassoMove?.targetIds)
        assertEquals(80f, lassoMove!!.dx, 2f)
        assertEquals(50f, lassoMove!!.dy, 2f)
        assertEquals("lasso should not pan the page", 0f, dragged, 0.001f)
    }

    @Test
    fun aFingerPansInsteadOfLassoingWhenFingerInputIsOff() {
        setOverlay(allowFinger = false, lassoing = true)

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertTrue("lasso claimed a finger drag instead of panning", dragged != 0f)
        compose.onNodeWithTag(OBJECT_TOOLTIP_TAG).assertDoesNotExist()
        assertEquals(null, lassoMove)
    }

    @Test
    fun aCompletedInkSelectionShowsTheReferenceStyleActions() {
        val first = PageStroke(
            "first",
            InkCodec.eraseMask(
                MutableStrokeInputBatch().apply {
                    add(InputToolType.UNKNOWN, 90f, 100f, 0L)
                    add(InputToolType.UNKNOWN, 110f, 100f, 10L)
                }.toImmutable(),
                6f,
            ),
        )
        val second = PageStroke(
            "second",
            InkCodec.eraseMask(
                MutableStrokeInputBatch().apply {
                    add(InputToolType.UNKNOWN, 150f, 100f, 0L)
                    add(InputToolType.UNKNOWN, 170f, 100f, 10L)
                }.toImmutable(),
                6f,
            ),
        )
        setOverlay(allowFinger = true, lassoing = true, pageStrokes = listOf(first, second))

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(60f, 60f))
            moveTo(Offset(200f, 60f))
            moveTo(Offset(200f, 140f))
            moveTo(Offset(60f, 140f))
            // Back to where it started: a lasso only selects when the gesture closes.
            moveTo(Offset(60f, 60f))
            up()
        }
        compose.waitForIdle()

        compose.onNodeWithTag(OBJECT_TOOLTIP_TAG).assertIsDisplayed()
        compose.onNodeWithTag(OBJECT_COLOR_TAG).assertIsDisplayed()
        compose.onNodeWithTag(OBJECT_COLOR_TAG).performClick()
        compose.onNodeWithContentDescription("White").assertIsDisplayed()
        compose.onNodeWithContentDescription("Black").assertIsDisplayed().performClick()
        assertEquals(0xFF000000.toInt(), recolorArgb)
        compose.onNodeWithTag(OBJECT_COPY_TAG).assertIsDisplayed()
        compose.onNodeWithTag(OBJECT_GROUP_TAG).assertIsDisplayed()
        compose.onNodeWithTag(OBJECT_DELETE_TAG).assertIsDisplayed().performClick()
        assertEquals(setOf("first", "second"), deletedIds)
        compose.onNodeWithTag(OBJECT_TOOLTIP_TAG).assertDoesNotExist()
    }

    /**
     * The rule the lasso lives by, driven through the gesture rather than around it.
     *
     * A hand leaves a point every half page unit, and a closure rule that only skips the segment it
     * shares an endpoint with calls every path closed by its third sample — which is how three sides
     * of a rectangle went on selecting after that rule was written. So this one is drawn the way a
     * hand draws, in single-unit steps.
     */
    @Test
    fun anOpenLoopDrawnAsAHandDrawsItSelectsNothing() {
        val ink = PageStroke(
            "only",
            InkCodec.eraseMask(
                MutableStrokeInputBatch().apply {
                    add(InputToolType.UNKNOWN, 90f, 100f, 0L)
                    add(InputToolType.UNKNOWN, 110f, 100f, 10L)
                }.toImmutable(),
                6f,
            ),
        )
        setOverlay(allowFinger = true, lassoing = true, pageStrokes = listOf(ink))

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(70f, 70f))
            (1..60).forEach { moveTo(Offset(70f + it, 70f)) }
            (1..60).forEach { moveTo(Offset(130f, 70f + it)) }
            (1..60).forEach { moveTo(Offset(130f - it, 130f)) }
            // and lifted there, three sides drawn and the fourth never closed
            up()
        }
        compose.waitForIdle()

        compose.onNodeWithTag(OBJECT_TOOLTIP_TAG).assertDoesNotExist()
    }

    @Test
    fun theLassoInkSwitchIsAppliedByTheOverlay() {
        val ink = PageStroke(
            "only",
            InkCodec.eraseMask(
                MutableStrokeInputBatch().apply {
                    add(InputToolType.UNKNOWN, 90f, 100f, 0L)
                    add(InputToolType.UNKNOWN, 110f, 100f, 10L)
                }.toImmutable(),
                6f,
            ),
        )
        setOverlay(allowFinger = true, lassoing = true, pageStrokes = listOf(ink),
            lassoSettings = LassoSettings(ink = false))

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(70f, 70f))
            moveTo(Offset(130f, 70f))
            moveTo(Offset(130f, 130f))
            moveTo(Offset(70f, 130f))
            moveTo(Offset(70f, 70f))
            up()
        }
        compose.onNodeWithTag(OBJECT_TOOLTIP_TAG).assertDoesNotExist()
    }

    /** The same hand, closing on where it started. */
    @Test
    fun aClosedLoopDrawnAsAHandDrawsItSelects() {
        val ink = PageStroke(
            "only",
            InkCodec.eraseMask(
                MutableStrokeInputBatch().apply {
                    add(InputToolType.UNKNOWN, 90f, 100f, 0L)
                    add(InputToolType.UNKNOWN, 110f, 100f, 10L)
                }.toImmutable(),
                6f,
            ),
        )
        setOverlay(allowFinger = true, lassoing = true, pageStrokes = listOf(ink))

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(70f, 70f))
            (1..60).forEach { moveTo(Offset(70f + it, 70f)) }
            (1..60).forEach { moveTo(Offset(130f, 70f + it)) }
            (1..60).forEach { moveTo(Offset(130f - it, 130f)) }
            (1..60).forEach { moveTo(Offset(70f, 130f - it)) }
            up()
        }
        compose.waitForIdle()

        compose.onNodeWithTag(OBJECT_TOOLTIP_TAG).assertIsDisplayed()
    }

    @Test
    fun groupIsHiddenForASingleSelectedObject() {
        val ink = PageStroke(
            "only",
            InkCodec.eraseMask(
                MutableStrokeInputBatch().apply {
                    add(InputToolType.UNKNOWN, 90f, 100f, 0L)
                    add(InputToolType.UNKNOWN, 110f, 100f, 10L)
                }.toImmutable(),
                6f,
            ),
        )
        setOverlay(allowFinger = true, lassoing = true, pageStrokes = listOf(ink))

        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(Offset(70f, 70f))
            moveTo(Offset(130f, 70f))
            moveTo(Offset(130f, 130f))
            moveTo(Offset(70f, 130f))
            // Back to where it started: a lasso only selects when the gesture closes.
            moveTo(Offset(70f, 70f))
            up()
        }
        compose.waitForIdle()

        compose.onNodeWithTag(OBJECT_TOOLTIP_TAG).assertIsDisplayed()
        compose.onNodeWithTag(OBJECT_GROUP_TAG).assertDoesNotExist()
    }

    @Test
    fun draggingASelectionCornerRequestsAResize() {
        val ink = PageStroke(
            "only",
            InkCodec.eraseMask(
                MutableStrokeInputBatch().apply {
                    add(InputToolType.UNKNOWN, 90f, 100f, 0L)
                    add(InputToolType.UNKNOWN, 110f, 100f, 10L)
                }.toImmutable(),
                6f,
            ),
        )
        setOverlay(allowFinger = true, lassoing = true, pageStrokes = listOf(ink))
        val overlay = compose.onNodeWithTag(INK_OVERLAY_TAG)
        overlay.performTouchInput {
            down(Offset(70f, 70f))
            moveTo(Offset(130f, 70f))
            moveTo(Offset(130f, 130f))
            moveTo(Offset(70f, 130f))
            // Back to where it started: a lasso only selects when the gesture closes.
            moveTo(Offset(70f, 70f))
            up()
        }
        compose.waitForIdle()

        overlay.performTouchInput {
            down(Offset(113f, 103f))
            moveTo(Offset(160f, 145f))
            up()
        }
        compose.waitForIdle()

        assertEquals(setOf("only"), lassoResize?.targetIds)
        assertTrue(lassoResize!!.scaleX > 1f)
        assertTrue(lassoResize!!.scaleY > 1f)
    }

    @Test
    fun lassoMoveAndResizeExposeLivePreviewBeforeRelease() {
        val ink = PageStroke(
            "only",
            InkCodec.eraseMask(
                MutableStrokeInputBatch().apply {
                    add(InputToolType.UNKNOWN, 90f, 100f, 0L)
                    add(InputToolType.UNKNOWN, 110f, 100f, 10L)
                }.toImmutable(),
                6f,
            ),
        )
        val lasso = LassoHarness(listOf(ink))

        lasso.send(MotionEvent.ACTION_DOWN, 70f, 70f)
        val beforeTrace = lasso.gesture.renderRevision
        lasso.send(MotionEvent.ACTION_MOVE, 130f, 70f)
        assertTrue(
            "lasso samples did not invalidate the live trace",
            lasso.gesture.renderRevision > beforeTrace,
        )
        assertTrue(lasso.gesture.drawingPath().size > 1)
        lasso.send(MotionEvent.ACTION_MOVE, 130f, 130f)
        lasso.send(MotionEvent.ACTION_MOVE, 70f, 130f)
        lasso.send(MotionEvent.ACTION_UP, 70f, 70f)
        assertTrue("the completed lasso trace remained visible", lasso.gesture.drawingPath().isEmpty())
        assertEquals("the loop did not take the stroke", setOf("only"), lasso.selection?.inkIds)

        val selected = lasso.bounds()!!
        lasso.send(MotionEvent.ACTION_DOWN, selected.center.x, selected.center.y)
        lasso.send(MotionEvent.ACTION_MOVE, selected.center.x + 30f, selected.center.y + 25f)
        val moving = lasso.bounds()!!
        assertEquals(selected.center.x + 30f, moving.center.x, 0.01f)
        assertEquals(selected.center.y + 25f, moving.center.y, 0.01f)
        lasso.send(MotionEvent.ACTION_UP, selected.center.x + 30f, selected.center.y + 25f)

        val moved = lasso.bounds()!!
        lasso.send(MotionEvent.ACTION_DOWN, moved.right, moved.bottom)
        lasso.send(MotionEvent.ACTION_MOVE, moved.right + 25f, moved.bottom + 20f)
        val resizing = lasso.bounds()!!
        assertTrue("corner resize had no live horizontal preview", resizing.right > moved.right)
        assertTrue("corner resize had no live vertical preview", resizing.bottom > moved.bottom)
    }

    // -----------------------------------------------------------------------------------------
    // One loop, both kinds
    // -----------------------------------------------------------------------------------------

    private fun stroke(id: String, x: Float): PageStroke = PageStroke(
        id,
        InkCodec.eraseMask(
            MutableStrokeInputBatch().apply {
                add(InputToolType.UNKNOWN, x, 100f, 0L)
                add(InputToolType.UNKNOWN, x + 20f, 100f, 10L)
            }.toImmutable(),
            6f,
        ),
    )

    private fun square(id: String, left: Float, top: Float, side: Float): Outline.Shape {
        var next = 0
        return Outline.Shape(
            id = id,
            kind = ShapeKind.Rectangle,
            segments = seedSegments(
                ShapeKind.Rectangle, left, top, left + side, top + side,
            ) { "$id-seg-${'$'}{next++}" },
        ).withRecomputedBounds()
    }

    /** Traces a rectangular loop through the four corners given, in page units. */
    private fun LassoHarness.loop(left: Float, top: Float, right: Float, bottom: Float) {
        send(MotionEvent.ACTION_DOWN, left, top)
        send(MotionEvent.ACTION_MOVE, right, top)
        send(MotionEvent.ACTION_MOVE, right, bottom)
        send(MotionEvent.ACTION_MOVE, left, bottom)
        send(MotionEvent.ACTION_UP, left, top)
    }

    @Test
    fun aLoopAroundAShapeSelectsIt() {
        // The gap this closes: `InkLassoSelection` named stroke ids, so a loop round a shape
        // returned nothing at all.
        val lasso = LassoHarness(strokes = emptyList(), shapes = listOf(square("box", 60f, 60f, 40f)))

        lasso.loop(20f, 20f, 160f, 160f)

        assertEquals("the loop did not take the shape", setOf("box"), lasso.selection?.shapeIds)
        assertTrue("a shapes-only loop reported ink", lasso.selection!!.inkIds.isEmpty())
        assertTrue(lasso.selection!!.isShapeOnly)
    }

    @Test
    fun oneLoopTakesAStrokeAndAShapeTogether() {
        // "One lasso, one selection, however many kinds of thing are in it."
        val lasso = LassoHarness(
            strokes = listOf(stroke("line", 30f)),
            shapes = listOf(square("box", 60f, 60f, 40f)),
        )

        lasso.loop(10f, 10f, 200f, 200f)

        val held = lasso.selection!!
        assertEquals(setOf("line"), held.inkIds)
        assertEquals(setOf("box"), held.shapeIds)
        assertTrue("a mixed selection claimed to be one kind", !held.isInkOnly && !held.isShapeOnly)
        // The rectangle has to cover both, or the handles would describe only half of what moves.
        assertTrue(held.bounds.left <= 30f && held.bounds.right >= 100f)
    }

    @Test
    fun aHalfEnclosedShapeIsLeftAloneJustAsAHalfEnclosedStrokeIs() {
        val lasso = LassoHarness(
            strokes = listOf(stroke("line", 30f)),
            shapes = listOf(square("box", 60f, 60f, 80f)),
        )

        // Around the stroke, clipping the shape's right half.
        lasso.loop(10f, 10f, 100f, 200f)

        assertEquals(setOf("line"), lasso.selection?.inkIds)
        assertTrue("a partly circled shape was taken whole", lasso.selection!!.shapeIds.isEmpty())
    }

    @Test
    fun draggingAMixedSelectionMovesBothKinds() {
        val lasso = LassoHarness(
            strokes = listOf(stroke("line", 30f)),
            shapes = listOf(square("box", 60f, 60f, 40f)),
        )
        lasso.loop(10f, 10f, 200f, 200f)
        val before = lasso.bounds()!!

        lasso.send(MotionEvent.ACTION_DOWN, before.center.x, before.center.y)
        lasso.send(MotionEvent.ACTION_MOVE, before.center.x + 40f, before.center.y + 30f)
        lasso.send(MotionEvent.ACTION_UP, before.center.x + 40f, before.center.y + 30f)

        assertEquals("the ink half of the move never fired", 1, lasso.inkMoves)
        assertEquals("the shape half of the move never fired", setOf("box"), lasso.movedShapes)
        assertEquals(40f, lasso.shapeDx, 0.01f)
        assertEquals(30f, lasso.shapeDy, 0.01f)
    }

    // -----------------------------------------------------------------------------------------
    // One tap, one object — the lasso doing what a tap does with no tool in hand
    // -----------------------------------------------------------------------------------------

    private fun picture(id: String, left: Float, top: Float, side: Float) = Outline.Image(
        id = id,
        x = left,
        y = top,
        width = side,
        height = side,
        attachmentId = "$id-file",
    )

    @Test
    fun aTapOnAPictureSelectsItWithTheLassoInHand() {
        val lasso = LassoHarness(
            strokes = emptyList(),
            images = listOf(picture("photo", 40f, 40f, 60f)),
        )

        lasso.tap(70f, 70f)

        assertEquals("the tap did not take the picture", setOf("photo"), lasso.selection?.imageIds)
    }

    @Test
    fun aTapOnAShapeSelectsItAndATapOffItLetsGo() {
        val lasso = LassoHarness(strokes = emptyList(), shapes = listOf(square("box", 60f, 60f, 80f)))

        lasso.tap(60f, 100f)
        assertEquals(setOf("box"), lasso.selection?.shapeIds)

        // Well clear of the shape *and* of the selection rectangle, or the press would be read as
        // the start of a move rather than as a tap on bare paper.
        lasso.tap(400f, 400f)
        assertNull("a tap on bare canvas kept the selection", lasso.selection)
    }

    @Test
    fun aTapInsideATableLeavesItAlone() {
        // The one kind a tap deliberately does not take — `selectByTap`. An ink-only table is a
        // ruling drawn to be written inside, so a tap in it has to stay available to the ink there.
        val lasso = LassoHarness(
            strokes = emptyList(),
            tables = listOf(TableBounds("grid", InkBounds(40f, 40f, 300f, 200f))),
        )

        lasso.tap(150f, 120f)

        assertNull("a tap took the table", lasso.selection)
    }

    @Test
    fun aLoopThatCaughtNothingIsNotReadAsATap() {
        // Circling bare paper beside a picture and lifting over it must not end up holding the
        // picture: a loop is answered as a loop, and only a press that never travelled is a tap.
        val lasso = LassoHarness(
            strokes = emptyList(),
            images = listOf(picture("photo", 200f, 200f, 60f)),
        )

        lasso.send(MotionEvent.ACTION_DOWN, 230f, 230f)
        lasso.send(MotionEvent.ACTION_MOVE, 40f, 40f)
        lasso.send(MotionEvent.ACTION_MOVE, 40f, 120f)
        lasso.send(MotionEvent.ACTION_UP, 230f, 230f)

        assertNull("a loop that caught nothing was read as a tap", lasso.selection)
    }

    /**
     * Stands in for `EditorPane`: it holds the selection the gesture reads and writes.
     *
     * Which is the point of the split — the gesture owns how far the finger has travelled, the page
     * owns what is selected, and a shape can be in that selection without the gesture knowing.
     */
    private class LassoHarness(
        private val strokes: List<PageStroke>,
        private val shapes: List<Outline.Shape> = emptyList(),
        private val tables: List<TableBounds> = emptyList(),
        private val equations: List<Outline.Equation> = emptyList(),
        private val images: List<Outline.Image> = emptyList(),
    ) {
        val gesture = LassoGesture()
        var selection: CanvasSelection? = null
            private set
        var inkMoves = 0
            private set
        var movedShapes: Set<String> = emptySet()
            private set
        var shapeDx = 0f
            private set
        var shapeDy = 0f
            private set

        fun send(action: Int, x: Float, y: Float) {
            gesture.handle(
                event = MotionEvent.obtain(0L, 16L, action, x, y, 0),
                toPage = Matrix(),
                strokes = strokes,
                shapes = shapes,
                tables = tables,
                equations = equations,
                images = images,
                // The identity transform above makes a view pixel a page unit, so this is read as
                // both. A real one is `ViewConfiguration.touchSlop`.
                touchSlop = TAP_SLOP,
                selection = selection,
                onSelect = { selection = it },
                onMove = { inkMoves++ },
                onResize = {},
                onMoveShapes = { ids, dx, dy ->
                    movedShapes = ids
                    shapeDx = dx
                    shapeDy = dy
                },
            )
        }

        fun bounds(): InkBounds? = gesture.previewBounds(selection)

        /** A press that lands and lifts where it landed. */
        fun tap(x: Float, y: Float) {
            send(MotionEvent.ACTION_DOWN, x, y)
            send(MotionEvent.ACTION_UP, x, y)
        }

        private companion object {
            const val TAP_SLOP = 8f
        }
    }

    private fun motion(action: Int, x: Float, y: Float): MotionEvent =
        MotionEvent.obtain(0L, 16L, action, x, y, 0)

    /** [motion] with a tool type and a controllable clock, which the double-tap window needs. */
    private fun toolMotion(
        action: Int,
        x: Float,
        y: Float,
        toolType: Int,
        eventTime: Long,
    ): MotionEvent {
        val properties = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                this.toolType = toolType
            },
        )
        val coordinates = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 1f
                size = 1f
            },
        )
        return MotionEvent.obtain(
            0L,
            eventTime,
            action,
            1,
            properties,
            coordinates,
            0,
            0,
            1f,
            1f,
            0,
            0,
            if (toolType == MotionEvent.TOOL_TYPE_STYLUS) {
                InputDevice.SOURCE_STYLUS
            } else {
                InputDevice.SOURCE_TOUCHSCREEN
            },
            0,
        )
    }

    /** Two stationary taps of [toolType], spaced to land inside the double-tap window. */
    private fun doubleTapWith(gesture: DoubleTapGesture, toolType: Int, acceptStylus: Boolean): Boolean {
        var fired = false
        listOf(
            MotionEvent.ACTION_DOWN to 0L,
            MotionEvent.ACTION_UP to 10L,
            MotionEvent.ACTION_DOWN to 100L,
            MotionEvent.ACTION_UP to 110L,
        ).forEach { (action, at) ->
            val event = toolMotion(action, 120f, 140f, toolType, at)
            if (gesture.observe(event, acceptStylus = acceptStylus)) fired = true
            event.recycle()
        }
        return fired
    }

    private fun doubleTapGesture() = DoubleTapGesture(
        minimumIntervalMillis = 40L,
        maximumIntervalMillis = 300L,
        touchSlop = 8f,
    )

    /** The ask: with the lasso up, the pen may raise the paste button — it deposits nothing. */
    @Test
    fun aStylusDoubleTapIsADoubleTapWhileTheLassoIsActive() {
        assertTrue(
            "the pen could not raise paste under the lasso",
            doubleTapWith(doubleTapGesture(), MotionEvent.TOOL_TYPE_STYLUS, acceptStylus = true),
        )
    }

    /**
     * And the reason it is scoped to the lasso: under a brush those two taps are two marks, so
     * offering to paste on top of them would fire while someone is drawing.
     */
    @Test
    fun aStylusDoubleTapIsInkWhileADrawingToolIsActive() {
        assertFalse(
            "the pen raised paste while a drawing tool owned the page",
            doubleTapWith(doubleTapGesture(), MotionEvent.TOOL_TYPE_STYLUS, acceptStylus = false),
        )
    }

    /** The finger never depended on the tool, and must not start depending on it now. */
    @Test
    fun aFingerDoubleTapStillCountsWithoutTheLasso() {
        assertTrue(
            doubleTapWith(doubleTapGesture(), MotionEvent.TOOL_TYPE_FINGER, acceptStylus = false),
        )
    }

    /** A flipped pen is erasing, not gesturing, even though the lasso is what is selected. */
    @Test
    fun aFlippedPenDoubleTapIsNotAPasteGesture() {
        assertFalse(
            doubleTapWith(doubleTapGesture(), MotionEvent.TOOL_TYPE_ERASER, acceptStylus = true),
        )
    }

    @Test
    fun objectModeUsesWholeStrokeHitTestingInsteadOfAPartialMask() {
        setOverlay(
            allowFinger = true,
            erasing = true,
            eraser = EraserSettings(mode = EraserMode.Object),
        )
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertTrue(objectEraseCalls > 0)
        assertEquals(0, partialErases)
    }

    // --- hold for straight line ------------------------------------------------------------------
    //
    // The gesture is *one second of nothing happening*, so these are the only tests that touch the
    // clock: `autoAdvance` is turned off and time is moved by hand, which is also what makes the
    // negative cases possible at all — "the hold did not fire" is only meaningful once you can say
    // for certain that long enough went by for it to have fired.
    //
    // The overlay's transform is identity here, so the offsets below are page units.

    /** Draws [through] with the pointer left down, then lets [waitMillis] of clock go by. */
    private fun holdAfterDrawing(through: List<Offset>, waitMillis: Long = 1_500L) {
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput {
            down(through.first())
            through.drop(1).forEach { moveTo(it) }
        }
        compose.mainClock.advanceTimeBy(waitMillis)
        compose.waitForIdle()
    }

    private fun liftPointer() {
        compose.onNodeWithTag(INK_OVERLAY_TAG).performTouchInput { up() }
        compose.waitForIdle()
    }

    /**
     * [awaitLastStroke]'s counting twin, for the negative cases: the hold did nothing, so the
     * freehand stroke is still on its way back from the renderer thread and `up()` has not committed
     * it yet. Reading [strokes] straight after [liftPointer] is a race the CI emulator loses.
     *
     * The clock stays frozen while this waits: re-enabling it before the lift would let the hold
     * timer fire in the cases that pause for deliberately less than a second. Nothing here needs the
     * clock anyway — the count is bumped by a main-thread post from the renderer.
     */
    private fun awaitTheStroke(failure: String = "the lift committed no stroke") {
        compose.waitUntil(conditionDescription = failure, timeoutMillis = 5_000) { strokes == 1 }
    }

    @Test
    fun pausingAtTheEndOfALineReplacesItWithAStraightOne() {
        compose.mainClock.autoAdvance = false
        setOverlay(allowFinger = true, straightenOnHold = true)

        holdAfterDrawing(
            listOf(
                Offset(100f, 300f),
                Offset(200f, 306f),
                Offset(300f, 298f),
                Offset(400f, 304f),
            ),
        )

        val (start, end) = straightened ?: error("the hold produced no line")
        assertEquals(100f, start.x, 1f)
        assertEquals(400f, end.x, 1f)
        // Under 5 degrees off horizontal, so it is levelled rather than left as drawn.
        assertEquals(start.y, end.y, 0.5f)
        // And the freehand stroke it replaced never became ink: that is what makes it one Undo.
        assertEquals("the wet stroke should have been cancelled, not finished", 0, strokes)
    }

    /**
     * The other half of the bargain: the gesture costs nothing when it is not wanted. Lifting at the
     * end of the same line — which is what writing looks like — leaves the stroke alone.
     */
    @Test
    fun liftingWithoutPausingKeepsTheFreehandStroke() {
        compose.mainClock.autoAdvance = false
        setOverlay(allowFinger = true, straightenOnHold = true)

        holdAfterDrawing(
            listOf(Offset(100f, 300f), Offset(250f, 302f), Offset(400f, 300f)),
            waitMillis = 200L,
        )
        liftPointer()

        assertNull("a brief pause is not a hold", straightened)
        awaitTheStroke()
    }

    /** A pause in the middle of handwriting must not turn the word into a line. */
    @Test
    fun pausingAfterSomethingThatIsNotALineKeepsTheStroke() {
        compose.mainClock.autoAdvance = false
        setOverlay(allowFinger = true, straightenOnHold = true)

        holdAfterDrawing(
            listOf(
                Offset(100f, 300f),
                Offset(160f, 240f),
                Offset(220f, 360f),
                Offset(280f, 240f),
                Offset(340f, 360f),
            ),
        )
        liftPointer()

        assertNull("a zigzag is not a line", straightened)
        awaitTheStroke("and it is still the stroke the user drew")
    }

    /** The pen's own setting, so a pen it is turned off for behaves exactly as it did before. */
    @Test
    fun theHoldIsInertWhileTheSettingIsOff() {
        compose.mainClock.autoAdvance = false
        setOverlay(allowFinger = true, straightenOnHold = false)

        holdAfterDrawing(
            listOf(Offset(100f, 300f), Offset(250f, 300f), Offset(400f, 300f)),
        )

        assertNull(straightened)
        liftPointer()
        awaitTheStroke()
    }

    /**
     * A ruled stroke is already straight, drawn against an object the user deliberately laid on the
     * page. Swapping it for a shape would replace the mark they were making with a different kind of
     * thing, so the two features stay out of each other's way.
     */
    @Test
    fun aStrokeDrawnAgainstTheRulerIsNeverStraightened() {
        compose.mainClock.autoAdvance = false
        setOverlay(
            allowFinger = true,
            straightenOnHold = true,
            ruler = Ruler(400f, 300f, 0f, RulerKind.Straight, 800f),
        )

        holdAfterDrawing(
            listOf(Offset(100f, 300f), Offset(250f, 300f), Offset(400f, 300f)),
        )

        assertNull(straightened)
        liftPointer()
        awaitTheStroke()
    }
}
