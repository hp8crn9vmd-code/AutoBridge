# 0039. CR-V 2026: the desktop bitrate cap from the video mode, a 30 fps pacer and own IDR without shutdown

- Status: accepted
- Date: 2026-11-10 (updated 2026-11-11: everything under the CR-V presets)
- Sources: logs `headswap-20261106-103854-мигание.zip` (4.0.0-beta8),
  `headswap-20261110-025451-*.log` (4.1.1), CR-V 2026 Hybrid / SEMIDRIVE X9,
  `aa/DesktopVideoQuality.kt`, `aa/DesktopVideoSelection.kt`, `CarLifeSession.kt`, `aa/BitratePolicy.kt`,
  `aa/AaBridge.kt` (`IdrSplice`), `aa/CarPreset.kt` (`CarSettings`)

## Context

On the CR-V 2026 Hybrid (SEMIDRIVE X9, Wi-Fi CarLife) the picture "breathes" in brightness/contrast. The 05–10.11 logs
show two different failures:

- 60 s after start the desktop bitrate goes `6000 -> 7200 -> 8000` kbit/s, although Wi-Fi holds 6; after 8 Mbit/s the
  queue overflows, `BitratePolicy` cuts to 800 kbit/s within 6 s, QP jumps;
- in AA passthrough our own IDR of 180–235 KB is not accepted by CarLife (queue/closed), the bridge drops 1149 AA
  frames and goes to 0 fps.

With transcode + 30 fps and a 6 Mbit/s cap there is no flicker.

## Decision

- Everything below is enabled **only by the Honda CR-V 2026 / CR-V 2026 Hybrid presets**
  (`CarSettings.crvDesktopPacing`, `CarSettings.limitedRange`). Other cars behave as before.
- The desktop cap for the CR-V comes from the chosen `VideoGeometry.bitrate`, not a hard 8 Mbit/s: WIDE_HD = 6.
  `DesktopVideoQuality.bitratePolicy(profile, ceilingBps, crv = true)`.
- Desktop Wi-Fi on the CR-V starts at the cap, does not rise above the start and steps down more gently (`downStep`
  0.85, `upWait` 30 s). 8 Mbit/s on the problematic Wi-Fi is no longer chosen.
- A 30 fps pacer on the VirtualDisplay surface and capping "Auto" at 30 fps — also CR-V only.
- Before sending our own IDR, `IdrSplice` checks `link.videoStats()`: with `backlogMs > 200` or `queueFrames > 10` the
  IDR is postponed and the held frames are released.
- `sendVideo == false`: backoff 10/20/30 s, the counter resets after a successful send.
  **Our own IDR is no longer switched off until the end of the AA session** after three refusals: on the Honda Vezel it
  brings the picture back after the reversing camera, so it keeps trying with a growing pause.
  Permanent shutdown stays only for `onRefUnavailable` (the decoder's output format does not fit).
- The CR-V 2026 / Hybrid preset: `transcode = true`, `fps = FPS30`, `desktopFps = FPS30`, `WIDE_HD`,
  `limitedRange = true`, `crvDesktopPacing = true`.

## Alternatives

- Keeping 8 Mbit/s globally and only strengthening `BitratePolicy` — does not help: the queue still overflows, and at
  6 Mbit/s the same log is stable. So 6 Mbit/s and the pacer are tied to the CR-V.
- Forbidding 60 fps globally — not needed: 60 fps was not involved, the logs show 30 everywhere; 60 stays an explicit
  setting, and "Auto" is capped at 30 only on the CR-V.
- Disabling own IDR on all head units — breaks the picture returning after the camera/menu on Honda; so own IDR stays,
  but with backpressure and a fallback to the IDR from AA.
- Switching own IDR off after three sendVideo refusals — on the Vezel it is needed later (after the camera), so it was
  replaced by a growing pause.

## Consequences

- The CR-V desktop on Wi-Fi does not ramp above 6 Mbit/s; on USB, R1080 and for other cars the behaviour is as before.
- With a full queue our own IDR is not sent, so the picture may return later after the camera/menu — the IDR from AA
  covers it.
- If 6 Mbit/s proves too little for motion, raise the cap only after testing on that specific head unit, not by
  bringing back a common 8 Mbit/s.
