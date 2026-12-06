# 0138. User-experience measurements

Status: accepted (extends 0135)

## Context

The user asked (December 2026) for the logs and reports to measure everything that shapes the experience in the car:
app open times, navigation, touch response, freezes, crashes, memory, heat and power, without recording personal
content, so that each update is judged on real use rather than assumptions. This is phase 1 of the plan that later
reworks the dock, split view and app handling: those changes need numbers to be compared against first.

## Decision

The session summary (`SessionSummary`, JSON schema 2) gets a `ux` block, fed by M lines at these points:

| Measure | Where | M line |
|---|---|---|
| Screen change: go -> the frame after it was composed | `LauncherModel.go`/`navShown`, `LauncherRoot` | `M ui nav` |
| Car screen size, dock side, icon and strip size, density | `LauncherRoot` | `M ui layout` |
| Dock taps by kind (phone, maps, app, split, mic) | `AppDock` | summary only |
| Split toggles; car window resize call time | `LauncherModel.toggleSplit`, `EmbedHost` | `M ui split`, `M app resize` |
| Open -> first frame in the car window; warm (task existed) or cold | `EmbedHost.frameArrived` (TextureView update) | `M app first-frame`, `warm=` on `M app open` |
| Reopens, hand-offs (ADR 0137) | `EmbedHost` | `M app reopen`, `M app handoff` |
| Dropped touches by cause; touches answered after over 1 s | `EmbedHost.drainTouch`, `TouchToFrame` | `touchSlow=` on `M res sample` |
| Launcher jank (over 50 ms) and freezes (over 700 ms) | `Window.OnFrameMetricsAvailableListener` in `LauncherActivity` | on `M res sample` |
| AutoBridge crashes, native crashes, ANRs, low-memory kills since the last session | `ActivityManager.getHistoricalProcessExitReasons` at a session start | `M session exit` |
| Phone memory available and low flag; trim-memory calls | `BridgeService` | on `M res sample`, `M res trim` |
| Battery current, mA (positive while discharging) | `BatteryManager.BATTERY_PROPERTY_CURRENT_NOW` | on `M res sample` |
| Phone in the hand: unlocks and screen-on time of the phone screen | `BridgeService` (USER_PRESENT, SCREEN_ON/OFF) | `M ui phone-unlock`, `M ui phone-screen` |
| Task conflicts: a car app's task moved back from the wrong screen, or the same app open on the phone by the user | `PhoneAssistant` | `M app conflict` |
| Car window using the Private Space / work-profile copy (ADR 0129) | `EmbedHost` | `M app space-copy` |

A UX score 0..100 per session (100 minus capped penalties for freezes, slow touches, vanished apps, relaunches, slow
opens and crashes) is a trend indicator only; `tools/metrics.py` compares it and the parts above between versions.

Rules kept from 0135: package names and counts only; no titles, text, contacts or places. Exit reasons that say nothing
about AutoBridge (exit-self, user stop, update) are not counted; the first run only sets the mark, so old exits are not
reported as new.

## Consequences

- One volatile read per car-window frame and one listener callback per launcher frame; everything else happens at
  existing events or the 30 s resource sample.
- Rejected: Choreographer frame callbacks (they keep vsync running while idle) and logging every touch (volume, privacy).
- The release gate that blocks a release on a regression (phase 4 of the plan) builds on these numbers; until then the
  comparison is run by hand with `tools/metrics.py --baseline/--candidate`.
