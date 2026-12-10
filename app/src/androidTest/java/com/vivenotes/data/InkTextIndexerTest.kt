package com.vivenotes.data

import android.graphics.Bitmap
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vivenotes.ai.FormulaRecognitionResult
import com.vivenotes.ai.ImageTextResult
import com.vivenotes.ai.InkCellBounds
import com.vivenotes.ai.InkPageLayout
import com.vivenotes.ai.InkRecognitionEngine
import com.vivenotes.ai.InkTextRegionsCodec
import com.vivenotes.ai.TextRecognitionResult
import com.vivenotes.ai.inkPageLayout
import com.vivenotes.data.db.InkTextStatus
import com.vivenotes.data.db.NotesDatabase
import com.vivenotes.ink.InkBounds
import com.vivenotes.ink.InkCodec
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Storage, invalidation and race guarantees around the derived handwriting cache. */
@RunWith(AndroidJUnit4::class)
class InkTextIndexerTest {

    private lateinit var db: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var file: File
    private lateinit var pageId: String
    private lateinit var sectionId: String

    private class TextEngine(
        private val read: suspend (Int) -> TextRecognitionResult = {
            TextRecognitionResult("handwritten words", 0.95f)
        },
    ) : InkRecognitionEngine {
        val calls = AtomicInteger()

        override suspend fun recognizeText(image: Bitmap): TextRecognitionResult =
            read(calls.incrementAndGet())

        override suspend fun recognizeFormula(image: Bitmap) = FormulaRecognitionResult("")

        override suspend fun recognizeImageText(image: Bitmap) = ImageTextResult.Empty
    }

    /**
     * Holds each call open until a second one is in flight beside it, and records the most seen at
     * once. Run one at a time, every call waits out [OVERLAP_WAIT_MS] alone and the peak stays 1.
     */
    private class OverlapEngine(override val parallelism: Int) : InkRecognitionEngine {
        private val active = AtomicInteger()
        private val overlapped = CompletableDeferred<Unit>()
        val peak = AtomicInteger()

        override suspend fun recognizeText(image: Bitmap): TextRecognitionResult {
            val now = active.incrementAndGet()
            peak.accumulateAndGet(now) { seen, current -> maxOf(seen, current) }
            if (now >= 2) overlapped.complete(Unit)
            withTimeoutOrNull(OVERLAP_WAIT_MS) { overlapped.await() }
            active.decrementAndGet()
            return TextRecognitionResult("handwritten words", 0.95f)
        }

        override suspend fun recognizeFormula(image: Bitmap) = FormulaRecognitionResult("")

        override suspend fun recognizeImageText(image: Bitmap) = ImageTextResult.Empty
    }

