package com.vivenotes.data

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import com.vivenotes.keyboard.KeyBindings
import com.vivenotes.model.ink.LineType
import com.vivenotes.model.ink.ShapeKind
import com.vivenotes.model.ink.DEFAULT_SOLID_WALL_THICKNESS
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

private val Context.penPreferences: DataStore<Preferences> by preferencesDataStore(
    name = "pens",
    // Runs before the first preference value is emitted, so a barrel-button press cannot select the
    // stale explicit-white Pen 1 while an asynchronous repair is still catching up.
    produceMigrations = { listOf(AutomaticPenPresetsMigration) },
)

private fun penPreferenceKey(index: Int) = stringPreferencesKey("pen_$index")

private val automaticPenPresetsMigrated = booleanPreferencesKey("automatic_pen_presets_migrated_v1")

/**
 * Pen types from the reference plate.
 *
 * The middle entry of that row is crossed out in the screenshot, so it is not here at all — the same
 * handling the View tab gives Dock to Desktop and the rest of the crossed-out list.
 */
@Serializable
enum class PenKind {
    Fountain,
    Calligraphy,
}

/** Whether the eraser cuts through ink or removes a complete stroke at the first contact. */
@Serializable
enum class EraserMode {
    Normal,
    Object,
}

/** The two rulers. A straightedge, and a semicircle for arcs. */
@Serializable
enum class RulerKind {
    Straight,
    Protractor,
}

/**
 * The ruler you draw against.
 *
 * Only what describes the user: which ruler they reach for and how big they like it. Whether it is
 * out, and where it is lying, are facts about this moment, so they are transient state in the
 * ViewModel and in `EditorPane` — the same split [ShapeSettings] draws against `DrawTool.Shape`.
 */
@Serializable
data class RulerSettings(
    val kind: RulerKind = RulerKind.Straight,
    /**
     * How far across the semicircle is, in page dp.
     *
     * The straightedge has no length here, and that is the point: it always spans the viewport, so
     * its length is a layout fact rather than a preference.
     */
    val diameterDp: Int = DEFAULT_DIAMETER,
) {
    companion object {
        const val MIN_DIAMETER = 240
        const val MAX_DIAMETER = 1200

        /** Four inches across, so the whole arc is in view when it arrives. */
        const val DEFAULT_DIAMETER = 640
    }
}

/**
 * The Draw tab's highlighter.
 *
 * Not a [PenPreset]: a highlighter has no line type, no nib and no pressure response — a real one
 * lays down the same flat band however hard it is pressed — so modelling it as a fourth pen would
 * mean a pane of controls that do nothing. What is left is colour, thickness, and whether the band
 * follows the hand or runs straight.
 *
 * Like [EraserSettings], it describes the user rather than a page, so it lives in DataStore.
 */
@Serializable
data class HighlighterSettings(
    /** Stored *with* its alpha: translucency is what the colour is, not how it is drawn. */
    val colorArgb: Int = DEFAULT_COLOR,
    /** Band width in page dp. */
    val thickness: Int = DEFAULT_THICKNESS,
    /**
     * Whether every stroke is a straight band from where the pen came down to where it lifts.
     *
     * Highlighting is mostly running along a line of text, and a hand-drawn band wanders off it.
     * The band stays highlighter ink rather than becoming a line shape, unlike the pen's hold for
     * straight line: it erases, lassoes and keeps its translucency like any other highlighter
     * stroke. Off by default, so a highlighter still circles and underlines freehand until asked.
     */
    val straightLine: Boolean = false,
) {
    companion object {
        /** Wide enough to cover a line of text at the default size, and no wider. */
        const val MIN_THICKNESS = 6
        const val MAX_THICKNESS = 40
        const val DEFAULT_THICKNESS = 18

        const val DEFAULT_COLOR = 0x66FFEB3B
    }
}

/**
 * The highlighter inks, which the Document tab's text highlight offers as well.
 *
 * Deliberately one palette: a page can be highlighted either by marking up text or by drawing over
 * it, and the two producing different yellows would be a bug the user could see. There is no "none"
 * ink — an ink you cannot see is not a colour. Text gets its highlight back off with the ribbon's
 * None entry, and the highlighter by being put down.
 *
 * `0x66` alpha keeps every literal inside `Int` range, so unlike [PEN_COLORS] these need no
 * conversion from `Long`.
 */
