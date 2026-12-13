package com.vivenotes.ui.editor

import android.content.ClipboardManager
import android.graphics.RectF
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.ink.brush.Brush
import androidx.ink.strokes.Stroke as InkStroke
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import com.vivenotes.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emptyFlow
import com.vivenotes.data.SpellingIssue
import com.vivenotes.ai.InkTextRegion
import com.vivenotes.data.PEN_COLORS
import com.vivenotes.data.AttachmentStore
import com.vivenotes.data.EditorDefaults
import com.vivenotes.data.EraserSettings
import com.vivenotes.data.LassoSettings
import com.vivenotes.data.RulerKind
import com.vivenotes.data.RulerSettings
import com.vivenotes.data.ShapeSettings
import com.vivenotes.data.TableSettings
import com.vivenotes.model.Outline
import com.vivenotes.model.canRemoveColumn
import com.vivenotes.model.canRemoveRow
import com.vivenotes.model.ink.LineType
import com.vivenotes.model.ink.canFill
import com.vivenotes.ink.PageStroke
import com.vivenotes.ink.InkPoint
import com.vivenotes.graph.GraphDrag
import com.vivenotes.graph.GraphPainter
import com.vivenotes.ink.CanvasSelection
import com.vivenotes.ink.curveShape
import com.vivenotes.ink.isInkAndLines
import com.vivenotes.ink.selectByFingerTap
import com.vivenotes.ink.InkLassoMove
import com.vivenotes.ink.InkLassoResize
import com.vivenotes.ink.InkLassoSelection
import com.vivenotes.ink.InkBounds
import com.vivenotes.ink.pageBounds
import com.vivenotes.ink.Ruler
import com.vivenotes.ink.RulerPlacement
import com.vivenotes.ink.TableBounds
import com.vivenotes.model.Block
import com.vivenotes.model.Mark
import com.vivenotes.model.PageStyle
import com.vivenotes.model.PrintMargins
import com.vivenotes.model.RuleLines
import com.vivenotes.model.SpaceCut
import androidx.compose.ui.text.TextRange
import com.vivenotes.model.ocr.PictureHighlight
import com.vivenotes.model.search.ContentKind
import com.vivenotes.richtext.EditorStyle
import com.vivenotes.richtext.FormatCommand
import com.vivenotes.richtext.OutlineEditText
import com.vivenotes.richtext.QUOTE_STRIPE_COLOR
import com.vivenotes.richtext.SelectionState
import com.vivenotes.richtext.TextEdit
import com.vivenotes.ink.CanvasPasteLayoutRequest
import kotlinx.coroutines.flow.first
import com.vivenotes.ui.CanvasScrollTarget
import com.vivenotes.ink.PasteFrames
import com.vivenotes.ui.TextRestore
import com.vivenotes.ui.ContentReveal
import com.vivenotes.ui.OutlineBox
import com.vivenotes.ui.icons.MaterialSymbols
import com.vivenotes.ui.theme.CanvasColors
import com.vivenotes.ui.theme.LocalCanvasColors
import com.vivenotes.ui.theme.paintedWith
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

private val CANVAS_MIN_HEIGHT = 700.dp
private val CANVAS_TRAILING_SPACE = 320.dp

/** Blank canvas kept to the right of the widest container, so there is room to start another. */
private val CANVAS_TRAILING_WIDTH = 200.dp
private val CANVAS_MIN_WIDTH = 720.dp
/**
 * How far inside the window a revealed search result is placed.
 *
 * Not flush against the corner: a container scrolled hard against the edge has its move grip and
 * its left rule off screen, and a result that lands there reads as having overshot.
 */
private val REVEAL_MARGIN = 48.dp

/** How far down the window something can land and still count as in view. */
private const val SCROLL_TARGET_COMFORTABLE = 0.6f

/** Long enough for the canvas to grow to hold what just landed; a scroll can only wait so long. */
private const val SCROLL_RANGE_WAIT_MS = 1_000L
private const val SEARCH_HIGHLIGHT_MS = 1_800L
internal val GRIP_HEIGHT = 18.dp

/** Between a container's border and its text. */
internal val TEXT_BOX_PADDING = 6.dp
private val RESIZE_HANDLE_WIDTH = 18.dp

/**
 * Conservative budgets for speculative blank canvas, based on [Constraints]' packed axis sizes.
 *
 * The virtual document layout no longer needs to fit these budgets. They remain useful as a ceiling
 * on empty high-water growth: while one axis stays narrow, the other can offer substantially more
 * writing room; when both grow, neither blank direction gets to dominate memory and draw-node size.
 */
private const val CONSTRAINT_NARROW_PX = 8_191
private const val CONSTRAINT_SOLE_PX = 262_143
private const val CONSTRAINT_PAIRED_PX = 32_767

private data class CanvasConstraintBudget(val widthPx: Int, val heightPx: Int)

/**
 * Limits only the empty area requested around [requiredSize]. Document content is never shortened.
 *
 * [Constraints] can represent either two medium axes or one narrow axis plus one long axis. The
 * viewport and the endless-canvas high-water mark request blank writing room, but letting that
 * padding choose the medium/medium budget can cut off real content on the long axis. Each viable
 * budget is therefore tested against the required page first; only its remaining capacity is
 * offered to [requestedSize]. If content itself exceeds every budget, [requiredSize] wins unchanged
 * and [DocumentLayout] carries it without constructing a packed fixed-size constraint.
 *
 * Zoom belongs in the blank-space arithmetic because [Zoomed] reports the scaled size to its
 * parent, so a budgeted extension accounts for both its raw and projected extent.
 */
internal fun Density.limitEmptyCanvas(
    requiredSize: DpSize,
    requestedSize: DpSize,
    zoom: Float,
): DpSize {
    fun rawCeiling(reportedCeiling: Int): Int =
        if (zoom <= 1f) reportedCeiling else (reportedCeiling / zoom).toInt()

    fun constraintExtent(dp: Dp): Int {
        val raw = dp.roundToPx()
        return maxOf(raw, (raw * zoom).roundToInt())
    }

    fun CanvasConstraintBudget.holds(size: DpSize): Boolean =
        constraintExtent(size.width) <= widthPx && constraintExtent(size.height) <= heightPx

    fun CanvasConstraintBudget.fill(): DpSize {
        fun axis(required: Dp, requested: Dp, ceiling: Int): Dp = maxOf(
            required,
            minOf(requested, (rawCeiling(ceiling) / density).toDp()),
        )
        return DpSize(
            width = axis(requiredSize.width, requestedSize.width, widthPx),
            height = axis(requiredSize.height, requestedSize.height, heightPx),
        )
    }

    val budgets = listOf(
        CanvasConstraintBudget(CONSTRAINT_PAIRED_PX, CONSTRAINT_PAIRED_PX),
        CanvasConstraintBudget(CONSTRAINT_NARROW_PX, CONSTRAINT_SOLE_PX),
        CanvasConstraintBudget(CONSTRAINT_SOLE_PX, CONSTRAINT_NARROW_PX),
    )
    return budgets
        .asSequence()
        .filter { it.holds(requiredSize) }
        .map { it.fill() }
        .maxByOrNull { constraintExtent(it.width).toLong() * constraintExtent(it.height) }
        ?: requiredSize
}

/**
 * The page canvas: title, timestamp, ruled background, and free-form text containers.
 *
 * A page is not one linear document. Text lives in independently positioned containers
 * ("outlines"): tapping empty canvas starts a new one, and each can be dragged and resized. Each
 * container — and each table cell — is an [OutlineEditText] hosted through [NoteEditor], the one
 * place the Compose shell hands off to a View, so that span-based editing, IME handling, selection
 * UI and accessibility come from the platform.
 */
