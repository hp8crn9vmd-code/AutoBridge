# 0019. Full-screen YouTube in the launcher hides the rail; the signal is the task's requestedVisibleTypes

- Status: accepted (not tested on a head unit)
- Date: 2026-11-04
- Sources: `launcher/LauncherLogic.kt` (`FullscreenApp`), `launcher/EmbedHost.kt` (`fullscreenTick`),
  `dex/DelegatedDesktopPolicy.kt` (`fullscreen`), `dex/FrameworkTaskIdentityPolicy.kt` (`requestedVisibleTypes`)

## Context

Owner: YouTube in full-screen mode must take the whole screen, the left rail hides, exit is via YouTube's own button.
An app window is a separate virtual display; the launcher sees only tasks through `getRunningTasks`.

## Decision

Full screen = the top visible task of the child display is YouTube, and its `TaskInfo.requestedVisibleTypes` lacks the
`statusBars` bit. The field is hidden (Android 15+): first reflection, then the last occurrence in
`TaskInfo.toString()`, as with displayId in `FrameworkTaskIdentityPolicy`. No new permissions, `dumpsys` or shell
commands.
Polled every 0.5 s, only while YouTube is in the window. The rail hides after two "yes" answers in a row; for 1.5 s after
a window resize a "no" is ignored: YouTube re-lays out and may briefly show the bars.

Invariant: on any doubt the rail is visible — not YouTube, not that display, the task's display not recognised, a query
error, the window not ready, left the app screen.

## Alternatives

- Any app that hides the bars — no: games and players that always hide bars would leave no "Back" and "Home".
- `dumpsys window` ("Requested non-default-visibility types") — needs the DUMP permission in the delegated process, an
  expansion of rights.
- `isTopActivityImmersive` — that is the activity's `android:immersive` flag, not hidden bars.

## Consequences

- Android 14 and below do not expose the field: the answer is "unknown", the rail stays.
- The log gets `TASKS экран N: requestedVisibleTypes <package>:<value>` on change — the first run shows whether the
  signal works.
