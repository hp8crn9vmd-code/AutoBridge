# 0110. Phase 07, step 1: remove "AA interface scale" (`aaDensity`)

Date: 2026-12-05

## Context

The audit (phase 01, P4) flagged `aaDensity` as an Android Auto leftover. A check in the code:

- The desktop DPI comes from `DexPrefs.desktopDensity` (`BridgeService.startDesktopSession` ->
  `DesktopVideoSelection.forAaVideo`); `aaDensity` does not get there.
- The stepper card in `SettingsScreen` (`densityCard`) was never called: the user could not change the value.
- No `CarPreset` set `aaDensity`; choosing a car always wrote "auto".
- The value was visible only in "Will be applied" of the car choice (always "Auto") and in the log report.

So it was a "ghost" setting: shown, but without effect on the CarLife session.

## Decision

Remove `AaSettings.aaDensity`, the `CarSettings.aaDensity` field, the "AA scale" row in the car choice and in the report,
the dead stepper and its strings in five languages. `applyCar` cleans up the old `aaDensity` key in prefs. `AaDensity`
(parsing and DPI steps) stays: `VideoMode`, `AaBridgeCore.densityOverride` and the desktop DPI use it.

## Consequences

Session behaviour does not change. The car choice has one row fewer (it was always "Auto"). The report's "settings
changed by hand" comparison no longer considers `aaDensity` — it always matched anyway.
