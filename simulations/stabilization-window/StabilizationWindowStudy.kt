package com.vivenotes.ink

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import androidx.ink.brush.Brush
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.geometry.MutableVec
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.storage.decode
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.ink.strokes.StrokeInputBatch
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Parameter study, not a test: how Ink's sliding-window input model behaves below the 20 ms that
 * stabilization level 1 maps to. Copied into androidTest for a run and removed again — see the
 * README beside it. Writes `files/stab-study/` in the app under test.
 */
@RunWith(AndroidJUnit4::class)
class StabilizationWindowStudy {

    /** null = passthrough. Ink takes the window in whole milliseconds, so 1 is the floor. */
    private val windows: List<Long?> = listOf(null, 1, 2, 3, 5, 8, 10, 15, 20, 40)

    private fun label(w: Long?) = if (w == null) "raw" else "$w ms"

    private fun family(w: Long?): BrushFamily = StockBrushes.marker(StockBrushes.MarkerVersion.V1)
        .copy(
            inputModel = if (w == null) {
                BrushFamily.InputModel.PASSTHROUGH_MODEL
            } else {
                BrushFamily.InputModel.SlidingWindowModel(w, 180)
            },
        )

    /** A hair-thin stroke, so its outline is the modelled centreline to within [PROBE_RADIUS]. */
    private fun probe(w: Long?, inputs: StrokeInputBatch) = Stroke(
        Brush.createWithColorIntArgb(family(w), Color.BLACK, PROBE_RADIUS * 2, 0.005f),
        inputs,
    )

    private fun outlines(stroke: Stroke): List<FloatArray> {
        val shape = stroke.shape
        val v = MutableVec()
        val result = ArrayList<FloatArray>()
        for (g in 0 until shape.getRenderGroupCount()) {
            for (o in 0 until shape.getOutlineCount(g)) {
                val n = shape.getOutlineVertexCount(g, o)
                val xy = FloatArray(n * 2 + 2)
                for (i in 0 until n) {
                    shape.populateOutlinePosition(g, o, i, v)
                    xy[2 * i] = v.x; xy[2 * i + 1] = v.y
                }
                xy[2 * n] = xy[0]; xy[2 * n + 1] = xy[1] // closed loop
                result += xy
            }
        }
        return result
    }

    private fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    private fun distTo(px: Float, py: Float, lines: List<FloatArray>): Float {
        var best = Float.MAX_VALUE
        for (xy in lines) {
            var i = 0
            while (i + 3 < xy.size) {
                val d = segDist(px, py, xy[i], xy[i + 1], xy[i + 2], xy[i + 3])
                if (d < best) best = d
                i += 2
            }
        }
        return best
    }

    private fun inputsOf(batch: StrokeInputBatch): List<StrokeInput> =
        (0 until batch.size).map { batch.get(it) }

    private fun batch(points: List<Triple<Float, Float, Long>>): StrokeInputBatch =
        MutableStrokeInputBatch().apply {
            for ((x, y, t) in points) add(InputToolType.STYLUS, x, y, t)
        }.toImmutable()

    // -- real ink ------------------------------------------------------------------------------

    private class Row(val pageId: String, val size: Float, val inputs: StrokeInputBatch,
                      val minX: Float, val minY: Float, val maxX: Float, val maxY: Float)

