package com.vivenotes.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.Spanned
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vivenotes.data.HighlighterSettings
import com.vivenotes.data.InkPageLoader
import com.vivenotes.data.NotesRepository
import com.vivenotes.data.PageLoad
import com.vivenotes.data.PenPreset
import com.vivenotes.data.forCanvasTheme
import com.vivenotes.data.db.NotesDatabase
import com.vivenotes.ink.InkCodec
import com.vivenotes.model.Block
import com.vivenotes.model.Mark
import com.vivenotes.model.OBJECT_REPLACEMENT_CHARACTER
import com.vivenotes.model.Orientation
import com.vivenotes.model.Outline
import com.vivenotes.model.PageDoc
import com.vivenotes.model.PageStyle
import com.vivenotes.model.PaperSize
import com.vivenotes.model.PrintMargins
import com.vivenotes.model.Run
import com.vivenotes.model.RuleLines
import com.vivenotes.model.newId
import com.vivenotes.model.ink.ShapeKind
import com.vivenotes.model.ink.seedSegments
import com.vivenotes.richtext.LiveEquationSpan
import com.vivenotes.richtext.HiddenEquationSourceSpan
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Export as PDF, end to end.
 *
 * The tiling and the fit are pinned by JVM tests (`PageTilingTest`); what needs a device is
 * everything they hand off to. A `PageStroke` is a native mesh, a `StaticLayout` needs a real
 * `Paint`, and `PdfDocument` is a platform encoder — so the only honest check that this produces a
 * *document* is to write one and open it with the platform's own reader.
 */
@RunWith(AndroidJUnit4::class)
class PdfExportTest {

    private lateinit var db: NotesDatabase
    private lateinit var repository: NotesRepository
    private lateinit var exporter: PdfExporter
    private lateinit var dbFile: File
    private lateinit var out: File
    private lateinit var sectionId: String
    private lateinit var pageId: String

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() = runBlocking<Unit> {
        dbFile = File(context.cacheDir, "pdf-export.db")
        listOf("", "-wal", "-shm").forEach { File(dbFile.path + it).delete() }
        out = File(context.cacheDir, "pdf-export.pdf").apply { delete() }
        db = Room.databaseBuilder(context, NotesDatabase::class.java, dbFile.absolutePath).build()
        repository = NotesRepository(db)
        exporter = PdfExporter(context, repository)
        val notebookId = repository.createNotebook("Notebook")
        sectionId = repository.createSection(notebookId, "Section")
        pageId = repository.createPage(sectionId, "First page")
        repository.saveDoc(pageId, docWithText("The quick brown fox.", y = 120f))
        repository.addStroke(inkAt("stroke-1", 40f, 400f))
    }

    @After
    fun tearDown() {
        db.close()
        listOf("", "-wal", "-shm").forEach { File(dbFile.path + it).delete() }
        out.delete()
    }

    /** One page of writing is one sheet, and it is a PDF the platform can open. */
    @Test
    fun onePageExportsToOneReadableSheet() = runBlocking {
        val plan = exporter.plan(PdfExportRequest(pageId, sectionId, PdfExportOptions()))
        assertEquals(1, plan.sheetCount)
        assertEquals("First page.pdf", plan.suggestedName)

        assertEquals(1, write(plan))
        openPdf { renderer ->
            assertEquals(1, renderer.pageCount)
            renderer.openPage(0).use { page ->
                // A4 at 72 points to the inch, which is the size every other reader will report.
                assertEquals(595, page.width)
                assertEquals(842, page.height)
            }
        }
    }

