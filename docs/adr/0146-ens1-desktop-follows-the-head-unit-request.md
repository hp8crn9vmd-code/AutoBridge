# 0146. Honda e:NS1: the desktop takes the size the head unit asks for

Status: accepted

## Context

ADR 0105 chose a square 1080×1080 frame for the Honda e:NS1 from photos, before any log from the car. The first car
log (06.12, Honor phone) and a video from the user give the facts:

- The head unit asks for **1024×768** (`VIDEO_ENCODER_INIT`, channel 20772115, HU_INFO os=Linux with empty fields).
- AutoBridge answered with the video mode's size: 1280×720 and later 1080×1080. The video shows our whole frame
  (the dock is visible at its bottom) inside a strip at the top of the CarLife window. The head unit's own Baidu
  CarLife background fills the rest. Touch reached the whole frame.
- HSD, on the same car and phone, fills the whole window. Its desktop size on "Auto" is the size the head unit asks
  for (outside the CR-V 2026 rule, ADR 0143), so it answers 1024×768.
- AutoBridge had no way to send 1024×768 in this setup. The desktop size always came from the video mode
  (`DesktopVideoSelection.forAaVideo`). A custom size counts as needing transcoding, a rule left over from Android
  Auto, so with the e:NS1 preset (no transcoding) it fell back to 1280×720.

Content encryption is not the cause: the head unit does not list CONTENT_ENCRYPTION in its feature list.

## Decision

- `CarSettings.desktopFollowsHu`: the desktop takes the head unit's request ("Auto" in `DesktopVideoSelection`) and
  keeps the mode's bitrate. Only the `HONDA_ENS1` preset sets it.
- It applies while the user keeps the preset's video mode (SQUARE_1080) and has no custom size
  (`CarPreset.followsHu`). Any other size the user picks wins.
- If the head unit asks for nothing usable, "Auto" falls back as before.

## Consequences

- e:NS1 users with the preset get a 1024×768 desktop on their next connection, with no settings change.
- Not yet confirmed in the car with AutoBridge. The evidence is HSD's behaviour on the same car and the request in the
  log. If the strip remains at 1024×768, the difference from HSD is elsewhere in the session start, and the next
  step is to compare an HSD log with ours.
- The CarLife emulator's e:NS1 profile now asks for 1024×768.
