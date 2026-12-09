package com.vivenotes.ui.editor

import android.graphics.Matrix
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.vivenotes.R
import com.vivenotes.ai.InkWord
import com.vivenotes.data.SpellingIssue
import com.vivenotes.ink.InkPoint
import com.vivenotes.ui.icons.MaterialSymbols
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class SpellingGuide(val word: InkWord, val suggestion: String)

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
    suggestions: suspend (SpellingIssue) -> List<String>,
    onShowGuide: (SpellingGuide) -> Unit,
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
                            val choices by produceState<List<String>?>(null, issue) {
                                value = suggestions(issue)
                            }
                            Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 3.dp, shadowElevation = 4.dp) {
                                Column(Modifier.widthIn(min = 180.dp, max = 280.dp).heightIn(max = 360.dp)
                                    .verticalScroll(rememberScrollState())) {
                                    Text(label, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.labelMedium)
                                    if (choices == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                                    choices.orEmpty().forEach { choice ->
                                        DropdownMenuItem(text = { Text(choice) }, onClick = {
                                            onSelect(null)
                                            onShowGuide(SpellingGuide(w, choice))
                                        })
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

/** A viewport overlay anchored to the original word, even during erasure and re-recognition. */
@Composable
internal fun SpellingGuideBubble(guide: SpellingGuide, pageToView: () -> Matrix, onDismiss: () -> Unit) {
    val opacity = remember(guide) { Animatable(0f) }
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(opacity) { opacity.animateTo(1f, fade) }
    Layout(modifier = Modifier.fillMaxSize(), content = {
        Surface(
            modifier = Modifier.graphicsLayer { alpha = opacity.value },
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.secondaryContainer,
            shadowElevation = 3.dp,
        ) {
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(guide.suggestion, Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = onDismiss) {
                    Icon(MaterialSymbols.Close, contentDescription = stringResource(R.string.spelling_dismiss_guide))
                }
            }
        }
    }) { children, constraints ->
        val bubble = children.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val gap = 6.dp.roundToPx()
        layout(width, height) {
            val w = guide.word
            val bounds = RectF(w.left, w.top, w.right, w.bottom)
            pageToView().mapRect(bounds)
            if (bounds.intersects(0f, 0f, width.toFloat(), height.toFloat())) {
                val x = bounds.centerX().roundToInt() - bubble.width / 2
                val above = bounds.top.roundToInt() - gap - bubble.height
                val y = if (above >= 0) above else bounds.bottom.roundToInt() + gap
                bubble.place(x.coerceIn(0, width - bubble.width), y.coerceIn(0, height - bubble.height))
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
