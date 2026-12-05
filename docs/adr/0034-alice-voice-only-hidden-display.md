# 0034. Alice voice only: a hidden display and a plate

- Status: accepted, complements 0026
- Date: 2026-11-07
- Sources: stand 07.11 (the owner's locked Xiaomi), `launcher/LauncherActions.voiceOnly`, `launcher/AliceVoice`,
  `launcher/AliceVoiceUi`, Claude Design mockup "Alice on the desktop"

## Context

The Alice panel of 0026 is silent on a locked phone. Yandex's assistant session immediately opens the full app with
`Alice.LOCK_BEHAVIOUR=LOCKED`, and the lock screen does not let it in. Yandex's lock-screen setting is hidden on the
owner's phone. Owner: "Let Alice work on the phone. What matters to me is that she passes the route inside."

## Decision

An "Alice voice only" setting (on by default). The voice button opens the same Alice child display, but as a 1×1 px
layer in a corner: the display is ALWAYS_UNLOCKED and invisible on the head unit. Off screen a TextureView gives no
texture and the display is not created. Alice's voice reaches the head unit through desktop audio capture (USAGE_MEDIA,
CONTENT_TYPE_SPEECH).

The Yandex session opens MainActivity on the phone screen. The catcher moves it to the hidden display. A second press
closes the panel's tasks and starts Alice again: ASSIST over a live task dragged it onto the locked screen and listening
was reset. The dialogue context survives the restart.

Route by voice: "Build a route to X", then "Let's go by car". Alice sends `yandexnavi://build_route_on_map`, the route
goes to the car part of the tile's navigator, the driver presses "Go" (owner: we do not press it ourselves). An empty
Navigator that Alice opened without a route is closed, otherwise the route goes into its task and the catcher does not
see it.

A plate at the bottom centre shows what Alice is doing, by sound, without Yandex:
- "I'm listening" — Yandex's microphone open longer than 0.4 s;
- "Thinking..." — the microphone closed, no speech yet;
- "Speaking" — speech is playing, bars by capture level;
- "Route in the navigator" — 5 s.

The plate appears with the jingle, not on the press (owner). A microphone opened before the press or for longer than
10 s is Yandex's background listening and is not counted. If music starts after the answer, the plate goes away. A tap
on the plate closes Alice.

## Alternatives

- Alice on the phone screen, catching the route from there: does not work on a locked phone.
- Pressing "Go" in the navigator template ourselves: works (`car_click`), the owner declined.
- Opening Yandex voice search (`MainActivity` + `EXTRA_REQUEST_VOICE_SEARCH`) on the hidden display bypassing the
  session: BroAliceActivity did not come up. Launching Yandex from shell and force-stop broke its voice session until a
  reboot.

## Consequences

Alice must be the default assistant (tested only that way) and Yandex autostart must be allowed on MIUI. Moving tasks in
the middle of a MIUI transition once left a ghost window on the phone that swallowed gestures. For the first 4 s the
catcher also pulls a Yandex window opened on the phone by hand onto the hidden display. The Alice icon lives in
resources (`alice_icon`). Not tested in a car.
