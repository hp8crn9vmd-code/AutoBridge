# User space vs root: how AutoBridge measures that it is ahead

ADR 0126 keeps AutoBridge unprivileged. This page is the scorecard against root-based projects (Magisk, patched boot
image, SELinux Permissive, privileged boot services, kernel USB control, TBox firmware, closed OEM files) and the
plan of phases.

## Scorecard

| Criterion | Root stack | AutoBridge | How it is measured |
|---|---|---|---|
| Install | unlock bootloader, patch boot, flash | install the APK | steps from download to first picture |
| OTA updates | breaks root, repeat the flash | keeps working | app works after a system update (tester reports) |
| Banking / Play Integrity | fails or needs hiding modules | passes | nothing to measure: no root |
| Car firmware | often modified | never touched | invariant, `NoRootGuardTest` |
| Start with the car | resident boot service | ACL + CDM presence, held by the system | `TRIGGER` events in the wireless log: car on → `acl-connected` / `presence-connected` → session |
| USB recovery | kernel gadget reset | AOA reopen 1.5 / 4 / 10 s | `UsbReopenPolicy` events, "phone not reading" count |
| Car internet | patched TBox / car SIM | phone data for car-screen apps; hotspot path for the head unit | `car-internet-without-tbox.md` |
| Battery | service runs all day | nothing runs until the car appears | battery use with the app idle |

## Phases

0. **Guardrails** (done with ADR 0126): the rule, the invariant, `NoRootGuardTest`.
1. **Start with the car without boot services** (done with ADR 0126): `CarPresenceService`, shared `onLink`,
   `LinkDedup`. Next: measure car-on → picture time from tester logs.
2. **USB without the kernel** (done, ADR 0126): `UsbCableProbe` / `UsbCableVerdict` / `UsbCableWatch` tell a charge-only
   cable from a head unit that did not start CarLife, in the log, a card on Home and the log diagnosis (`usb_no_data`,
   `usb_no_aoa`).
3. **Internet for the car instead of a TBox** (study done): `car-internet-without-tbox.md`. Apps on the car screen
   already use the phone's data; the head unit itself goes online only through the phone hotspot path. Phase 3b (status,
   hotspot auto-off, data-use warning) waits for the user's choice and a mockup.
4. **Open replacement for OEM files** (done, ADR 0126): head-unit recognition is the data table `aa/HuProfiles.kt`;
   a car that needs an existing workaround is one row, covered by `HuProfilesTest`.
5. **Proof** (started, ADR 0126): `tools/scorecard.py` rebuilds the scorecard from the code and the build on every CI
   run (job summary, `--strict` fails the build on a privilege); `tools/test_scorecard.py` covers it. Car numbers come
   from testers' logs, see below.

## Measured (CI, 2026-12-06, main after 6.1.0)

- Permissions: 29 normal/runtime, privileged 0, outside the allowlist 0, root calls 0, system identity 0.
- Start with the car: Bluetooth ACL + CompanionDeviceManager presence; no resident service.
- Head units: 18 open profiles (`HuProfiles`), 42 log-diagnosis rules.
- Protocol against the head-unit emulator: 100 connect/drop cycles, handshake median 1 ms, p95 1–2 ms, max 8–18 ms;
  one session: handshake 2 ms, INIT → first frame 0 ms, 60/60 frames, head-unit touch delivered.
- Release APK 6.1.0: 29.8 MB.

These are protocol numbers on one machine, not a car: they prove the code path, not the radio or the cable.

## Measuring in testers' cars

`tools/carmetrics.py` reads testers' reports (Diagnostics → share log, no extra build) and pools them:

```
python -X utf8 tools/carmetrics.py report1.zip report2.zip … [--json]
python tools/scorecard.py --cars report1.zip report2.zip …   # the scorecard with a "Testers' cars" section
```

- **Car on → picture:** from the first sign of the car (`WL trigger acl-connected` / `presence-connected`, or
  `== USB_ACCESSORY_ATTACHED`) to the first frame on the car screen (`BRIDGE источник -> … (первый IDR`). No picture
  within 300 s counts as "no picture". Split by what started it: Bluetooth, presence or USB.
- **Recovery:** from a session drop (`сессия: закрытие, причина: …`, except a user stop, the service ending or the car
  leaving) to the next `сессия: старт`. No restart within 120 s counts as "not recovered".
- **Cable problems:** the verdicts of `USB КАБЕЛЬ: … вывод=` lines (`NO_DATA`, `DATA_NO_ACCESSORY`, …).
- **App open:** `EMBED <slot>: приложение на экране через N мс`, a cold start in a car-screen window until it is on top.
- **New video size mid-session:** `== ГУ ПРОСИТ НОВЫЙ РАЗМЕР: …` (a repeated `VIDEO_ENCODER_INIT` with another size). One
  such log from the Honda e:NS1 decides whether full screen is a renegotiation problem (the app answers the old size) or a
  limit of the head unit's window manager.

The tool prints only numbers, never device names, addresses or log text. The numbers go into this page per car (head
unit, channel), never the logs themselves: the repository is public. No tester reports have been measured yet.
