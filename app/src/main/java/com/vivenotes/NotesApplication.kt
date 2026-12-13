package com.vivenotes

import android.app.Application
import android.util.Log
import androidx.lifecycle.ProcessLifecycleOwner
import com.vivenotes.ai.AiModelStore
import com.vivenotes.ai.OnnxInkRecognitionEngine
import com.vivenotes.data.HandwritingSpelling
import com.vivenotes.data.AttachmentStore
import com.vivenotes.data.AttachmentSweep
import com.vivenotes.data.AutomaticInkRepair
import com.vivenotes.data.DatabaseBackupManager
import com.vivenotes.data.DeletionPurgeWorker
import com.vivenotes.data.EditorDefaultsStore
import com.vivenotes.data.ImageTextIndexer
import com.vivenotes.data.InkTextIndexer
import com.vivenotes.data.LastPageStore
import com.vivenotes.data.NotesRepository
import com.vivenotes.data.NotebookTransferManager
import com.vivenotes.data.OnlineImageSearch
import com.vivenotes.data.PenSettingsStore
import com.vivenotes.data.PreferencesLastPageStore
import com.vivenotes.data.ReviewPrompt
import com.vivenotes.data.SystemClipboardContent
import com.vivenotes.data.VideoThumbnailStore
import com.vivenotes.data.ViewSettingsStore
import com.vivenotes.data.db.NotesDatabase
import com.vivenotes.pdf.PdfExporter
import com.vivenotes.fileimport.FileImporter
import com.vivenotes.data.sync.ForegroundSyncScheduler
import com.vivenotes.data.sync.SyncAccounts
import com.vivenotes.data.sync.HierarchySyncWorker
import com.vivenotes.data.billing.ManagedSubscriptionController
import com.vivenotes.richtext.FontRegistry
import com.vivenotes.math.SympyMathEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Manual dependency container.
 *
 * A DI framework would be a second annotation processor for three objects. Revisit when the app
 * is split into modules and the graph stops fitting on one screen.
 */
class NotesApplication : Application() {

    val database: NotesDatabase by lazy { NotesDatabase.create(this) }
    val databaseBackups: DatabaseBackupManager by lazy { DatabaseBackupManager(this, database) }
    /**
     * No `starterInkPage`: a fresh install seeds one empty Welcome page and nothing else.
     *
     * The bundled `Recognition Test` ink is still an asset and `StarterInkPageFixture` still loads
     * it — the recognition suites construct their own repository with it — but shipping it as page
     * two of everyone's notebook made the first thing the owner saw a page of someone else's
     * handwriting.
     */
    val repository: NotesRepository by lazy { NotesRepository(database) }
    val attachments: AttachmentStore by lazy { AttachmentStore(this, database) }

    /** The system clipboard as the canvas pastes from it — one for the process, as the clipboard is. */
    val systemClipboard: SystemClipboardContent by lazy { SystemClipboardContent(this) }

    /** Lets go of pictures nothing can put back on a page; run by [DeletionPurgeWorker]. */
    val attachmentSweep: AttachmentSweep by lazy {
        AttachmentSweep(database, attachments, attachments::heldPictures)
    }

    /**
     * Thumbnails for the editor's link previews — `richtext/VideoEmbedSpan.kt`.
     *
     * Lazy like the rest, which here means an install whose owner never pastes a video link
     * never creates the cache directory, and the process never opens a socket to Google.
     */
    val videoThumbnails: VideoThumbnailStore by lazy { VideoThumbnailStore(this) }

    /** The Picture menu's "Search online" — `data/OnlineImages.kt`. */
    val onlineImages: OnlineImageSearch by lazy { OnlineImageSearch() }
    val notebookTransfers: NotebookTransferManager by lazy {
        NotebookTransferManager(this, database, attachments)
    }

    /**
     * Export as PDF.
     *
     * Lazy like the rest, and it earns it more than most: touching this builds a text measurer and a
     * renderer, and an install whose owner never exports never pays for either.
     */
    val pdfExporter: PdfExporter by lazy { PdfExporter(this, repository, attachments) }

    /** The File tab's Import ▸ File. Lazy for the reason [pdfExporter] is. */
    val fileImporter: FileImporter by lazy { FileImporter(this) }
    val editorDefaults: EditorDefaultsStore by lazy { EditorDefaultsStore(this) }
    val viewSettings: ViewSettingsStore by lazy { ViewSettingsStore(this) }