    private fun realStrokes(): List<Row> {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val db = SQLiteDatabase.openDatabase(
            ctx.getDatabasePath("notes.db").path, null, SQLiteDatabase.OPEN_READONLY,
        )
        val rows = ArrayList<Row>()
        db.rawQuery(
            "SELECT pageId, sizeDp, points, minX, minY, maxX, maxY FROM ink_strokes " +
                "WHERE deletedAt IS NULL AND brushFamily = 'marker' AND enc = 'ink/androidx1'",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val inputs = runCatching {
                    ByteArrayInputStream(c.getBlob(2)).use { StrokeInputBatch.decode(it) }
                }.getOrNull() ?: continue
                rows += Row(c.getString(0), c.getFloat(1), inputs,
                    c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6))
            }
        }
        db.close()
        return rows
    }

    /** How far the drawn line runs from where the pen actually went, per raw sample. */
    private fun stray(rows: List<Row>, w: Long?): JSONObject {
        val all = ArrayList<Float>()
        for (row in rows) {
            if (row.inputs.size < 2) continue
            val lines = outlines(probe(w, row.inputs))
            for (p in inputsOf(row.inputs)) {
                all += (distTo(p.x, p.y, lines) - PROBE_RADIUS).coerceAtLeast(0f)
            }
        }
        all.sort()
        fun q(f: Double) = all[((all.size - 1) * f).toInt()]
        return JSONObject()
            .put("mean", all.average())
            .put("p50", q(0.5)).put("p90", q(0.9)).put("p99", q(0.99)).put("max", all.last())
            .put("samples", all.size)
    }

    // -- synthetic -----------------------------------------------------------------------------

    /** Straight line along x at [speed] dp/s, a sample every 4 ms, with ±[amp] dp of jitter. */
    private fun jitterLine(speed: Float, amp: Float): StrokeInputBatch {
        val rnd = Random(42)
        return batch((0 until 150).map { i ->
            val t = i * 4L
            Triple(speed * t / 1000f + rnd.nextFloat() * 2 * amp - amp,
                100f + rnd.nextFloat() * 2 * amp - amp, t)
        })
    }

    /** RMS distance of the modelled centreline from the true line y = 100. */
    private fun jitterRms(w: Long?, speed: Float, amp: Float): Double {
        val lines = outlines(probe(w, jitterLine(speed, amp)))
        var sum = 0.0; var n = 0
        // Skip the ends: the window clamps there and a cap is not jitter.
        val xs = lines.flatMap { xy -> (xy.indices step 2).map { xy[it] to xy[it + 1] } }
        val x0 = xs.minOf { it.first } + 3f; val x1 = xs.maxOf { it.first } - 3f
        for ((x, y) in xs) {
            if (x < x0 || x > x1) continue
            val d = (kotlin.math.abs(y - 100f) - PROBE_RADIUS).coerceAtLeast(0f)
            sum += d * d; n++
        }
        return sqrt(sum / n)
    }

    /** A V with its apex at (20, 20), drawn at [speed] dp/s; how far the ink cuts inside the apex. */
    private fun cornerCut(w: Long?, speed: Float): Float {
        val pts = ArrayList<Triple<Float, Float, Long>>()
        val legLen = hypot(20f, 20f)
        val total = 2 * legLen
        var t = 0L
        while (true) {
            val s = speed * t / 1000f
            if (s > total) break
            val (x, y) = if (s <= legLen) {
                (s / legLen * 20f) to (s / legLen * 20f)
            } else {
                val u = (s - legLen) / legLen
                (20f + u * 20f) to (20f - u * 20f)
            }
            pts += Triple(x, y, t)
            t += 4
        }
        // Make sure the apex itself was sampled, as a real direction change would be.
        val apexT = (legLen / speed * 1000f).toLong()
        pts += Triple(20f, 20f, apexT)
        pts.sortBy { it.third }
        val dedup = pts.distinctBy { it.third }
        val lines = outlines(probe(w, batch(dedup)))
        return (distTo(20f, 20f, lines) - PROBE_RADIUS).coerceAtLeast(0f)
    }

    /** The harness behind the shipped table: 10 Hz ±3 dp tremor at 120 Hz, bounding-box wobble. */
    private fun tremorWobble(w: Long?): Float {
        val inputs = batch((0 until 120).map { i ->
            val s = i / 120f
            Triple(10f + i * 1.5f, 100f + 3f * sin(2f * PI.toFloat() * 10f * s), (s * 1000f).toLong())
        })
        val stroke = Stroke(Brush.createWithColorIntArgb(family(w), Color.BLACK, 2f, 0.25f), inputs)
        val box = stroke.shape.computeBoundingBox()!!
        return ((box.yMax - box.yMin) - 2f) / 2f
    }

    // -- render --------------------------------------------------------------------------------

    private fun render(rows: List<Row>, out: File) {
        val args = InstrumentationRegistry.getArguments()
        val page = args.getString("page") ?: return
        val crop = (args.getString("crop") ?: return).split(",").map { it.toFloat() }
        val (x0, y0, x1, y1) = crop
        val scale = args.getString("scale")?.toFloat() ?: 6f
        val picked = rows.filter {
            it.pageId == page && it.minX >= x0 && it.minY >= y0 && it.maxX <= x1 && it.maxY <= y1
        }
        val panelW = ((x1 - x0) * scale).toInt()
        val panelH = ((y1 - y0) * scale).toInt()
        val labelH = 56
        val bmp = Bitmap.createBitmap(panelW, (panelH + labelH) * windows.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        val text = Paint().apply { textSize = 40f; color = Color.DKGRAY; isAntiAlias = true }
        val renderer = CanvasStrokeRenderer.create()
        val red = Color.argb(255, 230, 40, 40)
        windows.forEachIndexed { i, w ->
            val top = i * (panelH + labelH)
            canvas.drawText(
                if (w == null) "raw (passthrough) — reference" else "${label(w)}  (red = raw where it differs)",
                16f, top + 42f, text,
            )
            val m = Matrix().apply {
                setScale(scale, scale)
                postTranslate(-x0 * scale, top + labelH - y0 * scale)
            }
            fun draw(window: Long?, color: Int) = picked.forEach { row ->
                val s = Stroke(Brush.createWithColorIntArgb(family(window), color, row.size, 0.02f), row.inputs)
                val cp = canvas.save()
                canvas.concat(m)
                renderer.draw(canvas, s, m)
                canvas.restoreToCount(cp)
            }
            if (w == null) {
                draw(null, Color.BLACK)
            } else {
                draw(null, red)
                draw(w, Color.BLACK)
            }
        }
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun study() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.filesDir, "stab-study").apply { mkdirs() }
        val rows = realStrokes()

        val result = JSONObject().put("strokes", rows.size)
        val table = JSONArray()
        for (w in windows) {
            val entry = JSONObject()
                .put("window", label(w))
                .put("realStray", stray(rows, w))
                .put("jitterRms_slow40_amp0.25", jitterRms(w, 40f, 0.25f))
                .put("jitterRms_med136_amp0.25", jitterRms(w, 136f, 0.25f))
                .put("cornerCut_med136", cornerCut(w, 136f))
                .put("cornerCut_fast421", cornerCut(w, 421f))
                .put("tremorWobble_10Hz", tremorWobble(w))
            Log.i(TAG, entry.toString())
            table.put(entry)
        }
        result.put("windows", table)
        File(dir, "results.json").writeText(result.toString(2))
        render(rows, File(dir, "render.png"))
        Log.i(TAG, "done: ${dir.path}")
    }

    private companion object {
        const val TAG = "StabStudy"
        const val PROBE_RADIUS = 0.02f
    }
}
