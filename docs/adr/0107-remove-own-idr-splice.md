# 0107. Remove the own IDR in passthrough (IdrSplice, IdrIntra, RefDecoder)

Date: 2026-12-05

## Context

The own IDR (ADR 0005, 0039) built a key frame every 2 s from the picture decoded on the phone and inserted it into the
AA stream in passthrough. It cured a black screen after the reversing camera on head units that wait for an IDR.

Since the Android Auto stack was removed (`cf9000b`), `BridgeService` sets `spliceMs = 0` at both points, i.e. insertion
is always off: `spliceOn` is false and the reference-picture decoder is not created. The `ownIdr` setting was already
removed (ADR 0106). About 2400 lines of dead code remained in `aa/` with tests for it, and in `AaBridgeCore` insertion was
intertwined with the frame path (holding, dropping, the deferred repeat of the h529 IDR).

## Decision

Remove:

- `IdrSplice.kt`, `IdrIntra.kt`, `CavlcTables.kt` and `RefDecoder.kt`, plus `IdrSpliceTest` with its `idr_splice_*`
  references.
- All insertion in `AaBridgeCore`: fields, `spliceTrack`, `spliceRequest`/`Tick`/`Run`/`Send`, frame holding,
  `SpliceStats`, the `SPLICE_*` constants, `ownIdrBlocked` and `RefPictureSink`.
- `tools/idr_splice_check.py` and the logdiag rule `own_idr_rejected`, which advised turning off a setting that no longer
  exists.

Keep and move:

- `nals()` moves to `AnnexB` (`Protocol.kt`).
- The bit reader moves to `SpsBits` (`aa/LatencyLab.kt`), next to `SpsVui` and `GuQueueModel`, which the log needs.
- `LatencyStats` is simplified to AA frames and the head-unit queue model.

The IDR repeat after the first one (`SPS_CROP_KICK_MS`, h529) works as before without insertion. The decision "defer the
repeat if our own IDR is about to go" always answered "do not defer", because insertion was off.

## Consequences

Behaviour does not change: the removed code did not run with `spliceMs = 0`. If a black screen after the camera comes
back on some head unit, look for the solution in transcoding or a key-frame request rather than bringing insertion back:
it needs a CAVLC stream from AA, and AA is gone. The code can be retrieved from history
(`git show 0512da0:android/app/src/main/java/com/autobridge/app/aa/IdrSplice.kt`).