@Composable
fun EditorPane(
    title: String,
    createdAt: Long,
    defaults: EditorDefaults,
    /** The page's own appearance, from the View tab. */
    style: PageStyle,
    zoom: Float,
    /**
     * A pinch in flight: the zoom it has reached, not yet written down.
     *
     * Separate from the View tab's own `setZoom` because the two ask different things of the store.
     * A ribbon button is one decision and one write; a pinch is one decision reported sixty times a
     * second, and putting that through DataStore would be sixty file writes for one gesture.
     * [onZoomCommitted] is where it lands.
     */
    onZoomPinched: (Float) -> Unit = {},
    onZoomCommitted: () -> Unit = {},
    /**
     * Two fingers tapped twice anywhere on the page: the page's undo. Not called in [readMode],
     * where nothing on the page changes. See [detectTwoFingerDoubleTap].
     */
    onTwoFingerDoubleTap: () -> Unit = {},
    onTitleChange: (String) -> Unit,
    outlines: List<OutlineBox>,
    pageRevision: Int,
    /**
     * Which page is open. Not the same signal as [pageRevision]: a revision bump means "the
     * containers were rebuilt", which a row added to a table is, and clearing the selection there
     * would take the toolbar away from under the finger that had just used it. A page change is
     * what makes ids from somewhere else meaningless.
     */
    pageId: String? = null,
    initialBlocksFor: (String) -> List<Block>,
    commands: Flow<FormatCommand>,
    onBlocksChanged: (String, List<Block>) -> Unit,
    /** Each editor's changes, as undo steps of the page — see `OutlineEditText.onTextEdited`. */
    onTextEdited: (String, TextEdit) -> Unit = { _, _ -> },
    /** Text steps undone and redone, which the editor holding that text puts back. */
    textRestores: Flow<TextRestore> = emptyFlow(),
    /** Runs what it is given as one step of Undo — the words selected together, edited at once. */
    onTextEditsTogether: (() -> Unit) -> Unit = { it() },
    onSelectionChanged: (SelectionState) -> Unit,
    /** Whether anything is selected on the canvas, for the keys that act on a selection. */
    onCanvasSelectionChanged: (Boolean) -> Unit = {},
    /** A mark applied with no selection — the editor's new default, not an edit. */
    onMarkArmed: (Mark) -> Unit,
    onCreateOutline: (Float, Float) -> String,
    /**
     * Whether the Home tab's T is pressed.
     *
     * A tap on bare canvas opens a container only while it is. Defaulted true so the canvas can be
     * exercised in isolation, and because a test that taps to make a container should not have to
     * arm anything first.
     */
    textArmed: Boolean = true,
    onMoveOutline: (String, Float, Float) -> Unit,
    onResizeOutline: (String, Float) -> Unit,
    onSetOutlineMinHeight: (String, Float) -> Unit,
    onOutlineBlurred: (String) -> Unit,
    /** The TextBox toolkit. */
    onCopyOutline: (String) -> Unit = {},
    onDeleteOutlines: (Set<String>) -> Unit = {},
    /**
     * Back into the command bus, for the toolkit's Select all.
     *
     * The bar is raised a few dp from the editor it is about and could reach for it directly; it
     * does not, because there is one way to drive the editor and a second shorter one is how the
     * two drift apart. This goes out to the ViewModel and comes back through [commands].
     */
    onCommand: (FormatCommand) -> Unit = {},
    /** Window width and page width in dp, which is all Zoom to Page Width needs. */
    onCanvasMeasured: (Float, Float) -> Unit,
    /** Drawn while the Paper Size pane is open, so the margins being edited are visible. */
    showPrintMargins: Boolean,
    /**
     * A search result to show.
     *
     * A standing request rather than an event, because it usually arrives while the page it names
     * is still loading: it is honoured on the first composition where that page is open and the box
     * it names has been laid out, and [onRevealHandled] says it has been taken.
     */
    reveal: ContentReveal? = null,
    onRevealHandled: () -> Unit = {},
    /** A height on the page to bring into view, standing until [onScrollTargetHandled] takes it. */
    scrollTarget: CanvasScrollTarget? = null,
    onScrollTargetHandled: () -> Unit = {},
    /**
     * The page's ink, and what the armed tool does with it.
     *
     * Defaulted to a page with no ink and nothing in hand, so the canvas can be exercised in
     * isolation the way [OutlineContainer] can — and because those defaults leave the overlay
     * transparent to touch, which is what the tap and zoom tests depend on.
     */
    strokes: List<PageStroke> = emptyList(),
    drawStrokes: (() -> List<PageStroke>)? = null,
    /** True only after the final persisted erase/move replay for [pageId] has landed. */
    inkReady: Boolean = true,
    brush: Brush? = null,
    /** The armed shape's settings, or null when Insert Shape is not the tool in hand. */
    shaping: ShapeSettings? = null,
    /**
     * The ruler's settings while it is out, or null while it is away.
     *
     * Only which ruler and how big. Where it is lying is this composable's business, because it is
     * a fact about this moment and nothing outside the canvas has any use for it.
     */
    ruler: RulerSettings? = null,
    /**
     * The tables on the page, and everything that can be done to one.
     *
     * `tableArmed` is Insert Table in hand: the next tap on bare canvas puts one there, and
     * [onInsertTable] returns its id so the page can select what it just made.
     */
    /**
     * The pictures on the page.
     *
     * [attachments] is what turns an id into pixels, and is null in the tests and previews that
     * exercise the canvas without a database. `ImageLayer` is simply not composed then: a picture
     * whose bytes cannot be reached is not a picture.
     */
    images: List<Outline.Image> = emptyList(),
    attachments: AttachmentStore? = null,
    /** The text read out of each picture, by attachment id — see [ImageLayer.pictureText]. */
    pictureText: Map<String, String> = emptyMap(),
    /** Where the current search lands on each picture — see [ImageLayer.pictureHighlights]. */
    pictureHighlights: () -> Map<String, PictureHighlight> = { emptyMap() },
    /** The handwriting's recognized lines, for a screen reader — see [InkDescriptions]. */
    inkRegions: List<InkTextRegion> = emptyList(),
    spellingIssues: List<SpellingIssue> = emptyList(),
    spellingEnabled: Boolean = true,
    spellingSuggestions: suspend (SpellingIssue) -> List<String> = { emptyList() },
    onDismissSpelling: (SpellingIssue, Boolean) -> Unit = { _, _ -> },
    onMoveImages: (Set<String>, Float, Float) -> Unit = { _, _, _ -> },
    onResizeImages: (Set<String>, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onDeleteImages: (Set<String>) -> Unit = {},
    onSetImageBackground: (Set<String>, Int?) -> Unit = { _, _ -> },
    /** The page's top-left corner in page units, reported as it scrolls. See the `snapshotFlow`. */
    onViewport: (Float, Float, Float) -> Unit = { _, _, _ -> },
    tables: List<Outline.Table> = emptyList(),
    tableArmed: Boolean = false,
    onInsertTable: (Float, Float) -> String? = { _, _ -> null },
    onMoveTables: (Set<String>, Float, Float) -> Unit = { _, _, _ -> },
    onResizeTables: (Set<String>, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onDeleteTables: (Set<String>) -> Unit = {},
    onRecolorTables: (Set<String>, Int) -> Unit = { _, _ -> },
    /**
     * The ink row the Draw tab's panes share, which the object toolkit's colour and fill menus
     * offer too. A function so a colour joining the row does not recompose the page.
     */
    palette: () -> List<Int> = { PEN_COLORS },
    onAddPaletteColor: (Int) -> Unit = {},
    onSetTableBorderWidth: (Set<String>, Float) -> Unit = { _, _ -> },
    onSetTableFill: (Set<String>, Int?) -> Unit = { _, _ -> },
    onSetTableColumnWidth: (String, Int, Float) -> Unit = { _, _, _ -> },
    onSetTableRowMinHeight: (String, Int, Float) -> Unit = { _, _, _ -> },
    onInsertTableRow: (String, Int) -> Unit = { _, _ -> },
    onDeleteTableRow: (String, Int) -> Unit = { _, _ -> },
    onInsertTableColumn: (String, Int) -> Unit = { _, _ -> },
    onDeleteTableColumn: (String, Int) -> Unit = { _, _ -> },
    /**
     * The equations on the page, and everything that can be done to one.
     *
     * `equationArmed` is the Draw tab's ƒ in hand: the next tap on bare canvas puts the formula
     * there, and [onInsertEquation] returns its id so the page can select it — the same bargain
     * [onInsertTable] and [onInsertShape] strike.
     */
    equations: List<Outline.Equation> = emptyList(),
    equationArmed: Boolean = false,
    onInsertEquation: (Float, Float) -> String? = { _, _ -> null },
    onMoveEquations: (Set<String>, Float, Float) -> Unit = { _, _, _ -> },
    onResizeEquations: (Set<String>, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onDeleteEquations: (Set<String>) -> Unit = {},
    onRecolorEquations: (Set<String>, Int) -> Unit = { _, _ -> },
    onEditEquation: (Set<String>, String) -> Unit = { _, _ -> },
    /** Which formulas can be graphed, and placing one's graph below it — the equation's Graph button. */
    graphableFormulas: GraphableFormulas = GraphableFormulas.None,
    onGraphEquation: (Outline.Equation) -> Unit = {},
    /** Opens an equation in the Math pane. Null where there is no pane to open, and no button. */
    onOpenEquationInMath: ((Outline.Equation) -> Unit)? = null,
    /**
     * The graphs on the page. [onMutateGraph] receives a dragged point once it is let go; the page
     * keeps drawing that drag from [graphRewrites] until the engine's exact answer replaces it.
     */
    graphs: List<Outline.Graph> = emptyList(),
    graphRewrites: Map<String, GraphRewriteInFlight> = emptyMap(),
    onMoveGraphs: (Set<String>, Float, Float) -> Unit = { _, _, _ -> },
    onResizeGraphs: (Set<String>, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onDeleteGraphs: (Set<String>) -> Unit = {},
    onRecolorGraphs: (Set<String>, Int) -> Unit = { _, _ -> },
    onUpdateGraphs: (Set<String>, (Outline.Graph) -> Outline.Graph) -> Unit = { _, _ -> },
    onZoomGraphs: (Set<String>, Double) -> Unit = { _, _ -> },
    onFitGraphs: (Set<String>) -> Unit = {},
    onResetGraphs: (Set<String>) -> Unit = {},
    onMutateGraph: (Outline.Graph, GraphDrag) -> Unit = { _, _ -> },
    shapes: List<Outline.Shape> = emptyList(),
    onMoveShape: (String, Float, Float) -> Unit = { _, _, _ -> },
    onResizeShape: (String, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onResizeShapeArm: (String, String, Boolean, Float) -> Unit = { _, _, _, _ -> },
    onMoveShapeEnd: (String, Boolean, Float, Float) -> Unit = { _, _, _, _ -> },
    onMoveShapeVertex: (String, Int, Float, Float) -> Unit = { _, _, _, _ -> },
    /**
     * The lasso's halves, taking the whole set at once: one gesture is one edit and so one Undo,
     * however many shapes it caught.
     */
    onMoveShapes: (Set<String>, Float, Float) -> Unit = { _, _, _ -> },
    onResizeShapes: (Set<String>, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    onDeleteShapes: (Set<String>) -> Unit = {},
    onRecolorShapes: (Set<String>, Int) -> Unit = { _, _ -> },
    onSetShapeBorderWidth: (Set<String>, Float) -> Unit = { _, _ -> },
    onSetShapeLineType: (Set<String>, LineType) -> Unit = { _, _ -> },
    /** Null clears the fill: an absent inside, not a transparent one. */
    onSetShapeFill: (Set<String>, Int?) -> Unit = { _, _ -> },
    onAddShapeVertex: (String, String) -> Unit = { _, _ -> },
    onRemoveShapeVertex: (String, String, Boolean) -> Unit = { _, _, _ -> },
    erasing: Boolean = false,
    lassoing: Boolean = false,
    lassoSettings: LassoSettings = LassoSettings(),
    /**
     * Insert Space in hand. A drag draws a line across the page and everything past it
     * moves; [onInsertSpace] receives the one completed cut. See `com.vivenotes.model.PageSpace`.
     */
    insertingSpace: Boolean = false,
    onInsertSpace: (SpaceCut) -> Unit = {},
    /** The laser pointer in hand: the pen points, and nothing it does reaches the page. */
    laserPointing: Boolean = false,
    eraser: EraserSettings = EraserSettings(),
    allowFinger: Boolean = false,
    /**
     * Read mode: [ReadModeShield] lies over the page and takes every touch, so the page scrolls and
     * pinches and nothing on it can be drawn on, typed into, selected or moved.
     */
    readMode: Boolean = false,
    onStrokeFinished: (InkStroke) -> Unit = {},
    /** Returns the new shape's id, so the page can select it — see the call site below. */
    onInsertShape: (ShapeSettings, Float, Float, Float, Float) -> String? = { _, _, _, _, _ -> null },
    /**
     * Whether the armed pen straightens a held stroke — `PenPreset.holdForStraightLine`.
     *
     * A flag beside [onStraightenStroke] rather than derived here, for the reason [brush] is built
     * by the caller: which pen is in hand is the shell's knowledge, and a canvas that had to look it
     * up would need the pen list to draw a page.
     */
    straightenOnHold: Boolean = false,
    /** One finished hold, in page units: start x, start y, end x, end y. */
    onStraightenStroke: (Float, Float, Float, Float) -> Unit = { _, _, _, _ -> },
    /**
     * Whether the tool in hand draws every stroke as a straight band — `HighlighterSettings.straightLine`.
     * A flag for the reason [straightenOnHold] is one.
     */
    straightLines: Boolean = false,
    onPartialErase: (InkStroke) -> Unit = {},
    onObjectErase: (InkStroke) -> Unit = {},
    onMoveSelection: (InkLassoMove) -> Unit = {},
    onResizeSelection: (InkLassoResize) -> Unit = {},
    /** The ink half of the held selection: the projections it names, not merely their rows. */
    onDeleteInkSelection: (InkLassoSelection) -> Unit = {},
    /** Puts the whole selection on the shared clipboard — every kind it holds, in one call. */
    onCopySelection: (CanvasSelection) -> Unit = {},
    /**
     * Locks or unlocks the whole selection. Locking groups what it holds;
     * unlocking ungroups it again, because the group *is* the lock (`Outline.lockGroup`).
     */
    onSetSelectionLocked: (CanvasSelection, Boolean) -> Unit = { _, _ -> },
    hasClipboard: Boolean = false,
    onPaste: (InkPoint) -> Unit = {},
    /** A paste of several objects, waiting to be measured before it is stacked; see [onPasteMeasured]. */
    pendingPasteLayout: CanvasPasteLayoutRequest? = null,
    /** Where pastes from another app will land on this page, while they are read and downloaded. */
    pastesLoadingAt: List<InkPoint> = emptyList(),
    onPasteMeasured: (CanvasPasteLayoutRequest, PasteFrames) -> Unit = { _, _ -> },
    onRecolorInkSelection: (Set<String>, Int) -> Unit = { _, _ -> },
    onToggleSelectionGroup: (CanvasSelection) -> Unit = {},
    onMoveTexts: (Set<String>, Float, Float) -> Unit = { _, _, _ -> },
    onResizeTexts: (Set<String>, Float, Float, Float, Float) -> Unit = { _, _, _, _, _ -> },
    formulaRecognitionAvailable: Boolean = false,
    recognitionRunning: Boolean = false,
    onRecognizeFormula: (CanvasSelection) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val shell = LocalCanvasColors.current
    val canvas = remember(shell, style.backgroundArgb) { shell.paintedWith(style.backgroundArgb) }
    val density = LocalDensity.current
    val primary = MaterialTheme.colorScheme.primary

    var focusedEditor by remember { mutableStateOf<OutlineEditText?>(null) }
    var focusedOutlineId by remember { mutableStateOf<String?>(null) }
    var lastFocusedEditor by remember { mutableStateOf<OutlineEditText?>(null) }
    var lastFocusedOutlineId by remember { mutableStateOf<String?>(null) }

    /**
     * The table cell with the caret in it, if any.
     *
     * Beside [focusedOutlineId] rather than folded into it: the two never both hold something, but
     * they mean different things downstream. A container id names something the text toolkit is
     * about; a cell id names where in a grid the Row and Column menus should insert.
     */
    var focusedCellId by remember { mutableStateOf<String?>(null) }

    val currentOnTextEdited = rememberUpdatedState(onTextEdited)
    val pageEditors = remember { PageEditors { id, edit -> currentOnTextEdited.value(id, edit) } }

    val currentTogether = rememberUpdatedState(onTextEditsTogether)
    val currentOnSelectionChanged = rememberUpdatedState(onSelectionChanged)
    val currentOutlines = rememberUpdatedState(outlines)
    val currentTables = rememberUpdatedState(tables)
    val hostContext = LocalContext.current
    val words = remember(pageEditors) {
        WordSelectionController(
            editors = pageEditors,
            ownerOf = { id ->
                if (currentOutlines.value.any { it.id == id }) id
                else currentTables.value.firstOrNull { !it.inkOnly && it.lockGroup == null && it.locate(id) != null }?.id
            },
            readingOrder = { owner -> currentTables.value.firstOrNull { it.id == owner }?.contentCellIds() ?: listOf(owner) },
            together = { body -> currentTogether.value(body) },
            record = { id, edit -> currentOnTextEdited.value(id, edit) },
            clipboard = { hostContext.getSystemService(ClipboardManager::class.java) },
            publish = { state -> currentOnSelectionChanged.value(state) },
        ).also { pageEditors.words = it }
    }
    /** What the editors report, with the marks every word selected together has in common. */
    val editorSelectionChanged: (SelectionState) -> Unit = { state -> onSelectionChanged(words.decorate(state)) }

    /**
     * Puts text input away, wherever on the page it is.
     *
     * Nothing else on this canvas ever would. An editor is a real `EditText`, and Compose does not
     * touch the focus of a View it is only hosting, so a tap landing anywhere but in another editor
     * leaves the caret where it was with the keyboard still up. Clearing only the selection is how a
     * table finished with could keep the caret in a cell that showed no chrome saying so.
     *
     * The ids and the ribbon are left to the blur that follows: `clearFocus` fires the same listener
     * a tap on another editor would, so there is one path out of a focused editor rather than two.
     *
     * Reads through the state itself rather than being captured, because the gesture handlers that
     * call it are keyed on page geometry and outlive the composition that built them.
     */
    val dismissTextInput: () -> Unit = {
        words.clear()
        lastFocusedEditor = null
        lastFocusedOutlineId = null
        focusedEditor?.let { editor ->
            editor.deactivateTextInput()
            // `clearFocus()` normally publishes this from the View's focus callback. A pointer
            // gesture can finish in the same frame as the AndroidView/Compose hand-off, though,
            // and on a large-screen host that callback is not guaranteed to arrive before the
            // ribbon reads its state. Dismissal is already definitive, so publish the definitive
            // state here as well; a later identical blur update is harmless.
            onSelectionChanged(SelectionState())
        }
    }

    /**
     * The row or column held by a tap on its gutter handle.
     *
     * Beside the selection rather than inside it, for the reason [TableAxis] gives: a
     * `CanvasSelection` holds objects on the page, and this is a place inside one of them.
     */
    var heldAxis by remember(pageId) { mutableStateOf<TableAxis?>(null) }
    var retainedInlineEditor by remember { mutableStateOf<OutlineEditText?>(null) }
    var retainedInlineOutlineId by remember { mutableStateOf<String?>(null) }
    /** Container to grab focus once composed — the one the user just created by tapping. */
    var pendingFocusId by remember { mutableStateOf<String?>(null) }

    /**
     * What that container should select once it has focus, or null to leave the caret where the
     * editor puts it.
     *
     * Set only by a revealed search result. A container created by tapping has no text to select, so
     * this stays null on that path.
     */
    var pendingSelection by remember { mutableStateOf<TextRange?>(null) }

    /** The same request aimed at one table cell, which is focused through the grid's own map. */
    var pendingCellFocus by remember { mutableStateOf<CellFocus?>(null) }
    var pastePopupAt by remember { mutableStateOf<InkPoint?>(null) }
    val heights = remember { mutableStateMapOf<String, Int>() }

    /**
     * Whether the text tool is armed, reachable from a gesture handler that outlives it.
     *
     * The canvas tap detector is keyed on page geometry and is deliberately not rebuilt when a tool
     * is picked up or put down — `ShapeLayer` learned the same lesson the harder way, where keying a
     * handler on state that changes mid-gesture killed the gesture that had asked for the change.
     */
    val currentTextArmed = rememberUpdatedState(textArmed)

    /** Insert Table in hand, read the same way and for the same reason. */
    val currentTableArmed = rememberUpdatedState(tableArmed)
    val currentOnInsertTable = rememberUpdatedState(onInsertTable)

    /** And the Draw tab's ƒ, whose formula the next tap on bare canvas places. */
    val currentEquationArmed = rememberUpdatedState(equationArmed)
    val currentOnInsertEquation = rememberUpdatedState(onInsertEquation)
    val currentEquations = rememberUpdatedState(equations)

    /**
     * Which containers currently hold text.
     *
     * The toolkit appears under the same rule the container's own chrome does — focused and
     * non-empty — and that second half is known here rather than in the ViewModel: an empty
     * container is a caret position, and a page of stray taps must not sprout toolbars.
     */
    val nonEmpty = remember { mutableStateMapOf<String, Boolean>() }

    var spellingMenu by remember(pageId, spellingEnabled, readMode) { mutableStateOf<SpellingIssue?>(null) }
    LaunchedEffect(spellingIssues) {
        if (spellingMenu !in spellingIssues) spellingMenu = null
    }
    // Erasing the word clears its OCR issue. The guide stays at that place for the rewrite.
    var spellingGuide by remember(pageId, spellingEnabled) { mutableStateOf<SpellingGuide?>(null) }
    // Read mode shows the page as written: no underlines, and the guide waits for writing to resume.
    val shownGuide = spellingGuide.takeUnless { readMode }

    /**
     * What is selected on this page, across kinds.
     *
     * Held here rather than in the ViewModel because nothing about it is persisted and a live drag
     * rewrites its bounds: a `StateFlow` write per gesture end is fine, one per frame is not.
     * Cleared with the page, since ids from the last page mean nothing on this one.
     */
    var selection by remember(pageId) { mutableStateOf<CanvasSelection?>(null) }
    var vertexEdit by remember(pageId) { mutableStateOf<CurveVertexEdit?>(null) }
    val insertionCurve = selection.curveShape(shapes)?.takeIf { it.lockGroup == null }
    LaunchedEffect(vertexEdit, insertionCurve?.id, insertionCurve?.segments?.size) {
        if (vertexEdit?.shapeId != insertionCurve?.id ||
            (vertexEdit?.mode == CurveVertexMode.Remove && (insertionCurve?.segments?.size ?: 0) < 2)
        ) vertexEdit = null
    }

    /**
     * The same thing, reachable from the canvas tap detector — which is keyed on page geometry and so
     * outlives every change to what is selected. Reading `selection` through the delegate would work
     * today and stop working the moment `remember(pageId)` hands out a new state, which is exactly
     * the kind of silent staleness the holders above exist to rule out.
     */
    val currentSelection = rememberUpdatedState(selection)

    /** The graph whose Sliders dialog is open — from a slider's name, or the graph's options menu. */
    var slidersOf by remember(pageId) { mutableStateOf<String?>(null) }

    /** Search feedback is emphasis, not an editable object selection. It therefore has no tooltip. */
    var inkSearchHighlight by remember(pageId) { mutableStateOf<InkBounds?>(null) }

    /** The picture hit just opened, shown strongly for a moment. Emphasis again, not a selection. */
    var imageSearchFocus by remember(pageId) { mutableStateOf<ImageSearchFocus?>(null) }
    val lassoGesture = remember { LassoGesture() }

    /**
     * The tables as rectangles, measured — see [TableBounds].
     *
     * A table's height is whatever its cells' text wraps to and the document stores only each row's
     * floor, so the model runs short the moment a cell overflows. The canvas laid the table out, so
     * the canvas says how tall it is; the floors stand in for the one frame before it has.
     */
    val tableBounds = remember(tables, heights.toMap()) {
        tables.map { table ->
            val measured = heights[table.id]?.let { with(density) { it.toDp().value } }
            TableBounds(
                id = table.id,
                lockGroup = table.lockGroup,
                groupId = table.groupId,
                bounds = InkBounds(
                    left = table.x,
                    top = table.y,
                    right = table.x + TABLE_GUTTER.value + table.width,
                    bottom = table.y + (measured ?: (TABLE_GUTTER.value + table.height)),
                ),
            )
        }
    }

    val textBounds = outlines.map { box ->
        TableBounds(box.id, InkBounds(box.x, box.y, box.x + box.width,
            box.y + (heights[box.id]?.let { with(density) { it.toDp().value } } ?: (box.minHeight + GRIP_HEIGHT.value))),
            groupId = box.groupId)
    }

    // Re-read against the page whenever any kind changes, so a deleted or undone object takes its
    // handles with it instead of leaving a rectangle over nothing.
    //
    // Keyed on the selection as well, because `reconcile` is also what widens a hold to a whole
    // group — an ink `groupId`, and now a locked group. A tap lands naming one object, and without
    // this key nothing would re-read it until the *page* next changed, so the other members of a
    // locked pair would be left out of the rectangle they are part of. Idempotent, so the write of
    // an equal selection ends the loop rather than restarting the effect.
    LaunchedEffect(selection, strokes, shapes, tableBounds, equations, images, graphs, textBounds) {
        selection = selection?.reconcile(strokes, shapes, tableBounds, equations, images, graphs, textBounds)
    }

    // A hold outlives neither its table's selection nor the row it named. Selecting something else
    // is the common way out; an index past the end is the one that would otherwise turn a shrinking
    // table into a bar whose buttons act on a row that is not there.
    LaunchedEffect(selection, tables) {
        heldAxis = heldAxis?.takeIf { axis ->
            val table = tables.firstOrNull { it.id == axis.tableId }
            selection?.holdsTable(axis.tableId) == true && when (axis) {
                is TableAxis.Row -> axis.index in table?.rows.orEmpty().indices
                is TableAxis.Column -> axis.index in table?.columns.orEmpty().indices
            }
        }
    }
    LaunchedEffect(lassoing) {
        if (!lassoing) lassoGesture.clear()
    }

    // A new filter applies to the next selection. Do not leave an excluded object held for dragging.
    LaunchedEffect(lassoSettings) {
        if (lassoing) {
            selection = null
            lassoGesture.clear()
        }
    }

    /**
     * Whether the ink overlay is the one moving what is selected, and so the one drawing its
     * rectangle and corners.
     *
     * Under the lasso it always was. It is now also while a finger points under a drawing tool
     * ([fingerPoints]): the overlay takes every touch then, so handles drawn by an object's own
     * layer would be handles nothing could reach. Each layer is handed the lasso's gesture on this
     * condition, which is what makes it follow the drag and leave its own chrome out.
     */
    val overlayHoldsSelection = selection?.let { it.canGroup || it.textIds.isNotEmpty() } == true || lassoing || fingerPoints(
        allowFinger = allowFinger,
        drawing = brush != null || erasing || laserPointing,
        lassoing = lassoing,
        shaping = shaping != null,
        insertingSpace = insertingSpace,
    )
    LaunchedEffect(inkSearchHighlight) {
        if (inkSearchHighlight != null) {
            delay(SEARCH_HIGHLIGHT_MS)
            inkSearchHighlight = null
        }
    }
    LaunchedEffect(imageSearchFocus) {
        if (imageSearchFocus != null) {
            delay(SEARCH_HIGHLIGHT_MS)
            imageSearchFocus = null
        }
    }

    LaunchedEffect(pageRevision, hasClipboard) {
        pastePopupAt = null
    }

    val editorStyle = remember(density, primary) {
        with(density) {
            EditorStyle(
                indentStepPx = 28.dp.roundToPx(),
                listGapPx = 34.dp.roundToPx(),
                bulletRadiusPx = 3.dp.roundToPx(),
                accentColor = primary.toArgb(),
                codeBackgroundColor = Color.White.copy(alpha = 0.07f).toArgb(),
                // The desktop app's stripe: green, 3 wide, the text 14 in from where it starts.
                quoteColor = QUOTE_STRIPE_COLOR,
                quoteStripePx = 3.dp.roundToPx(),
                quoteGapPx = 11.dp.roundToPx(),
            )
        }
    }

    // Delete and Esc ask the ViewModel whether anything is selected before they take the key.
    val holdsSelection = selection?.isEmpty == false
    DisposableEffect(holdsSelection) {
        onCanvasSelectionChanged(holdsSelection)
        onDispose { onCanvasSelectionChanged(false) }
    }

    /** What the toolkit's trash does to [CanvasSelection], and the Delete key with it. */
    val deleteHeld: (CanvasSelection) -> Unit = { held ->
        onTextEditsTogether {
            held.inkHalf()?.let(onDeleteInkSelection)
            if (held.shapeIds.isNotEmpty()) onDeleteShapes(held.shapeIds)
            if (held.tableIds.isNotEmpty()) onDeleteTables(held.tableIds)
            if (held.equationIds.isNotEmpty()) onDeleteEquations(held.equationIds)
            if (held.imageIds.isNotEmpty()) onDeleteImages(held.imageIds)
            if (held.graphIds.isNotEmpty()) onDeleteGraphs(held.graphIds)
            if (held.textIds.isNotEmpty()) onDeleteOutlines(held.textIds)
            selection = null
            lassoGesture.clear()
        }
    }
    // The collector below starts once, so it reaches the page's current selection through these.
    val currentDeleteHeld = rememberUpdatedState(deleteHeld)

    // Commands are one-shot events, so they are collected rather than read from state —
    // replaying them on recomposition would re-apply formatting.
    LaunchedEffect(Unit) {
        commands.collect { command ->
            when (command) {
                FormatCommand.DeactivateTextInput -> {
                    words.clear()
                    val editor = focusedEditor ?: retainedInlineEditor
                    val outlineId = focusedOutlineId ?: retainedInlineOutlineId
                    val editorWasFocused = editor?.hasFocus() == true
                    pendingFocusId = null
                    focusedEditor = null
                    focusedOutlineId = null
                    focusedCellId = null
                    lastFocusedEditor = null
                    lastFocusedOutlineId = null
                    retainedInlineEditor = null
                    retainedInlineOutlineId = null
                    editor?.deactivateTextInput()
                    // A retained link target has already lost View focus to its popup, so it
                    // will not produce another blur callback when the Draw tool releases it.
                    if (!editorWasFocused && outlineId != null) onOutlineBlurred(outlineId)
                    onSelectionChanged(SelectionState())
                }
                // Picking up another tool drops the object selection. The lasso's preview goes with
                // it for the reason Delete clears both: it holds the transform the handles were
                // drawn from, and a live one outliving the selection is a rectangle over nothing.
                FormatCommand.ClearCanvasSelection -> {
                    selection = null
                    lassoGesture.clear()
                }
                // Never over a caret: there Delete is the text's own.
                FormatCommand.DeleteCanvasSelection -> if (focusedEditor == null) {
                    currentSelection.value?.takeIf { !it.isEmpty }?.let(currentDeleteHeld.value)
                }
                FormatCommand.RestoreTextFocus -> {
                    (focusedEditor ?: lastFocusedEditor)?.let { editor -> editor.post { editor.requestFocus() } }
                }
                FormatCommand.RetainInlineTarget -> {
                    retainedInlineEditor = focusedEditor ?: lastFocusedEditor
                    retainedInlineOutlineId = focusedOutlineId ?: lastFocusedOutlineId
                }
                FormatCommand.ReleaseInlineTarget -> {
                    val releasedId = retainedInlineOutlineId
                    retainedInlineEditor = null
                    retainedInlineOutlineId = null
                    if (releasedId != null && focusedOutlineId != releasedId) onOutlineBlurred(releasedId)
                }
                is FormatCommand.InsertLink -> {
                    (retainedInlineEditor ?: focusedEditor)?.apply(command)
                    retainedInlineEditor = null
                    retainedInlineOutlineId = null
                }
                else -> {
                    val editor = focusedEditor
                    if (editor != null) {
                        editor.apply(command)
                    } else if (command is FormatCommand.SetMark) {
                        // Nothing focused, so there is nothing to format — but choosing a font or
                        // size still says what the next text should look like.
                        onMarkArmed(command.mark)
                    }
                }
            }
        }
    }

    LaunchedEffect(pageRevision) {
        lastFocusedEditor = null
        lastFocusedOutlineId = null
        retainedInlineEditor = null
        retainedInlineOutlineId = null
    }

    // The editors the words were selected in are rebuilt, or belong to another page.
    LaunchedEffect(pageRevision, pageId) { words.clear() }

    // An undone or redone text step leaves its box being edited, with the caret where the text
    // changed — in the editor already showing it, so no other box loses its caret.
    LaunchedEffect(textRestores) {
        textRestores.collect { restore ->
            val editor = pageEditors.byId[restore.outlineId] ?: return@collect
            editor.restore(restore.blocks, restore.selection)
            editor.requestFocus()
        }
    }

    val sheet = style.pageSizeDp?.let { (w, h) -> DpSize(w.dp, h.dp) }

    // What the content occupies, measured from the page's own top-left corner and including the
    // band the title sits in. Derived rather than recomputed: the canvas now grows as the user
    // scrolls, so this is read on far more recompositions than it used to be.
    val contentBounds by remember(
        outlines,
        tableBounds,
        strokes,
        shapes,
        images,
        equations,
        graphs,
        style.hideTitle,
        density,
    ) {
        derivedStateOf {
            var width = 0.dp
            var height = if (style.hideTitle) 0.dp else PageStyle.TITLE_BAND_DP.dp

            fun include(bounds: InkBounds?) {
                if (bounds == null) return
                width = maxOf(width, bounds.right.dp)
                height = maxOf(height, bounds.bottom.dp)
            }

            outlines.forEach { box ->
                val measuredHeight = heights[box.id]
                    ?.let { with(density) { it.toDp().value } }
                    ?: box.minHeight
                include(InkBounds(box.x, box.y, box.x + box.width, box.y + measuredHeight))
            }
            tableBounds.forEach { include(it.bounds) }
            strokes.forEach { include(it.pageBounds) }
            shapes.forEach { include(it.pageBounds()) }
            images.forEach { include(it.pageBounds()) }
            equations.forEach { include(it.pageBounds()) }
            graphs.forEach { include(it.pageBounds()) }
            DpSize(width, height)
        }
    }

    // Measured here because only the canvas knows how its text wraps: in an editor styled as these
    // are, at the same widths, so each pasted object keeps its margin from the next. Where the content
    // above them ends is a fact only this knows too, for the same reason.
    LaunchedEffect(pendingPasteLayout, editorStyle) {
        val request = pendingPasteLayout ?: return@LaunchedEffect
        val frames = measurePastedOutlines(hostContext, density, editorStyle, request.outlines)
        onPasteMeasured(request, frames.copy(contentBottom = contentBounds.height.value))
    }

    // A chosen paper size binds the page only while the page can hold the content. Once something
    // sits outside it, clipping to it would hide the user's work, so the sheet steps back to being
    // a guide and the canvas covers the content instead. Live state, so dragging a container over
    // the edge and back flips it both ways.
    val fits = sheet != null &&
        contentBounds.width <= sheet.width && contentBounds.height <= sheet.height

    // What the page *is*, as opposed to how much of it can be scrolled: the sheet when one holds
    // the content, otherwise whatever the content needs. This is what Zoom to Page Width fits.
    val pageSize = if (fits) {
        sheet
    } else {
        DpSize(
            maxOf(contentBounds.width, sheet?.width ?: 0.dp, CANVAS_MIN_WIDTH),
            maxOf(contentBounds.height, sheet?.height ?: 0.dp, CANVAS_MIN_HEIGHT),
        )
    }

    // Hoisted above the measurement below because the pinch handler is a modifier *on* it, and a
    // modifier is built before the block that would otherwise declare these.
    val horizontal = rememberScrollState()
    val vertical = rememberScrollState()
    val scope = rememberCoroutineScope()
    // The platform's own fling curve, so letting go of the page decelerates the way letting go
    // of anything else on the device does.
    val flingSpec = rememberSplineBasedDecay<Float>()

    /**
     * Scrolls a revealed search result into view and hands the caret to it.
     *
     * Keyed on the page's geometry as well as on the request, because the request almost always
     * arrives before the page it names: opening a result switches page, and the containers land a
     * few frames later. Returning early leaves the request standing, and the next list of outlines
     * runs this again.
     *
     * The scroll targets the box's own corner rather than the match inside it: a block's position on
     * screen is known only to the editor that laid it out, and a container is small enough that its
     * top-left corner puts the caret on screen.
     */
    LaunchedEffect(reveal, pageId, outlines, tables, images, strokes, inkReady, zoom) {
        val target = reveal ?: return@LaunchedEffect
        if (target.pageId != pageId) return@LaunchedEffect
        if (target.kind == ContentKind.Ink && !inkReady) return@LaunchedEffect
        inkSearchHighlight = null
        imageSearchFocus = null
        val corner = when (target.kind) {
            // The title is the page's own header, which is at the origin whatever else has moved.
            ContentKind.Title -> InkPoint(0f, 0f)
            ContentKind.Text -> outlines.firstOrNull { it.id == target.boxId }
                ?.let { InkPoint(it.x, it.y) }
            // A cell has no geometry of its own, so the canvas scrolls to its table.
            ContentKind.Cell -> tables.firstOrNull { it.id == target.tableId }
                ?.let { InkPoint(it.x, it.y) }
            // The line rather than the picture's corner, when it is known where the line is: a long
            // screenshot's match can be pages below its top.
            ContentKind.Image -> images.firstOrNull { it.id == target.boxId }?.let { image ->
                val highlight = target.imageHighlight
                if (highlight == null) {
                    InkPoint(image.x, image.y)
                } else {
                    InkPoint(
                        image.x + highlight.left * image.width,
                        image.y + highlight.top * image.height,
                    )
                }
            }
            ContentKind.Ink -> target.inkBounds?.let { InkPoint(it.left, it.top) }
        } ?: run {
            // The page is open — `pageId` matching means these outlines are its own, since a page
            // publishes its id and its boxes in one write — and the box is not on it. The index was
            // stale: something deleted it between being searched and being asked for. Dropping the
            // request is the honest end, and leaving it standing would fire it at whatever came next.
            onRevealHandled()
            return@LaunchedEffect
        }

        val scale = zoom * density.density
        val margin = with(density) { REVEAL_MARGIN.toPx() }
        horizontal.animateScrollTo((corner.x * scale - margin).roundToInt().coerceAtLeast(0))
        vertical.animateScrollTo((corner.y * scale - margin).roundToInt().coerceAtLeast(0))

        when (target.kind) {
            // A title has no editor to put a caret in — it is a Compose field with no focus
            // requester — so showing the page is the whole of what opening it can honestly do.
            ContentKind.Title -> Unit
            // The scroll above is the whole of it in read mode too: a caret there would bring up a
            // keyboard over a page that cannot be typed into, and a selection would raise handles
            // nothing can reach.
            ContentKind.Text -> if (!readMode) {
                pendingSelection = TextRange(target.start, target.end)
                pendingFocusId = target.boxId
            }
            ContentKind.Cell -> if (!readMode) {
                pendingCellFocus = CellFocus(
                    cellId = target.boxId,
                    selection = TextRange(target.start, target.end),
                )
            }
            // The words themselves when it is known where they are, without selecting anything: as
            // with handwriting, opening a result is navigation, and a selection would put delete and
            // recolour on the picture merely because someone opened a hit. A picture not yet read
            // for positions still gets the selection, which at least says *this* is the one.
            ContentKind.Image -> images.firstOrNull { it.id == target.boxId }?.let { image ->
                val highlight = target.imageHighlight
                if (highlight == null) {
                    if (!readMode) selection = CanvasSelection.ofImage(image)
                } else {
                    selection = null
                    lassoGesture.clear()
                    imageSearchFocus = ImageSearchFocus(image.id, highlight)
                }
            }
            ContentKind.Ink -> {
                // A search result is navigation, not an editing gesture. Reusing CanvasSelection
                // here exposed delete/recolour/formula actions merely because someone opened a hit.
                selection = null
                lassoGesture.clear()
                inkSearchHighlight = target.inkBounds
            }
        }
        onRevealHandled()
    }

    // Read through holders, never captured: the pinch handler is keyed on nothing and outlives every
    // recomposition, so a captured zoom would be frozen at whatever it was when the page opened.
    val currentZoom = rememberUpdatedState(zoom)
    val currentOnZoomPinched = rememberUpdatedState(onZoomPinched)
    val currentOnZoomCommitted = rememberUpdatedState(onZoomCommitted)
    val currentOnTwoFingerDoubleTap = rememberUpdatedState(onTwoFingerDoubleTap)
    val currentReadMode = rememberUpdatedState(readMode)

    /**
     * Where the ruler is lying. Transient, and page-scoped in units only, not in ownership: it stays
     * put across a page switch, the way a ruler stays on the desk.
     *
     * Seeded once, the first time it comes out, from the middle of what is on screen. Kept when it
     * is put away, so bringing it back does not lose the angle you set.
     */
    var rulerPlacement by remember { mutableStateOf<RulerPlacement?>(null) }

    /**
     * The window, in view dp. A layout fact, captured out of [BoxWithConstraints] because the
     * straightedge's length is measured from it.
     */
    var viewport by remember { mutableStateOf(DpSize.Zero) }

    // Something landed from outside the canvas — a document's pages, which go under what is already
    // here and so usually below the window, where nothing on screen would say that they arrived. Left
    // alone when it is already where the eye is, so importing onto a fresh page does not move the title.
    LaunchedEffect(scrollTarget, pageId) {
        val target = scrollTarget ?: return@LaunchedEffect
        if (target.pageId != pageId) return@LaunchedEffect
        val top = target.y * zoom * density.density
        val windowHeight = viewport.height.value * density.density
        if (top < vertical.value || top > vertical.value + windowHeight * SCROLL_TARGET_COMFORTABLE) {
            val destination = (top - with(density) { REVEAL_MARGIN.toPx() }).roundToInt().coerceAtLeast(0)
            // The objects arrive a frame or two before the canvas has grown to hold them, and a scroll
            // asked for sooner stops at the page's old end.
            withTimeoutOrNull(SCROLL_RANGE_WAIT_MS) { snapshotFlow { vertical.maxValue }.first { it >= destination } }
            vertical.animateScrollTo(destination)
        }
        onScrollTargetHandled()
    }

    val laidRuler = ruler?.let { settings ->
        rulerPlacement?.let {
            // The straightedge spans the viewport's *diagonal*, so it still crosses the whole window
            // at any rotation rather than falling short of the corners at 45°. Divided by the zoom
            // because it is placed in page units and has to keep covering the screen as the page
            // grows under it. The semicircle keeps its own diameter — it is a protractor, not a
            // horizon.
            val span = when (settings.kind) {
                RulerKind.Straight ->
                    hypot(viewport.width.value, viewport.height.value) / zoom
                RulerKind.Protractor -> settings.diameterDp.toFloat()
            }
            Ruler(it.centerX, it.centerY, it.angleRadians, settings.kind, span)
        }
    }
    val currentRuler = rememberUpdatedState(laidRuler)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            // Only a page bound by a sheet has an outside. One the content has outgrown is canvas
            // all the way to its edge, and painting a surround there would say otherwise.
            .background(if (fits) MaterialTheme.colorScheme.surfaceContainer else canvas.background)
            // Ahead of the pinch on the same node, which is the whole of how the two are kept
            // apart: on the Initial pass modifiers are asked in order, so a gesture that began on
            // the ruler is claimed here and the pinch below stands down.
            .pointerInput(Unit) {
                detectRulerDrag(
                    rulerAt = { currentRuler.value },
                    toPage = {
                        android.graphics.Matrix().also {
                            inkPageToView(
                                zoom = currentZoom.value,
                                density = density.density,
                                scrollX = horizontal.value.toFloat(),
                                scrollY = vertical.value.toFloat(),
                            ).invert(it)
                        }
                    },
                    onMove = { dx, dy ->
                        rulerPlacement = rulerPlacement?.let {
                            it.copy(centerX = it.centerX + dx, centerY = it.centerY + dy)
                        }
                    },
                    onTurn = { radians ->
                        rulerPlacement = rulerPlacement?.let {
                            it.copy(angleRadians = it.angleRadians + radians)
                        }
                    },
                    onTapDial = {
                        currentRuler.value?.let { held ->
                            rulerPlacement = rulerPlacement
                                ?.copy(angleRadians = held.turnedToNextEighth().angleRadians)
                        }
                    },
                )
            }
            // On the outermost node of the pane, because that is the only one that is an ancestor of
            // both the scrolling page and the ink overlay — see `detectPinchZoom` for why nothing
            // less than an ancestor can take a gesture off either of them.
            .pointerInput(Unit) {
                /**
                 * Where the gesture has got to, seeded from the page on the first sample.
                 *
                 * Not re-read from [zoom] each time, because pointers arrive faster than frames do:
                 * two samples in one frame both see the zoom the *last* frame composed, so chaining
                 * from the prop would apply the second one's scale to the first one's zoom and quietly
                 * drop a step. The scroll below composes correctly against this without waiting for a
                 * layout — it is all one scaling of the same content space.
                 */
                var live: Float? = null
                detectPinchZoom(
                    onPinch = { focus, pan, zoomChange ->
                        val step = pinchStep(
                            zoom = live ?: currentZoom.value,
                            scrollX = horizontal.value.toFloat(),
                            scrollY = vertical.value.toFloat(),
                            focus = focus,
                            pan = pan,
                            zoomChange = zoomChange,
                        )
                        live = step.zoom
                        currentOnZoomPinched.value(step.zoom)
                        // Raw deltas for the reason `ScrollStatePan` uses them: the page has to keep
                        // up with the fingers exactly. Each is clamped to the scroll range the
                        // *previous* zoom laid out, so a pinch at the far edge of the page lags by a
                        // frame — the next sample measures from where the scroll actually got to, so
                        // it corrects itself rather than accumulating.
                        horizontal.dispatchRawDelta(step.dx)
                        vertical.dispatchRawDelta(step.dy)
                    },
                    onEnd = {
                        live = null
                        currentOnZoomCommitted.value()
                    },
                )
            }
            // After the pinch on the same node, so a pinch under way is not also a tap.
            .pointerInput(Unit) {
                detectTwoFingerDoubleTap {
                    if (!currentReadMode.value) currentOnTwoFingerDoubleTap.value()
                }
            },
    ) {
        // The window onto the page, in page units: what the user can see at this zoom.
        val window = DpSize(maxWidth / zoom, maxHeight / zoom)

        // How far the canvas has been extended to meet the user, counted in whole screenfuls.
        //
        // A high-water mark, so scrolling back does not shrink the canvas out from under the
        // scroll position, and quantised to the screen so this changes about once per screenful
        // rather than once per frame — the difference between one recomposition and sixty.
        var reachedX by remember(pageRevision) { mutableIntStateOf(0) }
        var reachedY by remember(pageRevision) { mutableIntStateOf(0) }
        LaunchedEffect(pageRevision, window, density) {
            snapshotFlow {
                val across = with(density) { window.width.toPx() }
                val down = with(density) { window.height.toPx() }
                val x = if (across > 0f) ((horizontal.value / zoom + across) / across).toInt() else 0
                val y = if (down > 0f) ((vertical.value / zoom + down) / down).toInt() else 0
                x to y
            }.collect { (x, y) ->
                if (x > reachedX) reachedX = x
                if (y > reachedY) reachedY = y
            }
        }

        // A bound page stops at its sheet plus a surround — that is what choosing a size buys. An
        // unbounded one always keeps a screenful in front of wherever the user has got to, which is
        // what makes it feel like it has no end.
        val room = DpSize(pageSize.width + CANVAS_TRAILING_WIDTH, pageSize.height + CANVAS_TRAILING_SPACE)
        val requestedCanvasSize = if (fits) {
                DpSize(maxOf(room.width, window.width), maxOf(room.height, window.height))
            } else {
                DpSize(
                    maxOf(room.width, window.width * (reachedX + 1)),
                    maxOf(room.height, window.height * (reachedY + 1)),
                )
            }
        val canvasSize = density.limitEmptyCanvas(
            // The small working margin is part of the floor: even a page already larger than every
            // empty-area budget must leave enough space past its last object to continue writing.
            requiredSize = room,
            requestedSize = requestedCanvasSize,
            zoom,
        )

        // Reported rather than derived by the caller: these are layout facts, known here and
        // nowhere else. Writing them costs nothing and nothing recomposes from them.
        SideEffect { onCanvasMeasured(maxWidth.value, pageSize.width.value) }

        // Guarded, because writing state from a SideEffect on every pass would recompose for ever.
        val measured = DpSize(maxWidth, maxHeight)
        if (viewport != measured) SideEffect { viewport = measured }

        // Laid across the middle of what is on screen the first time it is asked for, because a
        // ruler that arrives off the edge of the window looks like a button that does nothing.
        LaunchedEffect(ruler != null) {
            if (ruler != null && rulerPlacement == null) {
                rulerPlacement = RulerPlacement(
                    centerX = horizontal.value / (zoom * density.density) + window.width.value / 2f,
                    centerY = vertical.value / (zoom * density.density) + window.height.value / 2f,
                    angleRadians = 0f,
                )
            }
        }

        // Read while drawing rather than while composing, so scrolling re-runs the ruling's draw
        // and nothing above it. Given as a lambda for exactly that reason — calling it here would
        // subscribe the whole page to every scrolled pixel.
        val visibleWindow: () -> Rect = {
            val left = horizontal.value / zoom
            val top = vertical.value / zoom
            with(density) {
                Rect(left, top, left + window.width.toPx(), top + window.height.toPx())
            }
        }
        // Where the page is being looked at, for inserts that arrive from the ribbon and so have no
        // tap to take a position from. A `snapshotFlow` rather than a read during composition: this
        // observes the scroll inside a coroutine, so keeping it current recomposes nothing — the same
        // property `visibleWindow` gets by being a lambda called in the draw.
        LaunchedEffect(horizontal, vertical, zoom, density, window) {
            snapshotFlow { horizontal.value to vertical.value }
                .conflate()
                .collect { (scrollX, scrollY) ->
                    onViewport(
                        scrollX / (zoom * density.density),
                        scrollY / (zoom * density.density),
                        window.width.value / zoom,
                    )
                }
        }
        val canPlaceAt: (InkPoint) -> Boolean = { point ->
            val offSheet = fits && (point.x > pageSize.width.value || point.y > pageSize.height.value)
            val onTitle = !style.hideTitle && point.y < PageStyle.TITLE_BAND_DP
            !offSheet && !onTitle
        }
        val offsetToPage: (Offset) -> InkPoint = { offset ->
            with(density) { InkPoint(offset.x.toDp().value, offset.y.toDp().value) }
        }
        val requestPasteAt: (InkPoint) -> Unit = { point ->
            if (hasClipboard && canPlaceAt(point)) pastePopupAt = point
        }

        // Provided so containers and the title read the page's colours, which may be nothing like
        // the shell's — a white page inside a dark app, or a page painted from the Page Color menu.
        CompositionLocalProvider(LocalCanvasColors provides canvas, LocalPageEditors provides pageEditors) {
            val guideBackdrop = if (shownGuide != null) {
                val pageLayer = rememberGraphicsLayer()
                val inkLayer = rememberGraphicsLayer()
                remember(pageLayer, inkLayer) { SpellingGuideBackdrop(pageLayer, inkLayer) }
            } else null
            PageViewport(zoom, horizontal, vertical, Modifier.recordSpellingBackdrop(guideBackdrop?.page)) {
                // One coordinate space. An outline's stored (x, y) is measured from this corner, and
                // so are the sheet, the ruling and the margin guides drawn behind it — before, the
                // content sat in a box below the title and the two disagreed by the height of the
                // header, which is why the guides never lined up with anything.
                DocumentLayout(
                    extent = canvasSize,
                    modifier = Modifier.testTag(PageTags.CANVAS),
                ) {
                    PageSurface(
                        sheet = sheet,
                        bound = fits,
                        canvasExtent = canvasSize,
                        colors = canvas,
                        ruleLines = style.ruleLines,
                        margins = style.margins.takeIf { showPrintMargins },
                        window = visibleWindow,
                    )

                    // Placed above the surface and beneath everything else on the page, so it hears
                    // a tap only when nothing else wanted it: taps on an object reach its layer,
                    // taps on a container reach its editor, and what is left is bare canvas. Two
                    // things happen there, in this order — a tap puts down whatever is selected, and
                    // a tap with nothing selected opens a container.
                    Box(
                        Modifier
                            .pointerInput(
                                pageRevision,
                                fits,
                                pageSize,
                                style.hideTitle,
                                hasClipboard,
                            ) {
                                val onTap: (Offset) -> Unit = tap@ { offset ->
                                    pastePopupAt = null
                                    // Putting the selection down is this tap's first duty, and it
                                    // ends the gesture. It used to belong to `ShapeLayer`, which
                                    // paid for it by consuming a down it had no shape under; that
                                    // stopped being affordable when the object layers moved in front
                                    // of the text containers, where such a down is also every tap
                                    // into a text box. It costs two taps — one to drop the object
                                    // and one to do what was asked — and a tap that landed on an
                                    // object or a container is never one of them.
                                    //
                                    // The caret goes with it, whatever tool is in hand. A cell is a
                                    // real `EditText`, so nothing else would take the focus and the
                                    // keyboard off it, and the grid would drop its handles while the
                                    // cell went on being typed into.
                                    if (currentSelection.value != null) {
                                        dismissTextInput()
                                        selection = null
                                        return@tap
                                    }
                                    // Dismissing the popup is not a tool's business, so it happens
                                    // either way; placing something is, so it does not.
                                    //
                                    // Read through the holders, never captured. This block is keyed
                                    // on page geometry and outlives every other recomposition, so a
                                    // captured `textArmed` would be frozen at whatever it was when
                                    // the page first composed.
                                    val point = offsetToPage(offset)
                                    // A tap that is not about to open a container is a dismissal: it
                                    // takes the caret out of whatever holds it and puts the keyboard
                                    // away. Only the text tool is excepted, and only because the
                                    // container it is about to open wants both — hiding the keyboard
                                    // a frame before something asks for it again is worse than
                                    // leaving it up. Ahead of `canPlaceAt`, since a tap off the sheet
                                    // is still a tap away from the writing.
                                    if (!currentTextArmed.value) dismissTextInput()
                                    if (!canPlaceAt(point)) return@tap
                                    if (currentTableArmed.value) {
                                        // Selected on arrival, as an inserted shape is: the handles
                                        // are the point of it being an object. The rectangle here is
                                        // the document's own guess at its height; the measurement
                                        // corrects it on the next frame, through `tableBounds`.
                                        currentOnInsertTable.value(point.x - 8f, point.y - 8f)
                                            ?.let { id ->
                                                selection = CanvasSelection.ofTable(
                                                    TableBounds(id, InkBounds(point.x, point.y, point.x, point.y)),
                                                )
                                            }
                                        return@tap
                                    }
                                    if (currentEquationArmed.value) {
                                        // Placed by its top-left corner, like a table, and handed
                                        // straight back selected: the handles are the point of it
                                        // being an object, and they are unreachable while the tool
                                        // that makes new ones is still armed.
                                        currentOnInsertEquation.value(point.x - 8f, point.y - 8f)
                                            ?.let { id ->
                                                selection = currentEquations.value
                                                    .firstOrNull { it.id == id }
                                                    ?.let(CanvasSelection::ofEquation)
                                            }
                                        return@tap
                                    }
                                    if (!currentTextArmed.value) return@tap
                                    pendingFocusId = onCreateOutline(point.x - 8f, point.y - 8f)
                                }
                                if (hasClipboard) {
                                    detectCanvasTapGestures(
                                        onTap = onTap,
                                        onFingerDoubleTap = { requestPasteAt(offsetToPage(it)) },
                                    )
                                } else {
                                    detectTapGestures(onTap = onTap)
                                }
                            }
                            .documentExtent(canvasSize),
                    )

                    outlines.forEach { box ->
                        key(pageRevision, box.id) {
                            OutlineContainer(
                                box = box,
                                previewGesture = lassoGesture.takeIf { box.id in selection?.textIds.orEmpty() },
                                onSelectGroup = {
                                    dismissTextInput()
                                    textBounds.firstOrNull { it.id == box.id }?.let {
                                        selection = CanvasSelection(textIds = setOf(box.id), bounds = it.bounds)
                                    }
                                },
                                initialBlocks = initialBlocksFor(box.id),
                                editorStyle = editorStyle,
                                defaults = defaults,
                                focused = focusedOutlineId == box.id,
                                requestFocus = pendingFocusId == box.id,
                                // Only ever set alongside this container's own focus request, and
                                // cleared with it, so a stale range cannot be applied to the next
                                // container that happens to ask for focus.
                                selectRange = pendingSelection.takeIf { pendingFocusId == box.id },
                                onFocusHandled = {
                                    pendingFocusId = null
                                    pendingSelection = null
                                },
                                onFocused = { view ->
                                    words.onFocused(box.id)
                                    focusedEditor = view
                                    focusedOutlineId = box.id
                                    lastFocusedEditor = view
                                    lastFocusedOutlineId = box.id
                                    // A caret is a different way of saying where you are, so it
                                    // takes over from whatever was selected on the canvas. This is
                                    // the mirror of the object layers' own `onSelect`, which takes
                                    // the caret out of wherever it was: without both halves a shape
                                    // kept its handles and its bar while the writing had the
                                    // keyboard.
                                    //
                                    // The lasso's preview goes with the selection, for the reason
                                    // `ClearCanvasSelection` gives.
                                    //
                                    // A table cell does the opposite on purpose: putting a caret in
                                    // a cell selects its table, because a cell has no chrome of its
                                    // own to say which grid it belongs to. That is why this lives
                                    // here and not in `NoteEditor`.
                                    if (selection != null) {
                                        selection = null
                                        lassoGesture.clear()
                                    }
                                },
                                onBlurred = {
                                    if (focusedOutlineId == box.id) {
                                        focusedOutlineId = null
                                        focusedEditor = null
                                    }
                                    if (retainedInlineOutlineId != box.id) onOutlineBlurred(box.id)
                                },
                                onBlocksChanged = { blocks ->
                                    nonEmpty[box.id] = blocks.any { it.text.isNotBlank() }
                                    onBlocksChanged(box.id, blocks)
                                },
                                onSelectionChanged = editorSelectionChanged,
                                onMarkArmed = onMarkArmed,
                                onMove = { x, y -> onMoveOutline(box.id, x, y) },
                                onResize = { width -> onResizeOutline(box.id, width) },
                                onSetMinHeight = { height -> onSetOutlineMinHeight(box.id, height) },
                                onMeasured = { heightPx -> heights[box.id] = heightPx },
                            )
                        }
                    }

                    // Prime Object is in front of the writing, in the draw and in the hit test, and
                    // this is the one place that whole order is decided.
                    //
                    // The bug it exists for: an object dragged onto a text container could not be
                    // tapped at all. A container's editor is a real Android View, and
                    // `pointerInteropFilter` hands it the DOWN as the event tunnels past — before
                    // any bubbling-pass gesture handler runs — so whatever sat under it stayed
                    // silent however the layers were ordered.
                    //
                    // Two things answer it, and neither works alone. This stack is composed last, so
                    // it is drawn over the containers and hit-tested before them, and it declares
                    // [sharingTouchesWithSiblings] so hit testing carries on past it to the
                    // containers, the header and the bare-canvas tap target underneath. And the
                    // three layers claim their DOWN on the tunnelling pass, because sharing appends
                    // the branch below to the same path: on the bubbling pass the topmost layout is
                    // asked last, which is backwards for this.
                    //
                    // Tunnelling outermost-first is also why the stack reads inside out: pictures
                    // hold formulas, which hold shapes, and each layer draws its own canvas after
                    // the slot it holds. So a touch is offered to pictures, formulas, shapes,
                    // containers, bare canvas, while the paint order stays shapes under formulas
                    // under pictures. A layer with nothing under the finger consumes nothing.
                    //
                    // Inside the zoom — see ShapeLayer for why a shape can live in the page where
                    // ink cannot.
                    Box(
                        Modifier
                            .sharingTouchesWithSiblings()
                            .documentExtent(canvasSize),
                    ) {
                        val shapesAndFormulas: @Composable () -> Unit = {
                            EquationLayer(
                                equations = equations,
                                selection = selection,
                                canvasTextColor = canvas.text,
                                lassoGesture = lassoGesture.takeIf { overlayHoldsSelection },
                                interactive = shaping == null && !lassoing && !equationArmed &&
                                    !tableArmed && !insertingSpace,
                                visibleWindow = visibleWindow,
                                onSelect = {
                                    dismissTextInput()
                                    selection = it
                                },
                                onMove = { id, dx, dy -> onMoveEquations(setOf(id), dx, dy) },
                                onResize = { id, anchorX, anchorY, scaleX, scaleY ->
                                    onResizeEquations(setOf(id), anchorX, anchorY, scaleX, scaleY)
                                },
                                canvasExtent = canvasSize,
                            ) {
                                ShapeLayer(
                                    shapes = shapes,
                                    selection = selection,
                                    lassoGesture = lassoGesture.takeIf { overlayHoldsSelection },
                                    // While the shape tool is armed a drag draws a new shape, and
                                    // while the lasso or Insert Space is, the overlay owns every
                                    // gesture on the page — in none of the three may this layer
                                    // also try to edit what is under the pointer.
                                    interactive = shaping == null && !lassoing && !insertingSpace,
                                    visibleWindow = visibleWindow,
                                    // Only ever a selection. Clearing one belongs to the bare-canvas
                                    // tap now: this layer used to pay for it by consuming a down it
                                    // had no shape under, and in front of the containers such a down
                                    // is also every tap into a text box. The caret still has to
                                    // leave here, or it stays behind in a cell whose handles have
                                    // just disappeared.
                                    onSelect = {
                                        dismissTextInput()
                                        selection = it
                                    },
                                    onMoveShape = onMoveShape,
                                    onResizeShape = onResizeShape,
                                    onResizeShapeArm = onResizeShapeArm,
                                    onMoveShapeEnd = onMoveShapeEnd,
                                    onMoveShapeVertex = onMoveShapeVertex,
                                    canvasExtent = canvasSize,
                                ) {
                                    GraphLayer(
                                        graphs = graphs,
                                        selection = selection,
                                        canvasTextColor = canvas.text,
                                        paperColor = canvas.background,
                                        lassoGesture = lassoGesture.takeIf { overlayHoldsSelection },
                                        interactive = shaping == null && !lassoing && !equationArmed &&
                                            !tableArmed && !insertingSpace,
                                        visibleWindow = visibleWindow,
                                        onSelect = {
                                            dismissTextInput()
                                            selection = it
                                        },
                                        onMove = { id, dx, dy -> onMoveGraphs(setOf(id), dx, dy) },
                                        onResize = { id, anchorX, anchorY, scaleX, scaleY ->
                                            onResizeGraphs(setOf(id), anchorX, anchorY, scaleX, scaleY)
                                        },
                                        onMutate = onMutateGraph,
                                        onTrace = { id, x ->
                                            onUpdateGraphs(setOf(id)) { it.copy(traceX = x) }
                                        },
                                        onArea = { id, area ->
                                            onUpdateGraphs(setOf(id)) { it.copy(area = area) }
                                        },
                                        onParameter = { id, index, value ->
                                            onUpdateGraphs(setOf(id)) { it.withParameterValue(index, value) }
                                        },
                                        onEditSliders = { id -> slidersOf = id },
                                        rewrites = graphRewrites,
                                        canvasExtent = canvasSize,
                                    )
                                }
                            }
                        }

                        // The pictures hold all of it, when there is a store to read them from:
                        // it is absent in previews and in this pane's own tests, and the layer is
                        // then simply not composed.
                        val store = attachments
                        if (store != null) {
                            ImageLayer(
                                attachments = store,
                                images = images,
                                selection = selection,
                                lassoGesture = lassoGesture.takeIf { overlayHoldsSelection },
                                interactive = shaping == null && !lassoing &&
                                    !equationArmed && !tableArmed && !insertingSpace,
                                visibleWindow = visibleWindow,
                                onSelect = {
                                    dismissTextInput()
                                    selection = it
                                },
                                onMove = { id, dx, dy -> onMoveImages(setOf(id), dx, dy) },
                                onResize = { id, anchorX, anchorY, scaleX, scaleY ->
                                    onResizeImages(setOf(id), anchorX, anchorY, scaleX, scaleY)
                                },
                                density = density.density,
                                pictureText = pictureText,
                                pictureHighlights = pictureHighlights,
                                searchFocus = imageSearchFocus,
                                canvasExtent = canvasSize,
                                beneath = shapesAndFormulas,
                            )
                        } else {
                            shapesAndFormulas()
                        }
                    }

                    if (!style.hideTitle) {
                        PageHeader(
                            title = title,
                            createdAt = createdAt,
                            onTitleChange = onTitleChange,
                            modifier = Modifier
                                .width(pageSize.width)
                                .padding(start = 40.dp, end = 40.dp, top = 24.dp),
                        )
                    }

                    // In front of all of it. Compose hit-tests the last sibling first, so a table is
                    // asked before the object layers and before the containers they hold, which is
                    // what lets a table take its own taps from a shape drawn under it. A text
                    // container drawn over a table now yields the overlap to it, for the same reason
                    // a shape dragged onto a container takes its own taps back.
                    tables.forEach { table ->
                        key(pageRevision, table.id) {
                            TableContainer(
                                table = table,
                                previewGesture = lassoGesture.takeIf { table.id in selection?.tableIds.orEmpty() },
                                // Not while the overlay holds the selection — the lasso, or a
                                // finger pointing under a drawing tool. It covers the page then and
                                // takes every touch, so a table's gutter handles, move grip and
                                // scale handle would be drawn live and be unreachable; the overlay
                                // draws the rectangle it can actually move instead. Insert Space
                                // is here for the same reason. The ribbon still reads `selection`,
                                // so its Row and Column verbs are unaffected.
                                selected = selection?.holdsTable(table.id) == true &&
                                    !overlayHoldsSelection && !insertingSpace,
                                editorStyle = editorStyle,
                                defaults = defaults,
                                initialBlocksFor = initialBlocksFor,
                                held = heldAxis?.takeIf { it.tableId == table.id },
                                onHold = { axis ->
                                    heldAxis = axis
                                    // A hold is also a selection of its table: the handles are only
                                    // reachable while it is selected, but a tap on one must not
                                    // *lose* that selection either.
                                    tableBounds.firstOrNull { it.id == table.id }
                                        ?.let { selection = CanvasSelection.ofTable(it) }
                                },
                                onCellFocused = { cellId, view ->
                                    words.onFocused(cellId)
                                    focusedEditor = view
                                    focusedOutlineId = null
                                    focusedCellId = cellId
                                    // A caret is a different way of saying where you are, so it
                                    // takes over from a held row rather than sitting beside it.
                                    heldAxis = null
                                    lastFocusedEditor = view
                                    lastFocusedOutlineId = null
                                    // Putting a caret in a cell selects the table it belongs to —
                                    // It costs one tap where the double-tap rule asks for
                                    // two, and it is what raises the bar the Row and Column menus
                                    // live on.
                                    if (selection?.holdsTable(table.id) != true) {
                                        tableBounds.firstOrNull { it.id == table.id }
                                            ?.let { selection = CanvasSelection.ofTable(it) }
                                    }
                                },
                                onCellBlurred = { cellId ->
                                    if (focusedCellId == cellId) {
                                        focusedCellId = null
                                        focusedEditor = null
                                    }
                                },
                                onCellBlocksChanged = onBlocksChanged,
                                onSelectionChanged = editorSelectionChanged,
                                onMarkArmed = onMarkArmed,
                                onMove = { dx, dy -> onMoveTables(setOf(table.id), dx, dy) },
                                onResize = { scaleX, scaleY ->
                                    onResizeTables(setOf(table.id), table.x, table.y, scaleX, scaleY)
                                },
                                onColumnWidth = { column, width ->
                                    onSetTableColumnWidth(table.id, column, width)
                                },
                                onRowMinHeight = { row, height ->
                                    onSetTableRowMinHeight(table.id, row, height)
                                },
                                // An ink table has no caret to select it by.
                                onSelect = {
                                    tableBounds.firstOrNull { it.id == table.id }
                                        ?.let { selection = CanvasSelection.ofTable(it) }
                                },
                                // Every table is offered the request; the one that owns the cell
                                // takes it. A grid that does not have it cannot answer for it.
                                focusCell = pendingCellFocus,
                                onCellFocusHandled = { pendingCellFocus = null },
                                onMeasured = { heightPx -> heights[table.id] = heightPx },
                            )
                        }
                    }

                    // Last of the page's layers, as the ink is drawn over all of them.
                    InkDescriptions(
                        regions = inkRegions,
                        density = density.density,
                        modifier = Modifier.documentExtent(canvasSize),
                    )
                    if (spellingEnabled && !readMode) InkSpellingOverlay(
                        issues = spellingIssues, selected = spellingMenu, onSelect = { spellingMenu = it },
                        suggestions = spellingSuggestions, onShowGuide = { spellingGuide = it },
                        dismiss = { issue, all ->
                            if (spellingGuide?.word == issue.word) spellingGuide = null
                            onDismissSpelling(issue, all)
                        },
                        directTaps = brush == null && !erasing && !lassoing && shaping == null &&
                            !laserPointing && !insertingSpace && !equationArmed && !tableArmed && selection == null,
                        zoom = zoom, density = density.density, modifier = Modifier.documentExtent(canvasSize),
                    )
                }
            }

            // Above the page, and outside the zoom — see InkOverlay for why a front-buffered
            // surface cannot be scaled by a graphics layer. It is transparent to touch unless a
            // tool is armed, so with nothing in hand a tap still reaches the canvas beneath and
            // opens a text container.
            InkOverlay(
                strokes = strokes,
                drawStrokes = drawStrokes,
                shapes = shapes,
                images = images,
                tables = tableBounds,
                equations = equations,
                graphs = graphs,
                texts = textBounds,
                selection = selection,
                searchHighlight = inkSearchHighlight,
                onSelect = { selection = it },
                lassoGesture = lassoGesture,
                brush = brush,
                erasing = erasing,
                lassoing = lassoing,
                lassoSettings = lassoSettings,
                shaping = shaping,
                insertingSpace = insertingSpace,
                laserPointing = laserPointing,
                ruler = laidRuler,
                eraser = eraser,
                allowFinger = allowFinger,
                pageToView = {
                    // Read here rather than captured, so scrolling re-runs the draw and not the
                    // composition — the same reason PageRuling takes its window as a lambda.
                    inkPageToView(
                        zoom = zoom,
                        density = density.density,
                        scrollX = horizontal.value.toFloat(),
                        scrollY = vertical.value.toFloat(),
                    )
                },
                onStrokeFinished = onStrokeFinished,
                straightenOnHold = straightenOnHold,
                // Not selected on arrival, unlike an inserted shape: the pen is still on the glass
                // and the next thing it does is the next word, so a tooltip raised over the page
                // here would be chrome in the way of the hand that is still writing.
                onStraightenStroke = { start, end ->
                    onStraightenStroke(start.x, start.y, end.x, end.y)
                },
                straightLines = straightLines,
                onInsertShape = { start, end ->
                    // Selected on arrival: the handles are the point of a shape being an object, and
                    // the insert is the only thing that knows which id it just created.
                    shaping?.let { settings ->
                        onInsertShape(settings, start.x, start.y, end.x, end.y)?.let { id ->
                            selection = shapes.firstOrNull { it.id == id }
                                ?.let(CanvasSelection::ofShape)
                        }
                    }
                },
                onInsertSpace = onInsertSpace,
                onPartialErase = onPartialErase,
                onObjectErase = onObjectErase,
                onMoveSelection = onMoveSelection,
                onResizeSelection = onResizeSelection,
                onMoveShapes = onMoveShapes,
                onResizeShapes = { ids, anchor, scaleX, scaleY ->
                    onResizeShapes(ids, anchor.x, anchor.y, scaleX, scaleY)
                },
                onMoveShapeEnd = onMoveShapeEnd,
                onMoveShapeVertex = onMoveShapeVertex,
                onMoveTables = onMoveTables,
                onResizeTables = { ids, anchor, scaleX, scaleY ->
                    onResizeTables(ids, anchor.x, anchor.y, scaleX, scaleY)
                },
                onMoveEquations = onMoveEquations,
                onResizeEquations = { ids, anchor, scaleX, scaleY ->
                    onResizeEquations(ids, anchor.x, anchor.y, scaleX, scaleY)
                },
                onMoveImages = onMoveImages,
                onResizeImages = { ids, anchor, scaleX, scaleY ->
                    onResizeImages(ids, anchor.x, anchor.y, scaleX, scaleY)
                },
                onMoveTexts = onMoveTexts,
                onResizeTexts = { ids, anchor, sx, sy -> onResizeTexts(ids, anchor.x, anchor.y, sx, sy) },
                onMoveGraphs = onMoveGraphs,
                onResizeGraphs = { ids, anchor, scaleX, scaleY ->
                    onResizeGraphs(ids, anchor.x, anchor.y, scaleX, scaleY)
                },
                onDeleteSelection = onDeleteInkSelection,
                onRecolorSelection = onRecolorInkSelection,
                together = onTextEditsTogether,
                pan = remember(horizontal, vertical, scope, flingSpec) {
                    ScrollStatePan(horizontal, vertical, scope, flingSpec)
                },
                modifier = Modifier.fillMaxSize().recordSpellingBackdrop(guideBackdrop?.ink),
                hasClipboard = hasClipboard,
                onRequestPaste = requestPasteAt,
                // The free hand points while the other holds a drawing tool. Its tap does the two
                // things a tap does with nothing armed — picks up the object under it, and on bare
                // page puts down whatever was held — and not the third: it never opens a text
                // container. What it picked up it can then drag, which the overlay does itself.
                onFingerTap = tap@ { point ->
                    if (spellingEnabled && selection == null && !lassoing && !insertingSpace && shaping == null) {
                        spellingIssues.at(point, 5f / zoom)?.let {
                            dismissTextInput()
                            spellingMenu = it
                            return@tap
                        }
                    }
                    dismissTextInput()
                    selection = selectByFingerTap(
                        tables = tableBounds,
                        shapes = shapes,
                        equations = equations,
                        images = images,
                        graphs = graphs,
                        point = point,
                    )
                },
            )

            // Over the page and the ink overlay, and under the chrome that follows. Composed after
            // both, so it is hit first, and it does not share: hit testing stops here.
            if (readMode) ReadModeShield(horizontal, vertical, Modifier.fillMaxSize())

            slidersOf?.let { id -> graphs.firstOrNull { it.id == id } }?.let { graph ->
                GraphSlidersDialog(
                    parameters = graph.parameters,
                    onDismiss = { slidersOf = null },
                    onApply = { changed ->
                        onUpdateGraphs(setOf(graph.id)) { it.withParameters(changed) }
                        slidersOf = null
                    },
                )
            }

            insertionCurve?.let { curve ->
                CurveVertexInsertionOverlay(
                    curve = curve,
                    visible = vertexEdit?.shapeId == curve.id,
                    mode = vertexEdit?.mode ?: CurveVertexMode.Add,
                    pageToView = {
                        inkPageToView(zoom, density.density, horizontal.value.toFloat(), vertical.value.toFloat())
                    },
                    onInsert = { segmentId ->
                        vertexEdit = null
                        onAddShapeVertex(curve.id, segmentId)
                    },
                    onRemove = { segmentId, atEnd ->
                        vertexEdit = null
                        onRemoveShapeVertex(curve.id, segmentId, atEnd)
                    },
                    onDismiss = { vertexEdit = null },
                )
            }

            // One bar over whatever is selected, whatever kind it is. Raised here rather than
            // inside a layer because a selection can hold both kinds, and because the bar is chrome:
            // out here it keeps its own size at any zoom and is clamped against the *window*, where a
            // bar drawn inside the zoomed page grew with it and could be clamped off-screen.
            selection?.takeIf { !it.isEmpty }?.let { held ->
                ObjectTooltip(
                    swatch = held.swatch(strokes, shapes, tables, graphs),
                    selectionBoundsInView = {
                        lassoGesture.previewBoundsInView(held, inkPageToView(
                            zoom = zoom,
                            density = density.density,
                            scrollX = horizontal.value.toFloat(),
                            scrollY = vertical.value.toFloat(),
                        ))?.also { bounds ->
                            // What the bar has to clear is the *selection*, not the geometry inside
                            // it: an arm handle stands off the top or bottom edge, and a bar placed
                            // against the edge covers it. Page units scale into view units by the
                            // same zoom × density the matrix above applies.
                            val (above, below) = shapes
                                .singleOrNull { held.isShapeOnly && it.id in held.shapeIds }
                                ?.armChromeExtent()
                                ?: (0f to 0f)
                            val scale = zoom * density.density
                            bounds.top -= above * scale
                            bounds.bottom += below * scale
                        }
                    },
                    viewportSize = with(density) {
                        IntSize(window.width.roundToPx(), window.height.roundToPx())
                    },
                    onDelete = { deleteHeld(held) },
                    onCopy = {
                        onCopySelection(held)
                        lassoGesture.clear()
                    },
                    onRecolor = { color ->
                        if (held.inkIds.isNotEmpty()) onRecolorInkSelection(held.inkIds, color)
                        if (held.shapeIds.isNotEmpty()) onRecolorShapes(held.shapeIds, color)
                        if (held.tableIds.isNotEmpty()) onRecolorTables(held.tableIds, color)
                        if (held.equationIds.isNotEmpty()) {
                            onRecolorEquations(held.equationIds, color)
                        }
                        if (held.graphIds.isNotEmpty()) onRecolorGraphs(held.graphIds, color)
                    },
                    // Absent over anything holding ink: a stroke is not an outline and has no lock
                    // to set, and a bar over a mixed loop must not offer an action half of what it
                    // holds would ignore. `isLocked` is all-or-nothing by the lasso's own rule, so
                    // there is no third state for the button to be in.
                    locked = if (held.inkIds.isEmpty() && held.textIds.isEmpty()) held.isLocked else null,
                    onToggleLock = { onSetSelectionLocked(held, !held.isLocked) },
                    palette = palette(),
                    onAddColor = onAddPaletteColor,
                    // The kind-specific half. Only a selection of one kind has one: over a mixed
                    // loop there is nothing both halves agree on, so the bar shows its base alone.
                    extras = {
                        // Ink, and the lines and arrows drawn among it: a fraction bar laid down
                        // with the Line tool is part of the formula — `isInkAndLines`.
                        if (held.isInkAndLines(shapes)) {
                            RecognitionAction(
                                formulaAvailable = formulaRecognitionAvailable,
                                enabled = !recognitionRunning,
                                onFormula = { onRecognizeFormula(held) },
                            )
                        }
                        if (held.canGroup) {
                            GroupAction(
                                isOneGroup = held.groupId != null,
                                onGroup = { onToggleSelectionGroup(held) },
                                onUngroup = { onToggleSelectionGroup(held) },
                            )
                        }
                        if (held.isShapeOnly) {
                            val selectedShapes = shapes.filter { it.id in held.shapeIds }
                            selectedShapes.singleOrNull()
                                ?.takeIf { it.kind == com.vivenotes.model.ink.ShapeKind.Curve && it.lockGroup == null }
                                ?.let { curve ->
                                    val add = CurveVertexEdit(curve.id, CurveVertexMode.Add)
                                    AddVertexAction(adding = vertexEdit == add) {
                                        vertexEdit = if (vertexEdit == add) null else add
                                    }
                                    if (curve.segments.size > 1) {
                                        val remove = CurveVertexEdit(curve.id, CurveVertexMode.Remove)
                                        RemoveVertexAction(removing = vertexEdit == remove) {
                                            vertexEdit = if (vertexEdit == remove) null else remove
                                        }
                                    }
                                }
                            val widths = selectedShapes.map { it.borderWidth.roundToInt() }
                            ThicknessAction(
                                width = widths.distinct().singleOrNull()
                                    ?: ShapeSettings.MIN_BORDER_WIDTH,
                                onChange = { onSetShapeBorderWidth(held.shapeIds, it.toFloat()) },
                            )
                            LineTypeAction(
                                // A mixed selection has no one answer, so it shows the default rather
                                // than one member's — picking any type then sets all of them.
                                current = selectedShapes.map { it.lineType }.distinct().singleOrNull()
                                    ?: LineType.Solid,
                                onChange = { onSetShapeLineType(held.shapeIds, it) },
                            )
                            // Absent for a line, an arrow or an L: an open figure has no inside, and
                            // the rule for the whole bar is that an action a kind cannot perform is
                            // missing for it rather than shown and dead.
                            if (selectedShapes.any { it.canFill }) {
                                FillAction(
                                    fill = selectedShapes.map { it.fillArgb }.distinct().singleOrNull(),
                                    paintBucket = true,
                                    palette = palette(),
                                    onAddColor = onAddPaletteColor,
                                    onChange = { onSetShapeFill(held.shapeIds, it) },
                                )
                            }
                        }
                        // The equation's half: one action, because there is exactly one thing about
                        // a placed formula that the handles and the base bar cannot already do —
                        // change what it says. Colour, delete, copy and the four corners are all
                        // Prime Object's, which is the point of it being one.
                        if (held.isEquationOnly) {
                            val selectedEquations = equations.filter { it.id in held.equationIds }
                            EquationEditAction(
                                // A mixed selection has no one formula to open, so the action edits
                                // only when every held equation says the same thing.
                                latex = selectedEquations.map { it.latex }.distinct().singleOrNull(),
                                onEdit = { onEditEquation(held.equationIds, it) },
                            )
                            // One formula, one graph — and one formula in the pane: several held
                            // equations have neither a single curve nor a single source to show.
                            selectedEquations.singleOrNull()?.let { equation ->
                                onOpenEquationInMath?.let { open -> EquationMathAction(onOpen = { open(equation) }) }
                                val graphable by produceState(
                                    initialValue = graphableFormulas.known(equation.latex) ?: false,
                                    equation.latex,
                                    graphableFormulas,
                                ) {
                                    value = graphableFormulas.check(equation.latex)
                                }
                                if (graphable) EquationGraphAction(onGraph = { onGraphEquation(equation) })
                            }
                        }
                        // The graph's half: mutate, and the menu of how it is drawn.
                        if (held.isGraphOnly) {
                            GraphActions(
                                graphs = graphs.filter { it.id in held.graphIds },
                                actions = GraphToolkitActions(
                                    update = { change -> onUpdateGraphs(held.graphIds, change) },
                                    zoom = { factor -> onZoomGraphs(held.graphIds, factor) },
                                    fit = { onFitGraphs(held.graphIds) },
                                    reset = { onResetGraphs(held.graphIds) },
                                    editSliders = { slidersOf = held.graphIds.singleOrNull() },
                                ),
                            )
                        }
                        // A picture's half: a colour behind it, which shows wherever it is
                        // transparent. The shape's fill control, worded for what it does here.
                        if (held.isImageOnly) {
                            FillAction(
                                fill = images.filter { it.id in held.imageIds }
                                    .map { it.backgroundArgb }.distinct().singleOrNull(),
                                words = FillWords.Background,
                                glyph = MaterialSymbols.BackgroundReplace,
                                noneGlyph = MaterialSymbols.BackgroundNone,
                                palette = palette(),
                                onAddColor = onAddPaletteColor,
                                onChange = { onSetImageBackground(held.imageIds, it) },
                            )
                        }
                        // The Table Class's half. The row and column
                        // actions need *one* table to act on and a place in it, so they appear for a
                        // single held table; the rules and the fill apply to any number.
                        if (held.isTableOnly) {
                            val selectedTables = tables.filter { it.id in held.tableIds }
                            ThicknessAction(
                                width = selectedTables.map { it.borderWidth.roundToInt() }
                                    .distinct().singleOrNull() ?: TableSettings.MIN_BORDER_WIDTH,
                                range = TableSettings.MIN_BORDER_WIDTH..TableSettings.MAX_BORDER_WIDTH,
                                onChange = { onSetTableBorderWidth(held.tableIds, it.toFloat()) },
                            )
                            FillAction(
                                fill = selectedTables.map { it.fillArgb }.distinct().singleOrNull(),
                                palette = palette(),
                                onAddColor = onAddPaletteColor,
                                onChange = { onSetTableFill(held.tableIds, it) },
                            )
                            selectedTables.singleOrNull()?.let { table ->
                                // Where the caret is, or the edges of the table when there is none:
                                // "below" then means the bottom and "right" the far edge, so the
                                // verbs always mean something.
                                val at = focusedCellId?.let(table::locate)
                                val axis = heldAxis?.takeIf { it.tableId == table.id }
                                val row = (axis as? TableAxis.Row)?.index ?: at?.first
                                val column = (axis as? TableAxis.Column)?.index ?: at?.second

                                val insertRowBelow =
                                    { onInsertTableRow(table.id, (row ?: table.rowCount - 1) + 1) }
                                val deleteRow = {
                                    onDeleteTableRow(table.id, row ?: table.rowCount - 1)
                                    heldAxis = null
                                }
                                val insertColumnRight = {
                                    onInsertTableColumn(table.id, (column ?: table.columnCount - 1) + 1)
                                }
                                val deleteColumn = {
                                    onDeleteTableColumn(table.id, column ?: table.columnCount - 1)
                                    heldAxis = null
                                }

                                // The bar follows what is held. With a row or a column held there is
                                // one thing the verbs are about, so they stop needing a menu and
                                // become the Material Symbols that draw them. With nothing held
                                // there are two axes and only a caret to go on, which is what the
                                // menus are for.
                                when (axis) {
                                    is TableAxis.Row -> HeldRowActions(
                                        canDelete = table.canRemoveRow,
                                        onInsertBelow = insertRowBelow,
                                        onDelete = deleteRow,
                                    )
                                    is TableAxis.Column -> HeldColumnActions(
                                        canDelete = table.canRemoveColumn,
                                        onInsertRight = insertColumnRight,
                                        onDelete = deleteColumn,
                                    )
                                    null -> {
                                        TableRowAction(
                                            canDelete = table.canRemoveRow,
                                            onInsertBelow = insertRowBelow,
                                            onDelete = deleteRow,
                                        )
                                        TableColumnAction(
                                            canDelete = table.canRemoveColumn,
                                            onInsertRight = insertColumnRight,
                                            onDelete = deleteColumn,
                                        )
                                    }
                                }
                            }
                        }
                    },
                )
            }

            // The TextBox toolkit. It hangs off the focused container rather than off a selection,
            // because a text box declines the object-selection model: there is exactly one container
            // a bar could be about, and it is the one you are in.
            //
            // Suppressed while a canvas selection is up, so a shape's bar and a text box's bar are
            // never on screen together arguing about which object "copy" means.
            outlines
                .firstOrNull {
                    // The map only hears about text as it is *typed*; a container loaded with
                    // writing already in it never fires that callback, so the document is the
                    // fallback and the map is the live override. `OutlineContainer` seeds its own
                    // chrome from exactly the same pair.
                    it.id == focusedOutlineId &&
                        (nonEmpty[it.id] ?: initialBlocksFor(it.id).any { block -> block.text.isNotBlank() })
                }
                ?.takeIf { selection?.isEmpty != false }
                ?.let { box ->
                    ObjectTooltip(
                        // Absent, per the diagram: a text box's colour is a mark on a run, and the
                        // Home tab already owns it.
                        swatch = null,
                        selectionBoundsInView = {
                            // Page units into view pixels, the same conversion the canvas selection
                            // uses. The height is the measured one — the model stores a floor, and a
                            // bar placed against that would sit inside a container of any real size.
                            val heightPx = heights[box.id] ?: 0
                            val rect = RectF(
                                box.x,
                                box.y,
                                box.x + box.width,
                                box.y + with(density) { heightPx.toDp().value },
                            )
                            inkPageToView(
                                zoom = zoom,
                                density = density.density,
                                scrollX = horizontal.value.toFloat(),
                                scrollY = vertical.value.toFloat(),
                            ).mapRect(rect)
                            rect
                        },
                        viewportSize = with(density) {
                            IntSize(window.width.roundToPx(), window.height.roundToPx())
                        },
                        onDelete = { onDeleteOutlines(setOf(box.id)) },
                        onCopy = { onCopyOutline(box.id) },
                        // Unreachable with no swatch, and passed rather than defaulted so that
                        // deleting the colour button never silently deletes a behaviour with it.
                        onRecolor = {},
                        // A text container declines the object-selection model whole and keeps
                        // its own grip and edges, so there is nothing here for a lock to hold still.
                        locked = null,
                        onToggleLock = {},
                        extras = { SelectAllAction { onCommand(FormatCommand.SelectAll) } },
                    )
                }

            shownGuide?.let { guide ->
                SpellingGuideBubble(guide, pageToView = {
                    inkPageToView(zoom, density.density, horizontal.value.toFloat(), vertical.value.toFloat())
                }, backdrop = guideBackdrop, onDismiss = { spellingGuide = null })
            }

            pastesLoadingAt.forEach { point ->
                key(point) {
                    PasteProgress(
                        point = point,
                        zoom = zoom,
                        scrollX = horizontal.value.toFloat(),
                        scrollY = vertical.value.toFloat(),
                    )
                }
            }

            pastePopupAt?.takeIf { hasClipboard }?.let { point ->
                ObjectPastePopup(
                    point = point,
                    zoom = zoom,
                    scrollX = horizontal.value.toFloat(),
                    scrollY = vertical.value.toFloat(),
                    onDismiss = { pastePopupAt = null },
                    onPaste = {
                        onPaste(point)
                        pastePopupAt = null
                    },
                )
            }
        }
    }
}

/**
 * The colour the tooltip's swatch shows: the selection's own, when it has exactly one.
 *
 * White otherwise, because a bar over a red stroke and a blue shape cannot claim either. Reads both
 * kinds through their own accessor — a stroke's colour lives on its brush, a shape's on its border —
 * which is the whole of what "the same bar over every kind" costs.
 */
private fun CanvasSelection.swatch(
    strokes: List<PageStroke>,
    shapes: List<Outline.Shape>,
    tables: List<Outline.Table>,
    graphs: List<Outline.Graph>,
): Color? {
    // A photograph has no colour of its own to change, which is why the swatch is nullable at all.
    // Absent rather than disabled: a button that opens a palette which then changes nothing is worse
    // than no button. Only when the selection is nothing but pictures; mixed with ink or a shape
    // there is still something for a colour to mean.
    if (isImageOnly || textIds.isNotEmpty() && memberCount == textIds.size) return null
    val inkColors = strokes.filter { it.id in inkIds }.map { it.stroke.brush.colorIntArgb }
    val shapeColors = shapes.filter { it.id in shapeIds }.map(Outline.Shape::borderArgb)
    val tableColors = tables.filter { it.id in tableIds }.map(Outline.Table::borderArgb)
    val graphColors = graphs.filter { it.id in graphIds }.map { it.colorArgb ?: GraphPainter.DEFAULT_CURVE_ARGB }
    return (inkColors + shapeColors + tableColors + graphColors).distinct().singleOrNull()?.let(::Color)
        ?: Color.White
}

/**
 * The window onto the page: it pans in both directions and scales.
 *
 * Both axes scroll because a page has a size of its own — a sheet, or whatever the containers
 * occupy — and at any zoom above what fits, the rest of it still has to be reachable.
 */
@Composable
private fun PageViewport(
    zoom: Float,
    horizontal: ScrollState,
    vertical: ScrollState,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(vertical),
    ) {
        Box(Modifier.horizontalScroll(horizontal)) {
            Zoomed(zoom, content)
        }
    }
}

/**
 * The writable page: its colour, its ruling, and the marks describing the sheet.
 *
 * Drawn behind the content rather than as a background on the same box, because a page bound by a
 * sheet is a rectangle of a fixed size sitting on a larger canvas — the ruling stops at the paper's
 * edge and the area beyond has to read as "off the page".
 *
 * A page the content has outgrown is the other case: every part of it is writable, so it is ruled
 * to its own edge and the sheet is reduced to a dashed outline saying where it would have ended.
 * [PageTags.SURFACE] is therefore the writable area, which is the sheet exactly when [bound].
 */
@Composable
private fun PageSurface(
    sheet: DpSize?,
    bound: Boolean,
    canvasExtent: DpSize,
    colors: CanvasColors,
    ruleLines: RuleLines,
    margins: PrintMargins?,
    window: () -> Rect,
) {
    Box(
        Modifier
            .background(colors.background)
            .then(if (bound && sheet != null) Modifier.border(1.dp, colors.ruleLine) else Modifier)
            .testTag(PageTags.SURFACE)
            .then(
                if (bound && sheet != null) Modifier.size(sheet)
                else Modifier.documentExtent(canvasExtent),
            ),
    ) {
        if (ruleLines != RuleLines.None) {
            PageRuling(
                color = colors.ruleLine,
                rules = ruleLines,
                window = window,
                extent = if (bound) sheet else canvasExtent,
            )
        }
    }

    if (sheet != null) {
        // Anchored to the page's corner rather than drawn inside the surface, so they still describe
        // the sheet on a page whose writable area has grown past it.
        Box(Modifier.size(sheet)) {
            if (!bound) SheetEdgeGuide(colors.secondaryText)
            // Nothing prints yet, so the guides are the only thing that makes a margin setting
            // observable. They are drawn only while the pane that edits them is open.
            if (margins != null) MarginGuides(margins, colors.secondaryText)
        }
    }
}

/**
 * Where the chosen sheet ends, on a page whose content has spilled past it.
 *
 * One rectangle, not a run of page breaks: it says "this is where A4 stops", which is the question
 * choosing a size asks. Nothing is clipped and the content past it is as writable as the rest.
 */
@Composable
private fun SheetEdgeGuide(color: Color) {
    Box(
        Modifier
            .fillMaxSize()
            .testTag(PageTags.SHEET_GUIDE)
            .drawBehind {
                drawRect(
                    color = color,
                    style = Stroke(
                        width = 2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 9f)),
                    ),
                )
            },
    )
}

/** Dashed rules where the printable area would begin. */
@Composable
private fun MarginGuides(margins: PrintMargins, color: Color) {
    Canvas(Modifier.fillMaxSize()) {
        // The page is laid out at a known dp-per-inch, so a margin in inches is a distance on it.
        fun inches(value: Float) = (value * PageStyle.DP_PER_INCH).dp.toPx()

        val inset = Rect(
            left = inches(margins.leftInches),
            top = inches(margins.topInches),
            right = size.width - inches(margins.rightInches),
            bottom = size.height - inches(margins.bottomInches),
        )
        // Margins wider than the sheet leave no printable area; there is nothing to draw, and the
        // field is already flagged as out of range.
        if (inset.width <= 0f || inset.height <= 0f) return@Canvas

        drawRect(
            color = color.copy(alpha = 0.7f),
            topLeft = inset.topLeft,
            size = inset.size,
            style = Stroke(width = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))),
        )
    }
}

