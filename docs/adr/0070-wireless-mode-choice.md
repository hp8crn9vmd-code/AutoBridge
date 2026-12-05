# 0070. "Over the air": the person chooses one of four methods once, the box is chosen like a Bluetooth device

- Status: accepted
- Date: 2026-11-28
- Sources: the owner's decision of 2026-11-28; `link/car/WlModePrefs.kt`, `link/car/WlScreenModel.kt`, `ui/SettingsScreen.kt` (`wirelessCard`), `BridgeService` (`ACTION_BOX`, `ACTION_BOX_AUTO`), `link/box/BoxConnector.kt`

## Context

The "Over the air" section had one card with three start buttons (car over Wi-Fi, dongle, box), the car choice and the
car network fields. People did not understand which button was for their car. The box started only by a button,
although the phone brings up Bluetooth and Wi-Fi to it by itself.

## Decision

Owner, 2026-11-28: the person chooses one of four methods once: Wi-Fi Direct, car Wi-Fi, a hotspot on the phone, a box in
USB. After that the screen shows only that method's steps.

- The box is chosen as a Bluetooth device, the same as the car in Wi-Fi Direct, and then connects by itself on that
  device's ACL. After the choice the box starts at once.
- "Wait for a dongle" was removed from settings: the box replaces the dongle. The dongle engine (`ACTION_DONGLE`,
  `DongleListener`) stays in the code without an entry from settings.
- What to show is decided by the pure `WlScreenLogic.screen` (mode, stage, whether a device is chosen, BT nearby,
  hotspot on); rendering reads only its result.

## Alternatives

- Recognising the box by the "Dongle" name without a choice — rejected by the owner: the box is chosen explicitly, like
  the car. They did not explain the reason further.
- A separate "Connect by itself" switch — not needed: a remembered device is the auto-connect.
- Narrowing the engine of the three car methods by the chosen mode — not done, no cars to test. The mode limits only the
  use of the saved car network (`WlPolicy.useCarWifi`).

## Consequences

- The choice is stored in prefs `wl_mode` (`WlModePrefs`, a separate file: `CarProfile.clear` does not erase it).
- Invariant: the device in `CarProfile` is a box if and only if `WlMode == BOX`. Switching through BOX forgets the device
  (`WlPolicy.forgetOnSwitch`). `set` does not stop a running service: before a mode change the screen sends
  `ACTION_STOP`.
- ACL is routed by mode: `ACTION_BOX_AUTO` versus `WIFI_B_AUTO*`. There is no hang-up on ACL for the box: it drops
  Bluetooth itself as soon as Wi-Fi is up (tested on a phone 2026-11-28), and a hang-up would kill a connection in
  progress.
- In BOX mode the box is not one-shot: re-armed 2 s after a session, 4 s after the first three failures in a row and
  10 s after later ones; after 8 failures in a row re-arming stops until the next ACL_CONNECTED or a manual start.
- "Stop" mutes the auto start while the box's ACL events come more often than once per 3 minutes (`boxMuted`,
  `boxSeenMs` in `WlModePrefs`); a manual start lifts the mute.
- The second auto-start trigger is opening the app (`MainActivity.onResume`) when there is no service. After a force
  stop and re-activation the box did not connect by itself: ACL does not come again, the box already drops Bluetooth
  after Wi-Fi is up. Opening does not lift "Stop". Likewise opening the app starts waiting for the car in the other
  modes if it is connected over BT (`WlPolicy.carOpenCheck`): people complained that after the app was killed they had
  to reconnect BT because ACL does not repeat (owner). After "Stop" opening does not raise waiting (`carMuted`) until
  ACL_CONNECTED or a manual start.
- `CarLifeState.wlStage` (OFF/WAIT/LINK/UP/NO_LINK) is the stage for the screen; the service writes it.
- Not tested in cars.
