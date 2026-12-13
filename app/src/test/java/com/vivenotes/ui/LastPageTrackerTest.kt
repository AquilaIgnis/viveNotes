package com.vivenotes.ui

import com.vivenotes.data.LastPage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What counts as settling on a page: staying on it or editing it. Clicking through pages must
 * report nothing, so nothing is written for it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LastPageTrackerTest {

    private val limits = LastPage("chapter-1", "limits")
    private val series = LastPage("chapter-1", "series")
    private val integrals = LastPage("chapter-2", "integrals")
    private val reported = mutableListOf<LastPage>()
    private val delay = LastPageTracker.DELAY_MILLIS

    @Test
    fun `clicking through pages reports nothing`() = runTest {
        val tracker = tracker()

        listOf(series, integrals, limits, series).forEach { page ->
            tracker.opened(page)
            advanceTimeBy(delay / 3)
            runCurrent()
        }
        tracker.opened(integrals)

        assertTrue("pages glanced at were reported: $reported", reported.isEmpty())
    }

    @Test
    fun `a page kept open is reported once`() = runTest {
        val tracker = tracker()
        tracker.opened(series)
        advanceTimeBy(delay - 1)
        runCurrent()
        assertTrue("reported before the page was kept open long enough", reported.isEmpty())

        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf(series), reported)

        advanceTimeBy(delay * 4)
        tracker.edited(series.pageId)
        runCurrent()
        assertEquals("a page already reported was reported again", 1, reported.size)
    }

    @Test
    fun `an edit reports the page at once and its timer then writes nothing`() = runTest {
        val tracker = tracker()
        tracker.opened(integrals)

        tracker.edited(integrals.pageId)
        assertEquals(listOf(integrals), reported)

        advanceTimeBy(delay * 2)
        runCurrent()
        assertEquals(1, reported.size)
    }

    /** The page was switched before the edit's signal arrived: it belongs to no open page. */
    @Test
    fun `an edit to a page no longer open reports nothing`() = runTest {
        val tracker = tracker()
        tracker.opened(series)
        tracker.opened(integrals)

        tracker.edited(series.pageId)

        assertTrue("the page left behind was reported: $reported", reported.isEmpty())
    }

    /** Between pages — a section just chosen, its list not yet arrived — there is nothing to time. */
    @Test
    fun `leaving for no page stops the timer`() = runTest {
        val tracker = tracker()
        tracker.opened(series)
        tracker.opened(null)
        tracker.edited(series.pageId)
        advanceTimeBy(delay * 2)
        runCurrent()

        assertTrue(reported.isEmpty())
    }

    /** The launch page is already the remembered one: staying on it rewrites nothing. */
    @Test
    fun `staying on the reopened page reports nothing`() = runTest {
        val tracker = tracker(remembered = series)
        tracker.opened(series)
        advanceTimeBy(delay * 2)
        tracker.edited(series.pageId)
        runCurrent()

        assertTrue("the page the launch reopened was reported again: $reported", reported.isEmpty())
    }

    /** Leaving a page settled on and coming back before the delay leaves nothing to write. */
    @Test
    fun `returning to the last reported page reports nothing new`() = runTest {
        val tracker = tracker()
        tracker.opened(series)
        advanceTimeBy(delay + 1)
        runCurrent()
        tracker.opened(limits)
        tracker.opened(series)
        advanceTimeBy(delay * 2)
        runCurrent()

        assertEquals(listOf(series), reported)
    }

    private fun TestScope.tracker(remembered: LastPage? = null) =
        LastPageTracker(backgroundScope, remembered) { reported += it }
}