/**
 * Scales the page.
 *
 * `graphicsLayer` on its own would scale what is drawn but not the space it takes up, so a zoomed
 * page would be clipped to its old bounds and the rest could never be scrolled to. Measuring the
 * content unbounded and reporting its *scaled* size instead makes zoom a layout fact, which is what
 * the surrounding scroll containers need to see. The content keeps its own coordinate system, so
 * taps and drags inside it need no conversion.
 */
@Composable
private fun Zoomed(zoom: Float, content: @Composable () -> Unit) {
    Layout(content = content) { measurables, _ ->
        val placeable = measurables.first().measure(Constraints())
        layout((placeable.width * zoom).roundToInt(), (placeable.height * zoom).roundToInt()) {
            placeable.placeWithLayer(0, 0) {
                scaleX = zoom
                scaleY = zoom
                transformOrigin = TransformOrigin(0f, 0f)
            }
        }
    }
}

/** Test tags for the page itself, whose geometry the View tab changes. */
internal object PageTags {
    /** The writable area — the sheet exactly when the content still fits inside one. */
    const val SURFACE = "page-surface"

    /** The dashed outline of a sheet the content has outgrown; absent while it still fits. */
    const val SHEET_GUIDE = "sheet-edge-guide"

    /** Everything that can be scrolled to, which on an unbounded page grows as you scroll. */
    const val CANVAS = "page-canvas"
    const val PASTE_MENU = "ink-paste-menu"
    const val PASTE = "ink-paste"
    const val PASTE_PROGRESS = "paste-progress"

