package com.vivenotes.ui.editor

import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vivenotes.R
import kotlinx.coroutines.delay
import com.vivenotes.BuildConfig
import com.vivenotes.data.DrawTool
import com.vivenotes.data.EditorDefaults
import com.vivenotes.data.EraserSettings
import com.vivenotes.data.LassoSettings
import com.vivenotes.data.HighlighterSettings
import com.vivenotes.data.PenPreset
import com.vivenotes.data.RulerSettings
import com.vivenotes.data.ShapeSettings
import com.vivenotes.data.TableSettings
import com.vivenotes.data.ViewSettings
import com.vivenotes.model.Align
import com.vivenotes.model.BlockType
import com.vivenotes.model.Mark
import com.vivenotes.model.PageStyle
import com.vivenotes.model.normalizedLinkUrl
import com.vivenotes.richtext.ClipboardAction
import com.vivenotes.richtext.FontRegistry
import com.vivenotes.richtext.FormatCommand
import com.vivenotes.richtext.SelectionState
import com.vivenotes.ui.ScrollingRow
import com.vivenotes.ui.icons.AppIcons
import com.vivenotes.ui.icons.LocalRibbonIcons
import com.vivenotes.ui.icons.MaterialSymbols
import com.vivenotes.ui.icons.fontColorGlyph
import com.vivenotes.ui.theme.LocalIconAccents
import com.vivenotes.data.automaticInkFor
import com.vivenotes.ui.panel.ColorSwatches
import com.vivenotes.ui.panel.FloatingSettingsPanel
import com.vivenotes.ui.panel.HighlighterSwatches
import com.vivenotes.ui.panel.NoColorEntry
import com.vivenotes.ui.theme.LocalCanvasColors
import com.vivenotes.ui.theme.PopupConfirmButton
import com.vivenotes.ui.theme.PopupDismissButton
import java.text.NumberFormat
import kotlin.math.roundToInt

/**
 * Ribbon tabs from the reference UI. Each tab owns commands with the same scope as its name: File
 * for the page's saved versions, Home and Draw for its content, View for its appearance, and
 * Settings for this device.
 *
 * **Insert is gone.** It ended up holding two buttons that both had a better home: Shape, which had
 * always been the Draw tab's as well, and Equation, which belongs beside the other things you put
 * into a sentence. Its Table button had already moved to Draw. A tab whose every control is a
 * duplicate is a tab that costs a tap and teaches nothing.
 */
enum class RibbonTab(@param:StringRes val label: Int) {
    File(R.string.ribbon_tab_file),
    Draw(R.string.ribbon_tab_draw),
    Document(R.string.ribbon_tab_document),
    View(R.string.ribbon_tab_view),
    RibonSettings(R.string.ribbon_tab_settings),
}

// 15 is not a size Word or OneNote offers, but it is this editor's default, and now that the
// default persists a user who changes it could otherwise never get back to it.
private val FONT_SIZES = listOf(8, 9, 10, 11, 12, 14, 15, 16, 18, 20, 24, 28, 36, 48, 72)

private val FONT_FAMILIES = FontRegistry.families

/** Long enough to register as deliberate, short enough not to outlive the gesture. */
private const val CONFIRM_FLASH_MS = 650L

/** Test tags for the font controls, which have a state — a mixed selection — that shows no text. */
/** Test tag for the Text button, whose active state is the whole point of it. */
internal object HomeTags {
    const val TEXT = "home-text-mode"
    const val PICTURE = "home-picture"
    const val PICTURE_DEVICE = "home-picture-device"
    const val PICTURE_ONLINE = "home-picture-online"
    const val PICTURE_CAMERA = "home-picture-camera"
    const val LINE_SPACING = "home-line-spacing"
    const val FONT_COLOR = "home-font-color"
    const val FONT_COLOR_CUSTOM = "home-font-color-custom"
    const val HIGHLIGHT = "home-highlight"
    const val HIGHLIGHT_COLORS = "home-highlight-colors"
    const val HIGHLIGHT_NONE = "home-highlight-none"

    /** One of the Line spacing menu's entries: 150 for 1.5. */
    fun lineSpacing(spacing: Float): String = "$LINE_SPACING-${(spacing * 100).roundToInt()}"
    fun fontColor(argb: Int): String = "$FONT_COLOR-$argb"
    fun highlight(argb: Int): String = "$HIGHLIGHT-$argb"
}

/** Where the Picture button's menu fetches a picture from. */
enum class PictureSource { Device, Online, Camera }

internal object FontTags {
    const val SIZE = "font-size-combo"
    const val FAMILY = "font-family-combo"
}

internal object RibbonTags {
    /** The empty hand. Left of [FINGER], and in a release build left of [ACCOUNT] alone. */
    const val POINTER = "ribbon-pointer"

    /** Debug builds only — see the button itself in `TabStrip`. */
    const val FINGER = "ribbon-finger"

    /** The read mode toggle, left of [ACCOUNT]. */
    const val READ_MODE = "ribbon-read-mode"
    const val ACCOUNT = "ribbon-account"

    /** The dot on the account button. Present only while a sync server is connected. */
    const val ACCOUNT_CONNECTED = "ribbon-account-connected"

    /**
     * The Cloud Off badge, which *replaces* the dot rather than joining it — a connected server
     * this device cannot currently reach is one state, not two.
     */
    const val ACCOUNT_OFFLINE = "ribbon-account-offline"
}

