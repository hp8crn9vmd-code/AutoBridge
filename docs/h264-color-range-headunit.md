# H.264: colour range and matrix in the CarLife stream

A note on brightness/colour flicker on the head unit and how it is fixed on the phone side.
The case it started with: Honda CR-V 2026 Hybrid, a head unit on SemiDrive X9, CarLife over Wi-Fi.

## Result: what worked

1. **Limited range on the final H.264**: `MediaFormat.KEY_COLOR_RANGE =
   COLOR_RANGE_LIMITED`. This alone removed the overall flicker in all
   re-encoding modes: desktop "Direct", desktop "Transcoding",
   AA "Re-encoding". In the dump: `video_full_range_flag=0`.
   Enabled by the Honda CR-V 2026 / CR-V 2026 Hybrid preset; for other cars
   the stream does not change, manual choice remains.
2. **Do not force the matrix**: keep the natural BT.601. An attempt to set BT.709
   together with limited range removed the overall flicker but added local flicker
   on saturated colours (the green call button, blue map icons).
3. In the app this is the **Video → Colour range** setting: "Auto"
   (default; limited only for the CR-V presets), "Limited" and "Full" are
   a manual choice for any car.
4. Cause: the head-unit firmware alternately processes frames through two composition
   paths (hardware overlay and GPU) whose range/matrix are configured differently.
   Full range hit the mismatch, limited does not.
5. How it was found: comparing the encoder dump with a video recording of the head-unit
   screen **at the same seconds**. The stream was stable (`YAVG` ±0.1), while the camera saw
   a ~1.7 Hz pulse. The brightness shift matched the full → limited conversion: `Y' = 0.859·Y + 16`.
6. **What did not help** (do not repeat): 30/60 fps pacer, CBR, fixed
   PTS, intermediate transcode as an end in itself, screen wake lock, thread
   priorities, Doze whitelist and disabling idle. The stream was smooth even before the fix:
   the problem was not in the phone.
7. **Limitation:** AA passthrough is not re-encoded and the setting does not
   apply to it: there the range and matrix are whatever the AA stream itself gives,
   so the overall flicker may come back in that mode. The fix there is AA
   "Re-encoding". The frame rate in passthrough is not controlled
   (log: «passthrough: частота не регулируется»), so AUTO and FPS30
   do not differ there: fps is not the cause.

(The AA modes above were later removed together with the AA stack, ADR 0107.)

## In short

- The phone sent H.264 in **full range** (0–255) with the BT.601 matrix.
- The head unit alternately processed frames through two composition paths whose
  range and/or matrix are configured differently → the picture "breathed" (overall flicker ~1.7 Hz),
  and after aligning the range, local flicker of saturated colours remained.
- Fix: the final encoder outputs **limited range** (16–235) with the correct flag
  `video_full_range_flag=0`; the matrix stays the natural BT.601 (BT.470BG).
  App setting: **Video → Colour range → Auto / Limited / Full**;
  "Auto" enables limited for the CR-V 2026 / Hybrid presets.

## Symptoms

1. Overall flicker of the whole picture on the head unit, independent of content
   (launcher map, white page, clock): about 1.7–1.8 Hz.
2. After moving to limited range the overall flicker went away, but local flicker remained:
   the green call button, blue parking icons on the map.

## Measurements

We compared the encoded stream (encoder dump) and a phone-camera recording of the head-unit
screen at the same seconds.

| What | In the stream | In the camera recording |
|---|---|---|
| Whole picture (launcher, static screen) | `YAVG` 42.711–42.837, `U/V` ±0.03 | 41.2 ↔ 52.3 (1.78 Hz) |
| Green call button | `Y` 149.8 ±0.4; `U` 103.4 ±0.4; `V` 73.7 ±0.5 | `Y` p2p 30, `U` p2p 21, `V` p2p 23 (1.65 Hz) |
| Map | rms 0.03 | rms 1.06 |

Conclusion: the stream from the phone is stable; the head unit adds the flicker after receiving it.

The overall shift is **additive**, not a backlight scaling:
black 21.8 ↔ 33.1, light 55.3 ↔ 63.1. This matches the
full → limited conversion: `Y' = 0.859·Y + 16` (21.8 → 34.7; 55.3 → 63.5).

