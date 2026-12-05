# 0075. The smartBox is flashed from the app: files from GitHub, md5 in the code, reboot with a retry

- Status: accepted
- Date: 2026-11-29
- Sources: the owner's decision of 2026-11-29; `link/box/BoxFlasher.kt`, `link/box/BoxFlashProto.kt`, `smartbox/relay/flash.sh`, `link/car/WlModePrefs.kt`, `ui/SettingsScreen.kt` (flasher card)

## Context

The cheap smartBox (Anyka AK3918AN, Suding) works with Headswap only with our firmware. It used to be flashed by hand
with the `flash.sh` script. Every box owner needs the firmware, so the step moved to the "Over the air" → "Box in USB"
screen.

## Decision

- The files are in the GitHub pre-release `smartbox-fw-1`, not in the APK. The owner decided to download them before
  joining the box's Wi-Fi: its network has no internet. Cache — `cacheDir/boxfw`.
- The size and md5 of each file are hard-coded (`BoxFw`). This is the trust boundary: we do not take them from the
  network; a file with another md5 is deleted and not sent to the box.
- A box fits only if `getversion.cgi` returned `platform` = AK3918AN and `custom` = suding. Otherwise nothing is sent to
  the box, and the screen shows what it answered.
- Reboot: the box ignores `reboot.cgi` right after `submition.cgi` (tested live). We wait 3 s, call it and wait up to
  10 s for the network to disappear; if it did not — call again. Then wait up to 90 s for the network and `getversion`
  to return.
- Whether a box is flashed cannot be learned through the web panel. A box remembered in BOX mode counts as flashed, and
  the person gets a "Box already flashed" button. The `boxFlashed` flag is reset neither by "Forget" nor by a mode
  change: the box stays flashed until rolled back.
- HTTP goes through `network.openConnection`; the process is not bound to the box network: the box bridge
  (`BoxConnector`) does that itself and stops for the duration of flashing.
- The box panel answers only over http, so `network_security_config.xml` allows cleartext for one address,
  192.168.1.101.

## Alternatives

- Firmware inside the APK — the owner's decision: the files live on GitHub, downloaded before joining the box Wi-Fi,
  which has no internet.
- Size and md5 from the GitHub release — no: trust must be in the app code, not in a file next to the firmware.
- A single chunk (a file < 2 chunks) — not supported: `flash.sh` names it without md5, not tested on the box.

## Consequences

- A drop before `submition` is safe: the box applied nothing. After `submition` there is no cancel until the box
  returns.
- New firmware means a new release tag and new constants in `BoxFlashProto`.
- Not tested from the app on a live box: the SSID via `transportInfo`, `onLost`/`onAvailable` behaviour during reboot, a
  repeated network chooser dialog after reboot.