    @Test
    fun linkedTextIsVisibleInTheSavedPdf() = runBlocking {
        val linkedPage = repository.createPage(sectionId, "Linked text")
        repository.saveDoc(
            linkedPage,
            PageDoc(
                outlines = listOf(
                    Outline.Text(
                        id = newId(),
                        x = 0f,
                        y = 120f,
                        blocks = listOf(Block(id = newId(), runs = listOf(
                            Run("And some link", setOf(Mark.Link("https://example.com"))),
                        ))),
                    ),
                ),
                style = PageStyle(hideTitle = true, ruleLines = RuleLines.None),
            ),
        )
        val plan = exporter.plan(PdfExportRequest(
            linkedPage, sectionId, PdfExportOptions(includeRuling = false),
        ))
        write(plan)
        openPdf { pdf ->
            pdf.openPage(0).use { page ->
                val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val bluePixels = (0 until bitmap.width).sumOf { x ->
                    (0 until bitmap.height).count { y ->
                        val pixel = bitmap.getPixel(x, y)
                        Color.blue(pixel) > Color.red(pixel) + 40 &&
                            Color.blue(pixel) > Color.green(pixel) + 30
                    }
                }
                assertTrue("linked text disappeared from the PDF", bluePixels > 20)
            }
        }
    }

    /**
     * The reference drawing's whole subject: content spread across the canvas comes out as several
     * sheets, in the order the drawing gives — down a column, then right.
     */
    @Test
    fun aSpreadOutCanvasIsCutIntoSeveralSheets() = runBlocking {
        repository.saveDoc(
            pageId,
            PageDoc(
                outlines = listOf(
                    textOutline("near the origin", x = 0f, y = 120f),
                    textOutline("far down the page", x = 0f, y = 2600f),
                    textOutline("off to the right", x = 1400f, y = 120f),
                ),
            ),
        )
        val plan = exporter.plan(PdfExportRequest(pageId, sectionId, PdfExportOptions()))
        assertEquals(3, plan.sheetCount)
        val tiles = plan.pages.single().plan.tiles
        assertEquals(listOf(0 to 0, 0 to 1, 1 to 0), tiles.map { it.column to it.row })
        assertEquals(3, write(plan))
    }

    /**
     * The margin is the export's to set, and it is not a border: the canvas is cut *inside*
     * it, so the same two blocks of writing are one sheet at a quarter of an inch and two at one
     * inch. The page itself is untouched either way.
     */
    @Test
    fun theExportsOwnMarginDecidesHowMuchOfTheCanvasASheetHolds() = runBlocking {
        repository.saveDoc(
            pageId,
            PageDoc(
                outlines = listOf(
                    textOutline("at the top", x = 0f, y = 120f),
                    textOutline("most of a page down", x = 0f, y = 1700f),
                ),
            ),
        )

        val narrow = exporter.plan(
            PdfExportRequest(pageId, sectionId, PdfExportOptions(margins = PrintMargins.uniform(0.25f))),
        )
        val wide = exporter.plan(
            PdfExportRequest(pageId, sectionId, PdfExportOptions(margins = PrintMargins.uniform(1f))),
        )

        assertEquals(1, narrow.sheetCount)
        assertEquals(2, wide.sheetCount)
        // The sheet is A4 in both: it is the printable area inside it that moved.
        assertEquals(595, narrow.paper.widthPoints)
        assertEquals(595, wide.paper.widthPoints)
    }

    /** A section is its pages in order, concatenated. */
    @Test
    fun aSectionExportsEveryPage() = runBlocking {
        val second = repository.createPage(sectionId, "Second page")
        repository.saveDoc(second, docWithText("Another page.", y = 120f))

        val plan = exporter.plan(
            PdfExportRequest(
                pageId = pageId,
                sectionId = sectionId,
                options = PdfExportOptions(scope = PdfExportScope.Section),
                name = "Section",
            ),
        )
        assertEquals(2, plan.pages.size)
        assertEquals(2, plan.sheetCount)
        assertEquals("Section.pdf", plan.suggestedName)
        assertEquals(2, write(plan))
    }

    /**
     * A page already bound to the paper it is exported onto is one sheet at its own origin — the
     * exception, and the case where the writer's own layout must not be re-anchored.
     */
    @Test
    fun aBoundPageKeepsItsOwnLayout() = runBlocking {
        repository.saveDoc(
            pageId,
            PageDoc(
                outlines = listOf(textOutline("on an A4 sheet", x = 200f, y = 300f)),
                style = PageStyle(paper = PaperSize.A4),
            ),
        )
        val plan = exporter.plan(PdfExportRequest(pageId, sectionId, PdfExportOptions()))
        assertEquals(1, plan.sheetCount)
        assertTrue(plan.pages.single().plan.bound)
        assertEquals(0f, plan.pages.single().plan.tiles.single().area.left, 0.01f)
    }