    /** Read mode's cover over the page; present only while read mode is on. */
    const val READ_MODE_SHIELD = "read-mode-shield"
}

/**
 * Read mode's cover: one empty layer over the whole page that scrolls it and does nothing else.
 *
 * A cover rather than a flag handed to each layer, because there is no single place a touch is
 * decided on this page. Pictures, formulas, shapes and tables each claim their own presses, a text
 * box is a real `EditText` that takes its DOWN before any Compose handler runs, and the ink overlay
 * owns the whole viewport while a tool is armed. Compose stops hit testing at the topmost sibling
 * that does not share, so none of them is asked.
 *
 * Its scrolling drives the same states the page's own `verticalScroll` and `horizontalScroll` do,
 * with their direction rule, so a drag, a fling and a mouse wheel move the page as they would
 * without it. Two fingers still zoom: the pinch is on an ancestor of this and of the page, and it
 * claims its gesture on the Initial pass before anything here sees it.
 */
@Composable
private fun ReadModeShield(horizontal: ScrollState, vertical: ScrollState, modifier: Modifier) {
    val layoutDirection = LocalLayoutDirection.current
    Box(
        modifier
            .testTag(PageTags.READ_MODE_SHIELD)
            .scrollable(
                state = vertical,
                orientation = Orientation.Vertical,
                reverseDirection = ScrollableDefaults.reverseDirection(
                    layoutDirection, Orientation.Vertical, reverseScrolling = false,
                ),
            )
            .scrollable(
                state = horizontal,
                orientation = Orientation.Horizontal,
                reverseDirection = ScrollableDefaults.reverseDirection(
                    layoutDirection, Orientation.Horizontal, reverseScrolling = false,
                ),
            ),
    )
}

