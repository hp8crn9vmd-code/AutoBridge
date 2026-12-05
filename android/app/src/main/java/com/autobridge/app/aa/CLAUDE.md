# aa/ — the bridge core (historically the Android Auto side)

App map — `docs/ARCHITECTURE.md`, decisions — `docs/adr/`. The "AA" in names is historical: the Android Auto protocol
was removed; this package is the desktop video/audio/touch layer and the bridge core (ADR 0122).

- Read `AaBridge.kt` (~2900 lines) by function, not as a whole: `onFrame`/`aaFrame` (video), `onAudio*`,
  `onCarlifeTouch`, `onHuInfo`/`onHuStatistic` (head-unit detection), `attach()` (state reset).
- A new head-unit flag `hu*`: a field in `HuQuirks` (reset by `HuQuirks.reset()` from `attach()`; `HuQuirksTest` catches
  a forgotten one), in the core `var huX by quirks::huX` with `private set`, set in `onHuInfo`/`onHuStatistic`, a test in
  `AaBridgeTest`. Enable it only for its own head unit (ADR 0006).
- `huVw20082120` means "heartbeat during PAUSE", not only VW 20082120.
- `VideoMode` and `CarPreset` are stored in prefs by enum name — never rename the values.
- Passthrough vs transcoding is decided in four places (listed in ARCHITECTURE.md, "Video"). Change one — check the others.
- Package tests — `android/app/src/test/java/.../aa/`, golden files in `src/test/resources/aa/` (`pc-headunit`
  generates golden.txt).
