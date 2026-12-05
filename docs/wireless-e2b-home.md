# E2B: branch B (phone hotspot + beacon), home checks

## Code

- `link/wifi/HotspotBeacon.kt`: a "CarlifeHost" beacon on UDP 7999 every 2 s to the broadcast address of every IPv4 interface (excluding rmnet/ccmni/lo/p2p/tunnels), every 12 s unicast to every address of the hotspot subnet (not wlan0), a UDP 8999 responder (readiness JSON in reply to a datagram containing `carlifehost`). Stops at 6/6.
- `Tcp6Listener(peerOk)`: 6 ports on 0.0.0.0; only addresses from the subnets the beacon goes to are accepted (otherwise `why=subnet` in WL).
- Entry: debug `--ez debug_wifi_b true` (BridgeService), waits for the head unit for 10 minutes. A person turns the hotspot on.
- `pc-headunit`: `--transport tcp6 --discover --probe-8999` catches the beacon on 7999, takes the sender address, connects 6 sockets.

## A17 emulator (2026-10-14)

Emulator NAT: the beacon reached the PC by the unicast sweep to 10.0.2.2, the 8999 probe got a reply, 6/6 in 75 ms from 10.0.2.2, video 30 fps.

## Live hotspot, Redmi (2026-10-14, Android 16, HyperOS 3, build 1.1.12-wl3)

Redmi hotspot, a PC (Windows, Wi-Fi) as a client, `carlife_hu.py --transport tcp6 --discover --probe-8999 --touch-test`.

- The hotspot interface on Xiaomi: `wlan2`, a /24 subnet (10.83.148.0/24), phone .164, PC .100. The beacon went out as broadcast and as a sweep, `failed=0`.
- The PC caught the first beacon 1 s after the script started; the 8999 probe got a reply.
- 6/6 sockets from the PC address (beacon subnet), 2.0 handshake with authentication, AA R1080 video over Wi-Fi: ~22 fps for the first 10 s, then 30 fps; music (MEDIA) and track metadata arrived; touch arrived.
- `ACCESS_LOCAL_NETWORK` has no effect on Android 16 (`n/a(api 36)`).
- Windows firewall: incoming UDP 7999 for python passed with no extra steps (depends on the network profile).

## Not tested

A real head unit (firmware behaviour, watchdog, reconnect), a long session and heat, Wi-Fi drop while driving, 2.4 vs 5 GHz, HyperOS hotspot auto-off.
