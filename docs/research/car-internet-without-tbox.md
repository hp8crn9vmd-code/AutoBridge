# Phase 3: internet for the car without TBox firmware

Status: study done (ADR 0126, phase 3); phase 3b items 1 and 3 built (design canvas InternetAr / HotspotOffEn,
approved by the user; `link/car/CarInternet.kt`, the Home cards). Items 2 (tethered data use) and 4 are not built.

## What a TBox gives the head unit

A TBox is the car's own modem. Root/firmware projects reflash or patch it to give the head unit internet. What that
internet is used for, by group:

1. **Apps on the car screen:** maps and traffic, music and podcasts streaming, voice assistant, weather, search.
2. **Head-unit native services:** the built-in navigation's online traffic, the head unit's own voice assistant,
   connected-car apps, map and firmware updates (OTA).
3. **Telematics and safety:** eCall, remote lock / climate from the brand app, stolen-car tracking.

## Where AutoBridge already is

- **Group 1 is already covered without any TBox.** Apps on the car screen run on the phone (CarLife projection and
  the AutoBridge desktop on the virtual display), so they use the phone's own mobile data. Nothing has to reach the
  head unit's network stack. This is most of what users want a TBox for, at no extra cost and with no firmware.
- **Group 3 is out of scope by rule.** The TBox stays as it is: AutoBridge never touches car firmware (ADR 0126), and
  safety functions must not depend on a phone being in the car.
- **Group 2 is the only real gap:** native head-unit features that need the head unit itself to be online.

## Paths to put the head unit online, from user space

| Path | How | Works without root? | Verdict |
|---|---|---|---|
| Phone hotspot (`WlMode.HOTSPOT`) | the head unit joins the phone hotspot; CarLife runs over it (beacon UDP 7999, `HotspotBeacon`) | yes; the user turns the hotspot on (an app cannot: tethering control is a privileged permission); `HotspotDetect` sees it | **the path**: the head unit is online as a side effect of wireless CarLife |
| Car's own Wi-Fi (`WlMode.CAR_WIFI`) | the phone joins the network the car (its TBox) provides | yes | the head unit is already online through its TBox; nothing to add |
| Wi-Fi Direct (`WlMode.P2P`) | the phone joins the head unit's P2P group | the link yes, internet no: Android does not route a P2P group to mobile data; forwarding/NAT needs root | rejected |
| Bluetooth tethering (PAN) | the head unit as a PAN client of the phone | the user turns it on in Android settings; the app cannot (hidden API); the head unit must support PANU | fallback for text-sized data only (about 1–2 Mbit/s); document, no code |
| USB tethering | RNDIS/NCM on the same cable | no: the cable is in accessory (AOA) mode for CarLife; switching USB gadget functions is the kernel-level control ADR 0126 rules out | rejected |
| Tunnel inside the CarLife session | carry head-unit traffic over a CarLife channel | the head unit's firmware does not know such a channel; it would need software on the head unit | rejected (no firmware changes) |

## What can be built (phase 3b, after the user's choice)

Only around the hotspot path, all of it on the phone and inside the existing rules:

1. **"Car internet" status in hotspot mode.** The head unit's IP is known from the CarLife TCP connections, so the app
   can say "the car is online through your phone" without any privileged client list.
2. **Data-use awareness.** A head unit online through the hotspot can start a map or firmware download over mobile
   data. The phone cannot filter tethered traffic without root (a `VpnService` sees only the phone's own apps), so the
   honest options are: a one-time warning when hotspot mode is chosen, and optionally showing the tethered traffic of the
   session. That needs the "usage access" special permission the user grants in settings; it is not privileged, but it
   is a new permission, so it is listed in `NoRootGuardTest` only after approval. Reading the tethered total needs a
   test on real phones first (not verified).
3. **Hotspot auto-off guard.** Phones turn the hotspot off when idle (noted for HyperOS in `wireless-e2b-home.md`). The
   app can detect the drop (`HotspotDetect`) and tell the user, not turn it back on.
4. **Bluetooth tethering note** in the wireless help for head units that do not join a hotspot.

Every item has UI, so a design mockup comes before code (CLAUDE.md).

## How this beats the firmware approach

| Criterion | TBox / head-unit firmware patch | AutoBridge |
|---|---|---|
| Apps on the car screen online | after a patch, through a car SIM | already, through the phone |
| Risk to the car | firmware change on a unit that also runs climate and safety | none |
| Extra SIM / plan | often | none: the phone's plan |
| Safety functions (eCall) | at risk if the TBox is patched | untouched |
| Head-unit native online features | yes | through the hotspot path, user-controlled |

## Open question for the user

Which head-unit native features need the internet in the target cars (built-in navigation traffic, the head unit's
voice assistant, updates, something else)? If none matter, phase 3 ends here: group 1 is already covered. If some
matter, phase 3b starts with items 1 and 3 (status and hotspot auto-off), then 2 after a test on real phones.
