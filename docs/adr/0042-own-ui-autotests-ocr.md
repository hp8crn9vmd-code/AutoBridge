# 0042. UI autotests on the head-unit stand are our own, via Windows OCR and references, no LLM

- Status: accepted
- Date: 2026-11-16
- Sources: PR #239, `pc-headunit/autotest/`, its README

## Context

Before a release every desktop screen has to be walked in every language and with settings toggled. By hand in a car
this takes long. We looked at google/artemis and similar tools, but they target an Android screen, while the head unit
sees only the CarLife video stream.

## Decision

Our own Python framework on top of the head-unit emulator `carlife_hu.py` (owner, 16.11: "we build our own"). A test taps
video pixels, finds text through Windows OCR (`Windows.Media.Ocr`), compares the frame with a reference PNG under masks.
No LLM. Texts in scenarios are written as the app's string keys, so one scenario runs in every UI language (then five,
now English and Arabic).

- Windows OCR, not rapidocr: rapidocr models read Cyrillic as Latin ("Настройки" → "HacTpoMK"). Each language needs its
  own Windows OCR pack (`Add-WindowsCapability`). The frame is upscaled 1.5×, otherwise ar and zh lose short words.
- Changing the language = restart and re-activation of smoke (~20 s). Navigators and the layout depend on the language,
  and `LauncherModel` computes them once.
- During a run the launcher's autoplay is off and media is paused. Otherwise connecting starts the last player, and the
  home screen and player order change from run to run.

## Alternatives

- google/artemis and similar (UI Automator, Espresso): they do not see the head-unit screen, which is a virtual display
  inside the video.
- Compose screenshot tests on the JVM (Roborazzi): faster and without a phone, but they do not check the tap → bridge →
  video path. A possible addition for the full settings matrix, not a replacement.

## Consequences

References depend on the head-unit profile, size, language, theme and colours: `refs/<hu>-<W>x<H>/<lang>/`. Floating
areas (clock, status, live tiles) are covered by masks. Masks are painted over in the saved reference because the repo
is public.
