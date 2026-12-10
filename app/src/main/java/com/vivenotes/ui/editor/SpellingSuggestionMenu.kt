package com.vivenotes.ui.editor

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.vivenotes.R
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

@Composable
internal fun SpellingSuggestionMenu(
    choices: List<String>?,
    onDismiss: () -> Unit,
    onChoose: (String) -> Unit,
    onIgnore: () -> Unit,
    onAdd: () -> Unit,
) {
    val window = LocalActivity.current?.window
    val maxWidth = (LocalWindowInfo.current.containerDpSize.width - 8.dp).coerceAtLeast(1.dp)
    val gap = with(LocalDensity.current) { 4.dp.roundToPx() }
    var bounds by remember { mutableStateOf(IntRect.Zero) }
    val position = remember(gap) { SpellingMenuPosition(gap) { bounds = it } }
    Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val backdrop by produceState<ImageBitmap?>(null, window, bounds) {
            value = null
            if (window != null && !bounds.isEmpty) value = copyMenuBackdrop(window, bounds)
        }
        val colors = MaterialTheme.colorScheme
        SpellingSurface(
            modifier = Modifier.widthIn(max = maxWidth),
            hasBackdrop = backdrop != null,
            backdrop = {
                backdrop?.let { Image(it, contentDescription = null, contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize()) }
            },
        ) {
            val actionColors = ButtonDefaults.textButtonColors(contentColor = colors.onSurface)
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (choices == null) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        CircularWavyProgressIndicator(Modifier.size(24.dp))
                    }
                }
                choices.orEmpty().forEach { choice ->
                    TextButton(onClick = { onChoose(choice) }, colors = actionColors) {
                        Text(choice, maxLines = 1)
                    }
                }
                if (choices == null || choices.isNotEmpty()) {
                    VerticalDivider(Modifier.padding(horizontal = 4.dp).height(24.dp))
                }
                TextButton(onClick = onIgnore, colors = actionColors) {
                    Text(stringResource(R.string.spelling_ignore), maxLines = 1)
                }
                TextButton(onClick = onAdd, colors = actionColors) {
                    Text(stringResource(R.string.spelling_add), maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun SpellingSurface(
    modifier: Modifier = Modifier,
    hasBackdrop: Boolean,
    backdrop: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier = modifier, shape = MaterialTheme.shapes.large, color = Color.Transparent,
        contentColor = colors.onSurface, border = BorderStroke(Dp.Hairline, colors.outlineVariant),
        shadowElevation = 3.dp) {
        Box {
            if (hasBackdrop) {
                // Blur the page beneath the spelling controls.
                Box(Modifier.matchParentSize().blur(12.dp)) { backdrop() }
            }
            // Background tint shared by the suggestions and the selected spelling.
            Box(Modifier.background(colors.surfaceContainerHigh.copy(alpha = if (hasBackdrop) 0.70f else 0.80f))) {
                content()
            }
        }
    }
}

private class SpellingMenuPosition(
    private val gap: Int,
    private val onPositioned: (IntRect) -> Unit,
) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                                   popupContentSize: IntSize): IntOffset {
        val above = anchorBounds.top - gap - popupContentSize.height
        val offset = IntOffset(
            (anchorBounds.center.x - popupContentSize.width / 2)
                .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            (if (above >= 0) above else anchorBounds.bottom + gap)
                .coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
        onPositioned(IntRect(offset, popupContentSize))
        return offset
    }
}

// The popup is a separate window. Sample only the patch of the editor beneath it, at quarter
// resolution on each axis. Its labels and buttons are drawn over the blurred sample.
private suspend fun copyMenuBackdrop(window: Window, bounds: IntRect): ImageBitmap? {
    val source = Rect(bounds.left, bounds.top, bounds.right, bounds.bottom)
    val bitmap = Bitmap.createBitmap((source.width() / 4).coerceAtLeast(1),
        (source.height() / 4).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    return suspendCancellableCoroutine { result ->
        try {
            PixelCopy.request(window, source, bitmap, { status ->
                result.resume(if (status == PixelCopy.SUCCESS) bitmap.asImageBitmap() else null)
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            // The editor window can lose its surface while the activity is closing.
            result.resume(null)
        }
    }
}
