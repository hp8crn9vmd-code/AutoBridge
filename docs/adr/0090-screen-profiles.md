# 0090. Desktop settings remembered per head-unit screen

Date: 2026-12-04

## Context

Stage 5 of the plan. One phone is used with several screens: the e:NS1 (landscape) and the tablet head unit
(portrait 1080x1728), maybe a second car. Desktop frame rate, density (DPI) and colour range were global: a
value tuned for the tablet was wrong in the car and the other way round. Car presets set values once, when
the car is chosen; after that they were the only memory.

## Decision

- Screen identity = `EncoderMemory.key(huName, huChannel, reqW, reqH)`: HU_INFO / STATISTIC_INFO (they come
  before VIDEO_ENCODER_INIT) plus the size asked in INIT. Same car in another orientation is another screen.
- `aa/ScreenProfiles` (pure, over a string store) keeps a profile per screen, at most 16 (oldest forgotten).
  The global settings (what the settings screen shows) always belong to the last connected screen; edits made
  without a car go to that screen.
- On entering screen K (`CarLifeSession.applyScreenProfile`, in `onVideoInit` before the geometry and fps
  are decided, so before INIT_DONE):
  - K is the last screen: its profile = the current global settings;
  - another screen: the globals are saved to the last screen; a known K gets its profile back (written to the
    globals too, so the settings screen shows them); a new K starts from the current globals (which already
    hold the chosen car preset: presets are only a starting point).
- Remembered keys: `desktop_fps`, `desktop_density`, `video_range_mode` (DexPrefs). The session takes fps,
  density (`DesktopVideoSelection.densityOverride` is now settable) and limited range from the profile.
- Log line `ЭКРАН: <label> (<key>) ...` says which settings were used.

## Consequences

- Nothing changes for one screen only.
- The virtual display is created at session start with the global density and reconfigured at INIT with the
  profile's, the same path as when the head unit asks another size.
- Not remembered yet: car preset, music rate, video mode (resolution). They are read before the head unit
  identifies itself; moving them needs the identity earlier (USB accessory serial), left for later.
- No new UI: the settings screen simply shows the current screen's values. A visible "settings for: <screen>"
  label needs a design mockup first.
