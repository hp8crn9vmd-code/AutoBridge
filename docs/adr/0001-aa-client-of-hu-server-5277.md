# 0001. The bridge is a client of the head unit's Android Auto server on 127.0.0.1:5277, without an intent into Gearhead

- Status: accepted (the Android Auto stack was later removed from AutoBridge)
- Date: 2026-10-06
- Sources: `docs/aa-headunit.md` §1.1–1.4, README.md, commit 4fbea1e "Headswap 1.0", `aa/AapSession.kt`

## Context

We needed an Android Auto stream on the phone without a dongle or a second device. Third-party ways to start AA
"from inside" (an intent into `WirelessStartupActivity`, a TCP server on port 5288) are broken on AA 17.4+ and Android 16.

## Decision

Headswap itself acts as the AA head unit: it connects as a TCP client to the head-unit server that Android Auto
itself opens on `127.0.0.1:5277`, and goes through version, TLS, service discovery, channel opening and H.264 video
(`aa/AapSession.kt:53`, default port `:30`). For the car the same phone stays a CarLife device (AOA or wireless). The
user enables the head-unit server by hand in AA developer mode (see 0002).

## Alternatives

- LEGACY (AA < 17.4): our TCP server on 5288 plus an explicit intent into Gearhead. Per `docs/aa-headunit.md` §1.3–1.4
  it breaks on AA 17.4+ and Android 16, so it is not used.

## Consequences

- The bridge depends on AA keeping the head-unit server on loopback. A change in AA behaviour breaks everything at once.
- Without the head-unit server enabled in AA, Headswap cannot work: hence the server check screen and the onboarding
  hints (see 0003).
- The server is one-shot and fragile: rules for handling it are in 0003.
- To AA we look like "Google / Desktop Head Unit" (0015).
