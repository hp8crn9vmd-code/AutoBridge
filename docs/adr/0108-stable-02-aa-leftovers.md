# 0108. Phase 02, step 3: Android Auto leftovers and the dead "Apps for video" block

Date: 2026-12-05

## Context

After the AA stack was removed (`cf9000b`), `aa/` still held AAP message builders and parsers called only by tests:

- `AapPb`, `AapOut`, `AapSdOptions`.
- All `AapMessages` builders, including `serviceDiscoveryResponse` and `describe`.
- `VideoMode.sdOptions`.
- The ch9/ch10 parsing in `AaMeta`: `parse*`, `dispatch`, `turnFrom*`, `maneuverName`.

Working code takes only channel numbers and touch actions from `AapMessages`. `MetaRelay` gets ready models
(`AaMediaStatus`, `AaNavTurn`) from the desktop and the navigator.

In `SettingsScreen` the "Apps for video" and "Car brand" block (`buildAppsBox`) was never called. `aaBox` and `appsHost`
were never assigned, so `refreshApps` and `maybeShowAppsWarning` did nothing. The `carMake` setting affected only the
SDR, and `appsWarningShown` only this block.

## Decision

Remove:

- **`aa/`:**
  - The AAP builders and parsing.
  - `VideoMode.sdOptions`.
  - The ch9/ch10 parsing in `AaMeta`. `glyph`, `noRoadName` and the constants stay.
- **The "Apps for video" block in `SettingsScreen`:**
  - The block itself.
  - `ui/HuApps.kt` and `HuAppsTest`.
  - `carMake`, `CAR_MAKES` and `appsWarningShown`.
  - The `apps_*` and `set_car_make*` strings in 5 languages.
- **AAP tests:** `AapProtocolTest` and the SDR tests in `VideoModeTest`, `CustomVideoModeTest`, `SpsCropTest` and
  `AaMicTest`.

The `MetaRelay` tests (music, navigation, Honda, CN7) are kept. AA messages for them are now built by the test fixture
`test/.../aa/AaPayload.kt`: `AapPb` and the old parsing moved there. Only the 6 tests that checked the parsing itself
were removed. The `golden.txt` references stayed; the `Golden` loader moved to `Golden.kt`.

Along the way, unused imports left after the file split (ADR 0104) were removed from `SettingsScreen`,
`EqualizerSection`, `WirelessSettings` and `BridgeService`.

## Consequences

Behaviour does not change: the screens the user sees are the same, because the removed block was never shown. Saved
`carMake` and `appsWarningShown` values stay in prefs and are not read.
