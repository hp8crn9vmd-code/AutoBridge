# 0048. A double "Home" on the knob opens the head-unit menu

- Status: accepted
- Date: 2026-11-18
- Sources: Zakhar's logs (Mazda CX-5, Desay G6S, channel 20622116: h448, h322, h829, h1151), requests h1118 and h1266,
  ADR 0024

## Context

The only way out to the head unit's own menu was a long press on the logo on screen (PR #207). There was none from the
knob: users asked for a long press of "Home".

## Decision

The head unit sends one `CarlifeCarHardKeyCode` message with the key code per press: there is no release, hold flag or
repeat, a long press cannot be told from a short one. So the gesture is two "Home" presses within 700 ms
(`KnobLogic.doubleHome`). The first goes to the home screen at once, as before, the second sends `GO_TO_DESKTOP`.

A double press of the knob centre was rejected: the first press manages to activate the button under the frame.

## Consequences

- The gesture is tied to the "Home" button, not to Mazda: it works on any head unit that sends it, only in our launcher.
- In Zakhar's logs the most frequent repeats of one button come about 1 s apart; 700 ms does not catch them.

## Tested in a car

Zakhar, Mazda CX-5, build 4.2.2-h1118test1 (18.11): works. Two presses that were too fast did not trigger; with a small
pause between them it is reliable; why fast ones are lost was not checked in the log. The "Music" and "Navigator"
buttons bring you back from the head-unit menu.