    /** The page this device opens on at launch. */
    val lastPage: LastPageStore by lazy { PreferencesLastPageStore(this) }
    val handwritingSpelling by lazy { HandwritingSpelling(this) }
    val penSettings: PenSettingsStore by lazy { PenSettingsStore(this) }
    val aiModels: AiModelStore by lazy { AiModelStore(this) }

    /** Registering this installation with a self-hosted server. */
    val syncAccounts: SyncAccounts by lazy { SyncAccounts(this, database = database, attachments = attachments) }
    val recognitionEngine: OnnxInkRecognitionEngine by lazy { OnnxInkRecognitionEngine(aiModels) }

    /**
     * Reads pictures for the Content panel.
     *
     * Lazy like everything else here, which matters more for this one: touching it opens ONNX
     * Runtime, and an install whose owner never searches should never pay for that.
     */
    val imageText: ImageTextIndexer by lazy {
        ImageTextIndexer(repository, attachments, recognitionEngine)
    }
    val inkText: InkTextIndexer by lazy {
        InkTextIndexer(repository, recognitionEngine)
    }
    val mathEngine: SympyMathEngine by lazy { SympyMathEngine(this) }

    /**
     * For work that must outlive every Activity but die with the process.
     *
     * A [SupervisorJob] so one failed child cannot take the others down with it, and never
     * cancelled: an Application has no teardown callback that is actually guaranteed to run.
     */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Managed Play purchase + server entitlement lifecycle. */
    val managedSubscription: ManagedSubscriptionController by lazy {
        ManagedSubscriptionController(this, syncAccounts, appScope)
    }

    /** Counts sessions and asks Play for a rating once enough of them have passed. */
    val reviewPrompt: ReviewPrompt by lazy { ReviewPrompt(this, appScope) }

    /** Local outbox and remote change events while the process is visible. */
    private val foregroundSync: ForegroundSyncScheduler by lazy {
        ForegroundSyncScheduler(
            scope = appScope,
            registered = syncAccounts.account.map { it != null },
            localChanges = syncAccounts.pendingChanges,
            remoteChanges = syncAccounts.remoteChanges,
            remoteReady = syncAccounts.streamReady,
            hasPendingChanges = syncAccounts::hasPendingChanges,
            sync = { syncAccounts.pushPending() },
            requestBackgroundCatchUp = { HierarchySyncWorker.requestNow(this) },
        )
    }

    override fun onCreate() {
        super.onCreate()
        FontRegistry.init(this)
        DeletionPurgeWorker.schedule(this)
        HierarchySyncWorker.schedule(this)
        // Registered here rather than from the Activity: the stream belongs to the process, and
        // this owner reports the first Activity's start, so every screen shares one connection.
        ProcessLifecycleOwner.get().lifecycle.addObserver(foregroundSync)
        ProcessLifecycleOwner.get().lifecycle.addObserver(reviewPrompt)
        // Start collecting the managed-account flow at process launch so a completed/pending Play
        // purchase is reconciled even when the Account destination has not been opened yet.
        managedSubscription
        repairAutomaticInk()
    }

    /**
     * Hands back the ink recorded as deliberately white or black — [AutomaticInkRepair], once.
     *
     * On [appScope] rather than as a `Worker` because the marks are wrong on screen and in every
     * export until it has run, and because it must not be deferred past the first thing the owner
     * does with the app. It opens the database off the main thread, which a cold start wanted
     * anyway.
     *
     * A failure is logged rather than thrown: no marker is written, so the next launch tries the
     * same pass again, and a repair that could not run is not a reason to refuse to start.
     */
    private fun repairAutomaticInk() {
        appScope.launch {
            runCatching { AutomaticInkRepair(database).runIfNeeded() }.fold(
                onSuccess = { result ->
                    if (!result.isEmpty) {
                        Log.i(TAG, "Repaired ${result.strokes} strokes on ${result.pages} pages")
                    }
                },
                onFailure = { Log.w(TAG, "Automatic ink repair will be retried", it) },
            )
        }
    }

    private companion object {
        const val TAG = "AutomaticInkRepair"
    }
}
