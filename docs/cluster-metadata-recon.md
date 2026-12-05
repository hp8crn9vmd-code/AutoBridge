# Music and navigation metadata AA → CarLife (head-unit cluster)

Recon 2026-10-11. Trigger: CL2AA (ISO_QUARTZ, Toyota Levin) shows the track with progress and turn-by-turn prompts ("Proceed to …, 110 m" with an arrow) on the cluster through CarLife.
Paths: RE = `re/carlife-8.6.7/sources/com/baidu/carlife/`, AND = `android/app/src/main/java/com/autobridge/app/`.

## Conclusion
- Music: no blockers. Over AA the phone already sends song/artist/album/cover/progress on ch9; the bridge ignores them.
- Navigation: the Vezel subscribes to moduleID=0 (SUBSCRIBE_START), we answer "not sending data". Which nav events the phone sends is unknown (the logs have no drive with a route).

## CarLife, MD→HU, CMD channel (all fields proto2 required)
| What | Code | Proto / fields | Where Baidu sends it | Conditions |
|---|---|---|---|---|
| MEDIA_INFO | 0x10035 | CarlifeMediaInfo: source1, song2, artist3, album4, albumArt5 (bytes), duration6, playlistNum7, songId8, mode9 | RE/core/base/subscribe/MusicInfoSender.java:160-262 | no init; the music subscription is on by default (:43), STOP moduleID=2 turns it off |
| MEDIA_PROGRESS_BAR | 0x10036 | CarlifeMediaProgressBar{progressBar=1} | MusicInfoSender.java:293-316 | throttled to 1 s |
| NAVI_NEXT_TURN_INFO | 0x10030 | CarlifeNaviNextTurnInfo: action1, nextTurn2, roadName3, totalDistance4, remainDistance5, field6 | RE/core/base/subscribe/RGEventHUDCollection.java:109-125 | needs subscription moduleID=0 (SUBSCRIBE_START) |
| MODULE_STATUS NAVI | 0x10026 | {moduleID=2, statusID} | RGEventHUDCollection.java:183,194 | 1 navigation start, 0 end |
| NAVI_ASSITANTGUIDE_INFO | 0x10047 | — | not sent in 8.6.7 | DONE supportFlag=false |

Details:
- NextTurn field 6: in 8.6.7 `bytes turnIconData`; in refs/apollo-DuerOS and refs/CarProjection `int32 time`. The wire types differ; what the Vezel expects is unknown.
- action: 1 first display, 2 update, 3 end (end: nextTurn=24, roadName "目的地", empty icon, :186-193).
- remainDistance in metres; totalDistance is the value fixed at a road change (:261-269).
- Without an icon Baidu does not send a turn update (:245,277). Icon PNG < 30720 B, otherwise 160×160 (:157-173).
- duration in seconds (MusicInfoSender.java:184). progressBar units not confirmed.
- Cover JPEG < 30720 B (CarlifeUtil.java:398), otherwise 160×160.
- 8.6.7 has no special branches for channel 20832125 (Vezel).
- Subscription: HU→MD 0x18043 → DONE 0x10044 (CarlifeDataSubscribe.java:18-53) → START 0x18045 / STOP 0x18046. moduleID: 0 navigation, 1 assistant guide, 2 music.

