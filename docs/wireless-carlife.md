# Wireless CarLife on the Honda Vezel 2024: tested, does not work

Result: this head unit has no wireless CarLife. Only USB (AOA) remains.

Stock head unit: Honda Vezel 2024, China, CarLife 2.0, HU app 1.1.0.

## How the official MD does wireless

Source: decompiled Baidu CarLife MD 8.6.7, classes `com.baidu.carlife.core.connect.auto.*`.

- The phone runs an RFCOMM server; the SDP record name is `carlife`. It listens on two UUIDs:
  - SPP `00001101-0000-1000-8000-00805F9B34FB`;
  - CarLife `a45bc7e5-bb50-4949-9de1-f78299cf6d78`.

  The head unit connects to it (`BluetoothClient`).
- A BT channel frame is laid out like the USB cmd channel. 8-byte header: `len u16 BE`, `reserved u16`, `serviceType u32 BE`. Then `len` bytes of protobuf (`BluetoothConnect.readData`).
- After accept the phone writes first: `WIRLESS_INFO_REQUEST` 0x00100001. Then this exchange follows:

  | Message | Code |
  |---|---|
  | `INFO_RESPONSE` | 0x00108002 |
  | `TARGETINFO_REQUEST` | 0x00100004 |
  | `TARGETINFO_RESPONSE` | 0x00108005 |
  | `REQUEST_IP` | 0x00108006 |
  | `RESPONSE_IP` | 0x00100007 |
  | `MD_STATUS` | 0x00100008 |
  | `HU_STATUS` | 0x00108009 |

  Protobuf fields:
  - InfoResponse: `wirlessType=1`, `wifiFrequency=2`. Types 2, 3, 4 mean a wireless connection.
  - TargetInfo: `wifiDeviceName=1`, `targetInfo=2`, `scanRecord=3`, `p2pNetInfo=4`.

  After the exchange come Wi-Fi Direct and the TCP channels, see [carlife-protocol.md](carlife-protocol.md).
- UDP 7999 "CarlifeHost": sent by the phone when it runs a hotspot itself (`ConnectManager.sendHotspotUdp`). The head unit listens for it.

## What we tried, 2026-10-10

We made a diagnostic Headswap build with a passive probe. It answered nothing to the head unit and only listened:
- 4 RFCOMM servers: SPP and CarLife, each in a secure and an insecure variant;
- SDP of paired devices;
- BT events;
- Wi-Fi Direct (peers and services);
- Wi-Fi scan;
- UDP 7999.

The probe branch was deleted after the experiment. The code can be rebuilt from this description.

Runs:
1. With the USB cable, the phone paired long ago. From the head unit only HFP, A2DP and PBAP.
2. Without the cable. The pairing was removed and recreated with the probe running; we listened for 7 minutes.
   - Not a single incoming RFCOMM.
   - The only RFCOMM from the head unit in the BT stack logs is `UUID=0x111f`, HFP.
   - From the head unit: no P2P peer, no access point, no datagrams on UDP 7999.
3. The official Baidu CarLife on the phone connected to the head unit only over USB. No wireless attempts in logcat. Baidu's own logging is off.

The head unit's SDP records ("Honda HFT"): SPP, OPP, A2DP-sink, AVRCP, PANU, HFP, MAP-MNS. No CarLife UUID and no AA-wireless `4de17a00-…` among them.

Run logs: `logs/car-wprobe/`.

## What the head unit itself shows

- In CarLife on the head unit: "Help" (top right), then Android or iPhone. In both sections the first item is the connection type, and it lists only USB. There is no Wi-Fi option.
- The Wi-Fi Hotspot item in the head-unit settings cannot be turned on without signing in to Honda Connect. Honda Connect does not work in a number of countries. So the BT + Wi-Fi scheme, as in stock wireless Android Auto, will not work on this head unit either.

## Branch A in the code (2026-10-16)

Built from an analysis of LifeAuto Lite 0.1.6, which connects to a Mazda over the air. Code: `link/bt/CarlifeBtProbe.kt` and `link/bt/P2pJoin.kt`.

1. While waiting for the car over Wi-Fi, we listen on RFCOMM `carlife` (SPP and CarLife UUIDs). The head unit connects by itself.
2. `WIRELESS_INFO_REQUEST`, then `TARGET_INFO_REQUEST`.
3. On `TARGET_INFO` the phone joins the head unit's P2P group as a client: first with the ssid and password from `p2pNetInfo` (`WifiP2pConfig.Builder`, with the frequency if present), otherwise it looks for a peer with the name from field 1 and connects with PBC, `groupOwnerIntent=0`. Timeout 30 s.
4. When `p2p*` has an IPv4 address and the head unit has sent `IP_REQUEST`, `MD_WIFI_IP` 0x00100007 goes out.
5. The head unit connects 6 TCP channels (plus 9440) to `Tcp6Listener`. The P2P group subnet is allowed on a par with the beacon subnets.
6. The Bluetooth connection is kept until the wait or the session ends.
7. If the head unit removes the P2P group (Mazda: ~40 s after going to its own menu, log 2026-10-17), the join is reset completely. When the head unit reconnects Bluetooth and sends a new `TARGET_INFO`, we join again. Previously it was dropped as "already joining", and the link did not come back until "Stop" and a new start.

Not confirmed: the body of `MD_WIFI_IP`. Currently it is a string with the IP in protobuf field 1 (LifeAuto builds the body in native code; we have not read that class in Baidu). If the head unit does not connect TCP after it, look in the WL log for `bt rx` lines after `tx WIFI_IP`: for unknown messages a `shape` is logged (field numbers, numbers and lengths without content).

Permissions: `NEARBY_WIFI_DEVICES` (Android 13+) or `ACCESS_FINE_LOCATION` (below), requested together with the others by the "Wait for the car over Wi-Fi" button.
