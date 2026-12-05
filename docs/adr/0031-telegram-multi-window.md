# 0031. Telegram in a tile is launched in multi-window mode

- Status: accepted (stand)
- Date: 2026-11-06
- Sources: `dex/DelegatedDesktopRuntime.kt` (`launch`), `dex/EmbeddedDisplayPolicy.kt` (`multiWindowLaunch`)

## Context

Owner: Telegram in a tile shifts down by 152 px. The tile display has no status bar, insets are zero; 152 px is the
phone's own status bar (520 dpi). A Telegram that was already opened on the phone keeps this height in full-screen mode
and ignores the zero inset.

## Decision

Only Telegram (`org.telegram.messenger`, `.web`, `.beta`) is launched with `WINDOWING_MODE_MULTI_WINDOW`: in it Telegram
trusts the inset, and the offset is gone. The mode goes straight into the Bundle (`android.activity.windowingMode`):
`setLaunchWindowingMode` is hidden API, reflection in our process gives NoSuchMethodException. Launch bounds are not set:
in multi-window mode the system keeps them literally, and the window does not follow the tile size.

## Alternatives

- Multi-window mode for all apps — no: YouTube does not go full screen in it and the rail does not hide.

## Consequences

- Other apps with the same habit (possibly WhatsApp) are added to the list after a check on the stand.
