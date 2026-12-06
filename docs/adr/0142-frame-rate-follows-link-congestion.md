# 0142. The frame rate follows link congestion

Status: accepted

## Context

The user asked (December 2026) to study a reverse-engineering dump of HSD 0.8.5, a newer app from the same Headswap
lineage, and take what is useful for AutoBridge. HSD lowers the desktop frame rate in steps when its CarLife write queue
stays congested and raises it again after a calm period. AutoBridge only lowered the bitrate (`BitratePolicy`, ADR 0102).
Sessions in December 2026 logs still ended in EIO after the head unit stopped reading for a while. A lower bitrate alone
does not stop a head unit that falls behind on frames: each frame also costs a write and a decode. The behaviour was
studied and written again from scratch. No HSD code was copied (the dump has no licence for reuse).

## Decision

`CongestionFps` keeps a frame-rate cap on top of the head unit's or the setting's rate. The steps are 10, 15, 20, 24, 30,
45 and 60 fps.

- **Down one step** when the video backlog stays at or above 150 ms for 500 ms. It steps down at once when the write to
  the head unit hangs (LINK WEAK, 1.5 s) or when bridge audio is refused twice within 2 s because the shared queue is full.
  At most one step per second.
- **Up one step** after 3 s with a backlog of 50 ms or less. It waits 3 s after the last change and 10 s after the last
  audio refusal. It never goes above the ceiling.

It runs in the bitrate adaptation tick (100 ms), only while transcoding. It does not run with a fixed frame-rate setting,
with the CR-V 2026 fixed 30 fps pacer, on Mobis CCNC or in passthrough. Heat (`ThermalThrottle`) still caps on top of it.
Each change logs a Russian line and `M video fps-cap`. The summary has `fpsDowns` and `fpsCapMin`, and `tools/metrics.py`
compares `fpsDowns` across versions.

Rejected: dropping frames in the queue instead. Frames already encoded depend on each other (P-frames), so dropping them
needs a new IDR, which is the largest frame and makes the backlog worse.

## Consequences

- On a weak link the picture becomes less smooth before it freezes or the session drops.
- Not tested in a car yet. The thresholds come from HSD's behaviour and AutoBridge's own backlog measure. They are
  not tuned on AutoBridge logs.
