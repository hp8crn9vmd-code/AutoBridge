# 0062. The left rail hides on a swipe on the head-unit screen

- Status: accepted
- Date: 2026-11-23
- Sources: `aa/RailSwipe`, `AaBridgeCore.onCarlifeTouch`, `launcher/LauncherModel.railHidden`, `dex/DesktopKeys.Rail`

## Context

The rail eats the navigator window's width. A small on-screen button is awkward. The owner's head unit has no
multi-touch.

## Decision

One finger, a horizontal swipe: rail visible — left, hidden — right. The start only in the 10–35% width corridor
(return — 0–35%: on the stand it was opened from the very edge) and 30–70% of the frame height: in navigators nobody
drags the left part in the vertical middle like that (the owner's argument). Caught in the bridge, not in Compose: a
single point before decimation, and `VolumeSwipe` is the model (ADR 0038). The Compose variant was rejected: UP from the
head unit arrives 200–500 ms late, and over an app window (TextureView) the gesture must be caught before it.
The touch is not delayed: until recognition events go to the app as they are; the map under the finger may move a
little. On trigger (MOVE, not UP) we send CANCEL and swallow events until release. The state is not saved; landscape only.

Tested: stand 23.11, Vezel 24.11 (railtest2) — hides and comes back.
