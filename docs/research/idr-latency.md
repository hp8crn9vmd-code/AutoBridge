# Picture latency building up on the head unit with our own IDR (PR #115)

> **Archive.** Our own IDR (`IdrSplice`, `IdrIntra`, `RefDecoder`) was removed in 1.0.2 (ADR 0107). The code and test references below are historical; `GuQueueModel` and `SpsVui` remain in `aa/LatencyLab.kt`.

Branch `claude/idr-latency-research` on top of `claude/idr-splice`. Symptom: Honda Vezel, 1920x1080 passthrough, our own IDR every 2 s.
Touch response over a 37-minute drive grows to 5–6 s, by the end about 2 s on a static screen. After reverse gear
(the head unit resets the decoder) it is instant again. Touch, the AA reply and USB were checked in the log and are fine. So the latency builds up
inside the head unit, between reception and display.

## The main point

**Our IDR does not replace an AA frame in the stream to the head unit; it is added to it.** `aaFrame()` first sends the AA frame
(`passthroughFrame`), then calls `spliceRequest(fromFrame = true)`. The picture for the IDR is `sp.seq`, the frame that has just
gone out. So the head unit gets P(n) and right after it IDR(n) with the same picture. The head unit decodes and shows both frames.
The test `IdrSpliceBridgeTest.motionHoldsNextFrameUntilOwnIdrAndShiftsIt` pins this: 7 AA frames become 8 frames to the head unit.
In the background, on a static screen, an IDR from a picture that left long ago is also an extra frame.

H.264 cannot mark a frame as "do not show". HEVC has `pic_output_flag`, H.264 does not. So every IDR of ours is an extra displayed frame.
13 IDRs in 30 s give 0.43 extra frames per second. The stream to the head unit is 30.4 frames/s, although AA sends 30.

If the head unit shows frames at a constant 30 fps and never skips, an extra frame stays in the queue forever.
That happens when frames go by the display clock or PTS is derived from a frame counter: our VIDEO_DATA timestamp is in seconds,
and the head unit has nothing else to rely on. Growth ≈ 14 ms of latency for every second of stream in which AA sends a full 30 fps. 5 s
builds up in about 6 minutes of a moving map. The queue drains only where AA sends less than 30 fps, i.e. on a static screen.
This matches "about 2 s on a static screen by the end". The decoder reset after reverse gear clears the queue, which matches
"instant again after reverse". USB and our queue are clean meanwhile: the log shows exactly that.

## Hypotheses, most likely first

### 1. An extra frame for each IDR of ours + constant-rate display on the head unit (high)
- Code: see above. `spliceRequest` after `passthroughFrame`; `IdrSplicer.commit` means "our IDR went to the head unit instead of the last
  picture", but by then the picture itself has already gone out as a P-frame.
- Quantitatively it matches the symptom: seconds over minutes, growth on a moving screen, decline on a static one,
  reset by reverse gear.
- Check: the **"Key frame instead of an AA frame"** toggle (`SpliceTuning.replace`). While AA sends frames, P(n) is held back
  together with the following ones (hold as now, 100–150 ms), and IDR(n) goes instead of it. As many frames go to the head unit
  as come from AA. On a static screen (a frame after a pause ≥ 200 ms) everything is as before, the IDR is built in the background: on a static screen
  the extra frame is harmless, the queue drains there. If the IDR is late (> 250 ms, > 560 KB, the head unit did not accept it), P(n) goes first,
  then the held frames.
- A new log line every 30 s: `BRIDGE поток в ГУ за 30 с: кадров AA …, своих IDR … (вместо кадра AA …, лишних …,
  лишних за сессию …) …; модель ГУ 30 fps без пропусков: задержка сейчас … мс, макс … мс`. The model ([GuQueueModel])
  computes what the latency would be on a head unit with a constant display rate. If it matches the on-screen measurement, that is how the head unit works.

### 2. The head-unit decoder is at its limit at 1080p; a heavy I-frame does not get absorbed (medium)
- Our IDR, 140–180 KB CAVLC I16x16 at QP 18–20, is 5–20 ordinary AA P-frames in bits. CAVLC parsing on a
  hardware decoder depends on the number of bits, so such a frame may take several frame intervals.
- A one-off slowdown by itself does not accumulate latency. It does only if the decoder's headroom at 30 fps is smaller than
  "the cost of an IDR" every 2 s. Then the queue grows on every IDR and drains on a static screen (small P-frames, more headroom).
  This picture also matches the symptom, hence hypothesis two.
- Check: **"Light key frame"** (target 120 KB, QP ≥ 24): faster to build, lighter to decode. If
  "instead of an AA frame" did not help and "light" did, the decoder throughput is the issue.
