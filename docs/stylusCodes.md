# Lenobo

## Lenobo tab pen plus, tab p12

| Click | HID usage | Keycode |
| ----- | --------- | ------- |
| One   | 0x0c0600  | 600     |
| Two   | 0x0c0601  | 601     |
| Three | 0x0c0602  | 602     |

# Samsung

## S Pen (digitizer, `sec_e-pen`)

One UI keeps the key for itself, so the app never receives keycode 308. The button shows up only as
`BUTTON_STYLUS_PRIMARY` (0x20) in `buttonState` on hover and touch events while it is held. Releasing
the button counts as the key-up of 308.

| Click | Linux code       | Keycode (mapped, not delivered) | App sees                    |
| ----- | ---------------- | ------------------------------- | --------------------------- |
| One   | BTN_STYLUS (331) | 308                             | buttonState 0x20 while held |

The pen does not count clicks. A double click arrives as two separate presses about 110 ms apart, so
every click reads as a single click.
