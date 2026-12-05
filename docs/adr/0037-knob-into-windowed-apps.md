# 0037. The head-unit knob goes into a full-area embedded window as DPAD arrows

- Status: accepted
- Date: 2026-11-08
- Sources: Mazda CX-5 G6S video 4.0.1 (07.11), stand `stand.ps1 -Hu mazda`, ADR 0024

## Context

Per ADR 0024 the knob inside embedded windows moved only along the launcher rail: touches and BACK went to the child
display. The owner wanted to control other apps with the knob (a navigator in a window, an app from the list).

## Decision

A new service transaction `injectChildKey` (22) presses a navigation key on the child display; only arrows, centre,
Enter, Tab and paging are allowed. When a navigator window or a full-area app is on screen, `LauncherKnob` sends
rotation (down/up arrows), tilts and OK (`DPAD_CENTER`) into that window. HOME, NAVI and MUSIC stay with the launcher,
BACK goes as before. A navigator on our Car App host is not affected: its buttons are ours, Compose focus walks them.

## Tested on the stand

AliExpress is controlled by the knob. Mobile Yandex Navigator receives the keys (input focus on `NavigatorActivity`) but
ignores DPAD.

## Consequences

- Mobile Navigator needs gestures for the knob (pinch, swipe); the car mode needs map zoom and pan through Car App.
- While keys go into the window the rail is not reachable by the knob; the way out is Back or Home.
