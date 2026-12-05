# 0041. In the Chinese UI the only navigators are Amap and Amap Auto

- Status: accepted (the Chinese UI was later removed: AutoBridge ships English and Arabic only)
- Date: 2026-11-16
- Sources: fork TNTfish/headswap (commits 870d2943, ce9cd6cc, e8ccde54, de8b96e1), closed PR #200 and #213,
  `launcher/LauncherLogic.kt` (`NavigatorPick`), `launcher/LauncherSettings.kt`, `AppLocale.kt`

## Context

Chinese head units need Amap (`com.autonavi.minimap`) and Amap Auto (`com.autonavi.amapauto`). The Chinese UI fell into
the launcher's global branch together with ar/fr (`KNOWN_AR`: Google Maps and Waze), so Amap was not there (PR #200
noticed this too). TNTfish added both Amaps to all branches, and the "Navigator" page grows its grid from 5 to 6 rows.

## Decision

The Chinese UI gets its own navigator branch `KNOWN_ZH`: only Amap and Amap Auto. Google and Waze are removed there
because they do not work in China (owner, 16.11). The ar/fr and ru/en branches did not change. For other services
(music) Chinese is still global. Amap starts as a window, like Waze (`noHints`): it has no Car App car part. The
"zh-CN" tag from prefs on Android 10–12 is parsed by language (`AppLocale.languageOf`), otherwise the Chinese UI fell
into none of these branches.

## Alternatives

- A dynamic number of rows, as in TNTfish: the section buttons on the left sit on the same grid and would jump when
  entering "Navigator". On a 1280×480 strip a row would shrink from ~66 to ~54 px and the switch would lose its caption.
  Declined without a car test.
- Amap in ar/fr or ru/en: grey tiles where Amap is not needed.
- Launching the Amap car UI (`UcarMapActivity`, `isUcarMode`) from PR #200/#213 — a separate task.

## Consequences

No branch has more than four tiles (test `navigatorTilesFitTwoRowsAndAreKnown`). A fifth navigator needs a new page
layout, not an extra row. A saved Google does not apply in Chinese: Amap is taken if installed.
