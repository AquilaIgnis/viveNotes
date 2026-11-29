package com.vivenotes.ui.editor

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo

/** Lets the authoring callback invalidate the actual canvas without waiting for recomposition. */
internal class InkDrawInvalidator {
    internal var node: InkCanvasNode? = null

    fun invalidate() {
        node?.invalidateDraw()
    }
}

internal fun Modifier.inkCanvas(
    invalidator: InkDrawInvalidator,
    onDraw: DrawScope.() -> Unit,
): Modifier = this then InkCanvasElement(invalidator, onDraw)

private data class InkCanvasElement(
    val invalidator: InkDrawInvalidator,
    val onDraw: DrawScope.() -> Unit,
) : ModifierNodeElement<InkCanvasNode>() {
    override fun create() = InkCanvasNode(invalidator, onDraw)

    override fun update(node: InkCanvasNode) {
        node.update(invalidator, onDraw)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "inkCanvas"
    }
}

internal class InkCanvasNode(
    private var invalidator: InkDrawInvalidator,
    private var onDraw: DrawScope.() -> Unit,
) : Modifier.Node(), DrawModifierNode {
    override fun onAttach() {
        invalidator.node = this
    }

    override fun onDetach() {
        if (invalidator.node === this) invalidator.node = null
    }

    fun update(invalidator: InkDrawInvalidator, onDraw: DrawScope.() -> Unit) {
        if (this.invalidator !== invalidator) {
            if (this.invalidator.node === this) this.invalidator.node = null
            this.invalidator = invalidator
            if (isAttached) invalidator.node = this
        }
        this.onDraw = onDraw
    }

    override fun ContentDrawScope.draw() {
        onDraw(this)
        drawContent()
    }
}
