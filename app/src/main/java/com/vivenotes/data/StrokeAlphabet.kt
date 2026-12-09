package com.vivenotes.data

import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import com.vivenotes.ai.InkWord
import com.vivenotes.ink.InkPoint
import com.vivenotes.ink.PageStroke
import java.io.BufferedReader
import kotlin.math.abs

/** Single-line Hershey Sans glyphs. Each move begins a separate editable pen stroke. */
internal class StrokeAlphabet(reader: BufferedReader) {
    private data class Glyph(val advance: Float, val paths: List<List<InkPoint>>)
    private val glyphs = reader.lineSequence().associate { line ->
        val fields = line.split(' ')
        val paths = mutableListOf<MutableList<InkPoint>>()
        for (i in 2 until fields.size step 3) {
            if (fields[i] == "M") paths.add(mutableListOf())
            paths.last() += InkPoint(fields[i + 1].toFloat(), -fields[i + 2].toFloat())
        }
        fields.first().single() to Glyph(fields[1].toFloat(), paths)
    }

    fun render(text: String, box: InkWord, source: PageStroke): List<Stroke> {
        val paths = mutableListOf<List<InkPoint>>()
        var advance = 0f
        for (c in text) {
            val glyph = glyphs[c] ?: return emptyList()
            glyph.paths.mapTo(paths) { path -> path.map { InkPoint(it.x + advance, it.y) } }
            advance += glyph.advance
        }
        val points = paths.flatten()
        if (points.isEmpty()) return emptyList()
        val x = points.minOf { it.x }
        val y = points.minOf { it.y }
        val brush = source.stroke.brush
        val width = (brush.size * (abs(source.scaleX) + abs(source.scaleY)) / 2f).coerceAtLeast(brush.epsilon)
        val pen = brush.copyWithColorIntArgb(colorIntArgb = brush.colorIntArgb, size = width)
        val sx = (box.right - box.left - width) / (points.maxOf { it.x } - x)
        val sy = (box.bottom - box.top - width) / (points.maxOf { it.y } - y)
        if (sy <= 0 || sx < sy * 0.38f || !sx.isFinite() || !sy.isFinite()) return emptyList()
        return paths.map { path ->
            val inputs = MutableStrokeInputBatch()
            path.forEachIndexed { index, point ->
                inputs.add(InputToolType.UNKNOWN, box.left + width / 2 + (point.x - x) * sx,
                    box.top + width / 2 + (point.y - y) * sy, index * 8L)
            }
            Stroke(pen, inputs.toImmutable())
        }
    }
}