@Composable
fun Ribbon(
    selection: SelectionState,
    activeTab: RibbonTab,
    onTabChange: (RibbonTab) -> Unit,
    onCommand: (FormatCommand) -> Unit,
    /** The font new text starts in, shown when there is no caret to describe instead. */
    defaults: EditorDefaults,
    /** Makes a font or size the default. A deliberate gesture, never a side effect of picking one. */
    onSetDefault: (Mark) -> Unit,
    /** A highlight ink was picked, which the Highlight button then lays — see [EditorDefaults.highlight]. */
    onHighlightInk: (Int) -> Unit = {},
    /** One of the Picture button's menu entries was picked. */
    onInsertPicture: (PictureSource) -> Unit = {},
    /** The open page's appearance, which the View tab both shows and changes. */
    pageStyle: PageStyle,
    viewSettings: ViewSettings,
    view: ViewActions,
    file: FileActions = FileActions(openVersionHistory = {}),
    ai: AiActions = AiActions(openIntegrated = {}),
    /** The Draw tab's pens, the swatch row they share, and which tool is currently in hand. */
    pens: List<PenPreset>,
    palette: List<Int>,
    eraser: EraserSettings,
    lasso: LassoSettings = LassoSettings(),
    highlighter: HighlighterSettings,
    shape: ShapeSettings,
    /** How the next table arrives. Draw tab only. */
    table: TableSettings = TableSettings(),
    /** The ruler that is out, and whether it is. */
    ruler: RulerSettings = RulerSettings(),
    rulerOut: Boolean = false,
    tool: DrawTool,
    allowFinger: Boolean,
    draw: DrawActions,
    pageOpen: Boolean,
    notebookOpen: Boolean = pageOpen,
    canUndoCanvas: Boolean = false,
    canRedoCanvas: Boolean = false,
    /** The Draw tab's calculator: offered once the formula model is installed, and whether it is up. */
    calculatorAvailable: Boolean = false,
    calculatorOpen: Boolean = false,
    showBack: Boolean = false,
    onBack: () -> Unit = {},
    showNavigationToggle: Boolean = false,
    navigationVisible: Boolean = true,
    onToggleNavigation: () -> Unit = {},
    /** Whether the canvas only scrolls — see `NotesViewModel.readMode`. */
    readMode: Boolean = false,
    onToggleReadMode: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    /** Whether this installation holds a device token — puts a dot on the account button. */
    accountConnected: Boolean = false,
    /**
     * Whether the last sync run could not reach that server — turns the dot into Cloud Off.
     * See [com.vivenotes.data.sync.SyncStatus.serverUnreachable] for what does and does not count.
     */
    serverUnreachable: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        TabStrip(
            activeTab = activeTab,
            onTabChange = onTabChange,
            tool = tool,
            onSelectPointer = { draw.selectTool(DrawTool.None) },
            allowFinger = allowFinger,
            onToggleFinger = { draw.setDrawWithFinger(!allowFinger) },
            showBack = showBack,
            onBack = onBack,
            showNavigationToggle = showNavigationToggle,
            navigationVisible = navigationVisible,
            onToggleNavigation = onToggleNavigation,
            readMode = readMode,
            onToggleReadMode = onToggleReadMode,
            onOpenAccount = onOpenAccount,
            accountConnected = accountConnected,
            serverUnreachable = serverUnreachable,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outlineVariant),
        )
        when (activeTab) {
            RibbonTab.File -> FileTab(
                actions = file,
                pageOpen = pageOpen,
                notebookOpen = notebookOpen,
            )
            RibbonTab.Document -> HomeTab(
                selection = selection,
                defaults = defaults,
                palette = palette,
                onAddColor = draw.addPaletteColor,
                highlightInk = defaults.highlight,
                onHighlightInk = onHighlightInk,
                onCommand = onCommand,
                onSetDefault = onSetDefault,
                textMode = tool == DrawTool.Text,
                // A toggle: pressing it again puts the tool down
                // rather than doing nothing, and with nothing in hand a tap on bare canvas stops
                // opening containers.
                onTextMode = {
                    draw.selectTool(if (tool == DrawTool.Text) DrawTool.None else DrawTool.Text)
                },
                onInsertPicture = onInsertPicture,
                pageOpen = pageOpen,
            )
            RibbonTab.View -> ViewTab(pageStyle, viewSettings, view, pageOpen, defaults.ruleLines)
            RibbonTab.Draw -> DrawTab(
                pens = pens,
                palette = palette,
                eraser = eraser,
                lasso = lasso,
                highlighter = highlighter,
                shape = shape,
                table = table,
                ruler = ruler,
                rulerOut = rulerOut,
                tool = tool,
                actions = draw,
                pageOpen = pageOpen,
                canUndo = canUndoCanvas,
                canRedo = canRedoCanvas,
                calculatorAvailable = calculatorAvailable,
                calculatorOpen = calculatorOpen,
            )
            RibbonTab.RibonSettings -> SettingsTab(
                ai = ai,
                openPane = view.openPane,
                viewSettings = viewSettings,
                onSetLinkPreviews = view.setLinkPreviews,
            )
        }
    }
}