## Mechanism

An Android device puts video on the panel in two ways and picks between them automatically:

1. **Hardware video layer** (HWC / overlay): the decoder hands the frame to the display
   controller, bypassing the GPU.
2. **GPU composition**: the frame goes through a SurfaceFlinger/GPU shader.

The switch depends on timing: whether the frame made it to VSYNC, whether scaling is needed,
whether the overlay is busy, etc. Each path has its own YUV→RGB stage, and in head-unit firmware they
are often configured differently: one reads the flags from the SPS, the other is hard-coded in the firmware
(usually as BT.601, the historical default for video).

Hence two levels of the symptom:

- **range**: the difference is visible on the whole picture, including neutral tones;
- **matrix**: the difference is visible mostly on saturated colours: on grey/white
  601 and 709 give almost the same RGB, on green and blue they diverge by tens
  of U/V units.

## Why limited is the right default

H.264 video is traditionally carried in limited range 16–235: that is how broadcasts are done and
what Android Auto and CarPlay output. Full range is rare for video, and some firmware
handles it incorrectly. Moving to limited is not "a hack for the CR-V" but bringing
the stream to the standard form of phone projection.

Important: the flag in the stream is set correctly (`video_full_range_flag=0`), so the
decoder itself expands 16–235 to full RGB: the picture does not turn pale.

## What the app does

File: `android/app/src/main/java/com/autobridge/app/aa/AaTranscoder.kt`.

In `format()` with limited range on:

```kotlin
f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
```

The matrix (`KEY_COLOR_STANDARD` / `KEY_COLOR_TRANSFER`) is **not set**: the
natural BT.601/BT.470BG stays, as before all the changes. An attempt to force BT.709
together with limited range had the opposite effect: the overall flicker went away, but
local flicker of saturated colours appeared (see above), i.e. the head unit's paths diverged on the matrix.

Setting: `DexPrefs.videoRangeMode` (`AUTO` by default), UI:
**Settings → Video → Colour range**. `AUTO` takes the value from the car preset
(`CarSettings.limitedRange`, currently only CR-V 2026 / Hybrid), `LIMITED`/`FULL` are
a manual choice. Read at session start.

## Scope

- By default ("Auto" mode) it applies **only to the Honda CR-V 2026 /
  CR-V 2026 Hybrid presets**: AA re-encoding and desktop (direct and transcoding).
- For other cars the stream is unchanged (full range) until the user manually chooses
  "Limited".
- **Passthrough** (direct AA forwarding) is not re-encoded, and the setting does not affect it:
  there the range and matrix are whatever Android Auto itself gives.
- The intermediate H.264 in desktop transcoding stays full range: it never leaves
  the phone, and its decoder and GL relay agree with each other.

## Other head units

The "overlay ↔ GPU" mechanism itself exists in any Android: it is normal compositor work.
It becomes a problem only when the colour converters of the two paths are out of sync:
that is a firmware bug, more common in cheap aftermarket head units on Chinese SoCs,
rarer in branded and factory systems.

In practice:

- limited range is the standard mode and is understood correctly by practically any decoder;
- if a particular head unit shows "flat" colours, the **"Full"** switch restores
  the previous behaviour;
- binding to car presets (`CarSettings.limitedRange`) is already done: a new car
  with the same quirk is added with one line, without affecting the others.

## How to check the stream

```bash
# flags in the SPS
ffmpeg -f h264 -i video.h264 -frames:v 1 -c copy -bsf:v trace_headers -f null -
# expected: video_full_range_flag=0, matrix_coefficients=5 (BT.470BG)

# picture stability
ffmpeg -f h264 -i video.h264 -vf signalstats,metadata=print -f null -
# YAVG/UAVG/VAVG must not swing periodically
```

## Sources

- `headswap-logs/video-dump-20261111-late/video-desktop-20261111-184528.*`:
  full range, overall flicker (a phone video of the flicker).
- `headswap-logs/video-dump-20261111-range/video-desktop-final-20261111-193543.*`:
  limited range + BT.709, residual local flicker
  (a phone video of the flickering green button and map).
