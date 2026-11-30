package com.vivenotes.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * The frame every alert-style pop-up uses: Material's [AlertDialog] on [PopupColors.container].
 *
 * The slots are [AlertDialog]'s own. Put a [PopupConfirmButton] in [confirmButton] and a
 * [PopupDismissButton] in [dismissButton], and group related content in a [PopupCard].
 */
@Composable
fun PopupDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        containerColor = LocalPopupColors.current.container,
        // In the dark scheme the container is `surface` itself, which elevation would tint.
        tonalElevation = 0.dp,
        properties = properties,
    )
}

/**
 * The button that does what the pop-up asks: a tonal fill inside an accent border.
 *
 * [destructive] trades the azure for the scheme's error colours, for an action that cannot be taken
 * back.
 */
@Composable
fun PopupConfirmButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val fill = if (destructive) scheme.errorContainer else scheme.primaryContainer
    val ink = if (destructive) scheme.onErrorContainer else scheme.onPrimaryContainer
    val edge = if (destructive) scheme.error else scheme.primary
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = ink),
        border = BorderStroke(BUTTON_BORDER, if (enabled) edge else scheme.onSurface.copy(alpha = DISABLED_BORDER_ALPHA)),
        content = content,
    )
}

/** The way out of a pop-up: a neutral fill inside an outline, quieter than [PopupConfirmButton]. */
@Composable
fun PopupDismissButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = scheme.surfaceVariant,
            contentColor = scheme.onSurface,
            disabledContainerColor = scheme.onSurface.copy(alpha = DISABLED_FILL_ALPHA),
        ),
        border = BorderStroke(
            BUTTON_BORDER,
            if (enabled) scheme.outline else scheme.onSurface.copy(alpha = DISABLED_BORDER_ALPHA),
        ),
        content = content,
    )
}

/** A group of related content inside a pop-up, on [PopupColors.card]. */
@Composable
fun PopupCard(
    modifier: Modifier = Modifier,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = LocalPopupColors.current.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(CARD_PADDING),
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
            content = content,
        )
    }
}

private val BUTTON_BORDER = 1.dp
private val CARD_PADDING = 16.dp

/** Material's own disabled alphas: 12% for an outline, 10% for a filled container. */
private const val DISABLED_BORDER_ALPHA = 0.12f
private const val DISABLED_FILL_ALPHA = 0.10f