    /**
     * A page names its parts the same way every time it is measured.
     *
     * **This is a regression test with a scar.** A plan is made against one measurement of a page
     * and drawn against the next, so a name that changes between them takes its group's shift with
     * it — and the failure is silent: the right number of sheets, the right tiles, and one formula
     * missing the half the fit was supposed to pull back onto the page. It was
     * `PageStroke.projection` in a group id, which that class documents as process-local and never
     * stored.
     */
    @Test
    fun measuringAPageTwiceNamesItsGroupsTheSame() = runBlocking {
        val paper = PdfPaper.of(PaperSize.A4, Orientation.Portrait)
        val measurer = PageMeasurer(context)
        val doc = (repository.loadDoc(pageId) as PageLoad.Loaded).doc

        fun ids(strokes: List<com.vivenotes.ink.PageStroke>) = runBlocking {
            measurer.measure(
                pageId = pageId,
                title = "First page",
                createdAt = 0L,
                doc = doc,
                strokes = strokes,
                paper = paper,
                loadPictures = false,
            ).groups.map { it.id }.sorted()
        }

        val loader = InkPageLoader(repository)
        val first = ids(loader.load(pageId).strokes)
        val second = ids(loader.load(pageId).strokes)
        assertTrue("the page has ink to name", first.isNotEmpty())
        assertEquals(first, second)
    }

    /** The preview and the file come off one renderer, so a rendered sheet has ink on it. */
    @Test
    fun aPreviewRendersTheSheet() = runBlocking {
        val plan = exporter.plan(PdfExportRequest(pageId, sectionId, PdfExportOptions()))
        val bitmap = requireNotNull(exporter.preview(plan, sheetIndex = 0, maxWidthPx = 600))
        assertEquals(600, bitmap.width)
        // Something was drawn: a sheet of nothing but background is one colour, and this one is not.
        val corner = bitmap.getPixel(2, 2)
        assertEquals(Color.WHITE, corner)
        val marked = (0 until bitmap.width step 3).any { x ->
            (0 until bitmap.height step 3).any { y -> bitmap.getPixel(x, y) != corner }
        }
        assertTrue("the preview drew nothing but its background", marked)
    }

    @Test
    fun placedLatexEquationIsVisibleInSavedPdf() = runBlocking {
        assertEquationExports(
            Outline.Equation(
                id = newId(),
                x = 40f,
                y = 80f,
                width = 240f,
                height = 70f,
                latex = "{\\displaystyle \\int _{a}^{b}f'(t)\\,dt=f(b)-f(a)}",
            ),
        )
    }

    @Test
    fun inlineLatexEquationIsVisibleInSavedPdf() = runBlocking {
        assertEquationExports(
            Outline.Text(
                id = newId(),
                x = 40f,
                y = 80f,
                blocks = listOf(
                    Block(
                        id = newId(),
                        runs = listOf(
                            Run(
                                OBJECT_REPLACEMENT_CHARACTER.toString(),
                                setOf(Mark.Equation("{\\displaystyle \\int _{a}^{b}f'(t)\\,dt=f(b)-f(a)}")),
                            ),
                        ),
                    ),
                ),
            ),
        )
    }

    @Test
    fun dollarDelimitedRichTextEquationIsVisibleInSavedPdf() = runBlocking {
        assertEquationExports(
            Outline.Text(
                id = newId(),
                x = 40f,
                y = 80f,
                blocks = listOf(Block(id = newId(), runs = listOf(Run("\$\$ \\int\$\$")))),
            ),
            expectedAutoLatex = "{\\displaystyle \\int}",
        )
    }

    @Test
    fun multilineRichTextEquationHidesItsSourceInSavedPdf() = runBlocking {
        assertEquationExports(
            Outline.Text(
                id = newId(),
                x = 40f,
                y = 80f,
                blocks = listOf(Block(id = newId(), runs = listOf(Run("\$\$\n\\int\n\$\$")))),
            ),
            expectedAutoLatex = "{\\displaystyle \\int}",
            expectHiddenSource = true,
        )
    }

