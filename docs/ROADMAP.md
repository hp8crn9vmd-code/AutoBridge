# AutoBridge development roadmap in phases

> **Current plan:** [the stable release](STABLE_PLAN.md) (shipped as 6.0.0) takes precedence over what follows. Audit
> report: [audit/01-baseline.md](audit/01-baseline.md).

Built on a full study of 5.0.0 (commit `6b943a4`) after checking its claims in the code. Each phase ended with a
release after a green build. Status is updated here with each release.

## Confirmed in the code

| Point | State in 5.0.0 |
|---|---|
| Huge files | AaBridge 3620 lines, SettingsScreen 2528, CarLifeSession 1869, BridgeService 1713 |
| Android Auto leftovers | `AA_ENABLED = false`, and 12 files still depended on `AaBridgeCore` |
| CONTENT_ENCRYPTION | Detected and logged only; the RSA/AES chain is not implemented |
| Size limits | Landscape up to 1920×1080, portrait up to 1080×1920; 2240×976 fell back to 1280×720 |
| Desktop recovery | Two attempts: after 1 s, then 3 s |
| "LINK WEAK" | Only written to the log |
| "Two apps" | Always left and right, even on a portrait screen |
| CI | Actions pinned by tags, not by hashes |

## Where we disagree with the study

- **Full screen on the Honda e:NS1:** the head unit (Alpine 31AA/31BA, Linux 3.14, no Android, no browser) decides the
  CarLife window. Photos showed the window between the status bar and the AC bar is nearly square, that a 16:9 frame
  fills only its top half, and that a commercial solution fills it entirely from the phone side. Hence the
  `SQUARE_1080` mode and the "Honda e:NS1" car preset (5.7.0, ADR 0105), waiting for confirmation in the car.
- **Encryption:** no car has asked for it in the logs so far, and it most likely needs Baidu keys. Postponed until it
  shows up in a real log.
- **Splitting files:** starts after the full test of phase 2, not before.
- **Estimated scores:** we rely on phase 2 measurements instead.

## What we take from DRIVELINK (ideas rewritten, no code copied)

We reviewed the `runtime/drivelink-android` branch (commit `fa12550`): about 40k lines of Python and 7.5k lines of
Kotlin/Java, mostly LAB models running on synthetic data that send no setting to the car
(`vehicleDispatchAuthorized = false`). So we take the idea and rewrite it in Kotlin on top of AutoBridge's real
engines, within the same phases, without a parallel plan. No Python code goes into the app, and no operational part of
DRIVELINK (handshake, encoder, UI, MainActivity) is moved. License: no code is copied, so there is no obstacle; if a
file is ever copied verbatim, the DRIVELINK owner licenses it under GPL-3.0 first.

| DRIVELINK idea | Where it goes | Built on in AutoBridge |
|---|---|---|
| Clear contracts between engines, and a "connection generation" that rejects late commands | Phase 3 | The existing `DesktopRecoveryPolicy` and `ProtocolHandshake` tokens |
| Verified Settings: requested, supported, applied, measured | Phase 4, first item | `VideoReport` (already carries requested, applied and measured video), then audio and touch |
| Screen Discovery: evidence from USB, HU_INFO and VIDEO_ENCODER_INIT; the unknown is not treated as confirmed | Phase 4 | `onHuInfo`, `onHuStatistic` and `ScreenProfiles` |
| Common Capabilities: the common minimum of the screen request, the encoder and the transport | Phase 4 | `EncoderLadder` and `BitratePolicy` (not replaced) |
| Smart Profiles: proven and failed settings, profile version, re-check when the screen changes | Phase 4 | `ScreenProfiles` and `EncoderMemory` |
| Display area and touch mapping tied to the current frame geometry | Phase 4 | `DesktopVideoGeometry` and the touch path in `CarLifeSession` |
| Anti-oscillation: consecutive confirmations, cool-down, a budget per connection | Phase 4 | Wraps `BitratePolicy`, heat and "LINK WEAK" |
| AUTO / MANUAL / SAFE: on failed verification, fall back to a proven conservative setting | Phase 4 | The current "Auto" and manual settings |
| Encrypted recovery hints (AES-GCM, Keystore, expiry) | Phase 5 | Last app and two-app mode after reconnecting |
| Priority of the car's own system | Phase 5 | Only signals we really receive (PAUSE, MODULE_CONTROL, subscribed car data), no assumed events |
| APK content and permission guard in CI | Phase 2 or 3 | The existing "Verify release signature" step |
| Diagnostics redaction | ongoing | `LogRedact`, extended to serial numbers and network names |