@Composable
private fun TabStrip(
    activeTab: RibbonTab,
    onTabChange: (RibbonTab) -> Unit,
    /** What is in hand, so the empty hand can show whether it is the current answer. */
    tool: DrawTool,
    onSelectPointer: () -> Unit,
    allowFinger: Boolean,
    onToggleFinger: () -> Unit,
    showBack: Boolean,
    onBack: () -> Unit,
    showNavigationToggle: Boolean,
    navigationVisible: Boolean,
    onToggleNavigation: () -> Unit,
    readMode: Boolean,
    onToggleReadMode: () -> Unit,
    onOpenAccount: () -> Unit,
    accountConnected: Boolean,
    serverUnreachable: Boolean,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        when {
            showBack -> RibbonNavigationButton(
                icon = MaterialSymbols.ArrowBack,
                contentDescription = stringResource(R.string.ribbon_back),
                onClick = onBack,
            )
            showNavigationToggle -> RibbonNavigationButton(
                // Once the panes are hidden, the changed glyph is the only visible indication
                // that the canvas can reveal them again.
                icon = if (navigationVisible) MaterialSymbols.Menu else MaterialSymbols.MenuOpen,
                contentDescription = if (navigationVisible) {
                    stringResource(R.string.ribbon_hide_navigation)
                } else {
                    stringResource(R.string.ribbon_show_navigation)
                },
                onClick = onToggleNavigation,
            )
        }

        ScrollingRow(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 6.dp),
        ) {
            RibbonTab.entries.forEach { tab ->
                val active = tab == activeTab
                Box(
                    modifier = Modifier
                        .padding(horizontal = 2.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { onTabChange(tab) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(tab.label),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }

        // The empty hand, which used to head the Draw tab's tray. Putting a tool down is not a
        // drawing setting: a pen stays armed while you type, so the moment you want the pointer is
        // usually on some other tab, and reaching it cost a trip to Draw and back. Past the weighted
        // tab list like the two buttons after it, so it holds its place while the tabs scroll.
        RibbonButton(
            icon = MaterialSymbols.ArrowSelectorTool,
            label = stringResource(R.string.ribbon_no_tool),
            active = tool == DrawTool.None,
            onClick = onSelectPointer,
            modifier = Modifier
                .padding(end = 2.dp)
                .testTag(RibbonTags.POINTER),
        )

        // Who may draw is not a tab, and it is not a Draw-tab setting either: it decides whether a
        // finger on the canvas marks the page or scrolls it, which is true on every tab.
        //
        // **Debug builds only.** `BuildConfig.DEBUG` is a compile-time constant, so the release APK
        // does not carry this button rather than carrying it hidden. It earns a permanent ribbon
        // slot while developing — an emulator has no stylus, so with it off there is no way to draw
        // at all — and does not earn one on the tablet this ships to, where a stylus is the point
        // and turning it on is a once-ever decision. *Let a finger draw* in Settings > Hardware is
        // the shipped control and writes the same DataStore flag.
        if (BuildConfig.DEBUG) {
            RibbonButton(
                icon = MaterialSymbols.TouchApp,
                label = if (allowFinger) "Drawing with finger and stylus" else "Stylus only",
                active = allowFinger,
                onClick = onToggleFinger,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .testTag(RibbonTags.FINGER),
            )
        }
        // Not a tool: it holds whatever tool is in hand off the page, so it stays out here with the
        // controls that apply on every tab. Pressed while on, like the finger toggle, and the label
        // says which state the page is in for a reader who cannot see the chrome.
        RibbonButton(
            icon = if (readMode) MaterialSymbols.EditLock else MaterialSymbols.EditPerson,
            label = stringResource(if (readMode) R.string.ribbon_read_mode_on else R.string.ribbon_read_mode),
            active = readMode,
            onClick = onToggleReadMode,
            modifier = Modifier
                .padding(end = 6.dp)
                .testTag(RibbonTags.READ_MODE),
        )
        // A dot rather than the pressed-state chrome `active` would give: that chrome means "this
        // control is on", and the account button is not a toggle — it opens a screen. A badge says
        // something is true *about* what it opens, which is what being connected is.
        Box(Modifier.padding(end = 6.dp)) {
            RibbonButton(
                icon = MaterialSymbols.AccountCircle,
                // The label is the icon's content description, so the connection is announced
                // rather than left to a coloured dot nobody can hear. Three states, because a
                // reader who cannot see the badge has no other way to learn the third one.
                label = when {
                    serverUnreachable -> stringResource(R.string.ribbon_account_unreachable)
                    accountConnected -> stringResource(R.string.ribbon_account_connected)
                    else -> stringResource(R.string.ribbon_account)
                },
                onClick = onOpenAccount,
                modifier = Modifier.testTag(RibbonTags.ACCOUNT),
            )
            when {
                // Cloud Off *instead of* the dot, never beside it. The dot's claim is "there is a
                // server"; while it cannot be reached that claim is the thing being corrected, and
                // showing both would leave the button asserting two contradictory states at once.
                //
                // Larger than the dot because it has a shape to read rather than a colour, and
                // backed by the ribbon's own surface so the glyph is not competing with the account
                // circle's strokes underneath it. Still small enough to stay a badge: the button
                // opens Account, which is where the sentence explaining this lives.
                serverUnreachable -> Icon(
                    imageVector = MaterialSymbols.CloudOff,
                    // Decoration. The button's own label above carries this to a screen reader.
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        // The 18dp glyph is centred in a 32dp slot, so 2dp in from the corner puts
                        // this over the account circle's lower-right arc rather than out in the
                        // slot's empty margin, where it would read as a separate control.
                        .padding(bottom = 1.dp, end = 1.dp)
                        .size(15.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape)
                        .padding(1.dp)
                        .testTag(RibbonTags.ACCOUNT_OFFLINE),
                )

                accountConnected -> Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        // Sits *on* the glyph's top-right arc rather than in the corner of the
                        // 32dp slot: an 18dp icon leaves 7dp of empty box around it, and a dot
                        // parked out there reads as a stray mark instead of a badge on the icon.
                        .padding(top = 5.dp, end = 6.dp)
                        .size(10.dp)
                        // Ringed in the ribbon's own surface, which is what keeps the dot separate
                        // from the icon stroke it now overlaps.
                        .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                        .padding(2.dp)
                        .background(LocalIconAccents.current.green, CircleShape)
                        .testTag(RibbonTags.ACCOUNT_CONNECTED),
                )
            }
        }
    }
}

@Composable
private fun RibbonNavigationButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun HomeTab(
    selection: SelectionState,
    defaults: EditorDefaults,
    /** The ink row the Draw tab's panes share, which font colour offers too. */
    palette: List<Int>,
    onAddColor: (Int) -> Unit,
    /** The ink the Highlight button lays on text, kept apart from the Draw highlighter's. */
    highlightInk: Int,
    onHighlightInk: (Int) -> Unit,
    onCommand: (FormatCommand) -> Unit,
    onSetDefault: (Mark) -> Unit,
    textMode: Boolean,
    onTextMode: () -> Unit,
    onInsertPicture: (PictureSource) -> Unit,
    pageOpen: Boolean,
) {
    ScrollingRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
    ) {
        // The canvas draws by default, so tapping it leaves a mark rather than opening a caret.
        // This is how you ask for text: it puts the pen down, after which a tap on bare canvas
        // starts a container exactly as it always did. A mode rather than a one-shot insert,
        // because "where does it go" is a question only a tap can answer.
        Box(Modifier.testTag(HomeTags.TEXT)) {
            TwoToneRibbonButton({ it.insertText }, stringResource(R.string.ribbon_text), textMode, onTextMode)
        }



        Divider()

        RibbonButton(MaterialSymbols.ContentPaste, stringResource(R.string.ribbon_paste)) {
            onCommand(FormatCommand.Clipboard(ClipboardAction.Paste))
        }
        RibbonButton(MaterialSymbols.ContentCut, stringResource(R.string.ribbon_cut)) {
            onCommand(FormatCommand.Clipboard(ClipboardAction.Cut))
        }
        RibbonButton(MaterialSymbols.ContentCopy, stringResource(R.string.ribbon_copy)) {
            onCommand(FormatCommand.Clipboard(ClipboardAction.Copy))
        }

        Divider()

        // These describe the text the caret is in, not the stored default: what is shown is what
        // the next character will actually be. With nothing focused there is no text to describe,
        // so the default stands in — that is the one case where it is the honest answer.
        FontFamilyPicker(
            current = selection.fontFamily,
            default = defaults.fontFamily,
            mixed = selection.fontFamily == null && selection.hasSelection,
            onPick = { onCommand(FormatCommand.SetMark(Mark.FontFamily(it))) },
            onSetDefault = { onSetDefault(Mark.FontFamily(it)) },
        )
        FontSizePicker(
            current = selection.fontSize,
            default = defaults.fontSize,
            mixed = selection.fontSize == null && selection.hasSelection,
            onPick = { onCommand(FormatCommand.SetMark(Mark.FontSize(it))) },
            onSetDefault = { onSetDefault(Mark.FontSize(it)) },
        )

        Divider()

        RibbonButton(MaterialSymbols.FormatBold, stringResource(R.string.ribbon_bold), selection.has(Mark.Bold)) {
            onCommand(FormatCommand.ToggleMark(Mark.Bold))
        }
        RibbonButton(MaterialSymbols.FormatItalic, stringResource(R.string.ribbon_italic), selection.has(Mark.Italic)) {
            onCommand(FormatCommand.ToggleMark(Mark.Italic))
        }
        RibbonButton(MaterialSymbols.FormatUnderlined, stringResource(R.string.ribbon_underline), selection.has(Mark.Underline)) {
            onCommand(FormatCommand.ToggleMark(Mark.Underline))
        }
        RibbonButton(MaterialSymbols.FormatStrikethrough, stringResource(R.string.ribbon_strikethrough), selection.has(Mark.Strikethrough)) {
            onCommand(FormatCommand.ToggleMark(Mark.Strikethrough))
        }

        FontColorButton(
            palette = palette,
            current = selection.textColor,
            onPick = { onCommand(FormatCommand.SetMark(Mark.TextColor(it))) },
            onClear = { onCommand(FormatCommand.ClearMark(Mark.TextColor(0))) },
            onAddColor = onAddColor,
        )
        HighlightButton(
            current = selection.highlight,
            ink = highlightInk,
            onInkChange = onHighlightInk,
            onPick = { onCommand(FormatCommand.SetMark(Mark.Highlight(it))) },
            onClear = { onCommand(FormatCommand.ClearMark(Mark.Highlight(0))) },
        )

        TwoToneRibbonButton({ it.subscript }, stringResource(R.string.ribbon_subscript), selection.has(Mark.Subscript)) {
            onCommand(FormatCommand.ToggleMark(Mark.Subscript))
        }
        TwoToneRibbonButton({ it.superscript }, stringResource(R.string.ribbon_superscript), selection.has(Mark.Superscript)) {
            onCommand(FormatCommand.ToggleMark(Mark.Superscript))
        }
        RibbonButton(MaterialSymbols.FormatClear, stringResource(R.string.ribbon_clear_formatting)) {
            onCommand(FormatCommand.ClearFormatting)
        }

        Divider()

        TwoToneRibbonButton(
            { it.bulletList },
            stringResource(R.string.ribbon_bulleted_list),
            selection.blockType == BlockType.Bullet,
        ) { onCommand(FormatCommand.SetBlockType(BlockType.Bullet)) }
        TwoToneRibbonButton(
            { it.numberedList },
            stringResource(R.string.ribbon_numbered_list),
            selection.blockType == BlockType.Numbered,
        ) { onCommand(FormatCommand.SetBlockType(BlockType.Numbered)) }
        TwoToneRibbonButton(
            { it.todoList },
            stringResource(R.string.ribbon_todo_list),
            selection.blockType == BlockType.Todo,
        ) { onCommand(FormatCommand.SetBlockType(BlockType.Todo)) }

        RibbonButton(MaterialSymbols.FormatIndentDecrease, stringResource(R.string.ribbon_decrease_indent)) {
            onCommand(FormatCommand.Indent(-1))
        }
        RibbonButton(MaterialSymbols.FormatIndentIncrease, stringResource(R.string.ribbon_increase_indent)) {
            onCommand(FormatCommand.Indent(1))
        }

        Divider()

        RibbonButton(
            MaterialSymbols.FormatAlignLeft,
            stringResource(R.string.ribbon_align_left),
            selection.align == Align.Start,
        ) { onCommand(FormatCommand.SetAlign(Align.Start)) }
        RibbonButton(
            MaterialSymbols.FormatAlignCenter,
            stringResource(R.string.ribbon_align_center),
            selection.align == Align.Center,
        ) { onCommand(FormatCommand.SetAlign(Align.Center)) }
        RibbonButton(
            MaterialSymbols.FormatAlignRight,
            stringResource(R.string.ribbon_align_right),
            selection.align == Align.End,
        ) { onCommand(FormatCommand.SetAlign(Align.End)) }
        LineSpacingPicker(selection.lineSpacing) { onCommand(FormatCommand.SetLineSpacing(it)) }

        Divider()

        StylesPicker(selection.blockType) { onCommand(FormatCommand.SetBlockType(it)) }

        Divider()

        LinkButton(
            enabled = pageOpen && selection.editorFocused,
            selection = selection,
            onRetainTarget = { onCommand(FormatCommand.RetainInlineTarget) },
            onReleaseTarget = { onCommand(FormatCommand.ReleaseInlineTarget) },
            onSubmit = { label, url -> onCommand(FormatCommand.InsertLink(label, url)) },
        )

        PictureButton(enabled = pageOpen, onPick = onInsertPicture)


    }
}

