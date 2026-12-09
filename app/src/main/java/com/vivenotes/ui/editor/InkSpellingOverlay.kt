package com.vivenotes.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.vivenotes.R
import com.vivenotes.data.SpellingChoice
import com.vivenotes.data.SpellingIssue
import com.vivenotes.ink.InkPoint
import kotlin.math.abs

internal fun List<SpellingIssue>.at(point: InkPoint, slop: Float): SpellingIssue? =
    filter { issue ->
        val w = issue.word
        point.x in w.left - slop..w.right + slop && point.y in w.top - slop..w.bottom + slop
    }.minByOrNull { issue ->
        val w = issue.word
        abs(point.x - point.x.coerceIn(w.left, w.right)) + abs(point.y - point.y.coerceIn(w.top, w.bottom))
    }

@Composable
internal fun InkSpellingOverlay(
    issues: List<SpellingIssue>,
    selected: SpellingIssue?,
    onSelect: (SpellingIssue?) -> Unit,
    suggestions: suspend (SpellingIssue) -> List<SpellingChoice>,
    correct: (SpellingIssue, String) -> Unit,
    dismiss: (SpellingIssue, Boolean) -> Unit,
    directTaps: Boolean,
    zoom: Float,
    density: Float,
    modifier: Modifier,
) {
    if (issues.isEmpty()) return
    val red = MaterialTheme.colorScheme.error
    Box(modifier) {
        issues.forEach { issue ->
            key(issue) {
                val w = issue.word
                val label = stringResource(R.string.spelling_word, w.text)
                val action = if (directTaps) Modifier.clickable { onSelect(issue) } else Modifier.semantics {
                    onClick { onSelect(issue); true }
                }
                Box(Modifier
                    .overPageRect(w.left, w.top, w.right, w.bottom + 5f / zoom, density)
                    .then(action)
                    .semantics { contentDescription = label }
                    .drawBehind {
                        val step = 3.dp.toPx() / zoom
                        val y = size.height - step
                        val path = Path().apply {
                            moveTo(0f, y)
                            var x = 0f
                            var amplitude = step * 0.7f
                            while (x < size.width) {
                                val end = (x + step).coerceAtMost(size.width)
                                quadraticTo((x + end) / 2, y + amplitude, end, y)
                                x = end
                                amplitude = -amplitude
                            }
                        }
                        drawPath(path, red, style = Stroke(width = 1.4.dp.toPx() / zoom))
                    }
                ) {
                    if (issue == selected) {
                        Popup(position, onDismissRequest = { onSelect(null) },
                            properties = PopupProperties(focusable = true)) {
                            val choices by produceState<List<SpellingChoice>?>(null, issue) {
                                value = suggestions(issue)
                            }
                            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp, shadowElevation = 4.dp) {
                                Column(Modifier.widthIn(min = 180.dp, max = 280.dp).heightIn(max = 360.dp)
                                    .verticalScroll(rememberScrollState())) {
                                    Text(label, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.labelMedium)
                                    if (choices == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                                    choices.orEmpty().forEach { choice ->
                                        DropdownMenuItem(text = { Text(choice.text) }, enabled = choice.canReplace,
                                            onClick = { onSelect(null); correct(issue, choice.text) })
                                    }
                                    if (choices.orEmpty().any { !it.canReplace }) {
                                        Text(stringResource(R.string.spelling_rewrite), Modifier.padding(horizontal = 12.dp),
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    DropdownMenuItem(text = { Text(stringResource(R.string.spelling_ignore)) },
                                        onClick = { onSelect(null); dismiss(issue, false) })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.spelling_add)) },
                                        onClick = { onSelect(null); dismiss(issue, true) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val position = object : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                                   popupContentSize: IntSize): IntOffset {
        val above = anchorBounds.top - popupContentSize.height
        return IntOffset(
            (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            (if (above >= 0) above else anchorBounds.bottom).coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}