val HIGHLIGHTER_COLORS: List<Int> = listOf(
    0x66FFEB3B, 0x6676FF03, 0x6640C4FF,
    0x66FF4081, 0x66FF9100, 0x66B388FF,
)

/** User-level eraser preferences, shared by the ribbon eraser and a stylus's eraser end. */
@Serializable
data class EraserSettings(
    val mode: EraserMode = EraserMode.Normal,
    /** Diameter in page dp. */
    val size: Int = DEFAULT_SIZE,
) {
    companion object {
        const val MIN_SIZE = 4
        const val MAX_SIZE = 64
        const val DEFAULT_SIZE = 18
    }
}

/**
 * The Insert Shape tool.
 *
 * Not a [PenPreset], for the reason [HighlighterSettings] is not: the questions differ. A shape has
 * no nib, no pressure response and no stabilization — it is traced along an ideal path — and it has
 * a border width measured separately from a pen's thickness and, eventually, a fill.
 *
 * Every field here describes the user: how you like to draw shapes. What the traced strokes carry is
 * a property of the shape you drew and travels with the page. Getting that boundary wrong is a sync
 * bug rather than a refactor.
 *
 * [kind] lives here rather than on [DrawTool.Shape] deliberately: the tool in your hand is not
 * persisted, but what it is set to is.
 */
@Serializable
data class ShapeSettings(
    val kind: ShapeKind = ShapeKind.DEFAULT,
    val lineType: LineType = LineType.Solid,
    /** Border width in page dp. */
    val borderWidth: Int = DEFAULT_BORDER_WIDTH,
    val borderColorArgb: Int = 0xFF000000.toInt(),
    /**
     * Null for no fill, which is what the reference pane shows and what a shape starts with.
     * Distinct from a transparent colour: "none" is the absence of a fill, not a see-through one.
     */
    val fillArgb: Int? = null,
    /** True only while the border is using the automatic high-contrast starter colour. */
    val colorFollowsTheme: Boolean = true,
    /** Wall thickness as a percentage of the outer radius, for hollow solids. */
    val wallThickness: Int = DEFAULT_SOLID_WALL_THICKNESS,
) {
    companion object {
        const val MIN_BORDER_WIDTH = 1
        const val MAX_BORDER_WIDTH = 12

        /** The value the reference pane is showing. */
        const val DEFAULT_BORDER_WIDTH = 2
    }
}

/**
 * The Insert Table tool.
 *
 * Every value here describes the user: how you like a table to start. What the table carries in the
 * document is a property of that table and travels with the page — the same boundary [ShapeSettings]
 * draws against `Outline.Shape`. The two panes look alike deliberately and must never be merged: one
 * is a preference, the other is an edit.
 *
 * The plate's fill reads "none", which is where a table starts and is not the same thing as a
 * transparent one.
 */
@Serializable
data class TableSettings(
    /**
     * Whether the next table is a ruling to write in rather than a grid of text fields, which its
     * cells carry as `Outline.Table.inkOnly`.
     *
     * This was a second tool and is now a setting. `DrawTool.InkTable` existed because the two kinds
     * place different objects; what that bought was two Table buttons on two tabs, differing in a
     * way neither button could show. The kind is a question about the table you are about to make.
     *
     * Starts on because the one button that reads it sits on the Draw tab.
     */
    val inkOnly: Boolean = true,
    val columns: Int = DEFAULT_COLUMNS,
    val rows: Int = DEFAULT_ROWS,
    val headerRow: Boolean = true,
    val headerColumn: Boolean = false,
    /** Border width in page dp. */
    val borderWidth: Int = DEFAULT_BORDER_WIDTH,
    val borderColorArgb: Int = 0xFF9AA0A6.toInt(),
    val fillArgb: Int? = null,
    /** True only while the border is using the automatic high-contrast starter colour. */
    val colorFollowsTheme: Boolean = true,
) {
    companion object {
        /** What the reference panel is showing. */
        const val DEFAULT_COLUMNS = 3
        const val DEFAULT_ROWS = 3

        const val MIN_BORDER_WIDTH = 1
        const val MAX_BORDER_WIDTH = 8
        const val DEFAULT_BORDER_WIDTH = 1
    }
}

/** Resolves the automatic border colour, as a pen and a shape do — see [PenPreset.forCanvasTheme]. */
fun TableSettings.forCanvasTheme(isDark: Boolean): TableSettings =
    if (colorFollowsTheme) {
        // Not pure white or black: a table is a grid of hairlines, and at full contrast the rules
        // shout over the text they are there to organise.
        copy(borderColorArgb = if (isDark) 0xFF9AA0A6.toInt() else 0xFF80868B.toInt())
    } else {
        this
    }

