# Headswap: wireless mode (beta), instructions for testers

You need a car whose CarLife on the head unit has a **wireless connection** (Wi-Fi / "WLAN" / "wireless CarLife"). If the CarLife menu on the head unit offers only USB, wireless will not work and there is nothing to test.

The beta is a separate APK. It installs over regular Headswap and keeps the settings. Cable mode works as before: if you plug in the cable, USB wins.

## What to do

1. Install the beta APK.
2. On the phone turn on the **hotspot**. If you can choose the band, pick 5 GHz. Turn off hotspot auto-off if the settings have it.
3. On the head unit: connect it to the phone's hotspot (find the phone's network in the head unit's Wi-Fi settings and enter the password). Not every head unit has this item; if it doesn't, say so in the report.
4. Open CarLife on the head unit. If CarLife lets you choose the connection type, choose wireless (Wi-Fi).
5. In Headswap: Settings → "Over the air" → "Wait for the car over Wi-Fi". On Android 17 allow access to "Nearby devices".
6. Wait up to 2–3 minutes. If Android Auto appears on the head unit, drive for 10–15 minutes: touch, music, navigation, voice from the steering-wheel button.
7. Whether it worked or not, press "Send wireless report" and send the file together with the filled-in template below.

**If the head unit connects to the phone by itself over Bluetooth and Wi-Fi Direct (for example, Mazda):** no phone hotspot is needed. Turn on Bluetooth and Wi-Fi on the phone; the phone must be paired with the car. Press "Wait for the car over Wi-Fi", allow "Nearby devices" (location on older Android). Then choose the wireless connection in CarLife on the head unit. The "Bluetooth carlife" line on the report screen shows how far it got: "head unit connected", "joining the group", "phone in the head unit's group", "gave the head unit the IP, waiting for TCP from the head unit".

To stop the mode: the "Stop" button in the same place.

## Report template

```
Car: make, model, year, market (China / other)
Head unit: name and software version, if visible in the menu
How the head unit joined Wi-Fi: (to the phone's hotspot / the head unit runs its own Wi-Fi / did not find the item)
Connection type in the CarLife menu on the head unit (verbatim, as written):
Was the CarLife tab open on the head unit before pressing the button in Headswap: yes / no
Phone: model, Android / firmware version
Hotspot band: 2.4 / 5 GHz / don't know
Result: AA on the head-unit screen — yes / no; if not, what the Headswap screen showed (the "Wireless: …" line)
What worked: touch / music / navigation / voice / calls
Drops: were there any, after how many minutes
Heat and charge: % at the start and at the end, was the phone charging or not
Report attached (zip): yes
```

## What is in the report

App logs, the `wireless.log` file (wireless connection steps) and phone details. The hotspot password and name do not go into the report. What does: the phone model, the head-unit name, addresses in the hotspot's local network.
