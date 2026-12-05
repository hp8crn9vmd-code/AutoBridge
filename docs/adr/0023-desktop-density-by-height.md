# 0023. Desktop density is chosen by screen height so Gboard is not split in half

- Status: accepted
- Date: 2026-11-04
- Sources: stand 04.11 (head-unit emulator 1280×720, Gboard 18.5), `DesktopGeometryPolicy.density`, `CarConfigMath.BASE_DPI`

## Context

The desktop display was 1280×720 at 160 dpi, short side 720 dp. Gboard treats such a screen as a tablet and splits the
keyboard into two halves. Typing an address into the navigator's search is awkward.

## Decision

By default (`desktop_density` = 0) the density is computed from the height: the short side around 576 dp, at least
160 dpi. For 720 that is 200 dpi, for 480 it stays 160. On the stand at 200, 213 and 240 the keyboard is whole, at 160
it splits.

Our launcher is laid out in pixels; density does not change it. The keyboard, system windows and other apps in windows
get larger.

"Map scale" of navigators on our host is computed from a constant 160 dpi, not from the display density. Otherwise the
chosen step would drift with it.

## Alternatives

- Turning off "Split keyboard" in Gboard settings. The phone screen has no such item. The head-unit screen has it, but
  after turning it off and restarting Gboard the keyboard still splits.
- Our own keyboard for navigator search: a lot of work, and other apps would still have Gboard.

## Consequences

- Other apps in desktop windows are larger; less fits in a small window.
- The 600 dp threshold comes from Gboard's behaviour on the stand. Other keyboards may behave differently.
