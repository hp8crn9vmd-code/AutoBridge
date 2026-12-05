# 0026. The desktop voice button opens Alice in the left panel

- Status: accepted
- Date: 2026-11-05
- Sources: Vezel drives on 04.11 and 05.11, stand 05.11, `dex/PhoneAssistant`, `launcher/EmbedHost` (slot `alice`)

## Context

On the desktop the voice button went to the desktop display as KEYCODE_SEARCH, and Android ignored it. We need an
assistant that works as in Android Auto: on the head-unit screen and with the phone locked.

## Decision

The voice button (MODULE_CONTROL VR=1, VR_START from the steering wheel) opens a vertical panel 0.8×height to the left of
the rail. It holds a child display with "Yandex with Alice" on it (ACTION_ASSIST on `AssistantActivityAlias`, without a
LAUNCHER check). There are now three child displays: navigator, app, Alice. If Yandex, chosen as the assistant,
restarts itself on the phone screen, its task is moved into the panel (MANAGE_ACTIVITY_TASKS from the activation). With
the launcher not on screen or another launcher chosen, Alice opens over the whole desktop display.

A route from Alice. She opens Navigator with the deep link `yandexnavi://build_route_on_map` right in her panel. We close
the task and the panel, and hand the point (`lat_to/lon_to`) to the tile's navigator, as the AA host does: `onNewIntent`
with `androidx.car.app.action.NAVIGATE` and `geo:lat,lon`. Yandex builds the route only on the next `getTemplate` of the
root screen, so after the intent the host asks for the template again. The navigator that Alice's trampoline raised on
the phone screen is closed. A navigator in a window (Google Maps) gets `google.navigation:q=`. Stand 05.11: Yandex
Navigator, Yandex Maps and 2GIS show route options.

While the panel is open the head unit gets MODULE_STATUS VR=1, on close VR=0, as from Baidu MD. Without this the Vezel
reports a few seconds after the voice button that a voice session cannot be activated (drive 05.11, done blind). Before
releasing the panel's display its tasks are closed: otherwise Yandex moves under the launcher, and the next Alice call
goes into that old task and closes.

## Alternatives

- Gemini. The VOICE_COMMAND/ASSIST/VOICE_ASSIST intents open the wrong thing or close without a BT headset. On
  KEYCODE_VOICE_ASSIST Gemini listens, but its window opens only on the phone screen and closes when the phone screen is
  off (a SCREEN_OFF receiver in Google). The voice plate for car apps admits only the Android Auto host by signature.
  Owner: "not suitable in this form".
- A shadow AA with the microphone: we are dropping the shadow AA.
- Alice over the whole display or in the navigation tile: Yandex is portrait only; on a landscape screen it is a column
  with margins.
- Moving the Navigator Alice opened onto the phone screen: the route does not reach the car part.

## Consequences

Alice listens to the phone or BT microphone, not CarLife. Not yet tested in a car with the phone locked. If Yandex moved
by itself, it may guard against a second copy (`MultipleYbmaGuardSplashActivity`) and return to the phone. The route for
Google Maps was not tested on the stand. It has no cluster hints; that is a separate task. Closing tasks needs the
REMOVE_TASKS permission from the activation.