/** A touch-only double tap; mouse and stylus clicks retain the canvas's normal single-tap action. */
private suspend fun PointerInputScope.detectCanvasTapGestures(
    onTap: (Offset) -> Unit,
    onFingerDoubleTap: (Offset) -> Unit,
) {
    awaitEachGesture {
        val firstDown = awaitFirstDown()
        firstDown.consume()
        val firstUp = waitForUpOrCancellation()
        if (firstUp == null) return@awaitEachGesture
        firstUp.consume()
        if (firstDown.type != PointerType.Touch) {
            onTap(firstUp.position)
            return@awaitEachGesture
        }

        val secondDown = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
            val earliest = firstUp.uptimeMillis + viewConfiguration.doubleTapMinTimeMillis
            var candidate = awaitFirstDown()
            while (candidate.uptimeMillis < earliest) candidate = awaitFirstDown()
            candidate
        }
        if (secondDown == null || secondDown.type != PointerType.Touch) {
            onTap(firstUp.position)
            return@awaitEachGesture
        }
        secondDown.consume()
        val secondUp = waitForUpOrCancellation()
        if (secondUp == null) {
            onTap(firstUp.position)
            return@awaitEachGesture
        }
        secondUp.consume()
        onFingerDoubleTap(secondUp.position)
    }
}

