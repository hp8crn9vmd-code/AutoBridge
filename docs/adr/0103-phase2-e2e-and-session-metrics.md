# 0103. Plan phase 2: end-to-end protocol test against the head-unit emulator, session metrics, dependency verification

Status: accepted, 05.12.2026

## Context

The plan (`docs/ROADMAP.md`, ADR 0102) puts measurements and an end-to-end test before splitting the big files: without
them refactoring CarLifeSession / BridgeService is blind. The Python simulator tests (`pc-headunit/tests`) checked the
head-unit emulator against itself; the app code did not take part. The log had no "touch -> response" or process
resource measurements. Gradle dependencies were not checked against checksums.

## Decision

- `HuEmulatorE2eTest` (app unit tests, JVM): the real `FrameParser`, `ProtocolHandshake`, `Handshake`, `HuAuth`, `Wire`,
  `Msgs` against `pc-headunit/carlife_hu.py` over TCP: version, start batch, MD_INFO, the HU_AUTHEN_REQUEST signature,
  INIT/INIT_DONE, frames, a head-unit touch. Plus 100 connections with a drop in a row (`E2E_CYCLES`). The emulator
  writes the result to JSON (`--summary-json`), the touch pause is set by `--touch-delay`. Without Python the test is
  skipped locally, while in CI (`CI` in the environment) it is an error. Measurements —
  `app/build/reports/e2e/e2e-metrics.txt`, in the CI artifact.
- `SessionMeter.kt`: `TouchToFrame` (head-unit DOWN -> the next H.264 frame to the head unit; the desktop is static,
  ADR 0097, frames go only on changes) and `CpuMeter`. `CarLifeSession` logs a resources line every 30 s: CPU, heap,
  native, threads; touch->frame.
- Dependency verification: while there is no `android/gradle/verification-metadata.xml`, CI generates it with the same
  task set and uploads it as an artifact; the file is committed separately, after which Gradle checks SHA-256 itself.
  The SDK cannot be downloaded locally (dl.google.com is closed in the dev environment), so generation happens in CI.

## Consequences

- The whole CarLifeSession (MediaCodec, the service, the virtual display) does not run in CI: it needs Android. The test
  checks the app's protocol layer against an independent head-unit implementation; the full path — on the stand and in
  a car.
- "Touch -> frame" is the phone side, without the decoder and head-unit screen latency.
- A new Gradle dependency requires updating verification-metadata.xml (`--write-verification-metadata sha256`).
