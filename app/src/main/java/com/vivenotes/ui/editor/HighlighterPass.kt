package com.vivenotes.ui.editor

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import com.vivenotes.ink.HighlighterLayers

/**
 * One frame's highlighter ink on the dry canvas: the visible highlighter strokes grouped by colour,
 * each group drawn into a layer that covers only what it touches. See [HighlighterLayers].
 *
 * Colours stack in the order they first appear in the stroke list, so the layers come out the same
 * way on every frame.
 */
internal class HighlighterPass {

    private class Layer {
        val bounds = RectF()
        val strokes = ArrayList<Stroke>()
        val toView = ArrayList<Matrix>()
    }

    private val layers = LinkedHashMap<Int, Layer>()

    /**
     * Queues [stroke], already opaque, for the layer of [colorArgb]. [toView] is copied, so the
     * caller may go on reusing its matrix. [viewBounds] is where the stroke lands in the view.
     */
    fun add(colorArgb: Int, stroke: Stroke, toView: Matrix, viewBounds: RectF) {
        val layer = layers.getOrPut(colorArgb, ::Layer)
        if (layer.strokes.isEmpty()) layer.bounds.set(viewBounds) else layer.bounds.union(viewBounds)
        layer.strokes += stroke
        layer.toView += Matrix(toView)
    }

    /** Puts every queued layer down on [canvas], whose own transform must be the view's. */
    fun draw(canvas: Canvas, renderer: CanvasStrokeRenderer, darkCanvas: Boolean) {
        layers.forEach { (colorArgb, layer) ->
            // Slack for the antialiased edge, which a mesh's bounding box does not include.
            layer.bounds.inset(-EDGE_SLACK_PX, -EDGE_SLACK_PX)
            val checkpoint = canvas.saveLayer(
                layer.bounds,
                HighlighterLayers.layerPaint(colorArgb, darkCanvas),
            )
            layer.strokes.forEachIndexed { index, stroke ->
                val toView = layer.toView[index]
                val inner = canvas.save()
                canvas.concat(toView)
                renderer.draw(canvas, stroke, toView)
                canvas.restoreToCount(inner)
            }
            canvas.restoreToCount(checkpoint)
        }
    }

    private companion object {
        const val EDGE_SLACK_PX = 2f
    }
}
