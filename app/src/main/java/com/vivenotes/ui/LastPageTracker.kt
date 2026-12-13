package com.vivenotes.ui

import com.vivenotes.data.LastPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Decides which page is the one to reopen next launch: one kept open for [delayMillis] or edited,
 * whichever comes first. Clicking through pages to find one reports nothing, so nothing is written
 * for it.
 *
 * Fed by [NotesViewModel]: [opened] on every change of open page, [edited] on every change the user
 * makes to one. Main-thread only, like the view model.
 */
internal class LastPageTracker(
    private val scope: CoroutineScope,
    /** The page this launch reopened. Staying on it reports nothing: it is already remembered. */
    remembered: LastPage?,
    private val delayMillis: Long = DELAY_MILLIS,
    private val onSettled: (LastPage) -> Unit,
) {
    /** The page last reported through [onSettled], or the one this launch was given. */
    private var settled: LastPage? = remembered

    private var open: LastPage? = null

    /** Runs out [delayMillis] after [open] opened; null once it is reported or needs no report. */
    private var timer: Job? = null

    fun opened(page: LastPage?) {
        if (page == open) return
        timer?.cancel()
        timer = null
        open = page
        if (page == null || page == settled) return
        timer = scope.launch {
            delay(delayMillis)
            timer = null
            settle(page)
        }
    }

    /** An edit to [pageId]. It reports the open page at once rather than when its timer runs out. */
    fun edited(pageId: String?) {
        val page = open?.takeIf { it.pageId == pageId } ?: return
        val pending = timer ?: return
        pending.cancel()
        timer = null
        settle(page)
    }

    private fun settle(page: LastPage) {
        if (page == settled) return
        settled = page
        onSettled(page)
    }

    companion object {
        /**
         * How long a page stays open before it is the one to reopen next launch, unless edited
         * sooner: long enough that clicking through pages to find one does not count.
         */
        const val DELAY_MILLIS = 5_000L
    }
}
