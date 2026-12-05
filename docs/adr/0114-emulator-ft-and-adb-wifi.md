# 0114. Head-unit emulator: FT compatibility, ADB over USB and over Wi-Fi

Status: accepted

## Context

The user wants the tablet emulator to work with both AutoBridge and FT (a phone CarLife app, Apache-2.0, only studied,
no code taken), and the tablet to be the "PC" for ADB both over USB and over Wi-Fi.

A comparison with FT's sources showed that the transport matches (AOA `Baidu/CarLife`, ports
7240/8240/9240/9241/9242/9340, UDP beacon 7999, inner headers of 8/12 bytes). Only the session differs:

- to `HU_AUTHEN_REQUEST` FT answers "best-effort" — it returns the random value as is. The emulator computed MD5 and
  dropped the session;
- after `STATISTIC_INFO` FT sends `MD_FEATURE_CONFIG_REQUEST` and waits for `HU_FEATURE_CONFIG_RESPONSE`;
- if `VIDEO_ENCODER_INIT` does not come within 2.5 s or the car asks for `CONTENT_ENCRYPTION=1`, FT sends
  `MD_RSA_PUBLIC_KEY_REQUEST` (0x0001006A); without an answer it stays in the clear.

For its helper FT also asks a PC for `adb tcpip 5555` or `adb shell "<command with a token>"`.

## Decision

1. `HuSession(strictAuth)`. Tests and the old behaviour — strict. The emulator app — lenient: a wrong answer is logged
   (`AUTH MISMATCH … (echo of the random)`), `auth=false` is visible in the status and the report,
   `HU_AUTHEN_RESULT=1`, the session goes on, as with most cars. The emulator still shows an AutoBridge authentication
   error but does not drop the session.
2. To `MD_FEATURE_CONFIG_REQUEST` the emulator answers with the same feature list. To `MD_RSA_PUBLIC_KEY_REQUEST` — only
   a log line: the car does not offer encryption, the session stays open (as FT does with no answer).
3. `AdbSession` is split into the connection (CNXN + RSA) and one service: `tcpip:<port>` or `shell:<command>` (output
   until CLSE or 10 s of silence). `AdbTcp` — the same protocol over TCP to the phone's adbd (5555 after tcpip; not the
   Android 11+ wireless debugging port, which uses TLS after pairing). The default address is the tablet's Wi-Fi gateway
   (the phone's hotspot).
4. An "ADB commands" button: USB or Wi-Fi, an address, a command as on a PC (`Adb.parse`: `adb tcpip 5555`,
   `adb shell "…"`, `shell …`, a bare line) and presets: tcpip 5555, open AutoBridge, open FT, phone state. FT's "PC
   command" for the helper is pasted as is. Over USB — only without a CarLife USB session (the phone is either in AOA or
   in debugging); over Wi-Fi — possible during a session.

## Consequences

- FT projects onto the emulator over USB and over Wi-Fi; testing on a real phone with FT is up to the user.
- The emulator does not implement CarLife encryption; if a car that requires it appears, that is a separate task.
- New emulator permissions: `ACCESS_WIFI_STATE` (the gateway). Tests: `AdbSessionTest` (shell, command parsing,
  host:port), `HuSessionTest` (lenient authentication, feature config, encryption request).
