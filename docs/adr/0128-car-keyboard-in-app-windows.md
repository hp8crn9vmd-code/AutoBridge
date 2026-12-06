# 0128. The phone's keyboard in app windows by default, voice only as a choice

Status: accepted (amends ADR 0096)

## Context

ADR 0096 hid the keyboard in app windows (IME policy `HIDE` on child displays) at the user's request and replaced it with
voice input pasted through the clipboard. An engineering review then found the cost: search fields cannot be typed in, the
phone's clipboard is overwritten by every spoken phrase, and Arabic or English typing is impossible without speech. The
user approved a design where typing is a choice.

## Decision

- Settings → Car apps → "Typing in app windows": **Car keyboard** (default) or **Voice only**
  (`LauncherPrefs.voiceOnlyTyping`).
- Car keyboard: child displays get the IME policy `LOCAL`, like the desktop display: the phone's own keyboard (Gboard,
  Samsung Keyboard…) opens on the car screen in that window, in every language it has, and nothing goes through the
  clipboard. Voice only: `HIDE` on Android 12+, as in ADR 0096.
- The policy is read when a window's display registers (`DelegatedInputGateway.imePolicy`), so a change applies to the
  next window. The window's microphone button stays in both modes.

## Consequences

- Not tested on a phone or in a car: whether every keyboard app draws on the car screen and whether the window resizes
  around it; the log shows `DESKTOP IME: дисплей N — LOCAL подтверждён` or `без клавиатуры (голосовой ввод)`.
- Existing users switch to the car keyboard on update (the default changed); "Voice only" brings back the old behaviour.