/**
 * The Paste menu, anchored to the point that was double-tapped.
 *
 * [point] is in page units and this composable is not inside the zoomed viewport, so it has to be
 * transformed the way [ObjectTooltip]'s bounds are — through [inkPageToView], which applies the
 * zoom, the density and both scroll offsets. Offsetting by the raw page value treats page dp as
 * view dp: correct only at 100% zoom with the page scrolled to its origin.
 */
@Composable
private fun BoxScope.ObjectPastePopup(
    point: InkPoint,
    zoom: Float,
    scrollX: Float,
    scrollY: Float,
    onDismiss: () -> Unit,
    onPaste: () -> Unit,
) {
    val density = LocalDensity.current
    val anchor = remember(point, zoom, scrollX, scrollY, density.density) {
        val mapped = floatArrayOf(point.x, point.y)
        inkPageToView(
            zoom = zoom,
            density = density.density,
            scrollX = scrollX,
            scrollY = scrollY,
        ).mapPoints(mapped)
        IntOffset(mapped[0].roundToInt(), mapped[1].roundToInt())
    }
    Box(
        Modifier
            .offset { anchor }
            .size(1.dp),
    ) {
        DropdownMenu(
            expanded = true,
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag(PageTags.PASTE_MENU),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.editor_paste)) },
                leadingIcon = { Icon(MaterialSymbols.ContentPaste, contentDescription = null) },
                onClick = onPaste,
                modifier = Modifier.testTag(PageTags.PASTE),
            )
        }
    }
}

