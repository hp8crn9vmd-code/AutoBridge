# 0038. Two-finger volume on the desktop

- Status: accepted
- Date: 2026-11-08
- Sources: `aa/VolumeSwipe`, `AaBridgeCore.onCarlifeTouch`, `dex/DesktopMediaControl.adjustVolume`, `AaPrefs.volumeSwipe`

## Context

The Vezel has no knob and no decent way to adjust the volume, but the head unit sends multi-touch.

## Decision

Desktop mode only: two fingers land in the right 30% of the head-unit frame — the gesture is ours. The first finger,
already given to the desktop, is cancelled with CANCEL; further events until release do not reach the desktop. Every 1/12
of the height moved up is one step louder, down — quieter; the phone's `STREAM_MUSIC` moves (desktop audio comes from the
phone, ADR 0020). On the Vezel (`huHondaVezel`) it is always on, on other head units — a switch in "For developers".
Tested by Anton on HSAE 21580010.

## Alternatives

- AA mode: owner — "in AA we can do nothing". The phone does not set projection volume, and the AA protocol has no
  CANCEL, so the first touch cannot be cancelled.

## Consequences

There is no volume indicator on the head unit, only a number in the launcher's status bar. A two-finger map tilt near
the right edge is eaten by the gesture.

With audio over USB the capture (AudioMix loopback / REMOTE_SUBMIX) takes PCM before the stream volume, and
`STREAM_MUSIC` is not heard on the head unit: for Anton on 08.11 the scale moved 0–15 and the sound did not change. So
with the gesture enabled `DesktopAudioCapture` itself multiplies the PCM by a gain from the `STREAM_MUSIC` index
(`DesktopVolumeGain`, 40 dB from the first step to the maximum, 0 — silence). Without the gesture USB audio goes as
before, at full volume.