- A signal from the head unit: the CarLife Java HU lowers fps by itself when the decoder lags and sends `VIDEO_ENCODER_FRAME_RATE_CHANGE`
  (`DecodeUtil.java:336-346,636-666`, docs/carlife-protocol.md §5.3). In passthrough we ignore it. Look in the log for
  `FRAME_RATE_CHANGE fps=`: if the Vezel sends it, that is direct evidence of lag.

### 3. The head unit's jitter buffer grows from bursts after a hold (medium-low)
- While the IDR is built, AA frames are held for 100–150 ms (up to 250), then go in a burst of 3–5 with the IDR in front.
  An adaptive buffer that only grows would grow to the length of the largest pause, i.e. ~0.25 s, not 5 s. By
  itself it does not explain seconds. If the buffer grows with every pause without shrinking, growth is unbounded.
- The check is indirect: with "instead of an AA frame" the hold remains. If latency still builds up with it, while "light"
  (shorter hold) helps partly, look here. In the log: `кадры AA ждали IDR ср … мс, макс … мс, в пачке до …`.
- It cannot be done without a hold: AA's P(n+1) references picture n. An IDR not from the last picture means the next
  AA P-frame decodes from a different reference and the picture drifts. Only the build can be shortened.

### 4. SPS/PPS every other time (low)
- Our SPS/PPS are byte for byte the same as AA's (after the same crop). A normal decoder does not
  reinitialise on a matching SPS. If the head unit did a flush/reconfigure on every SPS, that would rather reset latency than accumulate it.
  It would be harmful if the head unit created a new decoder on SPS and left the old one's queue alive. That is unlikely.
- Check: **"SPS/PPS in our key frame: Always / Never"**. "Never" still attaches SPS/PPS when the head unit
  is without an IDR (recovery after a lost frame). Note: the Honda waits for SPS in the frame after a reset (h295). With "Never"
  recovery after the camera may fail: check reverse gear.

### 5. DPB "bumping" / POC after splicing (low)
- AA's 720p SPS from a pc-headunit recording: Baseline, `pic_order_cnt_type = 2`, VUI with `bitstream_restriction`,
  `max_num_reorder_frames = 0`, `max_dec_frame_buffering = 1`. With POC type 2 the output order equals the decoding
  order, and the decoder may output at once. Our IDR goes with the same SPS/PPS: the POC type is the same as AA's.
  `frame_num` after splicing is rewritten correctly (checked with ffmpeg, IdrSpliceTest).
- Even without `bitstream_restriction` the DPB latency is bounded by its size: at most 16 frames, 0.53 s
  (for 1080p at level 4.x, 4 frames). On every IDR (`no_output_of_prior_pics_flag = 0`) the DPB is output entirely.
  5 s cannot build up this way.
- New in the log on each CODEC_CONFIG: `BRIDGE SPS AA: profile … level …, POC type …, max_num_ref_frames …, VUI: …`
  (with hex). If 1080p on the Vezel has no `bitstream_restriction` or `reorder > 0`, turn on **"SPS without
  reordering"** (`SpsVui.lowDelay`: adds or fixes the VUI, `max_num_reorder_frames = 0`,
  `max_dec_frame_buffering = max(1, max_num_ref_frames)`).

### 6. Several slices in the IDR (low)
- Slices are an ordinary H.264 tool, hardware decoders understand them. The number of slices does not affect frame output, only
  parsing cost (slightly higher).
- Check: "Slices: 1/2/4/8". A 1-slice build runs in one thread, about ×4 the time, and will almost certainly
  hit the 250 ms hold ceiling. 2 is worth trying.

### 7. VIDEO_DATA timestamp in seconds (low)
- The Java HU reads and ignores it. CarProjection sends `(int) System.currentTimeMillis()`. If the Honda does something with it
  (for example, syncs display), 30 frames per second with one timestamp is a strange input.
- Check: **"VIDEO_DATA timestamp in milliseconds"**. Works without our own IDR too.

### Other observations
- On a static screen the IDR repeats every 2 s with the same picture: also an extra frame, but on a static screen the queue drains.
- The session's first IDR and the h529 repeat are one-off and do not affect accumulation.
- `AnnexB.fixSps` (level > 4.1 → level by size) changes MaxDpbFrames. That is only an upper bound, item 5.

## How to measure latency on the head unit without its logs

1. **A stamp in the frame + the phone clock** (the "Timestamp in frame" toggle). The top-right corner of our IDR shows
   the phone time "ss.ss" (seconds modulo 1000, hundredths) on a black plate aligned to macroblocks. AA's P-frames
   reference this picture, so the stamp stays until AA redraws the corner and is replaced by the next IDR.
   In the developer section, under the toggles, there is a large phone clock in the same format. Film the head-unit screen and the phone in one video
   frame. When the stamp on the head unit changes to X and the phone shows Y, latency ≈ Y − X − (build time, in the log:
   `BRIDGE метка X в своём IDR #N ушла в ГУ через … мс после снимка`). Accuracy is one video frame. Film at the start,
   at 10, 20, 30 min and right after reverse gear.
