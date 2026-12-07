# AutoBridge architecture

A map for whoever opens the repository for the first time (a person or Claude): what lives where, how data flows,
what must not break. Why things are done this way — [docs/adr/](adr/README.md). Protocols — `docs/carlife-protocol.md`,
`docs/carlife-v2-handshake.md`, `docs/aa-headunit.md` (historical).

Code is referenced by class and function names, not line numbers: those go stale quickly. Search with grep or LSP.
`$P` = `android/app/src/main/java/com/autobridge/app`.

## What it is

The phone speaks Baidu CarLife to the head unit and shows its own desktop (launcher, navigation, music, phone apps) on a
virtual display, encoded as H.264:

```
car head unit  ⇄  CarLife (USB AOA or Wi-Fi)  ⇄  AutoBridge (BridgeService, CarLifeSession, AaBridgeCore)  ⇄  virtual desktop
```

To the head unit AutoBridge is a phone running Baidu CarLife (MD). AutoBridge is a fork of Headswap, which bridged
CarLife to Android Auto over TCP 127.0.0.1:5277; the Android Auto protocol stack has been removed. The bridge core still
carries "AA" in its names (`aa/`, `AaBridgeCore`) for history (ADR 0122).

The head unit talks CarLife, so only what CarLife has a message for reaches the phone: there is no headlight sensor
(only CHANGE_MD_THEME), no gear or reverse, no speed; car data is never requested blindly (ADR 0010). Before promising a
feature, check that CarLife has a message for it.

## Stack and build

- Modules `:app` and `:emulator` (`android/`); `:app` minSdk 33 (desktop mode only, Android 13+), target 37, Java 17
  (CI builds on JDK 21).
- Phone screens are not Compose: `MainActivity : android.app.Activity`, screens built in code (`ui/Kit.kt`,
  `ui/Screen.kt`). The head-unit screen (launcher, `launcher/`) is Compose. From AndroidX only annotation, Compose,
  activity-compose and car.app.
  Strings: only `res/values` (en) and `values-ar`, edited together (no other languages in the repository). Texts the head
  unit shows (bridge placeholder, desktop errors) also come from resources, not literals in code.
- Variants: `debug`, `release`, `smoke` (a debug build type with the `.smoke` suffix, installs next to release).
  No flavors. `-Pwlbeta=false` turns wireless off.
- Release signing — the key from GitHub Secrets in CI (ADR 0091); locally `~/.android-keys/headswap-release.properties`.
- CI (`.github/workflows/android.yml`): build, app and emulator unit tests, lint against `app/lint-baseline.xml` (a new
  error fails the build, ADR 0119), the Python head-unit simulator, signature check, SHA-256 verification of dependencies
  (`gradle/verification-metadata.xml`, ADR 0103). A push to main with a new `versionName` publishes release `vX.Y.Z`; the
  release description is `docs/release-notes/X.Y.Z.md` if the file exists. A new emulator `versionName` publishes
  `emulator-vX.Y.Z`.
- Tests: `cd android; ./gradlew testDebugUnitTest` (JUnit4, `android/app/src/test/...`). Python: `pc-headunit/tests/`,
  `python -X utf8 -m unittest tools/test_logdiag.py`. UI on the head-unit stand (phone over USB):
  `cd pc-headunit; python -m pytest autotest/scenarios --lang all` — README in `pc-headunit/autotest/`, ADR 0042.

## Packages

