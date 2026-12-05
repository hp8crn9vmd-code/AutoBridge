# Headswap — Android Auto on CarLife head units

**English.** Headswap is an Android app that runs Android Auto on head units that only support Baidu CarLife 2.0 over USB (common on Chinese-market cars). The phone talks to Android Auto's "head unit server" on 127.0.0.1:5277 as if it were a head unit, re-encodes the 1280x720 video, and presents itself to the car as a CarLife phone over USB (AOA). Touch is mapped 1:1, audio and microphone go over USB. No dongles. Verified on a 2024 Honda Vezel. Unofficial, not affiliated with Google, Baidu or Honda. GPL-3.0.

![Android Auto on the stock Honda Vezel head unit](screenshot.jpg)

> This is the README of the original Headswap project, kept for attribution and history. AutoBridge has since removed
> the Android Auto stack; see the main [README](../README.md).

## What it is and why

Many Chinese-market cars have only Baidu CarLife in the stock head unit, and no Android Auto. The usual cure is a dongle
or a replacement head unit. Headswap does without them: an app on the phone itself makes Android Auto a "head unit" for
itself and moves the picture and controls into CarLife, which the head unit understands.

## How it works

```
phone:  Android Auto  <->  Headswap  <->  USB (AOA, CarLife 2.0)  <->  CarLife head unit
        (head-unit server,  (bridge)
         127.0.0.1:5277)
```

- The app connects to Android Auto's "head unit server" (AA developer mode) over TCP as a head unit: version, TLS,
  services, H.264 1280x720 video.
- To the head unit it acts as a CarLife phone: it switches to a USB accessory (AOA), goes through the CarLife 2.0
  handshake and sends video into the VIDEO channel.
