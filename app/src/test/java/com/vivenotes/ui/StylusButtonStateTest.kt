package com.vivenotes.ui

import android.view.KeyEvent
import android.view.MotionEvent
import com.vivenotes.data.StylusKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A pen button seen only as motion-event button state, the way a Samsung S Pen reports it.
 *
 * The stream in these tests follows a Galaxy S25 Ultra: hover moves with `BUTTON_STYLUS_PRIMARY`
 * set while the button is down and clear once it is up, and no key at all.
 */
class StylusButtonStateTest {

    private val state = StylusButtonState()

    private fun pointer(buttonState: Int, deviceId: Int = PEN) = state.onPointer(deviceId, buttonState)

    @Test
    fun lettingGoOfTheButtonIsItsKeyUp() {
        assertNull(pointer(0))
        assertNull(pointer(PRIMARY))
        assertNull(pointer(PRIMARY))

        assertEquals(KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY, pointer(0))
    }

    /** The release is read once, not again for every hover after it. */
    @Test
    fun oneClickIsOnePress() {
        pointer(PRIMARY)
        pointer(0)

        assertNull(pointer(0))
    }

    /** The pen counts nothing, so two clicks are two single presses, not a double. */
    @Test
    fun eachClickOfADoubleClickIsItsOwnPress() {
        val presses = listOf(PRIMARY, 0, PRIMARY, 0).mapNotNull { pointer(it) }

        assertEquals(List(2) { KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY }, presses)
    }

    @Test
    fun theSecondButtonStandsForItsOwnKey() {
        pointer(SECONDARY)

        assertEquals(KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY, pointer(0))
    }

    /** A mouse's own buttons are none of this. */
    @Test
    fun otherButtonsAreIgnored() {
        pointer(MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY)

        assertNull(pointer(0))
    }

    @Test
    fun eachDeviceIsComparedWithItself() {
        pointer(PRIMARY, deviceId = PEN)

        assertNull(pointer(0, deviceId = OTHER_PEN))
        assertEquals(KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY, pointer(0, deviceId = PEN))
    }

    /** A pen that sends its key as well is left to the key path, or one click would act twice. */
    @Test
    fun aDeviceThatSendsTheKeyIsLeftToTheKey() {
        state.onKey(PEN, KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY)
        pointer(PRIMARY)

        assertNull(pointer(0))
    }

    /** Only stylus keys say so: a volume key from the same device changes nothing. */
    @Test
    fun anyOtherKeyLeavesTheButtonStateRead() {
        state.onKey(PEN, KeyEvent.KEYCODE_VOLUME_UP)
        pointer(PRIMARY)

        assertEquals(KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY, pointer(0))
    }

    /** And the press is read as the key's row, so the button test and dispatch agree. */
    @Test
    fun theReleasedKeyPressesTheSingleClickRow() {
        pointer(PRIMARY)
        val key = pointer(0)!!

        assertEquals(StylusPress.Single, stylusPressFor(key, StylusKeys()))
    }

    private companion object {
        const val PEN = 9
        const val OTHER_PEN = 4
        const val PRIMARY = MotionEvent.BUTTON_STYLUS_PRIMARY
        const val SECONDARY = MotionEvent.BUTTON_STYLUS_SECONDARY
    }
}
