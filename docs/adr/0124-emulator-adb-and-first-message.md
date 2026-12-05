# 0124. Emulator: no CarLife while ADB owns the USB link, no heartbeat before the phone speaks

- Status: accepted
- Date: 2026-12-05
- Sources: user photo of the emulator log (05.12, Xiaomi phone), `android/emulator/.../EmuController.kt`,
  `proto/HuSession.kt`, `usb/AoaLink.kt`

## Context

The user's log showed a loop: `tcpip 5555` over USB, "device detached", a CarLife session that sent
HU_PROTOCOL_VERSION and then ended after 5 s ("write failed, phone not reading") or 8–13 s ("USB connection lost"),
then another `tcpip`. Two emulator behaviours fed it:

- `tcpip` restarts adbd and the phone re-enumerates on USB a few seconds later. The scan loop switched the phone to
  AOA right away (or even while the ADB job still ran), so the accessory session died with the re-enumeration.
- The session sent a VIDEO_HEARTBEAT every second from the start. An AOA write blocks until the phone's app opens
  the accessory, so before the app answered these heartbeats only queued up behind the protocol version.

## Decision

- While an ADB job over USB runs, and for 1.5 s after a shell command / 6 s after `tcpip`, the scan does not switch
  the phone to AOA; the status line says so.
- The HU heartbeat starts only after the phone's first message.
- A first-open timeout names the likely cause (the phone's app did not open the connection: open AutoBridge, check
  activation) instead of "phone not reading"; the session header in the log carries the emulator version, so a photo
  of the log shows which build it is.
- ADB pressed while the phone is an accessory says that ADB does not work in CarLife mode.

## Alternatives

- Keep heartbeats from the start, as some cars do — they gain nothing before the app reads and hide the real cause.

## Consequences

The phone side of the user's loop is not proven: without the phone's log it is unknown whether AutoBridge refused the
session (e.g. desktop not activated). Revisit with the phone log if sessions still end before the first picture.
