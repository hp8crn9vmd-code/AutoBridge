# 0106. "Stable release" plan, phase 02: removing dead code and settings without effect

Date: 2026-12-05

## Context

The phase 01 audit (`docs/audit/01-baseline.md`) found settings that change nothing and code called only by tests. The
plan's rule (`docs/STABLE_PLAN.md`): not a single setting without effect; dead code is removed.

Checked by searching `src/main` (not only in other files but also inside its own):

- `ownIdr` (developer section): after `cf9000b` `BridgeService` always sets `core.spliceMs = 0`; nobody reads the setting.
- `serverWorked`: neither read nor written, a leftover of the AA server.
- `GarlandLogic` (garland geometry), `NewYearMode` and `NewYearSparks` (the countdown and greeting in the clock): the
  drawing code (`GarlandUi`, the New Year `ClockFace`) was removed earlier; the logic remained only in tests.
- `PhoneLogic` and `PhoneCardModel`: the "Phone" card with states A–G is no longer built from this model.
- `AaMicUplink`: sending the microphone into the AA session, no longer created after the AA stack was removed.

## Decision

Remove the above together with tests and strings (5 languages). Keep what is used from these files: `ColorPreset`,
`NewYearClock`, `CallType`/`CallRecord`/`ContactRecord`/`CallState`, `MusicLogic`, `AaMicFormat`, `AaMicRouter`.

Not removed in this step:

- `naviIcon` / `naviTime`: wrongly called empty in the audit; in fact they work through `AaSettings.naviField6` →
  `BridgeService`.
- `callsToHu` and `PhoneCalls`: reconnecting to the head unit or removing them together with `READ_PHONE_STATE` is
  decided in phase 07, after a car test.
- The `IdrSplice` mechanism in `AaBridge`: off (`spliceMs = 0`) but woven into the frame path; removal is a separate step
  with an e2e run.
- `MultiSocketTransport`: a search by class name gave a false "dead"; `Tcp6Listener` (wireless CarLife) creates it.

## Consequences

App behaviour does not change: only unreachable code and settings without effect were removed. Saved `ownIdr` and
`serverWorked` values stay in users' prefs and are simply not read.
