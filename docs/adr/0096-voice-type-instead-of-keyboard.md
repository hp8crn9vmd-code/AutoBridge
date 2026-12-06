# 0096. Voice input instead of the keyboard in app windows

Status: accepted; the keyboard part is now a choice, see ADR 0128

## Context

The user asked to remove the keyboard in chosen apps on the car screen and type by voice. Gemini (ADR 0095) does not open
for them either by the assistant key or as a window — a voice assistant cannot be relied on.

## Decision

- Child displays (app and navigator windows) get the IME policy `HIDE` (Android 12+) instead of `LOCAL`: the keyboard
  appears neither on the head unit nor on the phone (`DisplayIme.policyFor`). The launcher desktop and Android 11 are as
  before.
- The in-app panel has a microphone. Tap: the phone's `SpeechRecognizer` (local first, Google on a language error),
  partial text in a plate at the bottom of the window. The result is put into the clipboard and pasted into the focused
  field with the `KEYCODE_PASTE` key into the window (`injectChildKey`, PASTE added to the allowed keys). The driver
  presses send.
- The clipboard, not per-character keys: Arabic cannot be typed with keyboard events.

## Consequences

- The phone's clipboard is replaced by the spoken text.
- Not tested in a car: whether recognition works on a locked phone and whether all apps accept PASTE (log lines
  `VOICE вставка ...`, `VOICE не вышло ...`, `DESKTOP IME: ... без клавиатуры`).