    private suspend fun assertEquationExports(
        equation: Outline,
        expectedAutoLatex: String? = null,
        expectHiddenSource: Boolean = false,
    ) {
        val equationPage = repository.createPage(sectionId, "Equation only")
        val doc = PageDoc(outlines = listOf(equation), style = PageStyle(hideTitle = true))
        repository.saveDoc(equationPage, doc)
        if (expectedAutoLatex != null) {
            val measured = PageMeasurer(context).measure(
                pageId = equationPage,
                title = "Equation only",
                createdAt = 0L,
                doc = doc,
                strokes = emptyList(),
                paper = PdfPaper.of(PaperSize.A4, Orientation.Portrait),
            )
            val layoutText = measured.texts.values.single().layout.text as Spanned
            val spans = layoutText.getSpans(0, layoutText.length, LiveEquationSpan::class.java)
            assertEquals(listOf(expectedAutoLatex), spans.map { it.latex })
            if (expectHiddenSource) {
                assertTrue(
                    layoutText.getSpans(0, layoutText.length, HiddenEquationSourceSpan::class.java)
                        .isNotEmpty(),
                )
            }
        }
        val plan = exporter.plan(PdfExportRequest(equationPage, sectionId, PdfExportOptions()))
        assertEquals(1, plan.sheetCount)
        write(plan)
        openPdf { pdf ->
            pdf.openPage(0).use { page ->
                val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val hasInk = (0 until bitmap.width).any { x ->
                    (0 until bitmap.height).any { y -> Color.red(bitmap.getPixel(x, y)) < 128 }
                }
                assertTrue("${equation.javaClass.simpleName} disappeared from the saved PDF", hasInk)
            }
        }
    }

    /**
     * Automatic ink captured on a dark canvas has white in its brush, but white is not its intent.
     * The flag must make the PDF renderer resolve it against its light paper and paint it black.
     */
    @Test
    fun automaticWhiteInkFromADarkCanvasExportsBlack() = runBlocking {
        val automaticPage = repository.createPage(sectionId, "Automatic ink")
        repository.saveDoc(automaticPage, PageDoc(style = PageStyle(hideTitle = true)))
        // Wide enough to leave fully covered pixels when the 160-dp page is rasterized at PDF's
        // 72 points per inch; the default 1.5 dp pen is intentionally sub-pixel at this scale.
        val darkCanvasPen = PenPreset.starting(0)
            .copy(thickness = 8f)
            .forCanvasTheme(isDark = true)
        repository.addStroke(
            inkAt(
                id = "automatic-white",
                x = 40f,
                y = 80f,
                targetPageId = automaticPage,
                pen = darkCanvasPen,
            ),
        )

        val plan = exporter.plan(
            PdfExportRequest(automaticPage, sectionId, PdfExportOptions()),
        )
        write(plan)

        openPdf { renderer ->
            renderer.openPage(0).use { page ->
                val rendered = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                rendered.eraseColor(Color.WHITE)
                page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val containsBlackInk = (0 until rendered.width).any { x ->
                    (0 until rendered.height).any { y ->
                        val pixel = rendered.getPixel(x, y)
                        Color.red(pixel) < 64 && Color.green(pixel) < 64 && Color.blue(pixel) < 64
                    }
                }
                assertTrue("automatic white ink disappeared on PDF paper", containsBlackInk)
            }
        }
    }

