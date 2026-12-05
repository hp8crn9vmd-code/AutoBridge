# 0112. Phase 07, step 3: the session settings ledger (`SettingsLedger`)

Date: 2026-12-05

## Context

Audit (P7): apart from video (`VideoReport`) there is nowhere to see whether a setting was really applied. The head unit
and the bridge override the user's choice themselves (Pioneer RM56 — its own music rate, Hyundai CN7 — 32 kHz in "Auto",
calls are reported only to VW CNS2/CNS3), and the log report does not show it.

## Decision

`SettingsLedger` (root, pure Kotlin) — rows "setting: requested · head unit · applied · measured":

- video (resolution, frames, bitrate) is assembled from `VideoReport` when the report is built, nothing new is written;
- `audio.music_rate` is written by `AaBridgeCore` on music INIT, next to the rate choice;
- `desktop.dpi` is written by `CarLifeSession.applyDesktopGeometry`;
- `calls.to_hu` is written by the session tick once after CarLife START (the head-unit flags are known by then).

The ledger is reset at the start of a session. Each record is a `SETTING ...` line in the log (in English, for tools);
the table is the "Session settings" section in the `LogShare.deviceInfo` report. New settings are added with a `record`
line where the decision is made.

## Consequences

Behaviour does not change, only logs and the report. Other audio and touch settings (`mediaChunk`, `touchDecimation` and
others) apply as they are, without head-unit overrides; their rows will be added when an override or a measurement
appears.
