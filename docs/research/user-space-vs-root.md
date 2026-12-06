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
   cable from a head unit that did not start CarLife, in the log, a notification and the log diagnosis (`usb_no_data`,
   `usb_no_aoa`). Next: an in-app card on the home screen (needs a design mockup first).
3. **Internet for the car instead of a TBox** (study done): `car-internet-without-tbox.md`. Apps on the car screen
   already use the phone's data; the head unit itself goes online only through the phone hotspot path. Phase 3b (status,
   hotspot auto-off, data-use warning) waits for the user's choice and a mockup.
4. **Open replacement for OEM files** (done, ADR 0126): head-unit recognition is the data table `aa/HuProfiles.kt`;
   a car that needs an existing workaround is one row, covered by `HuProfilesTest`.
5. **Proof:** fill the scorecard from the emulator and testers' cars and publish it in the release notes.
