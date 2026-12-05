# 0004. Default video: transcoding 1280x720 / 15 fps, passthrough as an exception

- Status: superseded by 0018
- Date: 2026-10-20 (PR #91), refinements 2026-10-28 (#116) and 2026-10-30 (#120)
- Sources: PR #91, #116, #120, case h319, `aa/AaSettings.kt:51`, `aa/VideoMode.kt:162`, `aa/FpsSetting.kt:15`, `aa/CarPreset.kt`

## Context

Without a frame repeat the head unit drops USB on a static picture. Many head units (Honda Civic, Pioneer, Hyundai CN7)
cannot handle 1080p/30. In passthrough Honda shows a black screen after the reversing camera (0005).

## Decision

Core: transcode to 1280x720, a frame is repeated every 100 ms. Defaults in the code:
`transcode = true` (`AaSettings.kt:51`), `VideoMode.DEFAULT = R720` (`VideoMode.kt:162`), `FpsSetting.DEFAULT = FPS15`
(`FpsSetting.kt:15`). History:

1. PR #91 (20.10): transcoding and 15 fps by default for all cars and "My car" presets; 15 fps instead of "Auto".
   The trigger was h319: the cause turned out to be the settings, not the code.
2. PR #116 (28.10): with transcoding off — passthrough with our own IDR (0005); forced transcoding over the air removed.
3. PR #120 (30.10): the SPS crop in passthrough is always on; among presets only Corolla Cross uses passthrough now
   (`CarPreset.kt:57`, `transcode = false`). The SPS crop is confirmed on Vezel, VW BT 1420, Tucson/Mobis, Corolla
   Cross, Mazda G6S.

## Alternatives

- Forced transcoding over the air — removed in #116.
- A 4:3 mode for h319 — not needed, the settings were enough.

## Consequences

- Passthrough is enabled by a preset or the user and needs a working own IDR.
- Presets must not duplicate quirks the bridge detects itself (CN7, VW ID).
- 15 fps was chosen because of weak head units: given to everyone so they do not choke. The price is that strong head
  units get less than they can; Honda CR-V owners suffered first. Fixed by switching to 30 fps or "Auto" in settings. If
  complaints about "jerky video" grow, it is a candidate for a preset or a head-unit flag with 30 fps.

## What changes in 3.0

In the 3.0 beta everyone is forced to passthrough: it becomes the default, and its frame rate is not adjustable (AA sets
it). Transcoding is enabled by hand; when enabled, fps comes from the user's previous choice, or 15 if there was none.
The CR-V problem with 15 fps goes away by itself.
When 3.0 is released, mark this record "superseded" and start a new one about the passthrough default (why we switched).
