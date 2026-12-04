# 0089. Link resilience: priority send queue, write-stall watch, single close

Date: 2026-12-04

## Context

Stage 4 of the plan. On the cable (USB AOA, debug-TCP, dongle) all channels shared one FIFO with one
writer: a command or a chunk of sound waited behind every video frame queued before it. A big IDR or a
slow head unit made sound stutter and commands late. A failing link was only noticed when the write
finally threw (EIO, timeout). When the cable was pulled, both the reader and the writer could report the
close, against the `CarTransport` contract ("at most once"). Over Wi-Fi (tcp6) `dropQueued` was not
implemented, so the h425 "drop the media tail on a call" did nothing there.

## Decision

- `link/SendQueue`: three classes, control (CMD, TOUCH, unknown) > audio (MEDIA, TTS, VR) > video. The
  writer takes from the highest non-empty class; FIFO inside each channel, so INIT -> DATA of one channel
  and the order of video frames are kept. A command queued before video still goes first. Head units
  already accept reordering between channels: over Wi-Fi each channel is its own socket.
- Video stays bounded by `VideoQueueLimit` as before; audio is still refused above `MAX_AUDIO_QUEUE` of the
  total stream queue (unchanged semantics of `queueSize` on a stream).
- `link/WriteWatch` per writer: how long the current write hangs and the longest write per window.
  `CarTransport.writeStallMs` / `takeMaxWriteMs`. A write hanging 1.5 s logs `LINK WEAK` once per episode
  (`LINK OK` when it moves again); the longest write of the 5 s window goes to `VideoReport.maxWriteMs`,
  and >= 500 ms shows the note LINK_SLOW on the phone card and in `VIDEO CHECK ... write=Nms`.
- `StreamTransport` calls `onClosed` once even when reader and writer both fail.
- `MultiSocketTransport.dropQueued` implemented per channel (never video).

## Consequences

- Bytes on the wire per message are unchanged (header + body chunks, flush per message); only the order
  between channels can change.
- Exit criterion "100 plug/unplug cycles without a stuck session" is covered on the JVM
  (`TransportTest.stream100PlugUnplugCyclesLeaveNoStuckSessionOrThreads`: EOF and EIO, one onClosed each,
  no leaked writer/reader threads). The Python simulator does not run the Kotlin session, so it does not
  cover this.
- Not done here: proactive reconnect on LINK WEAK. We only observe; acting needs field logs first.