@Composable
private fun PictureButton(enabled: Boolean, onPick: (PictureSource) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // The photo is taken by whichever camera app is installed, so there is no camera of our own to
    // check for — only whether the device has one at all.
    val hasCamera = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }
    val entries = buildList {
        add(Triple(PictureSource.Device, stringResource(R.string.ribbon_picture_device), HomeTags.PICTURE_DEVICE))
        add(Triple(PictureSource.Online, stringResource(R.string.ribbon_picture_online), HomeTags.PICTURE_ONLINE))
        if (hasCamera) add(Triple(PictureSource.Camera, stringResource(R.string.ribbon_picture_camera), HomeTags.PICTURE_CAMERA))
    }
    Box(Modifier.testTag(HomeTags.PICTURE)) {
        RibbonButton(
            MaterialSymbols.Image,
            stringResource(R.string.ribbon_picture),
            active = open,
            enabled = enabled,
            dropdown = true,
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            entries.forEach { (source, label, tag) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = {
                        Icon(
                            imageVector = when (source) {
                                PictureSource.Device -> MaterialSymbols.PhotoLibrary
                                PictureSource.Online -> MaterialSymbols.ImageSearch
                                PictureSource.Camera -> MaterialSymbols.PhotoCamera
                            },
                            contentDescription = null,
                        )
                    },
                    onClick = {
                        open = false
                        onPick(source)
                    },
                    modifier = Modifier.testTag(tag),
                )
            }
        }
    }
}

