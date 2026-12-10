package com.vivenotes.data

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vivenotes.data.db.AttachmentEntity
import com.vivenotes.data.db.InkEraseEntity
import com.vivenotes.data.db.InkEraseTargetEntity
import com.vivenotes.data.db.InkMoveTargetEntity
import com.vivenotes.data.db.NotesDatabase
import com.vivenotes.data.db.PageContentEntity
import com.vivenotes.data.db.StrokeColor
import com.vivenotes.data.db.LocalMetadataEntity
import com.vivenotes.data.db.SyncEntityStateEntity
import com.vivenotes.data.db.SyncStateEntity
import com.vivenotes.data.db.deferredNotebookContentKey
import com.vivenotes.ink.InkCodec
import com.vivenotes.ink.InkPoint
import com.vivenotes.model.Block
import com.vivenotes.model.Outline
import com.vivenotes.model.PageDoc
import com.vivenotes.model.plainText
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotebookTransferManagerTest {

    private lateinit var root: File
    private lateinit var db: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var attachmentStore: AttachmentStore
    private lateinit var transfers: NotebookTransferManager
    private var attachmentFile: File? = null
    private var now = 1_000_000L

    /**
     * Opens a database wired the way [NotesDatabase.create] wires the real one.
     *
     * The callback is the part that matters and the part that was missing: it installs the sync
     * triggers, so an export taken here carries the same `sqlite_master` a connected device's
     * export carries. Without it these tests exercised a database shape that only exists in tests,
     * and a bundle that no build could import passed them all.
     */
    private fun openDatabase(name: String): NotesDatabase = Room.databaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext,
        NotesDatabase::class.java,
        File(root, name).absolutePath,
    ).addCallback(NotesDatabase.SYNC_TRIGGER_CALLBACK).allowMainThreadQueries().build()

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.cacheDir, "notebook-transfer-manager-test")
        root.deleteRecursively()
        root.mkdirs()
        db = openDatabase("source.db")
        repository = NotesRepository(db, clock = { now })
        attachmentStore = AttachmentStore(context, db)
        transfers = NotebookTransferManager(
            context = context,
            db = db,
            attachmentStore = attachmentStore,
            transferRoot = File(root, "transfers"),
            clock = { now },
        )
    }

    @After
    fun tearDown() {
        db.close()
        attachmentFile?.delete()
        root.deleteRecursively()
    }

    @Test
    fun importPickerSupportsProviderMimeFallbacks() {
        assertTrue(
            NotebookTransferManager.importMimeTypes().contains("application/octet-stream"),
        )
        assertTrue(NotebookTransferManager.importMimeTypes().contains("application/zip"))
    }

    @Test
    fun svgAttachmentsSurviveNotebookExportAndImportWithoutConversion() = runBlocking {
        val source = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 80 40"><path fill="red" d="M40 0h40v40H40z"/></svg>""".encodeToByteArray()
        val picture = attachmentStore.import(source)!!
        attachmentFile = attachmentStore.fileFor(picture.id)
        val notebook = repository.createNotebook("Vectors")
        val section = repository.createSection(notebook, "Art")
        val page = repository.createPage(section, "SVG")
        repository.saveDoc(page, PageDoc(outlines = listOf(
            Outline.Image("svg", attachmentId = picture.id, width = 320f, height = 160f),
        )))
        val archive = ByteArrayOutputStream().also { transfers.exportNotebook(notebook, it) }.toByteArray()
        attachmentStore.fileFor(picture.id).delete()
        val destination = openDatabase("svg-destination.db")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val destinationStore = AttachmentStore(context, destination)
        try {
            NotebookTransferManager(context, destination, destinationStore, transferRoot = File(root, "svg-import"))
                .importNotebook(ByteArrayInputStream(archive))
            assertArrayEquals(source, destinationStore.fileFor(picture.id).readBytes())
            assertEquals("image/svg+xml", destination.attachmentDao().byId(picture.id)!!.mimeType)
            assertTrue(destinationStore.loadSvg(picture.id) != null)
        } finally { destination.close() }
    }

    @Test
    fun importReplacesUntouchedCleanInstallStarterByItsRecordedUuid() = runBlocking {
        val importedId = repository.createNotebook("Restored Notebook")
        val importedSection = repository.createSection(importedId, "Pages")
        repository.createPage(importedSection, "From backup")
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(importedId, it) }
            .toByteArray()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val destinationDb = openDatabase("clean-install.db")
        try {
            val destinationRepository = NotesRepository(destinationDb, clock = { now })
            destinationRepository.seedIfEmpty()
            val starterId = destinationDb.localMetadataDao()
                .value(NotesRepository.REPLACEABLE_STARTER_KEY)!!
            assertTrue(starterId != importedId)

            val result = NotebookTransferManager(
                context,
                destinationDb,
                AttachmentStore(context, destinationDb),
                transferRoot = File(root, "clean-install-transfers"),
                clock = { now },
            ).importNotebook(ByteArrayInputStream(bundle))

            assertEquals(importedId, result.notebookId)
            assertEquals(1, destinationDb.notebookDao().count())
            // Tombstoned, not erased. `retirePlaceholder` stopped hard-deleting the starter when
            // the sync client landed: the row has to stay so its removal can be pushed, or a device
            // that already saw the placeholder would keep showing it for ever. Gone from the live
            // list — which `count()` above asserts — is the whole of what "replaced" means here.
            assertTrue(destinationDb.notebookDao().byId(starterId)?.deletedAt != null)
            assertTrue(destinationDb.notebookDao().byId(importedId) != null)
        } finally {
            destinationDb.close()
        }
    }

    @Test
    fun importKeepsStarterAfterItHasBeenEdited() = runBlocking {
        val importedId = repository.createNotebook("Restored Notebook")
        val importedSection = repository.createSection(importedId, "Pages")
        repository.createPage(importedSection, "From backup")
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(importedId, it) }
            .toByteArray()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val destinationDb = openDatabase("edited-install.db")
        try {
            val destinationRepository = NotesRepository(destinationDb, clock = { now })
            destinationRepository.seedIfEmpty()
            val starterId = destinationDb.localMetadataDao()
                .value(NotesRepository.REPLACEABLE_STARTER_KEY)!!
            destinationRepository.renameNotebook(starterId, "My real notes")

            NotebookTransferManager(
                context,
                destinationDb,
                AttachmentStore(context, destinationDb),
                transferRoot = File(root, "edited-install-transfers"),
                clock = { now },
            ).importNotebook(ByteArrayInputStream(bundle))

            assertEquals(2, destinationDb.notebookDao().count())
            assertEquals("My real notes", destinationDb.notebookDao().byId(starterId)?.name)
            assertTrue(destinationDb.notebookDao().byId(importedId) != null)
        } finally {
            destinationDb.close()
        }
    }

    @Test
    fun importingADeletedNotebookRestoresItsStableId() = runBlocking {
        val notebookId = repository.createNotebook("Field Notes")
        val sectionId = repository.createSection(notebookId, "Observations")
        val pageId = repository.createPage(sectionId, "Heron")
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(notebookId, it) }
            .toByteArray()

        now += 1
        repository.deleteNotebook(notebookId)
        val deletionTime = db.notebookDao().byId(notebookId)!!.updatedAt
        assertEquals(0, db.notebookDao().count())

        val result = transfers.importNotebook(ByteArrayInputStream(bundle))
        val restored = db.notebookDao().byId(notebookId)!!

        assertFalse(result.created)
        assertTrue(result.restored)
        assertEquals(sectionId, result.firstSectionId)
        assertEquals(pageId, result.firstPageId)
        assertEquals(1, db.notebookDao().count())
        assertEquals(null, restored.deletedAt)
        assertTrue("restore did not supersede the deletion timestamp", restored.updatedAt > deletionTime)
    }

    @Test
    fun animportMarksTheNotebookUntilTheServerHasTakenIt() = runBlocking {
        // The mark `HierarchySync.applyPurgeOrRemap` reads. A bundle carries the notebook's stable
        // id, so an import is the one ordinary way to come to hold a notebook under an id the
        // account permanently deleted; without this the push behind the import is refused `purged`
        // and the notebook is erased seconds after it appears.
        val notebookId = repository.createNotebook("Field Notes")
        repository.createSection(notebookId, "Observations")
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(notebookId, it) }
            .toByteArray()
        db.localMetadataDao().delete(NotesRepository.importedNotebookKey(notebookId))

        transfers.importNotebook(ByteArrayInputStream(bundle))

        assertEquals(
            "$now",
            db.localMetadataDao().value(NotesRepository.importedNotebookKey(notebookId)),
        )
    }

    @Test
    fun aReImportUpdatesTheNotebookAPurgeMovedRatherThanInstallingASecondCopy() = runBlocking {
        val archiveNotebookId = repository.createNotebook("Field Notes")
        val sectionId = repository.createSection(archiveNotebookId, "Observations")
        val pageId = repository.createPage(sectionId, "Heron")
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(archiveNotebookId, it) }
            .toByteArray()

        // The state `HierarchySync.remapPurgedImport` leaves once the account has permanently
        // deleted the id this archive names: the same rows under a fresh notebook id, and a note of
        // where they went. The archive can never name that notebook again on its own.
        val movedId = "01a0039f-1bbc-7979-ad06-000000000001"
        db.notebookDao().upsert(db.notebookDao().byId(archiveNotebookId)!!.copy(id = movedId))
        db.sectionDao().repointNotebook(archiveNotebookId, movedId)
        db.notebookDao().hardDelete(archiveNotebookId)
        db.localMetadataDao().put(
            LocalMetadataEntity(NotesRepository.importRemapKey(archiveNotebookId), movedId),
        )

        now += 1
        val result = transfers.importNotebook(ByteArrayInputStream(bundle))

        assertEquals("the file must update its copy, not add one", 1, db.notebookDao().count())
        assertEquals(movedId, result.notebookId)
        assertFalse("it is an update of the moved notebook", result.created)
        assertNull("the retired id must not come back", db.notebookDao().byId(archiveNotebookId))

        // The subtree is the archive's own ids under the moved parent, which is what makes this an
        // update rather than a copy: nothing below a section was ever retired.
        assertEquals(listOf(sectionId), db.sectionDao().allInNotebook(movedId).map { it.id })
        assertEquals(movedId, db.sectionDao().byId(sectionId)!!.notebookId)
        assertNotNull(db.pageDao().byId(pageId))
    }

    @Test
    fun aReImportFindsTheNotebookAPurgeMovedOnAnotherDevice() = runBlocking {
        val archiveNotebookId = repository.createNotebook("Field Notes")
        val sectionId = repository.createSection(archiveNotebookId, "Observations")
        val pageId = repository.createPage(sectionId, "Heron")
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(archiveNotebookId, it) }
            .toByteArray()

        // What every device but the one that made the move holds: the moved notebook arrived through
        // sync with the archive's sections under it, and no record of where it went, because
        // `local_metadata` never syncs. The retired id can arrive as well, as a tombstone.
        val original = db.notebookDao().byId(archiveNotebookId)!!
        val movedId = "01a0039f-1bbc-7979-ad06-000000000002"
        db.notebookDao().upsert(original.copy(id = movedId))
        db.sectionDao().repointNotebook(archiveNotebookId, movedId)
        db.notebookDao().upsert(original.copy(updatedAt = now, deletedAt = now))
        repository.closeNotebook(movedId)

        now += 1
        val result = transfers.importNotebook(ByteArrayInputStream(bundle))

        assertEquals(movedId, result.notebookId)
        assertFalse("it is an update of the moved notebook", result.created)
        assertEquals(movedId, db.sectionDao().byId(sectionId)!!.notebookId)
        assertNotNull(db.pageDao().byId(pageId))
        assertNull("an imported notebook arrives open", db.notebookDao().byId(movedId)!!.closedAt)
        assertNotNull("the retired id stays deleted", db.notebookDao().byId(archiveNotebookId)!!.deletedAt)
    }

    @Test
    fun anImportIntoANotebookWhoseContentsAreNotOnTheDeviceIsRefused() = runBlocking {
        val archiveNotebookId = repository.createNotebook("Field Notes")
        val sectionId = repository.createSection(archiveNotebookId, "Observations")
        repository.createPage(sectionId, "Heron")
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(archiveNotebookId, it) }
            .toByteArray()

        // A moved notebook first seen here already closed: its pages are here and their contents
        // are not, so the restore could not tombstone ink added since the export.
        val movedId = "01a0039f-1bbc-7979-ad06-000000000003"
        db.notebookDao().upsert(db.notebookDao().byId(archiveNotebookId)!!.copy(id = movedId))
        db.sectionDao().repointNotebook(archiveNotebookId, movedId)
        db.notebookDao().hardDelete(archiveNotebookId)
        db.notebookDao().setClosed(movedId, now, now)
        db.localMetadataDao().put(LocalMetadataEntity(deferredNotebookContentKey(movedId), "$now"))

        val failure = runCatching {
            transfers.importNotebook(ByteArrayInputStream(bundle))
        }.exceptionOrNull()

        assertTrue(failure is NotebookTransferException)
        assertTrue(
            "the message has to say what to do about it",
            failure!!.message!!.contains("Bring it back"),
        )
        assertEquals("nothing was reopened", now, db.notebookDao().byId(movedId)!!.closedAt)
        assertNotNull(db.localMetadataDao().value(deferredNotebookContentKey(movedId)))
        assertNull(db.notebookDao().byId(archiveNotebookId))
    }

    @Test
    fun sectionsHeldByAnUnrelatedNotebookStillRefuseTheImport() = runBlocking {
        val archiveNotebookId = repository.createNotebook("Field Notes")
        val sectionId = repository.createSection(archiveNotebookId, "Observations")
        repository.createPage(sectionId, "Heron")
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(archiveNotebookId, it) }
            .toByteArray()

        // The archive's sections under a notebook that is not a copy of the archive's: a different
        // creation time is what tells it apart from one a purge moved.
        val original = db.notebookDao().byId(archiveNotebookId)!!
        val otherId = "01a0039f-1bbc-7979-ad06-000000000004"
        db.notebookDao().upsert(original.copy(id = otherId, createdAt = original.createdAt + 1))
        db.sectionDao().repointNotebook(archiveNotebookId, otherId)
        db.notebookDao().hardDelete(archiveNotebookId)

        val failure = runCatching {
            transfers.importNotebook(ByteArrayInputStream(bundle))
        }.exceptionOrNull()

        assertEquals("A section id belongs to another notebook.", failure?.message)
        assertNull(db.notebookDao().byId(archiveNotebookId))
        assertEquals(otherId, db.sectionDao().byId(sectionId)!!.notebookId)
    }

    @Test
    fun aNotebookTheServerAlreadyHoldsIsNotMarkedAsAnUnsentImport() = runBlocking {
        // The marker means "the server has never taken this", and a re-import of an old file must
        // not claim otherwise: an id the account has stored is one Permanently delete has to reach.
        val notebookId = repository.createNotebook("Field Notes")
        repository.createSection(notebookId, "Observations")
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(notebookId, it) }
            .toByteArray()
        db.syncDao().putEntityState(
            SyncEntityStateEntity("notebook", notebookId, 7L, "{}"),
        )
        db.localMetadataDao().put(
            LocalMetadataEntity(NotesRepository.importedNotebookKey(notebookId), "stale"),
        )

        transfers.importNotebook(ByteArrayInputStream(bundle))

        assertNull(
            "a stale marker must go with the import that found it",
            db.localMetadataDao().value(NotesRepository.importedNotebookKey(notebookId)),
        )
    }

    @Test
    fun importRestoresArchivedPageMetadataAndDocumentOverANewerLocalDeletion() = runBlocking {
        val notebookId = repository.createNotebook("Field Notes")
        val sectionId = repository.createSection(notebookId, "Observations")
        val pageId = repository.createPage(sectionId, "Archived page")
        repository.saveDoc(
            pageId,
            PageDoc(outlines = listOf(Outline.Text(id = "text", blocks = listOf(Block.of("archived"))))),
        )
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(notebookId, it) }
            .toByteArray()

        now += 1
        repository.renamePage(pageId, "Local page")
        repository.saveDoc(
            pageId,
            PageDoc(outlines = listOf(Outline.Text(id = "text", blocks = listOf(Block.of("local"))))),
        )
        repository.deletePage(pageId)
        val deletionTime = db.pageDao().byId(pageId)!!.updatedAt

        val result = transfers.importNotebook(ByteArrayInputStream(bundle))
        val restoredPage = db.pageDao().byId(pageId)!!
        val restoredDoc = repository.loadDoc(pageId) as PageLoad.Loaded

        assertFalse(result.created)
        assertTrue(result.restored)
        assertEquals("Archived page", restoredPage.title)
        assertEquals(null, restoredPage.deletedAt)
        assertTrue("restored page did not supersede its deletion", restoredPage.updatedAt > deletionTime)
        assertEquals("archived", restoredDoc.doc.plainText())
    }

    @Test
    fun exportThenImportCopiesTextInkHistoryAndAttachments() = runBlocking {
        val notebookId = repository.createNotebook("Field Notes")
        val sectionId = repository.createSection(notebookId, "Observations")
        val pageId = repository.createPage(sectionId, "Heron")
        val attachment = makeAttachment()
        repository.saveDoc(
            pageId,
            PageDoc(
                outlines = listOf(
                    Outline.Text(id = "text", blocks = listOf(Block.of("river bank"))),
                    Outline.Image(
                        id = "photo",
                        attachmentId = attachment.id,
                        width = 120f,
                        height = 80f,
                    ),
                ),
            ),
        )

        val pen = PenPreset(colorArgb = 0xFF112233.toInt(), colorFollowsTheme = false)
        val inputs = MutableStrokeInputBatch().apply {
            add(InputToolType.UNKNOWN, 10f, 20f, 0L)
            add(InputToolType.UNKNOWN, 30f, 40f, 10L)
        }.toImmutable()
        val storedStroke = repository.addStroke(
            InkCodec.encode(Stroke(InkCodec.brushFor(pen), inputs), pageId, 0, pen, now),
        )
        now += NotesRepository.REVISION_CHECKPOINT_INTERVAL_MS
        repository.setInkColors(
            mapOf(storedStroke.id to StrokeColor(0xFF556677.toInt(), false)),
        )
        val sourceRevisionCount = repository.revisionHistory(pageId).size

        val firstBundle = ByteArrayOutputStream()
            .also { transfers.exportNotebook(notebookId, it) }
            .toByteArray()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val destinationDb = openDatabase("destination.db")
        try {
            val destinationStore = AttachmentStore(context, destinationDb)
            val destinationTransfers = NotebookTransferManager(
                context,
                destinationDb,
                destinationStore,
                transferRoot = File(root, "destination-transfers"),
                clock = { now },
            )
            val destinationRepository = NotesRepository(destinationDb, clock = { now })
            val result = destinationTransfers.importNotebook(ByteArrayInputStream(firstBundle))

            assertTrue(result.created)
            assertEquals(notebookId, result.notebookId)
            assertEquals("Field Notes", result.notebookName)
            val importedPageId = result.firstPageId!!
            val imported = destinationRepository.loadDoc(importedPageId) as PageLoad.Loaded
            assertEquals("river bank", imported.doc.plainText())
            assertEquals(
                attachment.id,
                imported.doc.outlines.filterIsInstance<Outline.Image>().single().attachmentId,
            )
            assertEquals(0xFF556677.toInt(), destinationRepository.inkFor(importedPageId).single().colorArgb)
            assertEquals(sourceRevisionCount, destinationRepository.revisionHistory(importedPageId).size)

            val destinationOnlyStroke = destinationRepository.addStroke(
                InkCodec.encode(Stroke(InkCodec.brushFor(pen), inputs), importedPageId, 1, pen, now),
            )
            val destinationOnlySection = destinationRepository.createSection(notebookId, "Local section")
            val pageInDestinationOnlySection = destinationRepository.createPage(
                destinationOnlySection,
                "Local section page",
            )
            assertEquals(2, destinationRepository.inkFor(importedPageId).size)

            val revisionRows = destinationRepository.revisionHistory(importedPageId).map { summary ->
                destinationDb.pageRevisionDao().byId(importedPageId, summary.id)!!
            }
            assertTrue(
                "ink history did not retain the stable stroke id",
                revisionRows.map(InkRevisionPayload::unpack).any { snapshot ->
                    snapshot.strokes.any {
                        it.id == storedStroke.id && it.colorArgb == 0xFF112233.toInt()
                    }
                },
            )

            now += 1
            repository.saveDoc(
                pageId,
                PageDoc(
                    outlines = listOf(
                        Outline.Text(id = "text", blocks = listOf(Block.of("river bank updated"))),
                        Outline.Image(
                            id = "photo",
                            attachmentId = attachment.id,
                            width = 120f,
                            height = 80f,
                        ),
                    ),
                ),
            )
            val changedBundle = ByteArrayOutputStream()
                .also { transfers.exportNotebook(notebookId, it) }
                .toByteArray()
            val synced = destinationTransfers.importNotebook(ByteArrayInputStream(changedBundle))

            assertFalse(synced.created)
            assertEquals(1, destinationDb.notebookDao().count())
            assertEquals(
                "river bank updated",
                (destinationRepository.loadDoc(pageId) as PageLoad.Loaded).doc.plainText(),
            )
            assertTrue(
                "the authoritative import kept destination-only ink live",
                destinationDb.inkStrokeDao().byIds(listOf(destinationOnlyStroke.id)).single().deletedAt != null,
            )
            assertTrue(
                "the authoritative import kept a destination-only section live",
                destinationDb.sectionDao().byId(destinationOnlySection)!!.deletedAt != null,
            )
            assertTrue(
                "a page under a removed local-only section should no longer be reachable",
                destinationRepository.pagesInNotebook(notebookId)
                    .none { it.id == pageInDestinationOnlySection },
            )
            assertEquals(1, destinationRepository.inkFor(importedPageId).size)
            val revisionsAfterSync = destinationRepository.revisionHistory(pageId).size

            destinationTransfers.importNotebook(ByteArrayInputStream(changedBundle))

            assertEquals("reimport duplicated the notebook", 1, destinationDb.notebookDao().count())
            assertEquals(
                "reimport duplicated version history",
                revisionsAfterSync,
                destinationRepository.revisionHistory(pageId).size,
            )
            assertEquals(1, destinationDb.attachmentDao().byId(attachment.id)!!.refCount)
            assertTrue(destinationStore.fileFor(attachment.id).isFile)

            val destinationOnlyPage = destinationRepository.createPage(sectionId, "destination only")
            now += 1
            repository.deletePage(pageId)
            val deletionBundle = ByteArrayOutputStream()
                .also { transfers.exportNotebook(notebookId, it) }
                .toByteArray()

            destinationTransfers.importNotebook(ByteArrayInputStream(deletionBundle))

            assertTrue("newer deletion did not sync", destinationDb.pageDao().byId(pageId)!!.deletedAt != null)
            assertTrue(
                "the authoritative import kept a destination-only page live",
                destinationDb.pageDao().byId(destinationOnlyPage)!!.deletedAt != null,
            )
        } finally {
            destinationDb.close()
        }
    }

    @Test
    fun exportThenImportPreservesTargetsWhoseStrokeWasPurged() = runBlocking {
        val notebookId = repository.createNotebook("Field Notes")
        val sectionId = repository.createSection(notebookId, "Observations")
        val pageId = repository.createPage(sectionId, "Heron")
        val pen = PenPreset(colorArgb = 0xFF112233.toInt(), colorFollowsTheme = false)
        val inputs = MutableStrokeInputBatch().apply {
            add(InputToolType.UNKNOWN, 10f, 20f, 0L)
            add(InputToolType.UNKNOWN, 30f, 40f, 10L)
        }.toImmutable()
        val stroke = InkCodec.encode(Stroke(InkCodec.brushFor(pen), inputs), pageId, 0, pen, now)
        db.inkStrokeDao().insert(stroke)

        val erase = InkEraseEntity(
            id = "01a06591-0000-7000-8000-000000000001",
            pageId = pageId,
            sizeDp = 12f,
            points = stroke.points,
            enc = stroke.enc,
            createdAt = now + 1,
        )
        val move = InkCodec.encodeMove(
            path = listOf(InkPoint(5f, 5f), InkPoint(35f, 5f), InkPoint(35f, 45f)),
            pageId = pageId,
            dx = 4f,
            dy = 6f,
            now = now + 2,
        ).copy(id = "01a06591-0000-7000-8000-000000000002")
        db.inkEraseDao().insert(erase)
        db.inkEraseDao().insertTargets(listOf(InkEraseTargetEntity(erase.id, stroke.id)))
        db.inkMoveDao().insert(move)
        db.inkMoveDao().insertTargets(listOf(InkMoveTargetEntity(move.id, stroke.id)))

        // Save a revision while the stroke and both operations are still on the page.
        now += NotesRepository.REVISION_CHECKPOINT_INTERVAL_MS
        repository.saveDoc(pageId, PageDoc(outlines = listOf(Outline.Text(
            id = "text", blocks = listOf(Block.of("after the checkpoint")),
        ))))
        val revision = db.pageRevisionDao().byPageIds(listOf(pageId)).single {
            InkRevisionPayload.unpack(it).strokes.any { state -> state.id == stroke.id }
        }
        db.inkStrokeDao().softDelete(listOf(stroke.id), now)
        now += NotesRepository.DELETION_RETENTION_MILLIS
        assertEquals(1, repository.purgeExpiredDeletions(now).inkStrokes)
        assertTrue(db.inkStrokeDao().byIds(listOf(stroke.id)).isEmpty())

        val bundle = ByteArrayOutputStream()
            .also { transfers.exportNotebook(notebookId, it) }
            .toByteArray()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val destinationDb = openDatabase("purged-target-destination.db")
        try {
            val destinationTransfers = NotebookTransferManager(
                context,
                destinationDb,
                AttachmentStore(context, destinationDb),
                transferRoot = File(root, "purged-target-transfers"),
                clock = { now },
            )

            destinationTransfers.importNotebook(ByteArrayInputStream(bundle))

            assertEquals(revision, destinationDb.pageRevisionDao().byId(pageId, revision.id))
            val destination = NotesRepository(destinationDb, clock = { now })
            assertTrue(destination.restoreRevision(pageId, revision.id) is PageRevisionLoad.Loaded)
            assertTrue(destinationDb.inkStrokeDao().byIds(listOf(stroke.id)).isEmpty())
            assertEquals(
                listOf(InkEraseTargetEntity(erase.id, stroke.id)),
                destinationDb.inkEraseDao().targetsForErases(listOf(erase.id)),
            )
            assertEquals(
                listOf(InkMoveTargetEntity(move.id, stroke.id)),
                destinationDb.inkMoveDao().targetsForMoves(listOf(move.id)),
            )
        } finally {
            destinationDb.close()
        }
    }

    @Test
    fun pathTraversalIsRejectedBeforeTheLiveDatabaseChanges() = runBlocking {
        val before = db.notebookDao().count()
        val archive = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry("../escape"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
            }
        }.toByteArray()

        val failure = runCatching {
            transfers.importNotebook(ByteArrayInputStream(archive))
        }.exceptionOrNull()

        assertTrue(failure is NotebookTransferException)
        assertEquals(before, db.notebookDao().count())
    }

    @Test
    fun corruptedManifestIsRejectedBeforeTheLiveDatabaseChanges() = runBlocking {
        val notebookId = repository.createNotebook("Original")
        val sectionId = repository.createSection(notebookId, "Section")
        repository.createPage(sectionId, "Page")
        val exported = ByteArrayOutputStream().also {
            transfers.exportNotebook(notebookId, it)
        }.toByteArray()
        val corrupted = rewriteEntry(exported, "manifest.json") { bytes ->
            bytes.copyOf().also { it[it.lastIndex] = '!'.code.toByte() }
        }
        val before = db.notebookDao().count()

        val failure = runCatching {
            transfers.importNotebook(ByteArrayInputStream(corrupted))
        }.exceptionOrNull()

        assertTrue(failure is NotebookTransferException)
        assertEquals(before, db.notebookDao().count())
    }

    /**
     * A bundle carries the notebook and nothing about the account that exported it.
     *
     * The three `sync_*` tables and their triggers exist on every real install, and `VACUUM INTO`
     * copies all of it. Left in, three things break: `validateSchema` compares the bundle's table
     * set to `EXPECTED_COLUMNS` exactly and rejects the file; the surviving triggers fire while the
     * export rewrites `attachments`; and the importer inherits a cursor belonging to another
     * account. Asserted on the bundle rather than through a round trip, which would only prove the
     * importer accepts the file.
     */
    @Test
    fun exportStripsTheSyncLayerFromTheBundle() = runBlocking {
        db.syncDao().putState(SyncStateEntity(accountId = "account-under-test"))
        val notebookId = repository.createNotebook("Connected")
        val sectionId = repository.createSection(notebookId, "Section")
        repository.createPage(sectionId, "Page")
        makeAttachment()
        // The triggers only fire for a connected database, so a silent no-op here would make the
        // rest of the test vacuous.
        assertTrue(db.syncDao().outbox(limit = 100).isNotEmpty())

        val bundle = ByteArrayOutputStream()
            .also { transfers.exportNotebook(notebookId, it) }
            .toByteArray()

        val extracted = File(root, "bundle.sqlite")
        ZipInputStream(ByteArrayInputStream(bundle)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "notebook.sqlite") extracted.writeBytes(zip.readBytes())
                zip.closeEntry()
            }
        }
        assertTrue(extracted.isFile)

        val objects = SQLiteDatabase.openDatabase(
            extracted.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY,
        ).use { bundleDb ->
            bundleDb.rawQuery(
                "SELECT type, name FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'",
                null,
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1))
                }
            }
        }

        assertEquals(emptyList<Pair<String, String>>(), objects.filter { it.first == "trigger" })
        assertEquals(emptyList<Pair<String, String>>(), objects.filter { it.first == "view" })
        assertEquals(
            emptyList<String>(),
            objects.filter { it.first == "table" }.map { it.second }
                .filter { it.startsWith("sync_") },
        )
        // The export edits its own snapshot: what this device still owes its server has to survive
        // having been asked for a file.
        assertTrue(db.syncDao().outbox(limit = 100).isNotEmpty())
        assertTrue(db.syncDao().state() != null)
    }

    /**
     * Which shelf a notebook sits on is this account's business, not the notebook's content.
     *
     * Asserted on the extracted database rather than on a round trip, for the reason
     * [exportStripsTheSyncLayerFromTheBundle] is: a round trip only proves the importer accepts the
     * file, and the claim here is that the columns are not in it. Keeping `EXPECTED_COLUMNS`
     * untouched is what lets a `.vive` written before the shelf existed still import.
     */
    @Test
    fun exportDropsTheShelfColumnsSoTheBundleFormatIsUnchanged() = runBlocking {
        val notebookId = repository.createNotebook("Closed")
        val sectionId = repository.createSection(notebookId, "Section")
        repository.createPage(sectionId, "Page")
        repository.closeNotebook(notebookId)

        val bundle = ByteArrayOutputStream()
            .also { transfers.exportNotebook(notebookId, it) }
            .toByteArray()

        val extracted = File(root, "shelf.sqlite")
        ZipInputStream(ByteArrayInputStream(bundle)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "notebook.sqlite") extracted.writeBytes(zip.readBytes())
                zip.closeEntry()
            }
        }

        val columns = SQLiteDatabase.openDatabase(
            extracted.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY,
        ).use { bundleDb ->
            bundleDb.rawQuery("PRAGMA table_info(notebooks)", null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(1)) }
            }
        }

        assertEquals(
            listOf(
                "id", "name", "colorArgb", "sortIndex", "expanded",
                "createdAt", "updatedAt", "deletedAt",
            ),
            columns,
        )
        // The export edits its snapshot, not the live database.
        assertEquals(now, db.notebookDao().byId(notebookId)!!.closedAt)
    }

    /** A body past Android's 2 MB cursor window, which a raw `SELECT *` could not read either way. */
    @Test
    fun exportThenImportCarriesABodyPastTheCursorWindow() = runBlocking {
        val notebookId = repository.createNotebook("Long")
        val sectionId = repository.createSection(notebookId, "Section")
        val pageId = repository.createPage(sectionId, "Pasted")
        val text = "aé€😀".repeat(800_000)
        repository.saveDoc(
            pageId,
            PageDoc(outlines = listOf(Outline.Text(id = "text", blocks = listOf(Block.of(text))))),
        )
        val bundle = ByteArrayOutputStream().also { transfers.exportNotebook(notebookId, it) }
            .toByteArray()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val destinationDb = openDatabase("large-body.db")
        try {
            NotebookTransferManager(
                context,
                destinationDb,
                AttachmentStore(context, destinationDb),
                transferRoot = File(root, "large-body-transfers"),
                clock = { now },
            ).importNotebook(ByteArrayInputStream(bundle))

            val load = NotesRepository(destinationDb, clock = { now }).loadDoc(pageId)
            val outline = (load as PageLoad.Loaded).doc.outlines.single() as Outline.Text
            assertEquals(text, outline.blocks.single().text)
        } finally {
            destinationDb.close()
        }
    }

    /**
     * Reading in pieces took away the accident that stopped a crafted bundle being loaded into memory,
     * so the limit has to be checked before any of the body leaves the database. Import and export
     * read through the same function, which is why going through export proves it for both.
     */
    @Test
    fun aBodyPastTheSafeLimitIsRefusedWithAMessageRatherThanRead() = runBlocking {
        val notebookId = repository.createNotebook("Too long")
        val sectionId = repository.createSection(notebookId, "Section")
        val pageId = repository.createPage(sectionId, "Pasted")
        db.pageContentDao().upsert(
            PageContentEntity(
                pageId,
                "x".repeat(DocumentRevisionPayload.MAX_DOCUMENT_BYTES + 1),
                now,
                "json/1",
            ),
        )

        val failure = runCatching {
            transfers.exportNotebook(notebookId, ByteArrayOutputStream())
        }.exceptionOrNull()

        assertTrue("$failure", failure is NotebookTransferException)
        assertTrue(failure!!.message!!.contains("safe import limit"))
    }

    /**
     * A cloud-only notebook has pages and no bodies, so exporting it would write a bundle of empty
     * documents that looks like a successful backup and is not one.
     */
    @Test
    fun exportRefusesANotebookWhoseContentsAreInTheCloud() = runBlocking {
        val notebookId = repository.createNotebook("Elsewhere")
        val sectionId = repository.createSection(notebookId, "Section")
        repository.createPage(sectionId, "Page")
        db.notebookDao().setClosed(notebookId, now, now)
        db.notebookDao().setCloudOnly(notebookId, now, now)

        val failure = runCatching {
            transfers.exportNotebook(notebookId, ByteArrayOutputStream())
        }.exceptionOrNull()

        assertTrue(failure is NotebookTransferException)
        assertTrue(
            "the message has to say what to do about it",
            failure!!.message!!.contains("Bring it back"),
        )
    }

    private suspend fun makeAttachment(): AttachmentEntity {
        val bytes = ByteArrayOutputStream().use { output ->
            val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(0xFF336699.toInt())
                check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, output))
            } finally {
                bitmap.recycle()
            }
            output.toByteArray()
        }
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
        attachmentFile = attachmentStore.fileFor(id).also { it.writeBytes(bytes) }
        return AttachmentEntity(
            id = id,
            mimeType = "image/webp",
            pixelWidth = 2,
            pixelHeight = 2,
            byteCount = bytes.size.toLong(),
            refCount = 1,
            createdAt = now,
        ).also { db.attachmentDao().insert(it) }
    }

    private fun rewriteEntry(
        archive: ByteArray,
        target: String,
        transform: (ByteArray) -> ByteArray,
    ): ByteArray = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { destination ->
            ZipInputStream(ByteArrayInputStream(archive)).use { source ->
                while (true) {
                    val entry = source.nextEntry ?: break
                    val bytes = source.readBytes()
                    destination.putNextEntry(ZipEntry(entry.name))
                    destination.write(if (entry.name == target) transform(bytes) else bytes)
                    destination.closeEntry()
                    source.closeEntry()
                }
            }
        }
    }.toByteArray()

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
}
