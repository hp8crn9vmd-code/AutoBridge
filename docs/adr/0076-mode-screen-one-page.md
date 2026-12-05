# 0076. The "Mode" screen: everything on one page, manual port entry is primary

- Status: accepted (the Android Auto part was later removed)
- Date: 2026-11-30
- Sources: the owner's decision of 2026-11-30 (mockup in Claude Design); `ui/SettingsScreen.kt` (`buildMode`, `buildAppsBox`), `ui/PhoneActivationBlock.kt` (card with `embedded=false`)

## Context

The "Android Auto" and "Own launcher" settings were scattered: the "Mode" screen was empty under AA, apps lived in a
separate section. Launcher activation showed a picture, steps, and hid the port fields behind a button. Yet this screen
is mostly used to enter the port and code by hand: onboarding failed or the notification did not come.

## Decision

- The "Apps for the head unit" section was removed from the menu. Its list sits right under AA on the "Mode" screen and
  is not shown in launcher mode.
- The "Head unit" section was removed. "Car brand" affects only AA — owner: "it belongs in the AA settings"; it is the
  first item under AA. The JVC/HUR certificate switch went to "For developers": there is no case where HUR helped, and
  the caption "Change it if AA does not connect" sent people the wrong way.
- "Own launcher" mode fits on one screen: an "Launcher activated / not activated" plate, the launcher choice, a "Calls
  and contacts" row (disappears when everything is granted), activation.
- Three fields are always expanded. Empty fields — auto activation with the code from the notification; filled — manual.
  After activation only "Activate again" is visible.
- The field captions were set by the owner: "Pairing port" — the port from the main "Wireless debugging" window,
  "Connection port" — the port from the pop-up with the code. In adb terms it is the other way round (`connect` and
  `pair`); the code binds by window, with a comment in `PhoneActivationBlock`.

## Alternatives

- A separate apps screen with a link row from "Mode" — owner: "no need to go to yet another screen".
- Step-by-step states (choice → calls → activation → waiting for the code) — owner: "all settings must fit on this one
  screen".

## Consequences

- Onboarding and the home screen (`embedded=true`) show activation the old way.
- "Hide Headswap from Recents" at the bottom of the screen in both modes also hides the card in AA — owner: "it matters
  for AA too". Previously it was not hidden in AA so as not to lose the card.
- "Restore activation" stayed under launcher activation.
