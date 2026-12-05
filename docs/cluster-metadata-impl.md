# AA → CarLife metadata: implementation and in-car check

2026-10-11. Recon: [cluster-metadata-recon.md](cluster-metadata-recon.md). Not committed, not in a release.

## What was done
- ch9/ch10 parsing — `aa/AaMeta.kt`. ch9: MediaPlaybackStatus 0x8001, Metadata 0x8003. ch10: cluster START/STOP, NavigationStatus 0x8003, legacy 0x8004/0x8005, new 0x8006 (first step: maneuver, road, and the cue text if the road is empty) and 0x8007 (step_distance, time to the step, distance to the destination). Called from `AapSession.dispatch` through `AaMetaSink`, implemented by `AaBridgeCore`.
- `MetaRelay` decides what to send (same file, pure JVM logic). It runs under the `AaBridgeCore` monitor.
  - Music. MEDIA_INFO goes out on a track or cover change; a repeat of the same data is not sent. All 9 required fields are always written. `source` = `<media_source>#<track number>`; it does not change with a new cover for the same track. MEDIA_PROGRESS_BAR: forward at most once a second, backward (seek) at once. **Units: progressBar in ms, duration in seconds**, as `MusicInfoSender` does for the ordinary channel: the Vezel is not `isSecondVehi`. If the progress on the head unit turns out 1000 times larger, set `MetaRelay.PROGRESS_UNIT = 1`.
  - Navigation. Messages are sent only after SUBSCRIBE_START moduleID=0. ACTIVE or the first maneuver → MODULE_STATUS NAVI=1. NAVI_NEXT_TURN_INFO: first display with action=1, updates with action=2 at most once a second, a maneuver change without throttling. No message goes out without a distance. totalDistance is fixed at the maneuver's first distance. INACTIVE, UNAVAILABLE or cluster STOP → action=3, nextTurn=24, roadName "目的地", then NAVI=0. Action=3 goes out only if something was shown before: INACTIVE on connect does not produce a false "arrived".
  - One event source per AA session. Once 0x8006/0x8007 arrive, legacy 0x8004/0x8005 are ignored, with one log line. The maneuver key is nextTurn + road.name + exit number. The cue text is shown on screen only and is not part of the key.
  - A maneuver or distance without a route starts one implicitly: the phone may not send a status. Exception: a 5 s tail after the route ends; such events are ignored and NAVI is not raised again.
  - MODULE_STATUS NAVI is shared by the route and TTS. NAVI=0 goes out only when neither the route nor TTS holds it.
  - MODULE_STATUS MUSIC. While audio goes over USB, the old logic applies: MEDIA INIT/PAUSE and `isMediaInited`. If audio is not over USB (BT or off), MUSIC 1/0 follows the ch9 player state. The MODULE_CONTROL reply is `bridge.musicActive`.
  - On a cold CarLife START (and after a USB reconnect) the known track, progress and maneuver are sent again.
- Sending to CarLife — `CarLifeSession` (`sendMediaInfo` / `sendMediaProgress` / `sendNaviTurn`), via a separate `cl-meta` thread, order preserved. `MetaImages.albumJpeg` re-encodes the PNG cover: JPEG ≤256×256 q90…10, then 160×160, limit 30720 B; the result is cached by bytes. `MetaImages.turnIcon(nextTurn)` draws the arrows: PNG 128×128, white with a dark outline, cached by nextTurn. Builders — `Msgs.mediaInfo/mediaProgress/naviNextTurn` (`Protocol.kt`).
- NAVI_NEXT_TURN_INFO field 6 is switched in "For developers → Metadata on the head unit":
  - "Field 6: icon" — bytes turnIconData, as in 8.6.7;
  - "Field 6: time" — int32 time in seconds to the maneuver, as in apollo-DuerOS and CarProjection;
  - both are on by default (BOTH): number 6 carries both the varint time and the icon bytes. A parser expecting the other wire type moves the extra into unknown fields. The apollo head-unit library reads via `MergePartialFromCodedStream`.
  - Also there: the "Music", "Navigation" and "Progress in seconds" switches (MEDIA_PROGRESS_BAR in seconds instead of ms). All settings are read when USB connects. Current values are written to the header of the sent log.
- Log labels fixed. `AapMessages.messageName/describe` pick names and schemas by channel: ch9 MEDIA_PLAYBACK_*, ch10 INSTRUMENT_CLUSTER_* / NAVIGATION_*, nested NavigationState/CurrentPosition schemas. Media channels stay MEDIA_* as before. Binary fields print as `<N Б PNG>`, not as a 400 KB dump.
- What the log shows:
  - `AA RX MEDIA_PLAYBACK(9)/NAVIGATION(10) <name> | {fields}` — all of ch9/ch10. Player status, NavigationState, position and distance (about once a second) go only to the file; the rest also to the UI.
  - `AA META …` — the parsed result.
  - `META …` — relay decisions: deferred, subscription, route started/ended, maneuver, what was sent.
  - `TX CMD 0x00010035 MEDIA_INFO {...albumArt=<N Б JPEG>...}`, `MEDIA_PROGRESS_BAR`, `NAVI_NEXT_TURN_INFO {... time|turnIconData=…}` — progress and action=2 only to the file.
  - `BRIDGE CarLife MODULE_STATUS NAVI/MUSIC=…`.