**What DRIVELINK does not solve:** the full screen on the Honda. It explicitly refuses to treat a large resolution as
permission to fill the screen and has no proven method.

## Phase 0: data from the car (no code)

- [ ] What happens when the cable is plugged with the phone locked: photo and log.
- [ ] Half-screen tests on the Honda: auto, 3:4, 5:6, 720×1280, 800×1280, and the `ГУ ПРОСИТ РАЗРЕШЕНИЕ` line from the log.
- [ ] The user's opinion of 5.0.0: speed, dock, two-app mode.

## Phase 1: quick improvements (5.1.0)

- [x] Two-app mode by screen orientation: on a portrait screen the map on top and the app below (ADR 0102).
- [x] Resolutions above the limits (like 2240×976): scaled down keeping the ratio to 1920×836 instead of 1280×720.
- [x] Desktop recovery: three attempts (1 s, 3 s, 8 s).
- [x] "LINK WEAK": immediate bitrate drop ×0.7, then a gradual return when stable.
- [x] MAC addresses hidden in the shared log and report (the last two bytes stay).
- [x] CI actions pinned by commit hashes.
- [x] Auto start on connect: background start without the app window (ADR 0117), reopen after a USB drop (ADR 0121).
- [x] Gradle library hash verification: moved to phase 2.

## Phase 2: measurement and testing (5.2.0, ADR 0103)

- [x] The app's real protocol code (Kotlin) against the car simulator (Python) in CI: authentication, video, touch, disconnect.
  The full session with all its parts (MediaCodec and the service) needs Android, so it stays for the stand and the car.
- [x] 100 consecutive connects and disconnects in the simulator, with handshake time (median and p95).
- [x] Phone measurements every 30 s in the log: touch to next frame, CPU, memory, thread count.
- [x] The number of frames actually received is compared with the frames sent in the test.
- [x] `verification-metadata.xml`: generated by CI and committed.
- [x] Android lint with a baseline (ADR 0119).

## Phase 3: splitting the core (no behaviour change, ADR 0104)

- [ ] CarLifeSession: handshake, video, audio, touch, heartbeat.
  - [x] Touch and car buttons → `CarLifeTouchInput` (5.3.0).
  - [x] Phone info for the handshake → `PhoneDeviceInfo` (5.3.0).
  - [x] Phone heat monitoring → `ThermalMonitor` with tests (5.4.0).
  - [ ] The video path.
- [ ] BridgeService: lifecycle, transport, desktop.
- [ ] Moving what is shared from the Android Auto core into an independent core, and deleting the rest.
  - [x] Head-unit flags → `HuQuirks` (ADR 0122 step 1). Further steps after the car test.
- [ ] SettingsScreen: one screen per section.
  - [x] "Over the air" → `WirelessSettings` (5.3.0): the file went from 2528 lines to 1673.
  - [x] "Equalizer" → `EqualizerSection` (5.5.0): 1536 lines.
  - [x] "Sound" → `SoundSection` (5.6.0): 1381 lines.
- [ ] DRIVELINK's "connection generation": one token that rejects old-session commands in every split part.

## Phase 4: settings built on the screen's capabilities

- [ ] A stronger screen identity: name, channel, size, version, device id.
- [ ] A broader memory per screen: every successful video, audio and performance setting.
- [ ] Verifying settings: requested, then applied, then sent, and correcting the difference.
- [ ] CarPreset becomes hints, not a condition.

## Phase 5: protocol and safety

- [ ] A driving policy if the car sends speed or gear.
- [ ] CONTENT_ENCRYPTION if it shows up in a real car log.
- [ ] Half screen on the Honda: the square 1080×1080 mode and the "Honda e:NS1" preset are ready (5.7.0); the size is tuned from the car's photos and log.
