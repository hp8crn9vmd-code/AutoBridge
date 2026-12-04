# 0093. CarLife head-unit emulator as an Android module (`:emulator`), USB AOA first

Date: 2026-12-04

## Context

The user asked for a "real, strong" CarLife emulator in the AutoBridge repo. Until now there were two head units
without a car: `pc-headunit/carlife_hu.py` (PC, debug-TCP, used in CI) and the Stream repo's tablet app (a thin
viewer: fixed handshake replay from hex assets, no auth check, no microphone, no per-car identity). Neither
exercises AutoBridge the way a car does over a USB cable. Choices made with the user: full protocol, USB cable
first, a car-screen UI (mockup approved on the design canvas), a standalone module in this repo with its own
releases; the Stream repo stays as it is.

## Decision

- New gradle module `android/emulator` (package `com.autobridge.emulator`, minSdk 26, no AndroidX).
- `proto/` is pure Kotlin, ported byte-for-byte from `carlife_hu.py` and tested on the JVM against its bytes
  (protocol version, heartbeat, auth request, MD5 vector, STATISTIC_INFO, VIDEO_ENCODER_INIT, touch, hard keys):
  - `HuSession`: the HU state machine: HU_PROTOCOL_VERSION on connect, the init burst on MD_INFO, auth check
    (wrong answer = HU_AUTHEN_RESULT 0 and the session ends, as cars do), INIT_DONE size check, VIDEO_HEARTBEAT every
    second, pause/resume, touch, wheel keys, voice key (MODULE_CONTROL 4/1), car microphone only between
    MIC_RECORD_*_START and MIC_RECORD_END, music ducking under TTS/VR, MEDIA_INFO / navigation.
  - `HuProfile`: the cars AutoBridge has flags for, by STATISTIC_INFO channel and HU_INFO identity (Vezel, SEMIDRIVE
    X9, Desay G6S, VW CNS3, Mobis CCNC) plus "this screen" and portrait. Quirks are modelled where known: CNS3
    drops the link after ~5.6 s paused without VIDEO_HEARTBEAT from the phone. e:NS1 is left out: its real size is
    not known.
  - `HuEngine`: reader / writer / single session thread over any `LinkIo`; microphone is dropped first when the phone
    stops reading.
- Android side: `usb/` AOA host switch (51/52/53, Baidu/CarLife identity) and bulk link; `media/` MediaCodec on a
  SurfaceView with drop-to-next-IDR, one AudioTrack per channel, AudioRecord 16 kHz; `MainActivity` builds the three
  screens of the mockup in code (home, session with wheel-key bar, diagnostics with counters, protocol log, export).
  Leaving the app = the car's own screen: VIDEO_ENCODER_PAUSE, coming back = START. Auto-reconnect after a drop.
- Releases: CI tests and signs it with the release key (ADR 0091) and publishes `emulator-vX.Y.Z` with
  `carlife-emulator-X.Y.Z.apk`, never as "latest", because the AutoBridge updater reads the latest release.
  A push to main that does not change the app version now skips the app release with a notice instead of failing.

## Consequences

- AutoBridge can be driven over a real USB cable from a tablet with the identity of each supported car.
- Not yet run on a device at the time of writing: the first tablet test is the field check.
- Debug-TCP (ADB) and wireless links are not in this version; `LinkIo` is where they plug in.
- 2.1.0 (first tablet test, Redmi 15C): after auth the emulator subscribes to navigation/music data
  (CARLIFE_DATA_SUBSCRIBE -> DONE -> START) as cars do, Vezel to navigation only, as logged; without it the phone
  sends no MEDIA_INFO or next turn. MODULE_STATUS is decoded; resume time is kept apart from the first frame.
