# The box's BT handshake (AA wireless): decoding a live capture

For the box to enter AA mode (bring up the USB accessory and the TCP server :6733), the phone must play
wireless Android Auto over Bluetooth. Captured on 27.11 from a live box (a Xiaomi phone);
the `sdDongle_4.log` log writes raw RFCOMM bytes of both sides.

## Transport
- **Bluetooth RFCOMM**, the box is the server. The standard AA-wireless UUID: `4de17a00-52cb-11e6-bdf4-0800200c9a66`
  (not visible in btsnoop — SDP happens before the snoop; but Google AA connects, so the box announces it).
- The phone is the RFCOMM **client** (`createRfcommSocketToServiceRecord`).

## Framing
`[uint16 len BE][uint16 type BE][protobuf payload]`, where len = payload length.

## Types (this box's numbers, not Google's) and fields
| type | sender | meaning | payload (protobuf) |
|------|----------|-------|--------------------|
| 4 | box→phone | VersionRequest | `18 00 20 <freq varint>` (f3=0, f4=5180 for ch36) |
| 5 | phone→box | StartRequest | `08 00 10 00 1A 08 <id 8 bytes> 20 00` (f3=id string) |
| 1 | box→phone | StartResponse | `0A <len><ip> 10 <port varint> 18 01` → ip `192.168.1.101`, port `6733`=0x34cd varint `cd 34` |
| 2 | phone→box | InfoRequest | empty (len 0) |
| 3 | box→phone | InfoResponse | `0A<ssid> 12<psk> 1A<bssid> 20 <sec>` → ssid `WirelessDongle-54E2`, psk `12345678`, bssid `cc:c4:b2:a9:80:54`, sec 8 |
| 7 | phone→box | status | `18 00` |
| 6 | phone→box | status/connect | `08 00` |

## Order (from the capture)
1. BT connect (box: `btCarlinkConnectNotify auto start`, `start_auto_wrapper`, `dongle_start`).
2. box→phone **VersionRequest** (type4).
3. phone→box **StartRequest** (type5), id e.g. ASCII `852f8b92` (looks like a random token the phone generates).
4. box→phone **StartResponse** (type1): ip+port 6733.
5. phone→box **InfoRequest** (type2, empty).
6. box→phone **InfoResponse** (type3): ssid/psk/bssid/sec.
7. phone→box **status** (type7 `1800`, type6 `0800`).
8. The phone joins the box's Wi-Fi (WirelessDongle-54E2/12345678, ch36 5 GHz), TCP to 192.168.1.101:6733.
9. Box: `send_command AT#P0`, `receive usb connect msg`: the USB accessory is up, the AA session runs over :6733.
   There our transparent pumps pass bytes as is → Headswap speaks CarLife.

## For the box mode in Headswap
- ssid/psk/ip/port are static on this box: they can be read from InfoResponse/StartResponse or known in advance.
- The handshake IS NEEDED (without it the box will not open :6733): play type5, type2, the statuses, reacting to the box.
- Data after connecting: the same `StreamTransport(USB_TCP)` as for the dongle (the box is transparent with our patch).

## Open questions
- Does the box need an explicit VersionResponse to its type4 (the capture shows no separate type from the phone — perhaps
  type7/6 cover it; the box has a 20 s watchdog `mWlAutoWatchTimer`). Check on a real connection.
- The id in StartRequest (`852f8b92`): any value or tied to the phone's MAC. Start with a random 8-character one.
