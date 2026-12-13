package com.vivenotes.ink

import android.graphics.BlendMode
import android.graphics.Color
import android.graphics.Paint
import androidx.ink.brush.Brush
import androidx.ink.brush.SelfOverlap

/**
 * How highlighter ink is put down: under every other stroke, one layer per colour.
 *
 * Drawn stroke by stroke in creation order, as pen ink is, two highlighter strokes darkened where
 * they crossed, and a highlighter tinted any pen ink written before it. `SelfOverlap.DISCARD` only
 * keeps one stroke flat where it crosses *itself*. Here each colour's strokes are drawn opaque into
 * one layer and the colour's alpha is applied once, when the layer is put down, so crossings stay a
 * single flat band. The layers go down before the rest of the ink, so pen ink keeps its own colour
 * whichever came first.
 *
 * A layer is put down with darken rather than plain alpha, so whatever already lies under the ink —
 * text, pictures, ruling — keeps its dark marks instead of being tinted. Darken on a dark canvas
 * would keep the canvas and hide the highlight, so there it is lighten.
 *
 * The wet stroke takes no part: it is front-buffered into a surface of its own, which the system
 * composites above the window with plain alpha. A highlighter settles under the ink when it is
 * finished.
 */
internal object HighlighterLayers {

    /** The paint a colour's layer is put down with — [into] is reset and returned. */
    fun layerPaint(colorArgb: Int, darkCanvas: Boolean, into: Paint = Paint()): Paint = into.apply {
        reset()
        alpha = Color.alpha(colorArgb)
        blendMode = if (darkCanvas) BlendMode.LIGHTEN else BlendMode.DARKEN
    }

    /** What a stroke is drawn with inside its layer: its colour, the alpha left to the layer. */
    fun opaque(colorArgb: Int): Int = colorArgb or OPAQUE

    private const val OPAQUE = 0xFF000000.toInt()
}

/** Whether this stroke is highlighter ink, and so goes down in [HighlighterLayers]. */
internal val PageStroke.isHighlighter: Boolean
    get() = brushFamily == InkCodec.FAMILY_HIGHLIGHTER

/**
 * The same question for a stroke that is not on the page yet, such as the straight-line band,
 * which has no family id to read. The highlighter is the only family built with
 * `SelfOverlap.DISCARD` (see [InkCodec]), so that is what identifies it.
 */
internal val Brush.laysHighlighterInk: Boolean
    get() = family.coats.any { coat ->
        coat.paintPreferences.all { it.selfOverlap == SelfOverlap.DISCARD }
    }
