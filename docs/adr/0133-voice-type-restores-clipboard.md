# 0133. Voice input puts the previous clipboard back after pasting

Status: accepted (amends the clipboard consequence of 0096)

## Context

Voice input in app windows (ADR 0096) pastes the spoken text through the clipboard, because Arabic cannot be typed with
key events. An engineering review (item E04) noted that this silently replaced whatever the user had copied on the phone.

## Decision

- Before setting the dictated text, the current clip is read. After PASTE is sent, `VoiceTypeLogic.RESTORE_MS` (1.5 s) is
  given to the app in the window to read it, then:
  - the previous clip is put back if there was one;
  - the clipboard is emptied again if it was empty;
  - nothing is done if Android did not let us read the previous clip (no input focus on the phone): clearing then would
    lose the user's own text;
  - nothing is done if the clipboard no longer holds the dictated text: the user copied something new, theirs wins.
- Decision in `VoiceTypeLogic.after`, logged as `VOICE буфер после вставки`.

## Consequences

- An app that reads the clipboard later than 1.5 s after PASTE would paste the previous clip; not seen so far, not
  checked in a car.
- On phones that refuse clipboard reads to the launcher, behaviour stays as before (the dictated text remains).
