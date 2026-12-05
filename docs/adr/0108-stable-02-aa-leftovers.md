# 0108. Этап 02, шаг 3: остатки Android Auto и мёртвый блок «Приложения для видео»

Date: 2026-12-05

## Context

После удаления стека AA (`cf9000b`) в `aa/` остались построители и разборщики сообщений AAP, которые вызывают только тесты:

- `AapPb`, `AapOut`, `AapSdOptions`.
- Все построители сообщений `AapMessages`, включая `serviceDiscoveryResponse` и `describe`.
- `VideoMode.sdOptions`.
- Разбор ch9/ch10 в `AaMeta`: `parse*`, `dispatch`, `turnFrom*`, `maneuverName`.

Работающий код берёт из `AapMessages` только номера каналов и действий касания. `MetaRelay` получает уже готовые модели (`AaMediaStatus`, `AaNavTurn`) от рабочего стола и навигатора.

В `SettingsScreen` блок «Приложения для видео» и «Марка автомобиля» (`buildAppsBox`) нигде не вызывался. `aaBox` и `appsHost` не присваивались, поэтому `refreshApps` и `maybeShowAppsWarning` ничего не делали. Настройка `carMake` влияла только на SDR, а `appsWarningShown` только на этот блок.

## Decision

Удалить:

- **`aa/`:**
  - Построители и разбор AAP.
  - `VideoMode.sdOptions`.
  - Разбор ch9/ch10 в `AaMeta`. `glyph`, `noRoadName` и константы остаются.
- **Блок «Приложения для видео» в `SettingsScreen`:**
  - Сам блок.
  - `ui/HuApps.kt` и `HuAppsTest`.
  - `carMake`, `CAR_MAKES` и `appsWarningShown`.
  - Строки `apps_*` и `set_car_make*` на 5 языках.
- **Тесты AAP:** `AapProtocolTest` и тесты SDR в `VideoModeTest`, `CustomVideoModeTest`, `SpsCropTest` и `AaMicTest`.

Тесты `MetaRelay` (музыка, навигация, Honda, CN7) сохранены. Сообщения AA для них теперь собирает тестовая фикстура
`test/.../aa/AaPayload.kt`: туда перенесены `AapPb` и прежний разбор. Удалены только 6 тестов, которые проверяли сам разбор.
Эталоны `golden.txt` остались, загрузчик `Golden` вынесен в `Golden.kt`.

Попутно убраны неиспользуемые импорты в `SettingsScreen`, `EqualizerSection`, `WirelessSettings` и `BridgeService`, оставшиеся после разделения файлов (ADR 0104).

## Consequences

Поведение не меняется: экраны, которые видит пользователь, те же, потому что удалённый блок не показывался. Сохранённые значения `carMake`
и `appsWarningShown` остаются в prefs и не читаются.