| Where | What |
|---|---|
| `$P/` (root) | The CarLife side and the service. `BridgeService` — the orchestrator (one-off notices — `ServiceNotices`, box mode — `BoxLink`, dongle — `DongleLink`, desktop recovery — `DesktopRecovery`, ADR 0109). `UsbAttachActivity` — USB accessory events without a window (ADR 0117). `CarLifeSession` — one session with the head unit (touch — `CarLifeTouchInput`, MD_INFO — `PhoneDeviceInfo`, ADR 0104; encoder ladder — `DesktopEncoderLadder`, metadata — `CarLifeMeta`, heat — `SessionThermal`, ADR 0109). `SettingsLedger` — the session settings record "requested · head unit · applied · measured" (ADR 0112). `Handshake`, `HuAuth` — handshake and HU_AUTHEN. `Protocol.kt` (`Ch`, `Msg`, `Wire`, `FrameParser`), `Proto.kt` (own protobuf). `VideoSource` — the placeholder before the desktop picture (icon only, ADR 0115). `AppLog`, `CrashLog`. |
| `$P/aa/` | The bridge core (historically the AA side). `AaBridge.kt` (`AaBridgeCore` — all wiring; head-unit flags in `HuQuirks`), `BridgeHost` (keeps the core between CarLife sessions). Video: `AaTranscoder`, `GlRelay`, `FeedQueue`, `SpsCrop`, `VideoMode`, `CarPreset`, `BitratePolicy`, `CongestionFps` (frame-rate cap from link congestion, ADR 0142), `IdrBitrateCeiling`, `ThermalThrottle`. Audio: `MusicResampler`, `Equalizer`, `TtsPreroll`, `NavChannel` (h1318: "Navigation prompts" in "Sound and microphone", modes VR/TTS/MIX, default TTS — ADR 0066, 0071; flag `navVr` in `AaBridgeCore`). Microphone: `AaMicRouter`, `PhoneMicCapture`. Metadata: `AaMeta` (`MetaRelay`). Touch: `TouchDecimator`, `TouchFingers`. Music before CarLife: `MediaPcmChain`. Settings: `AaSettings` (`AaPrefs`). |
| `$P/link/` | Transport to the head unit. `CarTransport` + `TransportCaps`, `StreamTransport` (USB and debug TCP, one stream, priority queue `SendQueue`, ADR 0089), `WriteWatch` (a stuck write → "LINK WEAK"), `MultiSocketTransport` (wireless, 6 sockets), `UsbReopenPolicy` (ADR 0121), cable diagnostics `UsbCable` (`UsbCableProbe`, `UsbCableVerdict`; driven by `UsbCableWatch` in the root package, ADR 0126). `link/bt` — RFCOMM `carlife`, joining Wi-Fi Direct (`CarlifeBtProbe`, `P2pJoin`). `link/car` — the selected car, auto start on ACL and on CDM presence (`CarPresenceService`, ADR 0126; duplicates dropped by `LinkDedup`), "car Wi-Fi" (`CarProfile`, `CarAclReceiver`, `CarNetwork`, `CarLogic`); the chosen wireless method `WlMode`/`WlModePrefs`, the screen stage `CarLifeState.wlStage` (`WlStage`), the "Over the air" screen logic `WlScreenLogic`; car internet through the hotspot `CarInternet` (`CarInternetState`, Home cards, ADR 0126). `link/box` — box in USB: AA-wireless handshake over RFCOMM (`BoxHandshake`), TCP to the box address (`BoxConnector`), box flasher (`BoxFlasher` + pure `BoxFlashProto`, ADR 0075). `link/wifi` — beacon `HotspotBeacon` (UDP 7999), `HotspotDetect`. `link/diag/WLog` — the wireless log. |
| `$P/ui/` | Screens (`HomeScreen`, `OnboardingScreen`, `SettingsScreen`, `DevScreen`, `DiagScreen`, `CarChooser`), pure logic (`HeadswapState`/`HomeLogic`, `Readiness`), `LogShare` (log zip, MACs hidden by `LogRedact`), sections "Over the air", "Equalizer", "Sound" — `WirelessSettings`, `EqualizerSection`, `SoundSection` (ADR 0104). |
| `$P/launcher/` | The car desktop (Compose): `LauncherRoot`, `AppDock`/`AppDockLogic` (dock on any edge, ADR 0118), `GlassHome`, `LauncherModel`, `LauncherPrefs`, `LauncherActions`, child windows `EmbedHost`. |
| `$P/dex/` | The virtual desktop: activation, VDM host, `DelegatedDexConnector`, `PhoneActivationService` (USB-only activation via 5555, ADR 0116). |
| `$P/carapp/` | Own Car App Library host for the desktop navigator (ADR 0021). `CarAppCatalog` (CarAppService + NAVIGATION lookup), `CarAppSession` (one session: bind → handshake → create/start/resume, surface, areas, Trip → `aa/DesktopNavHints`), `CarAppHost` (facade for the launcher), `CarUiMapper` + `CarUi` (templates → a Compose model), `CarAppLogic` (pure: areas, dpi, verdicts). Templates are drawn by `launcher/NavHostUi.kt`. |
| `$P/report/` | Automatic report upload to the private reports repository (ADR 0146): `ReportUpload` (queue, HTTP), `ReportUploadPrefs` (repository, token), pure `ReportUploadLogic` (path, request body, HTTP outcome). |
| `$P/diag/` | `LogDiag` — the Kotlin port of `tools/logdiag.py`, same rules. |
| `$P/update/` | `UpdateLogic` (GitHub releases/latest, pure), `Updater` (download, mandatory SHA-256 from the API digest or the `.sha256` file, signer check against the installed app, PackageInstaller; checks on open, no manual button). ADR 0012, 0132. |
| `$P/metrics/` | Measurement lines `M <area> <event> k=v t=` (`Metrics`), the per-session summary (`SessionSummary`: `M session summary` + `session-<time>.json`, in the report zip under `sessions/`), files `MetricsStore`. User experience (`UxLogic`, the summary's `ux` block: screen changes, dock taps, first frames, jank/freezes, crashes, memory, current, phone use, task conflicts): ADR 0138. |
| `src/debug`, `src/release` | `DebugTransport.kt`: in debug — TCP to the head-unit emulator, in release — a stub. |
| `pc-headunit/` | Python. `hu.py` — an AA head unit for the PC (golden `golden.txt` for tests). `carlife_hu.py` — a CarLife head-unit emulator for testing the bridge (`--summary-json` for `HuEmulatorE2eTest`, ADR 0103). `stand.ps1` — the stand in one command (smoke on the phone + head-unit window; `-PrepareOnly` — phone preparation only). `autotest/` — UI tests without an LLM: `Stand` (taps, head-unit buttons, Windows OCR, comparison with references `refs/<hu>-<W>x<H>/<lang>/`), `strings.py` (strings by key from `res/values*`), pytest scenarios in `autotest/scenarios`. |
| `android/emulator/` | CarLife head-unit emulator for a tablet (ADR 0093), a separate APK `com.autobridge.emulator`, releases `emulator-vX.Y.Z`. `proto/` — pure Kotlin, a port of `carlife_hu.py` (`Wire`, `HuSession`, `HuProfile` — cars by channel/HU_INFO, `HuEngine`, `Stats`, `Resilience`: reconnect backoff and decoder recovery, ADR 0123); `usb/` — switching the phone to AOA and bulk transfers (the first write waits up to 30 s for the phone's app, `WritePatience`, ADR 0120); `net/Tcp6Link` — CarLife over Wi-Fi (6 sockets, beacon UDP 7999); `adb/` — an ADB host over USB and Wi-Fi (`AdbTcp`) for `tcpip:` and `shell:` (ADR 0113, 0114); `media/` — MediaCodec, AudioTrack, microphone; `MainActivity` — screens in code. |
| `tools/` | `logdiag.py` + `logdiag_rules.json` (why a session dropped, from the log), `logdigest.py` (log summary). |

Three core files are large: `AaBridge.kt` (~2900 lines), `CarLifeSession.kt` (~1500), `BridgeService.kt` (~1380);
splitting continues per ADR 0122. Read them by the function you need, not as a whole.

## Data flow

**1. Start.** USB: the head unit switches the phone to the Baidu/CarLife accessory → `USB_ACCESSORY_ATTACHED` in
`UsbAttachActivity` (no window; the `MainActivity` window only without onboarding or permission, ADR 0117) →
`Actions.scan` → permission → `BridgeService.onStartCommand` → `command()` → `startSession(StreamTransport.fromPfd(...))`.
A USB session drop with the cable in: `UsbReopenPolicy` reopens the accessory after 1.5 / 4 / 10 s (ADR 0121).
Wireless: a button (`ACTION_WIFI_B`), the selected car's ACL or CDM presence (`CarAclReceiver` / `CarPresenceService` → `CarAclReceiver.onLink` → `ACTION_WIFI_B_AUTO`) or opening the
app without a live service while the car is near over BT (`CarAutoStart.onOpen` + `CarBtState.check`; after a force stop
no ACL arrives) → `startWifiB` → `startTcp6`.
Box: the selected box's ACL or opening the app without a live service (`CarAutoStart.onOpen` from
`MainActivity.onResume`; after a force stop no ACL arrives) (both `ACTION_BOX_AUTO`) or right after choosing it
(`ACTION_BOX`) → `BoxConnector`.
Flashing the box ("Over the air" → "Box in USB", while the box is not flashed or a rollback is needed): `BoxFlasher`
(singleton, one thread, fields `step`/`progress`/`boxName`/`wrong` polled by the screen's tick) downloads the `.swu` from
the GitHub pre-release `smartbox-fw-1` into `cacheDir/boxfw` (size and md5 are fixed in `BoxFlashProto`), joins the box's
Wi-Fi via `WifiNetworkSpecifier` (no `bindProcessToNetwork`), asks `getversion` (needs `platform`=AK3918AN and
`custom`=suding), after confirmation uploads chunks to `downfile.cgi`, calls `submition.cgi` and `reboot.cgi`, and waits
for the box to return. `WlModePrefs.boxFlashed` (+ `boxFlashedName`) selects the screen row: A (not flashed) / B (flashed,
not chosen) / C (chosen); "Forget" and a mode change do not reset it; a box remembered in BOX mode counts as flashed. The
box panel is http, allowed in `network_security_config.xml` only for 192.168.1.101.
The cable beats wireless. After the cable drops with the car near over BT — switch to wireless after 3 s.

**2. Wireless transport.** The phone listens on 6 ports (CMD 7240, VIDEO 8240, MEDIA 9240, TTS 9241, VR 9242,
TOUCH 9340); the head unit connects as the client. How phone and head unit end up in one network:
(a) BT RFCOMM `carlife` + joining the head unit's P2P group (Mazda G6S); (b) the phone's hotspot + the `HotspotBeacon`
beacon; (c) "car Wi-Fi" — the phone joins the head unit's network (`CarNetwork`, VW). If it is already in the previous
session's subnet, the network is kept without a specifier: a second connection changes the MAC and the head unit creates a
new device (ADR 0053). An instant "no network" refusal on a known network is retried after 5, 10, then 20 s
(`CarNetPolicy.retryMs`, ADR 0079); (d) "box in USB" — an adapter in the car's port presents itself as a Bluetooth
device; the phone does the AA-wireless handshake over RFCOMM, joins the box's Wi-Fi and connects over TCP (`link/box`).
The user picks one of the four methods once (a–d, in "Over the air", `WlMode`); a box is picked as a Bluetooth device,
like the car in (a). ADR 0014, 0070.

**3. CarLife session** (`CarLifeSession.onCmd`):
HU_PROTOCOL_VERSION → start batch (`Handshake.startBatch`) → HU_INFO and STATISTIC_INFO (the head unit is identified
here, see below) → HU_AUTHEN → `HuAuth` → FEATURE_CONFIG (AUDIO_TRANSMISSION_MODE=1 — audio over BT, not sent over USB)
→ VIDEO_ENCODER_INIT (the size comes from the video mode, not from the head unit; the head unit's size is only
remembered) → START (none within 1.5 s — we start ourselves) → PAUSE/START/RESET along the way → MD_EXIT.

**4. Desktop.** `BridgeService.startDesktopSession` → `createDesktopHost` → `BridgeHost` with `AaBridgeCore` and the
virtual display (`dex/`). The core outlives a CarLife session for 8 s (grace) so a returning cable reuses it.

**5. Video** (`AaBridgeCore.onFrame` → `aaFrame`):
- *Own launcher*: the phone encodes the Surface once; CR-V 2026 presets cap the bitrate — `VideoGeometry.bitrate`
  (WIDE_HD 6 Mbit/s) and on Wi-Fi start at the cap without ramping; other cars keep the 8 Mbit/s policy (ADR 0039).
- *Transcoding* (ADR 0004): `feedTranscoder` → `AaTranscoder` (decoder → `GlRelay` → encoder, a frame repeat every
  100 ms, thread `aa-trans-feed` via `FeedQueue` — ADR 0011) → `onEncoderFrame` → head unit.
- *Passthrough* (ADR 0018): `passthroughFrame`; margins are cut by `SpsCrop` editing the SPS; the own IDR (`IdrSplice`,
  ADR 0005) was removed in 1.0.2 (ADR 0107).
- To the head unit: `CarLifeSession.sendVideo` → `AnnexB.fixSps` → `sendVideoData`. Queue overflow (>30 frames or
  ~500 ms) — frames are dropped until the next IDR.
- "Passthrough or transcoding" is decided in four places: `AaPrefs.transcode`, `VideoGeometry.effective()`,
  `BridgeService.startSession` (a mode that cannot be cropped forces transcoding), head-unit runtime flags (Pioneer, Mobis).

**6. Audio.** Desktop media → CarLife MEDIA(3), speech → CarLife TTS(4). Music 48 kHz stereo (resampled by
`MusicResampler` for 44.1/32/24/22), TTS 16 kHz mono. Order as in Baidu: MODULE_STATUS NAVI=1 before TTS, TTS_STOP with a
1.5 s delay.

**7. Microphone.** The head unit sends VR_MIC_DATA (PCM16 16 kHz) → `AaMicRouter`. Modes car/phone/auto (auto: after 2 s
of silence from the head unit — the phone microphone).

**8. Touch.** `CarLifeTouchInput.onTouch` → `AaBridgeCore.onCarlifeTouch` → `TouchDecimator` → `TouchFingers.dispatch` →
`VideoGeometry.mapTouch` → the desktop. Steering-wheel keys — `onCarlifeHardKey`.
On the desktop `VolumeSwipe` comes before the decimator: two fingers at the right edge change the phone's media volume
(`DesktopMedia.adjustVolume`), always on the Vezel, otherwise by `AaPrefs.volumeSwipe` (ADR 0038).
Then `RailSwipe`: one finger, a horizontal swipe from the 10–35% corridor (return 0–35%) × 30–70% of the frame hides or
returns the launcher rail (`DesktopKeys.Rail` → `LauncherModel.railHidden`); the touch is not delayed, CANCEL after
recognition (ADR 0062).

**9. Navigation and the cluster.** Navigation hints → `MetaRelay` → `sendNaviTurn` (NAVI_NEXT_TURN_INFO), only after the
head unit subscribes. Honda: `HondaClusterRoad` shortens the street name for the cluster.

**10. Media metadata.** → `MetaRelay` → `sendMediaInfo` (JPEG cover < 30 KB).

**11. End.** USB drop/EOF → `BridgeService.onSessionClosed` → `BridgeHost` keeps the core alive for 8 s and hands it to
the new session; with the cable still in, `UsbReopenPolicy` reopens the accessory.

## Workarounds for specific head units

Rule: a workaround is enabled only on the head unit where it was found, by a flag (ADR 0006). Exception from
`CLAUDE.md`: brand fixes apply to all models and channels of the brand (Honda is detected by the channel prefix 2077/2083).

The head unit is identified in `AaBridgeCore.onHuInfo` (manufacturer/model/product/board from HU_INFO) and
`onHuStatistic` (`STATISTIC_INFO.channel` — effectively the head unit's firmware) through the data table
`aa/HuProfiles.kt` (ADR 0126, phase 4): each row maps HU_INFO fields or channels to a `HuQuirks` flag, with its
one-time log line and forced transcoding. Flags live in `HuQuirks` (`var hu* by quirks::hu*` in `AaBridgeCore`),
channel constants in its companion. The VW ID cap (`huVw20082138`) stays code: a BT name + channel pair and a preset.

**Adding a head unit:**
1. A channel/name constant in the `AaBridgeCore` companion.
2. A field in `HuQuirks` (and its entry in `HuQuirks.byName`) and `var huXxx by quirks::huXxx` in `AaBridgeCore`.
   For an existing behaviour on one more head unit, skip this: add the channel or HU_INFO match to that flag's row.
3. The reset is automatic (`HuQuirks.reset()` from `attach()`; `HuQuirksTest` checks every field). The core outlives a
   CarLife session (8 s grace); without the reset a flag would leak to the next head unit.
4. A row in `HuProfiles.ALL` (`HuProfilesTest` fails if a flag has no row or a row names no flag).
5. Behaviour — in `CarLifeSession` (caps, chunking, heartbeat) or in the core.
6. A test in `aa/AaBridgeTest.kt` and the channel in `HuProfilesTest`.
7. Optionally a `CarPreset` and strings in en/ar.

Resolution presets — enum `VideoMode` (R720 by default, R800, R1024, R1080, WIDE*, WIDE_2_1, WIDE_640, WIDE_976,
PORTRAIT_960/1152, SQUARE_1080 for the Honda e:NS1 window — ADR 0105). Cars — enum `CarPreset`: choosing one writes
transcode/videoMode/DPI/fps/musicRate at once. **Enums are stored in prefs by name — never rename them.**

## Logs

- `AppLog`: logcat `Headswap` + file `headswap-<date>.log` in external files. `AppLog.msg` writes
  `RX|TX <CHANNEL> 0x… NAME len=…`. `WLog`: lines `WL <phase> <event> k=v`. `CrashLog`: crashes and causes of past
  process deaths (`low_memory`). Every line goes through `LogDigits.ascii`: Western digits on an Arabic phone (ADR 0134).
- The user report — a zip from `LogShare` (`device.txt`, up to 5 logs of 4 MiB from the end, `wireless.log`), MAC
  addresses masked by `LogRedact` (ADR 0102). End-to-end protocol test against the head-unit emulator —
  `HuEmulatorE2eTest`; the `ресурсы:` line in the log (CPU, memory, touch→frame) — `SessionMeter` (ADR 0103).
- Automatic upload (ADR 0146, off until set up on the developer screen): `report/ReportUpload` queues the same zip
  (2 newest logs) in `filesDir/report-outbox` after every session (`CarLifeSession` close) and sends it with the GitHub
  contents API to the private `hp8crn9vmd-code/AutoBridgeReport`; that repository's `Analyze reports` workflow runs
  `logdiag`/`logdigest`/`carmetrics`/`metrics` on each zip. The token is typed in on the phone, never in the APK.
- Log landmarks (still Russian; they are a contract with `tools/logdiag_rules.json`): `== USB_ACCESSORY_ATTACHED`,
  `сессия: старт`, `== РЕЗЮМЕ СЕССИИ (N с, причина: …)`, `== HU_INFO:`, `== STATISTIC_INFO:`,
  `== ГУ ПРОСИТ РАЗРЕШЕНИЕ` (the head unit's requested size), `VIDEO_ENCODER_PAUSE`, `шлю пустой VIDEO_HEARTBEAT`,
  `BRIDGE IDR -> CarLife`, `EOF (ГУ закрыла сокет)`, `USB: повторно открываю аксессуар` (ADR 0121). EIO is the system
  IOException text from `StreamTransport` ("read/write error: …").
- **Start log analysis with `tools/logdiag.py`**, then `logdigest.py`. The rules are shared with the app
  (`tools/logdiag_rules.json` → assets via `copyLogdiagRules`). **The log line format is a contract:** change a line —
  fix its markers in the JSON (ADR 0016).

## Invariants (do not break)

- **User space only (ADR 0126).** No root, su, Magisk, boot image or SELinux changes, no firmware of the phone, the head unit or a TBox (the user's own adapter box flasher, ADR 0075, is the one exception), no system uid or privileged permissions; `NoRootGuardTest` holds the permission allowlist.
- **Lost a video frame — send no P-frames**, wait for an IDR (an IDR request at most once per 1.5 s).
- **All H.264 to the head unit goes through `AnnexB.fixSps`**: head units do not accept the SPS from Exynos.
- **Never send CAR_DATA_START blindly.** The code has none now; a blind START froze video on the Vezel. Only on RSP and
  only for declared modules (ADR 0010).
- **Packets to the head unit ≤ 16 KiB** (`Wire.CHUNK`), some head units need less (ADR 0009).
- **Head-unit flags are reset in `attach()`** (via `HuQuirks.reset()`).
- **Only the main thread touches `BridgeService` state**; callbacks from other threads go through `main.post`.
- Crop modes in passthrough work only through the SPS crop (`spsCropable`), otherwise fall back to R720.
- **Own Car App host: visible ≠ stable** (otherwise 2GIS hides the speed limit, cameras, mini-map), one full-screen
  surface with a cut-out, onSurfaceDestroyed first, then unbind. ADR 0021. Only a navigator with "Hints on the cluster"
  enabled goes into the host, otherwise a window. ADR 0028.
- **The host needs its own `android.car.permission.TEMPLATE_RENDERER`** in the manifest (declare and request), otherwise
  navigators with a host list (Yandex) answer "Unknown host" in the handshake. ADR 0022.
- **Android 17: the desktop display is created by the shell VirtualDevice host** (`dex/VdmHostMain`, uid 2000) through
  `VdmHostLink`; without the host the display goes to group 0 and turns off with the phone. The host lives in the adbd
  group and dies on every USB mode change; `VdmHostRestart` restarts it through its own wireless debugging, which on 17
  needs "USB debugging" (required only on Samsung). ADR 0033. On Android 16 the host is enabled by hand in "For
  developers" on any phone (`VdmHostPolicy.optInAvailable`, ADR 0074). The host dying with the desktop open:
  `VdmHostLink` remembers lost displays, `requireTrustedDisplay`/`resize` throw `VdmHostLink.HOST_RESTARTING`, on vivo
  `DelegatedDexConnector.failureKind` gives `VDM_HOST_RESTARTING` (no USB/screen checks in `canRecoverDesktop`),
  `DesktopRecoveryPolicy` (a budget of 2 attempts, renewed after 30 s of desktop life) recreates the desktop; the new
  display waits for the host (`awaitHost`). ADR 0083.
- **Desktop activation lives in the main process** (`DelegatedDesktopInstrumentation`): the process is killed — no
  activation. Against swiping away — "Hide AutoBridge from Recents" (ADR 0072). "Restore activation":
  `PhoneActivation.maybeAutoReactivate` from `MainActivity.onResume`, without a code, at most once per 5 minutes; after
  activation from the phone `VdmHostRestart.pinAfterActivation` pins 5555 on any brand (ADR 0073); with 5555 open,
  activation works over USB only (ADR 0116).
- Passwords, SSIDs and keys are never logged.
- **Incoming frames from the head unit ≤ `Wire.MAX_RX_LEN` (1 MiB):** the header length is allocated at once; larger —
  disconnect.
- **Debug `cmd` commands in `MainActivity` work only in debug/smoke**; in release — the allowlist
  `MainActivity.RELEASE_CMDS` (commands the app sends to itself). ADR 0064.
- **A car window prefers the app's copy from another profile** (`dex/SpaceProbe.copyOf`, `launchChildAppInProfile`),
  falling back to the main copy; log `SPACE …`. ADR 0129.
- **AutoBridge closes or moves only its own tasks** (`dex/TaskOwnership.mayTouch`): tasks on its displays, or phone
  tasks its action created (not in the snapshot before it, or claimed). Never a phone task by package name. ADR 0127.

## Symptom → where to look

| Symptom | Where |
|---|---|
| Cable plugged in, nothing happens, no `USB_ACCESSORY_ATTACHED` | log `USB КАБЕЛЬ: … вывод=` (`UsbCableWatch`): `NO_DATA` - charge-only cable/port, `DATA_NO_ACCESSORY` - the head unit did not switch to CarLife; log diagnosis `usb_no_data` / `usb_no_aoa`; ADR 0126 |
| EIO seconds after PAUSE | heartbeat on PAUSE: `CarLifeSession.pauseHeartbeat`, flag `huVw20082120`; ADR 0007 |
| EIO right after a large IDR | `IdrBitrateCeiling`, caps by channel (`HuBitrateCeilings`); ADR 0008 |
| USB session drops while the cable is in | `UsbReopenPolicy` in `BridgeService.onSessionClosed`; log `USB: повторно открываю аксессуар`; ADR 0121 |
| Desktop: the voice button is silent / Alice not in the panel | `AaBridgeCore.phoneAssistant` → `DesktopKeys.voice` → `LauncherActions.toggleAssistant`, slot `EmbedHost.alice`; fallback `dex/PhoneAssistant`; log `ASSIST`, `EMBED alice`; ADR 0026 |
| A route from Alice not in the tile / stuck on the phone | `LauncherActions.assistantOpened`, `carapp/RouteIntent`, `CarAppSession.newIntent` (a repeated getTemplate), `PhoneAssistant.closePhoneTasks`; log `ASSIST маршрут`, `CARAPP onNewIntent`; ADR 0026 |
| Player over the navigator: no plate / wrong place / buttons press the map | `launcher/NavPlayerPlateUi.kt` (a layer over `EmbedLayers`, under the notification shade), `NavPlayerPlate` in `LauncherLogic` (visibility, default place, drag fractions), polling `MusicPolling`; on the Car App host only the route screen, size and place above the arrival from `CarNavPlate` (`NavHostUi.kt`); ADR 0063, 0068 |
| "Alice voice only": silent on the lock screen / the plate lies | `LauncherActions.voiceOnly` (hidden slot `alice`, a 1×1 layer, `assistantHidden`), `PhoneAssistant.watch` (moving Yandex's MainActivity), `launcher/AliceVoice` (states from the microphone, speech and `DesktopAudioState.level`), `AliceVoiceUi`; log `ASSIST скрытая`, `ASSIST плашка`; ADR 0034 |
| Voice button without Yandex: nothing happens / Gemini wanted | Without Alice the voice button is voice typing (`LauncherActions.toggleAssistant` → `VoiceType`). Gemini has no special handling: it is a regular app chosen for the car screen (ADR 0136) |
| An app in the car window closes by itself ~2 s after opening / opens wait 8 s unconfirmed | The app handed its screen to another package (Gemini → the Google app's assistant): `DelegatedDesktopPolicy.taskState` (4 = `HANDED_OFF`), `EmbedHost.handOff`, `TaskCheck.handedOff`; log `передача экрана`, `M app handoff`; ADR 0137 |
| An app loses its screen on switching / the map restarts when shown again / first tap slow | Dock taps switch (`EmbeddedDisplayPolicy.launchFlags`), the hidden window keeps its texture (`EmbedHost.textureKept`), dock apps are pre-launched at connection (`LauncherModel.schedulePrewarm`, `PrewarmLogic`); log `предзапуск`, `M app prewarm`, `M app texture-kept`; ADR 0140 |
| Desktop: the launcher navigator's voice mixed with music / the head unit's knob not separate (h1318) | `DesktopAudioLoopback` (two mixes of one policy: media without navigators and navigator apps' audio by uid (`NavigatorPick.KNOWN`+`KNOWN_ZH`; Yandex speaks as USAGE_MEDIA, not NAVIGATION_GUIDANCE); no nav mix → one mix as before, `navRecord` = null; with `NavChannel.MIX` the nav mix is not opened (`withNav = false`), voice in MEDIA, ADR 0071), thread `headswap-nav-audio` in `DesktopAudioCapture.runNav` → `NavPcmDownmix` (stereo 48 kHz → mono 16 kHz) → `core.onAudio*(CH_AUDIO_SPEECH)` → `navChannelProvider` (VR/TTS), `desktopVoiceStatus` keeps VR=1 for the Alice panel; log `DESKTOP h1318`, `BRIDGE h1318` |
| USB stalls after a large packet | chunking `Wire.CHUNK`, `huMazda20622111`, `huBonAuto20362105`; ADR 0009, 0047 |
| Black screen after the reversing camera | a repeated IDR after the first (`SPS_CROP_KICK_MS`) and a key-frame request in `AaBridgeCore.tick`; the own IDR was removed (ADR 0107) |
| Margins, stretched, wrong size | `VideoMode`, `SpsCrop`, VIDEO_ENCODER_INIT in the log; the head unit's request — `== ГУ ПРОСИТ РАЗРЕШЕНИЕ` |
| Box in USB does not connect / "No box Wi-Fi" | `BoxConnector` (handshake `BoxHandshake`, direct TCP with a 30 s retry, re-arm 2 s after a session and 10 s after a failure), `WlStage.NO_LINK`; log `box-*`; ADR 0070 |
| Box flashing does not run / "Box does not fit" / "Box did not return" | `BoxFlasher` (steps `Step`), `BoxFlashProto` (`getversion` check, chunk names), log `box-flash-*`; ADR 0075 |
| Wireless drops | `MultiSocketTransport`, `P2pJoin`, `CarNetwork`, `WL` lines; a VPN breaks sockets |
| Sound silent / ducked | audio path in `AaBridgeCore`, AUDIO_TRANSMISSION_MODE, TTS_STOP; the source on the head unit |
| Desktop: after the car is off / the cord is pulled, music plays on the phone for a few seconds | pause on drop `dex/DesktopMusicPlayback.linkClosed` (before releasing the capture, USB and Wi-Fi tcp6) and `physicalDetach` (USB detach), tolerance `DesktopMusicUsbLink.pauseOnClose`, play after reconnect `DesktopMusicResumePolicy`; log `DESKTOP MUSIC: paused current session on …` / `no pause on … (reason)`; ADR 0061 |
| After a short stop the car screen opens on home instead of the last map / app (or the other way round) | `launcher/ResumeLogic` (30-minute limit, what is resumable), storage `LauncherPrefs.resumeArea` / `resumeAtMs`, written in `LauncherModel.go` and `noteLeftScreen` (from `LauncherActivity.onPause`), applied once per process in `LauncherModel.applyResume` after the first catalog load; log `LAUNCHER возобновление`; ADR 0131 |
| Audio over BT: music does not pause for the assistant / VR prompt | `aa/AssistantMusicHold` in `AaBridgeCore.assistantActive` (`AliceVoice.onActive`) and `onPhoneSpeech` (`AudioDiag.onSpeech`), "through AutoBridge" — `audioViaHuProvider`; log `BRIDGE … звук не через Headswap`, `BRIDGE голос договорил`, `AUDIO плееры`; ADR 0077 |
| No hints on the cluster | head-unit subscription, `MetaRelay.sendNaviTurn`, `HondaClusterRoad` |
| Text on the head unit not in the UI language | placeholder: `DelegatedDexConnector.text()` (`desk_ph_*`, `desk_err_*`); the connecting screen is the icon only (`ConnectScreen`, ADR 0115); language — `AppLocale` |
| The stand autotest fails | `out/autotest-*/<lang>/`: `steps/`, `fail/*-diff.png`, `actions.log`; "cut with an ellipsis" — a layout bug; README `pc-headunit/autotest` |
| Keyboard on the head unit split in half | desktop density `DesktopGeometryPolicy.density` (short side < 600 dp), ADR 0023 |
| Dock / "two windows": wrong icons, a window under the dock, the map not next to the app | `launcher/AppDock.kt` (`Dock`, `EmbedSplit`), sizes, touch cells and halves in `AppDockLogic` (compact dock, ADR 0130), root `LauncherRoot` (sky `skyBackground`, the area beside the dock, `DockSide` — ADR 0118), layers `EmbedUi.EmbedLayers`; "Phone" — `LauncherActions.dialerRef`; voice input — `VoiceType` (puts the previous clip back, ADR 0133), the keyboard in app windows — `DisplayIme.policyFor` and `LauncherPrefs.voiceOnlyTyping` (ADR 0096, 0128); ADR 0101; on a portrait area the windows stack (`AppDockLogic.stacked`, ADR 0102) |
| Head-unit knob/buttons do nothing in the own launcher | `DelegatedDexConnector.sendRotary/sendKey` → `DesktopKeys.sink` → `launcher/LauncherKnob` (focus in `Pressable`), codes in `KnobLogic`, ADR 0024; in a full-area window — `LauncherKnob.toWindow` → `EmbedHost.key` → `injectChildKey`, ADR 0037; two "Home" within 700 ms — the head unit's menu (`KnobLogic.doubleHome` → `LauncherActions.huDesktop`, log `HOME дважды`), ADR 0048 |
| Desktop: two-finger volume does not work | `VolumeSwipe` (30% zone on the right, step 1/12 of the height) in `AaBridgeCore.onCarlifeTouch`, switch `AaPrefs.volumeSwipe` / `huHondaVezel`, `DesktopMediaControl.adjustVolume`; log `жест громкости`, `BRIDGE громкость`; ADR 0038 |
| Desktop: the rail is gone / does not hide on swipe | `RailSwipe` (start corridor, thresholds) in `AaBridgeCore.onCarlifeTouch`, `DesktopKeys.Rail` → `LauncherKnob.hidden/setHidden`, `LauncherModel.railHidden` (not saved), `LauncherRoot`; log `свайп рейки`, `рейка лаунчера`; ADR 0062 |
| 2GIS on the desktop: no speed limit/cameras, splash stuck, "Restart 2GIS" | `carapp/CarAppSession` (areas, stop order), the "Restart navigator" button; ADR 0021 |
| Navigator in a window instead of the host, log `handshake: отказ ... Unknown host` | TEMPLATE_RENDERER in the manifest; ADR 0022 |
| A huge yellow arrow and icons, few labels in Yandex Navigator/Maps in a window | the child display buffer is larger than the window: `launcher/EmbedRenderPolicy.geometry` (400 / DPI, packages `MAP_PACKAGES`) in `EmbedHost.reconcileInternal`; log `EMBED ... крупнее для карты`; ADR 0050 |
| An app (Yandex Pro, Zvuk) as a narrow portrait column in a window; Gboard split in half in an app window | window density below the desktop's so the window is at least 600 dp wide: `launcher/EmbedRenderPolicy.wideDensity` in `EmbedHost.reconcileInternal`; log `EMBED ... окно создано ... dpi=131 (стол 200, окну ниже: 611 dp)`; the column stays below 366 px; ADR 0051 |
| An app in a window opened full-screen over the launcher, the rail does not come back on swipe (h1635, vivo A16) | the splash leaves the child display for the desktop display: `PhoneAssistant.pullBackApp` (8 s after starting the app slot, from `EmbedHost.reconcileInternal`) and the pure `dex/TaskPullback`; log `LAUNCHER активность ушла с экрана (onPause)` right after `EMBED app: запуск`, `EMBED app: возврат ...`, `EMBED app: задача N ... дисплей=`; ADR 0084 |
| Navigator map and buttons in a window too small / too large | navigators (`NavigatorPick.KNOWN`, `KNOWN_ZH`) get the desktop density × step: `EmbedRenderPolicy.geometry(step=)` ← `EmbedHost.mapScaleFor` ← prefs `map_scale:<package>`; log `EMBED nav: размер ... dpi=200 -> ... dpi=240`; Yandex — supersampling ADR 0050; ADR 0055 |
| Yandex Maps/Navigator ask for Plus, or the navigator in a window without hints | "Hints on the cluster" (prefs `nav_hints:<pkg>`, off by default for all) → `CarAppHost.allowFor` in `EmbedHost.carTargetFor`; ADR 0028 |
| Android 17: the head-unit screen turns off with the phone, log `группа=0`, `VDM хост завершился` | USB debugging (`adb_enabled=0`), `VdmHostLink`/`VdmHostRestart`, lines `VDM` and `VDMHOST`; ADR 0033; the host died with the desktop open (h1598, vivo) — `DESKTOP: VDM-хост перезапускается`, ADR 0083 |
| Navigator in the host: a bare map, no buttons/list | the template was not mapped (`CarUi.Unknown`): `carapp/CarUiMapper.map`, `cmd car_dump` |
| Brightness/contrast flicker, the picture "breathes" | `BitratePolicy`/`DesktopVideoQuality` (8 Mbit/s on Wi-Fi), ADR 0039; log `битрейт энкодера`, `бэклог`, `свой IDR ... не принят` |
| Touch misses / jerks | `VideoGeometry.mapTouch`, `TouchDecimator` |
| Apps start from scratch after a reconnect | `ChildParking`/`ChildParkPolicy` (ADR 0144): log `парковка:`, `M app park`; summary `parkAdopts`/`parkMisses` |
| Picture less smooth on a weak link | `CongestionFps` (ADR 0142): log `fps по загрузке канала`, `M video fps-cap`; summary `fpsDowns` |

Specific cars and past analyses are in the head-unit case base in Claude's memory (`memory/hu/INDEX.md`, outside the
repository: it holds user data).
