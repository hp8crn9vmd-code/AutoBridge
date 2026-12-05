# AutoBridge — the stable release (shipped as 6.0.0)

A 13-phase plan that puts stability ahead of any new feature. Starting point: commit `c998b83` (5.7.0); versions were
then renumbered from 1.0.0 (versionCode 112) at the owner's request. The stable release shipped as 6.0.0 (not the
planned 2.0.0) because 5.7.0 had already been published and the updater compares version numbers.

## Rules

1. No external repositories, and no new dependencies without a measurement that proves the need.
2. Reuse what exists before writing anything new.
3. Remove unused code, settings and permissions; keep no "ghost setting" (a UI control that does not change engine behaviour).
4. Keep the identity of the car UI.
5. The app is independent of Android Auto.
6. No phase is done without a real test: CI and the emulator, then the car when the phase concerns it.
7. Never modify the head unit's system or try to break into it: it controls the air conditioning.
8. Decision priorities, in order: safety, reliability, compatibility, correct settings, responsiveness, ease of use,
   audio and video quality, design.

## Execution order

Phases are ordered by the priorities above, so the execution order does not match their numbers.

| Order | Phase | Content | Status |
|---|---|---|---|
| 1 | 01 Audit | Inventory of code, settings and permissions and a performance baseline, without changing behaviour | ✅ [report](audit/01-baseline.md) |
| 2 | 03 Connection | USB failing with "phone not reading" before the session succeeds; stable auto-start | ✅ emulator side (ADR 0120), background start (ADR 0117); a phone log is still welcome |
| 3 | 04 Display | Verify in the car that `SQUARE_1080` fills the e:NS1 window, then recognise the car automatically | waiting for a photo and a log from the car |
| 4 | 07 Real settings | A record per setting with four values: requested, supported, applied, measured. Fix or remove ghost settings | ✅ `aaDensity` removed (ADR 0110), `callsToHu` reconnected (ADR 0111, car test pending), settings ledger (ADR 0112) |
| 5 | 02 Cleanup | Remove dead code and Android Auto leftovers, split huge files | ✅ steps 1–4 (ADR 0106–0109); dead launcher code removed; `AaBridge` split step 1 (`HuQuirks`), further steps after the car test (ADR 0122) |
| 6 | 05 / 10 / 11 / 12 | Performance, recovery, security, quality assurance | 10 ✅ USB reopen (ADR 0121); 11 ✅ [security audit](audit/11-security.md); 12 [test list](audit/12-qa.md) waits for the car; lint in CI (ADR 0119) |
| 7 | 08 then 06 | Car UI, then the phone UI redesign; each starts with a Claude Design mockup before any code | — |
| 8 | 09 then 13 | AUTO, MANUAL and SAFE modes, then the stable release | ✅ 6.0.0 released; the modes come later |

## Already done and built upon

These parts exist in the code; do not rewrite them:

- `ScreenProfiles` and `EncoderMemory`: what we learned about each car screen.
- `EncoderLadder`: stepping encoder settings down on failure.
- `VideoReport`: requested, applied and measured video values — the basis of phase 07.
- `SessionMeter`, `ThermalMonitor` and `BitratePolicy`: session, phone temperature and bitrate measurement.
- `LogRedact`: hiding sensitive data in logs.
- Release signing with a fixed key (ADR 0091).
- A 100-cycle end-to-end test in CI, and the head-unit simulator in CI.
- `SQUARE_1080` and the "Honda e:NS1" car preset (ADR 0105), and the e:NS1 emulator profile (2.2.0).

## How a phase is closed

- A `claude/stable-NN-*` branch, green CI, then merge into main.
- A version bump and a release only when the owner asks for one.
- Update this table.
