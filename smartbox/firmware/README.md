# smartBox (AK3918) firmware: a transparent libSdAuto

Our own firmware for a cheap box (a UG007 replacement). In AA mode the box breaks CarLife: both data
pumps in `libSdAuto.so` reframe the stream by the 4-byte AA header. The patch makes them transparent:
the box becomes a `/dev/usb_accessory ↔ TCP` pipe, and Headswap encodes CarLife.

There are no box sources → we patch the stock `.so` in binary (11 words in `.text`, both pump functions):
- `dongle_usb_data_proc @0x6fb0`: USB (head unit) → phone
- the pump `@0x5c7c` (from `dongle_wifi_data_proc`): phone → USB (head unit)

Each one: `readn(4-byte header) + length parse + readn(body) + writen(header+body)`
→ `read(up to 32 KB) + writen(exactly that much)`. The handshake, gadget bring-up and Wi-Fi are left alone.

## Building the package

```sh
# the stock .so files are in a local firmware folder, x/ (build ak_202610081659)
python3 patch_libsdauto.py x/libSdAuto.so out/libSdAuto.so
# + 4 stock files into the same folder, then GNU tar (files at the root, like the stock .swu):
tar --format=gnu --owner=0 --group=0 --mode=0777 -cf hs-transparent.swu \
    libSdAuto.so libSdCommon.so libSdSampleRate.so libSdUtils.so sdDongle
```

`patch_libsdauto.py` checks the original bytes of every word → it stops on a different libSdAuto build.

## Flashing the box

The PC on the box's Wi-Fi (`WirelessDongle-54E2`), panel at `192.168.1.101`. The panel's local upload is
commented out → the script `smartbox/relay/flash.sh` (the panel protocol):
`downfile.cgi` (10 KB chunks, the last `<name>:<md5>.2`) → `submition.cgi?filename=<name>`
(unpacks `tar -xvf /tmp/<name> -C /usr/data/lib/`) → `reboot.cgi`.

```sh
bash flash.sh /path/hs-transparent.swu hs-transparent.swu <md5>
```

## Rollback

`/usr/data/lib` is an override layer over the read-only rootfs; the panel (lighttpd) does not
depend on it. Broke AA → flash the stock `ak_202610081659.swu` with the same `flash.sh`, or `factoryreset.cgi`
wipes `/usr/data`. **No clip/SPI dump is needed while the panel is alive.**

## Not tested (needs a car)

- Data transparency: there is no head unit on the desk; only a clean box start can be seen.
- Topology: the box is a Wi-Fi AP (the phone connects to the box :6733), while the Headswap receiver
  (`DongleListener`) listens on :7250 and expects the dongle to come to it. Who connects to whom and
  whether the AA handshake gets in the way of the CarLife head unit is to be decided on the Vezel. The pump patch is the necessary base, but not
  an end-to-end guarantee.