/**
 * The wait for a paste from another app, where its top-left will be: a picture downloading, a long
 * page being read. Placed through [inkPageToView] as [ObjectPastePopup] is, and drawn at its own
 * size whatever the zoom, since it is not part of the page.
 *
 * It appears only once the wait has lasted a moment, so a paste of a few words does not flash one.
 * Contained, as the formula panel's wait for its model is: it sits on the page's own colours, which
 * an uncontained indicator could vanish into.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BoxScope.PasteProgress(point: InkPoint, zoom: Float, scrollX: Float, scrollY: Float) {
    val density = LocalDensity.current
    val anchor = remember(point, zoom, scrollX, scrollY, density.density) {
        val mapped = floatArrayOf(point.x, point.y)
        inkPageToView(zoom = zoom, density = density.density, scrollX = scrollX, scrollY = scrollY).mapPoints(mapped)
        IntOffset(mapped[0].roundToInt(), mapped[1].roundToInt())
    }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(PASTE_PROGRESS_DELAY_MS)
        shown = true
    }
    val description = stringResource(R.string.editor_pasting)
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
        modifier = Modifier.offset { anchor },
    ) {
        ContainedLoadingIndicator(
            modifier = Modifier
                .testTag(PageTags.PASTE_PROGRESS)
                .semantics {
                    contentDescription = description
                    liveRegion = LiveRegionMode.Polite
                },
        )
    }
}

/** How long a paste from another app runs before [PasteProgress] says so. */
private const val PASTE_PROGRESS_DELAY_MS = 150L

