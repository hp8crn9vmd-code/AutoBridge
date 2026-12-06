# 0105. Honda e:NS1: a square 1080×1080 frame over the whole CarLife window

> Superseded in part by ADR 0146: the car log shows the head unit asks for 1024×768, and the desktop now follows it.

Date: 2026-12-05

## Context

On the Honda e:NS1 the desktop took only the top half of the CarLife window. What is known (the user's photos, 05.12):

- The head unit is an Alpine 31AA/31BA (the "About" page → open-source code on alpine.com.cn). The source archives hold
  Linux 3.14.79, glibc 2.19, busybox, GStreamer 0.10, squashfs: not Android, no browser. Installing our own app on the
  head unit (an APK, a receiver, a web page) is impossible without touching the firmware, which also controls the climate
  system. Rejected.
- The screen is portrait: the Honda status bar at the top, BACK/HOME and the climate controls at the bottom. The CarLife
  window between them is almost square in the photo (~820×830 px in a frontal shot), while the black area of the CarLife
  splash at the top is ~1.9:1 — exactly how a 16:9 frame fitted by width looks. ADR 0090 recorded that the e:NS1 asks for
  a landscape size.
- A commercial solution (a video from the user) shows an Android launcher (microG) over the whole window, with the Honda
  bars in place: it is a phone-side device in the CarLife window, like AutoBridge. So the head unit shows a frame of a
  different ratio over the whole window.
- A precedent: Hyundai Tucson NX4c (h670), a portrait screen with the climate controls on top: solved with a preset with
  a 960×1152 frame.
- The repositories studied (xcertplay, NexusCP, LIVI) are CarPlay/AA receivers on the head-unit side; only the idea
  "the frame by the real window, not by the request" applies to the e:NS1.

There is no e:NS1 log with the `ГУ ПРОСИТ РАЗРЕШЕНИЕ` line; the channel/HU_INFO are unknown. The user asked to build the
mode right away, without waiting for a car test.

## Decision

- A new `VideoMode.SQUARE_1080`: a 1080×1080 frame, the centre of AA 1920×1080 (margins 840×0), 1:1, suitable for the
  SPS crop — works without transcoding too. It sits in the "portrait screens" group, ratio "1:1".
- The `CarPreset.HONDA_ENS1` preset selects it. It is not enabled automatically for Honda: the XR-V, CR-V and Vezel have
  landscape screens, and the e:NS1 cannot be told apart by channel yet.
- The desktop takes the mode's size (`DesktopVideoSelection.forAaVideo`); if the head unit itself asks for portrait, its
  size is used, as before. Touch is in frame coordinates; no separate correction is needed.

## Consequences

- The size was chosen from photos, not from a log: if the window is not square, there will be narrow margins or a slight
  stretch. The exact size comes from photos and a log from the car; then also a head-unit flag by channel/HU_INFO to
  enable it without choosing the car.
- If the head unit always shows the frame in a 16:9 strip (stretching or fitting), the mode will not help; then we need
  to know how the commercial solution connects.
- "Two windows" on a square go left/right (`AppDockLogic.stacked` — only height > width).

## Checking without a car (emulator 2.2.0)

In the head-unit emulator (`android/emulator`, ADR 0093) the "Honda e:NS1" profile asks for 1280×720 (like the other
Hondas; the exact e:NS1 size and channel are not in the logs) and shows the picture in an almost square framed window at
the top, as the car does (`HuProfile.windowAspect`, `HuProfile.window/picture`). A 16:9 frame takes the top strip of the
window, `SQUARE_1080` the whole window. How closely this matches the car only the car will show.
