# link/ — transport to the head unit

App map — `docs/ARCHITECTURE.md`, decisions — `docs/adr/` (wireless — ADR 0014).

- `StreamTransport` — USB AOA and debug TCP: one stream with an outer header, writes of ≤ 16 KiB bodies (`Wire.CHUNK`).
  Mobis CCNC writes the body in one write (ADR 0009). EIO in the log is the IOException text from here.
- `MultiSocketTransport` — wireless: the phone listens on 6 ports, the head unit is the client, one socket per channel.
- Three ways into a shared network with the head unit: `bt/` (RFCOMM `carlife` + joining the head unit's P2P group),
  `wifi/HotspotBeacon` (phone hotspot, UDP 7999), `car/CarNetwork` ("car Wi-Fi"). The bridge never starts the hotspot itself.
- The cable beats wireless (`BridgeService`). Mode selection is pure logic in `car/CarLogic`, covered by tests.
- `UsbReopenPolicy` — reopening the accessory after a USB session drop with the cable still in (ADR 0121).
- Never write passwords, SSIDs or keys to `WLog`.
