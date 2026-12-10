package com.vivenotes.ai

import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vivenotes.data.HandwritingSpelling
import com.vivenotes.data.InkPageLoader
import com.vivenotes.data.LiveSpellingMarks
import com.vivenotes.data.NotesRepository
import com.vivenotes.data.SpellingIssue
import com.vivenotes.data.db.NotesDatabase
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Dumps one real page's handwriting readings, from a copy of the app database, into
 * `files/spelling-diag`: each line's raster and every recognizer reading of it (text, confidence,
 * character edges and scores), the line's strokes, the words kept for spelling and the underlines
 * the editor would show. Pass the page with `-e pageId`.
 */
@RunWith(AndroidJUnit4::class)
class SpellingPageDiagnosticTest {
    private class Recording(private val engine: InkRecognitionEngine, private val dir: File) : InkRecognitionEngine {
        val calls = JSONArray()
        override suspend fun recognizeText(image: Bitmap): TextRecognitionResult {
            val result = engine.recognizeText(image)
            val index = calls.length()
            File(dir, "call-$index.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            calls.put(JSONObject().apply {
                put("index", index)
                put("width", image.width)
                put("text", result.text)
                put("confidence", result.confidence.toDouble())
                put("edges", JSONArray(result.edges.map(Float::toDouble)))
                put("scores", JSONArray(result.scores.map(Float::toDouble)))
            })
            return result
        }
        override suspend fun recognizeFormula(image: Bitmap) = engine.recognizeFormula(image)
        override suspend fun recognizeImageText(image: Bitmap) = engine.recognizeImageText(image)
    }

    @Test
    fun dumpPage() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pageId = InstrumentationRegistry.getArguments().getString("pageId") ?: return@runBlocking
        val out = File(context.filesDir, "spelling-diag").apply { deleteRecursively(); mkdirs() }
        val copy = File(context.cacheDir, "spelling-diag-db").apply { deleteRecursively(); mkdirs() }
        for (suffix in listOf("", "-wal", "-shm")) {
            val source = File(context.getDatabasePath("notes.db").path + suffix)
            if (source.exists()) source.copyTo(File(copy, "notes.db$suffix"), overwrite = true)
        }
        val db = Room.databaseBuilder(context, NotesDatabase::class.java, File(copy, "notes.db").path)
            .addMigrations(NotesDatabase.MIGRATION_1_2, NotesDatabase.MIGRATION_2_3, NotesDatabase.MIGRATION_3_4)
            .build()
        val models = AiModelStore(context)
        withTimeout(10_000) { models.state.first { it.handwritingText !is AiModelInstallState.Verifying } }
        val onnx = OnnxInkRecognitionEngine(models, lanes = 1)
        try {
            val repository = NotesRepository(db)
            val page = InkPageLoader(repository).load(pageId, forRecognition = true)
            val layout = inkPageLayout(emptyList())
            val groups = segmentHandwriting(page.strokes, layout.cells)
            val dump = JSONArray()
            for (group in groups) {
                val recording = Recording(onnx, File(out, group.id).apply { mkdirs() })
                val regions = HandwritingRecognizer(recording).recognize(group.strokes, layout)
                dump.put(JSONObject().apply {
                    put("id", group.id)
                    put("bounds", JSONArray(listOf(group.bounds.left, group.bounds.top, group.bounds.right, group.bounds.bottom).map(Float::toDouble)))
                    put("strokes", JSONArray(group.strokes.map { stroke ->
                        val b = stroke.pageBounds!!
                        JSONObject().apply {
                            put("id", stroke.id)
                            put("projection", stroke.projection)
                            put("bounds", JSONArray(listOf(b.left, b.top, b.right, b.bottom).map(Float::toDouble)))
                        }
                    }))
                    put("calls", recording.calls)
                    put("regions", JSONArray(InkTextRegionsCodec.encode(regions)))
                })
            }
            val all = JSONArray(page.strokes.mapNotNull { stroke ->
                val b = stroke.pageBounds ?: return@mapNotNull null
                JSONObject().apply {
                    put("id", stroke.id)
                    put("projection", stroke.projection)
                    put("brush", stroke.brushFamily)
                    put("bounds", JSONArray(listOf(b.left, b.top, b.right, b.bottom).map(Float::toDouble)))
                }
            })
            val regions = HandwritingRecognizer(onnx).recognize(page.strokes, layout, page.recognitionSources)
            val spelling = HandwritingSpelling(context)
            val issues = spelling.Page(pageId).misspellings(regions.flatMap { it.words })
                .map { SpellingIssue(pageId, it) }
            val shown = LiveSpellingMarks(issues, page.strokes, regions.flatMapTo(HashSet()) { it.strokeIds })
                .visible(page.strokes)
            val marks = JSONArray(shown.map { issue ->
                JSONObject().apply {
                    put("text", issue.word.text)
                    put("top", issue.word.top.toDouble())
                    put("bottom", issue.word.bottom.toDouble())
                    put("underline", issue.underline.toDouble())
                    put("suggestions", JSONArray(spelling.suggestions(issue.word.text)))
                }
            })
            val words = JSONArray(regions.flatMap { it.words }.map { word ->
                JSONObject().apply {
                    put("text", word.text)
                    put("alternatives", JSONArray(word.alternatives))
                    put("flagged", issues.any { it.word == word })
                }
            })
            File(out, "groups.json").writeText(JSONObject().put("groups", dump).put("strokes", all)
                .put("words", words).put("marks", marks).toString())
        } finally {
            onnx.close()
            db.close()
            copy.deleteRecursively()
        }
    }
}
