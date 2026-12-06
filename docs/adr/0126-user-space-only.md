# 0126. User space only: what root projects get from Magisk and boot services, AutoBridge gets from Android APIs

- Status: accepted
- Date: 2026-12-06
- Sources: the user's list of components that should not be carried over (Magisk, boot image changes, SELinux
  Permissive, TBox firmware, privileged boot services, closed OEM files, kernel-level USB control) and the request to
  study how AutoBridge can benefit from them and outperform them; `link/car/*`, `AndroidManifest.xml`

## Context

Head-unit and phone projects in this space reach the car with root: Magisk and a patched boot image for privileges,
SELinux set to Permissive, privileged services started at boot, kernel-level USB gadget control, closed OEM blobs and
TBox firmware for connectivity. Each one breaks something for the user: Play Integrity and banking apps, OTA updates,
the warranty, and on the car side the risk of touching firmware that also runs the climate control.

The user asked not to carry these over, but to learn what each of them buys and to beat it.

## Decision

AutoBridge stays a normal, unprivileged app. For every capability the root stack provides there is a user-space path:

| Root component | What it buys | AutoBridge path |
|---|---|---|
| Magisk, boot image, SELinux Permissive | screen, input, services | VirtualDisplay / capture, foreground service, the app's own sandbox |
| Privileged boot services | start with the car | ACL receiver + CompanionDeviceManager presence (`CarPresenceService`), USB accessory intent |
| Kernel USB control | switch USB mode, recover | AOA from user space, `UsbReopenPolicy` (ADR 0121) |
| TBox firmware | internet in the car | the phone's own connection (to study, phase 3) |
| Closed OEM files | head-unit compatibility | own CarLife implementation and `HuProfile` quirks |

Rules that follow:

- No root, `su`, Magisk, boot image or SELinux changes; no firmware of the phone, the head unit or a TBox (the flasher for the user's own wireless adapter box, ADR 0075,
  stays the one existing exception: it is a separate device the user chose to reflash); no system
  uid, `coreApp`, `persistent` or signature/privileged permissions. `NoRootGuardTest` fails the build on a permission
  outside the allowlist, on a system identity in a manifest and on root calls in the code. A new permission is added to
  the allowlist on purpose, with its reason in the manifest comment.
- Shell-level actions the user starts themselves (USB debugging / port 5555 activation for the desktop, ADR 0073, ADR 0116) stay
  allowed: they need no root and the user can revoke them.
- Auto-start uses two system triggers: the ACL broadcast and CDM presence. Both go through `CarAclReceiver.onLink`;
  `LinkDedup` drops the second report of the same trip (10 s window, a change of state always passes).
  `REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE` was not declared in the fork; the reason is unknown. It is a normal
  permission, so it is declared now, and pairings made earlier start observing on the next app opening.

- Phase 2 (USB without the kernel): `UsbCableProbe` reads the sticky battery and USB state broadcasts and the
  accessory list; `UsbCableVerdict` names what is missing (no data lines, data but no CarLife switch, no permission).
  `UsbCableWatch` logs one `USB КАБЕЛЬ:` line per change while the app is open and shows a card on Home (design canvas
  CableAr / CableEn, approved by the user; 6.2.0 used a notification instead): × hides it until the cable is unplugged,
  "Check again" reads the cable at once, and a "Cable" stage mirrors it.
  A charge-only cable in a car port reports AC power, exactly like a wall charger, so "no data" is told to the user only
  when the chosen car is near over Bluetooth or the power comes from a USB host; "data but no CarLife" waits 8 s for the
  head unit to switch. Nothing is said during a session or an over-the-air wait. The log line feeds two log-diagnosis
  rules (`usb_no_data`, `usb_no_aoa`) that replace the generic `aoa_not_started` advice when present.

- Phase 4 (open replacement for OEM files): head-unit recognition moved from if-chains in `AaBridgeCore` to the data
  table `HuProfiles` (flag, HU_INFO matches, channels, brand prefixes, log line, forced transcoding). Recognising an
  existing behaviour on one more head unit is one row. Log lines are kept byte for byte (ADR 0016). One small change:
  forced transcoding is re-checked on every HU_INFO / STATISTIC_INFO for a flagged head unit, also for Mobis CCNC
  (before only Hyundai CN7 and Pioneer did that); forcing it again is harmless.

- Phase 5 (proof): `tools/scorecard.py` reads the manifest, the guard test's allowlists (single source), the head-unit
  profiles, the log-diagnosis rules and the e2e metrics, and CI appends the table to every build's summary;
  `--strict` fails the build on a privilege. Car-side numbers (car on → picture, recovery, cable verdicts) come from
  testers' reports through `tools/carmetrics.py` (`scorecard.py --cars`), which prints numbers only.

- Phase 3b (car internet): in "Hotspot on the phone" mode Home shows, once per install, that the head unit is on the
  phone hotspot and can use its internet, with the mobile-data note, and warns when the phone switched the hotspot off
  by itself during a wait or session (`CarInternetState`). The wording says "can use", not "is online": the app sees
  only that the head unit is on the hotspot, not whether its firmware routes through it (the user chose this wording).
  The app cannot switch the hotspot on; the button opens the hotspot settings.

## Alternatives

- Optional root mode for power users: rejected; one code path for everybody keeps support and the car safe.
- A boot receiver with a resident service: rejected; it costs battery all day and is killed by vendor task killers,
  while CDM presence is held by the system itself.

## Consequences

- Works on stock phones, survives OTA updates, keeps banking apps working and never touches the car's firmware.
- Some things root projects do (changing USB gadget functions, reading other apps' data) stay impossible; when a feature
  needs them, it gets a user-space design or is dropped.
- Measured comparison and the next phases: `docs/research/user-space-vs-root.md`.
