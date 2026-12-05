# 0049. "Glass/Solid" style across the whole home screen, a new "Phone" card

- Status: accepted
- Date: 2026-11-20
- Sources: complaint "the picture jumps during a call" (19.11), stand 1280×720, Claude Design mockup "Headswap — dialer"; `PhoneCard.kt`, `HomeScreen.kt`, `NotificationsUi.kt`, `LauncherRoot.kt`

## Context

The dialer's call screen on the head unit is recreated in a loop: it asks for portrait, and MIUI cuts it on the
landscape virtual display. The owner declined showing it on the head unit — a call is controlled by the "Phone" card on
the home screen. The card was old: green buttons, a call icon next to the "Answer" button (two handsets), text did not
fit in the narrow card.

## Decision

- The card: Material handsets (call / call_end), "yes" in the theme's accent colour, "no" in a fixed red `#E56054`,
  white icons. A one-word header, a larger name, 0.8T buttons. Incoming pulses in the accent, talking and dialing are
  highlighted in the accent without pulsing. In the narrow card incoming has no header and the name takes two lines.
- The card's width and height are the same in every state — nothing jumps on a state change.
- The "Panel style" setting became "Style" and covers the whole home screen: rail, bottom row, notification shade, tile
  edge. In glass the status bar has no stripe and is dimmed to 70%, the shade is a glass plate from the very top without
  "ears".
- On wide screens the app panel holds five apps.

Rejected: showing the call screen on the head unit with margins; a watchdog moving the call screen to the phone (a hack,
it flickers); a glass capsule under the status bar.

## Consequences

The accent changes with the theme — everything gold in the card comes from `LocalAccent`. In portrait the "Style" row in
settings is hidden; the style applies from the saved value.
