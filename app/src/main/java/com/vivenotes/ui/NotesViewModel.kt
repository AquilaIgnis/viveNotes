package com.vivenotes.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import android.net.Uri
import android.util.Log
import com.vivenotes.data.LiveSpellingMarks
import com.vivenotes.data.HandwritingSpelling
import com.vivenotes.data.SpellingIssue
import com.vivenotes.data.AttachmentStore
import com.vivenotes.data.CanvasClipboardSource
import com.vivenotes.data.ClipboardContent
import com.vivenotes.data.DebugLog
import com.vivenotes.data.ContentSearchIndex
import com.vivenotes.data.ContentSearchOutcome
import com.vivenotes.data.ContentSearchResults
import com.vivenotes.data.ImageTextIndexer
import com.vivenotes.data.PictureTextHighlighter
import com.vivenotes.data.ImportedAttachment
import com.vivenotes.data.ImageTextProgress
import com.vivenotes.data.InkPageLoader
import com.vivenotes.data.InkTextIndexer
import com.vivenotes.data.InkTextPageRequest
import com.vivenotes.data.InkTextProgress
import com.vivenotes.data.DatabaseBackupManager
import com.vivenotes.data.DeletedItem
import com.vivenotes.data.DeletedItemKey
import com.vivenotes.data.DeletedItemKind
import com.vivenotes.data.DeletionOutcome
import com.vivenotes.data.DrawTool
import com.vivenotes.data.EditorDefaults
import com.vivenotes.data.EditorDefaultsStore
import com.vivenotes.data.EraserMode
import com.vivenotes.data.EraserSettings
import com.vivenotes.data.LassoSettings
import com.vivenotes.data.LastPage
import com.vivenotes.data.LastPageStore
import com.vivenotes.data.HighlighterSettings
import com.vivenotes.data.NotesRepository
import com.vivenotes.data.NotebookTransferManager
import com.vivenotes.data.PageLoad
import com.vivenotes.data.PageRevisionLoad
import androidx.ink.strokes.Stroke
import com.vivenotes.data.PEN_COLORS
import com.vivenotes.data.PenPreset
import com.vivenotes.data.PenSettingsStore
import com.vivenotes.data.RulerSettings
import com.vivenotes.data.ShapeSettings
import com.vivenotes.data.StylusAction
import com.vivenotes.data.StylusButtonMap
import com.vivenotes.data.StylusKeys
import com.vivenotes.keyboard.KeyBindings
import com.vivenotes.keyboard.ShortcutAction
import com.vivenotes.data.TableSettings
import com.vivenotes.data.TabsLayout
import com.vivenotes.data.ViewSettings
import com.vivenotes.data.ViewSettingsStore
import com.vivenotes.data.db.ClosedNotebook
import com.vivenotes.data.db.ImageTextStatus
import com.vivenotes.data.db.InkTextStatus
import com.vivenotes.data.db.StrokeColor
import com.vivenotes.data.db.NotebookWithSections
import com.vivenotes.data.db.PageEntity
import com.vivenotes.data.db.PageRevisionSummary
import com.vivenotes.ink.InkCodec
import com.vivenotes.ink.unionBounds
import com.vivenotes.ink.CanvasClipboard
import com.vivenotes.ink.CanvasPasteLayoutRequest
import com.vivenotes.ink.PasteFrames
import com.vivenotes.ink.documentHeight
import com.vivenotes.ink.stackPastedOutlines
import com.vivenotes.ink.enclosingPath
import com.vivenotes.ink.CanvasSelection
import com.vivenotes.ink.InkBounds
import com.vivenotes.ink.InkLassoMove
import com.vivenotes.ink.InkLassoResize
import com.vivenotes.ink.InkLassoSelection
import com.vivenotes.ink.InkPoint
import com.vivenotes.ink.PageBounds
import com.vivenotes.ink.PageStroke
import com.vivenotes.ink.belongsTo
import com.vivenotes.ink.eraseObjects
import com.vivenotes.ink.keepingProjectionsOf
import com.vivenotes.ink.moveSelected
import com.vivenotes.ink.pageBounds
import com.vivenotes.ink.planProjectionDelete
import com.vivenotes.ink.projectionKey
import com.vivenotes.ink.recolor
import com.vivenotes.ink.regroup
import com.vivenotes.ink.resizeSelected
import com.vivenotes.ink.subtract
import com.vivenotes.ink.targetsFor
import com.vivenotes.ui.editor.RibbonTab
import com.vivenotes.ui.editor.asEditorMarks
import com.vivenotes.ink.translatedCopy
import com.vivenotes.graph.GraphAnalysis
import com.vivenotes.graph.GraphExpression
import com.vivenotes.graph.GraphFrame
import com.vivenotes.graph.function
import com.vivenotes.graph.window
import com.vivenotes.math.MathGraph
import com.vivenotes.model.Block
import com.vivenotes.model.Mark
import com.vivenotes.model.Orientation
import com.vivenotes.model.Outline
import com.vivenotes.model.PageDoc
import com.vivenotes.model.PageStyle
import com.vivenotes.model.ink.arms
import com.vivenotes.model.ink.canFill
import com.vivenotes.model.ink.LineType
import com.vivenotes.model.ink.seedSegments
import com.vivenotes.model.ink.ShapeKind
import com.vivenotes.model.ink.withVertex
import com.vivenotes.model.ink.withAddedVertex
import com.vivenotes.model.ink.withRemovedVertex
import com.vivenotes.ink.withEndOnPage
import com.vivenotes.model.ink.ends
import com.vivenotes.model.ink.withArm
import com.vivenotes.model.PaperDimensions
import com.vivenotes.model.PaperSize
import com.vivenotes.model.PrintMargins
import com.vivenotes.model.RuleLines
import com.vivenotes.model.SpaceCut
import com.vivenotes.model.newId
import com.vivenotes.model.newTable
import com.vivenotes.model.ocr.PictureHighlight
import com.vivenotes.model.search.ContentHit
import com.vivenotes.model.search.ContentKind
import com.vivenotes.model.search.ContentUnit
import com.vivenotes.model.search.ImagePlacement
import com.vivenotes.model.search.blockUnits
import com.vivenotes.model.search.titleUnit
import com.vivenotes.ai.InkTextRegion
import com.vivenotes.ai.InkTextRegionsCodec
import com.vivenotes.ai.inkPageLayout
import com.vivenotes.model.withCellBlocks
import com.vivenotes.model.withColumnInserted
import com.vivenotes.model.withColumnRemoved
import com.vivenotes.model.withColumnWidth
import com.vivenotes.model.withNewIds
import com.vivenotes.model.withRowInserted
import com.vivenotes.model.withRowMinHeight
import com.vivenotes.model.withRowRemoved
import com.vivenotes.richtext.CanvasPasteItem
import com.vivenotes.richtext.CanvasPastePlan
import com.vivenotes.fileimport.FileImportMode
import com.vivenotes.fileimport.FileImporter
import com.vivenotes.fileimport.ImportedFile
import com.vivenotes.richtext.FormatCommand
import com.vivenotes.richtext.plainPasteBlocks
import com.vivenotes.richtext.Keystroke
import com.vivenotes.richtext.SelectionState
import com.vivenotes.richtext.TextEdit
import com.vivenotes.richtext.TextHistoryChange
import com.vivenotes.richtext.TextSelection
import com.vivenotes.richtext.TypingRun
import com.vivenotes.richtext.sameKindAs

/**
 * Position and size of one text container on the page canvas.
 *
 * Excludes the container's text, which changes on every keystroke, so typing does not recompose
 * the canvas.
 */
data class OutlineBox(
    val id: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val minHeight: Float = 0f,
    val groupId: String? = null,
)

/**
 * A search hit to scroll to: the page, the box holding it, and the range to select in that box.
 *
 * [tableId] is set for a cell, which has no geometry of its own; the canvas scrolls to its table.
 * [start] and [end] are offsets into the box's editor text.
 */
data class ContentReveal(
    val pageId: String,
    val kind: ContentKind,
    val boxId: String,
    val tableId: String?,
    val start: Int,
    val end: Int,
    val inkStrokeIds: Set<String> = emptySet(),
    val inkBounds: InkBounds? = null,
    /** Where a picture hit's matched words are. Null when the picture has no layout yet. */
    val imageHighlight: PictureHighlight? = null,
)

/** A height on the open page for the canvas to bring into view, because something just landed there. */
data class CanvasScrollTarget(val pageId: String, val y: Float)

/** What the Content panel is showing: a query, whether it is still running, and what it found. */
data class ContentSearchState(
    val query: String = "",
    val running: Boolean = false,
    /** Null until a query has finished. Non-null with no pages is "nothing matched". */
    val results: ContentSearchResults? = null,
)

/** Whether the open page has a Draw-toolbar action in either direction. */
data class CanvasUndoState(
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
)

private sealed interface InkHistoryMutation {
    /** A draw adds these rows; undo hides them and redo restores them. */
    data class AddStrokes(val ids: List<String>) : InkHistoryMutation

    /** A whole-object deletion hides these rows; undo restores them. */
    data class EraseStrokes(val ids: List<String>) : InkHistoryMutation

    data class EraseOperation(val id: String) : InkHistoryMutation
    data class MoveOperation(val id: String) : InkHistoryMutation

    data class RecolorStrokes(
        val before: Map<String, StrokeColor>,
        val after: Map<String, StrokeColor>,
    ) : InkHistoryMutation

    data class RegroupStrokes(
        val before: Map<String, String?>,
        val after: Map<String, String?>,
    ) : InkHistoryMutation
}

/**
 * One reversible canvas action, of whatever kind.
 *
 * One ring across all kinds, not one per kind: Undo reverses the last thing done on this page
 * whatever it was. Sealed rather than a list of lambdas because ink lives in `ink_strokes` and its
 * entry names a mutation to replay, while the other kinds are part of the document and snapshot
 * their list.
 */
private sealed interface CanvasHistoryEntry {

    data class Ink(
        val before: List<PageStroke>,
        val after: List<PageStroke>,
        val mutation: InkHistoryMutation,
    ) : CanvasHistoryEntry

    /**
     * The page's shapes before and after. Whole lists, because one edit can add, remove or alter
     * any number of them and the document is saved whole regardless.
     *
     * Consecutive entries sharing a [coalesceKey], within [SHAPE_COALESCE_MS], are merged, so a
     * slider drag leaves one undo entry rather than one per step. Null always pushes its own entry.
     */
    data class Shapes(
        val before: List<Outline.Shape>,
        val after: List<Outline.Shape>,
        val coalesceKey: String? = null,
        val atMillis: Long = 0L,
    ) : CanvasHistoryEntry

    /**
     * The page's pictures before and after — the whole-list snapshot [Shapes] takes. Frames only,
     * so undoing past an insert never touches the stored file; a deleted attachment's reference is
     * held until the entry leaves the history.
     */
    data class Images(
        val before: List<Outline.Image>,
        val after: List<Outline.Image>,
    ) : CanvasHistoryEntry

    /**
     * A structural edit to the text containers: delete and paste.
     *
     * The outline list is snapshotted whole because typing never changes it; the blocks map is
     * scoped to the containers this edit touched, because a whole-map snapshot would take back
     * keystrokes made in other containers since. A null value in either map means the container
     * did not exist.
     */
    data class Texts(
        val before: List<OutlineBox>,
        val after: List<OutlineBox>,
        val blocksBefore: Map<String, List<Block>?>,
        val blocksAfter: Map<String, List<Block>?>,
    ) : CanvasHistoryEntry

    /**
     * An edit to the tables.
     *
     * Two halves like [Texts], for the same reason: the table list snapshotted whole, the block map
     * scoped to the cells this edit added or removed, where a null value means the cell did not
     * exist.
     *
     * [coalesceKey] does the job it does for [Shapes]: a dragged column boundary reports every step
     * it passes through, and those merge into one entry.
     */
    data class Tables(
        val before: List<Outline.Table>,
        val after: List<Outline.Table>,
        val blocksBefore: Map<String, List<Block>?> = emptyMap(),
        val blocksAfter: Map<String, List<Block>?> = emptyMap(),
        val coalesceKey: String? = null,
        val atMillis: Long = 0L,
    ) : CanvasHistoryEntry

    /**
     * An edit to the equations on the canvas. Whole lists like [Shapes]; an equation's content is
     * the object, so it needs no block map.
     */
    data class Equations(
        val before: List<Outline.Equation>,
        val after: List<Outline.Equation>,
        val coalesceKey: String? = null,
        val atMillis: Long = 0L,
    ) : CanvasHistoryEntry

    /** An edit to the graphs on the canvas — whole lists, like [Equations], for the same reason. */
    data class Graphs(
        val before: List<Outline.Graph>,
        val after: List<Outline.Graph>,
        val coalesceKey: String? = null,
        val atMillis: Long = 0L,
    ) : CanvasHistoryEntry

    /**
     * Several kinds' entries that are one action and must be undone as one.
     *
     * For gestures whose correctness is the relationship between the kinds: Insert Space moves
     * everything past a line together, so an entry per kind would leave the page half-shifted
     * between presses. Paste deliberately does not use it. Opted into around one call
     * ([NotesViewModel.asOneAction]) rather than inferred from the ring afterwards.
     */
    data class Composite(val parts: List<CanvasHistoryEntry>) : CanvasHistoryEntry

    /**
     * Typing, or a formatting command, in one text container or table cell — see
     * [TextHistoryChange]. Undone in the editor itself, which keeps the caret, rather than by
     * rebuilding the page the way [Texts] is.
     */
    data class Text(val change: TextHistoryChange) : CanvasHistoryEntry
}

/** A paste from another app on its way to [pageId], whose top-left will be [at]. */
data class PendingPaste(val pageId: String, val at: InkPoint)

/** A text step undone or redone: the editor for [outlineId] shows [blocks] with [selection]. */
data class TextRestore(val outlineId: String, val blocks: List<Block>, val selection: TextSelection)

/**
 * A formula composed but not yet placed — what [DrawTool.Equation] is holding.
 *
 * Carries the box RaTeX measured for it, in page units, so the tap that places it needs no render.
 */
data class PendingEquation(
    val latex: String,
    val width: Float,
    val height: Float,
)

private data class PageCanvasHistory(
    val undo: MutableList<CanvasHistoryEntry> = mutableListOf(),
    val redo: MutableList<CanvasHistoryEntry> = mutableListOf(),
)

/** An immutable document captured before navigation clears or replaces the editor state. */
private data class PendingPageSave(
    val pageId: String,
    val doc: PageDoc,
)

/** The File tab's page-version browser. Payloads are decoded only for the selected row. */
data class VersionHistoryState(
    val pageId: String? = null,
    val loading: Boolean = false,
    val revisions: List<PageRevisionSummary> = emptyList(),
    val selectedRevision: PageRevisionSummary? = null,
    val preview: PageDoc? = null,
    val previewLoading: Boolean = false,
    val restoring: Boolean = false,
    val error: String? = null,
    val message: String? = null,
)

/** Durable recovery rows plus the state of the one restore write currently in flight. */
data class DeletedItemsState(
    val loading: Boolean = true,
    val items: List<DeletedItem> = emptyList(),
    val restoring: DeletedItemKey? = null,
    val message: String? = null,
    val error: String? = null,
)

/**
 * One completed delete, announced as a snackbar.
 *
 * [key] is null when the delete was a flush: nothing was kept, so the snackbar shows no Undo.
 */
data class DeletionNotice(
    val key: DeletedItemKey?,
    val message: String,
)

private data class DeletedItemsStatus(
    val restoring: DeletedItemKey? = null,
    val message: String? = null,
    val error: String? = null,
)

private val DeletedItemKind.displayName: String
    get() = when (this) {
        DeletedItemKind.Notebook -> "Notebook"
        DeletedItemKind.Section -> "Section"
        DeletedItemKind.Page -> "Page"
    }