## Tests
`AaMetaTest`, 19 tests (including a mixed legacy + new event stream, a cue text change without a maneuver change, the tail after INACTIVE):
- ch9 and ch10 parsing (both event variants, cue fallback, broken payload);
- maneuver mapping (new and legacy);
- log names and schemas by channel;
- relay: deferred until START, ms and throttling, seek, source, music subscription, navigation subscription, the action 1/2/3 flow with total/remain/time, false INACTIVE, legacy, NAVI shared by TTS and the route, resend after a new CarLife session, MUSIC by state without USB audio;
- MEDIA_INFO builders (all required fields) and NAVI_NEXT_TURN_INFO (field 6 wire type in four modes).

Build: `gradlew testDebugUnitTest assembleDebug` green, 251 JVM tests, 0 failures. `MetaImages` (Bitmap/Canvas) is not covered by JVM tests: the arrows' look and the JPEG size are checked only on the phone. If it throws there, the exception is caught and logged as `метаданные: MEDIA_INFO|NAVI_NEXT_TURN_INFO` with a trace; the message is not sent, the session lives on.

## In-car checklist (Vezel)
Before the drive: "For developers" → "Metadata on the head unit", everything on (default). After the drive, save the log (Share log).

Music:
1. [ ] Play a track in YouTube Music or Spotify through AA. The head unit's widget or CarLife music screen shows the title, artist, album. The log has `TX CMD … MEDIA_INFO`.
2. [ ] Cover on the head unit. The log has `метаданные: обложка <N Б PNG> -> <M Б JPEG>`, M < 30720.
3. [ ] Progress moves and matches the phone. If it is 1000 times larger (or sits at the end), turn on "Progress in seconds", reconnect USB and check again.
4. [ ] Next track: title and cover change, progress from zero. Seek: progress jumps at once.
5. [ ] Cluster: does it show the track (and with progress)?
6. [ ] Pause and play: the head unit does not lose audio, as before (MUSIC still follows MEDIA INIT/PAUSE).

Navigation (Google Maps, a route with 2–3 turns):
7. [ ] The log has `SUBSCRIBE_START moduleID=[0]` and `META подписка навигации: START`.
8. [ ] Which events the phone sends: in the ch10 log `NAVIGATION_STATE`/`NAVIGATION_CURRENT_POSITION` (new) or `NAVIGATION_TURN_EVENT`/`NAVIGATION_DISTANCE_EVENT` (legacy). Write down which. **Fork:**
   - with an active route ch10 has only `NAVIGATION_STATUS`/`INSTRUMENT_CLUSTER_*` and no 0x8004–0x8007 → the phone sends no data and switching field 6 will not help. Write it down and skip steps 9–18;
   - ch10 has data but there is no `TX … NAVI_NEXT_TURN_INFO` → look at the `META` lines (subscription, "tail", "ignoring legacy", "no distance").
9. [ ] Route start: `MODULE_STATUS NAVI=1 (маршрут)`, then `NAVI_NEXT_TURN_INFO action=1`.
10. [ ] The head unit or cluster shows a turn arrow, the road name, a decreasing distance (metres).
11. [ ] The arrow matches the maneuver: right, left, roundabout, U-turn. If the arrow is wrong, write down nextTurn from the log and what was on the road.
12. [ ] Turn change: new arrow and road at once (no one-second delay).
13. [ ] Route end or cancel: `action=3`, then `NAVI=0`, the prompts leave the cluster.
14. [ ] Voice prompts (TTS) during the route play as before, NAVI does not blink (no NAVI=0 mid-route in the log).

Field 6. Only if the log has `TX … NAVI_NEXT_TURN_INFO` but nothing appeared at step 10 or the head unit complains:
15. [ ] Leave only "icon" (time off) → reconnect USB → route. Write down: is there an arrow and a distance.
16. [ ] Leave only "time" → the same. Write it down.
17. [ ] Both off → the same. Write it down.
18. [ ] Result: which field 6 variant worked (BOTH / ICON / TIME / NONE) and whether the head unit draws its own arrow from nextTurn or our picture.

If something breaks the session (the head unit drops USB after MEDIA_INFO or NEXT_TURN), turn off "Music" or "Navigation" and send the log.

## Open questions
- Truncating `song` to 32 bytes (Baidu does it with 48 kHz support) is not reproduced: we send it whole. If the head unit truncates or glitches on long non-Latin titles, add truncation at a UTF-8 boundary.
- `mode`, `playlistNum`, `songId` are fixed: 0, 0, "-1" (as Baidu does without data).
- AA maneuver icons (IMAGE mode) are not requested: the SDR was not touched, NAVIGATION stays ENUM.