@Composable
private fun LinkButton(
    enabled: Boolean,
    selection: SelectionState,
    onRetainTarget: () -> Unit,
    onReleaseTarget: () -> Unit,
    onSubmit: (String, String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var label by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }

    DisposableEffect(expanded) {
        onDispose { if (expanded) onReleaseTarget() }
    }

    Box {
        RibbonButton(
            icon = MaterialSymbols.Link,
            label = stringResource(R.string.ribbon_link),
            active = expanded,
            enabled = enabled || expanded,
            modifier = Modifier.testTag("insert-link"),
            onClick = {
                label = selection.linkText
                address = selection.linkUrl.orEmpty()
                onRetainTarget()
                expanded = true
            },
        )
        FloatingSettingsPanel(
            expanded = expanded,
            onDismissRequest = {
                expanded = false
            },
            title = stringResource(if (selection.linkUrl == null) R.string.ribbon_link_insert else R.string.ribbon_link_edit),
        ) {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text(stringResource(R.string.ribbon_link_text)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("link-text"),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text(stringResource(R.string.ribbon_link_address)) },
                singleLine = true,
                isError = address.isNotBlank() && normalizedLinkUrl(address) == null,
                supportingText = { Text(stringResource(R.string.ribbon_link_address_example)) },
                modifier = Modifier.fillMaxWidth().testTag("link-address"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PopupDismissButton(onClick = {
                    expanded = false
                }) { Text(stringResource(R.string.ribbon_link_cancel)) }
                Spacer(Modifier.width(8.dp))
                PopupConfirmButton(
                    enabled = normalizedLinkUrl(address) != null,
                    onClick = {
                        val url = normalizedLinkUrl(address) ?: return@PopupConfirmButton
                        onSubmit(label.ifBlank { url }, url)
                        expanded = false
                    },
                    modifier = Modifier.testTag("link-submit"),
                ) { Text(stringResource(R.string.ribbon_link_apply)) }
            }
        }
    }
}