2. **A tap on video.** Slow motion (240 fps), finger and screen in the frame. Time from touch to reaction minus 0.15–0.5 s
   of AA's reply (it is in the log). No build needed.
3. **The model in the log** (`модель ГУ 30 fps …`), compare with item 1. If they grow together, hypothesis 1.
4. **Head-unit signals:** `FRAME_RATE_CHANGE` (item 2); latency growth from zero after reverse gear: under hypothesis 1 about
   1 s per 70 s of a moving map.

## Drive plan

Toggles are read when connecting to the head unit. After a change, reconnect USB; the log shows
`BRIDGE задержка ГУ, варианты: …`. "Own key frame every 2 s" is on in all drives.

| Drive | What to enable | What the result means |
|---|---|---|
| 1, first ~15 min | only "Timestamp in frame" | Control: measure latency growth with the stamp (item 1), compare with the model in the log |
| 1, the rest (reconnect USB) | "Key frame instead of an AA frame" + stamp | No build-up: hypothesis 1, done. Check reverse gear: recovery in ~2 s |
| 2, if it builds up | "instead of an AA frame" + "Light key frame" + stamp | Helped: the head-unit decoder is at its limit (item 2): keep light, tune the target |
| 3, if it still builds up | one at a time: "SPS/PPS Always" / "SPS without reordering" (if the log shows a 1080p SPS without restriction) / "VIDEO_DATA timestamp in ms" | One toggle per connection |

What to send after the drive: the whole log (lines `BRIDGE поток в ГУ`, `BRIDGE SPS`, `BRIDGE свой IDR за 30 с`,
`BRIDGE метка`, `FRAME_RATE_CHANGE`) and the video with the stamp and the clock.

## If "instead of an AA frame" does not help: other options

- **IDR only on a suspected reset.** Signals: a touch after a pause ≥ 4 s (was in h295, removed), `MODULE_CONTROL MUSIC=0`
  on the Civic in reverse, a `PAUSE/START` change. Recovery then becomes "the first touch after the camera" rather than always 2 s.
  That is worse than now, hence plan B.
- **Less often, but not less than needed:** a period based on screen motion (every 2 s on a static screen is cheap, less often in motion).
  The owner is against it; kept as a last resort.
- **GDR / recovery point SEI.** AA's P-frames would have to be re-encoded with an intra band, which is already
  a transcoder. Our own P-frames with an intra band and P_Skip are extra frames again (small, but item 1). Besides, after a reset the head unit
  most likely waits for an IDR specifically (h295: the Honda silently waits for a key frame). Not worth the effort until items 1–2 are ruled out.
- **Compensating an extra frame by dropping another** is not possible just like that: all AA P-frames are references, a drop breaks the following ones.
  But our IDR is a splice point: P(n+1) references only picture n, and IDR(n) can stand in for several AA frames.
  That is **"Drop AA frames before our key frame"** (`SpliceTuning.drop`, 0/1/2, idrtest9): in motion, drop frames
  before the IDR picture do not go out, and the IDR replaces drop + 1 frames. Dropping 1 every 2 s gives a 29.5 frames/s stream; a constant-rate head-unit
  queue melts ~15 ms/s and also absorbs the clock drift between head unit and phone (29.97 vs 30, ~1 s
  in 15 min). The cost is a one-frame scroll jerk every 2 s. If it fails (static screen, AA silent > 200 ms, IDR late),
  the dropped frames go out as they were. In the log: `выброшено кадров AA … выброс отменён …` in the `BRIDGE поток в ГУ` line.

## What is in the code

- `aa/LatencyLab.kt`: `SpliceTuning`/`SpliceSps` (variants), `GuQueueModel` (head-unit queue model), `SpsVui` (VUI
  parsing and `max_num_reorder_frames = 0`), `FrameStamp` (5x7 stamp).
- `aa/AaBridge.kt`: `spliceReplaceNow`, `spliceReplaced`, SPS modes in `spliceSend`, `LatencyStats`, `logSps`,
  the stamp in `spliceRun`, VUI in `spsCrop`.
- `aa/IdrSplice.kt`: `IdrBuilder` takes `minQp`/`startQp`.
- `CarLifeSession.kt`: VIDEO_DATA timestamp in ms via `tuning.tsMs`.
- `aa/AaSettings.kt`, `ui/DevScreen.kt`, `BridgeService.kt`: toggles, the clock, the variant log at session start.
- Tests: `LatencyLabTest`, `IdrSpliceTuningTest` (`android/app/src/test/.../aa/LatencyLabTest.kt`).