    @Before
    fun setUp() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            file = File(context.cacheDir, "ink-text-indexer.db")
            listOf("", "-wal", "-shm").forEach { File(file.path + it).delete() }
            db = Room.databaseBuilder(context, NotesDatabase::class.java, file.absolutePath).build()
            repository = NotesRepository(db)
            val notebookId = repository.createNotebook("Notebook")
            sectionId = repository.createSection(notebookId, "Section")
            pageId = repository.createPage(sectionId, "Page")
            repository.addStroke(stroke("first", 10f, 20f))
        }
    }

    @After
    fun tearDown() {
        db.close()
        listOf("", "-wal", "-shm").forEach { File(file.path + it).delete() }
    }

    @Test
    fun aCachedPageIsNotReadAgainUntilItsInkChanges() = runBlocking {
        val engine = TextEngine()
        val indexer = InkTextIndexer(repository, engine)
        val request = InkTextPageRequest(pageId, inkPageLayout(emptyList()))
        val loaded = InkPageLoader(repository).load(pageId).strokes
        assertEquals(1, loaded.size)
        assertTrue(loaded.single().pageBounds != null)

        indexer.request(listOf(request))
        indexer.awaitIdle()
        val callsAfterFirstPass = engine.calls.get()
        indexer.request(listOf(request))
        indexer.awaitIdle()

        assertEquals(1, callsAfterFirstPass)
        assertEquals(callsAfterFirstPass, engine.calls.get())
        val first = repository.inkTextFor(listOf(pageId)).getValue(pageId)
        assertEquals(InkTextStatus.Read, first.status)
        assertEquals("handwritten words", InkTextRegionsCodec.decode(first.regionsJson).single().text)

        repository.addStroke(stroke("second", 50f, 20f))
        assertFalse(repository.inkTextFor(listOf(pageId)).containsKey(pageId))
        indexer.request(listOf(request))
        indexer.awaitIdle()

        assertTrue(engine.calls.get() > callsAfterFirstPass)
        assertTrue(repository.inkTextFor(listOf(pageId)).containsKey(pageId))
    }

    @Test
    fun recognitionFinishingAfterAnEditCannotRestoreTheStaleReading() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val engine = TextEngine { call ->
            if (call == 1) {
                entered.complete(Unit)
                release.await()
                TextRecognitionResult("stale", 0.95f)
            } else {
                TextRecognitionResult("fresh", 0.95f)
            }
        }
        val indexer = InkTextIndexer(repository, engine)
        val request = InkTextPageRequest(pageId, inkPageLayout(emptyList()))

        indexer.request(listOf(request))
        withTimeout(AWAIT_TIMEOUT_MS) { entered.await() }
        repository.addStroke(stroke("arrived-during-recognition", 90f, 20f))
        release.complete(Unit)
        indexer.awaitIdle()

        assertTrue(repository.inkTextFor(listOf(pageId)).isEmpty())

        indexer.request(listOf(request))
        indexer.awaitIdle()
        val reading = repository.inkTextFor(listOf(pageId)).getValue(pageId)
        val texts = InkTextRegionsCodec.decode(reading.regionsJson).map { it.text }
        // The edit splits the page into two regions, read side by side, so call order is a race.
        assertEquals(setOf("fresh"), texts.toSet())
    }

    @Test
    fun disablingHandwritingSearchLeavesAnUnreadPageUntouched() = runBlocking {
        val engine = TextEngine()
        val indexer = InkTextIndexer(repository, engine)

        indexer.setEnabled(false)
        indexer.request(listOf(InkTextPageRequest(pageId, inkPageLayout(emptyList()))))
        indexer.awaitIdle()

        assertEquals(0, engine.calls.get())
        assertTrue(repository.inkTextFor(listOf(pageId)).isEmpty())
    }

    @Test
    fun spellingUsesTheSharedReadingWithSearchOffAndPreservesInk() = runBlocking {
        val word = "recieve"
        val engine = TextEngine {
            TextRecognitionResult(word, .99f, (0..word.length).map { it.toFloat() / word.length },
                List(word.length) { .99f })
        }
        val indexer = InkTextIndexer(repository, engine)
        indexer.setEnabled(false)
        val request = InkTextPageRequest(pageId, inkPageLayout(emptyList()))
        val target = indexer.readForEditor(request, emptyList()).single().words.single()
        assertFalse(indexer.progress.value.enabled)
        assertTrue(repository.lastInkReading(pageId) == null)
        assertEquals(word, target.text)
        assertEquals(listOf("first"), target.strokeIds)
        assertEquals(listOf("first"), repository.inkFor(pageId).map { it.id })
    }

    @Test
    fun anEditedPhraseReadsOnlyNewInkAndKeepsCorrectAndFlaggedWords() = runBlocking {
        repository.addStroke(stroke("pencil", 54f, 20f))
        val layout = InkPageLayout("cell", listOf(InkCellBounds("cell", InkBounds(0f, 0f, 300f, 100f))))
        val request = InkTextPageRequest(pageId, layout)
        fun reading(text: String) = TextRecognitionResult(text, .99f,
            (0..text.length).map { it.toFloat() / text.length }, List(text.length) { .99f })
        val first = InkTextIndexer(repository, TextEngine { reading("recieve pencil") })
        first.request(listOf(request))
        first.awaitIdle()
        suspend fun words() = InkTextRegionsCodec.decode(
            repository.inkTextFor(listOf(pageId)).getValue(pageId).regionsJson,
        ).single()
        val original = words().words
        assertEquals(listOf("recieve", "pencil"), original.map { it.text })

        repository.addStroke(stroke("append", 100f, 20f))
        assertTrue(repository.inkTextFor(listOf(pageId)).isEmpty())
        // A fresh indexer must reuse the two stored word readings with no process-local state.
        val engine = TextEngine { reading("today") }
        val reopened = InkTextIndexer(repository, engine)
        reopened.request(listOf(request))
        reopened.awaitIdle()
        assertEquals(1, engine.calls.get())
        assertEquals("recieve pencil today", words().text)
        assertEquals(original, words().words.take(2))

        // A pen stroke added inside the first word retires only that word's result.
        repository.addStroke(stroke("cross", 10f, 21f))
        reopened.request(listOf(request))
        reopened.awaitIdle()
        assertEquals(2, engine.calls.get())
        assertEquals("today pencil today", words().text)
        assertEquals(original.last(), words().words[1])
        reopened.clear()
        assertTrue(repository.lastInkReading(pageId) == null)
    }

    @Test
    fun writingBelowAnUnreadableMarkReusesItsEmptyReading() = runBlocking {
        val engine = TextEngine { call -> TextRecognitionResult(if (call == 1) "" else "fresh", .99f) }
        val indexer = InkTextIndexer(repository, engine)
        val request = InkTextPageRequest(pageId, inkPageLayout(emptyList()))
        indexer.request(listOf(request))
        indexer.awaitIdle()
        assertEquals(InkTextStatus.Empty, repository.inkTextFor(listOf(pageId)).getValue(pageId).status)

        repository.addStroke(stroke("below", 10f, 220f))
        indexer.request(listOf(request))
        indexer.awaitIdle()
        val stored = repository.inkTextFor(listOf(pageId)).getValue(pageId)
        assertEquals(2, engine.calls.get())
        assertEquals(1, stored.regionCount)
        val fresh = InkTextRegionsCodec.decode(stored.regionsJson).single { it.hasReading }
        assertEquals("fresh", fresh.text)
        assertEquals(listOf("below"), fresh.strokeIds)
    }

    @Test
    fun aPagesRegionsAreReadSideBySide() = runBlocking {
        // Two ink-only cells, one stroke in each: two regions on one page.
        repository.addStroke(stroke("in-second-cell", 210f, 20f))
        val layout = InkPageLayout(
            hash = "two-cells",
            cells = listOf(
                InkCellBounds("left", InkBounds(0f, 0f, 100f, 100f)),
                InkCellBounds("right", InkBounds(200f, 0f, 300f, 100f)),
            ),
        )
        val engine = OverlapEngine(parallelism = 2)
        val indexer = InkTextIndexer(repository, engine)

        indexer.request(listOf(InkTextPageRequest(pageId, layout)))
        indexer.awaitIdle()

        assertTrue("regions were read one at a time", engine.peak.get() >= 2)
        val regions = InkTextRegionsCodec.decode(
            repository.inkTextFor(listOf(pageId)).getValue(pageId).regionsJson,
        )
        // Reading order survives finishing in any order.
        assertEquals(listOf("cell-left", "cell-right"), regions.map { it.id })
    }

    @Test
    fun severalPagesAreReadAtOnce() = runBlocking {
        val secondPage = repository.createPage(sectionId, "Second")
        repository.addStroke(stroke("on-second-page", 10f, 20f, secondPage))
        val engine = OverlapEngine(parallelism = 1)
        val indexer = InkTextIndexer(repository, engine)
        val layout = inkPageLayout(emptyList())

        indexer.request(listOf(InkTextPageRequest(pageId, layout), InkTextPageRequest(secondPage, layout)))
        indexer.awaitIdle()

        assertTrue("pages were read one at a time", engine.peak.get() >= 2)
        assertEquals(setOf(pageId, secondPage), repository.inkTextFor(listOf(pageId, secondPage)).keys)
        assertEquals(0, indexer.progress.value.pending)
        assertEquals(2, indexer.progress.value.done)
    }

    private fun stroke(id: String, x: Float, y: Float, page: String = pageId) = InkCodec.encode(
        stroke = Stroke(
            brush = InkCodec.brushFor(PEN),
            inputs = MutableStrokeInputBatch().apply {
                add(InputToolType.UNKNOWN, x, y, 0L)
                add(InputToolType.UNKNOWN, x + 12f, y + 8f, 8L)
                add(InputToolType.UNKNOWN, x + 24f, y, 16L)
            }.toImmutable(),
        ),
        pageId = page,
        seq = 0,
        pen = PEN,
        now = 1L,
    ).copy(id = id)

    private suspend fun InkTextIndexer.awaitIdle() =
        withTimeout(AWAIT_TIMEOUT_MS) { awaitPass() }

    private companion object {
        val PEN = PenPreset(colorArgb = 0xFF111111.toInt(), colorFollowsTheme = false)
        const val AWAIT_TIMEOUT_MS = 30_000L
        const val OVERLAP_WAIT_MS = 2_000L
    }
}
