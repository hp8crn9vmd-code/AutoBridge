# Alice on the voice button in Headswap 4.0

The voice-assistant button on the steering wheel or on the head unit, in desktop mode, calls Yandex Alice. By default she answers by voice only, through the car speakers, and a plate at the bottom of the screen shows whether she is listening, thinking or speaking. It works with a locked phone too. A route Alice builds goes to the navigator on the desktop by itself.

## What you need

- Headswap 4.0.0-beta8 or newer, desktop mode.
- The **"Yandex — with Alice"** app on the phone, from Google Play or RuStore. The old "Yandex Start" works too. Yandex Browser and other Yandex apps do not: Headswap looks for "Yandex — with Alice" specifically.
- A navigator for routes: Yandex Navigator, Yandex Maps, 2GIS, Google Maps, Waze or Organic Maps.

## Phone setup

1. Install "Yandex — with Alice" and open it once on the phone. Sign in to a Yandex account if the app asks.
2. Allow the app to use the microphone. Alice listens through the phone microphone (or a Bluetooth headset), not the head-unit microphone.
3. Make Alice the default assistant: Settings → Apps → Default apps → Digital assistant → "Yandex — with Alice". Voice-only mode was tested this way.
4. On Xiaomi, Redmi and POCO allow Yandex autostart and remove battery-saving restrictions for it. Otherwise the system may close it in the background, and Alice will silently stop answering.

## Headswap setup

1. Turn on desktop mode and complete activation in Headswap.
2. If you updated from an old version and Alice or routes behave oddly, activate again. The permissions activation grants are needed to hide Alice on the head-unit screen and to close extra windows on the phone.
3. In the launcher settings choose a navigator: Alice's routes will go there.
4. Launcher settings → System → **"Alice voice only"**. On by default. Turn it off if you want to see Alice as a panel on the left, as before.

## How to use

1. In the car, on the Headswap desktop, press the voice-assistant button on the wheel or the head unit.
2. Wait for Alice's sound signal. Together with it a "I'm listening" plate appears at the bottom.
3. Speak: "what's the weather", "play music", "build a route to …". While Alice thinks and answers, the plate shows "Thinking..." and "Speaking". Do not interrupt her or press the button again while she asks back.
4. The plate disappears by itself when Alice is done or has started music. Tap the plate to close Alice earlier.

### Route

1. Say "Build a route to …" with the full address: "to 93 Gaidar Street", not "to Gaidar 93". Alice may take a short phrase as a search.
2. Alice shows the options in her own view. Press the voice button again and say "Let's go by car".
3. The navigator on the desktop opens with the route options; the plate says "Route in the navigator". Pick an option and press "Go". Google Maps starts guidance right away.

If the route does not reach the navigator, turn on "Cluster prompts" for it in the navigator settings in the launcher and try again.

## Alice as a left panel

If "Alice voice only" is off, the voice button opens a vertical panel with Alice at the left edge and dims the rest of the screen. Close the panel by pressing the voice button again, with "Back", or by tapping the dimmed part of the screen. On a route request the panel closes by itself and the navigator opens. With a locked phone the panel may not work.

## If something is wrong

- **Nothing happens on the button.** Check that "Yandex — with Alice" specifically is installed, that it is the default assistant and that the Headswap desktop is open on the head-unit screen.
- **No signal, no plate.** Open Alice on the phone with a long press of the power button or the assistant gesture. If she does not answer even then, restart the phone. Check Yandex autostart.
- **Alice does not hear.** Check the microphone permission of the Yandex app. Alice does not use the head-unit microphone; speak into the phone or a Bluetooth headset.
- **Alice shows options but the navigator does not open.** Say "Let's go by car".

This is a beta feature. It has not been tested in a car with a locked phone yet, only on the stand.
