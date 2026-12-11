package com.vivenotes.ui

import com.vivenotes.data.DrawTool
import com.vivenotes.keyboard.ShortcutAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a Draw tool's keyboard shortcut picks up, given what is in hand. */
class DrawShortcutTest {

    private val everyTool = listOf(
        DrawTool.Pen(0), DrawTool.Pen(1), DrawTool.Pen(2), DrawTool.Highlighter, DrawTool.Laser,
        DrawTool.Eraser, DrawTool.Shape, DrawTool.Table, DrawTool.Equation, DrawTool.Lasso,
        DrawTool.InsertSpace, DrawTool.Text, DrawTool.None,
    )

    /** Pen / eraser is the barrel button's toggle: the eraser from a pen, the last pen from anything else. */
    @Test
    fun penOrEraserTogglesBackToTheLastPen() {
        assertEquals(DrawTool.Eraser, ShortcutAction.PenOrEraser.drawToolFrom(DrawTool.Pen(1), lastPen = 1))
        assertEquals(DrawTool.Pen(1), ShortcutAction.PenOrEraser.drawToolFrom(DrawTool.Eraser, lastPen = 1))
        assertEquals(DrawTool.Pen(2), ShortcutAction.PenOrEraser.drawToolFrom(DrawTool.Lasso, lastPen = 2))
        assertEquals(DrawTool.Pen(0), ShortcutAction.PenOrEraser.drawToolFrom(DrawTool.None, lastPen = 0))
    }

    /** Next pen walks the three pens and wraps; from anything that is not a pen it picks up Pen 1. */
    @Test
    fun nextPenWalksThePensAndWraps() {
        assertEquals(DrawTool.Pen(1), ShortcutAction.NextPen.drawToolFrom(DrawTool.Pen(0), lastPen = 0))
        assertEquals(DrawTool.Pen(2), ShortcutAction.NextPen.drawToolFrom(DrawTool.Pen(1), lastPen = 1))
        assertEquals(DrawTool.Pen(0), ShortcutAction.NextPen.drawToolFrom(DrawTool.Pen(2), lastPen = 2))
        assertEquals(DrawTool.Pen(0), ShortcutAction.NextPen.drawToolFrom(DrawTool.Highlighter, lastPen = 2))
    }

    /** Every other key picks up its tool whatever is in hand, and keeps it when pressed again. */
    @Test
    fun eachToolKeyPicksUpItsTool() {
        val expected = mapOf(
            ShortcutAction.Pen1 to DrawTool.Pen(0),
            ShortcutAction.Pen2 to DrawTool.Pen(1),
            ShortcutAction.Pen3 to DrawTool.Pen(2),
            ShortcutAction.Highlighter to DrawTool.Highlighter,
            ShortcutAction.LaserPointer to DrawTool.Laser,
            ShortcutAction.Eraser to DrawTool.Eraser,
            ShortcutAction.Lasso to DrawTool.Lasso,
            ShortcutAction.InsertSpace to DrawTool.InsertSpace,
            ShortcutAction.Shape to DrawTool.Shape,
            ShortcutAction.Table to DrawTool.Table,
        )
        for ((action, tool) in expected) {
            for (current in everyTool) assertEquals("$action from $current", tool, action.drawToolFrom(current, 0))
        }
    }

    /** The Ruler is laid down rather than held, and nothing outside the Draw group is a tool. */
    @Test
    fun theRulerAndOtherCommandsPickUpNothing() {
        assertNull(ShortcutAction.Ruler.drawToolFrom(DrawTool.Pen(0), 0))
        for (action in ShortcutAction.entries.filterNot { it.isDrawTool }) {
            assertNull(action.name, action.drawToolFrom(DrawTool.Pen(0), 0))
        }
    }
}
