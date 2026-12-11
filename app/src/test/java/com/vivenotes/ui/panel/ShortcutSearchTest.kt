package com.vivenotes.ui.panel

import com.vivenotes.R
import com.vivenotes.keyboard.KeyBindings
import com.vivenotes.keyboard.KeyChord
import com.vivenotes.keyboard.ShortcutAction
import com.vivenotes.keyboard.ShortcutGroup
import com.vivenotes.keyboard.ShortcutKey
import com.vivenotes.model.search.MatchSpan
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** The Hardware pane's shortcut search: what it finds and in which order, in English. */
class ShortcutSearchTest {

    private fun search(query: String, bindings: KeyBindings = KeyBindings.Default): List<ShortcutHit>? =
        searchShortcuts(query, bindings, ::english)

    private fun found(query: String, bindings: KeyBindings = KeyBindings.Default): List<ShortcutAction> =
        search(query, bindings)!!.map { it.action }

    @Test
    fun aBlankQueryListsTheGroups() {
        assertNull(search(""))
        assertNull(search("   "))
    }

    /** Part of a name finds it, the closest name first: Eraser before Pen / eraser. */
    @Test
    fun aNameIsFoundFromAnyPartOfIt() {
        assertEquals(listOf(ShortcutAction.Eraser, ShortcutAction.PenOrEraser), found("eras"))
        assertEquals(listOf(ShortcutAction.ZoomIn, ShortcutAction.ZoomOut), found("zoom"))
        assertEquals(listOf(MatchSpan(0, 4)), search("eras")!![0].nameSpans)
        assertEquals(listOf(MatchSpan(6, 10)), search("eras")!![1].nameSpans)
    }

    /** The pens named so come first, each by its number, then the names that only hold a pen. */
    @Test
    fun theShorterOfEqualNamesComesFirst() {
        assertEquals(
            listOf(ShortcutAction.Pen1, ShortcutAction.Pen2, ShortcutAction.Pen3,
                ShortcutAction.PenOrEraser, ShortcutAction.NextPen),
            found("pen"),
        )
        assertEquals(ShortcutAction.Pen2, found("pen 2").first())
    }

    /** The notebook search's typo tolerance and in-word letters. */
    @Test
    fun aMistypedOrShortenedNameIsStillFound() {
        assertEquals(ShortcutAction.Highlighter, found("hilighter").first())
        assertEquals(ShortcutAction.Highlighter, found("hghltr").first())
        assertEquals(ShortcutAction.PastePlainText, found("plain txt").first())
        assertTrue(search("qqqq")!!.isEmpty())
    }

    /** A key typed alone, or a chord however it is joined, finds the shortcut on exactly it first. */
    @Test
    fun keysFindTheirShortcutFirst() {
        assertEquals(ShortcutAction.Eraser, found("e").first())
        assertEquals(ShortcutAction.Eraser, found("E").first())
        assertEquals(ShortcutAction.Pen1, found("1").first())
        listOf("ctrl+z", "ctrl z", "Ctrl-Z", "CTRL+Z").forEach { assertEquals(it, ShortcutAction.Undo, found(it).first()) }
        assertEquals(ShortcutAction.PastePlainText, found("ctrl+shift+v").first())
        assertEquals(ShortcutAction.ZoomIn, found("ctrl+=").first())
        // Printed "Ctrl+−" with the minus sign; typed with the hyphen key.
        assertEquals(ShortcutAction.ZoomOut, found("ctrl+-").first())
        assertEquals(ShortcutAction.ZoomOut, found("ctrl -").first())
        assertEquals(ShortcutAction.SelectTool, found("esc").first())
        assertEquals(ShortcutAction.Outdent, found("shift+tab").first())
        // Half typed, a chord still finds what starts with it.
        assertTrue(ShortcutAction.Undo in found("ctrl+"))
    }

    /** Only the keys shown: Redo's unlisted Ctrl+Shift+Z would list a row showing Ctrl+R. */
    @Test
    fun anUnlistedAlternateIsNotFound() {
        assertFalse(ShortcutAction.Redo in found("ctrl+shift+z"))
        assertEquals(ShortcutAction.Redo, found("ctrl+r").first())
    }

    /** A group's name lists its shortcuts: "draw" the Draw tab's tools, in the pane's order. */
    @Test
    fun aGroupsNameListsItsShortcuts() {
        assertEquals(ShortcutAction.entries.filter { it.isDrawTool }, found("draw"))
        assertEquals(ShortcutAction.groups.single { it.first == ShortcutGroup.Paragraph }.second, found("paragraph"))
    }

    /** The keys in force: a changed key is found by its new keys, a disabled one by "Disabled". */
    @Test
    fun theSearchFollowsTheBindings() {
        val changed = KeyBindings.Default.rebind(ShortcutAction.Eraser, KeyChord(ShortcutKey.Q))
            .rebind(ShortcutAction.Highlighter, KeyChord(ShortcutKey.E))
            .rebind(ShortcutAction.Bold, null)
        assertEquals(ShortcutAction.Eraser, found("q", changed).first())
        assertEquals(ShortcutAction.Highlighter, found("e", changed).first())
        assertEquals(listOf(ShortcutAction.Bold), found("disabled", changed))
        assertTrue(search("disabled")!!.isEmpty())
    }

    private companion object {
        /** The app's English strings by resource id, read from the module's own `values/strings.xml`. */
        val English: Map<Int, String> by lazy {
            val ids = R.string::class.java.fields.associate { it.name to it.getInt(null) }
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(File("src/main/res/values/strings.xml"))
            val strings = document.getElementsByTagName("string")
            (0 until strings.length).map { strings.item(it) as Element }
                .mapNotNull { element -> ids[element.getAttribute("name")]?.let { it to element.textContent } }
                .toMap()
        }

        fun english(id: Int): String = English.getValue(id)
    }
}
