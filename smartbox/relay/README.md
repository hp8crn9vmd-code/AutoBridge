# smartBox (AK3918) relay

Our own pipe for the firmware of the cheap smartBox (Anyka AK3918AN, Linux 4.4), a replacement for the rare UG007.
It repeats in C the `runDirectLoop` mode from [`RelayService.java`](../../android/dongle/src/main/java/com/autobridge/app/dongle/RelayService.java).

The box sits as an AOA accessory in front of the head unit and as a Wi-Fi client of the phone's hotspot. The relay moves bytes
`/dev/usb_accessory ↔ phone:7250`:

- **head unit → phone:** raw bytes, as they came.
- **phone → head unit:** in frames `[chan u32][len u32] + body`; the header in a separate `write`, the body in chunks
  ≤ 16384, because some head units are sensitive to USB transfer boundaries, and TCP erases them (ADR 0009).

The receiver on the phone is ready and does not change: Headswap listens on `:7250` in "Wait for the dongle" mode
(`BridgeService`, `DongleListener`, `TransportCaps.USB_TCP`).

Bringing up the USB gadget and the Wi-Fi client is the box firmware's job (`start_accessory.sh`, `wpa_ctrl`).
The relay is only a pipe: one fd on `/dev/usb_accessory` (the driver allows one open, `open_excl`).

## Build

```sh
make arm      # relay-arm: static, ARM EABI5 soft-float, for the box
make native   # relay:     local build for testing (needs the host gcc)
```

The ARM binary: `ELF 32-bit LSB, ARM, EABI5, statically linked, soft-float ABI`.

## Running

```sh
relay [phone_host] [accessory_path]
```

By default `phone_host` = the gateway from `/proc/net/route` (the phone's hotspot), `accessory_path` = `/dev/usb_accessory`.

## Test without hardware

`test_relay.py` replaces `/dev/usb_accessory` with a raw pty and the phone with a local TCP server,
and checks both sides of the pipe byte by byte (down: reframing a frame > 16 KB, up: raw bytes).

```sh
# the ARM binary under qemu (as on the box):
Q=$(find ~/qemu-local -name qemu-arm-static)      # qemu-user-static
RELAY_QEMU="$Q" python3 test_relay.py ./relay-arm

# or the local build:
python3 test_relay.py ./relay
```

Checked on 25.11.2026 under qemu-arm 8.2: both sides passed (a 17169 B frame and 5000 B of raw bytes, byte by byte).
A pty does not preserve USB transfer boundaries: that can only be checked on a live box.

## Not done (waits for hardware/a dump)

- There is no "phone before the gadget is enabled" sequence (on the UG007 that is sysfs `android_usb/enable`): on the AK3918
  the firmware brings up the gadget, and the path is unknown until a full SPI dump. Check the head unit's response threshold on the box.