    /**
     * A stroke the eraser cut in two is two pieces of ink in the PDF, with the gap between them.
     *
     * The pieces `Stroke.split` returns have no outlines, and this exporter fills outlines, so until
     * it drew their outlined copies a partly erased stroke left the PDF entirely.
     */
    @Test
    fun aStrokeTheEraserCutInTwoIsBothPiecesInTheSavedPdf() = runBlocking {
        val erasedPage = repository.createPage(sectionId, "Erased ink")
        repository.saveDoc(erasedPage, PageDoc(style = PageStyle(hideTitle = true, ruleLines = RuleLines.None)))
        val pen = PEN.copy(thickness = 8f)
        val line = Stroke(
            brush = InkCodec.brushFor(pen),
            inputs = MutableStrokeInputBatch().apply {
                add(InputToolType.UNKNOWN, 40f, 100f, 0L)
                add(InputToolType.UNKNOWN, 200f, 100f, 8L)
                add(InputToolType.UNKNOWN, 360f, 100f, 16L)
            }.toImmutable(),
        )
        repository.addStroke(
            InkCodec.encode(stroke = line, pageId = erasedPage, seq = 0, pen = pen, now = 1L).copy(id = "cut-in-two"),
        )
        val mask = InkCodec.eraseMask(
            MutableStrokeInputBatch().apply {
                add(InputToolType.UNKNOWN, 200f, 60f, 0L)
                add(InputToolType.UNKNOWN, 200f, 140f, 10L)
            }.toImmutable(),
            sizeDp = 30f,
        )
        repository.addPartialErase(InkCodec.encodeErase(mask, erasedPage, now = 2L), listOf("cut-in-two"))

        write(exporter.plan(PdfExportRequest(erasedPage, sectionId, PdfExportOptions(includeRuling = false))))

        openPdf { pdf ->
            pdf.openPage(0).use { page ->
                val bitmap = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, android.graphics.Matrix().apply { setScale(2f, 2f) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val inkColumns = (0 until bitmap.width).filter { x ->
                        (0 until bitmap.height).any { y -> Color.red(bitmap.getPixel(x, y)) < 128 }
                    }
                    assertTrue("the erased stroke left the PDF entirely", inkColumns.isNotEmpty())
                    val runs = inkColumns.zipWithNext().count { (left, right) -> right - left > 1 } + 1
                    assertEquals("two pieces with the erased gap between them", 2, runs)
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    @Test
    fun aHollowCylinderKeepsItsOpeningInThePreviewAndSavedPdf() = runBlocking {
        val solidsPage = repository.createPage(sectionId, "Hollow solids")
        var id = 0
        repository.saveDoc(solidsPage, PageDoc(
            outlines = listOf(
                Outline.Shape(
                    id = "tube", kind = ShapeKind.HollowCylinder,
                    segments = seedSegments(ShapeKind.HollowCylinder, 100f, 200f, 340f, 380f) { "edge-${id++}" },
                    fillArgb = Color.BLUE,
                ).withRecomputedBounds(),
            ),
            style = PageStyle(paper = PaperSize.A4, hideTitle = true, ruleLines = RuleLines.None),
        ))
        val plan = exporter.plan(PdfExportRequest(solidsPage, sectionId, PdfExportOptions(includeRuling = false)))
        fun check(bitmap: Bitmap) {
            val scale = bitmap.width / plan.paper.widthDp
            fun pixel(x: Float, y: Float) = bitmap.getPixel((x * scale).roundToInt(), (y * scale).roundToInt())
            val opening = pixel(220f, 233.6f)
            assertTrue("the opening was filled", Color.red(opening) > 220 && Color.green(opening) > 220)
            listOf(325f to 233.6f, 110f to 290f).forEach { (x, y) ->
                val color = pixel(x, y)
                assertTrue("a wall was left empty", Color.blue(color) > Color.red(color) + 100)
            }
        }
        requireNotNull(exporter.preview(plan, 0, plan.paper.widthPoints)).let { bitmap ->
            try { check(bitmap) } finally { bitmap.recycle() }
        }
        write(plan)
        openPdf { pdf ->
            pdf.openPage(0).use { page ->
                val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    check(bitmap)
                } finally { bitmap.recycle() }
            }
        }
    }

    /**
     * Highlighters export the way the screen draws them: two that cross are one flat band, and pen
     * ink written before a highlighter is not tinted by it.
     */
    @Test
    fun highlightersExportAsOneFlatBandUnderThePen() = runBlocking {
        val highlightedPage = repository.createPage(sectionId, "Highlighted")
        repository.saveDoc(highlightedPage, PageDoc(
            style = PageStyle(paper = PaperSize.A4, hideTitle = true, ruleLines = RuleLines.None),
        ))
        val pen = PEN.copy(thickness = 12f)
        val highlighter = HighlighterSettings(thickness = 40)
        fun line(brush: androidx.ink.brush.Brush, x0: Float, y0: Float, x1: Float, y1: Float) = Stroke(
            brush = brush,
            inputs = MutableStrokeInputBatch().apply {
                add(InputToolType.UNKNOWN, x0, y0, 0L)
                add(InputToolType.UNKNOWN, x1, y1, 10L)
            }.toImmutable(),
        )
        repository.addStroke(
            InkCodec.encode(line(InkCodec.brushFor(pen), 100f, 300f, 400f, 300f), highlightedPage, 0, pen, now = 1L)
                .copy(id = "pen"),
        )
        listOf(
            Triple("down", 0, line(InkCodec.brushFor(highlighter), 250f, 150f, 250f, 450f)),
            Triple("across", 1, line(InkCodec.brushFor(highlighter), 150f, 200f, 350f, 200f)),
        ).forEach { (id, seq, stroke) ->
            repository.addStroke(
                InkCodec.encode(stroke, highlightedPage, seq + 1, highlighter, now = 2L + seq).copy(id = id),
            )
        }
        val plan = exporter.plan(
            PdfExportRequest(highlightedPage, sectionId, PdfExportOptions(includeRuling = false)),
        )
        fun check(bitmap: Bitmap) {
            val scale = bitmap.width / plan.paper.widthDp
            fun pixel(x: Float, y: Float) = bitmap.getPixel((x * scale).roundToInt(), (y * scale).roundToInt())
            val alone = pixel(250f, 400f)
            assertTrue("the highlighter is missing", Color.blue(alone) < Color.red(alone) - 60)
            val crossing = pixel(250f, 200f)
            assertTrue(
                "the crossing darkened: ${Integer.toHexString(alone)} became ${Integer.toHexString(crossing)}",
                listOf(Color::red, Color::green, Color::blue).all { channel ->
                    kotlin.math.abs(channel(alone) - channel(crossing)) <= 6
                },
            )
            val penUnder = pixel(250f, 300f)
            assertTrue(
                "the highlighter tinted the pen ink: ${Integer.toHexString(penUnder)}",
                Color.red(penUnder) < 64 && Color.green(penUnder) < 64 && Color.blue(penUnder) < 64,
            )
        }
        requireNotNull(exporter.preview(plan, 0, plan.paper.widthPoints)).let { bitmap ->
            try { check(bitmap) } finally { bitmap.recycle() }
        }
        write(plan)
        openPdf { pdf ->
            pdf.openPage(0).use { page ->
                val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    check(bitmap)
                } finally { bitmap.recycle() }
            }
        }
    }

    // --- helpers -------------------------------------------------------------------------------

    private suspend fun write(plan: PdfExportPlan): Int =
        exporter.write(plan, Uri.fromFile(out)).also { assertTrue(out.length() > 0L) }

    private fun openPdf(block: (PdfRenderer) -> Unit) {
        ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use(block)
        }
    }

    private fun docWithText(text: String, y: Float) = PageDoc(outlines = listOf(textOutline(text, 0f, y)))

    private fun textOutline(text: String, x: Float, y: Float) = Outline.Text(
        id = newId(),
        x = x,
        y = y,
        blocks = listOf(Block(id = newId(), runs = listOf(Run(text)))),
    )

    private fun inkAt(
        id: String,
        x: Float,
        y: Float,
        targetPageId: String = pageId,
        pen: PenPreset = PEN,
    ) = InkCodec.encode(
        stroke = Stroke(
            brush = InkCodec.brushFor(pen),
            inputs = MutableStrokeInputBatch().apply {
                add(InputToolType.UNKNOWN, x, y, 0L)
                add(InputToolType.UNKNOWN, x + 40f, y + 30f, 8L)
                add(InputToolType.UNKNOWN, x + 80f, y, 16L)
            }.toImmutable(),
        ),
        pageId = targetPageId,
        seq = 0,
        pen = pen,
        now = 1L,
    ).copy(id = id)

    private companion object {
        val PEN = PenPreset(colorArgb = 0xFF111111.toInt(), colorFollowsTheme = false)
    }
}
