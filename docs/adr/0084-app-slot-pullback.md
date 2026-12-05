# 0084. App tasks return from the desktop into the app slot window

- Status: accepted
- Date: 2026-12-03
- Sources: case h1635, `dex/PhoneAssistant.kt` (`pullBackApp`), `dex/TaskPullback.kt`, ADR 0026, 0034, 0074

## Context

vivo on Android 16, child windows on the shell VirtualDevice host (ADR 0074). Apps with a splash screen (a radar
detector, Yandex Weather, Yandex Maps), after launching into the app slot, end up not on the child display but on the
desktop display over the launcher: the launcher pauses (`onPause`), the rail cannot be brought back by a swipe, the app
covers the whole desktop. The navigator and Yandex Music embed fine. How exactly the escape happens (the splash raises
the main activity as a new task on the desktop, or an old task of the package lying on the desktop is picked up) is
unknown.

## Decision

A catcher as for Alice (`PhoneAssistant.watch`, ADR 0026/0034), but for the app slot: right before launching,
`EmbedHost` starts `PhoneAssistant.pullBackApp`. For 8 s at a 40 ms step it moves into the slot window
(`moveRootTaskToDisplay`) tasks of the just-launched package only, and only from the desktop display, at most 3 times per
task. It does not pull from the phone or other displays. It ends on the timer, when the window closes and on the next
slot launch. Task selection is the pure `TaskPullback.select`, shared with Alice. Every move is logged
(`EMBED app: возврат ...`). While `taskState` is not 2, the package's tasks are logged three times (after 100 ms, 1 s,
3 s): id, display, base/top, visibility — enough to tell a new task from an old one.

Not gated by a head-unit flag: this is phone behaviour, not head-unit behaviour.

Why: "the launcher must not pause" (owner).

## Alternatives

- Clearing the package's tasks on the desktop before launch — does not help if the task is new.
- `TaskStackListener` instead of polling — hidden AIDL, different for each Android version.

## Consequences

Not tested in a car (vivo A16). If the launcher still manages to pause, look at the diagnostic lines in the log and
change the moment the catcher starts or the launch method. The catcher touches only tasks of the launched package from
the desktop display: a package opened on the desktop another way will also go into the window in the first 8 s after a
slot launch.
