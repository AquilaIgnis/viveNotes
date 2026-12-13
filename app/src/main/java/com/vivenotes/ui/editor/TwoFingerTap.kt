package com.vivenotes.ui.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed

/**
 * Two fingers tapped twice on the page.
 *
 * On the [PointerEventPass.Initial] pass of the pane's outermost node, beside [detectPinchZoom] and
 * for the same reason: everything on the page owns the whole pointer, and only an ancestor is sure
 * to hear a gesture before them. Mounted after the pinch, so a pinch that has started — it consumes
 * every finger from then on — reads here as somebody else's gesture.
 *
 * The gesture is claimed when the second finger lands, by consuming that finger's down. That alone
 * tells every child to let go: a tap detector gives up on any consumed change, and a View fed
 * through `pointerInteropFilter` is sent a cancel. So the first finger's ink, the tap that would open
 * a text container and the double tap that offers paste all stand down. The first finger is left
 * alone, which is all the pinch needs.
 *
 * Fingers only. A pen with a palm beside it is two pointers too, and claiming that would cancel the
 * pen's stroke.
 *
 * A tap is two fingers that land, stay within touch slop and are both lifted within the long-press
 * timeout, with no third. Two taps, the second starting within the double-tap timeout of the first
 * one's lift, are the gesture. A single two-finger tap does nothing.
 */
internal suspend fun PointerInputScope.detectTwoFingerDoubleTap(onDoubleTap: () -> Unit) {
    // When the last two-finger tap lifted, while a second one can still follow it.
    var lastTapUp: Long? = null
    awaitEachGesture {
        val startedAt = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            .uptimeMillis
        var tap = true
        val origins = HashMap<PointerId, Offset>()
        var liftedAt = startedAt
        // The event the first finger landed in goes through the same steps, since a second finger
        // can land in it too.
        var event = currentEvent

        while (true) {
            // Asked before this claims anything, so the only consumer it can see is one ahead of it:
            // the ruler, holding a gesture that began on it, or the pinch once it is zooming.
            if (event.changes.any { it.isConsumed }) tap = false
            event.changes.forEach { change ->
                if (change.changedToDownIgnoreConsumed()) {
                    origins[change.id] = change.position
                    if (change.type != PointerType.Touch) tap = false
                }
                val origin = origins[change.id] ?: return@forEach
                if (change.pressed && (change.position - origin).getDistance() > viewConfiguration.touchSlop) {
                    tap = false
                }
            }
            if (origins.size > 2) tap = false
            val pressed = event.changes.count { it.pressed }
            if (tap && pressed == 2) {
                event.changes.forEach { if (it.changedToDownIgnoreConsumed()) it.consume() }
            }
            if (pressed == 0) {
                liftedAt = event.changes.maxOf { it.uptimeMillis }
                break
            }
            event = awaitPointerEvent(PointerEventPass.Initial)
        }

        val isTap = tap && origins.size == 2 &&
            liftedAt - startedAt <= viewConfiguration.longPressTimeoutMillis
        val previous = lastTapUp
        lastTapUp = when {
            !isTap -> null
            previous != null && startedAt - previous <= viewConfiguration.doubleTapTimeoutMillis -> {
                onDoubleTap()
                null
            }
            else -> liftedAt
        }
    }
}
