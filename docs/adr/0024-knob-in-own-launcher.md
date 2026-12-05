# 0024. Head-unit knob and buttons in our launcher go to the app process, not injected into the display

- Status: accepted
- Date: 2026-11-04
- Sources: Mazda CX-5 G6S log (channel 20622116, 4.0.0-beta5, 04.11), mockup "Knob · focus as in AA" on the launcher 4.0
  canvas, `DesktopKeys`, `LauncherKnob`, `KnobLogic`

## Context

In desktop mode the bridge handed head-unit buttons to the connector as in AA. Knob rotation (keycode 6/7) went to
`sendRotary`, which the connector did not have, and was silently lost: 75 rotations in one drive. NAVI turned into AA
code 65538 and was dropped by the `0..1000` filter. Tilts and OK reached the window as arrows, but the launcher's buttons
had no focus.

## Decision

The launcher lives in the app process, so the connector first gives rotation and buttons to it (`DesktopKeys.sink`).
Rotation moves Compose focus to the next/previous button, tilts to the neighbour in that direction, OK presses. NAVI,
MEDIA and HOME call launcher actions. A frame as in AA: the first movement after a touch only shows it, a touch hides
it. Focus and the frame are built into `Pressable`, so every button became a knob stop.

No receiver (another launcher, the activity not on screen) — keys are injected, rotation as down/up arrows. BACK is still
injected: the launcher window passes it to `hardwareBack`.

## Alternatives

- Rotation as injected TAB / Shift+TAB: `injectKey` has no meta state; the shell-privileged service's AIDL would have to
  change, and NAVI and MEDIA are not keys anyway.
- Rotation as down/up arrows: arrows find a neighbour by geometry, which cannot walk the home-screen cards in order.

## Consequences

- Inside embedded windows (navigator, app) the knob moves only along the rail: child displays have their own focus.
- Cards tappable over their whole area (music, phone, map) are a separate stop next to their own buttons.
- The code of the Mazda "Favourites" button is unknown; a log with it pressed is needed.
