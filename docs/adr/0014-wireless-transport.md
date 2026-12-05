# 0014. Wireless CarLife: CarTransport, Wi-Fi Direct and the car network beacon

- Status: accepted
- Date: 2026-10-15 (2.0.0), refinements through 2026-10-30
- Sources: PR #24, #30, #32, #38, #48, #59, #68, #72, #117, `docs/wireless-carlife.md`, `link/CarTransport.kt:7-26`, `link/bt/P2pJoin.kt`, `link/wifi/HotspotBeacon.kt`, `link/wifi/HotspotDetect.kt`

## Context

Wireless CarLife works differently on different cars. Mazda G6S: Bluetooth RFCOMM plus Wi-Fi Direct. VW BT 1420: the
car's own network; the phone joins it and sends a UDP beacon (port 7999). Honda Vezel 2024 has no wireless
(`docs/wireless-carlife.md`). The protocol (`CarLifeSession`) must not know how channels lie on the wire.

## Decision

- `CarTransport` with `TransportCaps`: `usb-aoa`, `tcp-debug` (one stream with an outer header), `tcp6` (6 Baidu sockets
  without an outer header). The analysis of variants A and B comes from LifeAuto Lite 0.1.6 (PR #30).
- Branch A (Mazda): the phone is the RFCOMM server `carlife` and joins the head unit's P2P group as a client
  (`P2pJoin.kt`); `MD_WIFI_IP` answers `IP_REQUEST` (`BtFrames.kt:16-17`). When the group falls apart and BT is alive,
  it rejoins (PR #48, #68, shared logic).
- VW BT 1420: the car network and the UDP beacon (`HotspotBeacon.kt`).
- The bridge does not bring up a hotspot; `HotspotDetect` (PR #117) only hints whether it is on.
- `targetSdk = 37` and `ACCESS_LOCAL_NETWORK` (`build.gradle.kts:20`, `AndroidManifest.xml:26`): without the permission
  incoming TCP from the LAN is silently cut; loopback (AA 5277) needs no permission.

## Alternatives

- LocalOnlyHotspot to heal a silent 5277: on 24.10 the owner decided to fix the USB side (0002).
- PR #38 (targetSdk 37) moved into #59.
- A 15 s pause before the "car Wi-Fi" request on every start — removed if the car was connected less than a minute ago
  (PR #72, #79: the cable → wireless switch took ~35 s). Mazda works through Wi-Fi Direct and has no car network, so the
  request is skipped for it entirely.

## Consequences

- The transport is a separate interface: new `TransportCaps` are added without extending `CarLifeSession`.
- Every `targetSdk` change requires checking local network permissions, otherwise wireless silently stops working.
- Wireless drops are analysed with the log diagnostics (0016): some are caused by a VPN and the phone's hotspot Wi-Fi
  (h328, h307).
