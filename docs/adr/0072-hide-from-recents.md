# 0072. Activation and swiping away from Recents: the "Hide Headswap from Recents" setting

- Status: accepted
- Date: 2026-11-29
- Sources: issue #285 (Xiaomi 15, HyperOS, Android 16), `dex/DelegatedDesktopInstrumentation.kt`, `dex/VdmHostMain.kt`

## Context

The desktop's delegated access lives in the app's main process: `adoptShellPermissionIdentity` inside the
instrumentation. HyperOS kills the process when its card is swiped away from Recents (`SwipeUpClean`), and the
activation goes with it.

## Decision

A "Hide Headswap from Recents" setting in "Mode › Own launcher", off by default. `MainActivity.onResume` calls
`AppTask.setExcludeFromRecents` for its own task. No card, nothing to swipe. The launcher task on the head unit was
already excluded by the manifest.

Rejected "keep the access in the shell process": the rights are tied to the instrumentation in the app process, the VDM
host exits by itself when the app dies, and Xiaomi on Android 16 has no host. Auto re-activation at start is a separate PR.

## Consequences

The setting does not protect against the system itself killing the process (battery, memory cleanup). The only way back
into Headswap is its icon.