/** Test tags for the container's drag targets. */
internal object OutlineTags {
    /** The container's own box, whose top-left *is* the outline's stored coordinate. */
    const val CONTAINER = "outline-container"
    const val MOVE = "outline-move-handle"
    const val RESIZE_WIDTH = "outline-width-handle"
    const val RESIZE_HEIGHT = "outline-height-handle"
    const val EDITOR = "outline-editor"
}

/**
 * Selects [range] in this editor, clamped to the text it is actually holding.
 *
 * The offsets come from the document and are applied to a View that may still be a frame behind it
 * — a table cell mid-rebuild, a container whose blocks have not been set. Clamping keeps that a
 * caret in the wrong place for one frame rather than an exception.
 */
internal fun OutlineEditText.select(range: TextRange) {
    val length = text?.length ?: 0
    val start = range.start.coerceIn(0, length)
    val end = range.end.coerceIn(start, length)
    setSelection(start, end)
}

@Composable
internal fun OutlineContainer(
    box: OutlineBox,
    previewGesture: LassoGesture? = null,
    onSelectGroup: () -> Unit = {},
    initialBlocks: List<Block>,
    editorStyle: EditorStyle,
    /** Defaulted so the container can be exercised in isolation without a preferences store. */
    defaults: EditorDefaults = EditorDefaults(),
    focused: Boolean,
    requestFocus: Boolean,
    /**
     * What to select once focus arrives, in editor offsets.
     *
     * Null for every other way a container gets focus, which leaves the caret where the editor puts
     * it. Clamped to the text actually present: the offsets were computed from the document, and a
     * container whose editor has not yet been given that document would otherwise throw.
     */
    selectRange: TextRange? = null,
    onFocusHandled: () -> Unit,
    onFocused: (OutlineEditText) -> Unit,
    onBlurred: () -> Unit,
    onBlocksChanged: (List<Block>) -> Unit,
    onSelectionChanged: (SelectionState) -> Unit,
    onMarkArmed: (Mark) -> Unit = {},
    onMove: (Float, Float) -> Unit,
    onResize: (Float) -> Unit,
    onSetMinHeight: (Float) -> Unit,
    onMeasured: (Int) -> Unit,
) {
    val canvas = LocalCanvasColors.current
    val density = LocalDensity.current
    val outline = MaterialTheme.colorScheme.primary

    // Drag callbacks live for the lifetime of the pointerInput, so they must read current
    // geometry rather than the values captured when the gesture started.
    val current by rememberUpdatedState(box)
    var view by remember { mutableStateOf<OutlineEditText?>(null) }
    var hasContent by remember { mutableStateOf(initialBlocks.any { it.text.isNotBlank() }) }
    /** Height of the text area alone, used as the baseline the first time it is dragged. */
    var textHeightDp by remember { mutableStateOf(0f) }

    // An empty container is just a caret position, so it shows no chrome at all. Otherwise
    // tapping around the page would litter it with empty rectangles.
    val showChrome = (focused || box.groupId != null) && hasContent

    LaunchedEffect(requestFocus, view) {
        if (requestFocus && view != null) {
            view?.requestFocus()
            selectRange?.let { range -> view?.select(range) }
            onFocusHandled()
        }
    }

    Box(
        modifier = Modifier
            .offset(x = box.x.dp, y = box.y.dp)
            .graphicsLayer {
                val gesture = previewGesture
                val revision = gesture?.renderRevision ?: 0
                if (revision >= 0 && gesture != null) {
                    val moved = gesture.previewOffset()
                    val scale = gesture.previewScale()
                    val anchor = gesture.previewAnchor()
                    translationX = (moved.x + (box.x - anchor.x) * (scale.x - 1f)) * density.density
                    translationY = (moved.y + (box.y - anchor.y) * (scale.y - 1f)) * density.density
                    scaleX = scale.x
                    scaleY = scale.y
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                }
            }
            .width(box.width.dp + RESIZE_HANDLE_WIDTH)
            .onSizeChanged { onMeasured(it.height) }
            .testTag(OutlineTags.CONTAINER),
    ) {
        Column(Modifier.width(box.width.dp)) {
            // Reserved strip for the move grip. It cannot be floated above the container with a
            // negative offset: a container at the top of the page would put its grip off-canvas
            // where it can never be grabbed.
            Spacer(Modifier.height(GRIP_HEIGHT))

            Box(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged {
                        textHeightDp = with(density) { it.height.toDp().value }
                    },
            ) {
                NoteEditor(
                    initialBlocks = initialBlocks,
                    editorStyle = editorStyle,
                    defaults = defaults,
                    minHeightPx = with(density) { box.minHeight.dp.roundToPx() },
                    onFocused = onFocused,
                    onBlurred = onBlurred,
                    onBlocksChanged = { blocks ->
                        hasContent = blocks.any { it.text.isNotBlank() }
                        onBlocksChanged(blocks)
                    },
                    onSelectionChanged = onSelectionChanged,
                    onMarkArmed = onMarkArmed,
                    onViewCreated = { view = it },
                    historyId = box.id,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(OutlineTags.EDITOR)
                        // Transparent rather than absent so showing the border never shifts text.
                        .border(
                            width = 1.dp,
                            color = if (showChrome) outline.copy(alpha = 0.55f) else Color.Transparent,
                        )
                        .padding(TEXT_BOX_PADDING),
                )
            }

            // Reserved strip for the bottom resize handle, mirroring the spare width kept on the
            // right. The handle cannot simply be overlaid on the editor: that is a real Android
            // View and it consumes the touch, so the drag gesture would never fire. Always
            // present, so focusing a container does not shift it.
            Spacer(Modifier.height(RESIZE_HANDLE_WIDTH))
        }

        if (showChrome) {
            // All three handles are overlays inside a matchParentSize box rather than children of
            // the Column.
            //
            // matchParentSize, not fillMaxHeight: the container's height comes from its children
            // and the canvas's height comes from the container, so a child that sizes itself from
            // the incoming height constraint feeds back into the canvas and grows every frame.
            // matchParentSize measures against the parent without contributing to it. Overlaying
            // also means chrome appearing on focus never reflows the text.
            Box(modifier = Modifier.matchParentSize()) {

                // Move: a grip bar floated above the container's top edge.
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .width(box.width.dp)
                        .height(GRIP_HEIGHT)
                        .testTag(OutlineTags.MOVE)
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(outline.copy(alpha = 0.24f))
                        .then(if (box.groupId != null) Modifier.clickable(onClick = onSelectGroup) else Modifier)
                        .pointerInput(box.id) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val dx = with(density) { dragAmount.x.toDp().value }
                                val dy = with(density) { dragAmount.y.toDp().value }
                                onMove(current.x + dx, current.y + dy)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .width(32.dp)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(outline.copy(alpha = 0.85f)),
                    )
                }

                // Width: right edge.
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .width(RESIZE_HANDLE_WIDTH)
                        .fillMaxHeight()
                        .testTag(OutlineTags.RESIZE_WIDTH)
                        .pointerInput(box.id) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val dx = with(density) { dragAmount.x.toDp().value }
                                onResize(current.width + dx)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .width(4.dp)
                            .height(34.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(outline.copy(alpha = 0.85f)),
                    )
                }

                // Height: bottom edge. Sets a floor rather than a fixed height, so dragging it
                // shorter than the text can never clip what the user wrote.
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .width(box.width.dp)
                        .height(RESIZE_HANDLE_WIDTH)
                        .testTag(OutlineTags.RESIZE_HEIGHT)
                        .pointerInput(box.id) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val dy = with(density) { dragAmount.y.toDp().value }
                                // Start from the height the text actually occupies, so the first
                                // drag frame continues from where the box is rather than from 0.
                                val base = if (current.minHeight > 0f) current.minHeight else textHeightDp
                                onSetMinHeight(base + dy)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .width(34.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(outline.copy(alpha = 0.85f)),
                    )
                }
            }
        }
    }
}

@Composable
private fun PageHeader(
    title: String,
    createdAt: Long,
    onTitleChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val canvas = LocalCanvasColors.current
    Column(modifier) {
        BasicTextField(
            value = title,
            onValueChange = onTitleChange,
            textStyle = TextStyle(
                color = canvas.text,
                fontSize = 26.sp,
                fontWeight = FontWeight.Normal,
            ),
            cursorBrush = SolidColor(canvas.text),
            singleLine = true,
            decorationBox = { inner ->
                Box {
                    if (title.isEmpty()) {
                        Text(
                            text = stringResource(R.string.editor_untitled_page),
                            style = LocalTextStyle.current.copy(
                                color = canvas.secondaryText,
                                fontSize = 26.sp,
                            ),
                        )
                    }
                    inner()
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 900.dp),
        )

        Spacer(Modifier.height(2.dp))
        Box(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .height(1.dp)
                .background(canvas.ruleLine),
        )
        Spacer(Modifier.height(6.dp))

        Text(
            text = formatCreated(createdAt),
            style = MaterialTheme.typography.bodySmall,
            color = canvas.secondaryText,
        )
    }
}

/**
 * The ruled, squared, or dotted page background from the View menu.
 *
 * Spacing comes from the document, so a page ruled on a tablet is ruled identically on a phone —
 * the lines are part of the page, not of the window it is being read in.
 *
 * Only the lines the window can show are drawn. Ruling the whole page instead cost one line per
 * step of its *height*, which on a page that extends as you scroll has no upper bound; this is
 * bounded by the screen instead, whatever the page has grown to. [window] is called inside the draw
 * scope on purpose — that is what keeps the scroll position off the composition path, so scrolling
 * re-runs this lambda and nothing above it.
 */
@Composable
private fun PageRuling(
    color: Color,
    rules: RuleLines,
    window: () -> Rect,
    extent: DpSize?,
) {
    DocumentCanvas(extent) {
        val stepPx = rules.spacingDp.dp.toPx()
        if (stepPx <= 0f) return@DocumentCanvas
        val visible = window().intersect(Rect(Offset.Zero, size))
        if (visible.isEmpty) return@DocumentCanvas

        if (rules.hexagonal) {
            val side = stepPx
            val hexWidth = side * HEXAGON_WIDTH_RATIO
            val rowStep = side * 1.5f
            val firstCenterY = side
            val firstRow = floor(
                (visible.top - firstCenterY - side) / rowStep,
            ).toInt().coerceAtLeast(0)
            val lastRow = ceil(
                (visible.bottom - firstCenterY + side) / rowStep,
            ).toInt()
            val hexagons = Path()

            for (row in firstRow..lastRow) {
                val centerY = firstCenterY + row * rowStep
                // Shifting odd rows left rather than right lets their partial first cell rule the
                // page edge instead of leaving a half-hex blank strip down the side.
                val rowOffset = if (row % 2 == 0) 0f else -hexWidth / 2f
                val firstCenterX = hexWidth / 2f + rowOffset
                val firstColumn = floor(
                    (visible.left - firstCenterX - hexWidth / 2f) / hexWidth,
                ).toInt().coerceAtLeast(0)
                val lastColumn = ceil(
                    (visible.right - firstCenterX + hexWidth / 2f) / hexWidth,
                ).toInt()

                for (column in firstColumn..lastColumn) {
                    val centerX = firstCenterX + column * hexWidth
                    // Pointy-top: the 12/6-o'clock vertices and vertical side pair are the 30°
                    // rotation the chemistry-paper reference uses. The old order began at the
                    // right point and therefore produced flat tops.
                    hexagons.moveTo(centerX, centerY - side)
                    hexagons.lineTo(centerX + hexWidth / 2f, centerY - side / 2f)
                    hexagons.lineTo(centerX + hexWidth / 2f, centerY + side / 2f)
                    hexagons.lineTo(centerX, centerY + side)
                    hexagons.lineTo(centerX - hexWidth / 2f, centerY + side / 2f)
                    hexagons.lineTo(centerX - hexWidth / 2f, centerY - side / 2f)
                    hexagons.close()
                }
            }
            drawPath(
                path = hexagons,
                color = color.copy(alpha = color.alpha * HEXAGON_RULE_ALPHA),
                style = Stroke(width = 1f),
            )
            return@DocumentCanvas
        }

        if (rules.dotted) {
            val radius = DOTTED_RULE_RADIUS_DP.dp.toPx()
            var y = maxOf(stepPx, ceil(visible.top / stepPx) * stepPx)
            while (y < visible.bottom) {
                var x = maxOf(stepPx, ceil(visible.left / stepPx) * stepPx)
                while (x < visible.right) {
                    drawCircle(color = color, radius = radius, center = Offset(x, y))
                    x += stepPx
                }
                y += stepPx
            }
            return@DocumentCanvas
        }

        // Snapped to the ruling's own grid, not to the window, so the lines stay where the page puts
        // them however far it has been scrolled. The first line is a whole step in, as it always was.
        var y = maxOf(stepPx, ceil(visible.top / stepPx) * stepPx)
        while (y < visible.bottom) {
            drawLine(color, Offset(visible.left, y), Offset(visible.right, y), strokeWidth = 1f)
            y += stepPx
        }
        if (!rules.squared) return@DocumentCanvas
        var x = maxOf(stepPx, ceil(visible.left / stepPx) * stepPx)
        while (x < visible.right) {
            drawLine(color, Offset(x, visible.top), Offset(x, visible.bottom), strokeWidth = 1f)
            x += stepPx
        }
    }
}

private const val DOTTED_RULE_RADIUS_DP = 0.8f
private const val HEXAGON_WIDTH_RATIO = 1.7320508f
private const val HEXAGON_RULE_ALPHA = 0.5f

private val createdFormat = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault())
private val createdTimeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())

private fun formatCreated(timestamp: Long): String {
    if (timestamp == 0L) return ""
    val date = Date(timestamp)
    return "${createdFormat.format(date)}    ${createdTimeFormat.format(date)}"
}

/**
 * Pans the page by driving its two scroll states directly.
 *
 * [ScrollState.dispatchRawDelta] rather than an animation while the finger is down, so the page
 * tracks it exactly; the fling afterwards is a decay animation feeding the same method, which is
 * how the platform's own scrollables do it.
 */
private class ScrollStatePan(
    private val horizontal: ScrollState,
    private val vertical: ScrollState,
    private val scope: CoroutineScope,
    private val flingSpec: DecayAnimationSpec<Float>,
) : CanvasPan {

    override fun by(dx: Float, dy: Float) {
        horizontal.dispatchRawDelta(dx)
        vertical.dispatchRawDelta(dy)
    }

    override fun fling(vx: Float, vy: Float) {
        decay(horizontal, vx)
        decay(vertical, vy)
    }

    private fun decay(state: ScrollState, velocity: Float) {
        // Below this a "fling" is just the noise at the end of a deliberate drag, and animating it
        // makes the page drift after the finger has stopped.
        if (kotlin.math.abs(velocity) < MIN_FLING_VELOCITY) return
        scope.launch {
            var last = 0f
            AnimationState(initialValue = 0f, initialVelocity = velocity).animateDecay(flingSpec) {
                state.dispatchRawDelta(value - last)
                last = value
            }
        }
    }

    private companion object {
        const val MIN_FLING_VELOCITY = 50f
    }
}
