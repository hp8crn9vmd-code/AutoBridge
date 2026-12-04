# 0087. Video in three columns: car asks / applied / measured

Date: 2026-12-04

## Context

Stage 2 of the plan. Problems on the tablet and the e:NS1 were diagnosed from photos of the screen: nobody could see
what size and frame rate the car asked for, what the bridge applied, and what really went out.

## Decision

`VideoReport` (pure data) holds the three columns and names each difference (`Note`). `CarLifeSession` fills it:
the request and the applied size/fps on VIDEO_ENCODER_INIT, the encoder name when it is created, and every 5 s the
measured fps/bitrate, dropped frames, backlog and the desktop error. It lives in `CarLifeState.report`, is shown as a
card on the phone's main screen and is written to the log as a `VIDEO CHECK` line (every 30 s and on any new note).

## Consequences

The bitrate column shows the encoder's current (adaptive) target. Measured values come from what went to the
transport, so they include the placeholder before the desktop starts; the note says which one is running.
