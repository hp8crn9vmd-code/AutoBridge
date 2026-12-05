# 0010. Baidu CarLife 8.6.7 is the reference behaviour; a difference from it is a bug

- Status: accepted
- Date: 2026-10-26
- Sources: PR #5, #18, #68, #83, #119, reverse engineering of `libencryption.so` and `com.baidu.carlife.*`, `CarLifeSession.kt:392`, `:603`, `:628`, `Handshake.kt:128`

## Context

Manufacturers tested head units only against the real Baidu CarLife. Any difference in our behaviour (message order,
write size, a pause) may be taken by the head unit as a failure and end the session. The protocol spec is not enough.

## Decision

If a head unit behaves strangely, first look at what Baidu 8.6.7 does (reverse engineering) and repeat it. Done so for:

- authorization 2.0: `md5hex("CARLIFE" + brand + model + sdk + date)` (PR #5); Mobis CCNC sends "1" without "2.0;",
  Baidu stays silent on it — so do we (`CarLifeSession.kt:392`);
- heartbeat on PAUSE (0007);
- rejoining Wi-Fi Direct when the group falls apart, after `WifiDirectDiscoverManager` (PR #68, 0014);
- an AOA write in one write and MIC/WAKEUP like `VrManager` (Mobis, PR #119, 0009);
- `CAR_DATA_START` only in reply to RSP and only for declared modules. A blind START (even a single OIL) freezes Vezel
  video; confirmed in two branches on 25–26.10, fuel from the cluster closed. In `main` the message is never sent (only
  `CAR_DATA_SUBSCRIBE` exists, `Handshake.kt:128`).

## Alternatives

- Blind `CAR_DATA_START` — freezes video, rejected.
- Our own reading of the protocol where Baidu behaves differently — rejected as a working rule.

## Consequences

- Before a new workaround, look for its counterpart in the Baidu decompilation; without one the change is risky.
- Reverse engineering does not hold everything: where Baidu is silent, guesses must be checked in a car.
- Version 8.6.7 matches the `versionName` of the legacy APK (0013).
