# 0116. Activation with "USB debugging" only (no wireless debugging)

Status: accepted (an extra path; the old one stays until tested on a phone)

## Context

Item 9 of the task: can wireless debugging be avoided? The desktop needs a shell process (uid 2000), and only adbd gives
one. Today manual activation needs Wi-Fi and pairing with a code in "Wireless debugging" (adbd's TLS port), the silent one
needs a saved pairing; port 5555 on loopback is already tried, but only after pairing (ADR 0073).

After `adb tcpip 5555` from a PC or from the tablet emulator over USB (ADR 0113/0114) adbd listens on TCP 5555 on all
interfaces, including loopback, until reboot and while "USB debugging" is on — even without Wi-Fi. The plain (non-TLS)
adbd entry admits any key after the "Allow USB debugging?" prompt on the phone's own screen.

## Decision

`PhoneActivationService.run`: if `service.adb.tcp.port` = 5555 (`VdmHostRestart.fixedPortOpen`), first activate on
127.0.0.1:5555 without Wi-Fi, without a code, with the app's key (Kadb sends the public key, the phone asks for
permission). Any error — fall back to the old path (Wi-Fi, pairing). Success sets `paired = true`; from then on silent
re-activation also tries 5555 first.

## Consequences

- The minimum for a user without wireless debugging: "USB debugging" + `adb tcpip 5555` once (a PC or the "Enable
  wireless ADB" button in the head-unit emulator) after every phone reboot + "Allow" on the phone.
- Limitation: after a reboot 5555 is closed (a regular shell cannot make the port persistent); a new `tcpip` is needed.
- Not tested on a phone: Kadb's 15 s timeout for pressing "Allow", HyperOS behaviour. An item in `docs/audit/12-qa.md`.
  The old path is not removed until this is confirmed.
