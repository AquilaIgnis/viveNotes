package com.vivenotes.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vivenotes.data.db.PageEntity
import com.vivenotes.ui.theme.ViveNotesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The page list keeping the open page in view when something other than a tap opened it. */
class PageListScrollTest {

    @get:Rule
    val compose = createComposeRule()

    private val pages = (0 until 60).map { index ->
        PageEntity(
            id = "p$index",
            sectionId = "sec",
            title = "Page $index",
            sortIndex = index,
            createdAt = 0,
            updatedAt = index.toLong(),
        )
    }

    /**
     * The page a launch reopens can sit far down a long section: the list scrolls to it. A row
     * tapped is already in view, so tapping one leaves the list where it is.
     */
    @Test
    fun aPageOpenedBelowTheVisibleRowsIsScrolledIntoViewButATappedOneIsNot() {
        var selected by mutableStateOf("p0")
        compose.setContent {
            ViveNotesTheme {
                Box(Modifier.width(260.dp).height(600.dp)) {
                    PageListPane(
                        pages = pages,
                        selectedPageId = selected,
                        onSelectPage = { selected = it },
                        onAddPage = {},
                        onDeletePage = {},
                    )
                }
            }
        }
        compose.onNodeWithTag(PageListTags.row("p0")).assertIsDisplayed()
        compose.onNodeWithTag(PageListTags.row("p50")).assertDoesNotExist()

        selected = "p50"
        compose.waitForIdle()
        compose.onNodeWithTag(PageListTags.row("p50")).assertIsDisplayed()

        val before = rowTop("p50")
        compose.onNodeWithTag(PageListTags.row("p51")).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals("p51", selected)
        assertEquals("tapping a row in view scrolled the list", before, rowTop("p50"))
    }

    private fun rowTop(pageId: String): Dp =
        compose.onNodeWithTag(PageListTags.row(pageId)).getUnclippedBoundsInRoot().top
}
