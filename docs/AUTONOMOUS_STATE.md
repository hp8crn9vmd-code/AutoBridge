# Continuous development state (every run resumes from here)

Last update: 2026-12-05. Reference: the "AutoBridge — Fully Autonomous Continuous Development" directive and `STABLE_PLAN.md`.

## Fixed rules for autonomous work
- App and emulator versions are bumped and released only when the user asks for it.
- Any new UI: a Claude Design mockup before code (CLAUDE.md). Removal and simplification the user specified in words need no mockup.
- Never modify the head unit's software (it controls the car's AC). No external repositories or dependencies.
- Every performance claim needs a real measurement (car log or emulator); no made-up numbers.
- Repository text is English; the app UI has English and Arabic only.

## Items (numbers from the directive)
| Item | Status | Notes |
|---|---|---|
| 6 Automatic updates | ✅ in main | No check button and no switch; checked on app open (every 6 h) and on opening the section (every 10 min); "Download update" only when a newer release exists |
| 7 Remove "Support Yegor" | ✅ in main | Button, texts and icon removed; author credits stay in About and the licenses |
| 8 Dock on four edges | 🧪 ADR 0118, waits for the car | The old "left/right" setting was a ghost; replaced by `dockSide` (bottom/top/left/right) that really works; windows and touch follow the remaining area |
| 9 No wireless debugging | 🧪 ADR 0116, waits for the phone | Extra path: if adbd listens on 5555 (after tcpip from the tablet/PC), activation goes through 127.0.0.1:5555 without Wi-Fi or a pairing code; the old path stays. Limit: after a phone reboot tcpip is needed again |
| 10 Full background operation | 🧪 ADR 0117, 0121 | Plugging the cable starts the bridge in the background; the window only for first setup or a permission. A USB session drop with the cable in reopens the accessory (ADR 0121) |
| 11 Connection icon | ✅ ADR 0115 | The screen is drawn by the phone (`VideoSource`): icon only, a text line only when the driver must act. The car's own CarLife screen before video is firmware and is not touched. Needs a photo from the car |
| 12 Smart auto-configuration | ⏳ needs car data | `SettingsLedger` (ADR 0112) is the measurement basis |
| 3/4 Car and phone UI | ⏳ design mockup first | |
| 5 Real settings | ✅ | Audit 12-05: every visible phone setting has a real reader; dead launcher setters removed (233 lines) |

## Open issues
- Emulator Wi-Fi CarLife needs the wireless mode switched on in the phone app.

## 6.0.0 cycle (05.12)
- 6.0.0 released as the first stable release (versionCode 125), above 5.7.0, so the auto-update reaches everyone.
- Lint in CI with a baseline (ADR 0119); dead launcher code removed; accessory reopen after a USB drop (ADR 0121);
  `AaBridge` split deferred (ADR 0122).

## Emulator 2.4.0 and cleanup cycle (05.12)
- Emulator 2.4.0: first AOA write waits for the phone (ADR 0120), decoder self-recovery, reconnect backoff,
  phone-silence log (ADR 0123).
- `AaBridge` split step 1: head-unit flags in `HuQuirks` with one `reset()`.
- UI languages: only English and Arabic in the repository (ru, fr, zh-CN resources removed).
- Repository text moving to English: README, CLAUDE.md files, plan and state done; then ARCHITECTURE, audits, ADRs,
  code comments. Log strings stay until migrated together with `tools/logdiag_rules.json` (ADR 0016).

## Emulator 2.4.1 and English migration cycle (05.12 night)
- Emulator 2.4.1: CarLife waits for ADB-over-USB jobs and the adbd restart after `tcpip`; no heartbeat before the
  phone app speaks; clearer USB write errors (ADR 0124).
- Every code comment in the repository is English (app, tests, dongle, emulator, Python tools, smartBox relay, build
  scripts, manifests, workflows). Log strings stay Russian until migrated with `tools/logdiag_rules.json` (ADR 0016).
- 298 unused resources removed; 105 strings that showed in English now have Arabic; version checks below the minimum
  SDK (33) removed. Lint baseline 772 -> 328 entries.

## Build and lint cycle (05.12 late night)
- Gradle build cache and parallel projects on; every CI action on a Node 24 major (no deprecation warnings).
- All remaining SDK checks below 33 removed (locale prefs copy, location-permission fallback, PhoneStateListener).
- Dead video-settings code removed; tests for multitouch (`TouchFingers`) and the "Over the air" screen logic.
- Lint baseline regenerated from CI: 328 -> 236 entries; Compose int state without boxing.
- Measured on CI: a change that only touches tests now builds in ~2.5-3 min instead of ~7.5-8 min (Gradle cache).
- New tests: bitrate caps per head unit (`HuBitrateCeilings`), desktop encoder ladder verdicts, desktop media
  metadata, emulator session `Stats`; the log tools tests (`tools/`) now run in CI.

## Next cycle starts from
1. Remaining lint baseline: `UseKtx` (style), `PrivateApi` (intentional reflection), `StaticFieldLeak` (all are
   applicationContext, false positives), log-string migration (ADR 0016).
2. Car session results (`docs/audit/12-qa.md`), especially "Honda e:NS1" for the half screen — postponed by the user.
3. `AaBridge` split steps 2–3 and the `aa` naming — after the car session (ADR 0122).

## Approaches that failed (do not repeat without new evidence)
- Gradle build cache for unit tests (05.12): a docs-only push restored the tests from the cache, the end-to-end test
  did not run and the CI metrics step failed. Tests are now never cacheable (`outputs.cacheIf { false }`).