## AA, what arrives
- The SDR already announces MEDIA_PLAYBACK id=9 and NAVIGATION id=10 (type=2 = ENUM/ImageCodesOnly, minimum_interval_ms=1000) — AND/aa/AapMessages.kt:340-341. With ENUM there will be no maneuver images.
- ch9: 0x8001 MediaPlaybackStatus{state1 (2=PLAYING), media_source2, playback_seconds3, shuffle4, repeat5, repeat_one6}; 0x8003 MediaPlaybackMetadata{song1, artist2, album3, album_art4, playlist5, duration_seconds6, rating7}. refs/aasdk/protobuf/aap_protobuf/service/mediaplayback/.
- ch10: 0x8001/0x8002 START/STOP; 0x8003 NavigationStatus (0 UNAVAILABLE, 1 ACTIVE, 2 INACTIVE, 3 REROUTING); 0x8004 NextTurnEvent and 0x8005 NextTurnDistanceEvent (deprecated); 0x8006 NavigationState (steps/maneuver/road/lanes/cue); 0x8007 NavigationCurrentPosition (step_distance, destination_distances, current_road). Parsing: refs/headunit-revived/.../aap/AapNavigation.kt:28-130.
- Our logs already show this, but with wrong labels (AapMessages.kt:159-167,395-402 apply media names to all channels): "MEDIA_START 0x8001" on ch9 = MediaPlaybackStatus; "MEDIA_CONFIG 0x8003 {status=…, max_unacked=…, f4=PNG}" on ch9 = Metadata with a 256×256 PNG cover of 90–127 KB; on ch10 "{status=2}" = NavigationStatus INACTIVE.

## Mapping AA → CarLife
Music: song/artist/album → the same; album_art PNG → JPEG < 30 KB; duration_seconds → duration; playback_seconds → progressBar (check the units); media_source → source; state → MODULE_STATUS MUSIC 1/0; mode is unclear.
Navigation: NavigationStatus ACTIVE/INACTIVE → MODULE_STATUS NAVI 1/0 + action 1..3; road name → roadName; distance meters → remainDistance; totalDistance computed by us; no ETA fields.
nextTurn (RE/core/base/subscribe/RouteGuideParams.java): 1 straight, 2 slight right, 3 right, 4 sharp right, 5 U-turn, 6 sharp left, 7 left, 8 slight left, 9 roundabout enter, 10 roundabout exit, 11–22 exits/forks, 23 start, 24 destination, 29/30 ferry. AA mapping by meaning: STRAIGHT→1, SLIGHT R/L→2/8, NORMAL R/L→3/7, SHARP→4/6, U_TURN→5, ROUNDABOUT_ENTER/EXIT→9/10, FORK/KEEP/MERGE/RAMP→11–22, DEPART→23, DESTINATION→24.

## The bridge today and integration points
- ch9/10 are opened, the data is ignored: AND/aa/AapSession.kt:608 (dispatch :590).
- CarLife: the subscription is accepted, START is only logged (CarLifeSession.kt:324-336); DONE supportFlag=true for 0 and 2 (Protocol.kt:552-562); MODULE_STATUS — Protocol.kt:529-545; MEDIA_INFO/PROGRESS/NEXT_TURN only in the name table (Protocol.kt:136,142,143).
- Integration: ch9/10 parsing — AapSession.kt:608; the CarlifeLink interface — AaBridge.kt:10-38; implementation in CarLifeSession.kt:578 via sendCmd (:689); subscription flags — CarLifeSession.kt:333-336; builders — next to Protocol.kt:529-573; log schemas — Proto.kt:131-210. Do not touch the SDR.
- AaBridgeCore has no Android (AaBridge.kt:49-52, JVM tests) → PNG→JPEG in CarLifeSession or an Android helper. Do not conflict with MODULE_STATUS MUSIC driven by isMediaInited (CarLifeSession.kt:377-380).

## Vezel head unit (logs/car-20261007-4/files/probe-20261007-094730.log)
Protocol 2.0, channel 20832125, FEATURE_CONFIG with 4 keys (all 0), no NAVI_TYPE. Subscription moduleID=0 + START. It does not subscribe to moduleID=2 (that does not prevent sending). Whether it draws on the cluster cannot be told from the logs.

## Unknowns (check in the car)
- Which nav messages the phone sends (legacy 0x8004/5 or 0x8006/7) — a drive with a route and a full ch10 log.
- Field 6 format (icon or time); whether the head unit draws the arrow from nextTurn or from the icon; with ENUM we draw the icons ourselves (an arrow set).
- Whether the Vezel shows music without a moduleID=2 subscription; progressBar units; allowed cover/icon sizes.
