# 0073. Silent re-activation on open and port 5555 on all brands

- Status: accepted, extends ADR 0033 and 0072
- Date: 2026-11-29
- Sources: issue #285 (Xiaomi 15, HyperOS), `dex/PhoneActivation.kt`, `dex/PhoneActivationService.kt`, `dex/VdmHostRestart.kt`

## Context

Activation is lost when the process dies (ADR 0072). Re-activation from the phone without a new code already exists,
but it needs wireless debugging every time, and Android turns it off outside Wi-Fi.

## Decision

A "Restore activation" switch in "Mode › Own launcher", off by default (the owner's decision on 29.11).

- `MainActivity.onResume`: activation is lost, desktop mode, a pairing is saved — a silent activation start. No `pair()`
  and no code field. Loopback ports in turn: the previous activation's, 5555, `service.adb.tls.port`, then mDNS on Wi-Fi.
  A retry at most once per 5 minutes (`autoTriedMs`), otherwise a failing attempt would loop restarts.
- 15 s after READY (the launcher left adbd's cgroup) the app asks adbd for `tcpip:5555` while Wi-Fi is there. This used
  to be Samsung only; now on all brands, but only with the switch (the owner's decision on 29.11).

## Consequences

Until reboot adb listens on TCP 5555 on all networks and admits only our key. Without "USB debugging" adbd stops outside
Wi-Fi together with the port. Not tested on HyperOS. Activation restarts the app: the user opened Headswap, and a couple
of seconds later it opens again. It does not start from the background (the car connected, the app not open).
