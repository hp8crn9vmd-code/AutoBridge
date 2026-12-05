# UI autotests on the head-unit stand

Python clicks through the Headswap screen on the CarLife head-unit emulator (`carlife_hu.py`) and checks it without an LLM:
text through Windows OCR, the picture by comparison with a reference. The phone connects over USB, as for `stand.ps1`.

## What you need

- a phone on USB with debugging; on Xiaomi also "Install via USB" in the developer settings;
- `ffmpeg` in PATH, `opencv-python`, `numpy`;
- OCR: the pywinrt packages and the Windows recognition languages for the app languages (English, Arabic):
  `pip install winrt-runtime winrt-Windows.Media.Ocr winrt-Windows.Graphics.Imaging winrt-Windows.Storage.Streams winrt-Windows.Foundation winrt-Windows.Foundation.Collections winrt-Windows.Globalization`.
  rapidocr does not fit: its models misread non-Latin scripts.

## Running

From `pc-headunit`:

```
python -m pytest autotest/scenarios -v                 # scenarios
python -m pytest autotest/scenarios -v --update-refs   # re-shoot the references
python -m autotest dump "text Settings" dump back      # explore screens without pytest
```

Phone preparation (smoke build, install, `bridgeMode`, activation, `adb reverse`) is done by
`stand.ps1 -PrepareOnly`. The `--no-prepare` flag skips it.

Before the scenarios `stand.ps1 -PrepareOnly` resets the launcher settings on the phone to defaults (theme, colours,
dock size and style, date and clock format, navigator; `autoplay=false`): the references must not depend on what
was set on the phone. With `--no-prepare` there is no reset.

The report goes to `out/autotest-<time>/`:
- `steps/NN-*.png`: frames by step;
- `actions.log`: what was pressed;
- `carlife_hu.log`: the emulator log;
- the phone log;
- `fail/*-actual.png` and `*-diff.png`: the frame and the difference on a mismatch with the reference.

## A scenario

```python
def test_settings_opens(stand):
    stand.tap_text(stand.R.l_settings)
    stand.wait_text(stand.R.l_sec_look)
    stand.check("settings", masks=[STATUS])
```

| Method | What it does |
|---|---|
| `tap(x, y)`, `long_press`, `swipe(x1, y1, x2, y2)` | touches in video pixels: the frame is 1:1, no conversion |
| `back()`, `home()`, `voice()`, `key(code)` | head-unit keys |
| `tap_text("phrase")` | tap on a label |
| `wait_text`, `wait_no_text`, `has_text`, `text()` | working with screen text |
| `check("name", masks=[...])` | comparison with `refs/<hu>-<W>x<H>/name.png` |
| `tap_image("icon")` | finds the picture `refs/.../icons/icon.png` |
| `settle()` | waits until the screen stops changing |
| `shot("name")` | a frame for the report |

Text is compared case-insensitively, without diacritics (`è` = `e`), and with look-alike letters of different scripts
treated as one letter. OCR sometimes lower-cases the first letter or puts a look-alike letter into "1280x720".

## Scenarios (`scenarios/test_desktop_smoke.py`)

| Test | What it checks |
|---|---|
| `test_home`, `test_all_apps` | the home screen against the reference; "All apps" opens and closes |
| `test_settings_sections` | walks the sections, the "Look" reference (`settings-look`: 6 rows, segments, "Date" and "12-hour format" in half rows) |
| `test_rail_style_glass` | "Dock style" → "Glass", the home reference `home-glass`, back to "Solid" and compare with `home` |
| `test_date_format` | "Date" DD.MM ↔ MM.DD: the order of numbers in the status bar is read by OCR (the phone date; skipped when DD = MM) |
| `test_clock12_in_look` | the 12 h toggle in "Look" changes the clock on the rail; it is no longer in "Screen" (between 10 and 12 o'clock the clock text does not change, only the toggle's absence is checked). Clock digits are read by the English OCR in any language: the Arabic one does not read "7:36" with "PM" |
| `test_navigator_button_toggles` | pressing navigation opens the navigator full screen, pressing again returns home |

Settings tests restore everything as it was (`try/finally`). "Look" segments are pressed by label, and if OCR did not
read it, by a fallback point at 1280x720. While music plays on the phone or a notification arrives,
the tiles and the top are masked; a notification over the tiles (Telegram etc.) can still fail `check`: rerun.

## Languages

Texts in scenarios are app string keys: `stand.R.l_sec_look`, `stand.R("l_battery", 80)`. They are read by
`strings.py` from `android/app/src/main/res/values*/strings*.xml`. If a language lacks a key, English is used, as in
Android. The app has two languages, English and Arabic. A run over the languages:

```
python -m pytest autotest/scenarios -v --lang en,ar
python -m pytest autotest/scenarios -v --lang all      # en ar
```

- The language is set with `cmd locale set-app-locales`, and the app is restarted and activated again: the set of
  navigators and the layout depend on the language. A language change takes ~20 s.
- References are stored per language in `refs/<hu>-<W>x<H>/<language>/`, icons are shared in `refs/<hu>-<W>x<H>/icons/`.
- If a phrase is not found but the screen has its beginning with an ellipsis ("Nothing is playi..."), the test fails with
  "truncated by ellipsis".
- Windows OCR needs its own language for each app language (`python -c "from autotest.ocr import available_ocr;
  print(available_ocr())"`). There is no fallback engine for Arabic. Packages are installed in PowerShell
  as administrator:
  `Add-WindowsCapability -Online -Name "Language.OCR~~~ar-SA~0.0.1.0"`.

## What to know about the stand

- The first frame is the bridge placeholder ("Starting the desktop…"). The bridge does not accept touches at that time; the phone log has none
  at all. `start()` waits for the real screen (`wait_ready`, which looks for the placeholder string keys).
- The launcher remembers the screen of the previous run, and the gear works as a toggle: if the stand came up on "Settings",
  tapping it closes them. So the fixture presses HOME before each scenario.
- The frame is fresh: the screen changes ~0.1 s after a tap; `settle()` after a tap matches the last frame of the stream.
  The ffmpeg decoder runs with `-threads 1`.
- Speed: after a tap the stand waits for the first changed frame (up to `change_wait` 0.6 s), then `quiet` 0.3 s of silence.
  A repeated `settle()` without new frames returns at once. A "tap + text search" step takes ~0.7 s; a tap that does not
  change the screen (HOME on home) ~1 s. Pilot: 28 s → 16 s, of which ~6 s is the stand start.
- Android animations are turned off for the run (`settings put global *_scale 0`) and restored after `stop()`;
  `--animations` keeps them. Xiaomi without the "USB debugging (security settings)" item forbids this: the stand writes
  "animations stay on" to `actions.log` and runs with animations.
- Smoke and the working Headswap cannot be activated at the same time: the shell delegates rights to one app only. Before
  the stand, stop the working one (`adb shell am force-stop com.autobridge.app`).

`check` counts a pixel as changed if the difference is above `tol` (24), and the screen as matching if there are no more
than `max_ratio` (1 %) such pixels. Mask the clock and notifications with `(x, y, w, h)`.

If there is no reference, `check` creates it and the test is marked skipped ("reference created"). Look at the new reference
with your own eyes and commit it. References depend on the head-unit profile, screen size, theme and desktop colours. Fix the
theme and colours before shooting references.