/** Progress and the one-shot result message for File-tab notebook transfers. */
data class NotebookTransferState(
    val running: Boolean = false,
    /** The running import is converting a OneNote file, which takes seconds rather than moments. */
    val converting: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

/** How much a notebook holds, for the wording of its delete confirmation. */
data class NotebookContents(
    val sections: Int,
    val pages: Int,
    /**
     * Whether deleting it would flush it rather than tombstone it — `NotesRepository.notebookIsBlank`.
     *
     * For the confirmation's wording only; the delete decides again against the database.
     */
    val blank: Boolean = false,
)

/** The same two questions for a section's delete confirmation. */
data class SectionContents(
    val pages: Int,
    val blank: Boolean = false,
)

data class NotesUiState(
    val tree: List<NotebookWithSections> = emptyList(),
    val selectedSectionId: String? = null,
    val pages: List<PageEntity> = emptyList(),
    val selectedPageId: String? = null,
    val title: String = "",
    val createdAt: Long = 0L,
    val outlines: List<OutlineBox> = emptyList(),
    /** Shapes on the canvas. Whole objects, so unlike ink they live in the document. */
    val shapes: List<Outline.Shape> = emptyList(),
    /** Equations placed on the canvas — the Draw tab's ƒ. Objects, like shapes, not marks. */
    val equations: List<Outline.Equation> = emptyList(),
    /** Pictures on the canvas. Frames only; the pixels are in `attachments`. */
    val images: List<Outline.Image> = emptyList(),
    /** Graphs of functions, placed from the Math pane. */
    val graphs: List<Outline.Graph> = emptyList(),
    /**
     * The tables on the canvas — the grid, not the writing in it.
     *
     * Split like a text container, and for that reason: a cell's text changes on every keystroke,
     * so keeping the two together would recompose the canvas as someone types. The cells here hold
     * whatever they were loaded with and go stale on the first keystroke; the live content is in
     * the ViewModel's block map, and `withCellBlocks` rejoins them at save time. Nothing else may
     * read a cell's `blocks` from here.
     */
    val tables: List<Outline.Table> = emptyList(),
    /** The open page's own appearance, loaded and saved with its content. */
    val pageStyle: PageStyle = PageStyle(),
    /** Bumped when a different page loads, so the canvas rebuilds its editors. */
    val pageRevision: Int = 0,
    val loading: Boolean = true,
    /** Set when the page body could not be decoded; the page is shown read-only. */
    val contentError: String? = null,
)

/** Which pane is showing when the window is too narrow to show them side by side. */
enum class CompactPane { Notebooks, Pages, Editor }

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class NotesViewModel(
    private val repository: NotesRepository,
    private val attachments: AttachmentStore,
    private val editorDefaultsStore: EditorDefaultsStore,
    private val viewSettingsStore: ViewSettingsStore,
    private val penSettingsStore: PenSettingsStore,
    private val inkDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val databaseBackups: DatabaseBackupManager? = null,
    private val notebookTransfers: NotebookTransferManager? = null,
    /**
     * Reads pictures in the background so the Content panel can find what is written in them.
     *
     * Null — as in the Compose suites, which have no ONNX Runtime behind them — means no picture
     * is ever read.
     */
    private val imageText: ImageTextIndexer? = null,
    /** Reads replayed handwriting lazily for the same cache-only search path as picture OCR. */
    private val inkText: InkTextIndexer? = null,
    /**
     * Pages the server has written ink into, by generation.
     *
     * Ink has no Room flow of its own; see [com.vivenotes.data.sync.RemoteInkSignal] for why the
     * page body has one and this does not. Null means nothing ever arrives from elsewhere.
     */
    private val remoteInk: StateFlow<Map<String, Long>>? = null,
    /**
     * Whether first-run seeding may happen at all — see
     * [com.vivenotes.data.sync.SyncAccounts.maySeedStarter], which says no while this installation
     * is registered with a server it has not pulled from yet. Null means seed unconditionally.
     */
    private val maySeedStarter: (suspend () -> Boolean)? = null,
    /**
     * The system clipboard, for pasting another app's copy onto the canvas and for telling that copy
     * from one of this page's own objects. Null pastes only what was copied here.
     */
    private val systemClipboard: CanvasClipboardSource? = null,
    /** Where another app's copy is read into blocks — HTML up to megabytes, so off the main thread. */
    private val pasteDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val spelling: HandwritingSpelling? = null,
    /**
     * The page the last run settled on, opened at launch in place of the first, and where the one
     * this run settles on is written. Null always opens the first page and remembers nothing.
     */
    private val lastPageStore: LastPageStore? = null,
) : ViewModel() {

    private val inkPageLoader = InkPageLoader(repository, inkDispatcher)

    private val _uiState = MutableStateFlow(NotesUiState())
    val uiState: StateFlow<NotesUiState> = _uiState.asStateFlow()

    private val _versionHistory = MutableStateFlow(VersionHistoryState())
    val versionHistory: StateFlow<VersionHistoryState> = _versionHistory.asStateFlow()

    private val _deletedItemsStatus = MutableStateFlow(DeletedItemsStatus())
    val deletedItems: StateFlow<DeletedItemsState> = combine(
        repository.observeDeletedItems(),
        _deletedItemsStatus,
    ) { items, status ->
        DeletedItemsState(
            loading = false,
            items = items,
            restoring = status.restoring,
            message = status.message,
            error = status.error,
        )
    }
        .catch {
            emit(
                DeletedItemsState(
                    loading = false,
                    error = "Deleted items could not be loaded.",
                ),
            )
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, DeletedItemsState())

    private val deletionNoticeChannel = Channel<DeletionNotice>(Channel.BUFFERED)
    val deletionNotices = deletionNoticeChannel.receiveAsFlow()

    private val _notebookTransfer = MutableStateFlow(NotebookTransferState())
    val notebookTransfer: StateFlow<NotebookTransferState> = _notebookTransfer.asStateFlow()

    private val _selection = MutableStateFlow(SelectionState())
    val selection: StateFlow<SelectionState> = _selection.asStateFlow()

    /**
     * Font and size for text with no mark of its own — the ribbon's readout and the editor's base —
     * and the paper the ribbon tags as the one new pages start on.
     */
    val editorDefaults: StateFlow<EditorDefaults> = editorDefaultsStore.defaults
        .stateIn(viewModelScope, SharingStarted.Eagerly, EditorDefaults())

    /**
     * The zoom the canvas is actually drawn at, which is not always the one on disk.
     *
     * A pinch reports a new zoom every frame, which is too fast for a preference store. Every setter
     * writes here first and lands it in the store afterwards; a pinch skips the second half until the
     * fingers come off. Null until something sets it, so the stored value is the starting point.
     */
    private val liveZoom = MutableStateFlow<Float?>(null)

    /** Zoom, navigation layout and canvas brightness — this device's view, not the document's. */
    val viewSettings: StateFlow<ViewSettings> = combine(
        viewSettingsStore.settings,
        liveZoom,
    ) { stored, live -> if (live == null) stored else stored.copy(zoom = live) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ViewSettings())

    /** The Draw tab's three pens. How the user likes to draw, so preferences rather than document. */
    val pens: StateFlow<List<PenPreset>> = penSettingsStore.pens
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            List(PenPreset.COUNT) { PenPreset.starting(it) },
        )

    /** The pen pane's swatch row. Shared by the three pens, and rolling — see [addPaletteColor]. */
    val palette: StateFlow<List<Int>> = penSettingsStore.palette
        .stateIn(viewModelScope, SharingStarted.Eagerly, PEN_COLORS)

    /** Partial/object mode and diameter are user preferences, not properties of a page. */
    val eraser: StateFlow<EraserSettings> = penSettingsStore.eraser
        .stateIn(viewModelScope, SharingStarted.Eagerly, EraserSettings())

    val lasso: StateFlow<LassoSettings> = penSettingsStore.lasso
        .stateIn(viewModelScope, SharingStarted.Eagerly, LassoSettings())

    /** Colour and width of the one highlighter, on the same terms as the pens and the eraser. */
    val highlighter: StateFlow<HighlighterSettings> = penSettingsStore.highlighter
        .stateIn(viewModelScope, SharingStarted.Eagerly, HighlighterSettings())

    /** The armed shape and how it is drawn. A property of the user, so it persists. */
    val shape: StateFlow<ShapeSettings> = penSettingsStore.shape
        .stateIn(viewModelScope, SharingStarted.Eagerly, ShapeSettings())

    /** Which ruler and how big. A property of the user, like [shape]. */
    val ruler: StateFlow<RulerSettings> = penSettingsStore.ruler
        .stateIn(viewModelScope, SharingStarted.Eagerly, RulerSettings())

    /** How the next table arrives. A property of the user, like [shape]. */
    val table: StateFlow<TableSettings> = penSettingsStore.table
        .stateIn(viewModelScope, SharingStarted.Eagerly, TableSettings())

    /**
     * Whether the ruler is lying on the page — see [toggleRuler]. Transient like [_tool]; which
     * ruler it is persists, but whether it is out does not.
     */
    private val _rulerOut = MutableStateFlow(false)
    val rulerOut: StateFlow<Boolean> = _rulerOut.asStateFlow()

    /**
     * Read mode: the canvas only scrolls and zooms. Nothing on it can be drawn on, typed into,
     * selected or moved until the ribbon's toggle is pressed again.
     *
     * Transient like [_tool], so the app always reopens writable. Picking up a tool does not leave
     * it, because the barrel button picks up tools too and a stray click must not unlock the page.
     */
    private val _readMode = MutableStateFlow(false)
    val readMode: StateFlow<Boolean> = _readMode.asStateFlow()

    fun toggleReadMode() {
        val entering = !_readMode.value
        if (entering) {
            // What was in progress is put away rather than left frozen: a caret nothing can type
            // into, or a selection whose handles nothing can reach.
            _commands.tryEmit(FormatCommand.DeactivateTextInput)
            _commands.tryEmit(FormatCommand.ClearCanvasSelection)
        }
        _readMode.value = entering
    }

    /** Whether a finger draws or scrolls. A property of this device, so it persists. */
    val drawWithFinger: StateFlow<Boolean> = penSettingsStore.drawWithFinger
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * What the pen's barrel-button clicks do — [StylusButtonMap].
     *
     * `Eagerly`, unlike most of the settings flows: key dispatch reads `.value` synchronously on the
     * UI thread from `MainActivity.onKeyDown`, possibly before anything has collected this. The
     * initial value is the default map, so a press in that window does the default thing.
     */
    val stylusButtons: StateFlow<StylusButtonMap> = penSettingsStore.stylusButtons
        .stateIn(viewModelScope, SharingStarted.Eagerly, StylusButtonMap())

    /**
     * What the pen sends, for the button test in Hardware ▸ Stylus — [StylusProbe]. Held here so an
     * open test keeps its log across a rotation.
     */
    internal val stylusProbe = StylusProbe()

    /** The keyboard shortcuts in force — [KeyBindings]. `Eagerly` for the reason [stylusButtons] is. */
    val keyBindings: StateFlow<KeyBindings> = penSettingsStore.keyBindings
        .stateIn(viewModelScope, SharingStarted.Eagerly, KeyBindings.Default)

    fun setKeyBindings(bindings: KeyBindings) {
        viewModelScope.launch { penSettingsStore.setKeyBindings(bindings) }
    }

    /**
     * Whether the canvas holds an object selection. The selection itself is `EditorPane`'s, which
     * reports this so Delete and Esc know whether they have anything to act on before they claim
     * the key.
     */
    private var canvasSelectionHeld = false

    fun onCanvasSelectionChanged(held: Boolean) {
        canvasSelectionHeld = held
    }

    private val _searchRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Ctrl+F: the Content pane open with its query field focused. The pane is `NotesApp`'s. */
    val searchRequests: SharedFlow<Unit> = _searchRequests

    fun requestSearch() {
        _searchRequests.tryEmit(Unit)
    }

    /**
     * Esc: the tool put down, the text box left and the object selection dropped. False, using up
     * nothing, when there is none of those to put down, so the key goes on to be Back as it was.
     */
    fun putDownTool(): Boolean {
        if (_tool.value == DrawTool.None && !_selection.value.editorFocused && !canvasSelectionHeld) return false
        selectTool(DrawTool.None)
        _commands.tryEmit(FormatCommand.ClearCanvasSelection)
        return true
    }

    /** The Document tab's Text button: arms the text box tool, or puts it down if it is armed. */
    fun toggleTextTool() {
        selectTool(if (_tool.value == DrawTool.Text) DrawTool.None else DrawTool.Text)
    }

    /**
     * Delete: removes what is selected on the canvas, as the toolkit's trash does. False with nothing
     * selected, or while a text box has the caret, where Delete is the text's own.
     */
    fun deleteCanvasSelection(): Boolean {
        if (!canvasSelectionHeld || _selection.value.editorFocused) return false
        _commands.tryEmit(FormatCommand.DeleteCanvasSelection)
        return true
    }

    /**
     * The tool in hand. Transient rather than a preference: an app that reopened with an eraser
     * armed would be startling.
     *
     * A pen by default, so a tap on bare canvas leaves a mark rather than opening a caret — which is
     * why [createOutline] is reached only in [DrawTool.Text].
     */
    private val _tool = MutableStateFlow<DrawTool>(DrawTool.Pen(0))
    val tool: StateFlow<DrawTool> = _tool.asStateFlow()

    /**
     * The pen last in hand, however it was picked up, so the barrel button's pen/eraser toggle hands
     * back the pen the user was writing with rather than pen 1. Transient, like [_tool].
     */
    private var lastPen = 0

    /**
     * The formula [DrawTool.Equation] is holding, waiting for a tap to say where it goes.
     *
     * Transient rather than a preference, because it is content rather than a setting: reopening the
     * app with somebody's half-finished integral loaded in the ƒ button would be the same mistake as
     * persisting which pen is in hand. Carries its measured box, so the tap that places it already
     * knows how big it is — see [insertEquation].
     */
    private val _pendingEquation = MutableStateFlow<PendingEquation?>(null)
    val pendingEquation: StateFlow<PendingEquation?> = _pendingEquation.asStateFlow()

    /** Takes the formula in hand: the next tap on bare canvas puts it on the page. */
    fun armEquation(pending: PendingEquation) {
        _pendingEquation.value = pending
        selectTool(DrawTool.Equation)
    }

    /**
     * Which ribbon tab is open.
     *
     * Held here rather than in `NotesApp`'s `remember` because a stylus button changes the tool and
     * the tab showing tools has to come forward with it — see `ui/StylusButtons.kt`.
     *
     * Draw is the tab a session opens on: the pen is already in hand. Nothing switches it back
     * automatically — taking the caret does not bring Document forward.
     */
    private val _activeTab = MutableStateFlow(RibbonTab.Draw)
    val activeTab: StateFlow<RibbonTab> = _activeTab.asStateFlow()

    fun selectRibbonTab(tab: RibbonTab) {
        _activeTab.value = tab
    }

    /**
     * Runs the action a stylus barrel-button press is bound to; `ui/StylusButtons.kt` resolves which.
     *
     * Stateless — the pen counts clicks itself, so a double click arrives as its own keycode.
     *
     * Only a tool action brings the Draw tab forward: an undo is already visible on the page, so
     * moving the ribbon for it would be a change nobody asked for.
     *
     * A bound Undo is the page's undo, with a caret in a text container or not — the same history
     * Ctrl+Z steps through, text and formatting included.
     */
    fun pressStylusButton(action: StylusAction) {
        when (action) {
            StylusAction.Undo -> undoCanvas()
            StylusAction.Redo -> redoCanvas()
            else -> action.toolFrom(_tool.value, lastPen)?.let { next ->
                selectTool(next)
                selectRibbonTab(RibbonTab.Draw)
            }
        }
    }

    /**
     * A Draw tool's keyboard shortcut: picks the tool up as its ribbon button does — the Ruler is
     * laid down or put away, as its button does — and brings the Draw tab forward, as a stylus
     * button does. The rules are [drawToolFrom]'s. False with no page open, so the key is left to
     * whatever else wants it.
     */
    fun pickUpDrawTool(action: ShortcutAction): Boolean {
        if (!action.isDrawTool || _uiState.value.selectedPageId == null) return false
        if (action == ShortcutAction.Ruler) toggleRuler()
        else selectTool(action.drawToolFrom(_tool.value, lastPen) ?: return false)
        selectRibbonTab(RibbonTab.Draw)
        return true
    }

    /** The open page's ink, in draw order. Empty while no page is open. */
    private val _strokes = MutableStateFlow<List<PageStroke>>(emptyList())
    val strokes: StateFlow<List<PageStroke>> = _strokes.asStateFlow()

    /** The page whose final replayed stroke list has landed; streamed prefixes are not ready. */
    private val _inkReadyPageId = MutableStateFlow<String?>(null)
    val inkReadyPageId: StateFlow<String?> = _inkReadyPageId.asStateFlow()

    /** Availability for the open page's bounded, session-local canvas history — ink and shapes. */
    private val _canvasUndoState = MutableStateFlow(CanvasUndoState())
    val canvasUndoState: StateFlow<CanvasUndoState> = _canvasUndoState.asStateFlow()

    /**
     * The shared prime object clipboard.
     *
     * One clipboard for every kind on the canvas, so copying a stroke and a shape in the same loop
     * brings both back on one paste. Session-local and shallow: native strokes are immutable and an
     * `Outline.Shape` is a data class, so snapshots are safe to share.
     */
    private var clipboard = CanvasClipboard()
    private val _hasClipboard = MutableStateFlow(false)

    /** Whether a paste onto the canvas has something to put there: this page's copy or another app's. */
    val hasClipboard: StateFlow<Boolean> = _hasClipboard.asStateFlow()

    /** Whether [systemClipboard] held something to paste when last asked — see [refreshClipboard]. */
    private var systemClipboardHasContent = false

    /** One paste from another app at a time: each reads the clipboard and may download a picture. */
    private val externalPaste = Mutex()

    private val _pendingPasteLayout = MutableStateFlow<CanvasPasteLayoutRequest?>(null)

    /** A paste of several objects waiting for the canvas to measure them — see [completePasteLayout]. */
    val pendingPasteLayout: StateFlow<CanvasPasteLayoutRequest?> = _pendingPasteLayout.asStateFlow()

    private val _pendingPastes = MutableStateFlow<List<PendingPaste>>(emptyList())

    /** Pastes from another app still being read or downloaded, for the canvas to show where they will land. */
    val pendingPastes: StateFlow<List<PendingPaste>> = _pendingPastes.asStateFlow()

    /**
     * Snapshots are shallow lists: native strokes are immutable, an `Outline.Shape` is a data class,
     * and both are safely shared between entries.
     *
     * Kept for the [CANVAS_HISTORY_PAGES] pages edited most recently, not for every page touched in
     * the session. The history is memory nothing else frees until the process dies, and an erase
     * entry keeps every stroke it removed alive, native mesh and all, so the bill grows with each
     * page a session passes through. Access-ordered, so undoing on a page counts as using it, and
     * the page dropped is the one least recently edited — never the open one, which is the page
     * every edit is made on.
     */
    private val canvasHistoryByPage = object : LinkedHashMap<String, PageCanvasHistory>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PageCanvasHistory>?): Boolean =
            size > CANVAS_HISTORY_PAGES
    }

    /**
     * Where [pushHistory] puts entries while [asOneAction] is collecting them, null otherwise.
     *
     * A plain field rather than anything thread-aware: everything that records history runs on the
     * main thread, and [asOneAction] is its only writer.
     */
    private var historyGroup: MutableList<CanvasHistoryEntry>? = null

    init {
        // Undo and redo live only in memory, so the picture sweep cannot see them in the database:
        // a picture deleted from a page stays one tap of Undo away until its entry leaves the
        // history. Answered on the main thread, where every history write happens.
        attachments.hold(this, ::picturesHeldByEditor)
    }

    /** An erase resolves native geometry off-thread; history pauses until its action is committed. */
    private val pendingInkEditsByPage = mutableMapOf<String, Int>()

    /** Keeps stroke inserts, whole erases and replayable partial erases in gesture order. */
    private val inkMutations = Mutex()

    /** Wall time made strictly increasing so erase/move replay never has an ambiguous tie. */
    private var lastInkOperationAt = 0L

    /**
     * The [remoteInk] generation the strokes now on screen were built from.
     *
     * Captured before the open page's ink is read rather than after, so a pull committing during
     * that read is absorbed rather than mistaken for something the canvas already shows.
     */
    private var absorbedInkGeneration = 0L

    /** An absorption that arrived while an ink edit was still resolving, waiting for it to land. */
    private var deferredInkAbsorption = false

    /** The rebuild triggered by pulled ink, so a burst of sync ticks cannot start a second one. */
    private var inkAbsorption: Job? = null

    /**
     * The page currently being opened, so that opening another one stops it.
     *
     * Ink loads after its page is on screen, so a load can still be running when the next page is
     * opened; left alone it would publish itself over whatever the user moved on to.
     */
    private var pageLoad: Job? = null

    /** Cancels an obsolete history read when the user changes pages or picks another version. */
    private var versionHistoryLoad: Job? = null

    /**
     * The page [openPage] was last asked for, set when it is asked rather than when its state lands.
     *
     * `uiState.selectedPageId` cannot answer this: it holds the outgoing page until the incoming
     * document has been read, and the outgoing ink load can still publish inside that gap.
     */
    private var openingPageId: String? = null

    /**
     * The top-left of what the canvas is showing, in page units.
     *
     * A plain field rather than state: nothing recomposes on it, and its only reader is an insert
     * needing somewhere to put a new object. `EditorPane` reports it from a `snapshotFlow`.
     */
    private var viewportOrigin = InkPoint(0f, 0f)

    /** How wide the canvas's view is, in page units; zero until it has said. */
    private var viewportWidth = 0f

    /** Commands travel to the focused editor, the only thing that can act on them. */
    private val _commands = MutableSharedFlow<FormatCommand>(extraBufferCapacity = 32)
    val commands: SharedFlow<FormatCommand> = _commands

    /** Text steps undone and redone, for the editor holding that text — see [TextRestore]. */
    private val _textRestores = MutableSharedFlow<TextRestore>(extraBufferCapacity = 32)
    val textRestores: SharedFlow<TextRestore> = _textRestores

    /** Typing the last text step may still take in — see [TypingRun]. */
    private var typingRun: TypingRun? = null

    private val _compactPane = MutableStateFlow(CompactPane.Editor)
    val compactPane: StateFlow<CompactPane> = _compactPane.asStateFlow()

    /** Whether the page list, and therefore the docked navigation area, is showing. */
    private val _navigationVisible = MutableStateFlow(true)
    val navigationVisible: StateFlow<Boolean> = _navigationVisible.asStateFlow()

    /** The notebook rail can collapse independently while its selected section's pages stay open. */
    private val _notebookRailVisible = MutableStateFlow(true)
    val notebookRailVisible: StateFlow<Boolean> = _notebookRailVisible.asStateFlow()

    /**
     * Live block content per content box — a text container, or one cell of a table.
     *
     * Held outside [uiState] for the reason [OutlineBox] gives, and keyed by id rather than by
     * outline because a cell holds blocks but has no geometry of its own. That puts the whole Home
     * ribbon inside a table without a second content path to keep in step.
     */
    private val blocksById = mutableMapOf<String, List<Block>>()

    /**
     * Outlines this ViewModel does not manage — an `Outline.Ink` layer, and any kind added later.
     *
     * [persist] rebuilds `PageDoc.outlines` from the objects it tracks, so an outline it did not put
     * there would be written out of existence by the next autosave. Carrying them through untouched
     * keeps load → save → load the identity for a document this ViewModel only half understands.
     *
     * Position is not recorded here; [documentOrder] holds it for every kind at once.
     */
    private var unmanagedOutlines: List<Outline> = emptyList()

    /**
     * Where each outline sat in the document as loaded, by id — what [persist] sorts back into.
     *
     * Without it the rebuilt list is grouped by kind, in field-declaration order, so every autosave
     * reshuffles a page nobody reordered. Nothing on screen depends on it — the canvas layers by kind
     * with a fixed z-order — but everything that reads the file does: `.vive` exports that differ
     * from the one before, and sync diffs over untouched pages.
     *
     * Outlines created since the load are absent here and sort last, in arrival order, since
     * `sortedBy` is stable.
     */
    private var documentOrder: Map<String, Int> = emptyMap()

    /** Signals an edit that autosave should pick up; the payload is irrelevant. */
    private val edits = MutableSharedFlow<Unit>(extraBufferCapacity = 64)

    private val selectedSection = MutableStateFlow<String?>(null)

    /** Page whose stored body failed to decode. Never written to. */
    private var readOnlyPageId: String? = null

    /**
     * A page to open as soon as the section holding it has listed its pages.
     *
     * Without it, going to a search result in another section is a race: `selectSection` clears the
     * selection and the pages flow opens that section's first page when it arrives.
     */
    private var pendingPageId: String? = null

    /** Picks the page to reopen next launch; null until the remembered one is read, or with no store. */
    private var lastPage: LastPageTracker? = null

    /** Last measured (viewport, canvas) width in dp, for [zoomToPageWidth]. */
    private var canvasWidths: Pair<Float, Float> = 0f to 0f

    init {
        viewModelScope.launch {
            // Nothing may observe the tree until first-run seeding has finished: a page's row is
            // created before its content is written, so a page opened inside that gap loads empty
            // and the next save writes that emptiness over the seeded content.
            //
            // The gate is evaluated once rather than watched. A device registered but not yet
            // pulled simply does not seed on this launch; waiting would leave it on a spinner.
            val maySeed = maySeedStarter?.invoke() ?: true
            if (maySeed) repository.seedIfEmpty()
            // Independent of first paint: SQLite may have a large database to copy, and history is
            // useful precisely because opening a notebook must not wait for backup maintenance.
            databaseBackups?.let { backups ->
                launch {
                    runCatching { backups.createIfDue() }
                        .onFailure { Log.w("DatabaseBackup", "Could not create daily backup", it) }
                }
            }

            // Read before the tree, whose first list decides where the launch lands.
            var reopen = lastPageStore?.load()
            lastPageStore?.let { store -> trackLastPage(store, remembered = reopen) }

            repository.observeTree()
                .onEach { tree ->
                    _uiState.value = _uiState.value.copy(tree = tree, loading = false)
                    // Land on something real at launch rather than an empty editor: the section of
                    // the page the last run settled on, whose page opens once its pages arrive.
                    // Without one — never set, or its section since deleted or its notebook closed —
                    // the first notebook's first section and, in turn, its first page.
                    if (selectedSection.value == null) {
                        val last = reopen?.takeIf { page ->
                            tree.any { notebook -> notebook.liveSections.any { it.id == page.sectionId } }
                        }
                        // Only the launch reopens it: landing here again later, once the open
                        // section has been deleted, goes to the first section.
                        reopen = null
                        if (last != null) {
                            // Dropped by the pages flow if the page has been deleted since, which
                            // leaves its section's first page open.
                            pendingPageId = last.pageId
                            selectSection(last.sectionId)
                        } else {
                            tree.firstOrNull()?.liveSections?.firstOrNull()?.let { selectSection(it.id) }
                        }
                    }
                }
                .launchIn(this)

            selectedSection
                .filterNotNull()
                .flatMapLatest { repository.observePages(it) }
                .onEach { pages ->
                    _uiState.value = _uiState.value.copy(pages = pages)
                    // A page asked for by name — a search result in another section. Honoured once,
                    // on the first list that contains it, and dropped otherwise: a request that
                    // outlived such a list would fire on a section the user has since chosen.
                    val requested = pendingPageId
                    pendingPageId = null
                    if (requested != null && pages.any { it.id == requested }) {
                        openPage(requested)
                        return@onEach
                    }
                    val current = _uiState.value.selectedPageId
                    if (current == null || pages.none { it.id == current }) {
                        pages.firstOrNull()?.let { openPage(it.id) }
                            ?: run {
                                versionHistoryLoad?.cancel()
                                _versionHistory.value = VersionHistoryState()
                                _uiState.value = _uiState.value.copy(
                                    selectedPageId = null,
                                    title = "",
                                    outlines = emptyList(),
                                )
                            }
                    }
                }
                .launchIn(this)

            // Page metadata already flows into the list, so a pulled preview could say "xw" while
            // the open canvas stayed blank. Observe the body independently and rebuild only when the
            // decoded document differs from what the live editors hold, so a matching local autosave
            // leaves the editor and its caret intact.
            _uiState
                .map { it.selectedPageId }
                .distinctUntilChanged()
                .flatMapLatest { pageId ->
                    if (pageId == null) {
                        emptyFlow()
                    } else {
                        repository.observeDoc(pageId).map { load -> pageId to load }
                    }
                }
                .onEach { (pageId, load) -> acceptStoredDocument(pageId, load) }
                .launchIn(this)

            // The same for the page's ink, which has no Room flow to observe: the canvas is told
            // when the server writes into a page rather than when the tables change, because every
            // stroke the user draws changes those tables too.
            remoteInk
                ?.onEach { pages ->
                    val pageId = _uiState.value.selectedPageId ?: return@onEach
                    absorbRemoteInk(pageId, pages[pageId] ?: 0L)
                }
                ?.launchIn(this)

            // Debounced so a burst of keystrokes is one write, not one per character.
            edits
                .debounce(AUTOSAVE_DELAY_MS)
                .onEach { persist() }
                .launchIn(this)

            // Not debounced: an edit makes the open page the one to reopen at once.
            edits
                .onEach { lastPage?.edited(_uiState.value.selectedPageId) }
                .launchIn(this)
        }
    }

    // --- notebook transfer ---------------------------------------------------------------------

    /** The notebook containing the selected section; used for both its export id and picker name. */
    fun selectedNotebookName(): String? = selectedNotebook()?.notebook?.name

    fun exportCurrentNotebook(destination: Uri) {
        val manager = notebookTransfers
        val notebook = selectedNotebook()?.notebook
        if (manager == null || notebook == null || _notebookTransfer.value.running) return
        viewModelScope.launch {
            _notebookTransfer.value = NotebookTransferState(running = true)
            try {
                persist()
                val result = manager.exportNotebook(notebook.id, destination)
                _notebookTransfer.value = NotebookTransferState(
                    message = "${result.notebookName} was exported as a .vive notebook.",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _notebookTransfer.value = NotebookTransferState(
                    error = failure.message ?: "The notebook could not be exported.",
                )
            }
        }
    }

    fun importNotebook(source: Uri) {
        val manager = notebookTransfers
        if (manager == null || _notebookTransfer.value.running) return
        viewModelScope.launch {
            _notebookTransfer.value = NotebookTransferState(running = true)
            try {
                val selectedSectionId = _uiState.value.selectedSectionId
                persist()
                val result = manager.importNotebook(source) {
                    _notebookTransfer.value = NotebookTransferState(running = true, converting = true)
                }
                // An explicit import always opens what it imported, so an authoritative archive
                // document replaces a stale open editor immediately.
                result.firstSectionId?.let { importedSectionId ->
                    if (importedSectionId == selectedSectionId) {
                        if (result.restored) {
                            // A restored page can be absent from the list snapshot still in UI
                            // state. Let the Room invalidation publish the authoritative list first.
                            pendingPageId = result.firstPageId
                        } else {
                            result.firstPageId?.let { openPage(it, persistCurrent = false) }
                        }
                    } else {
                        pendingPageId = result.firstPageId
                        // persist() already ran before import. Persisting the outgoing editor again
                        // here could write its stale pre-import document over the archive.
                        selectSection(importedSectionId, persistCurrent = false)
                    }
                }
                _notebookTransfer.value = NotebookTransferState(
                    message = result.oneNote?.let { conversion ->
                        oneNoteImportMessage(result.notebookName, conversion.warnings)
                    } ?: when {
                        result.created -> "${result.notebookName} was imported."
                        result.restored -> "${result.notebookName} was restored from the .vive notebook."
                        else -> "${result.notebookName} was updated from the .vive notebook."
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _notebookTransfer.value = NotebookTransferState(
                    error = failure.message ?: "The notebook could not be imported.",
                )
            }
        }
    }

    /**
     * What a OneNote import says when it is done. Whatever the converter left out is listed, once
     * per kind with a count, since a notebook with many attachments repeats the same line.
     */
    private fun oneNoteImportMessage(notebookName: String, warnings: List<String>): String {
        if (warnings.isEmpty()) return "$notebookName was imported from OneNote."
        val kinds = warnings.groupingBy { it }.eachCount().entries.joinToString("\n") { (warning, count) ->
            val line = warning.replaceFirstChar(Char::uppercaseChar)
            if (count == 1) "• $line" else "• $line ($count×)"
        }
        val total = if (warnings.size == 1) "1 item was" else "${warnings.size} items were"
        return "$notebookName was imported from OneNote. $total left out:\n$kinds"
    }

    fun clearNotebookTransferStatus() {
        if (!_notebookTransfer.value.running) _notebookTransfer.value = NotebookTransferState()
    }

    private fun selectedNotebook(): NotebookWithSections? {
        val sectionId = _uiState.value.selectedSectionId ?: return null
        return _uiState.value.tree.firstOrNull { notebook ->
            notebook.liveSections.any { it.id == sectionId }
        }
    }

    // --- version history ----------------------------------------------------------------------

    /** Opens the current page's lightweight revision list, then previews the newest checkpoint. */
    fun loadVersionHistory() {
        val pageId = _uiState.value.selectedPageId
        versionHistoryLoad?.cancel()
        if (pageId == null) {
            _versionHistory.value = VersionHistoryState()
            return
        }

        _versionHistory.value = VersionHistoryState(pageId = pageId, loading = true)
        versionHistoryLoad = viewModelScope.launch {
            try {
                val revisions = repository.revisionHistory(pageId)
                if (_uiState.value.selectedPageId != pageId) return@launch
                val selected = revisions.firstOrNull()
                _versionHistory.value = VersionHistoryState(
                    pageId = pageId,
                    revisions = revisions,
                    selectedRevision = selected,
                    previewLoading = selected != null,
                )
                if (selected != null) loadVersionPreview(pageId, selected)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (_uiState.value.selectedPageId == pageId) {
                    _versionHistory.value = VersionHistoryState(
                        pageId = pageId,
                        error = "Version history could not be loaded.",
                    )
                }
            }
        }
    }

    /** Selects one row without bringing its compressed document through the list query. */
    fun selectVersionRevision(revisionId: String) {
        val state = _versionHistory.value
        val pageId = state.pageId ?: return
        val revision = state.revisions.firstOrNull { it.id == revisionId } ?: return
        if (_uiState.value.selectedPageId != pageId || state.restoring) return

        versionHistoryLoad?.cancel()
        _versionHistory.value = state.copy(
            selectedRevision = revision,
            preview = null,
            previewLoading = true,
            error = null,
            message = null,
        )
        versionHistoryLoad = viewModelScope.launch { loadVersionPreview(pageId, revision) }
    }

    /** Restores the complete page and keeps the page it replaces as a reversible checkpoint. */
    fun restoreSelectedVersion() {
        val history = _versionHistory.value
        val pageId = history.pageId ?: return
        val revision = history.selectedRevision ?: return
        if (history.preview == null || history.restoring || _uiState.value.selectedPageId != pageId) return

        versionHistoryLoad?.cancel()
        _versionHistory.value = history.copy(restoring = true, error = null, message = null)
        versionHistoryLoad = viewModelScope.launch {
            try {
                // The revision API checkpoints what is in SQLite. Land the live editors there first
                // so even changes inside the autosave debounce window are part of that safety copy.
                persist()
                if (_uiState.value.selectedPageId != pageId) return@launch

                val (restored, restoredStrokes) = inkMutations.withLock {
                    val result = repository.restoreRevision(pageId, revision.id)
                    result to if (result is PageRevisionLoad.Loaded) loadInk(pageId) else emptyList()
                }
                when (restored) {
                    is PageRevisionLoad.Loaded -> {
                        if (_uiState.value.selectedPageId != pageId) return@launch
                        pageLoad?.cancel()
                        openingPageId = pageId
                        readOnlyPageId = null
                        canvasHistoryByPage.remove(pageId)
                        _strokes.value = emptyList()
                        _inkReadyPageId.value = null
                        showDocument(
                            pageId = pageId,
                            page = _uiState.value.pages.firstOrNull { it.id == pageId },
                            doc = restored.doc,
                        )
                        publishInk(pageId, restoredStrokes)
                        _inkReadyPageId.value = pageId

                        val revisions = repository.revisionHistory(pageId)
                        val selected = revisions.firstOrNull { it.id == revision.id }
                        _versionHistory.value = VersionHistoryState(
                            pageId = pageId,
                            revisions = revisions,
                            selectedRevision = selected,
                            preview = restored.doc,
                            message = "Version restored. The version it replaced is still in history.",
                        )
                    }
                    PageRevisionLoad.NotFound -> {
                        _versionHistory.value = history.copy(
                            restoring = false,
                            error = "That version no longer exists.",
                        )
                    }
                    is PageRevisionLoad.Unreadable -> {
                        _versionHistory.value = history.copy(
                            restoring = false,
                            error = "That version is damaged and cannot be restored.",
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (_uiState.value.selectedPageId == pageId) {
                    _versionHistory.value = _versionHistory.value.copy(
                        restoring = false,
                        error = "The version could not be restored.",
                    )
                }
            }
        }
    }

    private suspend fun loadVersionPreview(pageId: String, revision: PageRevisionSummary) {
        val loaded = try {
            repository.loadRevision(pageId, revision.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
        val current = _versionHistory.value
        if (
            _uiState.value.selectedPageId != pageId ||
            current.pageId != pageId ||
            current.selectedRevision?.id != revision.id
        ) return

        _versionHistory.value = when (loaded) {
            is PageRevisionLoad.Loaded -> current.copy(
                preview = loaded.doc,
                previewLoading = false,
                error = null,
            )
            PageRevisionLoad.NotFound -> current.copy(
                previewLoading = false,
                error = "That version no longer exists.",
            )
            is PageRevisionLoad.Unreadable -> current.copy(
                previewLoading = false,
                error = "That version is damaged and cannot be restored.",
            )
            null -> current.copy(
                previewLoading = false,
                error = "That version could not be loaded.",
            )
        }
    }

    // --- navigation ----------------------------------------------------------------------------

    fun selectSection(sectionId: String) = selectSection(sectionId, persistCurrent = true)

    private fun selectSection(sectionId: String, persistCurrent: Boolean) {
        if (selectedSection.value == sectionId) return
        // Capture before clearing selectedPageId below: letting the coroutine read uiState later
        // loses the outgoing page on a queued dispatcher. The document is immutable, so the Room
        // write can safely finish after the visible navigation has moved on.
        val outgoing = if (persistCurrent) currentPageSave() else null
        if (outgoing != null) {
            viewModelScope.launch { repository.saveDoc(outgoing.pageId, outgoing.doc) }
        }
        // Whatever page was loading belongs to the section being left. The pages flow will open one
        // from the new section in a moment; until then there is nothing this should still be doing.
        pageLoad?.cancel()
        versionHistoryLoad?.cancel()
        _versionHistory.value = VersionHistoryState()
        openingPageId = null
        selectedSection.value = sectionId
        _uiState.value = _uiState.value.copy(selectedSectionId = sectionId, selectedPageId = null)
        _strokes.value = emptyList()
        _inkReadyPageId.value = null
        publishCanvasUndoState(null)
        _compactPane.value = CompactPane.Pages
    }

    /**
     * Opens a page, and does not wait for its ink to open it.
     *
     * The page, its text and its objects are published first; the ink arrives afterwards. Reading
     * the document is a couple of milliseconds, while rebuilding a densely drawn page's strokes is
     * seconds — 3.0 s for 9,553 strokes on the page this was measured against.
     *
     * One cancellable job, so opening a second page while the first is still loading cannot let the
     * first publish itself over the second.
     */
    fun openPage(pageId: String) = openPage(pageId, persistCurrent = true)

    private fun openPage(pageId: String, persistCurrent: Boolean) {
        if (_uiState.value.selectedPageId != pageId) {
            // Disable actions for the outgoing page during the short load window before the new id
            // is published. Otherwise a fast Restore tap could cancel the page switch and act on
            // the page the list is visibly leaving.
            versionHistoryLoad?.cancel()
            _versionHistory.value = VersionHistoryState(pageId = pageId, loading = true)
        }
        pageLoad?.cancel()
        openingPageId = pageId
        // The outgoing page's ink goes now rather than when the incoming page's arrives; otherwise
        // it stays on screen, drawn over a page it does not belong to, for the whole load.
        _strokes.value = emptyList()
        _inkReadyPageId.value = null
        // Read before the load below, not after it — see [absorbedInkGeneration].
        inkAbsorption?.cancel()
        deferredInkAbsorption = false
        absorbedInkGeneration = remoteInkGeneration(pageId)
        pageLoad = viewModelScope.launch {
            // The outgoing page's text is written before anything can replace it, and a page switch
            // arriving mid-write cannot tear that write in half.
            if (persistCurrent) withContext(NonCancellable) { persist() }
            val page = _uiState.value.pages.firstOrNull { it.id == pageId }

            val doc = when (val load = repository.loadDoc(pageId)) {
                is PageLoad.Loaded -> {
                    readOnlyPageId = null
                    load.doc
                }
                is PageLoad.Unreadable -> {
                    // Show an empty canvas but refuse to write, so unreadable content is not
                    // replaced by the blank page standing in for it.
                    readOnlyPageId = pageId
                    PageDoc.empty()
                }
            }

            showDocument(
                pageId = pageId,
                page = page,
                doc = doc,
                contentError = if (readOnlyPageId == pageId) {
                    "This page could not be read, so editing is disabled to protect its contents."
                } else {
                    null
                },
            )

            // The page is on screen from here; what follows fills it in. Loading joins the same
            // serialization lane as edits, or a fast page switch can read an operation between its
            // canvas update and its database tombstone.
            val ink = inkMutations.withLock {
                loadInk(pageId) { partial -> publishInk(pageId, partial) }
            }
            publishInk(pageId, ink)
            if (openingPageId == pageId) _inkReadyPageId.value = pageId
        }
    }

    /**
     * Follows the open page, so the one settled on — kept open [LastPageTracker.DELAY_MILLIS] or
     * edited — is written to [store] for the next launch. Clicking through pages writes nothing.
     */
    private fun trackLastPage(store: LastPageStore, remembered: LastPage?) {
        val tracker = LastPageTracker(viewModelScope, remembered) { page -> rememberLastPage(store, page) }
        lastPage = tracker
        _uiState
            .map { state ->
                val pageId = state.selectedPageId ?: return@map null
                state.selectedSectionId?.let { sectionId -> LastPage(sectionId, pageId) }
            }
            .distinctUntilChanged()
            .onEach(tracker::opened)
            .launchIn(viewModelScope)
    }

    /** Once per page settled on, never per click; a failed write leaves the earlier page for next launch. */
    private fun rememberLastPage(store: LastPageStore, page: LastPage) {
        viewModelScope.launch {
            try {
                store.save(page)
            } catch (failure: IOException) {
                Log.w("LastPage", "Could not remember the last page", failure)
            }
        }
    }

    /** Publishes one decoded document without persisting the document currently on screen. */
    private fun showDocument(
        pageId: String,
        page: PageEntity?,
        doc: PageDoc,
        contentError: String? = null,
        revealEditor: Boolean = true,
    ) {
        val loaded = doc.outlines.filterIsInstance<Outline.Text>()
            // A page with nothing on it still needs somewhere to put the caret, placed clear of the
            // title rather than under it — outline coordinates start at the page's corner.
            .ifEmpty {
                listOf(
                    Outline.Text.empty(
                        y = if (doc.style.hideTitle) 0f else PageStyle.TITLE_BAND_DP,
                    ),
                )
            }
        val tables = doc.outlines.filterIsInstance<Outline.Table>()

        blocksById.clear()
        loaded.forEach { blocksById[it.id] = it.blocks }
        // Cells join the same map — one content path for containers and cells alike.
        tables.forEach { table ->
            val cells = table.contentCellIds().toSet()
            table.rows.forEach { row ->
                row.cells.forEach { cell ->
                    if (cell.id in cells) blocksById[cell.id] = cell.blocks
                }
            }
        }
        // Taken from the document rather than from [loaded], which may contain a substitute empty
        // text box. Carrying unknown outline kinds through preserves load -> save -> load identity.
        unmanagedOutlines = doc.outlines.filterNot {
            it is Outline.Text || it is Outline.Shape || it is Outline.Table ||
                it is Outline.Equation || it is Outline.Image || it is Outline.Graph
        }
        // Every kind, not just the unmanaged ones — see [documentOrder] for why the rebuilt list
        // cannot be trusted to come back in the order it went out in.
        documentOrder = doc.outlines.withIndex().associate { (index, outline) -> outline.id to index }
        _uiState.value = _uiState.value.copy(
            selectedPageId = pageId,
            title = page?.title.orEmpty(),
            createdAt = page?.createdAt ?: System.currentTimeMillis(),
            outlines = loaded.map { OutlineBox(it.id, it.x, it.y, it.width, it.minHeight, it.groupId) },
            shapes = doc.outlines.filterIsInstance<Outline.Shape>(),
            tables = tables,
            equations = doc.outlines.filterIsInstance<Outline.Equation>(),
            images = doc.outlines.filterIsInstance<Outline.Image>(),
            graphs = doc.outlines.filterIsInstance<Outline.Graph>(),
            pageStyle = doc.style,
            pageRevision = _uiState.value.pageRevision + 1,
            contentError = contentError,
        )
        publishCanvasUndoState(pageId)
        _selection.value = SelectionState()
        if (revealEditor) _compactPane.value = CompactPane.Editor
    }

    /**
     * Makes a body replaced underneath the editor authoritative on the canvas as well as in Room.
     *
     * Hierarchy sync writes `page_content` directly under trigger suppression. Without this the
     * editors keep their older blocks and the next save writes them back as a fresh mutation.
     */
    private fun acceptStoredDocument(pageId: String, load: PageLoad) {
        val state = _uiState.value
        if (state.selectedPageId != pageId || openingPageId != pageId) return

        when (load) {
            is PageLoad.Loaded -> {
                val visible = currentPageSave()?.takeIf { it.pageId == pageId }?.doc
                if (visible == load.doc && readOnlyPageId != pageId) return

                readOnlyPageId = null
                showDocument(
                    pageId = pageId,
                    page = state.pages.firstOrNull { it.id == pageId },
                    doc = load.doc,
                    // A background sync must not pull a compact phone/tablet out of its page list.
                    revealEditor = false,
                )
            }
            is PageLoad.Unreadable -> {
                // Preserve the stored bytes and block every save, just as an unreadable initial load
                // does. Keeping the last healthy canvas visible is safer than replacing it with a
                // blank placeholder that looks editable.
                readOnlyPageId = pageId
                _uiState.value = state.copy(
                    contentError =
                        "This page could not be read, so editing is disabled to protect its contents.",
                )
            }
        }
    }

    /**
     * Shows ink, unless the page it belongs to has since been closed.
     *
     * Cancellation is cooperative, so a load told to stop can still reach its next publication;
     * this is the check that keeps one page's strokes off another's canvas.
     */
    private fun publishInk(pageId: String, strokes: List<PageStroke>) {
        if (openingPageId == pageId) _strokes.value = strokes
    }

    /** The generation of remote ink [pageId] has received, or zero on a device with no server. */
    private fun remoteInkGeneration(pageId: String): Long = remoteInk?.value?.get(pageId) ?: 0L

    /**
     * Puts ink the server wrote into the open page onto the open page.
     *
     * The ink twin of [acceptStoredDocument]: sync writes Room directly, so without this a canvas
     * already open keeps the strokes it was opened with.
     *
     * A rebuild, not a delta. Erases and lasso moves replay in `(createdAt, id)` order and do not
     * commute, and a move's clamp measures the whole selection, so pulled operations cannot be
     * replayed against the new strokes alone. Re-reading the page also re-seeds the operation clock
     * through [loadInk].
     *
     * Three things make that safe underneath somebody's hand: it joins [inkMutations]; it stands
     * down while an ink edit is still resolving off-thread and is retried by
     * [changePendingInkEdits]; and it re-reads rather than publishes if the canvas moved while Room
     * was being read, giving up after [INK_ABSORB_ATTEMPTS] and leaving [absorbedInkGeneration]
     * alone so the next arrival tries again.
     *
     * It does not rebase the page's undo ring, whose entries are snapshots taken before the arrival.
     * An undo just after absorbing republishes a list without the pulled strokes; Room is untouched,
     * so the next absorption or page open shows them again. [acceptStoredDocument] makes the same
     * trade for text.
     */
    private fun absorbRemoteInk(pageId: String, generation: Long) {
        if (generation == absorbedInkGeneration) return
        if (openingPageId != pageId || _uiState.value.selectedPageId != pageId) return
        if ((pendingInkEditsByPage[pageId] ?: 0) > 0) {
            deferredInkAbsorption = true
            return
        }
        deferredInkAbsorption = false
        inkAbsorption?.cancel()
        inkAbsorption = viewModelScope.launch {
            repeat(INK_ABSORB_ATTEMPTS) {
                // Before the read, so a pull committing during it is absorbed by the next signal
                // rather than counted as already shown.
                val seen = remoteInkGeneration(pageId)
                val live = _strokes.value
                val rebuilt = inkMutations.withLock { loadInk(pageId) }
                if (openingPageId != pageId) return@launch
                if ((pendingInkEditsByPage[pageId] ?: 0) > 0) {
                    deferredInkAbsorption = true
                    return@launch
                }
                if (_strokes.value !== live) return@repeat
                _strokes.value = withContext(inkDispatcher) { rebuilt.keepingProjectionsOf(live) }
                absorbedInkGeneration = seen
                return@launch
            }
        }
    }

    fun showCompactPane(pane: CompactPane) {
        _compactPane.value = pane
    }

    fun toggleNavigation() {
        if (_navigationVisible.value) {
            _navigationVisible.value = false
        } else {
            _notebookRailVisible.value = true
            _navigationVisible.value = true
        }
    }

    fun hideNotebookRail() {
        _notebookRailVisible.value = false
    }

    fun hideNavigation() {
        // The next explicit reveal starts from the complete navigation, not its previously
        // collapsed intermediate state.
        _notebookRailVisible.value = true
        _navigationVisible.value = false
    }

    fun toggleNotebookExpanded(notebookId: String, expanded: Boolean) {
        viewModelScope.launch { repository.setNotebookExpanded(notebookId, expanded) }
    }

    // --- content search ---------------------------------------------------------------------------
    //
    // The panel owns the query; this owns what the query needs: the notebook to search, the open
    // page's live text, and where a result leads.

    private val searchIndex = ContentSearchIndex(repository)

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    /**
     * The current query's results.
     *
     * `transformLatest` rather than a `debounce` operator, so the wait and the work share one
     * cancellable block: a keystroke arriving mid-search abandons that search instead of letting it
     * finish and race the next one. Previous results stay on screen while a new query is typed.
     */
    val contentSearch: StateFlow<ContentSearchState> = _searchQuery
        .transformLatest { query ->
            if (query.isBlank()) {
                lastResults = null
                emit(ContentSearchState())
                return@transformLatest
            }
            // Before the wait, not after it: the panel's field renders from this state, so a
            // keystroke that only reached the UI 180ms later would fight the keyboard. The previous
            // query's results ride along until the new ones land.
            emit(ContentSearchState(query = query, running = true, results = lastResults))
            delay(SEARCH_DEBOUNCE_MS)

            // The picture version is collected here rather than combined with the query upstream.
            // A picture finishing is a reason to re-run the query, but `combine` conflates, so three
            // keystrokes in a row became one emission and the field stopped reporting what was
            // typed. Collecting inside the block leaves the keystroke path alone, and
            // `transformLatest` cancels this collector on the next keystroke.
            val imageVersions = imageText?.version ?: MutableStateFlow(0L)
            val inkVersions = inkText?.version ?: MutableStateFlow(0L)
            val versions = combine(
                imageVersions,
                inkVersions,
                repository.observeInkTextStamps(),
            ) { _, _, _ -> Unit }
            versions.collect {
                // Read on the main thread, where the block map is written, and matched off it.
                val live = liveContentUnits()
                val livePictures = liveImagePlacements()
                val notebookId = notebookIdOfSelectedSection()
                val outcome = if (notebookId == null) {
                    ContentSearchOutcome(ContentSearchResults(query), emptySet())
                } else {
                    withContext(Dispatchers.Default) {
                        searchIndex.search(
                            notebookId = notebookId,
                            query = query,
                            livePageId = _uiState.value.selectedPageId,
                            liveUnits = live,
                            liveImages = livePictures,
                            liveInkLayout = inkPageLayout(_uiState.value.tables),
                        )
                    }
                }
                lastResults = outcome.results
                emit(ContentSearchState(query = query, results = outcome.results))
                // After the results, never before them: reading pictures is slow and a search must
                // not wait on it. The index has just decoded every page, so this list is free.
                imageText?.request(outcome.pictures)
                inkText?.request(outcome.inkPages)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ContentSearchState())

    /** Whether the Content pane is up, which is the only time a picture shows its search matches. */
    private val contentPanelOpen = MutableStateFlow(false)

    fun setContentPanelOpen(open: Boolean) {
        contentPanelOpen.value = open
    }

    private val pictureHighlighter = PictureTextHighlighter(repository)

    private val indexedPictures: StateFlow<Long> = imageText?.version ?: MutableStateFlow(0L)

    /** The pictures on the open page, by attachment id. */
    private val openPagePictures: Flow<Set<String>> = _uiState
        .map { state -> state.images.mapTo(mutableSetOf()) { it.attachmentId } }
        .distinctUntilChanged()

    /**
     * Where the current search lands on the open page's pictures, by attachment id.
     *
     * Costs nothing until the pane is open with a query in it. After that a keystroke runs the
     * matcher over the lines of this one page, from memory: the wait is the panel's own, so the boxes
     * and the list change together, and the database is asked only when the page's pictures change or
     * the indexer writes something new.
     */
    val pictureHighlights: StateFlow<Map<String, PictureHighlight>> = combine(
        combine(_searchQuery, contentPanelOpen) { query, open -> if (open) query.trim() else "" }
            .distinctUntilChanged()
            .transformLatest { query ->
                if (query.isNotEmpty()) delay(SEARCH_DEBOUNCE_MS)
                emit(query)
            },
        openPagePictures,
        indexedPictures,
    ) { query, pictures, version -> Triple(query, pictures, version) }
        .mapLatest { (query, pictures, version) ->
            if (query.isEmpty() || pictures.isEmpty()) {
                emptyMap()
            } else {
                withContext(Dispatchers.Default) {
                    pictureHighlighter.forQuery(pictures, query, version)
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** How far reading this notebook's pictures has got, for the Content and Integrated AI panes. */
    val imageTextProgress: StateFlow<ImageTextProgress> =
        imageText?.progress ?: MutableStateFlow(ImageTextProgress(enabled = false))

    /**
     * How many pictures on this device currently hold a reading.
     *
     * Counted from the indexer's version rather than kept in step by hand, and only while something
     * collects it. `mapLatest` collapses a pass's burst of bumps into one `COUNT`.
     */
    val picturesRead: StateFlow<Int> = (imageText?.version ?: MutableStateFlow(0L))
        .mapLatest { imageText?.readCount() ?: 0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun setImageTextEnabled(enabled: Boolean) {
        viewModelScope.launch { imageText?.setEnabled(enabled) }
    }

    /** Throws away every reading; the next query reads them again. Pictures are untouched. */
    fun rebuildImageText() {
        viewModelScope.launch { imageText?.clear() }
    }

    /** Whether an accessibility service is on, which is when the open page is worth reading. */
    private val describingPage = MutableStateFlow(false)

    /**
     * Turns on reading the open page's pictures and handwriting as it is shown, for a screen reader
     * to describe them. Off, both are read only when a search asks, as they always were: a reading
     * costs a hundred searches, and nobody else hears the result.
     */
    fun setDescribingPage(on: Boolean) {
        describingPage.value = on
    }

    /**
     * The text read out of each picture on the open page, by attachment id — what a screen reader
     * says for it. Pictures with no reading yet, or nothing legible in them, are absent.
     *
     * Re-run on the indexer's version, so a picture's description arrives when its reading does.
     * That is also when a page whose request was dropped asks again: a pass already running ignores
     * new requests, and the bump that ends it is the next chance.
     */
    val pictureText: StateFlow<Map<String, String>> = combine(
        openPagePictures,
        describingPage,
        imageText?.version ?: MutableStateFlow(0L),
    ) { ids, describing, _ -> ids to describing }
        .mapLatest { (ids, describing) ->
            if (ids.isEmpty()) return@mapLatest emptyMap()
            if (describing) imageText?.request(ids)
            repository.imageTextFor(ids)
                .filterValues { it.status == ImageTextStatus.Read && it.text.isNotBlank() }
                .mapValues { it.value.text }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val spellingEnabled = spelling?.enabled ?: MutableStateFlow(false)
    private val openInkPage = _uiState.map { state ->
        state.selectedPageId?.let { InkTextPageRequest(it, inkPageLayout(state.tables)) }
    }.distinctUntilChanged()

    private data class OpenInkReading(val page: InkTextPageRequest, val regions: List<InkTextRegion>?)

    // A stopped editor releases its last emission as well as its in-flight OCR.
    private val editorInkSharing = SharingStarted.WhileSubscribed(replayExpirationMillis = 0)

    private val openInkReading = combine(openInkPage, describingPage, spellingEnabled) { page, describing, checking ->
        Triple(page, describing && !checking, checking)
    }.distinctUntilChanged().flatMapLatest { (page, describing, checking) ->
        if (page == null) return@flatMapLatest flowOf<OpenInkReading?>(null)
        var previous: List<InkTextRegion>? = null
        val stamps = repository.observeOpenInkStamp(page.pageId)
        // If handwriting search was disabled during a screen-reader request, retry on enable.
        val updates = if (describing && inkText != null) {
            combine(stamps, inkText.version) { stamp, _ -> stamp }
        } else stamps
        updates.transformLatest { stamp ->
            val compatible = stamp.engine == InkTextIndexer.ENGINE && stamp.layoutHash == page.layout.hash
            if (compatible && stamp.status != InkTextStatus.Stale) {
                val row = repository.lastInkReading(page.pageId)
                // If it changed between the stamp and row queries, Room will emit its new stamp.
                if (row == null || row.engine != stamp.engine || row.layoutHash != stamp.layoutHash ||
                    row.updatedAt != stamp.updatedAt || row.status != stamp.status) return@transformLatest
                val regions = if (row.status == InkTextStatus.Read) InkTextRegionsCodec.decode(row.regionsJson)
                    else emptyList()
                previous = regions
                emit(OpenInkReading(page, regions))
            } else {
                // Null signals a pending reading. Keep valid marks while the changed strokes settle.
                emit(OpenInkReading(page, if (previous != null || compatible) null else emptyList()))
                if (inkText == null || (!checking && !describing)) return@transformLatest
                strokes.debounce(INK_DESCRIBE_SETTLE_MS).first()
                if (!checking) {
                    inkText.request(listOf(page))
                    return@transformLatest
                }
                val regions = try {
                    inkText.readForEditor(page, previous.orEmpty())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w("HandwritingSpelling", "Could not read the open page", error)
                    return@transformLatest
                }
                if (repository.inkTextGeneration(page.pageId) == stamp.generation) {
                    previous = regions
                    emit(OpenInkReading(page, regions))
                }
            }
        }.onStart { emit(OpenInkReading(page, null)) }
    }.stateIn(viewModelScope, editorInkSharing, null)

    val inkDescriptions = openInkReading.map { it?.regions.orEmpty().filter { r -> r.text.isNotBlank() } }
        .stateIn(viewModelScope, editorInkSharing, emptyList())

    // Keep the last settled reading while Room invalidates and rebuilds this page. An empty
    // completed reading, a page/layout switch, or switching spelling off drops the old marks.
    private val checkedInk = combine(openInkReading, spellingEnabled) { reading, enabled ->
        reading.takeIf { enabled }
    }.runningFold(null as OpenInkReading?) { previous, next ->
        if (next != null && next.regions == null && previous?.page == next.page) previous else next
    }.distinctUntilChanged()

    private val spellingPage = combine(openInkPage, spellingEnabled) { page, enabled ->
        page?.pageId?.takeIf { enabled }
    }.distinctUntilChanged().map { id -> id?.let { spelling?.Page(it) } }

    /** Flagged words, and every stroke the reading they came from covered. */
    private data class FlaggedInk(val issues: List<SpellingIssue>, val read: Set<String>)

    private val flaggedInk = combine(checkedInk, spellingPage, spelling?.revision ?: MutableStateFlow(0L)) {
        reading, cache, _ -> reading to cache
    }.mapLatest { (reading, cache) ->
        if (cache == null || reading == null || cache.pageId != reading.page.pageId) FlaggedInk(emptyList(), emptySet())
        else withContext(inkDispatcher) {
            val regions = reading.regions.orEmpty()
            FlaggedInk(
                cache.misspellings(regions.flatMap { it.words }).map { SpellingIssue(cache.pageId, it) },
                regions.flatMapTo(HashSet()) { it.strokeIds },
            )
        }
    }

    val spellingIssues: StateFlow<List<SpellingIssue>> = combine(
        flaggedInk, inkReadyPageId, spellingEnabled,
    ) { flagged, ready, enabled ->
        flagged.takeIf { enabled && ready != null && it.issues.firstOrNull()?.pageId == ready }
    }.flatMapLatest { flagged ->
        if (flagged == null) return@flatMapLatest flowOf(emptyList())
        val marks = withContext(inkDispatcher) { LiveSpellingMarks(flagged.issues, strokes.value, flagged.read) }
        strokes.mapLatest { live -> withContext(inkDispatcher) { marks.visible(live) } }
    }.stateIn(viewModelScope, editorInkSharing, emptyList())

    fun setSpellingEnabled(enabled: Boolean) { spelling?.setEnabled(enabled) }
    fun dismissSpelling(issue: SpellingIssue, all: Boolean) {
        val spelling = spelling ?: return
        // Adding a word rewrites the personal dictionary's file.
        if (issue in spellingIssues.value) viewModelScope.launch(dictionaryEdits) { spelling.dismiss(issue, all) }
    }

    /**
     * Edits rewrite the personal dictionary's file. One at a time, in the order asked, so an Undo
     * cannot run ahead of the removal it undoes.
     */
    private val dictionaryEdits = Dispatchers.IO.limitedParallelism(1)

    /** The words the writer added to the spelling dictionary, in order; null until they are read. */
    val personalWords: StateFlow<List<String>?> = (spelling?.revision ?: flowOf(0L))
        .mapLatest { withContext(dictionaryEdits) { spelling?.personalWords().orEmpty() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun removePersonalWords(words: Collection<String>) {
        val spelling = spelling ?: return
        viewModelScope.launch(dictionaryEdits) { spelling.removePersonalWords(words) }
    }

    fun addPersonalWords(words: Collection<String>) {
        val spelling = spelling ?: return
        viewModelScope.launch(dictionaryEdits) { spelling.addPersonalWords(words) }
    }

    suspend fun spellingSuggestions(issue: SpellingIssue): List<String> = withContext(inkDispatcher) {
        spelling?.suggestions(issue.word.text).orEmpty()
    }

    val inkTextProgress: StateFlow<InkTextProgress> =
        inkText?.progress ?: MutableStateFlow(InkTextProgress(enabled = false))

    val pagesWithHandwritingText: StateFlow<Int> = combine(
        inkText?.version ?: MutableStateFlow(0L),
        repository.observeInkTextStamps(),
    ) { _, _ -> inkText?.readCount() ?: 0 }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun setInkTextEnabled(enabled: Boolean) {
        viewModelScope.launch { inkText?.setEnabled(enabled) }
    }

    fun rebuildInkText() {
        viewModelScope.launch { inkText?.clear() }
    }

    /**
     * The last completed search, shown while the next one is being typed. Held outside the flow
     * because `transformLatest` discards its previous emissions with the collector it cancelled.
     */
    private var lastResults: ContentSearchResults? = null

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    /**
     * The open page's searchable text, taken from the editors rather than from storage.
     *
     * Autosave is 400ms behind the keyboard, so the stored copy of this page is the one thing in
     * the notebook that can be out of date. Everything else comes from [ContentSearchIndex].
     */
    private fun liveContentUnits(): List<ContentUnit> {
        val state = _uiState.value
        val pageId = state.selectedPageId ?: return emptyList()
        val sectionId = state.selectedSectionId ?: return emptyList()
        val units = mutableListOf<ContentUnit>()
        titleUnit(pageId, sectionId, state.title)?.let(units::add)
        state.outlines.forEach { box ->
            // A missing entry is "content not known" here exactly as it is in [persist]: a container
            // whose editor has not reported yet contributes nothing rather than an empty box.
            blocksById[box.id]?.let { blocks ->
                units += blockUnits(pageId, sectionId, ContentKind.Text, box.id, blocks = blocks)
            }
        }
        state.tables.forEach { table ->
            table.contentCellIds().forEach { cellId ->
                blocksById[cellId]?.let { blocks ->
                    units += blockUnits(pageId, sectionId, ContentKind.Cell, cellId, table.id, blocks)
                }
            }
        }
        return units
    }

    /**
     * The open page's pictures, for the same reason [liveContentUnits] exists — one pasted a moment
     * ago is not in the stored document yet. Deduplicated to one placement per picture, since the
     * same screenshot on an earlier page reads once for both.
     */
    private fun liveImagePlacements(): List<ImagePlacement> {
        val state = _uiState.value
        val pageId = state.selectedPageId ?: return emptyList()
        val sectionId = state.selectedSectionId ?: return emptyList()
        return state.images.distinctBy { it.attachmentId }.map { image ->
            ImagePlacement(pageId, sectionId, image.id, image.attachmentId)
        }
    }

    /** Which notebook the open section belongs to — the scope of a search. */
    private fun notebookIdOfSelectedSection(): String? {
        val sectionId = _uiState.value.selectedSectionId ?: return null
        return _uiState.value.tree
            .firstOrNull { notebook -> notebook.liveSections.any { it.id == sectionId } }
            ?.notebook
            ?.id
    }

    private val _reveal = MutableStateFlow<ContentReveal?>(null)

    /** The hit the canvas has been asked to show, until it has shown it. */
    val reveal: StateFlow<ContentReveal?> = _reveal.asStateFlow()

    private val _canvasScrollTarget = MutableStateFlow<CanvasScrollTarget?>(null)

    /** Where the canvas has been asked to scroll to, until it has. */
    val canvasScrollTarget: StateFlow<CanvasScrollTarget?> = _canvasScrollTarget.asStateFlow()

    fun onCanvasScrollTargetHandled() {
        _canvasScrollTarget.value = null
    }

    /**
     * Goes to a hit: its section, its page, and then the box that holds it.
     *
     * The reveal is set first and outlives the page load: it is a standing request that `EditorPane`
     * picks up once that page is open and the container it names has been laid out.
     */
    fun openSearchHit(hit: ContentHit) {
        val unit = hit.unit
        val attachmentId = unit.attachmentId
        if (unit.kind != ContentKind.Image || attachmentId == null) {
            goToHit(hit, highlight = null)
            return
        }
        // Looked up before the reveal is set, because it decides where the reveal scrolls to: the
        // line, which on a long screenshot is pages below the picture's corner. One row by primary
        // key, so this is not a wait anyone can see.
        viewModelScope.launch {
            val highlight = pictureHighlighter.forLine(
                attachmentId = attachmentId,
                lineIndex = unit.blockIndex,
                spans = hit.spans,
                indexerVersion = indexedPictures.value,
            )
            goToHit(hit, highlight)
        }
    }

    private fun goToHit(hit: ContentHit, highlight: PictureHighlight?) {
        val unit = hit.unit
        _reveal.value = ContentReveal(
            pageId = unit.pageId,
            kind = unit.kind,
            boxId = unit.boxId,
            tableId = unit.tableId,
            start = hit.editorStart,
            end = hit.editorEnd,
            inkStrokeIds = unit.inkStrokeIds,
            inkBounds = unit.inkBounds,
            imageHighlight = highlight,
        )
        val state = _uiState.value
        when {
            state.selectedPageId == unit.pageId -> _compactPane.value = CompactPane.Editor
            state.selectedSectionId == unit.sectionId -> openPage(unit.pageId)
            else -> {
                selectSection(unit.sectionId)
                // Set after the switch: `selectSection` hands the choice of page to the pages flow,
                // which cannot have emitted yet. Clearing it there instead would delete the request
                // this line is making.
                pendingPageId = unit.pageId
            }
        }
    }

    /** Called by the canvas once it has scrolled to a hit and put the caret on it. */
    fun onRevealHandled() {
        _reveal.value = null
    }

    // --- outlines ------------------------------------------------------------------------------

    fun initialBlocksFor(outlineId: String): List<Block> =
        blocksById[outlineId] ?: listOf(Block.empty())

    /**
     * Creates a container where the user tapped empty canvas. This is what makes a page a canvas
     * rather than a document: text goes where you put it.
     */
    fun createOutline(x: Float, y: Float): String {
        val id = newId()
        blocksById[id] = listOf(Block.empty())
        _uiState.value = _uiState.value.copy(
            outlines = _uiState.value.outlines + OutlineBox(
                id = id,
                x = x.coerceAtLeast(0f),
                y = y.coerceAtLeast(0f),
                width = Outline.Text.DEFAULT_WIDTH,
            ),
        )
        return id
    }

    fun moveOutline(outlineId: String, x: Float, y: Float) {
        _uiState.value = _uiState.value.copy(
            outlines = _uiState.value.outlines.map {
                if (it.id == outlineId) it.copy(x = x.coerceAtLeast(0f), y = y.coerceAtLeast(0f)) else it
            },
        )
        edits.tryEmit(Unit)
    }

    fun resizeOutline(outlineId: String, width: Float) {
        _uiState.value = _uiState.value.copy(
            outlines = _uiState.value.outlines.map {
                if (it.id == outlineId) it.copy(width = width.coerceIn(MIN_OUTLINE_WIDTH, MAX_OUTLINE_WIDTH)) else it
            },
        )
        edits.tryEmit(Unit)
    }

    fun setOutlineMinHeight(outlineId: String, minHeight: Float) {
        _uiState.value = _uiState.value.copy(
            outlines = _uiState.value.outlines.map {
                if (it.id == outlineId) it.copy(minHeight = minHeight.coerceIn(0f, MAX_OUTLINE_HEIGHT)) else it
            },
        )
        edits.tryEmit(Unit)
    }

    /**
     * Deletes containers outright — the TextBox toolkit's Delete.
     *
     * The "last container always survives" rule in [onOutlineBlurred] does not apply: that sweeps up
     * boxes nobody asked for, whereas this is a box someone asked to be rid of, and the next tap
     * with the text tool armed makes another.
     */
    fun deleteOutlines(outlineIds: Set<String>) {
        if (outlineIds.isEmpty()) return
        editTexts(outlineIds) { outlines ->
            outlineIds.forEach(blocksById::remove)
            outlines.filterNot { it.id in outlineIds }
        }
    }

    /**
     * Puts one container on the shared clipboard, text and all.
     *
     * The text toolkit acts on the focused container. Mixed canvas selections instead carry text
     * IDs through [copySelection].
     */
    fun copyOutline(outlineId: String) {
        val box = _uiState.value.outlines.firstOrNull { it.id == outlineId } ?: return
        val blocks = blocksById[outlineId].orEmpty()
        if (blocks.all { it.text.isBlank() }) return
        clipboard = CanvasClipboard(
            texts = listOf(
                Outline.Text(
                    id = box.id,
                    x = box.x,
                    y = box.y,
                    width = box.width,
                    minHeight = box.minHeight,
                    blocks = blocks,
                    groupId = box.groupId,
                ),
            ),
        )
        systemClipboard?.markInternalCopy()
        publishClipboard()
    }

    /**
     * Asks the system clipboard again whether it holds anything — on its change listener, and when
     * the app comes back to the front, since Android tells only the app in focus of a change.
     */
    fun refreshClipboard() {
        systemClipboardHasContent = systemClipboard?.hasContent() == true
        publishClipboard()
    }

    /** Whether a paste puts down what was copied here rather than what another app copied since. */
    private fun pastesOwnCopy(): Boolean = !clipboard.isEmpty && systemClipboard?.ownsInternalCopy() != false

    private fun publishClipboard() {
        _hasClipboard.value = pastesOwnCopy() || systemClipboardHasContent
    }

    /**
     * The one door every structural text edit goes through: page guard, both halves of the state,
     * history, autosave. `editShapes`' counterpart.
     *
     * [touched] names the containers whose blocks this edit adds, removes or replaces, which keeps
     * the history entry from reaching sideways into text that was only being typed in. Geometry is
     * snapshotted whole, which is safe because typing never moves a box.
     */
    private inline fun editTexts(
        touched: Set<String>,
        change: (List<OutlineBox>) -> List<OutlineBox>,
    ) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val state = _uiState.value
        val before = state.outlines
        // Read before the change runs, because a caller is entitled to rewrite `blocksById`
        // inside it — which is how a delete takes the text with the box.
        val blocksBefore = touched.associateWith { blocksById[it] }
        val after = change(before).onPage()
        if (after == before && touched.all { blocksById[it] == blocksBefore[it] }) return

        _uiState.value = state.copy(outlines = after, pageRevision = state.pageRevision + 1)
        pushHistory(
            pageId,
            CanvasHistoryEntry.Texts(
                before = before,
                after = after,
                blocksBefore = blocksBefore,
                // Read after the change, so a caller that rewrote `blocksById` inside [change]
                // is recorded by what it left behind rather than by what it promised.
                blocksAfter = touched.associateWith { blocksById[it] },
            ),
        )
        edits.tryEmit(Unit)
    }

    /**
     * Discards a container the user tapped into but never typed in, so clicking around the page
     * does not litter it with empty boxes. The last remaining container always survives.
     */
    fun onOutlineBlurred(outlineId: String) {
        // Containers only. The block map also holds table cells, and a blank cell would otherwise
        // be swept away here, leaving the grid with a hole the next save would write out.
        if (_uiState.value.outlines.none { it.id == outlineId }) return
        // No recorded content means "unknown", not "empty" — an absent entry must never be
        // grounds for deleting a container, since `emptyList().all { }` is vacuously true.
        val blocks = blocksById[outlineId] ?: return
        if (blocks.isEmpty()) return
        val isEmpty = blocks.all { it.text.isBlank() }
        if (!isEmpty || _uiState.value.outlines.size <= 1) return

        blocksById.remove(outlineId)
        _uiState.value = _uiState.value.copy(
            outlines = _uiState.value.outlines.filterNot { it.id == outlineId },
        )
        // A box tapped into and abandoned takes its typing with it: what was typed and deleted
        // again is no step anyone would undo.
        discardTextHistory(setOf(outlineId))
        edits.tryEmit(Unit)
    }

    fun onBlocksChanged(outlineId: String, blocks: List<Block>) {
        blocksById[outlineId] = blocks
        edits.tryEmit(Unit)
    }

    /**
     * Runs [body]'s text edits as one step of Undo: the words selected together, formatted or typed
     * at once across a box or a table's cells.
     */
    fun asOneTextStep(body: () -> Unit) {
        val pageId = _uiState.value.selectedPageId ?: return body()
        asOneAction(pageId, body)
    }

    /** One change an editor made to [outlineId]'s text, as an undo step of the open page. */
    fun onTextEdited(outlineId: String, edit: TextEdit) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        recordText(pageId, TextHistoryChange(outlineId, edit.before, edit.after, edit.selectionBefore, edit.selectionAfter),
            edit.keystroke, edit.composing)
    }

    /**
     * [change], made on [pageId], as an undo step. A [keystroke] joins the typing step before it
     * when it carries on where that one stopped ([TypingRun]); while an input method is composing,
     * each change to what it composes joins it too.
     */
    private fun recordText(pageId: String, change: TextHistoryChange, keystroke: Keystroke?, composing: Boolean) {
        val history = canvasHistoryByPage.getOrPut(pageId, ::PageCanvasHistory)
        val last = history.undo.lastOrNull() as? CanvasHistoryEntry.Text
        val run = typingRun
        val joined = last?.change?.takeIf {
            historyGroup == null && keystroke != null && run != null && run.outlineId == change.outlineId &&
                it.outlineId == change.outlineId &&
                (composing || keystroke.joinable && keystroke.deleting == run.deleting &&
                    run.caret == change.selectionBefore)
        }
        if (joined == null) {
            pushHistory(pageId, CanvasHistoryEntry.Text(change))
        } else {
            history.undo[history.undo.lastIndex] =
                CanvasHistoryEntry.Text(joined.copy(after = change.after, selectionAfter = change.selectionAfter))
            history.redo.clear()
            if (_uiState.value.selectedPageId == pageId) publishCanvasUndoState(pageId)
        }
        typingRun = keystroke?.let { TypingRun(change.outlineId, it.deleting, change.selectionAfter) }
    }

    /** Whether [id] is a text container or a table cell with text on the open page. */
    private fun holdsText(id: String): Boolean {
        val state = _uiState.value
        return state.outlines.any { it.id == id } || state.tables.any { id in it.contentCellIds() }
    }

    /** Takes [ids]' text steps out of the open page's history: their containers are gone for good. */
    private fun discardTextHistory(ids: Set<String>) {
        val history = _uiState.value.selectedPageId?.let(canvasHistoryByPage::get) ?: return
        fun CanvasHistoryEntry.names() = this is CanvasHistoryEntry.Text && change.outlineId in ids
        history.undo.removeAll { it.names() }
        history.redo.removeAll { it.names() }
        if (typingRun?.outlineId in ids) typingRun = null
        publishCanvasUndoState()
    }

    fun onSelectionChanged(state: SelectionState) {
        _selection.value = state
    }

    fun send(command: FormatCommand) {
        _commands.tryEmit(command)
    }

    /**
     * Shows a font or size picked with nothing focused, so the ribbon reflects the choice.
     *
     * The readout only: the editor arms the mark itself for whatever is typed next, and text typed
     * against existing writing inherits from it. Moving the app-wide default is its own gesture —
     * see [setDefaultFont].
     */
    fun onMarkArmed(mark: Mark) {
        _selection.value = _selection.value.let { state ->
            state.copy(
                marks = state.marks.filterNot { it.sameKindAs(mark) }.toSet() + mark,
                fontSize = (mark as? Mark.FontSize)?.sp ?: state.fontSize,
                fontFamily = (mark as? Mark.FontFamily)?.name ?: state.fontFamily,
            )
        }
    }

    /**
     * Makes a font or size the one new writing starts in — the ribbon's press-and-hold.
     *
     * Reaches only text with nothing to inherit from: a fresh container, or a page opened later.
     * Existing writing is never restyled, which is why this is a preference and not a document
     * property — see [com.vivenotes.data.EditorDefaults].
     */
    fun setDefaultFont(mark: Mark) {
        viewModelScope.launch {
            when (mark) {
                is Mark.FontFamily -> editorDefaultsStore.setFontFamily(mark.name)
                is Mark.FontSize -> editorDefaultsStore.setFontSize(mark.sp)
                else -> return@launch
            }
            _commands.tryEmit(FormatCommand.RestoreTextFocus)
        }
    }

    // --- view ----------------------------------------------------------------------------------

    fun setRuleLines(rule: RuleLines) = updatePageStyle { it.copy(ruleLines = rule) }

    /**
     * Makes a ruling the one new pages start on — the Paper menu's press-and-hold.
     *
     * The open page is left as it is, and so is every other page: the default is copied into a page
     * only when [addPage] creates it.
     */
    fun setDefaultRuleLines(rule: RuleLines) {
        viewModelScope.launch { editorDefaultsStore.setRuleLines(rule) }
    }

    /** The ink the Document tab's Highlight button lays next — not the Draw highlighter's colour. */
    fun setTextHighlight(argb: Int) {
        viewModelScope.launch { editorDefaultsStore.setHighlight(argb) }
    }

    /** Null restores the theme's canvas colour rather than painting a light page dark. */
    fun setPageColor(argb: Int?) = updatePageStyle { it.copy(backgroundArgb = argb) }

    /**
     * Choosing Custom seeds the dimensions from the size being left behind, so the Width and Height
     * fields open on the page the user is already looking at rather than on a guess.
     */
    fun setPaperSize(paper: PaperSize) = updatePageStyle { style ->
        val seeded = if (paper == PaperSize.Custom && style.customPaper == null) {
            style.paperInches ?: PaperDimensions.DEFAULT
        } else {
            style.customPaper
        }
        style.copy(paper = paper, customPaper = seeded)
    }

    fun setCustomPaper(dimensions: PaperDimensions) =
        updatePageStyle { it.copy(paper = PaperSize.Custom, customPaper = dimensions) }

    fun setMargins(margins: PrintMargins) = updatePageStyle { it.copy(margins = margins) }

    fun setOrientation(orientation: Orientation) = updatePageStyle { it.copy(orientation = orientation) }

    fun setHideTitle(hidden: Boolean) = updatePageStyle { it.copy(hideTitle = hidden) }

    /**
     * Page appearance is part of the document, so a change goes through the same autosave path as
     * typing rather than being written immediately — switching pages mid-change still persists it.
     */
    private fun updatePageStyle(block: (PageStyle) -> PageStyle) {
        if (_uiState.value.selectedPageId == null) return
        val updated = block(_uiState.value.pageStyle)
        if (updated == _uiState.value.pageStyle) return
        _uiState.value = _uiState.value.copy(pageStyle = updated)
        edits.tryEmit(Unit)
    }

    fun setZoom(zoom: Float) {
        val clamped = zoom.coerceIn(ViewSettings.MIN_ZOOM, ViewSettings.MAX_ZOOM)
        liveZoom.value = clamped
        viewModelScope.launch { viewSettingsStore.setZoom(clamped) }
    }

    /**
     * One sample of a pinch — see [liveZoom].
     *
     * Deliberately does not write. The gesture is a hundred of these and one decision, and the
     * decision is [commitZoom].
     */
    fun pinchZoom(zoom: Float) {
        liveZoom.value = zoom.coerceIn(ViewSettings.MIN_ZOOM, ViewSettings.MAX_ZOOM)
    }

    /** The fingers came off: remember where they left it. */
    fun commitZoom() {
        val zoom = liveZoom.value ?: return
        viewModelScope.launch { viewSettingsStore.setZoom(zoom) }
    }

    fun zoomIn() = setZoom(ViewSettings.zoomStepUp(viewSettings.value.zoom))

    fun zoomOut() = setZoom(ViewSettings.zoomStepDown(viewSettings.value.zoom))

    /**
     * Fits the page's width to the window.
     *
     * The two widths are known only where the canvas is laid out, so the canvas reports them and the
     * ribbon stays ignorant of geometry. They are held outside [uiState] because they change with
     * every layout pass and nothing renders from them.
     */
    fun zoomToPageWidth() {
        val (viewport, content) = canvasWidths
        ViewSettings.fitZoom(viewport, content)?.let(::setZoom)
    }

    fun onCanvasMeasured(viewportWidthDp: Float, contentWidthDp: Float) {
        canvasWidths = viewportWidthDp to contentWidthDp
    }

    fun setTabsLayout(layout: TabsLayout) {
        viewModelScope.launch { viewSettingsStore.setTabsLayout(layout) }
    }

    /**
     * Pins the canvas light or dark, independently of the app's own theme — OneNote lets a light
     * page sit inside a dark shell. The caller passes what the canvas should become, because until
     * this is used the canvas simply follows the theme and only the UI knows what that resolved to.
     */
    fun setCanvasDark(dark: Boolean) {
        viewModelScope.launch { viewSettingsStore.setCanvasDark(dark) }
    }

    /**
     * Turns pasted-video thumbnails on or off for this device — [ViewSettings.linkPreviews].
     *
     * Off is not only a visual choice: with no preview the app never fetches from YouTube's image
     * host, which is the one outbound request it makes to somewhere the user did not configure.
     */
    fun setLinkPreviews(enabled: Boolean) {
        viewModelScope.launch { viewSettingsStore.setLinkPreviews(enabled) }
    }

    // --- draw ----------------------------------------------------------------------------------

    /**
     * Rebuilds one page from its live stroke rows and active replay operations, off the main thread
     * and across every core, reporting each part as it becomes showable.
     *
     * Decoding is the expensive half and is perfectly parallel, so it is split into fixed-size chunks
     * and awaited in row order — later strokes sit on top of earlier ones, so an out-of-order prefix
     * would show ink stacked wrongly and then rearrange itself.
     *
     * [onPartial] is called only when the page's operations allow a prefix to be shown at all — see
     * `InkPageLoader.load`. It is always safe to ignore; the return value is the whole page.
     */
    private suspend fun loadInk(
        pageId: String,
        onPartial: (List<PageStroke>) -> Unit = {},
    ): List<PageStroke> {
        val loaded = inkPageLoader.load(pageId, onPartial = onPartial)
        lastInkOperationAt = maxOf(
            lastInkOperationAt,
            loaded.latestOperationAt,
        )
        // Opening a page is where the replay that proves a stroke has nothing left already ran, so
        // it is where rubbed-out ink is collected. See [NotesRepository.collectErasedAwayStrokes];
        // it is a tombstone, so a page only pays once.
        repository.collectErasedAwayStrokes(loaded.erasedAway)
        return loaded.strokes
    }

    fun selectTool(tool: DrawTool) {
        // Text is the one tool that wants the caret and the IME; every other one — including
        // nothing at all — takes the page's gestures and should put them away first.
        if (tool != DrawTool.Text) _commands.tryEmit(FormatCommand.DeactivateTextInput)
        // And the same for what is selected on the page: selecting any other tool clears the object
        // selection. Only on an actual change — re-tapping the tool already in hand would otherwise
        // make the armed button feel like a reset.
        if (tool != _tool.value) _commands.tryEmit(FormatCommand.ClearCanvasSelection)
        // Picking up anything else drops the formula that was waiting to be placed: it is content
        // held in the hand, not a setting, so leaving it would place a formula composed minutes ago
        // the next time the user came back to ƒ.
        if (tool != DrawTool.Equation) _pendingEquation.value = null
        if (tool is DrawTool.Pen) lastPen = tool.index
        _tool.value = tool
    }

    fun setDrawWithFinger(enabled: Boolean) {
        viewModelScope.launch { penSettingsStore.setDrawWithFinger(enabled) }
    }

    fun setStylusButtons(map: StylusButtonMap) {
        viewModelScope.launch { penSettingsStore.setStylusButtons(map) }
    }

    /**
     * The keys learned for this tablet's pen — [StylusKeys]. `Eagerly` for the reason [stylusButtons]
     * is: dispatch reads it synchronously.
     */
    val stylusKeys: StateFlow<StylusKeys> = penSettingsStore.stylusKeys
        .stateIn(viewModelScope, SharingStarted.Eagerly, StylusKeys())

    /** Which row's gear is open and waiting for the pen's key; see [captureStylusKey]. */
    private val _capturingStylusKey = MutableStateFlow<StylusPress?>(null)
    val capturingStylusKey: StateFlow<StylusPress?> = _capturingStylusKey.asStateFlow()

    /** Whether the last key offered while learning came from a keyboard rather than the pen. */
    private val _stylusKeyRefused = MutableStateFlow(false)
    val stylusKeyRefused: StateFlow<Boolean> = _stylusKeyRefused.asStateFlow()

    fun startStylusKeyCapture(press: StylusPress) {
        _capturingStylusKey.value = press
        _stylusKeyRefused.value = false
    }

    /**
     * Stops listening for a pen key. Given a [press], only if that row is still the one listening: a
     * row's well closing after another row's gear opened must not cancel the newer one.
     */
    fun cancelStylusKeyCapture(press: StylusPress? = null) {
        if (press != null && _capturingStylusKey.value != press) return
        _capturingStylusKey.value = null
        _stylusKeyRefused.value = false
    }

    internal fun refuseStylusKey() {
        _stylusKeyRefused.value = true
    }

    /** [press] answers to [keyCode] on this tablet from now on; learning stops. */
    internal fun learnStylusKey(press: StylusPress, keyCode: Int) {
        setStylusKey(press, keyCode)
        cancelStylusKeyCapture()
    }

    /** Learns [code] for [press], or forgets what it learned when [code] is null. */
    fun setStylusKey(press: StylusPress, code: Int?) {
        viewModelScope.launch { penSettingsStore.updateStylusKeys { it.with(press, code) } }
    }

    fun updateEraser(settings: EraserSettings) {
        viewModelScope.launch { penSettingsStore.setEraser(settings) }
    }

    fun updateLasso(settings: LassoSettings) {
        viewModelScope.launch { penSettingsStore.setLasso(settings) }
    }

    fun updateHighlighter(settings: HighlighterSettings) {
        viewModelScope.launch { penSettingsStore.setHighlighter(settings) }
    }

    fun updateShape(settings: ShapeSettings) {
        viewModelScope.launch { penSettingsStore.setShape(settings) }
    }

    fun updateTable(settings: TableSettings) {
        viewModelScope.launch { penSettingsStore.setTable(settings) }
    }

    fun updateRuler(settings: RulerSettings) {
        viewModelScope.launch { penSettingsStore.setRuler(settings) }
    }

    /**
     * Lays the ruler on the page, or picks it up.
     *
     * Not [selectTool], deliberately: a ruler is not something you draw with, it is something you
     * draw against, so it composes with whatever is in hand. Unpersisted for the reason the armed
     * tool is.
     */
    fun toggleRuler() {
        _rulerOut.value = !_rulerOut.value
    }

    /** The pen currently in hand, or null when the armed tool is not a pen. */
    fun activePen(): PenPreset? =
        (_tool.value as? DrawTool.Pen)?.let { pens.value.getOrNull(it.index) }

    /**
     * Records a finished stroke.
     *
     * Added to the in-memory list first and written second: the canvas draws from that list, and the
     * authoring view stops drawing the stroke the instant it hands it over, so waiting for the
     * database would leave a frame with the stroke on neither.
     */
    fun onStrokeFinished(stroke: Stroke) {
        val pageId = _uiState.value.selectedPageId ?: return
        // An unreadable page is never written to, and that has to include its ink.
        if (readOnlyPageId == pageId) return
        // Which tool laid the stroke down decides how it is stored, because the brush family and
        // the stabilization on the row come from the tool rather than from the geometry.
        val entity = when (val tool = _tool.value) {
            is DrawTool.Pen -> pens.value.getOrNull(tool.index)
                ?.let { InkCodec.encode(stroke, pageId, seq = 0, pen = it) }
            DrawTool.Highlighter ->
                InkCodec.encode(stroke, pageId, seq = 0, highlighter = highlighter.value)
            else -> null
        } ?: return
        val before = _strokes.value
        commitInkEdit(
            pageId = pageId,
            before = before,
            after = before + PageStroke(
                id = entity.id,
                stroke = stroke,
                brushFamily = entity.brushFamily,
                brushVersion = entity.brushVersion,
                stabilization = entity.stabilization,
                colorFollowsTheme = entity.colorFollowsTheme,
            ),
            mutation = InkHistoryMutation.AddStrokes(listOf(entity.id)),
        )
        viewModelScope.launch {
            inkMutations.withLock { repository.addStroke(entity) }
        }
    }

    // --- shapes ---------------------------------------------------------------------------------

    /**
     * Seeds a shape into the box just dragged and adds it to the document.
     *
     * A document edit rather than an ink write: a shape is an object, so it autosaves with the text
     * containers rather than going through `ink_strokes`. It is still one entry on the canvas history
     * ring, which spans both kinds.
     *
     * Selected on arrival, because the handles are how it is adjusted.
     */
    fun insertShape(
        shape: ShapeSettings,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
    ): String? {
        val pageId = _uiState.value.selectedPageId ?: return null
        if (readOnlyPageId == pageId) return null

        val segments = seedSegments(
            shape.kind, startX, startY, endX, endY,
            wallThickness = shape.wallThickness, nextId = ::newId,
        )
        if (segments.isEmpty()) return null

        val created = Outline.Shape(
            id = newId(),
            kind = shape.kind,
            segments = segments,
            borderArgb = shape.borderColorArgb,
            // Carried from the pane onto the shape, so the border keeps following the canvas after
            // it is drawn rather than freezing at whatever the page was at the time.
            borderFollowsTheme = shape.colorFollowsTheme,
            borderWidth = shape.borderWidth.toFloat(),
            lineType = shape.lineType,
            fillArgb = shape.fillArgb,
        ).withRecomputedBounds()

        editShapes { it + created }
        // Drawing one shape puts the tool down: the handles are unreachable while the tool that
        // draws new ones is still armed. Nothing armed means nothing, so the next stray tap does
        // not open a text container either.
        _tool.value = DrawTool.None
        return created.id
    }

    /**
     * Replaces a freehand stroke the user held still at the end of with a straight line object.
     *
     * Deliberately not a second entry point into [insertShape]; two things differ:
     *
     *  - The pen stays in hand. This interrupts writing, so disarming it would cost a trip back to
     *    the Draw tab for every ruled underline.
     *  - Nothing is selected, for the same reason: a tooltip raised while the pen is still down is
     *    chrome in the way of the hand holding it.
     *
     * The line takes the pen's colour, width and line type rather than the Shape tool's, because it
     * is the mark that pen was making. `colorFollowsTheme` rides across so Switch Background can
     * flip it later.
     *
     * Returns null when there is no page, no pen in hand, or the page is read-only. The caller
     * cancelled the wet stroke to get here, so null means the mark is gone.
     */
    fun straightenStrokeToLine(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
    ): String? {
        val pageId = _uiState.value.selectedPageId ?: return null
        if (readOnlyPageId == pageId) return null
        val pen = activePen() ?: return null

        val segments = seedSegments(ShapeKind.Line, startX, startY, endX, endY, nextId = ::newId)
        if (segments.isEmpty()) return null

        val created = Outline.Shape(
            id = newId(),
            kind = ShapeKind.Line,
            segments = segments,
            borderArgb = pen.colorArgb,
            borderFollowsTheme = pen.colorFollowsTheme,
            borderWidth = pen.thickness,
            lineType = pen.lineType,
            // A line has no inside. Explicit rather than defaulted.
            fillArgb = null,
        ).withRecomputedBounds()

        editShapes { it + created }
        return created.id
    }

    /**
     * Moves a shape by a delta — once per gesture, not once per frame.
     *
     * A delta composes safely, so per-frame calls were correct arithmetic but not one action: sixty
     * undo entries and sixty autosaves for one drag. Both callers report the whole travel on lift.
     */
    fun moveShape(shapeId: String, dx: Float, dy: Float) {
        moveShapes(setOf(shapeId), dx, dy)
    }

    /**
     * The lasso's half of a move: every shape it holds, in one edit.
     *
     * Not `ids.forEach(::moveShape)`: one gesture that moved three shapes then cost three presses of
     * Undo, each putting one shape where the others no longer were.
     */
    fun moveShapes(shapeIds: Set<String>, dx: Float, dy: Float) {
        if (shapeIds.isEmpty() || (dx == 0f && dy == 0f)) return
        editShapes { shapes ->
            shapes.map { if (it.id in shapeIds) it.translated(dx, dy) else it }
        }
    }

    /**
     * Scales a shape about the corner opposite the one being dragged.
     *
     * Once per gesture, not once per frame. The scale is absolute — where the finger ended up,
     * against the geometry the drag started from — so it is only correct applied to that starting
     * geometry, which is what this still holds because the drag wrote nothing in flight. Calling it
     * per frame multiplies a drag's scales into each other and the shape explodes.
     */
    fun resizeShape(shapeId: String, anchorX: Float, anchorY: Float, scaleX: Float, scaleY: Float) {
        resizeShapes(setOf(shapeId), anchorX, anchorY, scaleX, scaleY)
    }

    /** The lasso's half of a resize: every shape it holds, in one edit — see [moveShapes]. */
    fun resizeShapes(
        shapeIds: Set<String>,
        anchorX: Float,
        anchorY: Float,
        scaleX: Float,
        scaleY: Float,
    ) {
        if (shapeIds.isEmpty() || (scaleX == 1f && scaleY == 1f)) return
        editShapes { shapes ->
            shapes.map {
                if (it.id in shapeIds) it.scaledAbout(anchorX, anchorY, scaleX, scaleY) else it
            }
        }
    }

    /**
     * Moves one arm's free end along its own axis — the L's per-arm handles.
     *
     * The arm is looked up again here rather than passed in, so what is edited is an arm of the
     * shape as it stands now: an arm the shape no longer has is left alone rather than recreated.
     *
     * Absolute like [resizeShape], but it does not compound, so per-frame application would be
     * harmless. Still committed once on the lift, since a drag that wrote every frame would autosave
     * every frame.
     */
    fun resizeShapeArm(shapeId: String, segmentId: String, atEnd: Boolean, along: Float) {
        updateShapeOutline(shapeId) { shape ->
            val arm = shape.arms().firstOrNull { it.segmentId == segmentId && it.atEnd == atEnd }
            arm?.let { shape.withArm(it, along) } ?: shape
        }
    }

    /**
     * Moves one end of a line or an arrow to where the finger left it.
     *
     * The line's own resize, in place of the four corners every other kind gets: both coordinates,
     * so a drag across the line turns it rather than stretching it, and the arrow's head is
     * re-traced onto the new heading by [withEnd].
     *
     * Looked up again, and absolute but idempotent, for the reasons [resizeShapeArm] gives.
     */
    fun moveShapeEnd(shapeId: String, atEnd: Boolean, x: Float, y: Float) {
        updateShapeOutline(shapeId) { shape ->
            val end = shape.ends().firstOrNull { it.atEnd == atEnd }
            end?.let { shape.withEndOnPage(it, x, y) } ?: shape
        }
    }

    fun moveShapeVertex(shapeId: String, index: Int, x: Float, y: Float) {
        updateShapeOutline(shapeId) { it.withVertex(index, x, y) }
    }

    fun addShapeVertex(shapeId: String, segmentId: String) {
        updateShapeOutline(shapeId) { it.withAddedVertex(segmentId, ::newId) }
    }

    fun removeShapeVertex(shapeId: String, segmentId: String, atEnd: Boolean) {
        updateShapeOutline(shapeId) { it.withRemovedVertex(segmentId, atEnd) }
    }

    /**
     * Sets the border width of every selected shape — the shape half of the object toolkit.
     *
     * Not `ShapeSettings.borderWidth`, which is how the user likes to draw shapes and lives in
     * DataStore. This edits the document; one travels with the page, the other with the person.
     */
    fun setShapeBorderWidth(shapeIds: Set<String>, width: Float) {
        if (shapeIds.isEmpty()) return
        val clamped = width.coerceIn(
            ShapeSettings.MIN_BORDER_WIDTH.toFloat(),
            ShapeSettings.MAX_BORDER_WIDTH.toFloat(),
        )
        // The slider reports every step it passes through, so the run of them is one action to undo.
        editShapes(coalesceKey = "border-width:${shapeIds.sorted().joinToString(",")}") { shapes ->
            shapes.map { if (it.id in shapeIds) it.copy(borderWidth = clamped) else it }
        }
    }

    /**
     * Fills every selected shape, or clears the fill with null.
     *
     * Null is the absence of a fill, not transparent black — what a shape starts with and what
     * "None" puts back. A shape with no inside is filtered out here rather than trusted not to
     * arrive, since the bar hiding Fill is not a guarantee.
     */
    fun setShapeFill(shapeIds: Set<String>, argb: Int?) {
        if (shapeIds.isEmpty()) return
        editShapes { shapes ->
            shapes.map { if (it.id in shapeIds && it.canFill) it.copy(fillArgb = argb) else it }
        }
    }

    /** Sets the border's line type on every selected shape — solid, dashed or dotted. */
    fun setShapeLineType(shapeIds: Set<String>, lineType: LineType) {
        if (shapeIds.isEmpty()) return
        editShapes { shapes ->
            shapes.map { if (it.id in shapeIds) it.copy(lineType = lineType) else it }
        }
    }

    /** Recolours the border of every selected shape — the tooltip's swatch. */
    fun recolorShapes(shapeIds: Set<String>, argb: Int) {
        if (shapeIds.isEmpty()) return
        editShapes { shapes ->
            // Picking a colour is what makes it deliberate, so the border stops following the
            // canvas — the same thing `PageStroke.recolor` does to a stroke.
            shapes.map {
                if (it.id in shapeIds) {
                    it.copy(borderArgb = argb, borderFollowsTheme = false)
                } else {
                    it
                }
            }
        }
    }

    /** Deletes every selected shape, in one document edit rather than one per shape. */
    fun deleteShapes(shapeIds: Set<String>) {
        if (shapeIds.isEmpty()) return
        editShapes { shapes -> shapes.filterNot { it.id in shapeIds } }
    }

    private inline fun updateShapeOutline(shapeId: String, change: (Outline.Shape) -> Outline.Shape) {
        editShapes { shapes ->
            shapes.map { if (it.id == shapeId) change(it) else it }
        }
    }

    /**
     * The one door every shape edit goes through: page guard, state, history, autosave.
     *
     * Having exactly one is what stopped shapes being almost undoable — before this, each mutation
     * wrote the state and emitted an autosave by hand.
     *
     * An edit that changes nothing records no history and wakes no autosave, which matters because a
     * drag ending exactly where it began still reports itself.
     */
    private inline fun editShapes(
        coalesceKey: String? = null,
        change: (List<Outline.Shape>) -> List<Outline.Shape>,
    ) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val state = _uiState.value
        val before = state.shapes
        // Held to the page's origin corner here, at the one door — see [onPage].
        val after = change(before).onPage()
        if (after == before) return

        _uiState.value = state.copy(shapes = after)
        pushHistory(
            pageId,
            CanvasHistoryEntry.Shapes(
                before = before,
                after = after,
                coalesceKey = coalesceKey,
                atMillis = System.currentTimeMillis(),
            ),
        )
        edits.tryEmit(Unit)
    }

    // --- images ---------------------------------------------------------------------------------

    /**
     * Imports a picked picture and puts it on the page.
     *
     * The import is the slow half (read, downscale, re-encode, hash, write) and is entirely inside
     * [AttachmentStore], off the main thread. What lands here is a few numbers.
     *
     * Placed where the user is looking rather than at the page's origin: the ribbon button has no
     * tap to take a position from, and a picture inserted onto a corner of a page scrolled elsewhere
     * is one the user has to go and find. [viewportOrigin] is what the canvas last reported.
     *
     * Sized to [Outline.Image.DEFAULT_WIDTH] at the file's own aspect ratio.
     */
    fun insertImage(uri: Uri) = placeImage { attachments.import(uri) }

    /** [insertImage] for a picture downloaded rather than picked — "Search online". */
    fun insertImage(bytes: ByteArray) = placeImage { attachments.import(bytes) }

    private fun placeImage(importer: suspend () -> ImportedAttachment?) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        viewModelScope.launch {
            val imported = importer() ?: return@launch
            // Re-read: importing suspends, and the page may have been closed or changed underneath.
            if (_uiState.value.selectedPageId != pageId || readOnlyPageId == pageId) {
                attachments.release(imported.id)
                return@launch
            }
            val aspect = if (imported.pixelWidth > 0) {
                imported.pixelHeight.toFloat() / imported.pixelWidth
            } else {
                1f
            }
            val width = Outline.Image.DEFAULT_WIDTH
            // Clear of the title band when the page is scrolled to its top, as a seeded container
            // is: outline coordinates start at the page's corner, so something placed at the
            // viewport origin lands on the header. Scrolled elsewhere the viewport wins.
            val titleFloor = if (_uiState.value.pageStyle.hideTitle) 0f else PageStyle.TITLE_BAND_DP
            val created = Outline.Image(
                id = newId(),
                x = PageBounds.clampX(viewportOrigin.x + INSERT_MARGIN),
                y = PageBounds.clampY(maxOf(viewportOrigin.y + INSERT_MARGIN, titleFloor)),
                width = width,
                height = (width * aspect).coerceAtLeast(Outline.Image.MIN_SIZE),
                attachmentId = imported.id,
            )
            editImages { it + created }
            // Nothing armed, so the next tap reaches the picture and selects it. Not auto-selected:
            // the insert happens off a ribbon button, so no layer in the call path holds a selection.
            _tool.value = DrawTool.None
        }
    }

    /** Where the canvas is currently looking, in page units. Reported by `EditorPane` as it scrolls. */
    fun reportViewport(x: Float, y: Float, width: Float = viewportWidth) {
        viewportOrigin = InkPoint(x, y)
        viewportWidth = width
    }

    fun moveImages(imageIds: Set<String>, dx: Float, dy: Float) {
        if (imageIds.isEmpty() || (dx == 0f && dy == 0f)) return
        editImages { images ->
            images.map { if (it.id in imageIds) it.translated(dx, dy) else it }
        }
    }

    /** The corner handles, and the lasso's half of a resize — once per gesture, per [resizeShapes]. */
    fun resizeImages(
        imageIds: Set<String>,
        anchorX: Float,
        anchorY: Float,
        scaleX: Float,
        scaleY: Float,
    ) {
        if (imageIds.isEmpty()) return
        editImages { images ->
            images.map {
                if (it.id in imageIds) it.scaledAbout(anchorX, anchorY, scaleX, scaleY) else it
            }
        }
    }

    /**
     * Removes pictures from the page — the toolkit's Delete.
     *
     * The file stays. Undo restores this list, and a restored frame pointing at swept bytes would be
     * a hole no further undo could fill, so nothing is released here: the history entry this pushes
     * is what [picturesHeldByEditor] reports, and `AttachmentSweep` lets the picture go only once
     * that entry has left the history and no document or saved version places it.
     */
    fun deleteImages(imageIds: Set<String>) {
        if (imageIds.isEmpty()) return
        editImages { images -> images.filterNot { it.id in imageIds } }
    }

    /** Null is no background, not a transparent one — the same value "No background" restores. */
    fun setImageBackground(imageIds: Set<String>, argb: Int?) {
        if (imageIds.isEmpty()) return
        editImages { images ->
            images.map { if (it.id in imageIds) it.copy(backgroundArgb = argb) else it }
        }
    }

    private inline fun editImages(change: (List<Outline.Image>) -> List<Outline.Image>) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val state = _uiState.value
        val before = state.images
        // Held to the page's origin corner at the one door, exactly as every other kind is.
        val after = change(before).onPage()
        if (after == before) return

        _uiState.value = state.copy(images = after)
        pushHistory(pageId, CanvasHistoryEntry.Images(before = before, after = after))
        edits.tryEmit(Unit)
    }

    // --- equations ------------------------------------------------------------------------------

    /**
     * Puts a formula where the user tapped.
     *
     * [insertShape]'s bargain, kind for kind: a document edit, one entry on the shared history ring,
     * the tool put down afterwards and the new object handed back so the page can select it.
     *
     * The size arrives with the formula rather than being discovered later — the panel rendered it
     * once to check it parses, so its measured box comes along for free.
     */
    fun insertEquation(
        latex: String,
        x: Float,
        y: Float,
        width: Float = Outline.Equation.DEFAULT_WIDTH,
        height: Float = Outline.Equation.DEFAULT_HEIGHT,
    ): String? {
        val pageId = _uiState.value.selectedPageId ?: return null
        if (readOnlyPageId == pageId) return null
        if (latex.isBlank()) return null

        val created = Outline.Equation(
            id = newId(),
            x = x.coerceAtLeast(0f),
            y = y.coerceAtLeast(0f),
            width = width.coerceAtLeast(Outline.Equation.MIN_SIZE),
            height = height.coerceAtLeast(Outline.Equation.MIN_SIZE),
            latex = latex,
        )

        editEquations { it + created }
        _tool.value = DrawTool.None
        _pendingEquation.value = null
        return created.id
    }

    /** One gesture, one edit — [moveShapes]' rule, which is undo's rather than arithmetic's. */
    fun moveEquations(equationIds: Set<String>, dx: Float, dy: Float) {
        if (equationIds.isEmpty() || (dx == 0f && dy == 0f)) return
        editEquations { equations ->
            equations.map { if (it.id in equationIds) it.translated(dx, dy) else it }
        }
    }

    /**
     * Scales about the corner opposite the one being dragged.
     *
     * Absolute, and applied once on the lift — the contract [resizeShapes] documents, with the same
     * failure if called per frame: the scales multiply together.
     */
    fun resizeEquations(
        equationIds: Set<String>,
        anchorX: Float,
        anchorY: Float,
        scaleX: Float,
        scaleY: Float,
    ) {
        if (equationIds.isEmpty() || (scaleX == 1f && scaleY == 1f)) return
        editEquations { equations ->
            equations.map {
                if (it.id in equationIds) it.scaledAbout(anchorX, anchorY, scaleX, scaleY) else it
            }
        }
    }

    /** Rewrites the formula in place, keeping the box the user sized. */
    fun setEquationLatex(equationIds: Set<String>, latex: String) {
        if (equationIds.isEmpty() || latex.isBlank()) return
        editEquations { equations ->
            equations.map { if (it.id in equationIds) it.copy(latex = latex) else it }
        }
    }

    /** Colours the formula, and with it drops the automatic that followed the canvas. */
    fun recolorEquations(equationIds: Set<String>, argb: Int) {
        if (equationIds.isEmpty()) return
        editEquations { equations ->
            equations.map { if (it.id in equationIds) it.copy(colorArgb = argb) else it }
        }
    }

    fun deleteEquations(equationIds: Set<String>) {
        if (equationIds.isEmpty()) return
        editEquations { equations -> equations.filterNot { it.id in equationIds } }
    }

    /** The one door every equation edit goes through — see [editShapes] for why there is exactly one. */
    private inline fun editEquations(
        coalesceKey: String? = null,
        change: (List<Outline.Equation>) -> List<Outline.Equation>,
    ) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val state = _uiState.value
        val before = state.equations
        val after = change(before).onPage()
        if (after == before) return

        _uiState.value = state.copy(equations = after)
        pushHistory(
            pageId,
            CanvasHistoryEntry.Equations(
                before = before,
                after = after,
                coalesceKey = coalesceKey,
                atMillis = System.currentTimeMillis(),
            ),
        )
        edits.tryEmit(Unit)
    }

    // --- graphs ---------------------------------------------------------------------------------

    /**
     * Places a function's graph from the Math pane, just below the formula it was recognised from
     * — [near], in page units — or at the top of the view when there is none.
     *
     * The window is fitted here rather than taken from the pane's preview, which always shows
     * −10…10: a graph whose roots sit near 0.1 should arrive showing them. A formula with sliders
     * arrives taller by their band, so its plot is the size every other graph's is.
     */
    fun insertGraph(graph: MathGraph, near: InkBounds?): String? {
        val pageId = _uiState.value.selectedPageId ?: return null
        if (readOnlyPageId == pageId) return null
        val source = graph.expression ?: return null
        val function = GraphExpression.parse(source)?.with(graph.parameters.map { it.value }) ?: return null
        val window = GraphAnalysis.fit(function::evaluate)
        val titleFloor = if (_uiState.value.pageStyle.hideTitle) 0f else PageStyle.TITLE_BAND_DP
        val created = Outline.Graph(
            id = newId(),
            x = PageBounds.clampX(near?.left ?: (viewportOrigin.x + INSERT_MARGIN)),
            y = PageBounds.clampY(
                near?.let { it.bottom + INSERT_MARGIN } ?: maxOf(viewportOrigin.y + INSERT_MARGIN, titleFloor),
            ),
            expression = source,
            latex = graph.functionLatex.orEmpty(),
            variable = graph.xLabel,
            dependent = graph.yLabel,
            xMin = window.xMin,
            xMax = window.xMax,
            yMin = window.yMin,
            yMax = window.yMax,
            parameters = graph.parameters,
            height = Outline.Graph.DEFAULT_HEIGHT + graph.parameters.size * GraphFrame.SLIDER_ROW_DP,
        )
        editGraphs { it + created }
        // Nothing armed, so the next tap reaches the graph — the lasso that picked the formula would
        // otherwise still own every touch on the page.
        _tool.value = DrawTool.None
        return created.id
    }

    fun moveGraphs(graphIds: Set<String>, dx: Float, dy: Float) {
        if (graphIds.isEmpty() || (dx == 0f && dy == 0f)) return
        editGraphs { graphs -> graphs.map { if (it.id in graphIds) it.translated(dx, dy) else it } }
    }

    /** Absolute and once per gesture — [resizeEquations]' contract. */
    fun resizeGraphs(graphIds: Set<String>, anchorX: Float, anchorY: Float, scaleX: Float, scaleY: Float) {
        if (graphIds.isEmpty() || (scaleX == 1f && scaleY == 1f)) return
        editGraphs { graphs ->
            graphs.map { if (it.id in graphIds) it.scaledAbout(anchorX, anchorY, scaleX, scaleY) else it }
        }
    }

    fun deleteGraphs(graphIds: Set<String>) {
        if (graphIds.isEmpty()) return
        editGraphs { graphs -> graphs.filterNot { it.id in graphIds } }
    }

    /** The curve's colour. */
    fun recolorGraphs(graphIds: Set<String>, argb: Int) =
        updateGraphs(graphIds, coalesceKey = "graph-color") { it.copy(colorArgb = argb) }

    /** One of the toolkit's settings — background, the toggles — on every held graph. */
    fun updateGraphs(
        graphIds: Set<String>,
        coalesceKey: String? = null,
        change: (Outline.Graph) -> Outline.Graph,
    ) {
        if (graphIds.isEmpty()) return
        editGraphs(coalesceKey) { graphs -> graphs.map { if (it.id in graphIds) change(it) else it } }
    }

    /** Zoom in (below 1) or out about the window's centre. A run of presses is one Undo. */
    fun zoomGraphs(graphIds: Set<String>, factor: Double) = updateGraphs(graphIds, coalesceKey = "graph-zoom") {
        val zoomed = it.window().zoomed(factor)
        it.copy(xMin = zoomed.xMin, xMax = zoomed.xMax, yMin = zoomed.yMin, yMax = zoomed.yMax)
    }

    /** The window refitted to the current function, as on insert. */
    fun fitGraphs(graphIds: Set<String>) = updateGraphs(graphIds) { graph ->
        val function = graph.function() ?: return@updateGraphs graph
        val fitted = GraphAnalysis.fit(function::evaluate)
        graph.copy(xMin = fitted.xMin, xMax = fitted.xMax, yMin = fitted.yMin, yMax = fitted.yMax)
    }

    fun resetGraphs(graphIds: Set<String>) = updateGraphs(graphIds) { it.reset() }

    /**
     * A dragged point's change, once the engine has written it exactly.
     *
     * Applied only while the graph still holds [from], the function the drag began on: an Undo or a
     * second drag landing while the engine worked would otherwise be overwritten by a stale answer.
     */
    fun rewriteGraph(graphId: String, from: String, expression: String, latex: String) {
        if (GraphExpression.parse(expression) == null) return
        editGraphs { graphs ->
            graphs.map { if (it.id == graphId && it.expression == from) it.rewritten(expression, latex) else it }
        }
    }

    /** The one door every graph edit goes through — see [editShapes] for why there is exactly one. */
    private inline fun editGraphs(
        coalesceKey: String? = null,
        change: (List<Outline.Graph>) -> List<Outline.Graph>,
    ) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val state = _uiState.value
        val before = state.graphs
        val after = change(before).onPage()
        if (after == before) return

        _uiState.value = state.copy(graphs = after)
        pushHistory(
            pageId,
            CanvasHistoryEntry.Graphs(
                before = before,
                after = after,
                coalesceKey = coalesceKey,
                atMillis = System.currentTimeMillis(),
            ),
        )
        edits.tryEmit(Unit)
    }

    // --- tables ---------------------------------------------------------------------------------

    /**
     * Puts a table where the user tapped.
     *
     * A document edit on the same footing as [insertShape], and it ends the same way: the tool goes
     * back down and the new object is handed to the caller so the page can select it.
     */
    fun insertTable(
        settings: TableSettings,
        x: Float,
        y: Float,
    ): String? {
        val pageId = _uiState.value.selectedPageId ?: return null
        if (readOnlyPageId == pageId) return null

        val created = newTable(
            columns = settings.columns,
            rows = settings.rows,
            x = x.coerceAtLeast(0f),
            y = y.coerceAtLeast(0f),
            headerRow = settings.headerRow,
            headerColumn = settings.headerColumn,
            borderArgb = settings.borderColorArgb,
            borderFollowsTheme = settings.colorFollowsTheme,
            borderWidth = settings.borderWidth.toFloat(),
            fillArgb = settings.fillArgb,
            // A ruling for the stylus rather than a grid of text fields; a setting rather than a
            // second tool since it moved into the Table pane.
            inkOnly = settings.inkOnly,
        )

        editTables(created.contentCellIds().toSet()) { tables ->
            created.contentCellIds().forEach { blocksById[it] = listOf(Block.empty()) }
            tables + created
        }
        _tool.value = DrawTool.None
        return created.id
    }

    /** Deletes whole tables, cells and all — the toolkit's Delete. */
    fun deleteTables(tableIds: Set<String>) {
        if (tableIds.isEmpty()) return
        val gone = _uiState.value.tables.filter { it.id in tableIds }
        if (gone.isEmpty()) return
        editTables(gone.flatMap { it.contentCellIds() }.toSet()) { tables ->
            gone.forEach { table -> table.contentCellIds().forEach(blocksById::remove) }
            tables.filterNot { it.id in tableIds }
        }
    }

    fun moveTables(tableIds: Set<String>, dx: Float, dy: Float) {
        if (tableIds.isEmpty() || (dx == 0f && dy == 0f)) return
        editTables { tables ->
            tables.map { if (it.id in tableIds) it.translated(dx, dy) else it }
        }
    }

    /** The corner handles, and the lasso's half of a resize — once per gesture, per [resizeShapes]. */
    fun resizeTables(
        tableIds: Set<String>,
        anchorX: Float,
        anchorY: Float,
        scaleX: Float,
        scaleY: Float,
    ) {
        if (tableIds.isEmpty() || (scaleX == 1f && scaleY == 1f)) return
        editTables { tables ->
            tables.map {
                if (it.id in tableIds) it.scaledAbout(anchorX, anchorY, scaleX, scaleY) else it
            }
        }
    }

    /**
     * One column's width, from its handle in the top gutter.
     *
     * Coalesced like the border-width slider: a drag reports every step, and one drag is one undo.
     */
    fun setTableColumnWidth(tableId: String, column: Int, width: Float) {
        editTables(coalesceKey = "column-width:$tableId:$column") { tables ->
            tables.map { if (it.id == tableId) it.withColumnWidth(column, width) else it }
        }
    }

    /** One row's floor, from its handle in the left gutter. A floor, never a height. */
    fun setTableRowMinHeight(tableId: String, row: Int, minHeight: Float) {
        editTables(coalesceKey = "row-height:$tableId:$row") { tables ->
            tables.map { if (it.id == tableId) it.withRowMinHeight(row, minHeight) else it }
        }
    }

    /**
     * Insert and delete, row and column.
     *
     * All four take the row or column to act at, which the bar works out from where the caret is.
     * The model refuses what the caps or the last-row rule forbid, and [editTables] treats an edit
     * that changed nothing as no edit — so a refused action leaves no history entry behind.
     */
    fun insertTableRow(tableId: String, at: Int) {
        val table = _uiState.value.tables.firstOrNull { it.id == tableId } ?: return
        val grown = table.withRowInserted(at)
        val added = grown.contentCellIds().toSet() - table.contentCellIds().toSet()
        editTables(added) { tables ->
            added.forEach { blocksById[it] = listOf(Block.empty()) }
            tables.map { if (it.id == tableId) grown else it }
        }
    }

    fun deleteTableRow(tableId: String, at: Int) {
        val table = _uiState.value.tables.firstOrNull { it.id == tableId } ?: return
        val shrunk = table.withRowRemoved(at)
        val removed = table.contentCellIds().toSet() - shrunk.contentCellIds().toSet()
        editTables(removed) { tables ->
            removed.forEach(blocksById::remove)
            tables.map { if (it.id == tableId) shrunk else it }
        }
    }

    fun insertTableColumn(tableId: String, at: Int) {
        val table = _uiState.value.tables.firstOrNull { it.id == tableId } ?: return
        val grown = table.withColumnInserted(at)
        val added = grown.contentCellIds().toSet() - table.contentCellIds().toSet()
        editTables(added) { tables ->
            added.forEach { blocksById[it] = listOf(Block.empty()) }
            tables.map { if (it.id == tableId) grown else it }
        }
    }

    fun deleteTableColumn(tableId: String, at: Int) {
        val table = _uiState.value.tables.firstOrNull { it.id == tableId } ?: return
        val shrunk = table.withColumnRemoved(at)
        val removed = table.contentCellIds().toSet() - shrunk.contentCellIds().toSet()
        editTables(removed) { tables ->
            removed.forEach(blocksById::remove)
            tables.map { if (it.id == tableId) shrunk else it }
        }
    }

    /** The border colour of every selected table — the tooltip's swatch, as it is for a shape. */
    fun recolorTables(tableIds: Set<String>, argb: Int) {
        if (tableIds.isEmpty()) return
        editTables { tables ->
            tables.map {
                if (it.id in tableIds) {
                    it.copy(borderArgb = argb, borderFollowsTheme = false)
                } else {
                    it
                }
            }
        }
    }

    /** Not the same setting as `TableSettings.borderWidth`, which is how the *next* table arrives. */
    fun setTableBorderWidth(tableIds: Set<String>, width: Float) {
        if (tableIds.isEmpty()) return
        val clamped = width.coerceIn(
            TableSettings.MIN_BORDER_WIDTH.toFloat(),
            TableSettings.MAX_BORDER_WIDTH.toFloat(),
        )
        editTables(coalesceKey = "table-border:${tableIds.sorted().joinToString(",")}") { tables ->
            tables.map { if (it.id in tableIds) it.copy(borderWidth = clamped) else it }
        }
    }

    /** Null is the absence of a fill, not a transparent one — the same value "None" restores. */
    fun setTableFill(tableIds: Set<String>, argb: Int?) {
        if (tableIds.isEmpty()) return
        editTables { tables ->
            tables.map { if (it.id in tableIds) it.copy(fillArgb = argb) else it }
        }
    }

    /**
     * The one door every table edit goes through: page guard, state, cell blocks, history, autosave.
     * `editShapes`' counterpart.
     *
     * [touched] names the cells whose blocks this edit adds or removes, which keeps the history entry
     * from reaching sideways into cells that were only being typed in. The grid is snapshotted whole,
     * which is safe because typing never changes it.
     *
     * Structural edits bump `pageRevision`: an `OutlineEditText` holds its own text and will not
     * notice that the grid around it changed shape.
     */
    private inline fun editTables(
        touched: Set<String> = emptySet(),
        coalesceKey: String? = null,
        change: (List<Outline.Table>) -> List<Outline.Table>,
    ) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val state = _uiState.value
        val before = state.tables
        // Read before the change runs, because a caller is entitled to rewrite `blocksById` inside
        // it — which is how a deleted row takes its text with it.
        val blocksBefore = touched.associateWith { blocksById[it] }
        val after = change(before).onPage()
        if (after == before && touched.all { blocksById[it] == blocksBefore[it] }) return

        _uiState.value = state.copy(
            tables = after,
            // Only when the grid gained or lost cells. A column dragged wider must not rebuild every
            // editor on the page and take the caret with it.
            pageRevision = if (touched.isEmpty()) state.pageRevision else state.pageRevision + 1,
        )
        pushHistory(
            pageId,
            CanvasHistoryEntry.Tables(
                before = before,
                after = after,
                blocksBefore = blocksBefore,
                blocksAfter = touched.associateWith { blocksById[it] },
                coalesceKey = coalesceKey,
                atMillis = System.currentTimeMillis(),
            ),
        )
        edits.tryEmit(Unit)
    }

    /** Erases by tombstone. Same ordering as [onStrokeFinished], for the same reason. */
    fun eraseStrokes(ids: List<String>) {
        if (ids.isEmpty()) return
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val gone = ids.toSet()
        val before = _strokes.value
        if (before.none { it.id in gone }) return
        commitInkEdit(
            pageId = pageId,
            before = before,
            after = before.filterNot { it.id in gone },
            mutation = InkHistoryMutation.EraseStrokes(ids.distinct()),
        )
        viewModelScope.launch {
            inkMutations.withLock { repository.eraseStrokes(ids) }
        }
    }

    /**
     * Deletes exactly the projections a lasso is holding — not the rows they happen to share.
     *
     * The lasso does not widen a hit out to its stored row, so a loop round one half of a cut line
     * selects that half alone. Delete follows it, or the narrowing would be a lie in the one place
     * it costs something irreversible.
     *
     * Two mechanisms, because a row and a piece are not the same thing to storage:
     * - A row nothing of which survives is tombstoned — the ordinary delete, and the only one the
     *   seven-day purge can collect.
     * - A row that keeps a piece cannot be tombstoned and has no per-piece row to tombstone instead,
     *   so a proved Object-mode erase is stored per doomed piece. See
     *   [com.vivenotes.ink.planProjectionDelete].
     *
     * The two are one press of Undo through [asOneAction], and the whole is guarded by
     * [changePendingInkEdits] for the reason [erase] is: the geometry resolves off the input thread.
     */
    fun deleteInkSelection(selection: InkLassoSelection) {
        if (selection.projections.isEmpty()) return
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val held = selection.projections
        val candidates = _strokes.value
        // Nothing partially held: this is an ordinary whole-object delete and stays on the cheap
        // path, which is every delete on a page the eraser has not cut.
        if (candidates.groupBy(PageStroke::id).values.none { pieces ->
                pieces.any { it.projectionKey in held } && pieces.any { it.projectionKey !in held }
            }
        ) {
            eraseStrokes(candidates.filter { it.projectionKey in held }.map(PageStroke::id).distinct())
            return
        }
        changePendingInkEdits(pageId, 1)
        viewModelScope.launch {
            try {
                inkMutations.withLock {
                    // A stroke finished while the plan was being built is in both snapshots and must
                    // not vanish from the canvas — the same read [erase] takes, for the same reason.
                    val before =
                        if (_uiState.value.selectedPageId == pageId) _strokes.value else candidates
                    val plan = withContext(inkDispatcher) { before.planProjectionDelete(held) }
                    if (plan.erases.isEmpty() && plan.wholeRows.isEmpty()) return@withLock
                    val stored = plan.erases.map { step ->
                        val entity = InkCodec.encodeErase(
                            mask = step.mask,
                            pageId = pageId,
                            mode = EraserMode.Object,
                            now = nextInkOperationTime(),
                        )
                        repository.addPartialErase(entity, listOf(step.rowId))
                        entity to step
                    }
                    if (plan.wholeRows.isNotEmpty()) repository.eraseStrokes(plan.wholeRows)
                    // Bookkeeping, in its own transaction and not the user's — as in [erase].
                    val surviving = plan.after.mapTo(HashSet(plan.after.size)) { it.id }
                    repository.collectErasedAwayStrokes(
                        plan.erases.map { it.rowId }.distinct().filterNot { it in surviving },
                    )
                    var running = before
                    asOneAction(pageId) {
                        stored.forEach { (entity, step) ->
                            commitInkEdit(
                                pageId = pageId,
                                before = running,
                                after = step.after,
                                mutation = InkHistoryMutation.EraseOperation(entity.id),
                            )
                            running = step.after
                        }
                        if (plan.wholeRows.isNotEmpty()) {
                            commitInkEdit(
                                pageId = pageId,
                                before = running,
                                after = plan.after,
                                mutation = InkHistoryMutation.EraseStrokes(plan.wholeRows),
                            )
                        }
                    }
                }
            } finally {
                changePendingInkEdits(pageId, -1)
            }
        }
    }

    /**
     * Applies a normal eraser mask to only the strokes that existed when the gesture ended.
     * Geometry work stays off the input thread; the immutable mask and target set are then stored
     * so reopening the page reconstructs the same cut mesh.
     */
    fun eraseStrokeParts(mask: Stroke) = erase(mask, EraserMode.Normal)

    /** Deletes only the disconnected stroke regions touched by an Object-mode mask. */
    fun eraseStrokeObjects(mask: Stroke) = erase(mask, EraserMode.Object)

    /** Moves selected live projections immediately, then records the replayable lasso operation. */
    fun moveInk(move: InkLassoMove) {
        val pageId = _uiState.value.selectedPageId ?: return
        val pieces = _strokes.value.filter { it.id in move.targetIds }.groupBy { it.id }
        val whole = pieces.filterValues { row -> row.all { it.projectionKey in move.projections } }.keys
        val partial = move.targetIds - whole
        asOneAction(pageId) {
            if (whole.isNotEmpty()) {
                val bounds = pieces.filterKeys { it in whole }.values.flatten().mapNotNull(PageStroke::pageBounds).unionBounds()
                if (bounds != null) commitInkMove(move.copy(targetIds = whole, path = bounds.enclosingPath(),
                    projections = move.projections.filterTo(mutableSetOf()) { it.strokeId in whole }))
            }
            if (partial.isNotEmpty()) commitInkMove(move.copy(targetIds = partial,
                projections = move.projections.filterTo(mutableSetOf()) { it.strokeId in partial }))
        }
    }

    private fun commitInkMove(move: InkLassoMove) {
        if (move.projections.isEmpty() || (move.dx == 0f && move.dy == 0f)) return
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val before = _strokes.value
        if (before.none { it.id in move.targetIds }) return
        val entity = InkCodec.encodeMove(
            path = move.path,
            pageId = pageId,
            dx = move.dx,
            dy = move.dy,
            now = nextInkOperationTime(),
        )
        commitInkEdit(
            pageId = pageId,
            before = before,
            after = before.moveSelected(move),
            mutation = InkHistoryMutation.MoveOperation(entity.id),
        )
        viewModelScope.launch {
            inkMutations.withLock {
                repository.addInkMove(entity, move.targetIds)
            }
        }
    }

    /** Commits one corner-handle drag as a replayable selection transform. */
    fun resizeInk(resize: InkLassoResize) {
        val pageId = _uiState.value.selectedPageId ?: return
        val pieces = _strokes.value.filter { it.id in resize.targetIds }.groupBy { it.id }
        val whole = pieces.filterValues { row -> row.all { it.projectionKey in resize.projections } }.keys
        val partial = resize.targetIds - whole
        asOneAction(pageId) {
            if (whole.isNotEmpty()) {
                val bounds = pieces.filterKeys { it in whole }.values.flatten().mapNotNull(PageStroke::pageBounds).unionBounds()
                if (bounds != null) commitInkResize(resize.copy(targetIds = whole, path = bounds.enclosingPath(),
                    projections = resize.projections.filterTo(mutableSetOf()) { it.strokeId in whole }))
            }
            if (partial.isNotEmpty()) commitInkResize(resize.copy(targetIds = partial,
                projections = resize.projections.filterTo(mutableSetOf()) { it.strokeId in partial }))
        }
    }

    private fun commitInkResize(resize: InkLassoResize) {
        if (resize.projections.isEmpty() || (resize.scaleX == 1f && resize.scaleY == 1f)) return
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val before = _strokes.value
        if (before.none { it.id in resize.targetIds }) return
        val entity = InkCodec.encodeResize(resize, pageId, now = nextInkOperationTime())
        commitInkEdit(
            pageId = pageId,
            before = before,
            after = before.resizeSelected(resize),
            mutation = InkHistoryMutation.MoveOperation(entity.id),
        )
        viewModelScope.launch {
            inkMutations.withLock { repository.addInkMove(entity, resize.targetIds) }
        }
    }

    // --- insert space ---------------------------------------------------------------------------

    /**
     * Insert Space — see `com.vivenotes.model.PageSpace` for what the gesture means.
     *
     * Everything whose near edge is past [cut]'s line moves by its amount; everything else stays.
     * The widest single action in the app: ink, text, shapes, pictures, tables and equations at
     * once, with nothing selected.
     *
     * The limit is computed across all six kinds before any of them moves. A closing drag can only
     * take back as much space as the nearest thing to the line has, and letting each kind stop
     * itself would slide the ink 40 dp while the text beside it stopped at 10. [SpaceCut.limitedTo]
     * applies the smallest near edge once, for all of them.
     *
     * Each kind then commits through the door it already has, wrapped in [asOneAction] — see
     * [CanvasHistoryEntry.Composite] for why this gesture cannot be one entry per kind.
     */
    fun insertSpace(cut: SpaceCut) {
        if (cut.isEmpty) return
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val state = _uiState.value

        // A stored row — or a group — is the atom, not a projection. An erase splits one stroke into
        // several projections sharing a row id, and a group is several strokes deliberately tied
        // together; either way the pieces are one thing on the page, and one thing either straddles
        // the line or does not. Deciding per projection would cut a partially-erased word in half.
        //
        // Deliberately not the reading `selectWithLasso` gives, which takes projections: a lasso
        // points at what it can see, and this gesture points at nothing — a line was drawn across
        // the page — so the unit falls back to the object.
        val movingInk = _strokes.value
            .groupBy { it.groupId ?: it.id }
            .values
            .filter { unit ->
                val boxes = unit.mapNotNull(PageStroke::pageBounds)
                boxes.isNotEmpty() && boxes.all { cut.moves(it.left, it.top) }
            }
            .flatten()

        val movingTexts = state.outlines.filter { cut.moves(it.x, it.y) }
        val movingShapes = state.shapes.filter { cut.moves(it.x, it.y) }
        val movingImages = state.images.filter { cut.moves(it.x, it.y) }
        val movingTables = state.tables.filter { cut.moves(it.x, it.y) }
        val movingEquations = state.equations.filter { cut.moves(it.x, it.y) }
        val movingGraphs = state.graphs.filter { cut.moves(it.x, it.y) }
        val movingOutlines: List<Outline> =
            movingShapes + movingImages + movingTables + movingEquations + movingGraphs

        val nearest = (
            movingInk.mapNotNull(PageStroke::pageBounds).map { cut.nearEdge(it.left, it.top) } +
                movingTexts.map { cut.nearEdge(it.x, it.y) } +
                movingOutlines.map { cut.nearEdge(it.x, it.y) }
            ).minOrNull()
        val limited = cut.limitedTo(nearest)
        // A closing drag with nothing between the line and the content it would have moved. The
        // gesture happened; it simply had no room, exactly as pushing a window into a screen corner
        // does nothing.
        if (limited.isEmpty) return
        val dx = limited.dx
        val dy = limited.dy

        asOneAction(pageId) {
            if (movingTexts.isNotEmpty()) {
                val ids = movingTexts.mapTo(mutableSetOf(), OutlineBox::id)
                // No touched containers: this moves boxes and never opens one, so the history entry
                // carries geometry alone and undo cannot reach sideways into text being typed.
                editTexts(touched = emptySet()) { boxes ->
                    boxes.map { if (it.id in ids) it.copy(x = it.x + dx, y = it.y + dy) else it }
                }
            }
            moveShapes(movingShapes.mapTo(mutableSetOf(), Outline.Shape::id), dx, dy)
            moveImages(movingImages.mapTo(mutableSetOf(), Outline.Image::id), dx, dy)
            moveTables(movingTables.mapTo(mutableSetOf(), Outline.Table::id), dx, dy)
            moveEquations(movingEquations.mapTo(mutableSetOf(), Outline.Equation::id), dx, dy)
            moveGraphs(movingGraphs.mapTo(mutableSetOf(), Outline.Graph::id), dx, dy)
            moveInkPastLine(movingInk, dx, dy)
        }
    }

    /**
     * The ink half of [insertSpace], as an ordinary replayable lasso move.
     *
     * A rectangle is a lasso, so this needs no new stored operation kind: `ink_moves` already holds
     * a page-space polygon plus a delta, and `replayMove` selects by enclosure and by target id, so
     * a box drawn around exactly the moving strokes replays as exactly the committed move.
     *
     * The box is the union of what is moving rather than the half-plane the gesture describes,
     * because an unbounded canvas has no far edge and a stored polygon has to be finite. The targets
     * are named by id, so a stroke drawn below the line afterwards is not swept up on the next load.
     *
     * [SPACE_LASSO_MARGIN] keeps the enclosure test off the boundary: `pointInPolygon` gives no
     * useful answer for a corner exactly on an edge, and a stroke whose top is exactly at the line
     * is the common case.
     */
    private fun moveInkPastLine(moving: List<PageStroke>, dx: Float, dy: Float) {
        val bounds = moving.mapNotNull(PageStroke::pageBounds).unionBounds() ?: return
        val left = bounds.left - SPACE_LASSO_MARGIN
        val top = bounds.top - SPACE_LASSO_MARGIN
        val right = bounds.right + SPACE_LASSO_MARGIN
        val bottom = bounds.bottom + SPACE_LASSO_MARGIN
        moveInk(
            InkLassoMove(
                path = listOf(
                    InkPoint(left, top),
                    InkPoint(right, top),
                    InkPoint(right, bottom),
                    InkPoint(left, bottom),
                ),
                targetIds = moving.mapTo(mutableSetOf(), PageStroke::id),
                projections = moving.mapTo(mutableSetOf(), PageStroke::projectionKey),
                dx = dx,
                dy = dy,
            ),
        )
    }

    /**
     * Locks or unlocks everything the selection holds.
     *
     * Locking mints one group id and writes it to every object held, which is what groups them:
     * `Outline.lockGroup` is the group, so there is no second field to keep in step and no way to be
     * locked without being grouped. Unlocking clears it. A lone object locks into a group of one.
     *
     * Reaches past what is held to every member of the groups it names, so an unlock can never leave
     * half a group locked.
     *
     * Ink is not touched: a stroke is not an outline and has no lock, so the bar declines to offer
     * the button over ink rather than offering one that does half of what it says.
     *
     * Four calls rather than one, because history is per kind — so locking two kinds at once is two
     * steps of Undo.
     */
    fun setSelectionLocked(selection: CanvasSelection, locked: Boolean) {
        val group = if (locked) newId() else null
        val groups = selection.lockGroups
        val state = _uiState.value

        val shapeIds = selection.shapeIds +
            state.shapes.filter { it.lockGroup.belongsTo(groups) }.map(Outline.Shape::id)
        val tableIds = selection.tableIds +
            state.tables.filter { it.lockGroup.belongsTo(groups) }.map(Outline.Table::id)
        val equationIds = selection.equationIds +
            state.equations.filter { it.lockGroup.belongsTo(groups) }.map(Outline.Equation::id)
        val imageIds = selection.imageIds +
            state.images.filter { it.lockGroup.belongsTo(groups) }.map(Outline.Image::id)
        val graphIds = selection.graphIds +
            state.graphs.filter { it.lockGroup.belongsTo(groups) }.map(Outline.Graph::id)

        if (shapeIds.isNotEmpty()) {
            editShapes { shapes ->
                shapes.map { if (it.id in shapeIds) it.copy(lockGroup = group) else it }
            }
        }
        if (tableIds.isNotEmpty()) {
            editTables { tables ->
                tables.map { if (it.id in tableIds) it.copy(lockGroup = group) else it }
            }
        }
        if (equationIds.isNotEmpty()) {
            editEquations { equations ->
                equations.map { if (it.id in equationIds) it.copy(lockGroup = group) else it }
            }
        }
        if (imageIds.isNotEmpty()) {
            editImages { images ->
                images.map { if (it.id in imageIds) it.copy(lockGroup = group) else it }
            }
        }
        if (graphIds.isNotEmpty()) {
            editGraphs { graphs ->
                graphs.map { if (it.id in graphIds) it.copy(lockGroup = group) else it }
            }
        }
    }

    /**
     * Puts the selection on the shared clipboard, whatever it holds. The page does not change.
     *
     * Copy *is* copy: it does not drop a duplicate on the page, because the diagram pairs it with
     * double-tapping empty space to choose where the copy lands.
     */
    fun copySelection(selection: CanvasSelection) {
        val strokes = _strokes.value.filter { it.id in selection.inkIds }.distinctBy(PageStroke::id)
        val shapes = _uiState.value.shapes.filter { it.id in selection.shapeIds }
        // Read back through the block map, never off `uiState.tables`, whose cells go stale the
        // moment anything is typed. A table copied without what is in it is a grid of lines.
        val tables = _uiState.value.tables
            .filter { it.id in selection.tableIds }
            .map { table -> table.withCellBlocks(table.contentCellIds().associateWith { blocksById[it].orEmpty() }) }
        // Read straight off the state, unlike a table: an equation carries its own content, so there
        // is no second half of it anywhere else to go stale.
        val equations = _uiState.value.equations.filter { it.id in selection.equationIds }
        val graphs = _uiState.value.graphs.filter { it.id in selection.graphIds }
        // The bar offers Copy over a picture as it does over everything else, and it used to take
        // nothing: the selection held the picture and this did not ask for it, so the paste menu
        // that Copy is paired with never came up.
        val images = _uiState.value.images.filter { it.id in selection.imageIds }
        val texts = _uiState.value.outlines.filter { it.id in selection.textIds }.map { box ->
            Outline.Text(box.id, box.x, box.y, box.width, box.minHeight,
                blocksById[box.id].orEmpty(), groupId = box.groupId)
        }
        if (texts.isEmpty() && strokes.isEmpty() && shapes.isEmpty() && tables.isEmpty() && equations.isEmpty() &&
            graphs.isEmpty() && images.isEmpty()
        ) {
            return
        }
        clipboard = CanvasClipboard(
            strokes = strokes,
            texts = texts,
            shapes = shapes,
            tables = tables,
            equations = equations,
            graphs = graphs,
            images = images,
        )
        systemClipboard?.markInternalCopy()
        publishClipboard()
    }

    /**
     * Pastes the clipboard with its union centre at [at], whatever kinds it holds.
     *
     * The centre is measured across all kinds, so a copied stroke-and-shape pair lands in the
     * arrangement it was copied in rather than each kind centring itself.
     *
     * Each kind commits through its existing store, wrapped in one history action so a pasted
     * mixed group is undone and redone together.
     */
    fun pasteObjects(at: InkPoint) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        if (!pastesOwnCopy()) {
            pasteFromClipboard(pageId, at)
            return
        }
        val sources = clipboard.strokes
        val sourceShapes = clipboard.shapes
        val sourceTexts = clipboard.texts
        val sourceTables = clipboard.tables
        val sourceEquations = clipboard.equations
        val sourceGraphs = clipboard.graphs
        val sourceImages = clipboard.images
        if (sources.isEmpty() && sourceShapes.isEmpty() && sourceTexts.isEmpty() &&
            sourceTables.isEmpty() && sourceEquations.isEmpty() && sourceGraphs.isEmpty() &&
            sourceImages.isEmpty()
        ) {
            return
        }

        val bounds = sources.mapNotNull(PageStroke::pageBounds) +
            sourceShapes.map(Outline.Shape::pageBounds) +
            // Exact, unlike the two approximations below it: an equation's box is its geometry.
            sourceEquations.map(Outline.Equation::pageBounds) +
            sourceGraphs.map(Outline.Graph::pageBounds) +
            sourceImages.map(Outline.Image::pageBounds) +
            // The sum of the row floors, which is the height the document can know. Off by however
            // far a cell's text runs past its row, exactly as a text box's floor is.
            sourceTables.map { InkBounds(it.x, it.y, it.x + it.width, it.y + it.height) } +
            // A container's height is whatever its text wraps to and only the canvas knows it, so
            // the floor stands in. A pasted box moves up by half the difference — visible only when
            // pasted alongside something else, and cheaper to accept than to plumb a measurement in.
            sourceTexts.map { InkBounds(it.x, it.y, it.x + it.width, it.y + it.minHeight) }
        val union = bounds.unionBounds() ?: return
        // Horizontally centred on the tap, vertically hung from it: the paste grows downward, the
        // way everything else placed on this canvas does. Centring vertically put half of what was
        // pasted above the tap, so a paste near the top landed with its head off the sheet.
        //
        // Clamped as one delta against the union rather than per object: coercing per object slides
        // whatever stuck out furthest back to the wall and leaves the rest, so a diagram pasted near
        // the corner arrives with its pieces on top of each other.
        val wanted = InkPoint(at.x - union.center.x, at.y - union.top)
        val (dx, dy) = PageBounds.clampTranslation(union, wanted.x, wanted.y)

        val pastedGroups = mutableMapOf<String, String>()
        fun pastedGroup(id: String?): String? = id?.let { pastedGroups.getOrPut(it, ::newId) }
        asOneAction(pageId) {
            if (sourceTexts.isNotEmpty()) {
                val pasted = sourceTexts.map { source ->
                    source.copy(id = newId(), x = source.x + dx, y = source.y + dy,
                        groupId = pastedGroup(source.groupId), blocks = source.blocks.map { it.copy(id = newId()) })
                }
                editTexts(pasted.map { it.id }.toSet()) { outlines ->
                    pasted.forEach { blocksById[it.id] = it.blocks }
                    outlines + pasted.map { text ->
                        OutlineBox(
                            id = text.id,
                            x = text.x,
                            y = text.y,
                            width = text.width,
                            minHeight = text.minHeight,
                            groupId = text.groupId,
                        )
                    }
                }
            }

            if (sourceTables.isNotEmpty()) {
                // Fresh ids all the way down — table, rows and cells — or two tables would share a block
                // map entry and typing in one would appear in the other. Unlocked, like every pasted
                // copy: one that arrived immovable would have to be unlocked before it could be moved.
                val pastedTables = sourceTables.map { source ->
                    source.withNewIds().copy(x = source.x + dx, y = source.y + dy, lockGroup = null, groupId = pastedGroup(source.groupId))
                }
                editTables(pastedTables.flatMap { it.contentCellIds() }.toSet()) { tables ->
                    pastedTables.forEach { table ->
                        val cells = table.contentCellIds().toSet()
                        table.rows.forEach { row ->
                            row.cells.forEach { if (it.id in cells) blocksById[it.id] = it.blocks }
                        }
                    }
                    tables + pastedTables
                }
            }

            if (sourceShapes.isNotEmpty()) {
                val pastedShapes = sourceShapes.map { source ->
                    source.translated(dx, dy).copy(
                        id = newId(),
                        lockGroup = null,
                        groupId = pastedGroup(source.groupId),
                        segments = source.segments
                            .map { it.copy(id = newId()) }
                            .map { it.translated(dx, dy) },
                    )
                }
                editShapes { it + pastedShapes }
            }

            if (sourceEquations.isNotEmpty()) {
                val pastedEquations = sourceEquations.map { source ->
                    source.translated(dx, dy).copy(id = newId(), lockGroup = null, groupId = pastedGroup(source.groupId))
                }
                editEquations { it + pastedEquations }
            }

            if (sourceGraphs.isNotEmpty()) {
                val pastedGraphs = sourceGraphs.map { source ->
                    source.translated(dx, dy).copy(id = newId(), lockGroup = null, groupId = pastedGroup(source.groupId))
                }
                editGraphs { it + pastedGraphs }
            }

            if (sourceImages.isNotEmpty()) {
                // A new frame over the same file. Nothing is retained for it: which pictures are still
                // wanted is read off the documents by `AttachmentSweep`, not off a count, and until the
                // paste lands the clipboard itself answers for them — [picturesHeldByEditor].
                val pastedImages = sourceImages.map { source ->
                    source.translated(dx, dy).copy(id = newId(), lockGroup = null, groupId = pastedGroup(source.groupId))
                }
                editImages { it + pastedImages }
            }

            if (sources.isEmpty()) return@asOneAction
            val before = _strokes.value
            val now = nextInkOperationTime()
            val copies = sources.map { source ->
                val stroke = source.translatedCopy(dx, dy)
                val entity = InkCodec.encodeCopy(
                    source = source,
                    stroke = stroke,
                    pageId = pageId,
                    groupId = pastedGroup(source.groupId),
                    now = now,
                )
                entity to PageStroke(
                    id = entity.id,
                    stroke = stroke,
                    brushFamily = entity.brushFamily,
                    brushVersion = entity.brushVersion,
                    stabilization = entity.stabilization,
                    colorFollowsTheme = entity.colorFollowsTheme,
                    groupId = entity.groupId,
                )
            }
            commitInkEdit(
                pageId = pageId,
                before = before,
                after = before + copies.map { it.second },
                mutation = InkHistoryMutation.AddStrokes(copies.map { it.first.id }),
            )
            viewModelScope.launch {
                inkMutations.withLock { repository.addStrokes(copies.map { it.first }) }
            }
        }
    }

    /**
     * Pastes what another app copied, with its top-left at [at]: plain or rich text becomes a text
     * box, a copied picture or a picture's address a picture, and an HTML table an editable table,
     * in the order the copy held them — see [CanvasPastePlan]. One step of Undo takes it all back.
     *
     * Several objects are stacked once the canvas has measured them ([pendingPasteLayout]), so each
     * keeps a margin from the next whatever its text wraps to. Until it lands, [pendingPastes] says
     * where it will.
     */
    private fun pasteFromClipboard(pageId: String, at: InkPoint) {
        val source = systemClipboard ?: return
        val marks = editorDefaults.value.asEditorMarks()
        val pending = PendingPaste(pageId, at)
        _pendingPastes.value += pending
        viewModelScope.launch {
            try {
                externalPaste.withLock { paste(source, marks, pageId, at) }
            } finally {
                _pendingPastes.value -= pending
            }
        }
    }

    /** One paste from another app, start to finish; [pasteFromClipboard] runs them one at a time. */
    private suspend fun paste(source: CanvasClipboardSource, marks: Set<Mark>, pageId: String, at: InkPoint) {
        val imported = mutableListOf<String>()
        try {
            val content = source.readContent()
            val plan = withContext(pasteDispatcher) { CanvasPastePlan(content, marks) }
            val outlines = coroutineScope {
                // Every picture starts downloading the moment the scan finds it, while the
                // tables and the text between them are read, all of them at once.
                val fetches = plan.pictures.map { picture ->
                    picture to async { pastedPicture(source, picture, content, marks, imported) }
                }
                val read = plan.runs.map { run -> async(pasteDispatcher) { run.read() } }.awaitAll()
                val items = plan.resolve(read)
                // A picture the paste turned out not to need — a copied bitmap won over the
                // markup — is not waited for.
                fetches.filter { (picture, _) -> items.none { it === picture } }.forEach { it.second.cancel() }
                items.mapNotNull { item ->
                    when (item) {
                        is CanvasPasteItem.Text -> Outline.Text.empty().copy(blocks = item.blocks)
                        is CanvasPasteItem.Table -> item.outline
                        is CanvasPasteItem.Image -> fetches.firstOrNull { it.first === item }?.second?.await()
                            ?: pastedPicture(source, item, content, marks, imported)
                    }
                }
            }
            val placed = if (outlines.size < 2) outlines else laidOut(outlines).outlines
            if (placed.isNotEmpty() && insertClipboardOutlines(pageId, placed, at.x, at.y)) {
                // Placed now, so kept; whatever was fetched and not placed is let go below.
                placed.filterIsInstance<Outline.Image>().forEach { imported.remove(it.attachmentId) }
            }
            DebugLog.i(DebugLog.CLIPBOARD) {
                "canvas paste: placed ${placed.size} objects from ${plan.runs.size} runs, ${plan.pictures.size} pictures"
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.i(DebugLog.CLIPBOARD) { "canvas paste failed: ${error.javaClass.simpleName}" }
        } finally {
            // A paste that did not land — the page changed under a download — places nothing.
            if (imported.isNotEmpty()) withContext(NonCancellable) { imported.forEach { attachments.release(it) } }
        }
    }

    /**
     * The picture [item] names, stored as an attachment, or the address it came from as text when it
     * cannot be had: a link that is not a picture after all, or no network.
     */
    private suspend fun pastedPicture(
        source: CanvasClipboardSource,
        item: CanvasPasteItem.Image,
        content: ClipboardContent,
        marks: Set<Mark>,
        imported: MutableList<String>,
    ): Outline? {
        val bytes = item.bytes ?: item.address?.let { source.imageBytes(it) }
        val picture = bytes?.let { attachments.import(it) }
        if (picture != null) {
            imported += picture.id
            val width = Outline.Image.DEFAULT_WIDTH
            return Outline.Image(
                id = newId(),
                attachmentId = picture.id,
                width = width,
                height = (width * picture.pixelHeight / picture.pixelWidth.coerceAtLeast(1))
                    .coerceAtLeast(Outline.Image.MIN_SIZE),
            )
        }
        DebugLog.i(DebugLog.CLIPBOARD) { "canvas paste: picture unavailable" }
        val fallback = item.address?.takeUnless { it.startsWith("data:", true) } ?: content.text
        return fallback?.takeIf { it.isNotBlank() }?.let { Outline.Text.empty().copy(blocks = plainPasteBlocks(it, marks)) }
    }

    /**
     * [outlines] stacked by the heights the canvas measures them at. Should no canvas answer — the
     * editor left the screen mid-paste — the document's own sizes stand in.
     */
    private suspend fun laidOut(outlines: List<Outline>, timeoutMs: Long = PASTE_LAYOUT_TIMEOUT_MS): StackedPaste {
        val request = CanvasPasteLayoutRequest(outlines)
        _pendingPasteLayout.value = request
        return try {
            val frames = withTimeoutOrNull(timeoutMs) { request.result.await() }
                ?: PasteFrames(outlines.associate { it.id to it.documentHeight() })
            StackedPaste(stackPastedOutlines(outlines, frames.heights, frames.insets), frames.contentBottom)
        } finally {
            if (_pendingPasteLayout.value === request) _pendingPasteLayout.value = null
        }
    }

    /**
     * Puts [pages] of an open document on the canvas, under whatever is already there, as one step of
     * Undo. A second document therefore follows the first instead of landing on top of it.
     *
     * From here it is the road a paste takes: the pieces are stacked by the heights the canvas measures
     * and placed by [insertClipboardOutlines]. False when nothing landed — the page changed while the
     * document was being read, or there was nothing on the chosen pages to place.
     */
    suspend fun insertImportedPages(
        importer: FileImporter,
        file: ImportedFile,
        pages: List<Int>,
        mode: FileImportMode,
    ): Boolean {
        val pageId = _uiState.value.selectedPageId ?: return false
        if (readOnlyPageId == pageId) return false
        val imported = mutableListOf<String>()
        try {
            val outlines = when (mode) {
                FileImportMode.Objects -> importedObjects(importer, file, pages, imported)
                FileImportMode.Pictures -> importedPagePictures(importer, file, pages, imported)
            }
            if (outlines.isEmpty()) return false
            // Asked even of a single object, because the same answer says where the page's content
            // ends. Given longer than a paste: a long document is many text boxes to measure, and the
            // estimate this falls back on would stack them on top of one another.
            val layout = laidOut(outlines, PASTE_LAYOUT_TIMEOUT_MS + outlines.size * MEASURE_ALLOWANCE_MS)
            val top = importTop(layout.contentBottom)
            val landed = insertClipboardOutlines(pageId, layout.outlines, viewportOrigin.x + INSERT_MARGIN, top)
            if (landed) {
                layout.outlines.filterIsInstance<Outline.Image>().forEach { imported.remove(it.attachmentId) }
                _canvasScrollTarget.value = CanvasScrollTarget(pageId, top)
            }
            return landed
        } finally {
            if (imported.isNotEmpty()) withContext(NonCancellable) { imported.forEach { attachments.release(it) } }
        }
    }

    /**
     * The height an imported document starts at: a margin under the page's last content, or on a page
     * with nothing on it, where the user is looking.
     *
     * [contentBottom] is the canvas's own figure, which knows how its text wrapped. A page no canvas
     * answered for gets the document's estimate; better a rough place below the content than on top.
     */
    private fun importTop(contentBottom: Float?): Float {
        val saved = currentPageSave()?.doc
        if (saved != null && saved.outlines.isEmpty() && _strokes.value.isEmpty()) {
            val titleFloor = if (_uiState.value.pageStyle.hideTitle) 0f else PageStyle.TITLE_BAND_DP
            return maxOf(viewportOrigin.y + INSERT_MARGIN, titleFloor)
        }
        val bottom = contentBottom ?: maxOf(
            saved?.outlines?.maxOfOrNull { it.y + it.documentHeight() } ?: 0f,
            _strokes.value.maxOfOrNull { it.pageBounds?.bottom ?: 0f } ?: 0f,
        )
        return bottom + INSERT_MARGIN
    }

    private suspend fun importedObjects(
        importer: FileImporter,
        file: ImportedFile,
        pages: List<Int>,
        imported: MutableList<String>,
    ): List<Outline> = importer.objects(file, pages, editorDefaults.value.asEditorMarks()).mapNotNull { item ->
        when (item) {
            is CanvasPasteItem.Text -> Outline.Text.empty().copy(blocks = item.blocks)
            is CanvasPasteItem.Table -> item.outline
            is CanvasPasteItem.Image -> {
                val stored = item.bytes?.let { attachments.import(it) } ?: return@mapNotNull null
                imported += stored.id
                val width = item.widthDp ?: Outline.Image.DEFAULT_WIDTH
                Outline.Image(
                    id = newId(),
                    attachmentId = stored.id,
                    width = width,
                    height = item.heightDp ?: (width * stored.pixelHeight / stored.pixelWidth.coerceAtLeast(1))
                        .coerceAtLeast(Outline.Image.MIN_SIZE),
                )
            }
        }
    }

    private suspend fun importedPagePictures(
        importer: FileImporter,
        file: ImportedFile,
        pages: List<Int>,
        imported: MutableList<String>,
    ): List<Outline> = pages.sorted().mapNotNull { index ->
        val size = file.pages.getOrNull(index) ?: return@mapNotNull null
        val bitmap = importer.pagePicture(file, index) ?: return@mapNotNull null
        val stored = attachments.importDrawn(bitmap)
        bitmap.recycle()
        imported += stored.id
        val width = pagePictureWidth(size.widthDp)
        Outline.Image(
            id = newId(),
            attachmentId = stored.id,
            width = width,
            height = width * size.heightDp / size.widthDp.coerceAtLeast(1f),
        )
    }

    /**
     * How wide a page of a document lands: across the view, up to its real size, and never so small
     * that it is narrower than a text box. Real size is what an A4 page is at 100%, and a picture of a
     * page bigger than that would only be a blurrier one.
     */
    private fun pagePictureWidth(pageWidthDp: Float): Float {
        val room = viewportWidth - INSERT_MARGIN * 2
        return minOf(pageWidthDp, maxOf(Outline.Text.DEFAULT_WIDTH, room))
    }

    /** The canvas's answer to [pendingPasteLayout]: how tall it draws each outline. */
    fun completePasteLayout(request: CanvasPasteLayoutRequest, frames: PasteFrames) {
        if (_pendingPasteLayout.value !== request) return
        request.result.complete(frames)
    }

    /**
     * Puts [outlines] on [pageId] with their top-left at ([x], [y]), as one step of Undo. Refused,
     * returning false, when that page is no longer the one open or cannot be edited, which is what a
     * paste that waited for a download finds after the user has moved on.
     */
    fun insertClipboardOutlines(pageId: String, outlines: List<Outline>, x: Float, y: Float): Boolean {
        if (_uiState.value.selectedPageId != pageId || readOnlyPageId == pageId) return false
        if (outlines.isEmpty() || !x.isFinite() || !y.isFinite()) return false
        val titleFloor = if (_uiState.value.pageStyle.hideTitle) 0f else PageStyle.TITLE_BAND_DP
        val left = x.coerceAtLeast(0f)
        val top = y.coerceAtLeast(titleFloor)
        val texts = outlines.filterIsInstance<Outline.Text>()
            .map { it.copy(id = newId(), x = left + it.x, y = top + it.y) }
        val tables = outlines.filterIsInstance<Outline.Table>()
            .map { it.withNewIds().copy(x = left + it.x, y = top + it.y, lockGroup = null) }
        val images = outlines.filterIsInstance<Outline.Image>()
            .map { it.copy(id = newId(), x = left + it.x, y = top + it.y, lockGroup = null) }
        asOneAction(pageId) {
            if (texts.isNotEmpty()) {
                editTexts(texts.map { it.id }.toSet()) { boxes ->
                    texts.forEach { blocksById[it.id] = it.blocks }
                    boxes + texts.map { OutlineBox(id = it.id, x = it.x, y = it.y, width = it.width, minHeight = it.minHeight) }
                }
            }
            if (tables.isNotEmpty()) {
                editTables(tables.flatMap { it.contentCellIds() }.toSet()) { existing ->
                    tables.forEach { table ->
                        table.rows.forEach { row -> row.cells.forEach { blocksById[it.id] = it.blocks } }
                    }
                    existing + tables
                }
            }
            if (images.isNotEmpty()) editImages { it + images }
        }
        // As after a picture is inserted: nothing armed, so the next tap reaches what was pasted.
        _tool.value = DrawTool.None
        return true
    }

    fun recolorInk(ids: Set<String>, colorArgb: Int) {
        if (ids.isEmpty()) return
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val before = _strokes.value
        val oldColors = before.filter { it.id in ids }
            .associate { it.id to StrokeColor(it.stroke.brush.colorIntArgb, it.colorFollowsTheme) }
        // An automatic stroke whose resolved colour already matches is still a change: it is about
        // to stop following the canvas, which the colour alone cannot tell you.
        if (oldColors.isEmpty()) return
        if (oldColors.values.all { it.argb == colorArgb && it.followsTheme == false }) return
        val newColors = oldColors.keys.associateWith { StrokeColor(colorArgb, followsTheme = false) }
        commitInkEdit(
            pageId = pageId,
            before = before,
            after = before.recolor(oldColors.keys, colorArgb),
            mutation = InkHistoryMutation.RecolorStrokes(oldColors, newColors),
        )
        viewModelScope.launch {
            inkMutations.withLock { repository.setInkColors(newColors) }
        }
    }

    /** Groups document objects and ink together in one undo step, independently of locks. */
    fun toggleSelectionGroup(selection: CanvasSelection) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId || !selection.canGroup) return
        val state = _uiState.value
        val found = state.outlines.count { it.id in selection.textIds } +
            state.shapes.count { it.id in selection.shapeIds } + state.tables.count { it.id in selection.tableIds } +
            state.equations.count { it.id in selection.equationIds } + state.images.count { it.id in selection.imageIds } +
            state.graphs.count { it.id in selection.graphIds } + _strokes.value.filter { it.id in selection.inkIds }.distinctBy { it.id }.size
        if (found != selection.memberCount) return
        val group = if (selection.groupId != null) null else newId()
        asOneAction(pageId) {
            editTexts(emptySet()) { boxes -> boxes.map { if (it.id in selection.textIds) it.copy(groupId = group) else it } }
            editShapes { items -> items.map { if (it.id in selection.shapeIds) it.copy(groupId = group) else it } }
            editTables { items -> items.map { if (it.id in selection.tableIds) it.copy(groupId = group) else it } }
            editEquations { items -> items.map { if (it.id in selection.equationIds) it.copy(groupId = group) else it } }
            editImages { items -> items.map { if (it.id in selection.imageIds) it.copy(groupId = group) else it } }
            editGraphs { items -> items.map { if (it.id in selection.graphIds) it.copy(groupId = group) else it } }
            setInkGroup(selection.inkIds, group)
        }
    }

    fun moveTexts(ids: Set<String>, dx: Float, dy: Float) {
        editTexts(emptySet()) { boxes -> boxes.map {
            if (it.id in ids) it.copy(x = it.x + dx, y = it.y + dy) else it
        } }
    }

    fun resizeTexts(ids: Set<String>, anchorX: Float, anchorY: Float, scaleX: Float, scaleY: Float) {
        editTexts(emptySet()) { boxes -> boxes.map {
            if (it.id in ids) it.copy(x = anchorX + (it.x - anchorX) * scaleX,
                y = anchorY + (it.y - anchorY) * scaleY, width = (it.width * scaleX).coerceIn(MIN_OUTLINE_WIDTH, MAX_OUTLINE_WIDTH),
                minHeight = (it.minHeight * scaleY).coerceIn(0f, MAX_OUTLINE_HEIGHT)) else it
        } }
    }

    fun groupInk(ids: Set<String>) { if (ids.size > 1) setInkGroup(ids, newId()) }

    fun ungroupInk(ids: Set<String>) = setInkGroup(ids, null)

    private fun setInkGroup(ids: Set<String>, groupId: String?) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val before = _strokes.value
        val oldGroups = before.filter { it.id in ids }.associate { it.id to it.groupId }
        if (oldGroups.isEmpty() || oldGroups.values.all { it == groupId }) return
        val newGroups = oldGroups.keys.associateWith { groupId }
        commitInkEdit(
            pageId = pageId,
            before = before,
            after = before.regroup(newGroups),
            mutation = InkHistoryMutation.RegroupStrokes(oldGroups, newGroups),
        )
        viewModelScope.launch {
            inkMutations.withLock { repository.setInkGroups(newGroups) }
        }
    }

    private fun erase(mask: Stroke, mode: EraserMode) {
        val pageId = _uiState.value.selectedPageId ?: return
        if (readOnlyPageId == pageId) return
        val candidates = _strokes.value
        changePendingInkEdits(pageId, 1)
        viewModelScope.launch {
            try {
                inkMutations.withLock {
                    val targetIds = withContext(inkDispatcher) { candidates.targetsFor(mask) }
                    if (targetIds.isEmpty()) return@withLock
                    // A stroke completed while the mask geometry was being calculated was not a
                    // target, but it is part of both snapshots and must not disappear from the canvas.
                    val before = if (_uiState.value.selectedPageId == pageId) _strokes.value else candidates
                    val updated = withContext(inkDispatcher) {
                        when (mode) {
                            EraserMode.Normal -> before.subtract(mask, targetIds)
                            EraserMode.Object -> before.eraseObjects(mask, targetIds)
                        }
                    }
                    val erase = InkCodec.encodeErase(mask, pageId, mode, now = nextInkOperationTime())
                    repository.addPartialErase(erase, targetIds)
                    // A separate transaction from the erase on purpose: that one is the user's and
                    // travels to the server, this one is bookkeeping and must not. Dying between the
                    // two costs nothing — the next open of this page collects them.
                    val surviving = updated.mapTo(HashSet(updated.size)) { it.id }
                    repository.collectErasedAwayStrokes(targetIds.filterNot { it in surviving })
                    commitInkEdit(
                        pageId = pageId,
                        before = before,
                        after = updated,
                        mutation = InkHistoryMutation.EraseOperation(erase.id),
                    )
                }
            } finally {
                changePendingInkEdits(pageId, -1)
            }
        }
    }

    /**
     * Reverts the last committed action on the open page's canvas, of whichever kind it was.
     *
     * The pending-ink guard covers the whole ring rather than the ink half alone. An erase resolves
     * its geometry off-thread, and until it commits the page's *last action* is not yet known — so
     * stepping back past it would take out whatever came before while the erase landed on top.
     */
    fun undoCanvas() {
        val pageId = _uiState.value.selectedPageId ?: return
        if ((pendingInkEditsByPage[pageId] ?: 0) > 0) return
        val history = canvasHistoryByPage[pageId] ?: return
        typingRun = null
        // A text step for a container no longer on the page has nothing left to undo.
        while (true) {
            val entry = history.undo.removeLastOrNull() ?: break
            if (entry is CanvasHistoryEntry.Text && !holdsText(entry.change.outlineId)) continue
            history.redo += entry
            applyHistoryEntry(entry, applied = false)
            break
        }
        publishCanvasUndoState(pageId)
    }

    /** Reapplies the next action previously removed by [undoCanvas]. */
    fun redoCanvas() {
        val pageId = _uiState.value.selectedPageId ?: return
        if ((pendingInkEditsByPage[pageId] ?: 0) > 0) return
        val history = canvasHistoryByPage[pageId] ?: return
        typingRun = null
        while (true) {
            val entry = history.redo.removeLastOrNull() ?: break
            if (entry is CanvasHistoryEntry.Text && !holdsText(entry.change.outlineId)) continue
            history.undo += entry
            applyHistoryEntry(entry, applied = true)
            break
        }
        publishCanvasUndoState(pageId)
    }

    /** One step in either direction: [applied] true replays the action, false takes it back. */
    private fun applyHistoryEntry(entry: CanvasHistoryEntry, applied: Boolean) {
        lastPage?.edited(_uiState.value.selectedPageId)
        when (entry) {
            is CanvasHistoryEntry.Ink -> {
                _strokes.value = if (applied) entry.after else entry.before
                persistInkHistoryEntry(entry, applied)
            }
            // The document is the shape's storage, so putting the list back *is* the undo — and the
            // same autosave every other document edit rides carries it to disk.
            is CanvasHistoryEntry.Shapes -> {
                _uiState.value = _uiState.value.copy(
                    shapes = if (applied) entry.after else entry.before,
                )
                edits.tryEmit(Unit)
            }
            // One half, one place: an equation's source is the object, so the list is the whole of it.
            is CanvasHistoryEntry.Equations -> {
                _uiState.value = _uiState.value.copy(
                    equations = if (applied) entry.after else entry.before,
                )
                edits.tryEmit(Unit)
            }
            is CanvasHistoryEntry.Graphs -> {
                _uiState.value = _uiState.value.copy(
                    graphs = if (applied) entry.after else entry.before,
                )
                edits.tryEmit(Unit)
            }
            // One half too, and deliberately so: the picture's bytes are not in the history and are
            // not touched by it. An undone delete restores a frame whose file was never removed.
            is CanvasHistoryEntry.Images -> {
                _uiState.value = _uiState.value.copy(
                    images = if (applied) entry.after else entry.before,
                )
                edits.tryEmit(Unit)
            }
            // A container is two halves in two places, so both move together or a restored box comes
            // back blank — see [CanvasHistoryEntry.Texts].
            is CanvasHistoryEntry.Texts -> {
                val blocks = if (applied) entry.blocksAfter else entry.blocksBefore
                blocks.forEach { (id, value) ->
                    if (value == null) blocksById.remove(id) else blocksById[id] = value
                }
                _uiState.value = _uiState.value.copy(
                    outlines = if (applied) entry.after else entry.before,
                    // The containers are rebuilt from scratch, because an `OutlineEditText` holds its
                    // own text and will not notice that the list behind it changed.
                    pageRevision = _uiState.value.pageRevision + 1,
                )
                edits.tryEmit(Unit)
            }
            // Both halves together, or an undone row deletion comes back with empty cells — the same
            // discipline [Texts] keeps, one dimension larger.
            is CanvasHistoryEntry.Tables -> {
                val blocks = if (applied) entry.blocksAfter else entry.blocksBefore
                blocks.forEach { (id, value) ->
                    if (value == null) blocksById.remove(id) else blocksById[id] = value
                }
                _uiState.value = _uiState.value.copy(
                    tables = if (applied) entry.after else entry.before,
                    pageRevision = _uiState.value.pageRevision + 1,
                )
                edits.tryEmit(Unit)
            }
            // Backwards on the way out, forwards on the way in. The parts of one composite touch
            // different halves of the state and commute in practice, but a history that works only
            // because its steps happen not to interfere is waiting for the first pair that does.
            is CanvasHistoryEntry.Composite -> {
                val parts = if (applied) entry.parts else entry.parts.asReversed()
                parts.forEach { applyHistoryEntry(it, applied) }
            }
            // In the editor that holds the text, which takes the caret back to where it changed;
            // the page is not rebuilt, so every other box keeps its caret and its keyboard.
            is CanvasHistoryEntry.Text -> {
                val change = entry.change
                val blocks = if (applied) change.after else change.before
                blocksById[change.outlineId] = blocks
                _textRestores.tryEmit(TextRestore(change.outlineId, blocks,
                    if (applied) change.selectionAfter else change.selectionBefore))
                edits.tryEmit(Unit)
            }
        }
    }

    /**
     * Collects everything [body] records into a single entry on the ring — see
     * [CanvasHistoryEntry.Composite] for when that is right and when it is not.
     *
     * The ring is diverted rather than the entries post-processed: each kind's edit funnel applies
     * the origin-corner invariant, wakes autosave and decides that an edit changing nothing is not
     * an edit. Taking their entries as they are produced costs a redirect in [pushHistory] and
     * leaves every funnel as it was.
     *
     * Nesting is a no-op rather than an error: the outermost call owns the group.
     */
    private inline fun asOneAction(pageId: String, body: () -> Unit) {
        if (historyGroup != null) {
            body()
            return
        }
        val collected = mutableListOf<CanvasHistoryEntry>()
        historyGroup = collected
        try {
            body()
        } finally {
            historyGroup = null
        }
        when (collected.size) {
            // Nothing moved — an edit that changes nothing is not an edit, at this level too.
            0 -> Unit
            // One kind's action is that kind's entry. Wrapping it would only cost the coalescing
            // in [pushHistory] the ability to see what it is.
            1 -> pushHistory(pageId, collected.first())
            else -> pushHistory(pageId, CanvasHistoryEntry.Composite(collected.toList()))
        }
    }

    private fun commitInkEdit(
        pageId: String,
        before: List<PageStroke>,
        after: List<PageStroke>,
        mutation: InkHistoryMutation,
    ) {
        pushHistory(pageId, CanvasHistoryEntry.Ink(before, after, mutation))
        if (_uiState.value.selectedPageId == pageId) _strokes.value = after
    }

    /**
     * Records one action, dropping the redo branch it leaves behind.
     *
     * Consecutive shape edits naming the same [CanvasHistoryEntry.Shapes.coalesceKey] within
     * [SHAPE_COALESCE_MS] fold into the entry already on the stack: its before stays where the run
     * started and its after moves forward, which makes a slider one undo rather than one per step.
     */
    private fun pushHistory(pageId: String, entry: CanvasHistoryEntry) {
        // Every action Undo can take back is the user working on this page — ink included, which
        // never goes through the autosave signal.
        lastPage?.edited(pageId)
        // Being collected into one action. Nothing else may happen yet — in particular the redo
        // branch must not be dropped and the buttons must not be republished until the whole action
        // has landed, or a half-built composite would already be on the ring.
        historyGroup?.let {
            it += entry
            return
        }
        val history = canvasHistoryByPage.getOrPut(pageId, ::PageCanvasHistory)
        val previous = history.undo.lastOrNull()

        val shapesCoalesce = entry is CanvasHistoryEntry.Shapes &&
            entry.coalesceKey != null &&
            previous is CanvasHistoryEntry.Shapes &&
            previous.coalesceKey == entry.coalesceKey &&
            entry.atMillis - previous.atMillis <= SHAPE_COALESCE_MS

        // The same rule for a table's dragged column boundary or border-width slider. Only entries
        // that touched no cells may fold together — one that added or removed a row carries a block
        // map, and merging two of those would drop the first one's.
        val tablesCoalesce = entry is CanvasHistoryEntry.Tables &&
            entry.coalesceKey != null &&
            entry.blocksAfter.isEmpty() &&
            previous is CanvasHistoryEntry.Tables &&
            previous.coalesceKey == entry.coalesceKey &&
            previous.blocksAfter.isEmpty() &&
            entry.atMillis - previous.atMillis <= SHAPE_COALESCE_MS

        // And again for an equation, which has one stream worth folding: the toolkit's colour picker.
        val equationsCoalesce = entry is CanvasHistoryEntry.Equations &&
            entry.coalesceKey != null &&
            previous is CanvasHistoryEntry.Equations &&
            previous.coalesceKey == entry.coalesceKey &&
            entry.atMillis - previous.atMillis <= SHAPE_COALESCE_MS

        // The graph's colour picker and its zoom buttons, pressed in a run, are one change each.
        val graphsCoalesce = entry is CanvasHistoryEntry.Graphs &&
            entry.coalesceKey != null &&
            previous is CanvasHistoryEntry.Graphs &&
            previous.coalesceKey == entry.coalesceKey &&
            entry.atMillis - previous.atMillis <= SHAPE_COALESCE_MS

        if (graphsCoalesce) {
            history.undo[history.undo.lastIndex] = previous.copy(
                after = entry.after,
                atMillis = entry.atMillis,
            )
        } else if (equationsCoalesce) {
            history.undo[history.undo.lastIndex] = previous.copy(
                after = entry.after,
                atMillis = entry.atMillis,
            )
        } else if (shapesCoalesce) {
            history.undo[history.undo.lastIndex] = previous.copy(
                after = entry.after,
                atMillis = entry.atMillis,
            )
        } else if (tablesCoalesce) {
            history.undo[history.undo.lastIndex] = previous.copy(
                after = entry.after,
                atMillis = entry.atMillis,
            )
        } else {
            history.undo += entry
            if (history.undo.size > CANVAS_HISTORY_LIMIT) history.undo.removeAt(0)
        }
        // The abandoned operations are already tombstoned by their undo. Keeping their database
        // rows preserves sync history; only their in-memory route back is discarded.
        history.redo.clear()
        if (_uiState.value.selectedPageId == pageId) publishCanvasUndoState(pageId)
    }

    /**
     * Every picture this editor can put back on a page without reading the database: the open
     * page's own, and those named by any undo or redo entry of any page, including an action still
     * being collected. Registered with [AttachmentStore.hold] so the picture sweep keeps them.
     */
    private fun picturesHeldByEditor(): Set<String> = buildSet {
        _uiState.value.images.forEach { add(it.attachmentId) }
        // A copied picture can outlive the frame it was copied from: deleting the original and
        // pasting on another page is cut and paste by hand, and the paste must still find the file.
        clipboard.images.forEach { add(it.attachmentId) }
        canvasHistoryByPage.values.forEach { history ->
            history.undo.forEach { addPicturesOf(it) }
            history.redo.forEach { addPicturesOf(it) }
        }
        historyGroup?.forEach { addPicturesOf(it) }
    }

    private fun MutableSet<String>.addPicturesOf(entry: CanvasHistoryEntry) {
        when (entry) {
            is CanvasHistoryEntry.Images -> {
                entry.before.forEach { add(it.attachmentId) }
                entry.after.forEach { add(it.attachmentId) }
            }
            is CanvasHistoryEntry.Composite -> entry.parts.forEach { addPicturesOf(it) }
            else -> Unit
        }
    }

    override fun onCleared() {
        attachments.releaseHold(this)
        super.onCleared()
    }

    private fun publishCanvasUndoState(pageId: String? = _uiState.value.selectedPageId) {
        val history = pageId?.let(canvasHistoryByPage::get)
        val pending = pageId != null && (pendingInkEditsByPage[pageId] ?: 0) > 0
        _canvasUndoState.value = CanvasUndoState(
            canUndo = !pending && history?.undo?.isNotEmpty() == true,
            canRedo = !pending && history?.redo?.isNotEmpty() == true,
        )
    }

    private fun changePendingInkEdits(pageId: String, delta: Int) {
        val count = ((pendingInkEditsByPage[pageId] ?: 0) + delta).coerceAtLeast(0)
        if (count == 0) pendingInkEditsByPage.remove(pageId) else pendingInkEditsByPage[pageId] = count
        if (_uiState.value.selectedPageId == pageId) publishCanvasUndoState(pageId)
        // The edit that stood an arrival down has landed, so the page can be rebuilt around it now.
        if (count == 0 && deferredInkAbsorption && _uiState.value.selectedPageId == pageId) {
            absorbRemoteInk(pageId, remoteInkGeneration(pageId))
        }
    }

    private fun persistInkHistoryEntry(entry: CanvasHistoryEntry.Ink, applied: Boolean) {
        viewModelScope.launch {
            inkMutations.withLock {
                when (val mutation = entry.mutation) {
                    is InkHistoryMutation.AddStrokes -> if (applied) {
                        repository.restoreStrokes(mutation.ids)
                    } else {
                        repository.eraseStrokes(mutation.ids)
                    }
                    is InkHistoryMutation.EraseStrokes -> if (applied) {
                        repository.eraseStrokes(mutation.ids)
                    } else {
                        repository.restoreStrokes(mutation.ids)
                    }
                    is InkHistoryMutation.EraseOperation ->
                        repository.setPartialEraseActive(mutation.id, applied)
                    is InkHistoryMutation.MoveOperation ->
                        repository.setInkMoveActive(mutation.id, applied)
                    is InkHistoryMutation.RecolorStrokes ->
                        repository.setInkColors(if (applied) mutation.after else mutation.before)
                    is InkHistoryMutation.RegroupStrokes ->
                        repository.setInkGroups(if (applied) mutation.after else mutation.before)
                }
            }
        }
    }

    private fun nextInkOperationTime(): Long =
        maxOf(System.currentTimeMillis(), lastInkOperationAt + 1).also { lastInkOperationAt = it }

    /**
     * Persists a pen. Every field on it is a preference, so the write goes to DataStore and the
     * open document is not touched — changing your pen is not an edit to the page.
     */
    fun updatePen(index: Int, preset: PenPreset) {
        viewModelScope.launch { penSettingsStore.setPen(index, preset) }
    }

    /**
     * Puts a colour mixed on the wheel at the head of the swatch row, dropping its tail.
     *
     * Separate from [updatePen] because the two write different things: the pen takes the colour,
     * and the row remembers it. A pen picking an existing swatch does not disturb the row.
     */
    fun addPaletteColor(argb: Int) {
        viewModelScope.launch { penSettingsStore.addPaletteColor(argb) }
    }

    // --- pages, sections, notebooks -------------------------------------------------------------

    fun createNotebook(name: String) {
        viewModelScope.launch {
            val id = repository.createNotebook(name.ifBlank { "New Notebook" })
            val sectionId = repository.createSection(id, "New Section")
            selectSection(sectionId)
        }
    }

    fun createSection(notebookId: String, name: String) {
        viewModelScope.launch {
            val id = repository.createSection(notebookId, name.ifBlank { "New Section" })
            selectSection(id)
            addPage()
        }
    }

    fun addPage() {
        val sectionId = selectedSection.value ?: return
        viewModelScope.launch {
            persist()
            // Read from the store rather than [editorDefaults], which holds the fallback until the
            // store's first read lands and would rule a page created in that gap wrongly.
            val ruling = editorDefaultsStore.defaults.first().ruleLines
            val id = repository.createPage(sectionId, style = PageStyle(ruleLines = ruling))
            openPage(id)
        }
    }

    fun renameSection(sectionId: String, name: String) {
        viewModelScope.launch { repository.renameSection(sectionId, name) }
    }

    fun renameNotebook(notebookId: String, name: String) {
        viewModelScope.launch { repository.renameNotebook(notebookId, name) }
    }

    /** For the delete confirmation, which says how many pages go with the section. */
    suspend fun sectionContents(sectionId: String): SectionContents = SectionContents(
        pages = repository.pageCount(sectionId),
        blank = repository.sectionIsBlank(sectionId),
    )

    /**
     * What a notebook would take with it, for its delete confirmation.
     *
     * Both halves are metadata-only reads — `pages` never touches `page_content` — so counting the
     * contents of a large notebook costs no document decoding.
     */
    suspend fun notebookContents(notebookId: String): NotebookContents = NotebookContents(
        sections = repository.sectionsInNotebook(notebookId).size,
        pages = repository.pagesInNotebook(notebookId).size,
        blank = repository.notebookIsBlank(notebookId),
    )

    fun deleteSection(sectionId: String) {
        val sectionName = _uiState.value.tree
            .flatMap { it.liveSections }
            .firstOrNull { it.id == sectionId }
            ?.name
            .orEmpty()
        viewModelScope.launch {
            if (selectedSection.value == sectionId) persist()
            val outcome = repository.deleteSection(sectionId)
            deletionNoticeChannel.send(
                noticeFor(
                    outcome = outcome,
                    key = DeletedItemKey(sectionId, DeletedItemKind.Section),
                    name = sectionName.ifBlank { "Section" },
                    subject = "section",
                ),
            )
            if (selectedSection.value == sectionId) {
                closeOpenSection()
                _uiState.value.tree.firstOrNull()?.liveSections?.firstOrNull()?.let { selectSection(it.id) }
            }
        }
    }

    /**
     * Tombstones a whole notebook.
     *
     * Only the notebook row is soft-deleted; its sections and pages keep their own `deletedAt` null
     * (see `NotesRepository.deleteNotebook`), which makes an eventual undelete a one-row write. So
     * nothing downstream notices the sections have gone out of reach: the tree flow drops the
     * notebook, but `selectedSection` would go on pointing into it. The selection is moved off it
     * explicitly, using the membership read before the write.
     */
    fun deleteNotebook(notebookId: String) {
        val notebookName = _uiState.value.tree
            .firstOrNull { it.notebook.id == notebookId }
            ?.notebook
            ?.name
            .orEmpty()
        viewModelScope.launch {
            val owned = _uiState.value.tree
                .firstOrNull { it.notebook.id == notebookId }
                ?.liveSections.orEmpty()
                .map { it.id }
                .toSet()
            if (selectedSection.value in owned) persist()
            val outcome = repository.deleteNotebook(notebookId)
            deletionNoticeChannel.send(
                noticeFor(
                    outcome = outcome,
                    key = DeletedItemKey(notebookId, DeletedItemKind.Notebook),
                    name = notebookName.ifBlank { "Notebook" },
                    subject = "notebook",
                ),
            )
            if (selectedSection.value in owned) {
                closeOpenSection()
                // Explicitly not `tree.firstOrNull()`: the flow may not have re-emitted yet, so the
                // deleted notebook can still be at the front of the list this reads.
                _uiState.value.tree
                    .firstOrNull { it.notebook.id != notebookId }
                    ?.liveSections?.firstOrNull()
                    ?.let { selectSection(it.id) }
            }
        }
    }

    /**
     * Takes a notebook off the rail. Nothing is deleted.
     *
     * The selection dance is [deleteNotebook]'s, for the same reason: the tree flow stops carrying
     * the notebook, but `selectedSection` would go on pointing inside it. There is no undo notice
     * because the shelf itself is the undo, one command away on the File tab.
     */
    fun closeNotebook(notebookId: String) {
        viewModelScope.launch {
            val owned = _uiState.value.tree
                .firstOrNull { it.notebook.id == notebookId }
                ?.liveSections.orEmpty()
                .map { it.id }
                .toSet()
            if (selectedSection.value in owned) persist()
            repository.closeNotebook(notebookId)
            if (selectedSection.value in owned) {
                closeOpenSection()
                // As in `deleteNotebook`: the flow may not have re-emitted, so the notebook that
                // just left can still be at the front of the list this reads.
                _uiState.value.tree
                    .firstOrNull { it.notebook.id != notebookId }
                    ?.liveSections?.firstOrNull()
                    ?.let { selectSection(it.id) }
            }
        }
    }

    /** Puts a closed notebook back on the rail, and selects it so the press has somewhere to land. */
    fun reopenNotebook(notebookId: String) {
        viewModelScope.launch {
            repository.reopenNotebook(notebookId)
            repository.sectionsInNotebook(notebookId).firstOrNull()?.let { selectSection(it.id) }
        }
    }

    /** The shelf, for the Closed Notebooks screen. */
    val closedNotebooks: Flow<List<ClosedNotebook>> = repository.observeClosedNotebooks()

    /** Empties the editor of a section that has just been deleted, before anything else is chosen. */
    private fun closeOpenSection() {
        selectedSection.value = null
        _uiState.value = _uiState.value.copy(
            selectedSectionId = null,
            selectedPageId = null,
            pages = emptyList(),
            outlines = emptyList(),
        )
        _strokes.value = emptyList()
        _inkReadyPageId.value = null
        publishCanvasUndoState(null)
    }

    fun deletePage(pageId: String) {
        val pageName = _uiState.value.pages
            .firstOrNull { it.id == pageId }
            ?.title
            .orEmpty()
            .ifBlank { "Untitled page" }
        viewModelScope.launch {
            if (_uiState.value.selectedPageId == pageId) persist()
            val outcome = repository.deletePage(pageId)
            deletionNoticeChannel.send(
                noticeFor(
                    outcome = outcome,
                    key = DeletedItemKey(pageId, DeletedItemKind.Page),
                    name = pageName,
                    subject = "page",
                ),
            )
        }
    }

    /**
     * What to say about a delete that has already happened.
     *
     * A flush gets no key, so the snackbar offers no Undo — there is nothing left to restore. It
     * says so in words too: "deleted for good" is the only warning that this one did not go to
     * Deleted Items, given after the fact rather than as a second dialog because what was thrown
     * away was, by construction, nothing.
     */
    private fun noticeFor(
        outcome: DeletionOutcome,
        key: DeletedItemKey,
        name: String,
        subject: String,
    ): DeletionNotice = when (outcome) {
        DeletionOutcome.Tombstoned -> DeletionNotice(key, "$name moved to Deleted items.")
        DeletionOutcome.Flushed -> DeletionNotice(null, "Empty $subject deleted for good.")
    }

    /** Restores one item from either the durable pane or a transient snackbar action. */
    fun restoreDeletedItem(key: DeletedItemKey) {
        if (_deletedItemsStatus.value.restoring != null) return
        val item = deletedItems.value.items.firstOrNull { it.key == key }
        val label = item?.name ?: key.kind.displayName
        _deletedItemsStatus.value = DeletedItemsStatus(restoring = key)
        viewModelScope.launch {
            try {
                val restored = repository.restoreDeletedItem(key)
                _deletedItemsStatus.value = if (restored) {
                    DeletedItemsStatus(message = "$label was restored.")
                } else {
                    DeletedItemsStatus(
                        error = "$label is not currently available to restore. Check Deleted Items.",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _deletedItemsStatus.value = DeletedItemsStatus(
                    error = "$label could not be restored.",
                )
            }
        }
    }

    fun clearDeletedItemsStatus() {
        if (_deletedItemsStatus.value.restoring == null) {
            _deletedItemsStatus.value = DeletedItemsStatus()
        }
    }

    /**
     * Commits a drag in the page list. [orderedIds] is the whole section in its new order, because
     * that is what a drop produces and it is the one form that cannot be misapplied to a list that
     * moved underneath it — see `NotesRepository.reorderPages`.
     */
    fun reorderPages(orderedIds: List<String>) {
        val sectionId = selectedSection.value ?: return
        viewModelScope.launch { repository.reorderPages(sectionId, orderedIds) }
    }

    /** The same, for a notebook's sections. Order is per-notebook, so the notebook is named. */
    fun reorderSections(notebookId: String, orderedIds: List<String>) {
        viewModelScope.launch { repository.reorderSections(notebookId, orderedIds) }
    }

    fun setTitle(title: String) {
        val pageId = _uiState.value.selectedPageId ?: return
        renamePage(pageId, title)
    }

    /** Renames a list row without opening it, and keeps the open page's title in sync. */
    fun renamePage(pageId: String, title: String) {
        if (_uiState.value.selectedPageId == pageId) {
            _uiState.value = _uiState.value.copy(title = title)
            lastPage?.edited(pageId)
        }
        viewModelScope.launch { repository.renamePage(pageId, title) }
    }

    /** Builds one immutable save from the currently loaded editor state. */
    private fun currentPageSave(): PendingPageSave? {
        val state = _uiState.value
        val pageId = state.selectedPageId ?: return null
        // The page's stored content could not be read, so anything shown is a placeholder rather
        // than the user's work. Writing it would destroy the real content.
        if (readOnlyPageId == pageId) return null

        val outlines = mutableListOf<Outline.Text>()
        for (box in state.outlines) {
            // A missing entry means "content not known", never "content is empty". Writing an
            // empty outline for one would silently blank it, so an incomplete picture skips the
            // write entirely and waits for the next edit.
            val blocks = blocksById[box.id] ?: return null
            // Containers the user tapped into but never typed in are not written; they exist only
            // as a caret position until there is something to hold.
            if (blocks.all { it.text.isBlank() }) continue
            outlines += Outline.Text(
                id = box.id,
                x = box.x,
                y = box.y,
                width = box.width,
                minHeight = box.minHeight,
                blocks = blocks,
                groupId = box.groupId,
            )
        }

        // The same "content unknown → write nothing at all" guard, over cells. What differs is the
        // blank case: a blank cell is written where a blank container is skipped. An empty container
        // is a caret position nobody typed in; an empty cell is part of the grid's shape, and
        // dropping it would resize the table on reload.
        val tables = mutableListOf<Outline.Table>()
        for (table in state.tables) {
            val cells = table.contentCellIds().associateWith { blocksById[it] ?: return null }
            tables += table.withCellBlocks(cells)
        }

        return PendingPageSave(
            pageId = pageId,
            doc = PageDoc(
                outlines = inDocumentOrder(
                    state.shapes + state.equations + state.images + state.graphs + tables + outlines +
                        unmanagedOutlines,
                ),
                style = state.pageStyle,
            ),
        )
    }

    /** Objects stacked for a paste or an import, and where the canvas said the page's content ends. */
    private class StackedPaste(val outlines: List<Outline>, val contentBottom: Float?)

    /** Writes the current document, so switching pages cannot lose the last keystrokes. */
    private suspend fun persist() {
        val save = currentPageSave() ?: return
        repository.saveDoc(save.pageId, save.doc)
    }

    /**
     * Puts every outline back where the document had it — [documentOrder].
     *
     * One rule for all six kinds, replacing a splice that only knew about one: that reinserted the
     * unmanaged outlines at recorded indices into a list whose managed half had already been
     * reordered by kind, so the ink landed at the right index of the wrong list.
     *
     * Sorting by the loaded position needs no clamping and no special case for outlines created or
     * deleted while the page was open: a missing key sorts last, a deleted one is not here, and
     * `sortedBy` is stable.
     */
    private fun inDocumentOrder(outlines: List<Outline>): List<Outline> {
        if (documentOrder.isEmpty()) return outlines
        return outlines.sortedBy { documentOrder[it.id] ?: Int.MAX_VALUE }
    }

    // --- the page's origin corner ---------------------------------------------------------------
    //
    // Applied inside each kind's edit funnel, which is what makes [PageBounds] an invariant rather
    // than a habit: no object is ever stored above or to the left of the page's origin. The gestures
    // clamp too, and have to — a preview that disagreed would follow the finger past the wall and
    // spring back on the lift — but they are five places and growing.
    //
    // A translation rather than a coerced coordinate, because a shape's (x, y) is derived from its
    // segments: writing the corner alone would move the box and leave the drawing behind. The object
    // keeps its size and shape, and only its position changes, by exactly the distance it was out.

    // The four read as one overloaded name at the call sites and have to be spelled apart for the
    // JVM, whose erasure sees four `List` parameters and one signature.

    @JvmName("shapesOnPage")
    private fun List<Outline.Shape>.onPage(): List<Outline.Shape> = map { shape ->
        val correction = PageBounds.correctionFor(shape.x, shape.y)
        if (correction.x == 0f && correction.y == 0f) shape
        else shape.translated(correction.x, correction.y)
    }

    @JvmName("imagesOnPage")
    private fun List<Outline.Image>.onPage(): List<Outline.Image> = map { image ->
        val correction = PageBounds.correctionFor(image.x, image.y)
        if (correction.x == 0f && correction.y == 0f) image
        else image.translated(correction.x, correction.y)
    }

    @JvmName("equationsOnPage")
    private fun List<Outline.Equation>.onPage(): List<Outline.Equation> = map { equation ->
        val correction = PageBounds.correctionFor(equation.x, equation.y)
        if (correction.x == 0f && correction.y == 0f) equation
        else equation.translated(correction.x, correction.y)
    }

    @JvmName("graphsOnPage")
    private fun List<Outline.Graph>.onPage(): List<Outline.Graph> = map { graph ->
        val correction = PageBounds.correctionFor(graph.x, graph.y)
        if (correction.x == 0f && correction.y == 0f) graph
        else graph.translated(correction.x, correction.y)
    }

    @JvmName("tablesOnPage")
    private fun List<Outline.Table>.onPage(): List<Outline.Table> = map { table ->
        val correction = PageBounds.correctionFor(table.x, table.y)
        if (correction.x == 0f && correction.y == 0f) table
        else table.translated(correction.x, correction.y)
    }

    @JvmName("textsOnPage")
    private fun List<OutlineBox>.onPage(): List<OutlineBox> = map { box ->
        val correction = PageBounds.correctionFor(box.x, box.y)
        if (correction.x == 0f && correction.y == 0f) box
        else box.copy(x = box.x + correction.x, y = box.y + correction.y)
    }

    companion object {
        private const val AUTOSAVE_DELAY_MS = 400L

        /**
         * How long the search box waits before running a query.
         *
         * Shorter than autosave, because this answers a question rather than protecting work: long
         * enough that typing a word is one search, short enough that the list has caught up by the
         * time the fingers stop.
         */
        private const val SEARCH_DEBOUNCE_MS = 180L

        /**
         * How long the open page's ink has to stay still before a screen reader's copy of it is read
         * again. Long enough to span the gap between words; reading a page takes about half a second.
         */
        private const val INK_DESCRIBE_SETTLE_MS = 1_500L

        /** Far enough that a duplicate is not mistaken for the original not having copied. */
        private const val DUPLICATE_OFFSET = 16f

        /**
         * How far Insert Space's replay box stands off the ink inside it, in page units.
         *
         * Only has to be non-zero — the targets are named by id, so a stroke that is not moving
         * cannot be caught by a generous box. A dp of slack simply keeps the enclosure test away
         * from its own boundary. See [moveInkPastLine].
         */
        private const val SPACE_LASSO_MARGIN = 4f

        /**
         * How far inside the visible corner a ribbon-inserted object lands.
         *
         * Not flush against it: an object placed exactly on the corner has two of its resize handles
         * half off the screen, and the first thing anyone does with a new picture is resize it.
         */
        private const val INSERT_MARGIN = 24f
        /**
         * Undo steps per page. Each draw entry holds a reference list of the whole page, and each
         * erase entry keeps the strokes it removed in memory — roughly 8 KB of native mesh apiece —
         * so the ring's cost is this times the page's size and its erasing.
         */
        private const val CANVAS_HISTORY_LIMIT = 20

        /** How long a paste of several objects waits for the canvas to measure them. */
        private const val PASTE_LAYOUT_TIMEOUT_MS = 2_000L

        /** A generous per-object price for measuring text the canvas has not drawn yet. */
        private const val MEASURE_ALLOWANCE_MS = 40L

        /** Pages whose undo history is kept; see [canvasHistoryByPage]. */
        private const val CANVAS_HISTORY_PAGES = 3

        /**
         * How many times a rebuild triggered by pulled ink will re-read a page that moved underneath
         * it before leaving the canvas alone — see [absorbRemoteInk].
         *
         * Three rather than one because the first collision is ordinary (a stroke finishing during
         * the read) and clears immediately, and rather than "until it succeeds" because a page being
         * drawn on without pause would spin rebuilding it. Giving up costs nothing permanent: the
         * generation is not recorded, so the next arrival tries again.
         */
        private const val INK_ABSORB_ATTEMPTS = 3

        /**
         * How long a run of same-key shape edits keeps folding into one undo step.
         *
         * Long enough to cover the gaps between steps of a slider being dragged, short enough that
         * coming back to the same control after looking at the result is a new action to undo.
         */
        private const val SHAPE_COALESCE_MS = 1200L

        /**
         * How many stroke rows one decoding task rebuilds.
         *
         * Sized against the eight-core tablet this was measured on, where a page of 9,553 strokes
         * became nineteen chunks: enough that every core has work and that the first ink appears in
         * a fraction of the total, few enough that a streaming page is not recomposed hundreds of
         * times on the way in.
         */
        const val MIN_OUTLINE_WIDTH = 120f
        const val MAX_OUTLINE_WIDTH = 2000f
        const val MAX_OUTLINE_HEIGHT = 4000f

        fun factory(
            repository: NotesRepository,
            attachments: AttachmentStore,
            editorDefaultsStore: EditorDefaultsStore,
            viewSettingsStore: ViewSettingsStore,
            penSettingsStore: PenSettingsStore,
            databaseBackups: DatabaseBackupManager? = null,
            notebookTransfers: NotebookTransferManager? = null,
            imageText: ImageTextIndexer? = null,
            inkText: InkTextIndexer? = null,
            remoteInk: StateFlow<Map<String, Long>>? = null,
            maySeedStarter: (suspend () -> Boolean)? = null,
            systemClipboard: CanvasClipboardSource? = null,
            spelling: HandwritingSpelling? = null,
            lastPageStore: LastPageStore? = null,
        ) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                NotesViewModel(
                    repository,
                    attachments,
                    editorDefaultsStore,
                    viewSettingsStore,
                    penSettingsStore,
                    databaseBackups = databaseBackups,
                    notebookTransfers = notebookTransfers,
                    imageText = imageText,
                    inkText = inkText,
                    remoteInk = remoteInk,
                    maySeedStarter = maySeedStarter,
                    systemClipboard = systemClipboard,
                    spelling = spelling,
                    lastPageStore = lastPageStore,
                ) as T
        }
    }
}