- The video is re-encoded and a frame is repeated every 100 ms. Without that the head unit drops USB on a static screen.
- Touches go 1:1: head-unit coordinates are mapped into the 1280x720 frame and sent to AA as touch events.
- AA audio and the car microphone go over USB (CarLife channels), not Bluetooth.
- The user enables the head-unit server in Android Auto once: the app only opens AA settings (⋮ → "Start head unit
  server"). The server is one-shot, so Headswap does not stop it and does not close the AA session needlessly.

## Compatibility

Confirmed cars (stock head units with Baidu CarLife, all for the Chinese market):

| Car | Baidu CarLife |
| --- | --- |
| Dongfeng Peugeot 5008 2024 | — |
| Honda Breeze, 2nd generation | — |
| Honda CR-V, 6th generation, pre-facelift | — |
| Honda CR-V 2026 1.5T | 2.0 |
| Honda CR-V 2026 hybrid (works with caveats) | — |
| Honda Vezel 2022–2024 (GAC Honda) | 2.0 |
| Hyundai Elantra, 7th generation, pre-facelift | — |
| Hyundai ix35 2021 | — |
| Jetta VS5/VS7 (Baidu CarLife only; the J-Link version is not supported) | 2.0 |
| Kia K3 2023 | — |
| Kia Sportage Ace | — |
| Mazda CX-5 2025–2026 | 2.0 |
| Mazda CX-50 | — |
| Mitsubishi Outlander 4 2022 | — |
| Skoda Kamiq GT 2021 | — |
| Skoda Octavia Pro | 2.0 |
| Toyota bZ4X | — |
| Toyota Corolla Cross 2024–2025 | 2.0 |
| Toyota Levin | — |
| Volkswagen Golf 8, Pro trim, 2021 | — |
| Volkswagen ID.Unyx | — |
| Volkswagen Lamando L | — |
| Volkswagen Sagitar 2021–2022, pre-facelift | 2.0 |
| Volkswagen T-Roc facelift 2026 | — |
| Volkswagen Tharu XR 2025–2026 | 2.1 |
| Volkswagen Tiguan L Pro / Teramont Pro | — |

For Honda CR-V 2026 / CR-V 2026 Hybrid on SEMIDRIVE X9 the car preset enables transcode + 30 fps, limited range and a
6 Mbit/s cap on Wi-Fi: 8 Mbit/s causes brightness/contrast flicker.

The current list is on the [project page](https://yegorkapomidorka.com/headswap/).

Reports about other cars are welcome (Telegram and 4PDA below). Minimum Android version: 10 (API 29).

## Installation (for users)

1. Download the APK: https://yegorkapomidorka.com/headswap/
2. In Android Auto enable developer mode (Settings -> tap "Version" 10 times) and in the three-dot menu the "Start head
   unit server" item. It must be enabled by hand (the "Open Android Auto" button in the app): there is no accessibility
   service any more.
3. Connect the phone to the head unit over USB.

Updates: in versions newer than 1.1.10 Headswap finds a new version in the [GitHub releases](https://github.com/YegorkaPomidorka/headswap/releases)
itself and installs it over the old one, keeping settings. It is turned off in Settings → Updates. On the first update
Android asks to allow installing apps from Headswap.

## Building from source

JDK 17 is required.

```
cd android
./gradlew assembleDebug
```

Release signing is read from `~/.android-keys/headswap-release.properties` (`storeFile`, `storePassword`, `keyAlias`,
`keyPassword`). Without this file only debug builds.

### Head-unit certificate

The app does not keep a certificate in the repository. Android Auto accepts from a head unit only a certificate signed by
Google Automotive Link. The public certificate and key used in open projects are in:

- [opencardev/aasdk](https://github.com/opencardev/aasdk) (a continuation of [f1xpl/aasdk](https://github.com/f1xpl/aasdk)):
  JVC Kenwood, `src/Messenger/Cryptor.cpp` (lines 253-299), also in `cert/headunit.crt` and `cert/headunit.key`;
- [andreknieriem/headunit-revived](https://github.com/andreknieriem/headunit-revived): `app/src/main/res/raw/cert` and
  `privkey`.

Put the PEM files like this:

```
android/app/src/main/assets/aa/jvc/cert.pem
android/app/src/main/assets/aa/jvc/key.pem
```

and/or (the headunit-revived set)

```
android/app/src/main/assets/aa/hur/cert.pem
android/app/src/main/assets/aa/hur/key.pem
```

For the PC emulator the same goes into `pc-headunit/certs/jvc/` (and `hur/`). `*.pem` and `*.key` are in `.gitignore`.

## Repository layout

- `android/`: the app (Kotlin, package `com.autobridge.app`): the AA <-> CarLife bridge (`BridgeService`,
  `CarLifeSession`, `CarLifeState`, `AppLog`), the AA client (`aa/`), the UI (`ui/`).
- `pc-headunit/`: a Python Android Auto head-unit emulator for debugging on a PC, see
  [pc-headunit/README.md](../pc-headunit/README.md).
- `docs/`: protocol specs: [aa-headunit.md](aa-headunit.md) (Android Auto from the head-unit side),
  [carlife-protocol.md](carlife-protocol.md) (CarLife over AOA), [carlife-v2-handshake.md](carlife-v2-handshake.md)
  (the CarLife 2.0 handshake).

## Limitations

- Calls only through Bluetooth HFP: they do not go over USB.
- The Android Auto head-unit server is one-shot: after a session drop it must be enabled again by hand.
- HyperOS forbids `adb input`, so some debugging techniques are unavailable.
- The CarLife 2.0 protocol is implemented exactly as far as the tested head unit requires (no authentication or
  encryption). Head units that require them will not work.
- Android Auto may change the head-unit server's behaviour at any moment: it is an undocumented developer mode.

## Links

- Website and APK: https://yegorkapomidorka.com/headswap/
- GitHub releases (the same APKs, the app updates from them): https://github.com/YegorkaPomidorka/headswap/releases
- Telegram: https://t.me/headswap
- 4PDA thread: https://4pda.to/forum/index.php?showtopic=1127415

## Disclaimer

An unofficial project. Not affiliated with Google, Baidu or Honda; Android Auto, CarLife and Honda are trademarks of their
owners. Use at your own risk. Do not get distracted while driving.

## License

GNU GPL v3.0, see [LICENSE](../LICENSE). © 2026 Yegor (yegorkapomidorka).

Exception: `pc-headunit/proto/*.proto` are based on the protocol definitions from
[headunit-revived](https://github.com/andreknieriem/headunit-revived) (AGPL-3.0). Everything else is GPL-3.0.
