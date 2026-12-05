# 0011. A separate thread (FeedQueue) feeds frames to the transcoder's decoder

- Status: accepted
- Date: 2026-10-24
- Sources: PR #106, #65 (closed), #63, #55, `aa/FeedQueue.kt:98`, `aa/AaTranscoder.kt:24-37`, `:70`, `:168`

## Context

The transcoder had a hang chain: the encoder does not drain its output, the Surface stalls, the GL relay stalls, the
decoder gives no output, `dequeueInputBuffer(15 ms)` waits under the bridge's monitor, the encoder still does not drain.
On top of that, `createDecoder` (50–740 ms) ran under the same monitor, and there was a lock inversion.

## Decision

`feedFrame`, `feedConfig`, `resetDecoder` only put work into `FeedQueue`; the `aa-trans-feed` thread works with the
decoder (`AaTranscoder.kt:168`). `out.*` callbacks are called outside `lock`. On overflow a frame is lost, the queue is
closed until an IDR, and the bridge gets one `onNeedAaKeyFrame`. Queue depth is 16 frames (`FeedQueue.DEFAULT_MAX_FRAMES`,
~0.5 s at 30 fps): the decoder is created in 80–300 ms (up to 18 frames at 60 fps), and those frames must wait for it
rather than trigger an IDR request to AA. Rollback — `tuning="nofeedthread"` (`AaTranscoder.kt:37`, `:70`), kept for one
release.

## Alternatives

- External PR #65 (closed 29.10): feeding a frame outside the lock in one piece. Not taken; we did it our own way (PR #106).
- PR #63 (AlohaMoscow) was closed by its author on 17.10, who opened #65 in its place the same minute.
- A 32-frame limit was rejected by the owner on 23.10 in favour of 16. Discrepancy: the PR #106 description says
  "4 frames"; with 4 frames a burst of 10 overflowed the queue during `createDecoder` (`transcode_test` burst 23.10), so
  the code has 16.

## Consequences

- When changing the transcoder, do not call the decoder from the caller's thread and do not hold `lock` during `out.*`
  callbacks.
- The `nofeedthread` flag is kept as a rollback for one release, then it can go.
- Frames lost on overflow = an extra IDR from AA; at 60 fps a 16-frame queue is shorter than 0.5 s.
