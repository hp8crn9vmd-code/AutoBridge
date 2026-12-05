# 0113. Head-unit emulator: CarLife over Wi-Fi and a tablet instead of a PC for `adb tcpip 5555`; FT study

Date: 2026-12-05

## Context

The owner sent the FT 4.0.0 release (github.com/OneAboveAll1964/ft-app, Apache-2.0) and asked to study it, to say
whether it solves the full-screen problem (e:NS1, ADR 0105), and to teach the tablet emulator (`android/emulator`,
ADR 0093) to work with ADB over Wi-Fi. The owner clarified: both are needed — a tablet instead of a PC, and CarLife over
Wi-Fi.

What FT does (read in the code, not run):

- Picture size — `VideoPlans.plan`: by default `SIZE_CAR` — a stream of exactly the size the head unit asks for in
  VIDEO_ENCODER_INIT; there is also a "Baidu size" (standard steps) and a "custom size". No knowledge about the e:NS1 or
  square windows. AutoBridge does the same: the head unit's requested size, its own modes and `SQUARE_1080`.
- "Apps on the car" — a privileged helper through the phone's own adbd on 127.0.0.1:5555; the port is opened once with
  `adb tcpip 5555` from a PC (until the phone reboots). AutoBridge already does this and more: activation from the phone
  itself through wireless debugging pairing, pinning 5555 (`VdmHostRestart.pinViaAdbd`), trying loopback ports
  including 5555 (`PhoneActivationPolicy`).

## Decision

- Full screen: FT does not solve it. If the e:NS1 asks for 16:9, FT in `SIZE_CAR` mode will send 16:9 and get the same
  strip; FT's "custom size" = our `SQUARE_1080`/custom mode. Only a log and a photo from the car will answer
  (`docs/audit/12-qa.md`, item 1). FT code is not brought into AutoBridge (plan rule 1).
- Emulator, a tablet instead of a PC: `adb/` — our own ADB host over USB (CNXN, an RSA token signature, with an unknown
  key — the public key and the "Allow USB debugging?" prompt on the phone, then the `tcpip:5555` service). The tablet's
  key is stored in the app's files. An "Enable wireless ADB" button. After that AutoBridge activates through 5555 without
  a PC and without wireless debugging until the phone reboots.
- Emulator, CarLife over Wi-Fi: `net/Tcp6Link` — six sockets to the phone's ports (7240, 8240, 9240, 9241, 9242, 9340),
  like a real head unit and `pc-headunit --transport tcp6`; the address by hand or from the phone's beacon (UDP 7999).
  `HuEngine` and the session do not change: the link adds/removes the outer header. A "Over Wi-Fi" button, reconnecting
  as for USB.
- The buttons were added to the existing connection card in the same `Glass` style; no separate mockup was made — this is
  a test tool, not the app's UI.

## Consequences

- JVM tests: the ADB protocol against a fake adbd (the signature is checked with the public key, a user refusal, the
  Android `RSAPublicKey` format), `Tcp6Link` against six local sockets.
- Device checks: a tablet + a phone over USB with debugging on; the tablet on the phone's hotspot for Wi-Fi.
- This touches neither the head-unit firmware nor the car's system: ADB goes only to the owner's phone with their
  permission.
