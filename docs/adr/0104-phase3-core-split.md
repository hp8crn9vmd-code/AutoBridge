# 0104. Plan phase 3: big files are split by responsibility, without behaviour change

Status: accepted, 05.12.2026

## Context

`CarLifeSession` (~1870 lines), `BridgeService` (~1710), `SettingsScreen` (~2530), `AaBridge` (~3620) each hold several
responsibilities; changing one touches the others. The plan (`docs/ROADMAP.md`) puts the split after the end-to-end
test and measurements (ADR 0103) so they verify the move.

## Decision

Whole blocks are moved, with the same calling threads and the same order of actions; logic is not rewritten. Each step
is a separate release, checked by unit tests and `HuEmulatorE2eTest` in CI.

Step 1 (5.3.0):
- `CarLifeTouchInput`: head-unit touches and buttons, the repeated-DOWN filter, the touch mode, "quiet" MOVE in the log.
  `TouchToFrame` is created before it (Kotlin property initialisation order).
- `PhoneDeviceInfo`: the phone's MD_INFO.
- `WirelessSettings`: the "Over the air" settings section (the wl* fields, the car Wi-Fi check, the box, the flasher)
  with its own request codes; the section screen only calls `card`, `refresh`, `onHide`, `onPermissionResult`.

Step 2 (5.4.0):
- `ThermalMonitor` (aa): polling status and headroom (at most every 10 s) and the `ThermalThrottle` step; logging and
  applying the step (fps, bitrate cap) stayed in the session. Pure logic, tests `ThermalMonitorTest`.

Step 3 (5.5.0):
- `EqualizerSection`: the "Equalizer" section (eq* fields, presets, bands, preamp). `EQ_PRESETS` and `eqPresetName`
  became `internal` (both the "Sound" section and the equalizer call them). The name is not `EqSettings`: that is the
  model in `aa`.

Step 4 (5.6.0):
- `SoundSection`: the "Sound" section (audio over USB, the equalizer entry, navigation prompts, music rate, microphone,
  calls) with its own READ_PHONE_STATE request code. The screen-wide `note` caption and the `PickField` drop-down (also
  used by "Car brand") stayed in the screen and are passed as lambdas; `PickField`, `MICS` and `micMissing` became
  `internal`.

Next: the `CarLifeSession` video path, lifecycle / transport / desktop in `BridgeService`, the remaining settings
sections; the "connection generation" (a DRIVELINK idea) — a shared token that drops late commands of an old session in
all extracted parts.

## Consequences

- Log lines and their order are the same: analysis of user logs does not change.
- Extracted classes are `internal`; visibility inside the module is unchanged.
