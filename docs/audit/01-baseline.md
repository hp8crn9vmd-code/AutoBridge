# Phase 01 — audit report (baseline)

- **Baseline:** commit `c998b83`, version 5.7.0 (`autobridge-5.7.0.apk`, 31.4 MB; lab build 38.7 MB).
- **Scope:** read only. This phase changed no behaviour. The fixes proposed here are done in phases 02, 03 and 07.
- **Method:**
  - Text search in `android/app/src/main/java/com/autobridge/app`.
  - Manual check of every setting the engine does not read directly.
  - Performance numbers from the CI log of the same commit.

## 1. Code size

The app had 50,640 lines of Kotlin in these packages:

| Package | Files | Lines | Role |
|---|---|---|---|
| `aa` | 54 | 12,575 | Media core: video, audio, encoder, settings (historical name from Android Auto) |
| `launcher` | 42 | 7,832 | Car UI (Compose) |
| `ui` | 30 | 7,669 | Phone UI and settings |
| `dex` | 63 | 7,481 | Virtual desktop (VDM/Shizuku/adb) |
| root | 23 | 6,979 | `BridgeService`, `CarLifeSession` and the protocol |
| `link/*` | 28 | 4,679 | Bluetooth, Wi-Fi, CarLife box, auto start |
| `carapp` | 9 | 1,663 | Car App Library host for navigation |
| others | 13 | 1,762 | `diag`, `update`, `embed`, `notify`, `about`, `desktop` |

**Huge files:**

| File | Lines |
|---|---|
| `aa/AaBridge.kt` | 3620 |
| `CarLifeSession.kt` | 1781 |
| `BridgeService.kt` | 1713 |
| `ui/SettingsScreen.kt` | 1382 |
| `ui/WirelessSettings.kt` | 967 |
| `Protocol.kt` | 840 |
| `aa/AaMeta.kt` | 820 |

**Tests and documentation:** 127 test files with 1366 tests, and 103 ADR files.

## 2. Dependencies

No superfluous dependencies. Each one has a user in the code:

| Dependency | Why |
|---|---|
| `androidx.annotation` 1.8.1 | Annotations |
| `com.flyfishxu:kadb` 2.1.5 | Activating the desktop from the phone itself (wireless adb pairing) |
| `kotlinx-coroutines-core` 1.11.0 | Used only with `Kadb.pair` |
| Compose BOM 2025.10.01 (ui, foundation, runtime) and `activity-compose` 1.11.0 | Car UI, without material3 |
| `androidx.car.app` 1.7.0 | Car App host for navigation (ADR 0022) |
| `junit` and `org.json` | Tests only |

**Note for phase 02:** the weight of `coroutines` serves one call. Replacing it with a blocking call is to be studied if `kadb` allows it.

## 3. Permissions

The manifest declares 28 permissions:

