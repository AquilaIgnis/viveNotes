package com.vivenotes.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.vivenotes.data.db.AttachmentTextEntity
import com.vivenotes.data.db.AttachmentTextLayoutRow
import com.vivenotes.data.db.AttachmentTextSummary
import com.vivenotes.data.db.InkTextEntity
import com.vivenotes.data.db.InkTextStamp
import com.vivenotes.data.db.StrokeColor
import com.vivenotes.data.db.InkEraseEntity
import com.vivenotes.data.db.InkEraseTargetEntity
import com.vivenotes.data.db.InkEraseWithTargets
import com.vivenotes.data.db.InkMoveEntity
import com.vivenotes.data.db.InkMoveTargetEntity
import com.vivenotes.data.db.InkMoveWithTargets
import com.vivenotes.data.db.LocalMetadataEntity
import com.vivenotes.data.db.ClosedNotebook
import com.vivenotes.data.db.NotebookEntity
import com.vivenotes.data.db.NotebookWithSections
import com.vivenotes.data.db.NotesDatabase
import com.vivenotes.data.db.InkStrokeEntity
import com.vivenotes.data.db.PageContentEntity
import com.vivenotes.data.db.PageEntity
import com.vivenotes.data.db.PageRevisionEntity
import com.vivenotes.data.db.PageRevisionSummary
import com.vivenotes.data.db.SectionEntity
import com.vivenotes.data.db.deferredNotebookContentKey
import com.vivenotes.model.DocumentCodecs
import com.vivenotes.model.PageDoc
import com.vivenotes.model.PageStyle
import com.vivenotes.model.isBlank
import com.vivenotes.model.migrated
import com.vivenotes.model.TextDocumentCodec
import com.vivenotes.model.newId
import com.vivenotes.model.previewLine

/** Palette used for new notebooks and sections, cycled by creation order. */
val ACCENT_PALETTE = listOf(
    0xFF4CAF50.toInt(), // green
    0xFF2196F3.toInt(), // blue
    0xFFE91E63.toInt(), // pink
    0xFF9C27B0.toInt(), // purple
    0xFFFF9800.toInt(), // orange
    0xFF00BCD4.toInt(), // cyan
    0xFFFFC107.toInt(), // amber
)

/** Outcome of reading a page body. */
sealed interface PageLoad {
    data class Loaded(val doc: PageDoc) : PageLoad

    /**
     * The stored JSON could not be decoded. The raw text is carried along so it can be recovered
     * or exported; callers must not overwrite the page while in this state.
     */
    data class Unreadable(val rawJson: String, val cause: Throwable) : PageLoad
}

/**
 * What a delete did with the row it was given.
 *
 * The distinction is the user's, not the database's: one of these can be taken back and the other
 * never happened as far as anything downstream is concerned.
 */
enum class DeletionOutcome {
    /** Tombstoned: listed in Deleted Items for the retention window, and pushed as a tombstone. */
    Tombstoned,

    /** Held nothing, so nothing was kept. The rows are gone, and there is nothing to restore. */
    Flushed,
}

/** Direct tombstone rows removed by one maintenance transaction; cascaded child counts are omitted. */
data class DeletionPurgeResult(
    val cutoff: Long,
    val inkErases: Int,
    val inkMoves: Int,
    val inkStrokes: Int,
    val notebooks: Int,
    val sections: Int,
    val pages: Int,
) {
    val tombstones: Int
        get() = inkErases + inkMoves + inkStrokes + notebooks + sections + pages
}

