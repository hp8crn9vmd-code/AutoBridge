# targetSdk 37 and ACCESS_LOCAL_NETWORK: check on the Android 17 emulator

Date: 2026-10-14. Build: debug, branch `claude/wireless-e1-transport`, compileSdk/targetSdk 37. Emulator AVD `A17` (API 37). The owner's decision: move to 37 before E2.

## What is in the code

- `build.gradle.kts`: compileSdk 37, targetSdk 37 (from stash `d24587f3`, which also has the debug command `aa_probe`, `aa/AaProbe.kt`).
- Manifest: `android.permission.ACCESS_LOCAL_NETWORK`.
- `MainActivity` debug commands (`--es cmd …`): `net_probe` (`link/diag/NetProbe.kt`: a "CarlifeHost" UDP beacon on 7999 to the broadcast address of every IPv4 interface and unicast `--es to <ip>`, a UDP 8999 responder, everything in `WL`), `net_perm` (the system permission request).
- debug tcp6: `--es debug_tcp6_bind 0.0.0.0` listens beyond loopback; the permission state is logged in `WL link begin`.
- Onboarding and asking the user for the permission: E4 (together with `NEARBY_WIFI_DEVICES` and BT).

## What the platform says about the permission

`pm list permissions`: `ACCESS_LOCAL_NETWORK`, `protectionLevel:dangerous`, group `NEARBY_DEVICES`. The system dialog is shared by the group: "Allow Headswap to find, connect to, and determine the relative position of nearby devices?". After "Allow": `granted=true, USER_SET`.

## Results

Link to the PC through the emulator NAT (`adb emu redir`): the phone sees the PC as 10.0.2.2, i.e. as a local-network host, not loopback.

| Check | Without the permission | With the permission |
|---|---|---|
| UDP 7999 beacon: broadcast 10.0.2.255 (eth0, wlan0) and unicast 10.0.2.2 | `sendto failed: EPERM` on every send | sent, the PC received 8 of 8 |
| UDP 8999 responder: a datagram from the PC | none arrived (0 of 8), no errors | 8 of 8, the readiness JSON reply reached the PC |
| Incoming TCP on 6 ports (bind 0.0.0.0, head unit = pc-headunit `--transport tcp6`) | bind succeeds, the PC "connected" (that is the emulator NAT), but not a single accept reached the app: silence without errors | 6/6 in ~3 s from 10.0.2.2, handshake, video ~30 fps |
| tcp6 on 127.0.0.1 via `adb forward` | 6/6, video 30 fps | — |
| AA server 127.0.0.1:5277 | works (checked 2026-10-12, `aa_probe`) | — |

## Conclusions for E2 and E6

1. Loopback needs no permission: USB mode (AA on 5277) and the debug stand via `adb forward` work on 37 without it.
2. The wireless branches do not work at all without the permission: the beacon and the 8999 reply fail with EPERM, incoming TCP from the head unit silently never arrives. An incoming refusal is invisible to the app, so diagnostics must log the permission state (already in `WL link begin`) and show a hint if there has been no accept for N s with `ACCESS_LOCAL_NETWORK=denied`.
3. The permission is requested by the single "Nearby devices" group dialog together with `NEARBY_WIFI_DEVICES` and BT: one step in the E4 onboarding.
4. On Android 16 and lower (most testers' phones, the owner's Redmi) the permission has no effect: only Android 17 behaviour was checked.

## Not checked

Real Wi-Fi (hotspot, P2P interface), a real Android 17 device, behaviour when the permission is revoked mid-session.