| Permission | Used by | Verdict |
|---|---|---|
| `FOREGROUND_SERVICE`, `…_CONNECTED_DEVICE` | `BridgeService` | needed |
| `FOREGROUND_SERVICE_MICROPHONE`, `RECORD_AUDIO` | Car microphone (`SoundSection`, `Readiness`) | needed |
| `INTERNET`, network/Wi-Fi (4), `ACCESS_LOCAL_NETWORK` | Wireless link, updates and local adb | needed |
| `POST_NOTIFICATIONS`, `WAKE_LOCK` | Persistent notification and `DisplayWakeLocks` | needed |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` (up to API 30) and `BLUETOOTH_CONNECT` | `CarPairing`, `CarAutoStart`, `AudioDiag` | needed |
| `NEARBY_WIFI_DEVICES`, location (up to API 32) | `P2pJoin` and `CarAppLocation` | needed |
| `REQUEST_COMPANION_*` (2) | `CarPairing` (CompanionDeviceManager) for background start | needed |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | `Readiness` | needed |
| `REQUEST_INSTALL_PACKAGES` | `Updater` (installing the update) | needed |
| `READ_CONTACTS`, `CALL_PHONE`, `ANSWER_PHONE_CALLS`, `READ_CALL_LOG` | `launcher/PhoneController` (phone screen in the car) | needed |
| `READ_PHONE_STATE` | Requested by `SoundSection` for "Tell the car about calls", but its only consumer `PhoneCalls` was never created (see P1) | **doubtful**: remove or reconnect in phase 07 |
| `TEMPLATE_RENDERER` (custom) | Car App host (ADR 0022) | needed |

## 4. Settings inventory

The app had 90 settings in six stores:

| Store | Settings |
|---|---|
| `AaSettings` | 37 |
| `LauncherPrefs` | 36 |
| `DexPrefs` | 8 |
| `WlModePrefs` | 5 |
| `UpdatePrefs` | 3 |
| `CarProfile` | 1 |

### 4.1 Read by the engine (effective)

**Video:**
- `videoMode` and `transcode`
- `customRes/W/H`: through `videoGeometry` → `CustomVideoMode.resolve`
- `fpsSetting` and `videoTimeMs`
- `lastHuW/H`: written by `saveHuSize`, read in the developer screen
- `carPreset`

**Audio:**
- `usbAudio` = `DexPrefs.usbPlaybackAudio`: the same key in the same store
- `musicRate`, `mediaChunk`, `voiceChunk`, `ttsPreroll` and `navChannel`
- `eq`, the equalizer bands applied by `Equalizer`
- `micMode` and `micVrStatus`

**Touch:**
- `touchDecimation`, `dupDownFilter` and `volumeSwipe`

**Cluster data:**
- `metaMusic`, `metaArt16k`, `metaNavi`, `naviField6` and `progressSeconds`

**Other:**
- `bridgeMode`, `carMake` and `connMode`
- All `DexPrefs` and all `WlModePrefs` settings
- All `LauncherPrefs` settings: read by `LauncherModel` or `LauncherActions`

### 4.2 UI only, acceptable

- `eqPreset` and `eqCustom`: choosing a preset writes `eq`, which the engine reads.
- `appsWarningShown`, `lastCheck` and `dismissed`: UI or update state.
- `aaDensity`: an Android Auto leftover still shown in `CarChooser` and `SettingsScreen`. Check whether it affects CarLife. **Review in 07.**

### 4.3 Ghost settings

Controls that change no behaviour:

| Setting | Where shown | Reality |
|---|---|---|
| `callsToHu` "Tell the car about calls" | `SoundSection` (audio settings) | Since `cf9000b`, `BridgeService.kt:1295` passes `CallStateSource.NONE` instead of `PhoneCalls(this, aaPrefs.callsToHu)`. `PhoneCalls.kt` exists but is never created |
| `ownIdr` | Developer screen | Nobody reads it. `AaBridge.ownIdrBlocked` depends on statistics, not on the setting |
| `serverWorked` | nowhere | No reader and no writer, an Android Auto leftover |

> **Correction (phase 02):** `naviIcon` and `naviTime` are not ghosts: they work through `AaSettings.naviField6`, which `BridgeService` reads.

> **Update (phase 02, ADR 0108):** `carMake` and `appsWarningShown` had no effect either: the settings section showing them was never called. Removed.

## 5. Feature status

| Feature | Status |
|---|---|
| CarLife over USB (handshake, video, audio, touch) | Works, covered by the 100-cycle end-to-end test |
| Square mode for the e:NS1 (`SQUARE_1080`) | Implemented and working in the emulator, waiting for confirmation in the car |
| Virtual desktop (dex) | Works, recovery with two attempts |
| Wireless link and CarLife box | Experimental (`docs/wireless-*.md`) |
| Car UI (launcher) and Car App host | Work |
| Telling the car about calls | **broken** (P1) |
| CONTENT_ENCRYPTION | Only detected, deliberately postponed |
| Android Auto leftovers | `AA_ENABLED = false`; `AaBridgeCore` is still the media core |

## 6. Performance baseline

From CI on `c998b83`, with the emulator on the JVM:

| Metric | Value |
|---|---|
| Handshake (100 cycles) | median 1 ms, p95 2 ms, max 13 ms |
| INIT to first frame | 0 ms |
| Last frame to touch | 349 ms, of which 300 ms is an intentional touch delay in the test |
| Frames per session | 60 |

These are logic-only numbers. Real device numbers (heat, bitrate, latency) are collected in phase 05 from `SessionMeter` in the car.

## 7. Problem list

| # | Problem | Impact | Phase |
|---|---|---|---|
| P1 | `callsToHu` is a ghost, `PhoneCalls` is never created, `READ_PHONE_STATE` is requested for nothing | The user thinks the car knows about the call | 07: reconnected (ADR 0111), waits for the car test |
| P2 | USB fails five times with "phone not reading" before the session succeeds (tablet log) | Slow connection | 03 ✅ emulator side (ADR 0120); a phone log is still welcome |
| P3 | `ownIdr` and `serverWorked` are ghosts | Clutter on the developer screen | 02 ✅ (ADR 0106) |
| P4 | `aaDensity`, an Android Auto leftover visible to the user | A setting that may do nothing in CarLife | 07 ✅ removed (ADR 0110) |
| P5 | Huge files: `AaBridge` 3620 lines, `CarLifeSession` and `BridgeService` over 1700 lines each | Hard maintenance | 02: partly done (ADR 0109); `AaBridge` step 1 `HuQuirks`, further steps after the car test (ADR 0122) |
| P6 | Filling the e:NS1 window not confirmed in the car | The original "half screen" problem | 04 |
| P7 | No single record of requested, supported, applied and measured values outside video | Unknown whether a setting was applied | 07 ✅ `SettingsLedger` (ADR 0112) |
| P8 | `kotlinx-coroutines` for one call | Extra weight | 02 (study) |