class NotesRepository(
    private val db: NotesDatabase,
    /**
     * Format for newly written documents. Text rather than binary because the local database
     * being readable with `sqlite3` is worth more than the bytes saved; the sync protocol is free
     * to use a compact binary codec independently.
     */
    private val codec: TextDocumentCodec = DocumentCodecs.default,
    /**
     * Optional real-ink page seeded beside the Welcome page.
     *
     * Null in the app: `NotesApplication` stopped passing it, so a clean install seeds one empty
     * page rather than a stranger's handwriting. The asset and [StarterInkPageFixture] stay for the
     * recognition suites, which need real persisted ink with its erase and lasso operations intact.
     */
    private val starterInkPage: StarterInkPageFixture? = null,
    /** Injectable so checkpoint-window behavior has deterministic instrumentation tests. */
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val notebooks = db.notebookDao()
    private val sections = db.sectionDao()
    private val pages = db.pageDao()
    private val contents = db.pageContentDao()
    private val revisions = db.pageRevisionDao()
    private val ink = db.inkStrokeDao()
    private val inkErases = db.inkEraseDao()
    private val inkMoves = db.inkMoveDao()
    private val imageText = db.imageTextDao()
    private val inkText = db.inkTextDao()
    private val localMetadata = db.localMetadataDao()
    private val deletionRecovery = db.deletionRecoveryDao()
    private val deletionPurge = db.deletionPurgeDao()
    private val sync = db.syncDao()

    fun observeTree(): Flow<List<NotebookWithSections>> = notebooks.observeTree()

    fun observePages(sectionId: String): Flow<List<PageEntity>> = pages.observeIn(sectionId)

    fun observePage(pageId: String): Flow<PageEntity?> = pages.observeById(pageId)

    /**
     * The selected page's body, including replacements written directly by hierarchy sync.
     *
     * Distinctness belongs on the row before decoding: Room invalidates a query when *any* row in
     * `page_content` changes. Without this guard, saving another page could re-emit the selected
     * page's older stored body while its editor still has unsaved typing and roll that typing back.
     */
    fun observeDoc(pageId: String): Flow<PageLoad> = contents.observeById(pageId)
        .distinctUntilChanged()
        .map(::decodeDoc)

    fun searchPages(query: String): Flow<List<PageEntity>> = pages.search(query)

    /**
     * Every currently actionable deletion, newest first.
     *
     * Room invalidates this flow when any hierarchy table changes, so the recovery pane survives
     * process death and stays current without a UI-owned refresh protocol.
     *
     * Only tombstones still inside the recovery window. The pane tells the user that recovery lasts
     * [DELETION_RETENTION_DAYS] days, and an expired row is one the next purge removes — listed
     * today and gone tomorrow. It is also what makes a flush invisible without a marker of its own:
     * a flushed row is a tombstone written already expired.
     *
     * The cutoff is read per emission rather than per collector, so a row that expires while the
     * pane is open stays on screen until something else changes a hierarchy table — the same
     * staleness the purge itself has, since it runs daily rather than at the instant of expiry.
     */
    fun observeDeletedItems(): Flow<List<DeletedItem>> = deletionRecovery.observeRoots().map { rows ->
        val recoverableSince = clock() - DELETION_RETENTION_MILLIS
        rows.filter { it.deletedAt > recoverableSince }.map { row ->
            DeletedItem(
                key = DeletedItemKey(row.id, DeletedItemKind.valueOf(row.kind)),
                name = row.name,
                notebookName = row.notebookName,
                sectionName = row.sectionName,
                deletedAt = row.deletedAt,
                sectionCount = row.sectionCount,
                pageCount = row.pageCount,
            )
        }
    }

    /**
     * Clears exactly one recovery-root tombstone.
     *
     * Descendant rows are intentionally untouched. They were never tombstoned by a parent delete,
     * and any child that *does* have a tombstone represents an older independent deletion that must
     * remain deleted. Clearing the first-run marker and restoring the row are one transaction so a
     * crash cannot leave a real restored notebook looking like a replaceable placeholder.
     */
    suspend fun restoreDeletedItem(key: DeletedItemKey): Boolean {
        val now = clock()
        return db.withTransaction {
            val restored = when (key.kind) {
                DeletedItemKind.Notebook -> deletionRecovery.restoreNotebook(key.id, now)
                DeletedItemKind.Section -> deletionRecovery.restoreSection(key.id, now)
                DeletedItemKind.Page -> deletionRecovery.restorePage(key.id, now)
            } == 1
            if (restored) clearReplaceableStarter()
            restored
        }.also { restored ->
            DebugLog.i(DebugLog.DB) {
                if (restored) "Restored ${key.kind} ${key.id} from Deleted Items"
                else "Nothing to restore for ${key.kind} ${key.id}"
            }
        }
    }

    /**
     * Permanently removes tombstones whose recovery window has elapsed.
     *
     * All statements share one Room transaction, so a process death cannot leave an erase operation
     * gone with its target links still present. Ink operations go before strokes so their cascade is
     * exercised first; hierarchy parents go before children so an expired notebook's whole hidden
     * branch goes in one foreign-key cascade.
     *
     * A target row naming a purged stroke is deliberately left behind: the target tables reference
     * their operation and not the stroke, because a cascade from the stroke side would edit an
     * operation that is supposed to be immutable. Replay ignores a target it cannot find, so the
     * leftover is two short strings and no behaviour.
     *
     * SQLite retains freed pages for reuse. That is intentional: `VACUUM` here would rewrite and
     * exclusively lock the whole database every day merely to shorten the file immediately.
     */
    suspend fun purgeExpiredDeletions(now: Long = clock()): DeletionPurgeResult {
        val cutoff = now - DELETION_RETENTION_MILLIS
        return db.withTransaction {
            DeletionPurgeResult(
                cutoff = cutoff,
                inkErases = deletionPurge.expiredInkErases(cutoff),
                inkMoves = deletionPurge.expiredInkMoves(cutoff),
                inkStrokes = deletionPurge.expiredInkStrokes(cutoff),
                notebooks = deletionPurge.expiredNotebooks(cutoff),
                sections = deletionPurge.expiredSections(cutoff),
                pages = deletionPurge.expiredPages(cutoff),
            ).also {
                // In the same transaction as the deletes, for the reason `HierarchySync.evictToCloud`
                // does it: the six statements above are guarded against removing a row whose *own*
                // generation is queued, but nothing guards what they cascade. An expired page takes
                // its `page_content` with it, and a `pageContent` generation still queued for that
                // body would answer the next push with "dirty page content disappeared" and fail
                // every push from then on.
                sync.pruneOrphanedOutbox()
            }
        }.also { purged ->
            if (purged.tombstones > 0) DebugLog.i(DebugLog.DB) {
                "Purged ${purged.tombstones} expired tombstone(s): ${purged.notebooks} notebook(s), " +
                    "${purged.sections} section(s), ${purged.pages} page(s), ${purged.inkStrokes} " +
                    "stroke(s), ${purged.inkErases} erase(s), ${purged.inkMoves} move(s)"
            }
        }
    }

    // --- content search --------------------------------------------------------------------
    //
    // The Content panel's corpus, in two halves: the page
    // rows, which are cheap and tell the index what has changed, and the bodies of only those pages
    // whose stamp has moved.

    /** Every live page of a notebook, in reading order. Metadata only — no document bodies. */
    suspend fun pagesInNotebook(notebookId: String): List<PageEntity> = pages.inNotebook(notebookId)

    /**
     * A section's live pages in reading order, read once.
     *
     * The flow's answer as a value, for a caller that is not a screen: exporting a section to PDF
     * walks the membership it had when the export began, and re-planning halfway through because
     * somebody added a page on another device would be worse than finishing the job asked for.
     */
    suspend fun pagesInSection(sectionId: String): List<PageEntity> = pages.inSection(sectionId)

    /** One page's metadata — its title and its created stamp — without its body. */
    suspend fun pageById(id: String): PageEntity? = pages.byId(id)

    /** A notebook's live sections, so a result can say which one it came from. */
    suspend fun sectionsInNotebook(notebookId: String): List<SectionEntity> =
        sections.inNotebook(notebookId)

    /**
     * Decodes the named pages' documents, skipping any that cannot be read.
     *
     * A page whose body is corrupt is left out of the search rather than reported: the editor already
     * refuses to write to it and says so when it is opened, and a search box is not the place to
     * learn about it. Decoding uses the codec each row records, exactly as [loadDoc] does, so a
     * format change does not blind the index to everything written before it.
     */
    suspend fun docsFor(pageIds: List<String>): Map<String, PageDoc> {
        if (pageIds.isEmpty()) return emptyMap()
        return contents.byIds(pageIds).mapNotNull { row ->
            val rowCodec = DocumentCodecs.byId(row.format) ?: return@mapNotNull null
            runCatching { rowCodec.decode(row.docJson.encodeToByteArray()).migrated() }
                .getOrNull()
                ?.let { row.pageId to it }
        }.toMap()
    }

    // --- recognized picture text ------------------------------------------------------------
    //
    // Keyed by attachment, so the same picture in ten places is one row;
    // deleted with its attachment by the foreign key, so it can never outlive what it describes.

    /**
     * What is known about the named pictures, whether or not any text came out of them.
     *
     * Chunked because a notebook can hold more pictures than SQLite will bind parameters for, and
     * the failure mode of not chunking is an exception on somebody's largest notebook only.
     */
    suspend fun imageTextFor(attachmentIds: Collection<String>): Map<String, AttachmentTextSummary> {
        if (attachmentIds.isEmpty()) return emptyMap()
        return attachmentIds.distinct().chunked(SQLITE_BIND_CHUNK)
            .flatMap { imageText.byIds(it) }
            .associateBy { it.attachmentId }
    }

    /** The named pictures' text and where it sits. Absent for a picture with no layout. */
    suspend fun imageTextLayoutsFor(
        attachmentIds: Collection<String>,
    ): Map<String, AttachmentTextLayoutRow> {
        if (attachmentIds.isEmpty()) return emptyMap()
        return attachmentIds.distinct().chunked(SQLITE_BIND_CHUNK)
            .flatMap { imageText.layouts(it) }
            .associateBy { it.attachmentId }
    }

    suspend fun saveImageText(row: AttachmentTextEntity) {
        imageText.upsert(row)
        DebugLog.d(DebugLog.DB) { "Saved recognized text for picture ${row.attachmentId}" }
    }

    suspend fun imageTextCount(engine: String): Int = imageText.countForEngine(engine)

    suspend fun clearImageText() {
        imageText.clear()
        DebugLog.i(DebugLog.DB) { "Cleared all recognized picture text" }
    }

    /** See `ImageTextDao.deleteOrphans`: this must always return zero. */
    suspend fun deleteOrphanImageText(): Int = imageText.deleteOrphans().also { deleted ->
        if (deleted > 0) DebugLog.w(DebugLog.DB) {
            "Deleted $deleted orphaned picture-text row(s), where none should exist"
        }
    }

    /** What is known about the named pages' handwriting, chunked below SQLite's bind limit. */
    suspend fun inkTextFor(pageIds: Collection<String>): Map<String, InkTextEntity> {
        if (pageIds.isEmpty()) return emptyMap()
        return pageIds.distinct().chunked(SQLITE_BIND_CHUNK)
            .flatMap { inkText.byPageIds(it) }
            .associateBy { it.pageId }
    }

    suspend fun spellingReading(pageId: String) = db.withTransaction {
        inkText.byPageIds(listOf(pageId)).firstOrNull() to inkText.generation(pageId)
    }

    suspend fun inkTextGeneration(pageId: String): Long = inkText.generation(pageId)

    /** Saves only if no ink mutation committed while recognition was running. */
    suspend fun saveInkText(row: InkTextEntity, expectedGeneration: Long): Boolean =
        db.withTransaction {
            if (inkText.generation(row.pageId) != expectedGeneration) {
                false
            } else {
                inkText.upsert(row)
                true
            }
        }.also { saved ->
            DebugLog.d(DebugLog.DB) {
                if (saved) "Saved recognized handwriting for page ${row.pageId}"
                else "Dropped stale handwriting reading for page ${row.pageId}: ink changed meanwhile"
            }
        }

    suspend fun inkTextCount(engine: String): Int = inkText.countForEngine(engine)

    suspend fun clearInkText() {
        inkText.clear()
        DebugLog.i(DebugLog.DB) { "Cleared all recognized handwriting" }
    }

    fun observeInkTextStamps(): Flow<List<InkTextStamp>> = inkText.observeStamps()

    /** One installation-local setting. Never travels in a notebook bundle — see `local_metadata`. */
    suspend fun localValue(key: String): String? = localMetadata.value(key)

    suspend fun putLocalValue(key: String, value: String) {
        localMetadata.put(LocalMetadataEntity(key, value))
        DebugLog.i(DebugLog.DB) { "Set local value $key" }
    }

    // --- notebooks -------------------------------------------------------------------------

    suspend fun createNotebook(name: String): String {
        clearReplaceableStarter()
        val now = clock()
        val index = notebooks.nextSortIndex()
        val id = newId()
        notebooks.insert(
            NotebookEntity(
                id = id,
                name = name,
                colorArgb = ACCENT_PALETTE[index % ACCENT_PALETTE.size],
                sortIndex = index,
                createdAt = now,
                updatedAt = now,
            ),
        )
        DebugLog.i(DebugLog.DB) { "Created notebook $id \"$name\"" }
        return id
    }

    suspend fun renameNotebook(id: String, name: String) {
        clearReplaceableStarter()
        notebooks.rename(id, name, clock())
        DebugLog.i(DebugLog.DB) { "Renamed notebook $id to \"$name\"" }
    }

    /**
     * Stores rail disclosure locally without presenting it to sync as notebook content.
     *
     * The sync triggers deliberately cover every ordinary entity update, so this tiny UI write has
     * to identify itself as a local-only apply. Otherwise tapping a notebook header creates an
     * outbox row and therefore a network push despite changing no note. The transaction makes the
     * suppression flag and the write indivisible; Room serializes it with remote applies.
     */
    suspend fun setNotebookExpanded(id: String, expanded: Boolean) = db.withTransaction {
        sync.setApplyingRemote(true)
        notebooks.setExpanded(id, expanded)
        sync.setApplyingRemote(false)
        DebugLog.i(DebugLog.DB) { "Notebook $id ${if (expanded) "expanded" else "collapsed"}" }
    }

    /**
     * Tombstones a notebook, or flushes it if it never held anything.
     *
     * See [flush] for what the second answer means and [notebookIsBlank] for when it is given. The
     * caller has to look at the outcome: a flush cannot be undone, so offering an Undo for one is
     * offering a button that does nothing.
     */
    suspend fun deleteNotebook(id: String): DeletionOutcome {
        clearReplaceableStarter()
        // Deciding and acting in one transaction, because Room serializes transactions against each
        // other: a pull writing a page into this notebook cannot land between the two and turn a
        // correct flush into a delete of something that now holds content.
        return db.withTransaction {
            if (notebookIsBlank(id)) return@withTransaction flush(DeletedItemKind.Notebook, id)
            notebooks.softDelete(id, clock())
            DeletionOutcome.Tombstoned
        }.also { outcome -> DebugLog.i(DebugLog.DB) { "Deleted notebook $id: $outcome" } }
    }

    /**
     * Takes a notebook off the rail without deleting anything.
     *
     * [clearReplaceableStarter] for the same reason every other mutation calls it: shelving the
     * seeded "My Notebook" is a decision about it, so a device that connects afterwards must not
     * treat it as untouched packaging and throw it away.
     */
    suspend fun closeNotebook(id: String) {
        clearReplaceableStarter()
        val now = clock()
        notebooks.setClosed(id, now, now)
        DebugLog.i(DebugLog.DB) { "Closed notebook $id" }
    }

    /** Puts it back in the rail. A cloud-only notebook has to be brought back before this. */
    suspend fun reopenNotebook(id: String) {
        clearReplaceableStarter()
        notebooks.setClosed(id, null, clock())
        DebugLog.i(DebugLog.DB) { "Reopened notebook $id" }
    }

    fun observeClosedNotebooks(): Flow<List<ClosedNotebook>> = notebooks.observeClosed()

    suspend fun notebookById(id: String): NotebookEntity? = notebooks.byId(id)

    // --- sections --------------------------------------------------------------------------

    suspend fun createSection(notebookId: String, name: String): String {
        clearReplaceableStarter()
        val now = clock()
        val index = sections.nextSortIndex(notebookId)
        val id = newId()
        sections.insert(
            SectionEntity(
                id = id,
                notebookId = notebookId,
                name = name,
                colorArgb = ACCENT_PALETTE[index % ACCENT_PALETTE.size],
                sortIndex = index,
                createdAt = now,
                updatedAt = now,
            ),
        )
        DebugLog.i(DebugLog.DB) { "Created section $id \"$name\" in notebook $notebookId" }
        return id
    }

    suspend fun renameSection(id: String, name: String) {
        clearReplaceableStarter()
        sections.rename(id, name, clock())
        DebugLog.i(DebugLog.DB) { "Renamed section $id to \"$name\"" }
    }

    /** Tombstones a section, or flushes an empty one — see [deleteNotebook] and [flush]. */
    suspend fun deleteSection(id: String): DeletionOutcome {
        clearReplaceableStarter()
        return db.withTransaction {
            if (sectionIsBlank(id)) return@withTransaction flush(DeletedItemKind.Section, id)
            sections.softDelete(id, clock())
            DeletionOutcome.Tombstoned
        }.also { outcome -> DebugLog.i(DebugLog.DB) { "Deleted section $id: $outcome" } }
    }

    /** How much a section takes with it when deleted — what the confirmation is worth reading for. */
    suspend fun pageCount(sectionId: String): Int = pages.countIn(sectionId)

    /** Rewrites a notebook's section order. See [reorderPages], which this mirrors exactly. */
    suspend fun reorderSections(notebookId: String, orderedIds: List<String>) {
        clearReplaceableStarter()
        val moved = db.withTransaction {
            resequence(
                live = sections.inNotebook(notebookId),
                orderedIds = orderedIds,
                id = SectionEntity::id,
                sortIndex = SectionEntity::sortIndex,
                write = sections::setSortIndex,
            )
        }
        DebugLog.i(DebugLog.DB) { "Reordered sections in notebook $notebookId ($moved moved)" }
    }

    // --- pages -----------------------------------------------------------------------------

    /** [style] is how the page starts out — the ruling the user has made their default. */
    suspend fun createPage(
        sectionId: String,
        title: String = "",
        style: PageStyle = PageStyle(),
    ): String {
        clearReplaceableStarter()
        val now = clock()
        val index = pages.nextSortIndex(sectionId)
        val id = newId()
        pages.insert(
            PageEntity(
                id = id,
                sectionId = sectionId,
                title = title,
                sortIndex = index,
                createdAt = now,
                updatedAt = now,
            ),
        )
        contents.upsert(
            PageContentEntity(id, codec.encodeToString(PageDoc.empty(style)), now, codec.id),
        )
        DebugLog.i(DebugLog.DB) { "Created page $id \"$title\" in section $sectionId" }
        return id
    }

    suspend fun renamePage(id: String, title: String) {
        clearReplaceableStarter()
        pages.rename(id, title, clock())
        DebugLog.i(DebugLog.DB) { "Renamed page $id to \"$title\"" }
    }

    /** Tombstones a page, or flushes one that was never written on — see [deleteNotebook], [flush]. */
    suspend fun deletePage(id: String): DeletionOutcome {
        clearReplaceableStarter()
        return db.withTransaction {
            if (pageIsBlank(id)) return@withTransaction flush(DeletedItemKind.Page, id)
            pages.softDelete(id, clock())
            DeletionOutcome.Tombstoned
        }.also { outcome -> DebugLog.i(DebugLog.DB) { "Deleted page $id: $outcome" } }
    }

    /**
     * Rewrites a section's page order.
     *
     * [orderedIds] is the list as it looked to the user, which is not necessarily what the table
     * holds — a page can be created, deleted or imported while a finger is still down. So the live
     * rows stay the authority on *membership* and [orderedIds] is consulted only for *sequence*:
     * anything the caller never saw keeps its own relative place at the end rather than colliding
     * on an index with something else.
     *
     * One transaction, so a list is never half-renumbered; and indices are rewritten from zero
     * rather than shuffled, which is what keeps them dense however many drags have happened.
     */
    suspend fun reorderPages(sectionId: String, orderedIds: List<String>) {
        clearReplaceableStarter()
        val moved = db.withTransaction {
            resequence(
                live = pages.inSection(sectionId),
                orderedIds = orderedIds,
                id = PageEntity::id,
                sortIndex = PageEntity::sortIndex,
                write = pages::setSortIndex,
            )
        }
        DebugLog.i(DebugLog.DB) { "Reordered pages in section $sectionId ($moved moved)" }
    }

    /**
     * Applies [orderedIds] to [live] and writes the resulting positions, skipping the rows already
     * sitting where they belong — a drag moves one row past a handful of others, so renumbering the
     * whole list would be mostly no-op writes that still wake every observer of the table.
     *
     * Returns how many rows it wrote.
     */
    private suspend fun <T> resequence(
        live: List<T>,
        orderedIds: List<String>,
        id: (T) -> String,
        sortIndex: (T) -> Int,
        write: suspend (String, Int) -> Unit,
    ): Int {
        val byId = live.associateBy(id)
        val requested = orderedIds.mapNotNull(byId::get)
        val requestedIds = requested.mapTo(mutableSetOf(), id)
        val resolved = requested + live.filterNot { id(it) in requestedIds }
        var written = 0
        resolved.forEachIndexed { index, row ->
            if (sortIndex(row) != index) {
                write(id(row), index)
                written++
            }
        }
        return written
    }

    // --- flushing what was never written ------------------------------------------------------
    //
    // Making a notebook makes a section; making a section makes a page.
    // Somebody who makes one of those, looks at it and deletes it has produced nothing, and a week
    // of it in Deleted Items, a push to the server and a copy of it on every other device are all
    // answers to a question nobody asked.

    /**
     * Whether deleting this notebook would throw nothing away.
     *
     * Answered from the pages, because that is where content lives: a section holds a name, and a
     * notebook of five carefully named empty sections is still a notebook of nothing. Tombstoned
     * pages count too — see [pagesAreBlank].
     *
     * A closed or cloud-only notebook is never blank, whatever it holds. A cloud-only one has no
     * bodies, no ink and no versions on this device while the server holds all of them; and the
     * server stores a delete of a closed notebook as a live cloud-only row rather than a tombstone,
     * so a device that flushed its rows would meet the notebook again on its next pull with nothing
     * left to draw it from.
     */
    suspend fun notebookIsBlank(id: String): Boolean {
        val notebook = notebooks.byId(id) ?: return false
        if (!notebook.holdsItsOwnContents()) return false
        return pagesAreBlank(pages.allInNotebook(id))
    }

    /** Whether deleting this section would throw nothing away — see [notebookIsBlank]. */
    suspend fun sectionIsBlank(id: String): Boolean {
        val section = sections.byId(id) ?: return false
        val notebook = notebooks.byId(section.notebookId) ?: return false
        if (!notebook.holdsItsOwnContents()) return false
        return pagesAreBlank(pages.allInSection(id))
    }

    /** Whether deleting this page would throw nothing away — see [notebookIsBlank]. */
    suspend fun pageIsBlank(id: String): Boolean {
        val page = pages.byId(id) ?: return false
        val section = sections.byId(page.sectionId) ?: return false
        val notebook = notebooks.byId(section.notebookId) ?: return false
        if (!notebook.holdsItsOwnContents()) return false
        return pagesAreBlank(listOf(page))
    }

    private suspend fun NotebookEntity.holdsItsOwnContents(): Boolean =
        closedAt == null && cloudOnlyAt == null &&
            localMetadata.value(deferredNotebookContentKey(id)) == null

    /**
     * Whether every one of these pages is empty of everything worth keeping.
     *
     * Tombstones are included by every caller on purpose: a deleted page with text on it is still
     * restorable from Deleted Items, and flushing the section around it would take it away without
     * ever naming it.
     *
     * The four tests:
     * - Title. Typed by a person, and the only content a page carries outside its body.
     * - Body. Decoded and asked [com.vivenotes.model.isBlank], not matched against `pages.preview`,
     *   which is the document's first line of text and so empty for a page holding one photograph.
     *   A body that will not decode is never blank — unreadable is not empty. A page with no
     *   `page_content` row at all is blank, which is what a missing row means.
     * - Ink, tombstones included. An erased stroke is still ink somebody drew, and the erase that
     *   removed it can be undone.
     * - Versions. A page with a history has been written on, whatever it says now. Deliberately
     *   blunt: the first edit checkpoints the empty body it replaced, so a page typed on once and
     *   emptied again keeps a revision holding nothing and is never flushed. That costs a row;
     *   guessing the other way loses version history somebody could still have opened.
     */
    private suspend fun pagesAreBlank(rows: List<PageEntity>): Boolean {
        if (rows.any { it.title.isNotBlank() }) return false
        return rows.map { it.id }.chunked(SQLITE_BIND_CHUNK).all { chunk ->
            ink.countForPages(chunk) == 0 &&
                revisions.countForPages(chunk) == 0 &&
                contents.byIds(chunk).all { row ->
                    (decodeDoc(row) as? PageLoad.Loaded)?.doc?.isBlank() == true
                }
        }
    }

    /**
     * Deletes something blank without keeping any of it.
     *
     * The tombstone is written already expired — `deletedAt` a full retention window in the past,
     * `updatedAt` at now — and that one number is the whole mechanism. [observeDeletedItems] lists
     * tombstones inside the window and never sees it; [purgeExpiredDeletions] collects tombstones
     * outside the window and takes it on the first run, which happens here before this returns; and
     * the push carries the same backdated stamp through the ordinary protocol, so other devices
     * apply a delete that is expired when it lands.
     *
     * What the server has never heard of, it is never told. The entity's queued generation is
     * dropped when there is no `sync_entity_states` row for it and the durable pending batch does
     * not name it — the second half because a serialized batch is re-sent byte for byte after a lost
     * response, and a create that lands with no delete queued behind it is a notebook that comes
     * back on the next pull. Both reads and the write sit in this transaction, and
     * `HierarchySync.loadOrCreatePendingBatch` builds a batch inside one of its own, so SQLite's
     * single writer settles the race either way.
     *
     * The subtree below needs nothing pruned by name: the purge removes the flushed row, foreign
     * keys cascade everything under it, and `pruneOrphanedOutbox` in that same transaction drops
     * whatever those rows had queued.
     *
     * When the server has acknowledged it, the tombstone stays queued and the purge steps over it,
     * so the rows survive until the delete has been delivered. It is invisible from this moment
     * either way.
     */
    private suspend fun flush(kind: DeletedItemKind, id: String): DeletionOutcome {
        val now = clock()
        val expiredAt = now - DELETION_RETENTION_MILLIS
        db.withTransaction {
            when (kind) {
                DeletedItemKind.Notebook -> notebooks.flush(id, expiredAt, now)
                DeletedItemKind.Section -> sections.flush(id, expiredAt, now)
                DeletedItemKind.Page -> pages.flush(id, expiredAt, now)
            }
            if (!serverKnowsOf(kind, id)) sync.deleteOutbox(kind.syncKind, id)
            // The same `now` the tombstone was backdated from, so `deletedAt <= cutoff` is exact
            // rather than a race against the clock advancing between two calls.
            purgeExpiredDeletions(now)
        }
        return DeletionOutcome.Flushed
    }

    /**
     * Whether the server has already been told this entity exists, or is about to be.
     *
     * The pending batch is tested by substring rather than by decoding it. `HierarchySync`'s change
     * model is private to it, and parsing one field from here would invert the dependency for a
     * question `String.contains` answers: ids are UUIDs, and a false match would cost one pushed
     * tombstone for something the server was going to be told about anyway.
     */
    private suspend fun serverKnowsOf(kind: DeletedItemKind, id: String): Boolean {
        if (sync.knownEntityIds(kind.syncKind, listOf(id)).isNotEmpty()) return true
        return localMetadata.value(PENDING_SYNC_BATCH_KEY)?.contains(id) == true
    }

    /**
     * The wire name `HierarchySync.SyncKind` pushes this row under.
     *
     * Spelled out here rather than imported for the reason [serverKnowsOf] gives; `DeletionPurgeDao`
     * writes the same three strings into its SQL for the same reason. These and
     * [PENDING_SYNC_BATCH_KEY] are pinned to the sync layer's spelling by behaviour rather than by a
     * string comparison: `HierarchySyncTest` flushes against a real `HierarchySync` and a server, so
     * a name that drifted would show up as a delete that never travelled.
     */
    private val DeletedItemKind.syncKind: String
        get() = when (this) {
            DeletedItemKind.Notebook -> "notebook"
            DeletedItemKind.Section -> "section"
            DeletedItemKind.Page -> "page"
        }

    /**
     * Loads a page body.
     *
     * A decode failure is reported rather than swallowed. Returning an empty document here would
     * be silently destructive: the editor would show a blank page and autosave would write that
     * blank page over content that was merely unreadable, not actually gone.
     *
     * What decodes is then brought up to the current schema. Migrating on read rather than in a bulk
     * pass means a page nobody opens is never rewritten, and an older build still reads what a newer
     * one saved — the same rolling-change property the per-row codec id gives the format.
     */
    suspend fun loadDoc(pageId: String): PageLoad {
        return decodeDoc(contents.byId(pageId))
    }

    private fun decodeDoc(row: PageContentEntity?): PageLoad {
        if (row == null) return PageLoad.Loaded(PageDoc.empty())
        // Decode with the codec that wrote the row, not the current default, so a format change
        // does not orphan everything written before it.
        val rowCodec = DocumentCodecs.byId(row.format) ?: run {
            DebugLog.w(DebugLog.DB) { "Page ${row.pageId} body has unknown format '${row.format}'" }
            return PageLoad.Unreadable(row.docJson, IllegalStateException("unknown format '${row.format}'"))
        }
        return runCatching { rowCodec.decode(row.docJson.encodeToByteArray()) }.fold(
            onSuccess = { PageLoad.Loaded(it.migrated()) },
            onFailure = {
                DebugLog.w(DebugLog.DB, it) { "Page ${row.pageId} body could not be decoded" }
                PageLoad.Unreadable(row.docJson, it)
            },
        )
    }

    suspend fun saveDoc(pageId: String, doc: PageDoc) = writeDoc(pageId, doc)

    /** Newest first. The compressed payloads deliberately do not travel with the list. */
    suspend fun revisionHistory(pageId: String): List<PageRevisionSummary> =
        revisions.history(pageId)

    suspend fun loadRevision(pageId: String, revisionId: String): PageRevisionLoad {
        val row = revisions.byId(pageId, revisionId) ?: return PageRevisionLoad.NotFound
        val summary = DocumentRevisionPayload.summary(row)
        return runCatching {
            val doc = DocumentRevisionPayload.unpack(row)
            InkRevisionPayload.unpack(row)
            PageRevisionLoad.Loaded(summary, doc)
        }.fold(
            onSuccess = { it },
            onFailure = { PageRevisionLoad.Unreadable(summary, it) },
        )
    }

    /**
     * Makes a checkpoint current and first checkpoints the state it replaces, even when the normal
     * coalescing window has not elapsed. A restore therefore never destroys the route back.
     */
    suspend fun restoreRevision(pageId: String, revisionId: String): PageRevisionLoad {
        val row = revisions.byId(pageId, revisionId) ?: return PageRevisionLoad.NotFound
        val summary = DocumentRevisionPayload.summary(row)
        val doc = runCatching { DocumentRevisionPayload.unpack(row) }.getOrElse {
            return PageRevisionLoad.Unreadable(summary, it)
        }
        val restoredInk = runCatching { InkRevisionPayload.unpack(row) }.getOrElse {
            return PageRevisionLoad.Unreadable(summary, it)
        }

        val now = clock()
        val encoded = codec.encodeToString(doc)
        val preview = doc.previewLine()
        val replaced = db.withTransaction {
            val previous = contents.byId(pageId) ?: return@withTransaction false
            val current = checkpointOf(previous, now)
            if (current.sameContentAs(row)) return@withTransaction false
            clearReplaceableStarter()
            // Forced even inside the coalescing window: the complete page being replaced must
            // remain reachable. Content identity keeps repeated A <-> B restores idempotent.
            storeCheckpoint(current)
            contents.upsert(PageContentEntity(pageId, encoded, now, codec.id))
            restoreInkLocked(pageId, restoredInk, now)
            pages.updatePreview(pageId, preview, now)
            true
        }
        DebugLog.i(DebugLog.DB) {
            if (replaced) "Restored page $pageId to version $revisionId"
            else "Page $pageId already matches version $revisionId; nothing written"
        }
        return PageRevisionLoad.Loaded(summary, doc)
    }

    private suspend fun writeDoc(pageId: String, doc: PageDoc) {
        val now = clock()
        val encoded = codec.encodeToString(doc)
        val preview = doc.previewLine()

        val written = db.withTransaction {
            val previous = contents.byId(pageId)
            if (previous?.docJson == encoded && previous.format == codec.id) return@withTransaction false
            clearReplaceableStarter()

            if (previous != null && shouldCheckpoint(pageId, now)) {
                storeCheckpoint(checkpointOf(previous, now))
            }
            contents.upsert(PageContentEntity(pageId, encoded, now, codec.id))
            pages.updatePreview(pageId, preview, now)
            true
        }
        if (written) DebugLog.i(DebugLog.DB) { "Saved page $pageId body (${encoded.length} chars)" }
    }

    private suspend fun shouldCheckpoint(pageId: String, now: Long): Boolean {
        val newest = revisions.newestTimestamp(pageId) ?: return true
        return now - newest >= REVISION_CHECKPOINT_INTERVAL_MS
    }

    /** Must run inside the caller's transaction so document and ink describe one instant. */
    private suspend fun checkpointOf(content: PageContentEntity, now: Long) =
        DocumentRevisionPayload.pack(
            row = content,
            createdAt = now,
            ink = InkRevisionPayload.pack(
                InkSnapshot.from(
                    strokes = ink.byPage(content.pageId),
                    erases = inkErases.byPage(content.pageId),
                    moves = inkMoves.byPage(content.pageId),
                ),
            ),
        )

    private suspend fun storeCheckpoint(checkpoint: PageRevisionEntity) {
        val healthyMatches = revisions.matchingContent(
            pageId = checkpoint.pageId,
            format = checkpoint.format,
            byteCount = checkpoint.byteCount,
            sha256 = checkpoint.sha256,
            inkFormat = checkpoint.inkFormat,
            inkByteCount = checkpoint.inkByteCount,
            inkSha256 = checkpoint.inkSha256,
        ).filter { candidate ->
            runCatching {
                DocumentRevisionPayload.unpack(candidate)
                InkRevisionPayload.unpack(candidate)
            }.isSuccess
        }
        if (healthyMatches.isEmpty()) {
            revisions.insert(checkpoint)
            revisions.trimToNewest(checkpoint.pageId, MAX_REVISIONS_PER_PAGE)
            DebugLog.i(DebugLog.DB) { "Saved version ${checkpoint.id} of page ${checkpoint.pageId}" }
        } else if (healthyMatches.size > 1) {
            revisions.deleteByIds(healthyMatches.drop(1).map { it.id })
            DebugLog.i(DebugLog.DB) {
                "Dropped ${healthyMatches.size - 1} duplicate version(s) of page ${checkpoint.pageId}"
            }
        }
    }

    private fun PageRevisionEntity.sameContentAs(other: PageRevisionEntity): Boolean =
        format == other.format && byteCount == other.byteCount && sha256 == other.sha256 &&
            inkFormat == other.inkFormat && inkByteCount == other.inkByteCount &&
            inkSha256 == other.inkSha256

    private suspend fun checkpointBeforeInkMutation(pageId: String, now: Long) {
        if (!shouldCheckpoint(pageId, now)) return
        contents.byId(pageId)?.let { storeCheckpoint(checkpointOf(it, now)) }
    }

    /** Replaces the active ink view while retaining later rows as tombstoned history. */
    private suspend fun restoreInkLocked(pageId: String, snapshot: InkSnapshot, now: Long) {
        inkText.deleteForPage(pageId)
        inkText.bumpGeneration(pageId)
        ink.softDeletePage(pageId, now)
        inkErases.softDeletePage(pageId, now)
        inkMoves.softDeletePage(pageId, now)
        snapshot.strokes.forEach { stroke ->
            ink.restoreSnapshotState(
                pageId = pageId,
                id = stroke.id,
                colorArgb = stroke.colorArgb,
                followsTheme = stroke.colorFollowsTheme,
                groupId = stroke.groupId,
            )
        }
        if (snapshot.eraseIds.isNotEmpty()) {
            inkErases.restoreSnapshotIds(pageId, snapshot.eraseIds)
        }
        if (snapshot.moveIds.isNotEmpty()) {
            inkMoves.restoreSnapshotIds(pageId, snapshot.moveIds)
        }
    }

    // --- ink -------------------------------------------------------------------------------

    /**
     * A page's live strokes, in draw order.
     *
     * Rows rather than the document: ink does not travel through [saveDoc], so drawing never
     * rewrites the document column and autosave latency stays independent of how much ink is on the
     * page.
     */
    suspend fun inkFor(pageId: String): List<InkStrokeEntity> = ink.byPage(pageId)

    /** Appends one stroke. Strokes are immutable, so this is the only way ink is ever written. */
    suspend fun addStroke(stroke: InkStrokeEntity): InkStrokeEntity = db.withTransaction {
        clearReplaceableStarter()
        checkpointBeforeInkMutation(stroke.pageId, clock())
        inkText.deleteForPage(stroke.pageId)
        inkText.bumpGeneration(stroke.pageId)
        stroke.copy(seq = ink.nextSeq(stroke.pageId)).also { ink.insert(it) }
    }.also { added ->
        DebugLog.d(DebugLog.DB) { "Added stroke ${added.id} to page ${added.pageId} (seq ${added.seq})" }
    }

    /** Replace whole source strokes only while the recognition snapshot is still current. */
    suspend fun replaceSpellingInk(issue: SpellingIssue, replacements: List<InkStrokeEntity>): Boolean =
        db.withTransaction {
            if (replacements.isEmpty() || replacements.any { it.pageId != issue.pageId } ||
                inkText.generation(issue.pageId) != issue.generation ||
                inkText.byPageIds(listOf(issue.pageId)).firstOrNull()?.layoutHash != issue.layoutHash
            ) return@withTransaction false
            val original = issue.word.strokeIds.chunked(SQLITE_BIND_CHUNK).flatMap { ink.byIds(it) }
            if (original.isEmpty() || original.size != issue.word.strokeIds.size ||
                original.any { it.pageId != issue.pageId || it.deletedAt != null }
            ) return@withTransaction false
            clearReplaceableStarter()
            val now = clock()
            checkpointBeforeInkMutation(issue.pageId, now)
            issue.word.strokeIds.chunked(SQLITE_BIND_CHUNK).forEach { ink.softDelete(it, now) }
            // Replacing a word keeps its place among the original lines for temporal OCR.
            // Ties within this block use the normal id ordering on every device.
            val sequence = original.minOf { it.seq }
            ink.insert(replacements.map { it.copy(seq = sequence) })
            inkText.deleteForPage(issue.pageId)
            inkText.bumpGeneration(issue.pageId)
            true
        }

    suspend fun toggleSpellingInk(remove: List<String>, restore: List<String>) = db.withTransaction {
        eraseStrokes(remove)
        restoreStrokes(restore)
    }

    /** Appends a copied selection as one contiguous draw-order block. */
    suspend fun addStrokes(strokes: List<InkStrokeEntity>): List<InkStrokeEntity> {
        if (strokes.isEmpty()) return emptyList()
        return db.withTransaction {
            clearReplaceableStarter()
            val pageId = strokes.first().pageId
            require(strokes.all { it.pageId == pageId }) { "copied strokes span multiple pages" }
            checkpointBeforeInkMutation(pageId, clock())
            inkText.deleteForPage(pageId)
            inkText.bumpGeneration(pageId)
            var sequence = ink.nextSeq(pageId)
            strokes.map { stroke -> stroke.copy(seq = sequence++).also { ink.insert(it) } }
        }.also { added ->
            DebugLog.d(DebugLog.DB) { "Added ${added.size} stroke(s) to page ${added.first().pageId}" }
        }
    }

    /**
     * Erases strokes by tombstone.
     *
     * Never a hard delete, for the same reason nothing else here is: a row that is gone cannot be
     * replicated, so an erase on one device would silently reappear from another.
     */
    suspend fun eraseStrokes(ids: List<String>) {
        if (ids.isEmpty()) return
        val now = clock()
        val pageIds = db.withTransaction {
            clearReplaceableStarter()
            val pageIds = ink.pageIdsFor(ids)
            pageIds.forEach { checkpointBeforeInkMutation(it, now) }
            pageIds.chunked(SQLITE_BIND_CHUNK).forEach { inkText.deleteForPages(it) }
            pageIds.forEach { inkText.bumpGeneration(it) }
            ink.softDelete(ids, now)
            pageIds
        }
        DebugLog.i(DebugLog.DB) { "Erased ${ids.size} stroke(s) on page(s) ${pageIds.joinToString()}" }
    }

    /** Restores stroke rows tombstoned by Draw-toolbar undo. */
    suspend fun restoreStrokes(ids: List<String>) {
        if (ids.isEmpty()) return
        val now = clock()
        val pageIds = db.withTransaction {
            clearReplaceableStarter()
            val pageIds = ink.pageIdsFor(ids)
            pageIds.forEach { checkpointBeforeInkMutation(it, now) }
            pageIds.chunked(SQLITE_BIND_CHUNK).forEach { inkText.deleteForPages(it) }
            pageIds.forEach { inkText.bumpGeneration(it) }
            ink.restore(ids)
            pageIds
        }
        DebugLog.i(DebugLog.DB) { "Restored ${ids.size} stroke(s) on page(s) ${pageIds.joinToString()}" }
    }

    suspend fun setInkColors(colors: Map<String, StrokeColor>) {
        if (colors.isEmpty()) return
        val now = clock()
        db.withTransaction {
            clearReplaceableStarter()
            ink.pageIdsFor(colors.keys.toList()).forEach { checkpointBeforeInkMutation(it, now) }
            colors.forEach { (id, color) -> ink.setColor(id, color.argb, color.followsTheme) }
        }
        DebugLog.i(DebugLog.DB) { "Recolored ${colors.size} stroke(s)" }
    }

    suspend fun setInkGroups(groups: Map<String, String?>) {
        if (groups.isEmpty()) return
        val now = clock()
        db.withTransaction {
            clearReplaceableStarter()
            ink.pageIdsFor(groups.keys.toList()).forEach { checkpointBeforeInkMutation(it, now) }
            groups.forEach { (id, group) -> ink.setGroup(id, group) }
        }
        DebugLog.i(DebugLog.DB) { "Regrouped ${groups.size} stroke(s)" }
    }

    suspend fun partialErasesFor(pageId: String): List<InkEraseWithTargets> =
        inkErases.byPage(pageId)

    suspend fun inkMovesFor(pageId: String): List<InkMoveWithTargets> =
        inkMoves.byPage(pageId)

    /**
     * What this page's operation clock has to start above.
     *
     * Read from the tables rather than derived from the operations that were replayed, because the
     * two differ by exactly the rows that make it a clock: an undone or pulled-and-tombstoned
     * operation is not replayed and still has to be counted. Two indexed maxima over a page's
     * operations, which number in the hundreds where its strokes number in the thousands.
     */
    suspend fun latestInkOperationAt(pageId: String): Long = maxOf(
        inkErases.latestCreatedAt(pageId) ?: 0L,
        inkMoves.latestCreatedAt(pageId) ?: 0L,
    )

    /**
     * Stores a normal-eraser gesture and its target set atomically. The mask without its targets
     * would be unsafe: replaying it against every page stroke would also erase ink drawn later.
     */
    suspend fun addPartialErase(erase: InkEraseEntity, strokeIds: List<String>) {
        if (strokeIds.isEmpty()) return
        db.withTransaction {
            clearReplaceableStarter()
            checkpointBeforeInkMutation(erase.pageId, clock())
            inkText.deleteForPage(erase.pageId)
            inkText.bumpGeneration(erase.pageId)
            inkErases.insert(erase)
            inkErases.insertTargets(strokeIds.distinct().map { InkEraseTargetEntity(erase.id, it) })
        }
        DebugLog.i(DebugLog.DB) {
            "Added partial erase ${erase.id} on page ${erase.pageId} over ${strokeIds.size} stroke(s)"
        }
    }

    /**
     * Tombstones strokes the eraser has taken the last piece of, so the seven-day purge collects
     * them.
     *
     * Ink is an append-only log, so rubbing a stroke out has always added rows — the erase and its
     * targets — while the stroke kept every point it was drawn with. On a page drawn and redrawn on
     * that is most of what the database holds: two thirds of the stroke rows on the test corpus had
     * no geometry left at all. A row whose live projection set is empty draws nothing, is reachable
     * by nothing, and is not ink any more.
     *
     * [deletedAt] rather than a delete of its own, so it lands in the machinery that already exists:
     * `DeletionPurgeWorker` hard-deletes it after the recovery window, cascading its target rows;
     * [restoreRevision] un-tombstones exactly the strokes a revision names; and `InkStrokeDao.byPage`
     * stops loading it immediately, which costs nothing because it had nothing to draw.
     *
     * Never told to the server. Deadness is a conclusion rather than an edit, and every device
     * reaches it from the same replicated erases, so pushing it would be one deletion per device per
     * stroke. Worse, a peer that has not yet pulled the erase would lose ink it can still see. The
     * triggers are therefore held off. (A stroke whose insert is still queued pushes the tombstone
     * with it; that peer holds the erase too, so it draws the same page either way.)
     *
     * No checkpoint, no recognition invalidation, no starter clearing: nothing a reader could
     * observe has changed, and a revision spent on a garbage collection would evict a real one.
     */
    suspend fun collectErasedAwayStrokes(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val now = clock()
        val collected = ids.distinct()
        db.withTransaction {
            // Set and cleared inside one transaction, as the pull does, so a sync running beside
            // this can neither see the flag nor have its own cleared: SQLite serialises writers.
            sync.setApplyingRemote(true)
            ink.softDelete(collected, now)
            sync.setApplyingRemote(false)
        }
        DebugLog.i(DebugLog.DB) { "Collected ${collected.size} fully erased stroke(s)" }
    }

    /**
     * Includes or excludes an existing erase operation from page-open replay.
     *
     * Undoing one restores every stroke it named, because [collectErasedAwayStrokes] may have
     * collected the ones it finished off and replay is about to give them their geometry back. The
     * targets it did not kill are already live, so this is a no-op for them.
     *
     * That cannot resurrect ink the *user* deleted: the canvas history is one linear ring, so a
     * delete made after this erase has to be undone before this erase can be, and a revision restore
     * drops the ring outright (`NotesViewModel.restoreRevision`).
     */
    suspend fun setPartialEraseActive(id: String, active: Boolean) {
        val now = clock()
        db.withTransaction {
            clearReplaceableStarter()
            inkErases.pageId(id)?.let {
                checkpointBeforeInkMutation(it, now)
                inkText.deleteForPage(it)
                inkText.bumpGeneration(it)
            }
            inkErases.setDeletedAt(id, if (active) null else now)
            if (!active) {
                ink.restore(inkErases.targetsForErases(listOf(id)).map { it.strokeId })
            }
        }
        DebugLog.i(DebugLog.DB) { "Partial erase $id ${if (active) "reapplied" else "undone"}" }
    }

    /** Stores a lasso move or resize with the source rows it was allowed to transform. */
    suspend fun addInkMove(move: InkMoveEntity, strokeIds: Collection<String>) {
        if (strokeIds.isEmpty()) return
        db.withTransaction {
            clearReplaceableStarter()
            checkpointBeforeInkMutation(move.pageId, clock())
            inkText.deleteForPage(move.pageId)
            inkText.bumpGeneration(move.pageId)
            inkMoves.insert(move)
            inkMoves.insertTargets(strokeIds.distinct().map { InkMoveTargetEntity(move.id, it) })
        }
        DebugLog.i(DebugLog.DB) {
            "Added ink move ${move.id} on page ${move.pageId} over ${strokeIds.size} stroke(s)"
        }
    }

    /** Includes or excludes an existing lasso transform from page-open replay. */
    suspend fun setInkMoveActive(id: String, active: Boolean) {
        val now = clock()
        db.withTransaction {
            clearReplaceableStarter()
            inkMoves.pageId(id)?.let {
                checkpointBeforeInkMutation(it, now)
                inkText.deleteForPage(it)
                inkText.bumpGeneration(it)
            }
            inkMoves.setDeletedAt(id, if (active) null else now)
        }
        DebugLog.i(DebugLog.DB) { "Ink move $id ${if (active) "reapplied" else "undone"}" }
    }

    // --- first run -------------------------------------------------------------------------

    /**
     * Seeds a starter notebook so the first launch is not an empty void. Only ever runs when the
     * database has no notebooks at all, so it cannot resurrect content the user deleted.
     *
     * The Welcome page is deliberately empty — [createPage] already writes `PageDoc.empty()`. It
     * used to open with a text outline explaining the ribbon, which put a container under the pen
     * before the owner had drawn anything and made the first gesture on a stylus-first app a text
     * selection.
     */
    suspend fun seedIfEmpty() {
        if (notebooks.count() > 0) return

        val notebookId = createNotebook("My Notebook")
        val gettingStarted = createSection(notebookId, "Getting Started")
        createSection(notebookId, "Ideas")

        createPage(gettingStarted, "Welcome")

        starterInkPage?.let { fixture ->
            val fixturePageId = createPage(gettingStarted, fixture.title)
            val rows = fixture.materialize(fixturePageId)
            db.withTransaction {
                ink.insert(rows.strokes)
                rows.erases.forEach { inkErases.insert(it) }
                inkErases.insertTargets(rows.eraseTargets)
                rows.moves.forEach { inkMoves.insert(it) }
                inkMoves.insertTargets(rows.moveTargets)
            }
        }
        // Written last: all calls above are seed construction, while any later content mutation
        // clears this marker. The UUID lets import remove only this installation's placeholder.
        localMetadata.put(LocalMetadataEntity(REPLACEABLE_STARTER_KEY, notebookId))
        DebugLog.i(DebugLog.DB) { "Seeded starter notebook $notebookId into an empty database" }
    }

    private suspend fun clearReplaceableStarter() {
        localMetadata.delete(REPLACEABLE_STARTER_KEY)
    }

    companion object {
        const val DELETION_RETENTION_DAYS = 7L
        const val DELETION_RETENTION_MILLIS = DELETION_RETENTION_DAYS * 24L * 60L * 60L * 1_000L

        const val REPLACEABLE_STARTER_KEY = "replaceableStarterNotebookId"

        /**
         * Prefix of the `local_metadata` key marking a notebook this device installed from a
         * `.vive` archive and has not yet pushed successfully.
         *
         * One key per notebook rather than one key holding a list: the rows are written and cleared
         * from different transactions — an import writes one, a push acknowledgement clears one —
         * and a shared list would make those two race for the whole set.
         *
         * Read by `HierarchySync` alone, to tell the two causes of a `purged` verdict apart. See
         * `HierarchySync.remapPurgedImport`.
         */
        const val IMPORTED_NOTEBOOK_KEY_PREFIX = "importedNotebook:"

        fun importedNotebookKey(notebookId: String): String =
            IMPORTED_NOTEBOOK_KEY_PREFIX + notebookId

        /**
         * Prefix of the `local_metadata` key recording where an archive's notebook ended up on this
         * device, when it could not keep the id the archive names.
         *
         * Written only by `HierarchySync.remapPurgedImport`, and permanent: the account retired the
         * archive's id, so every later import of that same file has to be told which notebook it is
         * an update of. Without it a `.vive` file whose notebook was moved would install a second
         * copy every time it was opened.
         *
         * Never synced: other devices hold the moved notebook without it, and `NotebookTransferManager`
         * finds it there by the archive's sections instead. Here it still answers once those sections
         * are gone.
         */
        const val IMPORT_REMAP_KEY_PREFIX = "importRemap:"

        fun importRemapKey(archiveNotebookId: String): String =
            IMPORT_REMAP_KEY_PREFIX + archiveNotebookId

        /**
         * `HierarchySync.PENDING_BATCH_KEY`, repeated rather than imported — see
         * [NotesRepository.serverKnowsOf]. The two are asserted equal by the flush suite.
         */
        const val PENDING_SYNC_BATCH_KEY = "syncPendingHierarchyBatch"
        /** Coalesces the editor's 400 ms autosaves into useful checkpoints instead of near-duplicates. */
        const val REVISION_CHECKPOINT_INTERVAL_MS = 30_000L
        const val MAX_REVISIONS_PER_PAGE = 40

        /**
         * How many ids go into one `IN (…)`.
         *
         * SQLite's default parameter limit is 999. Well under it, because a query is built from
         * these *plus* whatever else it binds.
         */
        private const val SQLITE_BIND_CHUNK = 400
    }
}
