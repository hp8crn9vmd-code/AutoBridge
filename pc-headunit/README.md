# pc-headunit

A minimal Android Auto head-unit emulator for the PC. Used for debugging: it connects to the AA "head unit server" on the phone (TCP 5277), goes through Version -> TLS -> Auth -> Service Discovery, receives H.264 video into `out/video.h264` and writes the whole exchange to the console and `out/session.log`. It works without a head-unit phone and without CarLife, so it is handy for checking the AA side separately from the Headswap app. (The app's AA stack was removed in ADR 0107; `hu.py` is kept for research.)

The protocol is described in [../docs/aa-headunit.md](../docs/aa-headunit.md).

## Dependencies

- Python 3.10+
- `pip install -r requirements.txt` (the `protobuf` 5.x package; the generated `proto/*_pb2.py` need runtime >= 5.27.2)
- for tests: `pytest`; the test that checks the stream with `ffprobe` is skipped if `ffmpeg`/`ffprobe` is not in PATH
- to regenerate `proto/*_pb2.py` (not needed to run): `pip install grpcio-tools==1.67.1`, then `python proto/gen.py`

## Certificate

The emulator, like a real head unit, must present the phone a client certificate signed by Google Automotive Link. Certificates are not in the repository (`certs/` is in `.gitignore`). Put the PEM files into one of the folders:

```
pc-headunit/certs/jvc/cert.pem   # JVC Kenwood, from aasdk: src/Messenger/Cryptor.cpp, cert/headunit.crt and headunit.key
pc-headunit/certs/jvc/key.pem
pc-headunit/certs/hur/cert.pem   # from headunit-revived: app/src/main/res/raw/cert and privkey
pc-headunit/certs/hur/key.pem
```

Sources: [opencardev/aasdk](https://github.com/opencardev/aasdk) (continuation of [f1xpl/aasdk](https://github.com/f1xpl/aasdk)), [andreknieriem/headunit-revived](https://github.com/andreknieriem/headunit-revived). The set is chosen with `--cert jvc|hur` (default `jvc`). Tests need both sets.

## Running

```
adb forward tcp:5277 tcp:5277
python hu.py --duration 30 --cert jvc
```

Before that, on the phone: Android Auto -> Settings -> tap "Version" 10 times -> the "three dots" menu -> "Start head unit server". The server accepts one connection per start and hangs after an abrupt drop, so stop the script with Ctrl+C or `--duration`: it closes the session properly.

Useful flags: `--check` (local certificate and TLS check without connecting), `--touch-test` (a tap in the centre 10 s after the first frame), `--resolution`, `--fps`, `--moto`, `--full-audio`, `--minimal`. Full list: `python hu.py --help`.

## CarLife head-unit emulator (`carlife_hu.py`)

Standard library only. By default (`--transport stream`) it is a TCP server: the Headswap bridge on the phone connects to it with one connection via `adb reverse tcp:7240 tcp:7240`, and the whole exchange goes with the outer channel header. The log and video go to `out/carlife_hu.log` and `out/carlife_video.h264`.

```
adb reverse tcp:7240 tcp:7240
python carlife_hu.py --duration 120
```

## The stand in one command (`stand.ps1`)

The phone on USB with adb, the head-unit window on the PC:

```
.\stand.ps1 -Build              # build and install smoke, desktop mode, activation, window
.\stand.ps1                     # without rebuilding
.\stand.ps1 -Mode aa -Size 1920x720 -HuArgs '--touch-test'
```

For the build the script removes `TEMPLATE_RENDERER` from the debug manifest (otherwise smoke cannot sit next to release, ADR 0022), writes `bridgeMode` to `aa.xml`, activates the bridge from the PC (`ManualAccessLauncher`), runs `adb reverse`, starts `carlife_hu.py --view` and the bridge service. Emulator and phone logs go to `out/stand-<time>/`.

## Live window

`--view` opens a window with the bridge video in real time; mouse clicks go to the bridge as head-unit touches. Needs tkinter (ships with Python for Windows) and `ffmpeg` in PATH. The emulator listens on a port, so it starts first, then the bridge:

```
adb reverse tcp:7240 tcp:7240
python carlife_hu.py --view --size 1920x720
# in another terminal, while the window waits for the bridge:
adb shell am start-foreground-service -n com.autobridge.app.smoke/com.autobridge.app.BridgeService --ei debug_tcp 7240
```

The smoke package (`applicationId` with the `.smoke` suffix) is built by the `assembleSmoke` task; it has `debug_tcp` enabled. The service class name is full: it lives in the `com.autobridge.app` `namespace`, while `am` would expand the short `.BridgeService` into the `...smoke` package. The debug build's package is `com.autobridge.app`, and `--ei debug_tcp 7240` is the same.

- `--size WxH` (default `1920x720`): the head-unit screen the emulator asks for in `VIDEO_ENCODER_INIT`. The bridge answers with its size in `INIT_DONE`; the log has both numbers (`video size from INIT_DONE: 1920x720 (same as asked)`), and the window adapts to the bridge's answer.
- `--view-scale K`: window scale. By default fitted to the PC screen (no more than 1.0); click coordinates are converted back to video pixels.
- `--duration` with `--view` is unlimited by default; closing the window and Ctrl+C end the session the same way as the timeout (summary in the log).
- Left button: press = DOWN, drag = MOVE (at most 60 times a second), release = UP. Right button, Esc, Backspace: the BACK hard key (`TOUCH_CAR_HARD_KEY_CODE`, code 0x0E); middle button and Home: HOME (0x01; the bridge translates it to Android HOME only in Headswap Desktop mode).
- Works with `--transport tcp6` too.

Pipeline: video is written to `out/carlife_video.h264` and in parallel goes to `ffmpeg` (`-f h264 -i pipe:0 -f rawvideo -pix_fmt rgb24`); frames are shown through tkinter without Pillow. The emulator's network loop is not blocked by the window: ffmpeg is fed from a separate thread, and only the latest frame goes to the window. Picture latency is about 70 ms. Pipeline check without a phone: `python carlife_view.py file.h264 1920x720 0.75`.

## 6-socket mode (wireless format)

In the wireless CarLife format each channel has its own TCP socket and there is no outer header. The phone listens on six ports and the emulator connects to them as a client (CMD 7240, VIDEO 8240, MEDIA 9240, TTS 9241, VR 9242, TOUCH 9340). The ports are reached on the phone via `adb forward`, so the default host is 127.0.0.1:

```
adb forward tcp:7240 tcp:7240
adb forward tcp:8240 tcp:8240
adb forward tcp:9240 tcp:9240
adb forward tcp:9241 tcp:9241
adb forward tcp:9242 tcp:9242
adb forward tcp:9340 tcp:9340
adb shell am start-foreground-service -n com.autobridge.app/.BridgeService --ez debug_tcp6 true
python carlife_hu.py --transport tcp6 --touch-test
```

The bridge on the phone starts first (it opens the ports), then the emulator. The session logic is the same: HU_PROTOCOL_VERSION, the init burst after MD_INFO, authentication, a heartbeat once a second, a tap 15 s after the first frame, a summary at the end. For the Data channel (port 9440, the phone accepts and ignores it) there is `--extra-data-socket`.

Checking how the bridge reacts to losing a channel: the emulator closes one socket and waits to see whether the bridge closes the rest.

```
python carlife_hu.py --transport tcp6 --kill-chan VIDEO --kill-after 10
```

`--kill-chan` takes CMD, VIDEO, MEDIA, TTS, VR, TOUCH; `--kill-after` counts from the first video frame. The summary has the line `kill: VIDEO at 12.3 s, bridge closed others after 0.4 s` or `bridge did NOT close others within 10 s` (the latter means the bridge stayed hanging with part of the channels).

## Pause cycles

The "head unit pauses the video and starts it again" scenario (on START the bridge resets the decoder and waits for a new IDR). Works in both modes:

```
python carlife_hu.py --pause-cycles 20 --pause-every 10 --pause-for 3 --duration 300
```

`--pause-cycles N` (default 0 = off), `--pause-every S` (default 10: seconds from the first video frame to the first PAUSE, then from each START to the next PAUSE), `--pause-for S` (default 3: between PAUSE and START). `--duration` must cover N * (every + for), otherwise the session ends earlier. The emulator sends `VIDEO_ENCODER_PAUSE` (0x0001800A, empty body, like START), waits, sends `VIDEO_ENCODER_START` and measures from START: the time to the first video frame and to the first key frame (the Annex-B buffer has a NAL of type 5). Frames during the pause are counted separately: the bridge must not send them on PAUSE; the first such frame is logged with its delay from PAUSE (a few ms = a frame "in flight", tens or hundreds = the bridge did not stop). The summary:

```
pause #1: paused_frames=0, start->first_frame=120 ms, start->idr=480 ms
pause cycles: 20, worst start->idr 910 ms, frames during pause total 0
```

`none` instead of a time means no frame or IDR arrived after START before the next PAUSE or the end of the session; the summary line marks this as `(no IDR in K cycles)`. If the session ended mid-pause, that cycle does not count, and the log has the line `session ended during pause`.

## Branch B: phone hotspot

The phone runs a hotspot and the PC joins it as a head-unit client. The phone address is not needed by hand: the emulator listens for the UDP beacon (`CarlifeHost` every 2 s), takes the sender address of the first datagram as the host and then works as in 6-socket mode.

1. Turn on the hotspot on the phone, connect the PC to it.
2. On the phone start branch B:
   ```
   adb shell am start-foreground-service -n com.autobridge.app/.BridgeService --ez debug_wifi_b true
   ```
3. On the PC:
   ```
   python carlife_hu.py --transport tcp6 --discover --probe-8999 --touch-test
   ```

On Windows allow python incoming UDP 7999 in the firewall (private network), otherwise the beacon will not get through. If the PC has several network cards, name the hotspot one: `--bind-ip <PC ip in the hotspot network>`.

Flags: `--discover` (only with `--transport tcp6`), `--beacon-port` (default 7999), `--bind-ip` (default 0.0.0.0), `--discover-timeout` (default 60 s; without a beacon the session ends with `no beacon within 60 s`), `--probe-8999` (after the beacon, one UDP datagram to the phone's port 8999; the reply is awaited up to 2 s and is optional). The summary prints `discovered_host`, the number of beacons and the probe result.

## Tests

```
python -m pytest tests -q
```

The tests are self-contained: the "phone" is written right in the test and talks to the session through `socket.socketpair()`. Neither port 5277 nor a phone is needed.

## Fault injection (faultproxy.py)

A proxy between the phone and the head-unit simulator that breaks the link on purpose (ADR 0092):

    python carlife_hu.py --port 7240
    python faultproxy.py --listen 7241 --target 127.0.0.1:7240 --chop up=3 --stall down@10+3 --cut-after 30 --sessions 100
    adb reverse tcp:7241 tcp:7241        # the phone's debug transport connects to 7241

Directions: `up` = bridge -> head unit, `down` = head unit -> bridge. Faults: `--chop`, `--stall DIR@AT+FOR`,
`--kbps`, `--corrupt DIR@OFFSET`, `--cut-after S`, `--cut-bytes DIR=N`, `--sessions N`. CI runs the same
faults against the simulator in `tests/test_faultproxy.py`.