@Composable
internal fun RibbonButton(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    /** Renders the button without wiring it up — see [RibbonCommand] for why that beats hiding it. */
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    /** Marks a button that opens a menu rather than acting — see [RibbonButtonSlot]. */
    dropdown: Boolean = false,
    onClick: () -> Unit,
) {
    RibbonButtonSlot(label, active, onClick, enabled, modifier, dropdown) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * A ribbon control that spells out what it does.
 *
 * The View tab's controls are labelled in the reference where Home's are not, and for good reason:
 * "Paper" and "Paper Size" have no glyph anyone would recognise cold, while bold and italic do.
 *
 * [enabled] renders the control without wiring it up. That is the honest way to show a button whose
 * feature is not built — it holds its place in the layout and plainly does not work, rather than
 * accepting a tap and doing nothing.
 */
@Composable
internal fun RibbonCommand(
    label: String,
    onClick: () -> Unit,
    active: Boolean = false,
    enabled: Boolean = true,
    dropdown: Boolean = false,
    icon: @Composable (active: Boolean) -> Unit,
) {
    val background = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    Row(
        modifier = Modifier
            .padding(horizontal = 1.dp)
            .height(32.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon(active)
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
        )
        if (dropdown) {
            Icon(
                imageVector = MaterialSymbols.ArrowDropDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

internal const val DISABLED_ALPHA = 0.42f

/**
 * A ribbon button whose icon carries its own colours.
 *
 * The glyph is picked from a pre-built set rather than passed in directly, because a two-tone
 * icon cannot be recoloured by `tint` — the pressed state needs a different neutral, which means a
 * different vector. `tint` is [Color.Unspecified] here so Compose applies no colour filter at all;
 * anything else would flatten both paths to one colour and undo the point of the icon.
 */
@Composable
internal fun TwoToneRibbonButton(
    glyph: (AppIcons) -> ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val icons = LocalRibbonIcons.current
    RibbonButtonSlot(label, active, onClick) {
        Icon(
            imageVector = glyph(if (active) icons.active else icons.idle),
            contentDescription = label,
            tint = Color.Unspecified,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** The pressed-state chrome shared by both button flavours, with [label] shown on hover. */
@Composable
internal fun RibbonButtonSlot(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    /**
     * Adds the same small triangle [RibbonCommand] and the Styles picker carry, so an icon that
     * opens a menu reads differently from one that acts the moment it is pressed. The slot widens
     * to fit it rather than shrinking the icon.
     */
    dropdown: Boolean = false,
    icon: @Composable () -> Unit,
) {
    val background = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    HoverLabel(label) {
        Box(
            modifier = modifier
                .padding(horizontal = 1.dp)
                .then(if (dropdown) Modifier.height(32.dp) else Modifier.size(32.dp))
                .clip(RoundedCornerShape(4.dp))
                .background(background)
                .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
                .alpha(if (enabled) 1f else DISABLED_ALPHA),
            contentAlignment = Alignment.Center,
        ) {
            if (dropdown) {
                Row(
                    modifier = Modifier.padding(start = 7.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    icon()
                    Icon(
                        imageVector = MaterialSymbols.ArrowDropDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else {
                icon()
            }
        }
    }
}

/** How long a pen has to rest over a button before its name appears — the platform's own delay. */
private const val HOVER_LABEL_DELAY_MS = 500L

/**
 * Names an icon-only control while a stylus or mouse hovers over it.
 *
 * Material's [TooltipBox] reacts to mouse hover only, and to a long press — which on the Draw tab
 * already means "open this tool's settings". So its own input is switched off and hover drives it
 * instead, which a stylus reports the same way a mouse does.
 *
 * The delay is what keeps the ribbon quiet while a pen merely crosses it on the way to the page.
 * Putting the pen down ends the hover, so a tap never leaves a label behind.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HoverLabel(label: String, content: @Composable () -> Unit) {
    val state = rememberTooltipState()
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    LaunchedEffect(hovered) {
        if (hovered) {
            delay(HOVER_LABEL_DELAY_MS)
            // UserInput priority holds it open with no timeout; leaving cancels this and hides it.
            state.show(MutatePriority.UserInput)
        }
    }
    TooltipBox(
        // Below, because the ribbon is the top of the window.
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
            TooltipAnchorPosition.Below,
        ),
        tooltip = { PlainTooltip { Text(label) } },
        state = state,
        modifier = Modifier.hoverable(hover),
        enableUserInput = false,
        content = content,
    )
}

@Composable
internal fun Divider() {
    Box(
        Modifier
            .padding(horizontal = 6.dp)
            .width(1.dp)
            .height(22.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
private fun FontFamilyPicker(
    current: String?,
    default: String,
    mixed: Boolean,
    onPick: (String) -> Unit,
    onSetDefault: (String) -> Unit,
) {
    val shown = if (mixed) null else current ?: default
    DefaultableCombo(
        text = shown?.let(FontRegistry::displayName).orEmpty(),
        minWidth = 148.dp,
        tag = FontTags.FAMILY,
        onSetDefault = { shown?.let(onSetDefault) },
        hint = stringResource(R.string.ribbon_font_hint),
    ) { dismiss ->
        FONT_FAMILIES.forEach { family ->
            MenuRow(
                label = family.displayName,
                isDefault = family.id == default,
                onClick = {
                    dismiss()
                    onPick(family.id)
                },
                onLongClick = { dismiss(); onSetDefault(family.id) },
            )
        }
    }
}

@Composable
private fun FontSizePicker(
    current: Int?,
    default: Int,
    mixed: Boolean,
    onPick: (Int) -> Unit,
    onSetDefault: (Int) -> Unit,
) {
    // What the box reads, and so what holding it promotes: the size at the caret, or the default
    // where there is no caret to describe, or nothing at all where a selection mixes sizes.
    val shown = if (mixed) null else current ?: default
    DefaultableCombo(
        text = shown?.toString().orEmpty(),
        minWidth = 58.dp,
        tag = FontTags.SIZE,
        onSetDefault = { shown?.let(onSetDefault) },
        hint = stringResource(R.string.ribbon_font_size_hint),
    ) { dismiss ->
        FONT_SIZES.forEach { size ->
            MenuRow(
                label = "$size",
                isDefault = size == default,
                onClick = {
                    dismiss()
                    onPick(size)
                },
                onLongClick = { dismiss(); onSetDefault(size) },
            )
        }
    }
}

/**
 * A menu entry that a tap picks and a hold makes the default.
 *
 * Hand-rolled rather than a [DropdownMenuItem] because that owns its own click handling: a
 * `combinedClickable` wrapped around one never sees the gesture, since the inner handler consumes
 * it first. The metrics are Material's own, so the two are indistinguishable on screen.
 *
 * Holding deliberately leaves the menu open. The tag moving onto the entry under the finger is the
 * confirmation, and closing the menu would hide the one thing that says it worked.
 *
 * [leadingIcon] sits where a [DropdownMenuItem]'s would, 12dp before the label.
 */
@Composable
internal fun MenuRow(
    label: String,
    isDefault: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minWidth = 112.dp, minHeight = 48.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = stringResource(R.string.ribbon_make_default),
            )
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(12.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (isDefault) {
            Spacer(Modifier.width(16.dp))
            DefaultTag()
        }
    }
}

/**
 * A combo showing [text], which holding makes the default.
 *
 * Long-press is the gesture because picking is not: choosing a size to write the next sentence in
 * used to move the default too, so a passing choice quietly changed what every later page opened in.
 *
 * What is promoted is exactly [text]. Blank means a selection mixing several values, which has no
 * one answer to show and none to set.
 *
 * A long press has no result of its own to see, so the border takes the accent colour for a moment
 * to say it landed. The menu carries the same fact permanently, tagging the current default.
 */
@Composable
private fun DefaultableCombo(
    text: String,
    minWidth: androidx.compose.ui.unit.Dp,
    tag: String,
    onSetDefault: () -> Unit,
    hint: String,
    items: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    LaunchedEffect(confirming) {
        if (confirming) {
            delay(CONFIRM_FLASH_MS)
            confirming = false
        }
    }
    val border by animateColorAsState(
        targetValue = if (confirming) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outline
        },
        label = "combo-border",
    )

    Box {
        ComboBox(
            text = text,
            minWidth = minWidth,
            modifier = Modifier.testTag(tag),
            borderColor = border,
            onClick = { open = true },
            onLongClick = {
                // Holding promotes whatever is on screen, whether that came from the caret or is
                // the default already standing in for one. Gating on there being a caret instead
                // meant the box could show a number that holding it would not set. An empty box is
                // a selection mixing values: no one number, and none shown to promote.
                if (text.isNotBlank()) {
                    confirming = true
                    onSetDefault()
                }
            },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DefaultHint(hint)
            HorizontalDivider()
            items { open = false }
        }
    }
}

/**
 * Teaches the hold in a menu of [MenuRow]s.
 *
 * Heads the menu rather than closing it: the size list is long enough to scroll, and a footer
 * teaching a gesture nobody knows about would sit below the fold unread.
 */
@Composable
internal fun DefaultHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** Marks the entry new writing starts with, so the setting is visible rather than remembered. */
@Composable
private fun DefaultTag() {
    Text(
        text = stringResource(R.string.ribbon_default),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
internal fun ComboBox(
    text: String,
    minWidth: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outline,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .padding(horizontal = 2.dp)
            // Floors, not a fixed size: at a large system font size the text outgrows them, and a
            // fixed box cut the text off mid-word and squeezed the arrow out.
            .widthIn(min = minWidth)
            .heightIn(min = 28.dp)
            .clip(RoundedCornerShape(4.dp))
            .border(1.dp, borderColor, RoundedCornerShape(4.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Icon(
            imageVector = MaterialSymbols.ArrowDropDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * Font colour: the Draw tab's ink row and wheel, under an icon that shows the colour applied.
 *
 * The same row rather than a text palette of its own, so a colour mixed for a pen is there for text
 * and the reverse. There is no "None" entry, because the automatic swatch is it: the one that
 * stands for black on a light page and white on a dark one clears the colour, so the text follows
 * the theme the way an automatic pen does, and it is the swatch ringed when text has no colour.
 */
@Composable
internal fun FontColorButton(
    palette: List<Int>,
    current: Int?,
    onPick: (Int) -> Unit,
    onClear: () -> Unit,
    onAddColor: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.ribbon_font_color)
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant
    val swatch = current?.let(::Color) ?: neutral
    val icon = remember(neutral, swatch) { fontColorGlyph(neutral, swatch) }
    val automaticInk = automaticInkFor(LocalCanvasColors.current.isDark)
    Box(Modifier.testTag(HomeTags.FONT_COLOR)) {
        RibbonButtonSlot(label = label, active = open, onClick = { open = true }) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color.Unspecified,
                modifier = Modifier.size(20.dp),
            )
        }
        FloatingSettingsPanel(
            expanded = open,
            onDismissRequest = { open = false },
            title = label,
        ) {
            ColorSwatches(
                palette = palette,
                current = current ?: automaticInk,
                onPick = { if (it == automaticInk) onClear() else onPick(it) },
                onAddColor = onAddColor,
                colorTag = HomeTags::fontColor,
                customTag = HomeTags.FONT_COLOR_CUSTOM,
                onChosen = { open = false },
            )
        }
    }
}

/**
 * Highlight: a split button whose marker toggles [ink] and whose arrow picks it.
 *
 * Pressing the marker is a toggle against what the text already carries: text without that ink
 * gets it, text that has it loses it, and text marked in another colour is switched to it. A
 * selection only partly highlighted counts as not having it, so the press covers all of it. The
 * swatches follow the same rule — the ringed one takes the highlight off — and the one picked
 * becomes the ink. That ink is text's own: the inks are the Draw highlighter's, but its colour is
 * not, so marking text in one colour leaves the pen drawing in another.
 *
 * No wheel, for the reason the highlighter has none — a colour off it is one drag from an opaque
 * block over the text it was meant to mark. The icon is the same tinted marker as Draw's, drawn
 * opaque so the lighter inks stay visible against the ribbon.
 */
@Composable
internal fun HighlightButton(
    current: Int?,
    ink: Int,
    onPick: (Int) -> Unit,
    onClear: () -> Unit,
    onInkChange: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.ribbon_highlight)
    val colorsLabel = stringResource(R.string.ribbon_highlight_colors)
    val on = current == ink
    fun toggle(argb: Int) = if (current == argb) onClear() else onPick(argb)
    Box {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RibbonButtonSlot(
                label = label,
                active = on,
                onClick = { toggle(ink) },
                modifier = Modifier.testTag(HomeTags.HIGHLIGHT).semantics { selected = on },
            ) {
                Icon(
                    imageVector = MaterialSymbols.StylusHighlighter,
                    contentDescription = label,
                    tint = Color(ink).copy(alpha = 1f),
                    modifier = Modifier.size(19.dp).rotate(180f),
                )
            }
            HoverLabel(colorsLabel) {
                Box(
                    modifier = Modifier
                        .testTag(HomeTags.HIGHLIGHT_COLORS)
                        .height(32.dp)
                        .width(18.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (open) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        )
                        .clickable(onClickLabel = colorsLabel) { open = true }
                        .semantics { contentDescription = colorsLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = MaterialSymbols.ArrowDropDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        FloatingSettingsPanel(
            expanded = open,
            onDismissRequest = { open = false },
            title = label,
        ) {
            HighlighterSwatches(current = current, colorTag = HomeTags::highlight) {
                open = false
                onInkChange(it)
                toggle(it)
            }
            Spacer(Modifier.height(10.dp))
            NoColorEntry(
                label = stringResource(R.string.ribbon_color_none),
                selected = current == null || current == 0,
                tag = HomeTags.HIGHLIGHT_NONE,
                onClick = {
                    open = false
                    onClear()
                },
            )
        }
    }
}

/** The spacings the Line spacing menu offers, as word processors do: multiples of a single line. */
private val LINE_SPACINGS = listOf(1f, 1.15f, 1.5f, 2f, 2.5f, 3f)

/** Line spacing for the paragraphs in the selection, ticking [current]. */
@Composable
internal fun LineSpacingPicker(current: Float, onPick: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val format = remember {
        NumberFormat.getNumberInstance().apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 2
        }
    }
    Box(Modifier.testTag(HomeTags.LINE_SPACING)) {
        RibbonButton(
            MaterialSymbols.FormatLineSpacing,
            stringResource(R.string.ribbon_line_spacing),
            active = open,
            dropdown = true,
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            LINE_SPACINGS.forEach { spacing ->
                val chosen = spacing == current
                DropdownMenuItem(
                    text = { Text(format.format(spacing.toDouble())) },
                    leadingIcon = {
                        if (chosen) {
                            Icon(
                                MaterialSymbols.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            Spacer(Modifier.size(18.dp))
                        }
                    },
                    onClick = {
                        open = false
                        onPick(spacing)
                    },
                    modifier = Modifier
                        .testTag(HomeTags.lineSpacing(spacing))
                        .semantics { selected = chosen },
                )
            }
        }
    }
}

@Composable
private fun StylesPicker(current: BlockType, onPick: (BlockType) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val styles = listOf(
        BlockType.Paragraph to stringResource(R.string.ribbon_style_normal),
        BlockType.Heading1 to stringResource(R.string.ribbon_style_heading_1),
        BlockType.Heading2 to stringResource(R.string.ribbon_style_heading_2),
        BlockType.Heading3 to stringResource(R.string.ribbon_style_heading_3),
        BlockType.Quote to stringResource(R.string.ribbon_style_quote),
        BlockType.Code to stringResource(R.string.ribbon_style_code),
    )
    Box {
        Row(
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(4.dp))
                .clickable { open = true }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = LocalRibbonIcons.current.idle.styles,
                contentDescription = null,
                tint = Color.Unspecified,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                // Names the control, not the selection, while the selection carries no style —
                // plain text is the default state, so reading "Normal" back is noise. The menu
                // still offers "Normal" as the way to clear a heading.
                text = when (current) {
                    BlockType.Paragraph -> null
                    else -> styles.firstOrNull { it.first == current }?.second
                } ?: stringResource(R.string.ribbon_styles),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Icon(
                imageVector = MaterialSymbols.ArrowDropDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            styles.forEach { (type, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        open = false
                        onPick(type)
                    },
                )
            }
        }
    }
}