/** Resolves the automatic border colour without changing one the user explicitly picked. */
fun ShapeSettings.forCanvasTheme(isDark: Boolean): ShapeSettings =
    if (colorFollowsTheme) {
        copy(borderColorArgb = if (isDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt())
    } else {
        this
    }

/**
 * One of the Draw tab's pens.
 *
 * Every field here describes the user, not a page — which is why this is DataStore beside
 * [EditorDefaults] rather than anything in `PageDoc`. A pen is how someone likes to write; the brush
 * recorded on a stroke is a property of that stroke and travels with it to another device. Getting
 * that boundary wrong is a sync bug rather than a refactor.
 *
 * Defaults are the values the reference screenshot is showing.
 */
@Serializable
data class PenPreset(
    val kind: PenKind = PenKind.Fountain,
    val lineType: LineType = LineType.Solid,
    val colorArgb: Int = 0xFF000000.toInt(),
    /** True only while this pen is using the automatic high-contrast starter colour. */
    val colorFollowsTheme: Boolean = false,
    val thickness: Float = 1.5f,
    val pressure: Int = 3,
    val stabilization: Int = 1,
    /**
     * Whether pausing at the end of a straight-ish stroke replaces it with a line object.
     *
     * Was `holdToDrawShape`, and the rename is the feature: a classifier over line, circle and
     * rectangle was planned, and what is built is the line alone, so the toggle says what it does.
     * The old key is not read back — `penSettingsJson` has `ignoreUnknownKeys`, so a preset saved
     * with the old name arrives with this at its default, which costs nothing because the old toggle
     * was wired to a panel and to nothing else.
     *
     * On the pen rather than in one shared place: a fine pen for handwriting and a thick one kept
     * for ruling lines want opposite answers.
     */
    val holdForStraightLine: Boolean = true,
) {
    companion object {
        /** Three pens, per the Draw tab. They differ only by colour, which is their whole purpose. */
        const val COUNT = 3

        const val MIN_THICKNESS = 1f
        const val MAX_THICKNESS = 8f

        /** Half a dp, so the range is 1, 1.5, 2 … 8 rather than eight steps. */
        const val THICKNESS_STEP = 0.5f

        /** 0 is off in both cases: no pressure response, no smoothing. */
        const val MAX_PRESSURE = 5

        /** The highest stored stabilization level. It is not the strongest — see [STABILIZATION_STEPS]. */
        const val MAX_STABILIZATION = 6

        /**
         * Stored stabilization levels in the order the stepper offers them, lightest first.
         *
         * Level 6 (a 5 ms window) is lighter than level 1 (20 ms) but was added after 1–5 had been
         * stored on strokes. A level's meaning cannot change, so it takes the next free number and
         * the stepper shows it second, right after off. The stepper displays a position in this list,
         * and the pen and every stroke store the level.
         */
        val STABILIZATION_STEPS = listOf(0, 6, 1, 2, 3, 4, 5)

        /** What each pen starts as. Different colours, because swapping colour is why there are three. */
        private val STARTING_COLORS = listOf(0xFF000000, 0xFFE53935, 0xFF1E88E5).map { it.toInt() }

        fun starting(index: Int): PenPreset = PenPreset(
            colorArgb = STARTING_COLORS[index % STARTING_COLORS.size],
            // Pen 1 is the notebook's automatic default. The red and blue pens are intentional
            // shortcuts, so changing the theme must not erase their identity.
            colorFollowsTheme = index == 0,
        )
    }
}

/** Resolves the automatic starter colour without changing a colour the user explicitly picked. */
fun PenPreset.forCanvasTheme(isDark: Boolean): PenPreset =
    if (colorFollowsTheme) {
        copy(colorArgb = if (isDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt())
    } else {
        this
    }

/**
 * The colour to actually paint with, for anything that recorded whether its colour was automatic.
 *
 * The settings' `forCanvasTheme` family resolves a colour for the tool; this resolves it for the
 * mark already on the page. Resolving only at the tool bakes the answer into the stroke, so Switch
 * Background left every automatic mark at whatever the canvas happened to be when it was drawn —
 * white ink staying white on white paper, while the text beside it flipped. Text never had the bug
 * because it stores no colour at all and reads [com.vivenotes.ui.theme.CanvasColors.text] at paint
 * time; this is how ink and objects get to say the same thing.
 *
 * [followsTheme] is deliberately tri-state:
 *  - `true` — automatic, drawn with the pen or shape that follows the canvas. Always resolves.
 *  - `false` — a colour the user picked. Never resolves; a deliberate choice survives the theme
 *    changing under it.
 *  - `null` — written before any of this was recorded, so its intent is unknown and is inferred:
 *    pure white and pure black are what the automatic pen resolved to and nothing else, so they read
 *    as automatic and every other colour reads as chosen. Confined to null, so it never applies to
 *    anything drawn from now on.
 *
 * The inference can be wrong in exactly one way — a stroke where white or black was picked from the
 * palette by hand — and it fails safe: that mark flips instead of disappearing.
 */
fun automaticColorOr(stored: Int, followsTheme: Boolean?, canvasInk: Int): Int = when {
    followsTheme == true -> canvasInk
    followsTheme == false -> stored
    stored == AUTOMATIC_LIGHT || stored == AUTOMATIC_DARK -> canvasInk
    else -> stored
}

/** What the automatic pen resolves to on a dark canvas — see [PenPreset.forCanvasTheme]. */
const val AUTOMATIC_LIGHT: Int = 0xFFFFFFFF.toInt()

/** And on a light one. */
const val AUTOMATIC_DARK: Int = 0xFF000000.toInt()

/**
 * The colour an automatic pen or shape border is showing on this canvas.
 *
 * The mirror of [automaticColorOr], and the half a picker needs: that one asks whether a mark was
 * automatic, this asks whether a colour is the one automatic would have produced. Tapping it is
 * therefore not the same act as tapping any other swatch — see `PenPanel`.
 */
fun automaticInkFor(isDark: Boolean): Int = if (isDark) AUTOMATIC_LIGHT else AUTOMATIC_DARK

val PEN_COLORS: List<Int> = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFE53935, 0xFF00BCD4, 0xFF00C853,
    0xFFFFD600, 0xFFFF9100, 0xFF9C27B0, 0xFF2962FF,
).map { it.toInt() }

/** How many swatches the row shows. Fixed, because ten targets are what fit the panel's width. */
val PALETTE_SIZE: Int = PEN_COLORS.size

fun List<Int>.withColorInFront(argb: Int): List<Int> =
    (listOf(argb) + filterNot { it == argb }).take(PALETTE_SIZE)

/**
 * Which drawing tool is armed.
 *
 * Deliberately not persisted, for the reason the open tool pane is not: it is where you are, not
 * what you have. Reopening the app should not leave an eraser in your hand.
 */
sealed interface DrawTool {

    data class Pen(val index: Int) : DrawTool

    /** One highlighter, not three: its colour is the only thing to swap and the row is short. */
    data object Highlighter : DrawTool

    /**
     * Laser pointer: a dot under the pen and a short tail that fades behind it, for pointing at what
     * is already on the page. It leaves nothing behind — no stroke, no history step, no row — so it
     * carries no settings either. See `com.vivenotes.ui.editor.LaserPointer`.
     */
    data object Laser : DrawTool

    data object Eraser : DrawTool

    /**
     * Insert Shape: drag out a box and the chosen shape is traced into it.
     *
     * One tool rather than sixteen, because which shape it draws is [ShapeSettings.kind] — the same
     * split [Highlighter] has from [HighlighterSettings].
     */
    data object Shape : DrawTool

    /**
     * Insert Table: the next tap on bare canvas puts a table there.
     *
     * A tool rather than a button that drops one, for the reason [Shape] is one: a page is a canvas,
     * and what goes on it goes where you put it. How many rows and columns it arrives with is
     * [TableSettings].
     *
     * One tool for both kinds of table: whether it places a grid of text fields or a ruling to write
     * in is [TableSettings.inkOnly], which is why `InkTable` is gone.
     */
    data object Table : DrawTool

    /**
     * Insert Equation as an object: the next tap on bare canvas puts the formula there.
     *
     * A tool rather than a drop, for the reason [Table] and [Shape] are. Which formula is not a
     * setting, though — it is content, so what this tool carries is held beside it as the ViewModel's
     * pending equation, and is gone when the tool is put down.
     *
     * The Home tab's ƒ writes into text instead and arms nothing; see `Outline.Equation` for why the
     * two are different types rather than one with a flag.
     */
    data object Equation : DrawTool

    /** Free-form selection: circle ink, then drag the selected objects. */
    data object Lasso : DrawTool

    /**
     * Insert Space: draw a line across the page and drag, and everything past it moves.
     *
     * A tool rather than a dialog asking for a number, because the thing being edited is a gap and a
     * gap is something you point at. It is also the one tool here that edits no object, so it
     * carries no settings at all — how much space, and in which direction, is the drag itself. See
     * `com.vivenotes.model.PageSpace`.
     */
    data object InsertSpace : DrawTool

    /**
     * Text: a tap on bare canvas opens a container and puts a caret in it.
     *
     * This was [None], which is why the Home tab's T button could be pressed but never unpressed:
     * the name said "nothing armed" and the behaviour said "text armed". Naming it is what makes the
     * button a toggle.
     */
    data object Text : DrawTool

    /**
     * Nothing armed. Taps still reach the text containers — that is text *processing*, which no
     * tool owns — but bare canvas does nothing at all: no mark, and no new container.
     */
    data object None : DrawTool
}

/**
 * What one press of the stylus's barrel button does.
 *
 * Every entry is something the ribbon can already do, reached through a view-model method that
 * already exists: this is a second way to reach a capability, never a new one. The placement tools
 * are left out because a barrel button is pressed with the pen in the air, and arming one by
 * accident drops an object on the next touch.
 *
 * [TogglePenEraser] is a rule rather than a tool and has to stay an action of its own: flattening it
 * into [Eraser] would hand the user a button that arms the eraser and then has nothing left to do.
 *
 * Serialized by name, so renaming an entry is a stored-value change: an old blob naming the entry
 * that used to exist decodes to the field's default rather than to its replacement.
 */
@Serializable
enum class StylusAction {
    /** Unbound. The keycode is left unclaimed so it falls through, and it is the default for a
     * press nothing has asked for. */
    None,
    TogglePenEraser,
    CyclePens,
    Pen1,
    Pen2,
    Pen3,
    Highlighter,
    Eraser,
    Lasso,
    Undo,
    Redo,
}

/**
 * What each click count does.
 *
 * The unit is a completed click count, not "the button". The pen reports one, two and three clicks
 * as three separate keycodes because its firmware has already done the timing, so there are exactly
 * three fields here and nothing anywhere that measures an interval.
 *
 * A property of the user rather than of this device: "double click means highlighter" is a working
 * habit, the same kind of fact as "pen 2 is red". Carrying it to another tablet is safe — a pen with
 * no triple click simply never fires that binding.
 *
 * The defaults are exactly the behaviour the hard-coded version shipped with, so someone who never
 * opens the Hardware pane cannot tell that this became configurable.
 */
@Serializable
data class StylusButtonMap(
    val single: StylusAction = StylusAction.TogglePenEraser,
    val double: StylusAction = StylusAction.Lasso,
    /** Unbound, so a third click still falls through to whatever else wants it. */
    val triple: StylusAction = StylusAction.None,
)

/**
 * A keycode learned for each click count, for a pen whose codes the app does not know — null where
 * nothing was learned and the built-in codes alone apply.
 *
 * A property of this device, unlike [StylusButtonMap]: the keycode comes from the tablet's own key
 * layout file, so the same pen can send another code on another tablet. A learned code is added to
 * the built-in ones rather than replacing them.
 */
@Serializable
data class StylusKeys(
    val single: Int? = null,
    val double: Int? = null,
    val triple: Int? = null,
)

/**
 * Persists the three pens across launches.
 *
 * One JSON blob per pen rather than a preference key per field: a pen is nine values that are only
 * ever read and written together, and thirty flat keys would make adding a tenth a migration.
 * Decoding is failure-tolerant — a blob written by a build with a setting this one does not have
 * falls back to the default for that field rather than losing the whole pen.
 */
class PenSettingsStore(context: Context) {

    private val store = context.applicationContext.penPreferences

    val pens: Flow<List<PenPreset>> = store.data.map { prefs ->
        List(PenPreset.COUNT) { index ->
            prefs[key(index)]?.let { decodePen(index, it) } ?: PenPreset.starting(index)
        }
    }

    val eraser: Flow<EraserSettings> = store.data.map { prefs ->
        prefs[ERASER]?.let(::decodeEraser) ?: EraserSettings()
    }

    val lasso: Flow<LassoSettings> = store.data.map { prefs ->
        prefs[LASSO]?.let(::decodeLasso) ?: LassoSettings()
    }

    val highlighter: Flow<HighlighterSettings> = store.data.map { prefs ->
        prefs[HIGHLIGHTER]?.let(::decodeHighlighter) ?: HighlighterSettings()
    }

    /**
     * Shares [palette] rather than carrying a swatch row of its own: the colours someone reaches for
     * are one property of the user, not one per tool. A colour mixed holding a pen is there
     * when a shape is drawn.
     */
    val shape: Flow<ShapeSettings> = store.data.map { prefs ->
        prefs[SHAPE]?.let(::decodeShape) ?: ShapeSettings()
    }

    /** Which ruler, and how big. Not whether it is out — see [RulerSettings]. */
    val ruler: Flow<RulerSettings> = store.data.map { prefs ->
        prefs[RULER]?.let(::decodeRuler) ?: RulerSettings()
    }

    /** How a table starts — see [TableSettings]. Shares [palette] for the reason [shape] does. */
    val table: Flow<TableSettings> = store.data.map { prefs ->
        prefs[TABLE]?.let(::decodeTable) ?: TableSettings()
    }

    /**
     * The swatch row, which the wheel adds to.
     *
     * Stored beside the pens rather than on one of them: the row is the same in all three panes, so
     * a colour mixed while holding pen 2 is there when pen 1 is picked up. A property of the user —
     * the colours someone reaches for — not of a device or of any page.
     */
    val palette: Flow<List<Int>> = store.data.map { prefs ->
        prefs[PALETTE]?.let(::decodePalette) ?: PEN_COLORS
    }

    /** Read-modify-write inside one `edit`, so two quick picks cannot lose each other. */
    suspend fun addPaletteColor(argb: Int) {
        store.edit { prefs ->
            val current = prefs[PALETTE]?.let(::decodePalette) ?: PEN_COLORS
            prefs[PALETTE] = penSettingsJson.encodeToString(
                ListSerializer(Int.serializer()),
                current.withColorInFront(argb),
            )
        }
    }

    /**
     * Whether a finger may draw, or only a stylus.
     *
     * Off by default, which is the right answer on the device this is for: with it off a finger
     * scrolls the page and the pen draws, so both work at once and a resting palm cannot leave a
     * mark. Turning it on is what makes drawing possible on a device with no stylus — including an
     * emulator, where the mouse arrives as a direct touch.
     *
     * A property of this device rather than of any pen: whether you *have* a stylus is not a
     * setting on pen 2.
     */
    val drawWithFinger: Flow<Boolean> = store.data.map { it[DRAW_WITH_FINGER] ?: false }

    suspend fun setDrawWithFinger(enabled: Boolean) {
        store.edit { it[DRAW_WITH_FINGER] = enabled }
    }

    /**
     * What the barrel button's click counts do — see [StylusButtonMap], which explains why this is a
     * property of the user rather than of the device it is configured on.
     */
    val stylusButtons: Flow<StylusButtonMap> = store.data.map { prefs ->
        prefs[STYLUS_BUTTONS]?.let(::decodeStylusButtons) ?: StylusButtonMap()
    }

    suspend fun setStylusButtons(map: StylusButtonMap) {
        store.edit { it[STYLUS_BUTTONS] = penSettingsJson.encodeToString(StylusButtonMap.serializer(), map) }
    }

    /** The keycodes learned for this tablet's pen — [StylusKeys], a property of the device. */
    val stylusKeys: Flow<StylusKeys> = store.data.map { prefs ->
        prefs[STYLUS_KEYS]?.let(::decodeStylusKeys) ?: StylusKeys()
    }

    /** Read and written in one edit, so a second row learned straight after the first cannot undo it. */
    suspend fun updateStylusKeys(change: (StylusKeys) -> StylusKeys) {
        store.edit { prefs ->
            val current = prefs[STYLUS_KEYS]?.let(::decodeStylusKeys) ?: StylusKeys()
            prefs[STYLUS_KEYS] = penSettingsJson.encodeToString(StylusKeys.serializer(), change(current))
        }
    }

    /**
     * The keyboard shortcuts as changed in Hardware ▸ Keyboard — only the changes, see
     * [KeyBindings.encode]. Beside [stylusButtons] for the reason it is here: which key does what is
     * a working habit of the user, like which click is the highlighter.
     */
    val keyBindings: Flow<KeyBindings> = store.data.map { prefs ->
        prefs[KEY_BINDINGS]?.let(::decodeKeyBindings) ?: KeyBindings.Default
    }

    suspend fun setKeyBindings(bindings: KeyBindings) {
        store.edit { it[KEY_BINDINGS] = penSettingsJson.encodeToString(KeyBindingsSerializer, KeyBindings.encode(bindings)) }
    }

    suspend fun setPen(index: Int, preset: PenPreset) {
        store.edit { it[key(index)] = penSettingsJson.encodeToString(PenPreset.serializer(), preset) }
    }

    suspend fun setEraser(settings: EraserSettings) {
        store.edit { it[ERASER] = penSettingsJson.encodeToString(EraserSettings.serializer(), settings) }
    }

    suspend fun setLasso(settings: LassoSettings) {
        store.edit { it[LASSO] = penSettingsJson.encodeToString(LassoSettings.serializer(), settings) }
    }

    suspend fun setHighlighter(settings: HighlighterSettings) {
        store.edit {
            it[HIGHLIGHTER] = penSettingsJson.encodeToString(HighlighterSettings.serializer(), settings)
        }
    }

    suspend fun setShape(settings: ShapeSettings) {
        store.edit { it[SHAPE] = penSettingsJson.encodeToString(ShapeSettings.serializer(), settings) }
    }

    suspend fun setRuler(settings: RulerSettings) {
        store.edit { it[RULER] = penSettingsJson.encodeToString(RulerSettings.serializer(), settings) }
    }

    suspend fun setTable(settings: TableSettings) {
        store.edit { it[TABLE] = penSettingsJson.encodeToString(TableSettings.serializer(), settings) }
    }

    private fun decodePen(index: Int, text: String): PenPreset? = runCatching {
        val decoded = penSettingsJson.decodeFromString(PenPreset.serializer(), text)
        val hasThemeFlag = penSettingsJson.parseToJsonElement(text).jsonObject.containsKey("colorFollowsTheme")
        if (hasThemeFlag) {
            decoded
        } else {
            // Before the flag existed, an untouched first pen was stored as black. Preserve any
            // other saved colour as an explicit choice; only that old factory state is migrated.
            decoded.copy(
                colorFollowsTheme = index == 0 && decoded.colorArgb == 0xFF000000.toInt(),
            )
        }
    }.getOrNull()

    private fun decodeEraser(text: String): EraserSettings? =
        runCatching { penSettingsJson.decodeFromString(EraserSettings.serializer(), text) }.getOrNull()

    private fun decodeLasso(text: String): LassoSettings? =
        runCatching { penSettingsJson.decodeFromString(LassoSettings.serializer(), text) }.getOrNull()

    private fun decodeHighlighter(text: String): HighlighterSettings? =
        runCatching { penSettingsJson.decodeFromString(HighlighterSettings.serializer(), text) }.getOrNull()

    /**
     * A shape kind this build does not have — one added later, or one dropped from the picker —
     * falls back to the default rather than throwing away the width and colour beside it. That is
     * `coerceInputValues` doing its job; see the note on [penSettingsJson].
     */
    private fun decodeShape(text: String): ShapeSettings? =
        runCatching { penSettingsJson.decodeFromString(ShapeSettings.serializer(), text) }.getOrNull()

    /** A ruler kind this build does not have falls back to the default, as [decodeShape] does. */
    private fun decodeRuler(text: String): RulerSettings? =
        runCatching { penSettingsJson.decodeFromString(RulerSettings.serializer(), text) }.getOrNull()

    private fun decodeTable(text: String): TableSettings? =
        runCatching { penSettingsJson.decodeFromString(TableSettings.serializer(), text) }.getOrNull()

    /**
     * An action this build does not have — one added later, or one renamed — coerces to that field's
     * default and leaves the two bindings beside it alone. That is `coerceInputValues` again, and it
     * is why every field of [StylusButtonMap] carries a default: coercion has nothing to coerce *to*
     * without one.
     */
    private fun decodeStylusButtons(text: String): StylusButtonMap? =
        runCatching { penSettingsJson.decodeFromString(StylusButtonMap.serializer(), text) }.getOrNull()

    private fun decodeStylusKeys(text: String): StylusKeys? =
        runCatching { penSettingsJson.decodeFromString(StylusKeys.serializer(), text) }.getOrNull()

    /** A command or chord this build does not know is skipped inside [KeyBindings.decode], not here. */
    private fun decodeKeyBindings(text: String): KeyBindings? =
        runCatching { KeyBindings.decode(penSettingsJson.decodeFromString(KeyBindingsSerializer, text)) }.getOrNull()

    /**
     * A stored row shorter or longer than the current [PALETTE_SIZE] is trimmed rather than
     * rejected, so changing how many swatches fit is not a migration. An empty one is nothing to
     * show, which is the one case worth falling back to the shipped palette for.
     */
    private fun decodePalette(text: String): List<Int>? = runCatching {
        penSettingsJson.decodeFromString(ListSerializer(Int.serializer()), text)
            .take(PALETTE_SIZE)
            .ifEmpty { null }
    }.getOrNull()

    private companion object {
        fun key(index: Int) = penPreferenceKey(index)

        val DRAW_WITH_FINGER = booleanPreferencesKey("draw_with_finger")
        val STYLUS_BUTTONS = stringPreferencesKey("stylus_buttons")
        val STYLUS_KEYS = stringPreferencesKey("stylus_keys")
        val KEY_BINDINGS = stringPreferencesKey("key_bindings")
        val KeyBindingsSerializer = MapSerializer(String.serializer(), ListSerializer(String.serializer()))
        val ERASER = stringPreferencesKey("eraser")
        val LASSO = stringPreferencesKey("lasso")
        val HIGHLIGHTER = stringPreferencesKey("highlighter")
        val SHAPE = stringPreferencesKey("shape")
        val RULER = stringPreferencesKey("ruler")
        val TABLE = stringPreferencesKey("table")
        val PALETTE = stringPreferencesKey("palette")
    }
}

/**
 * How every blob in this file is written and read.
 *
 * `ignoreUnknownKeys` covers a field this build does not have; `coerceInputValues` covers a value it
 * does not have — a pen kind added later, or a [StylusAction] renamed — which would otherwise throw
 * and lose the whole record over one setting. The same pair, for the same reason, as `DocumentJson`.
 *
 * At file level rather than in [PenSettingsStore]'s companion, and `internal` rather than private,
 * so a JVM test can exercise this configuration rather than a copy of it. The store itself needs a
 * `Context`, which puts it out of reach; this is the part of it that is not.
 */
internal val penSettingsJson: Json = Json {
    // The false value is meaningful: it distinguishes an explicitly chosen black/white from an old
    // preset that predates colorFollowsTheme, so it must be written as well.
    encodeDefaults = true
    ignoreUnknownKeys = true
    coerceInputValues = true
}

/**
 * Repairs the saved tools left behind by the old automatic-colour picker.
 *
 * The picker used to resolve an automatic pen to white on a dark canvas, then persist that same
 * white as a deliberate colour when its swatch was tapped. The database repair in
 * [AutomaticInkRepair] corrected strokes already on the page, but not these DataStore presets. A
 * stylus binding that later selected such a pen therefore kept creating *new* deliberate-white
 * strokes, which correctly stayed white when exported onto PDF paper.
 *
 * This is a DataStore migration instead of a rule in `decodePen`: it must reinterpret the bad state
 * once and then get out of the way. After the marker is written, intentionally choosing pure black
 * or white remains possible. Records from before `colorFollowsTheme` existed are also left alone;
 * [PenSettingsStore.decodePen] already has the narrower legacy rule for those.
 */
internal object AutomaticPenPresetsMigration : DataMigration<Preferences> {

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[automaticPenPresetsMigrated] != true

    override suspend fun migrate(currentData: Preferences): Preferences {
        val repaired = currentData.toMutablePreferences()
        repeat(PenPreset.COUNT) { index ->
            val key = penPreferenceKey(index)
            val stored = currentData[key] ?: return@repeat
            val parsed = runCatching { penSettingsJson.parseToJsonElement(stored).jsonObject }
                .getOrNull()
                ?: return@repeat
            // Only the broken picker wrote the explicit flag. An absent flag is a genuinely legacy
            // preset whose intent is handled by decodePen, not evidence that this bug created it.
            if (!parsed.containsKey("colorFollowsTheme")) return@repeat
            val preset = runCatching {
                penSettingsJson.decodeFromString(PenPreset.serializer(), stored)
            }.getOrNull() ?: return@repeat
            if (isChosenAutomaticInk(preset.colorArgb, preset.colorFollowsTheme)) {
                repaired[key] = penSettingsJson.encodeToString(
                    PenPreset.serializer(),
                    preset.copy(colorFollowsTheme = true),
                )
            }
        }
        repaired[automaticPenPresetsMigrated] = true
        return repaired
    }

    override suspend fun cleanUp() = Unit
}
