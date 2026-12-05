# 0109. Phase 02, step 4: splitting big files, in portions

Date: 2026-12-05

## Context

After the dead code was removed (ADR 0106–0108), three big files remained:

| File | Lines |
|---|---|
| `aa/AaBridge.kt` | ~3080 |
| `CarLifeSession.kt` | ~1780 |
| `BridgeService.kt` | ~1700 |

Each holds several responsibilities. ADR 0104 already extracted part of them by the same rules; we continue there.

## Decision

The same rules as in ADR 0104:

- A block is moved whole: the same threads, the same order of actions, the same log lines.
- External state comes in as lambdas.
- Each portion is a separate release after unit tests and `HuEmulatorE2eTest` (100 cycles) in CI.

Portion 1 (1.0.4):

- `aa/TouchFingers`: CarLife touch fingers → AA touches. Moved into the class:
  - finger indices and ids;
  - coordinate mapping through `VideoGeometry.mapTouch`;
  - suppressing the Vezel duplicate DOWN;
  - the "BRIDGE тач …" log.

  The finger lock (`touchLock`) is now inside the class. Changing `peer` and resetting fingers is still atomic
  (`reset { field = v }`). CANCEL when CarLife closes on the desktop is called through `cancelOnClose()`. `TOUCH_NAMES`
  moved into the class; `isDuplicateDown` stayed in `AaBridgeCore` (it has a test).

Portion 2 (1.0.5):

- `aa/MediaPcmChain` — music PCM before CarLife MEDIA. Moved into the class:
  - the equalizer (settings on every buffer);
  - the resampler for the MEDIA INIT rate, recreated or reset on every INIT;
  - the EQ, rate and packet size log, reset on a new session.

  Rate selection (Pioneer RM56, CN7, the setting) and packet slicing stayed in the core: they depend on head-unit flags
  and `link`. An empty resampler result sends nothing, as before. An empty input without resampling goes on, as before.

Portion 3 (1.0.6):

- `HuBitrateCeilings` (root): bitrate caps per head unit (VW ID, Pioneer RM56E8B, Mazda 20622111, Bon-Auto 20362105,
  Honda 20772122), safeguards by the size of a sent IDR (VW ID, Honda with a remembered cap, Mobis), the Pioneer fps
  cap. The bitrate policy is passed as a lambda: the session switches between legacy and surface. `onEncodedKeyFrame`
  stayed in `CarLifeSession` (the encoder interface) and only delegates; the Mobis branch goes through `mobisKeyFrame`,
  as for the placeholder.
- `ServiceNotices` (root, portion 4, 1.0.7): one-off `BridgeService` notifications (Wi-Fi off, Wi-Fi and BT hints,
  USB → wireless, desktop not activated) and their cancellation. Texts, ids, requestCodes, intent flags and timeouts are
  unchanged; the service's persistent notification and channel stayed in `BridgeService`.
- `BoxLink` (root, portion 5, 1.0.8): box mode from `BridgeService` — the connection (the box-connect thread), the
  socket into the session, reconnecting after drops and failures (`WlPolicy.boxRearmMs`, `BOX_MAX_FAILS`), stopping.
  `stopRequested`, session presence, `failStart`, `cancelAutoOff` and `startSession` come as lambdas; the call order in
  Stop, `finish`, `onDestroy` and at session end is unchanged.
- `DongleLink` (root, portion 6, 1.0.9): "dongle" mode from `BridgeService` — the :7250 listener, taking the stick into
  the session (waiting for the old session to close), "waiting again" after the session ends, stopping. Lambdas as for
  `BoxLink`.
- `DesktopRecovery` (root, portion 7, 1.0.10): desktop recovery from `BridgeService` — the conditions (`canRecover`), the
  plan after a source failure, a new host on the same core after a pause, cancellation. The host, the session, `alive`,
  `stopRequested` and `createDesktopHost` come as lambdas. `onDesktopHostTornDown` stayed in the service (CarAppHost,
  hints, `finish`); its recovery middle part is `onHostTornDown`, in the same place.
- `DesktopEncoderLadder` (root, portion 8, 1.0.11): the desktop encoder ladder from `CarLifeSession` (ADR 0088) — stepping
  up until INIT_DONE within a 2.5 s budget, the verdict on a step by frames, the remembered codec for the report. The
  session mode comes as a lambda: VIDEO_INIT changes it.
- `CarLifeMeta` (root, portion 9, 1.0.12): AA -> CarLife metadata from `CarLifeSession` — its own cl-meta thread,
  MEDIA_INFO with the cover and the repeat for SEMIDRIVE X9, MEDIA_PROGRESS_BAR, NAVI_NEXT_TURN_INFO with the arrow, the
  street for the Honda cluster. The session delegates three interface methods; `sched`, the closed flag and `sendCmd`
  are its own; the cl-meta thread is shut down in the same `close`.
- `SessionThermal` (root, portion 10, no release: the APK now only in 2.0.0): phone heat during a session from
  `CarLifeSession` — polling `ThermalMonitor` in tick, changing the transcoding fps and bitrate caps (Mobis — fps only,
  passthrough — log only). The target fps and the bitrate policy come as lambdas; `thermalThrottle` for VIDEO_INIT and
  the encoder is read from it.

## Consequences

Behaviour and logs do not change. Step 4 was closed after portion 10 (the owner's decision to speed up the plan):
`AaBridge.kt` ~2940, `CarLifeSession.kt` ~1470, `BridgeService.kt` ~1360 lines. The rest is not moved twice but
rewritten when work reaches it:

- AA → CarLife audio in `AaBridge` — phase 05 (performance);
- video sending, statistics and the pause heartbeat in `CarLifeSession` — phase 05;
- waiting for the car over the air (CarNet, tcp6) and command parsing in `BridgeService` — phase 10 (recovery).
