package com.vivenotes.ui

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vivenotes.data.AttachmentStore
import com.vivenotes.data.EditorDefaultsStore
import com.vivenotes.data.LastPage
import com.vivenotes.data.LastPageStore
import com.vivenotes.data.NotesRepository
import com.vivenotes.data.PenSettingsStore
import com.vivenotes.data.ViewSettingsStore
import com.vivenotes.data.db.NotesDatabase
import com.vivenotes.model.Block
import com.vivenotes.model.BlockType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Launching on the page the last run settled on, and the view model's side of settling: which page
 * it reports, and that opening a page is not mistaken for editing it. What counts as settling is
 * `LastPageTrackerTest`'s.
 *
 * The store is a fake in memory: the real one is a file belonging to the installed app, and these
 * tests must not change the page the user's own build opens on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class LastPageViewModelTest {

    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val store = MemoryLastPageStore()
    private val delay = LastPageTracker.DELAY_MILLIS

    private lateinit var context: Context
    private lateinit var db: NotesDatabase
    private lateinit var repository: NotesRepository

    private lateinit var chapter1: String
    private lateinit var chapter2: String
    private lateinit var limits: String
    private lateinit var series: String
    private lateinit var integrals: String

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        repository = NotesRepository(db)
        runBlocking {
            val calculus = repository.createNotebook("Calculus")
            chapter1 = repository.createSection(calculus, "Chapter 1")
            chapter2 = repository.createSection(calculus, "Chapter 2")
            limits = repository.createPage(chapter1, "Limits")
            series = repository.createPage(chapter1, "Series")
            integrals = repository.createPage(chapter2, "Integrals")
        }
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun launchOpensTheRememberedPageInsteadOfTheFirst() = runTest(dispatcher) {
        store.page = LastPage(chapter1, series)

        val vm = viewModel()

        assertEquals(chapter1, vm.uiState.value.selectedSectionId)
        assertEquals(series, vm.uiState.value.selectedPageId)
        // Already the remembered one: staying on it rewrites nothing.
        advanceTimeBy(delay * 2)
        runCurrent()
        assertTrue("the page the launch reopened was written again: ${store.saved}", store.saved.isEmpty())
    }

    @Test
    fun launchOpensARememberedPageInAnotherNotebook() = runTest(dispatcher) {
        val physics = repository.createNotebook("Physics")
        val waves = repository.createSection(physics, "Waves")
        repository.createPage(waves, "Sound")
        val light = repository.createPage(waves, "Light")
        store.page = LastPage(waves, light)

        val vm = viewModel()

        assertEquals(waves, vm.uiState.value.selectedSectionId)
        assertEquals(light, vm.uiState.value.selectedPageId)
    }

    /** Deleted since, here or on another device: its section is still where the user was. */
    @Test
    fun aRememberedPageNoLongerThereOpensItsSectionsFirstPage() = runTest(dispatcher) {
        store.page = LastPage(chapter2, "deleted-page")

        val vm = viewModel()

        assertEquals(chapter2, vm.uiState.value.selectedSectionId)
        assertEquals(integrals, vm.uiState.value.selectedPageId)
    }

    /** Its notebook closed: where a launch with nothing remembered lands. */
    @Test
    fun aRememberedPageInAClosedNotebookOpensTheFirstPage() = runTest(dispatcher) {
        val physics = repository.createNotebook("Physics")
        val waves = repository.createSection(physics, "Waves")
        val sound = repository.createPage(waves, "Sound")
        repository.closeNotebook(physics)
        store.page = LastPage(waves, sound)

        val vm = viewModel()

        assertEquals(chapter1, vm.uiState.value.selectedSectionId)
        assertEquals(limits, vm.uiState.value.selectedPageId)
    }

    @Test
    fun aPageKeptOpenIsWrittenButOnesClickedPastAreNot() = runTest(dispatcher) {
        val vm = viewModel()
        assertEquals(limits, vm.uiState.value.selectedPageId)

        vm.openPage(series)
        runCurrent()
        advanceTimeBy(delay / 2)
        runCurrent()
        vm.selectSection(chapter2)
        runCurrent()
        assertEquals(integrals, vm.uiState.value.selectedPageId)

        advanceTimeBy(delay - 1)
        runCurrent()
        assertTrue("pages clicked past, or loading one, were written: ${store.saved}", store.saved.isEmpty())

        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf(LastPage(chapter2, integrals)), store.saved)
    }

    @Test
    fun typingOnThePageWritesItAtOnce() = runTest(dispatcher) {
        val vm = viewModel()
        vm.selectSection(chapter2)
        runCurrent()
        val box = vm.uiState.value.outlines.first().id

        vm.onBlocksChanged(box, listOf(Block.of("x", BlockType.Paragraph)))
        runCurrent()

        assertEquals(listOf(LastPage(chapter2, integrals)), store.saved)
    }

    @Test
    fun renamingThePageWritesItAtOnce() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openPage(series)
        runCurrent()

        vm.setTitle("Power series")
        runCurrent()

        assertEquals(listOf(LastPage(chapter1, series)), store.saved)
    }

    /** Started and settled, but not past the first page's timer: the launch is all that has run. */
    private fun TestScope.viewModel(): NotesViewModel =
        NotesViewModel(
            repository,
            AttachmentStore(context, db),
            EditorDefaultsStore(context),
            ViewSettingsStore(context),
            PenSettingsStore(context),
            inkDispatcher = dispatcher,
            lastPageStore = store,
        ).also { runCurrent() }

    private class MemoryLastPageStore : LastPageStore {
        var page: LastPage? = null
        val saved = mutableListOf<LastPage>()

        override suspend fun load(): LastPage? = page

        override suspend fun save(page: LastPage) {
            saved += page
            this.page = page
        }
    }
}
