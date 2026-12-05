# Android Auto: the head-unit (HU) side for carlife-aa

> **Historical.** The app's Android Auto stack was removed in ADR 0107. This document is kept as research.

Compiled from open sources (headunit-revived, aasdk), the Android for Cars documentation and observations on a real phone. The first part (sections 1-9) was written before the implementation, so many statements are marked **[G]**; sections 10-11 describe what was done in `android/`.

Notation. **[C]** = confirmed (read in code/docs, with a path:line or URL). **[G]** = a guess/inference not stated directly in code or docs.

Path abbreviations:
- `HUR` = [andreknieriem/headunit-revived](https://github.com/andreknieriem/headunit-revived), `app/src/main/java/com/andrerinas/openheadunit`
- `HUR-PROTO` = the same, `app/src/main/proto`
- `AASDK` = [opencardev/aasdk](https://github.com/opencardev/aasdk) (continuation of [f1xpl/aasdk](https://github.com/f1xpl/aasdk))

An important caveat about versions. Headunit-revived (README, `HUR/connection/self/SelfLauncherManager.kt:122`) splits the world into AA < 17.4 and AA >= 17.4. The app was tested on AA 17.x, i.e. on the "17.4 and later" branch; the "before 17.4" branch is called LEGACY in the headunit-revived code and goes through an intent to Gearhead rather than through the 5277 server. But "Start head unit server" exists in AA and works regardless of the version (DHU docs, see 1.3), so for our case the main path is 5277. **[G]** (that on old versions, e.g. 15.2, the 5277 server exists and behaves the same: there is no direct confirmation; confirmed only for "16.4+" and "17.xx", see 9).

---

## 1. How headunit-revived does self mode

### 1.1 Two branches

Branch choice: `HUR/connection/self/SelfLauncherManager.kt:122-137`. By AA version (`getPackageInfo("com.google.android.projection.gearhead").versionName`, parsed as major.minor, `SelfLauncherManager.kt:58-71`) **[C]**:

| AA | Branch | Who connects to whom |
|---|---|---|
| >= 17.4 | `SelfLauncherV17_4`: the HU app itself opens TCP to `127.0.0.1:5277` (`HUR/connection/self/launchers/SelfLauncherV17_4.kt:21`) | HU = TCP client, AA "head unit server" = TCP server **[C]** |
| < 17.4  | `SelfLauncherLegacy` + 2 fallbacks: the app starts a TCP server on port 5288 and sends AA an intent so that Gearhead itself connects to 127.0.0.1:5288 (`SelfLauncherManager.kt:129-137`) | HU = TCP server, AA = client **[C]** |

Confirmation that 5277 is available on old versions too (Android 10 + AA "17.xx" in a discussion where the authors recommend the server as a workaround for the intent block in AA 16.4+): https://github.com/andreknieriem/open-headunit/discussions/533 **[C]** (also there: "Both methods were confirmed working").

### 1.2 The 5277 branch (recommended for carlife-aa)

- The user, manually: AA -> Settings -> tap "Version" 10 times -> the "three dots" menu -> "Start head unit server". A persistent notification appears (AA foreground service). Sources: the headunit-revived README (section "3. Headunit Server"), the wiki https://github.com/andreknieriem/open-headunit/wiki/Troubleshooting, the DHU docs https://developer.android.com/training/cars/testing/dhu **[C]**.
- Default port 5277, confirmed by the DHU docs (`adb forward tcp:5277 tcp:5277`) and the code `HUR/automation/AutomationCommandPolicy.kt:53-54` (`HEADUNIT_SERVER_PORT = 5277`) **[C]**.
- No Gearhead intent/component is needed to start projection: the app does `Socket.connect(127.0.0.1:5277, timeout 5000)` (`HUR/connection/projection/SocketProjectionConnection.kt:174-177`); loopback is not bound to a network (`LoopbackBindPolicy.kt:19-33`, `SocketProjectionConnection.kt:75`) **[C]**. Only `INTERNET` is needed (`AndroidManifest.xml:66`).
- The AA server does not speak AAP itself: "it is a proxy, not an AAP server: it accepts a socket, hands it to its car service over binder and waits without a timeout. The accept loop is sequential: while one connection hangs, all the following ones sit in the backlog, unserved and unclosed" (`HUR/connection/UnresponsivePeerPolicy.kt:6-11`) **[C]**. Consequences: (a) one connection per server lifetime, you cannot "try and close"; (b) if the previous session dropped without a clean close, the server goes deaf (`HUR/connection/TeardownGuard.kt:6`, `HUR/connection/wifi/LinkLossTeardownPolicy.kt:20`), and the only cure is a manual Stop/Start of the server, sometimes Force stop of AA (`HUR/aap/AapTransport.kt:1041-1050`) **[C]**.
- The server is bound to loopback (README: "or on the same device (Self-Mode)"); it is also reachable on the phone's Wi-Fi IP for external head units (README, wiki). **[C]**
- headunit-revived cannot start the server programmatically from a third-party app: on the 5277 branch the app just shows a toast "start Headunit Server in Developer Settings" and opens `com.google.android.projection.gearhead.companion.settings.DefaultSettingsActivity` (`SelfLauncherV17_4.kt:17-25`, `SelfLauncherManager.kt:73-94`) **[C]**. Auto-start via an accessibility service existed in our app and was removed (see 10); the user turns the server on.

### 1.3 The LEGACY branch (AA < 17.4, we do not use it)

Steps (`HUR/connection/self/launchers/SelfLauncherLegacy.kt:52-75`) **[C]**:
1. Start `WirelessServer`: a `ServerSocket` on `0.0.0.0:5288`, reuseAddress, 3 bind attempts 700 ms apart (`HUR/connection/wifi/server/WirelessServer.kt:100-114`). NSD registration of `_aawireless._tcp` is not needed in self mode (`SelfLauncherLegacy.kt:52-63`).
2. Wait for an active network (up to 1 s) (`SelfLauncherLegacy.kt:60-64`). On a head unit without a network a dummy VPN interface is created (`HUR/../github/.../DummyVpnService.kt:12-47`: address 10.0.0.2/24, route 0.0.0.0/0) so that `ConnectivityManager.activeNetwork != null` **[C]**. On an ordinary phone with Wi-Fi/mobile data this is most likely not needed **[G]**.
3. Start the Gearhead activity with an explicit intent (`SelfLauncherLegacy.kt:29-43`):
   - component: package `com.google.android.projection.gearhead`, class `com.google.android.apps.auto.wireless.setup.service.impl.WirelessStartupActivity`, flag `FLAG_ACTIVITY_NEW_TASK`;
   - extras: `PARAM_HOST_ADDRESS="127.0.0.1"` (String), `PARAM_SERVICE_PORT=5288` (int), `PARAM_SERVICE_WIFI_NETWORK` = `android.net.Network` (the active network, or a fake from a `Parcel` with netId 0, `SelfLauncherServices.kt:19-32`), `wifi_info` = a reflective `WifiInfo` with SSID `"Headunit-Fake-Wifi"` (`SelfLauncherServices.kt:35-48`).
4. Gearhead itself connects to 127.0.0.1:5288; `WirelessServer` hands the accepted socket to `CommManager.connect(socket)` (`WirelessServer.kt:129-146`). Measured: Gearhead takes 15-20 s (on UNISOC); the app's deadline is 30 s (`SelfLaunchTimeoutPolicy.kt:34`) **[C]**.
5. Fallback 1 (API >= 30 only): a broadcast to `com.google.android.apps.auto.wireless.setup.receiver.WirelessStartupReceiver`, action `...wirelessstartup.START`, extras `ip_address`, `projection_port=5288`, `PARAM_SERVICE_WIFI_NETWORK`, `wifi_info` (`SelfLauncherBroadcast.kt:24-31`). Fallback 2: a broadcast to `com.google.android.apps.auto.wireless.bluetooth.WifiBluetoothReceiver`, action `com.google.android.projection.gearhead.START_WIRELESS_PROJECTION`, extra `DEVICE_ADDRESS`=MAC (`SelfLauncherBTDiscovery.kt:29-37`) **[C]**.
6. AA must be a system/updated system app (`FLAG_SYSTEM | FLAG_UPDATED_SYSTEM_APP`), otherwise the app complains (`HUR/connection/self/SelfLaunchResolveHelper.kt:49-57, 83-105`); see also https://github.com/andreknieriem/open-headunit/issues/994 (CN HyperOS, AA not a system app) **[C]**. On Android 10 and lower the start is blocked in AA >= 16.4 (README, Known Issues section).
7. A permission is checked beforehand: `com.google.android.projection.gearhead.companion.RequestManifestPermissionsActivity` (`HUR/connection/self/AAPermissionTrampolineActivity.kt:48-52`) **[C]**.

The README says directly: "AA 17.4+ breaks almost all third-party triggers, including Self-Mode" (headunit-revived README, NOTE block) **[C]**. The question "does LEGACY break on 15.2/Android 16" separately: **[G]**: on Android 16 background activity launch (BAL) of another app's activity is cut harder; headunit-revived holds `SYSTEM_ALERT_WINDOW` for this (`AndroidManifest.xml:63`) and starts from a foreground service, but this is not checked on Android 16 in the sources.

### 1.4 Are developer mode and the "head unit server" needed?

- For the 5277 branch: yes, mandatory (manual enabling, 1.2) **[C]**.
- For LEGACY: no, developer mode is not needed (an intent to `WirelessStartupActivity`) **[C]**, but it breaks on >= 17.4 and on Android <= 10 with AA >= 16.4 **[C]**.

### 1.5 Android 14+/16 restrictions (on our app's side)

- Foreground service: headunit-revived keeps `AapService` with `foregroundServiceType="connectedDevice|mediaPlayback|microphone"` (`AndroidManifest.xml:251-255`), declares `CONNECTED_DEVICE | MEDIA_PLAYBACK` at runtime (`HUR/app/ForegroundServiceTypePolicy.kt:28-33`), and adds the microphone only when capture actually opens: since Android 14 mic is a while-in-use type, and a start from the background is refused even with RECORD_AUDIO granted (`ForegroundServiceTypePolicy.kt:9-19`) **[C]**.
- `connectedDevice` needs at least one of: `CHANGE_NETWORK_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, `NFC`, `TRANSMIT_IR`, runtime `BLUETOOTH_*`/`UWB_RANGING`, or `UsbManager.requestPermission()`; plus `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_CONNECTED_DEVICE` (https://developer.android.com/develop/background-work/services/fgs/service-types) **[C]**. `CHANGE_NETWORK_STATE` (a normal permission) suits us. For `mediaPlayback` likewise `FOREGROUND_SERVICE_MEDIA_PLAYBACK`. Since Android 15 mediaPlayback/dataSync FGS cannot be started from `BOOT_COMPLETED` (same source) **[C]**.
- Mic FGS and `RECORD_AUDIO`: only if we send head-unit microphone audio to AA (see 6) **[G]**: not needed for a first "video + touch" version.
- Local Network Permission (`ACCESS_LOCAL_NETWORK`): mandatory for apps with targetSdk 37 (Android 17) to access the LAN (https://developer.android.com/privacy-and-security/local-network-permission) **[C]**; that loopback 127.0.0.1 is exempt was not found stated directly **[G]** (probably no problem; on Android 16 with targetSdk < 37 there is no enforcement).
- Permissions headunit-revived declares in the manifest that apply to us: `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE`, `FOREGROUND_SERVICE*`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `RECORD_AUDIO`/`FOREGROUND_SERVICE_MICROPHONE` (if mic) (`AndroidManifest.xml:55-88`). Package visibility: `<queries><package android:name="com.google.android.projection.gearhead"/>` (`AndroidManifest.xml:14`) is needed for `getPackageInfo` on Gearhead (detecting the AA version) **[C]**.

---

## 2. AAP transport and framing

### 2.1 Frame

The outgoing and incoming format on the TCP socket **[C]**:

```
byte 0     channel id
byte 1     flags (bit field)
bytes 2-3  frame body length, big-endian uint16 (without the header)
[bytes 4-7 only in the FIRST fragment of a NON-bulk message: total message size, big-endian uint32]
body       payload (after the handshake: one TLS record)
```

Sources: `HUR/aap/AapMessage.kt:106` (HEADER_SIZE=4), `HUR/aap/AapMessageIncoming.kt:11-31` (decode: chan=buf[0], flags=buf[1], enc_len = BE16 buf[2..3]), `HUR/aap/AapReadSingleMessage.kt:63-83` (for `flags==0x09` reads 4 more total bytes), `AASDK/src/Messenger/FrameSize.cpp:35-46,73-75` (SHORT = 2 bytes, EXTENDED = 6 bytes: 2 frame + 4 total).

Flags (`AASDK/include/aasdk/Messenger/FrameType.hpp`, `EncryptionType.hpp`, `MessageType.hpp`; `HUR/aap/AapMessageFraming.kt:47-67`):

| bit | meaning |
|---|---|
| 0x01 | FIRST (the frame opens a message) |
| 0x02 | LAST (the frame ends a message) |
| 0x04 | CONTROL ("general/control" message type on a non-control channel) |
| 0x08 | ENCRYPTED (body in TLS) |

Typical values: `0x03` = plain bulk (version, SSL handshake, auth); `0x0b` = encrypted bulk (an ordinary message); `0x0f` = encrypted + control flag (control types 1..26 on non-control channels, `AapMessage.kt:112-118`); incoming fragments: `0x09` first, `0x08` middle, `0x0a` last (encrypted, `AapMessageFraming.kt:9-14`) **[C]**.

The HU's outgoing messages in our scenarios are always small and need no fragmentation **[G]** (headunit-revived does not do it: `AapTransport.kt:669-689` encrypts and sends in one frame). Incoming video is fragmented into 16 KB pieces (`AapMessageFraming.kt:33-35`) **[C]**.

The "length" field of an encrypted frame = the TLS record length (after wrap). For plain frames = `payload size + 2` (type), see `Messages.createRawMessage` (`HUR/aap/protocol/messages/Messages.kt:20-32`: `[chan][flags][len=size+2 BE][type BE16][data]`) **[C]**.

Inside the body (after decryption): `[type BE16][protobuf]`; for media DATA: `[type=0][timestamp u64 BE µs][data]` (`AudioMediaPayload.kt:5-28`, video: `VideoFragmentAssembler.kt:221-225`: offset 10 for DATA with a timestamp, offset 2 for CODEC_CONFIG) **[C]**.

Assembly: one blocking read per message for sockets (`AapRead.kt:190-213`), because frames on TCP can only be separated by length; `readFully` by length (`AapReadSingleMessage.kt:99`) **[C]**.

### 2.2 Protocol version

The HU sends the Version Request first (`Messages.kt:8-9,18`): `00 03 00 06 00 01 00 01 00 02` (chan 0, flags 0x03, len 6, type 0x0001, major=1, minor=2) **[C]**. Up to 3 attempts in a row, 2 s wait for the reply per attempt, 10 s overall budget (`AapTransport.kt:958-1037`, `HANDSHAKE_TIMEOUT_MS=10_000` :1209) **[C]**.

The phone's reply: `chan 0, flags 0x03, type 0x0002, major(2) minor(2) status(2)` + optional `VersionResponseOptions` (ConnectionConfiguration with ping timeout etc.) (`HUR/aap/AapVersionNegotiation.kt:74-127`; `HUR-PROTO/control.proto:291-302`) **[C]**. The phone picks the minor itself; "1.6+" messages must not be sent if a lower one was picked (`AapVersionNegotiation.kt:87-88`) **[C]**. Which version AA actually picks: **[G]** (typically "1.7" in headunit-revived logs; not fixed in the code).

If not a single byte arrived on 5277 at all, the server is "stuck" on a previous session (`AapTransport.kt:1039-1051`, `HandshakeFailure.PEER_SILENT`) **[C]**.

### 2.3 TLS over frames

- HU = TLS client (`sslEngine.useClientMode = true`, `HUR/aap/AapSslContext.kt:157-158`) via `SSLEngine` (Conscrypt if available, else the system JSSE; `createSslContext`, `AapSslContext.kt:393-413`), `createSSLEngine("android-auto", 5277)` **[C]**. Checking the phone's certificate is disabled (`NoCheckTrustManager`, `HUR/ssl/NoCheckTrustManager.kt:7-17`; `AapSslContext.kt:410`) **[C]**.
- Handshake: a loop over `getHandshakeStatus()`. NEED_WRAP: `wrap(emptyArray())` -> send as a plain frame `[chan 0][flags 0x03][len][type 0x0003 ENCAPSULATED_SSL][TLS bytes]` (`AapSslContext.kt:76-83`, `createRawMessage(0, 3, 3, …)`). NEED_UNWRAP: read a plain frame (6-byte header, then the payload; payloadLength = len-2), put the bytes into `unwrap` (`AapSslContext.kt:123-151`). One AAP message may hold an incomplete record; then it accumulates until large enough (`BUFFER_UNDERFLOW`, :62-68). Handshake limit 15 s (`SSL_HANDSHAKE_TIMEOUT_MS`, :391) **[C]**.
- After the handshake: `ssl.postHandshakeReset()` and the HU sends the plain **Auth Complete** frame: `00 03 00 04 00 04 08 00` = chan 0, flags 0x03, len 4, type 0x0004, protobuf `AuthResponse{status=0 (OK)}` (`Messages.kt:11-13`, `AapTransport.kt:1062-1069`) **[C]**.
- After that all frames go with `ENCRYPTED(0x08)`: body = the result of `sslEngine.wrap` (one record per message): `encrypt` in `AapSslContext.kt:349-369`, header assembly in `AapTransport.kt:669-689` (`data[0]`, `data[1]` from the original, length = ciphertext size). Receiving: `sslEngine.unwrap` per frame (`AapSslContext.kt:271-347`) **[C]**. The TLS session is reused between connections (JSSE session cache, `AapSslContext.kt:411-412`) **[C]**.

### 2.4 HU certificate/key

The HU presents a client certificate: the public "Google Automotive Link" certificate (JVC Kenwood), separate from the key, available openly in repositories:
- headunit-revived: `app/src/main/res/raw/cert` (PEM, subject: O="Google Automotive Link", valid 2014-07-08 .. 2044-07-07) and `.../raw/privkey` (PKCS#8 RSA 2048). Loading: `HUR/ssl/SingleKeyKeyManager.kt:85-103` (`R.raw.cert`, `R.raw.privkey`; RSA `PKCS8EncodedKeySpec`), the `KeyManager` for the client alias: `chooseClientAlias`/`chooseEngineClientAlias` (:69-76) **[C]**.
- aasdk (opencardev/aasdk): `src/Messenger/Cryptor.cpp:253-299` (embedded PEM, "RSA PRIVATE KEY") and `cert/headunit.crt`, `cert/headunit.key`. This is a different certificate (JVC Kenwood, serial 0x1b) vs headunit-revived (serial 0x7653); AA accepts both. The aasdk `cert/README.md`: "publicly available certificate used in Android Auto head units" **[C]**.
- Either can be used; take the headunit-revived one from `res/raw`, since it is already proven on an Android client (JSSE/Conscrypt) **[G]**.
- License: headunit-revived is AGPL; copying its code into the project pulls in AGPL. The certificate and key as data are public. The license decision is yours.

---

## 3. Service Discovery

After Auth Complete the phone sends `ServiceDiscoveryRequest` (control, type 0x0005; fields `phone_name`=4, `phone_brand`=5), and the HU answers `ServiceDiscoveryResponse` (type 0x0006) (`HUR/aap/AapControl.kt:340-346`, `HUR-PROTO/control.proto:230-258`) **[C]**.

The HU itself picks the channel ids in `Service.id` (aasdk even calls them "dynamic", `AASDK/include/aasdk/Messenger/ChannelId.hpp:5-10`); headunit-revived's specific numbering (`HUR/aap/protocol/Channel.kt:5-18`) works against AA **[C]**: CONTROL=0, SENSOR=1, VIDEO=2, INPUT=3, AUDIO_SPEECH(AU1)=4, AUDIO_SYSTEM(AU2)=5, AUDIO_MEDIA(AUD)=6, MIC=7, BLUETOOTH=8, MEDIA_PLAYBACK=9, NAVIGATION=10 (aasdk's numbering is different; this is not a standard) **[C]**.

### 3.1 Root fields (headunit-revived defaults)

(`HUR/aap/protocol/messages/ServiceDiscoveryResponse.kt:299-337`; defaults `HUR/utils/Settings.kt:921-960`) **[C]**

| field | value |
|---|---|
| make / model | `"Google"` / `"Desktop Head Unit"` |
| year | `"2025"` |
| vehicle_id | `"headlessunit-001"` (with a `-moto` suffix for a motorcycle, `HUR/aap/VehicleIdentityPolicy.kt:16-20`) |
| driver_position | `DRIVER_POSITION_LEFT` (0) |
| head_unit_make / model | `"Google"` / `"Desktop Head Unit"` |
| head_unit_software_build / version | `"1"` / `"0.1.0"` |
| can_play_native_media_during_vr | `false` |
| hide_projected_clock | false; session_configuration (bit 0x01 clock, 0x02 signal, 0x04 battery) |
| display_name | `"Open Headunit"` |
| headunit_info (field 17) | duplicates make/model/year/id/hu_make/hu_model/sw + `vehicle_type` (`ServiceDiscoveryResponse.kt:314-328`) |
| connection_configuration | optional: ping timeout 15000 ms, socket read timeout 15000 ms, buffers 65536 (`HUR/aap/ConnectionConfigPolicy.kt:14-40`) |

Important (**[C]**, `ServiceDiscoveryResponse.kt:212-223`, `VehicleTypePolicy.kt:1-34`): if the HU does not announce a microphone service (`ID_MIC`), the phone aborts setup with "No audio/mic", **except** when the HU announces itself as a motorcycle (`vehicle_type = 3`, `vehicle_id` + `-moto`). For a motorcycle the phone uses its own microphone. For carlife-aa in the first iteration: either announce `MOTORCYCLE`, or announce a mic service (16 kHz/16 bit/mono) and deliver real audio from the head-unit microphone.

### 3.2 Services (minimal working set)

Confirmed by headunit-revived code (`ServiceDiscoveryResponse.kt`) **[C]**:

1. SENSOR (id 1), `sensor_source_service`: `DRIVING_STATUS` (13) is mandatory; `NIGHT` (10) (headunit-revived always announces it, :44); `LOCATION` (1) only with GPS on (:39). `makeSensorType` :457.
2. VIDEO (id 2), `media_sink_service` (:52-137):
   - `available_type = MEDIA_CODEC_VIDEO_H264_BP` (3), `audio_type = NONE (0)`, `available_while_in_call = true`;
   - `video_configs[0]`: `codec_resolution = _1280x720 (2)`, `frame_rate = _60 (1)` or `_30 (2)`, `density` (DPI), `margin_width`, `margin_height`, `pixel_aspect_ratio_e4` (10000 = square pixels), `video_codec_type = H264_BP (3)`.
   - Resolutions (`control.proto:82-93`): 1=800x480, 2=1280x720, 3=1920x1080, 4=2560x1440, 5=3840x2160, 6=720x1280, 7=1080x1920, 8=1440x2560, 9=2160x3840. The frame = **1280x720** for "720p". The DHU docs confirm 480p/720p/1080p as supported (https://developer.android.com/training/cars/testing/dhu) **[C]**.
   - margins: they do not affect the head-unit screen size if the frame aspect ratio matches the screen. Zero margins = AA draws the whole frame. headunit-revived computes them in `HUR/utils/HeadUnitScreenConfig.kt:620-631` and `ProjectionGeometryPolicy.kt:49-57` (`margin = max(0, (adjusted_video - panel)/scale)`; margin=0 in PAR mode) **[C]**. For a 16:9 head unit (or a 1280x720 frame without letterbox) use margin=0/0, density 160..240 **[G]** (tune the density at which the UI looks right on site; headunit-revived takes the screen's real `densityDpi`, `HeadUnitScreenConfig.kt:644-650`; README: "Google Maps portrait: DPI < 200").
3. INPUT (id 3), `input_source_service` (:141-161): `touchscreen = TouchConfig{width=1280, height=720}` (= the frame size, not the screen's), `keycodes_supported` (a list from `HUR/input/KeyCode`), `touchpad` only if rotary is needed. Touch size = the negotiated frame width/height (`ServiceDiscoveryResponse.kt:144-147`) **[C]**.
4. AUDIO (`media_sink_service`, `available_type = MEDIA_CODEC_AUDIO_PCM (1)`, `audio_type`, `audio_configs`) (:163-211; configs `HUR/aap/protocol/AudioConfigs.kt:49-72`) **[C]**:

   | channel | id | `audio_type` | format |
   |---|---|---|---|
   | SYSTEM (system sounds) | 5 | `SYSTEM (2)` | 16000 Hz, 16 bit, 1 channel |
   | SPEECH (guidance/assistant) | 4 | `SPEECH (1)` | 16000 Hz, 16 bit, 1 channel |
   | MEDIA | 6 | `MEDIA (3)` | 48000 Hz, 16 bit, 2 channels |

   - The SYSTEM channel is always announced ("keep connection alive", `ServiceDiscoveryResponse.kt:164`); the 16 kHz mono config is "required": otherwise the phone's endpoint list is empty and it says "No audio/mic" (`AudioConfigs.kt:64-66`) **[C]**.
   - **Self-mode nuance:** in a loopback session (`commManager.isLoopbackSession`) headunit-revived **does not announce** SPEECH and MEDIA, only SYSTEM (`ServiceDiscoveryResponse.kt:179-211`, `AudioSinkAnnouncementPolicy.kt:90-91`); the reason is not recorded in the repo ("Why Self Mode drops them at all is not recorded ... and is not settled") **[C]**; in discussion #533 a user confirms that audio plays from the phone itself with the audio sink off. **For carlife-aa this is critical**: AA audio will apparently have to be taken another way, or we must check whether AA sends media/speech over loopback at all when the services are announced. **[G]**
   - The phone's validator accepts audio configs only from the set {16000, 48000} Hz, 16 bit, 1 or 2 channels (comment `ServiceDiscoveryResponse.kt:218-222`) **[C]**.
5. MIC (id 7), `media_source_service{type=PCM, audio_config{16000,16,1}}` (:224-236) only if the HU really records; otherwise motorcycle (see above) **[C]**.
6. Bluetooth (id 8): announced only with a MAC set (`ServiceDiscoveryResponse.kt:246-260`); without it AA keeps calls on the phone. **Not needed** for the minimum **[C]** (comment :261-267).
7. MEDIA_PLAYBACK (id 9) and NAVIGATION (id 10) (`navigation_status_service{min_interval 1000, ImageCodesOnly}`) are always announced by headunit-revived (:270-284). For a minimal "video+touch" session **[G]**: not mandatory; not checked that AA starts without them.
8. What headunit-revived lacks and is not needed: radio, phone_status, vendor_extension, generic_notification, wifi_projection.

---

## 4. Video

The flow (all through the VIDEO=2 channel) **[C]**:

1. Phone -> HU: `ChannelOpenRequest` (control type 0x0007, `priority`, `service_id`) on the channel in question. The HU answers `ChannelOpenResponse{status=STATUS_SUCCESS}` (type 0x0008) on **the same** channel; on the sensor channel it also sends `DrivingStatus UNRESTRICTED` right away (`HUR/aap/AapControl.kt:477-502`) **[C]**.
2. Phone -> HU: `MediaSetupRequest` (type 0x8000, field `type`=3=H264) (`media.proto` `MediaSetupRequest`, `AapControl.kt:39-41`). The HU answers `Config{status=STATUS_READY(2), max_unacked, configuration_indices=[0]}` type 0x8003 (`AapControl.kt:103-116`) **[C]**. headunit-revived's video `max_unacked`: 12 over Wi-Fi/socket, 16 over USB (6/8 for software HEVC) (`AapControl.kt:136-156`), 30 for audio (socket) **[C]**.
3. HU -> Phone: `VideoFocusNotification{mode=VIDEO_FOCUS_PROJECTED(1), unsolicited}` type 0x8008 (`HUR/aap/protocol/messages/VideoFocusEvent.kt:10-20`). headunit-revived sends it when the Surface/activity is ready (`gainVideoFocus` after Config: `AapControl.kt:118-120`; `AapProjectionActivity.kt:175,289,345,437,2043-2046`), `unsolicited=true` on repeats/start, `false` when answering a request **[C]**. Without this message AA, judging by the logic, does not start video **[G]** (no direct test).
4. Phone -> HU: `Start{session_id, configuration_index=0}` (type 0x8001) (`AapControl.kt:94-101`, `media.proto Start`). The HU stores `session_id` per channel (`AapTransport.setSessionId` :1161) and uses it in every Ack **[C]**.
5. Phone -> HU: `CODEC_CONFIG` (type 0x0001): `[type 2B][SPS/PPS Annex-B]`, then `DATA` (type 0x0000): `[type 2B][timestamp u64 BE µs][Annex-B access unit]`. Start codes `00 00 01`/`00 00 00 01` (`HUR/aap/AapVideo.kt:219-232`). Payload offset 10 (DATA with a timestamp) or 2 (CODEC_CONFIG/no timestamp) (`HUR/decoder/video/VideoFragmentAssembler.kt:221-225`). This is ready Annex-B; it can be fed to MediaCodec or to the CarLife encoder channel without conversion **[C]** (if the CarLife side expects Annex-B with SPS/PPS in the IDR; otherwise add SPS/PPS before key frames **[G]**).
6. Fragmentation: DATA > ~16 KB arrives as FIRST(0x09, +4 bytes total size) + MIDDLE(0x08)* + LAST(0x0a); assembled by `flags` (`AapVideo.kt:282-358`, `VideoFragmentAssembler.kt:210-219`: FLAG_SINGLE=11, FIRST=9, MIDDLE=8, LAST=10). headunit-revived's maximum assembly buffer: 131080*64 bytes (`AapVideo.kt:20`) **[C]**.
7. Ack: for every received video message (DATA and CODEC_CONFIG; in the implementation the ack goes for messages whose leading `type` = 0 or 1, i.e. in effect for the first fragment or a whole message, `AapTransport.kt:798-852`) the HU sends `Media.Ack{session_id, ack=1}` type 0x8004 on the VIDEO channel (`HUR/aap/protocol/messages/MediaAck.kt:7-18`, `AapTransport.kt:1157-1159`). The ack goes **after** processing (so that the window controls the rate), not on receipt (`AapTransport.kt:770-795` comment) **[C]**. Without acks the `max_unacked` window closes and the picture freezes **[C]**.
8. Keyframe on demand: there is no special "request IDR" message in the code; headunit-revived resends `VideoFocusNotification` (focus cycle: first NATIVE gain=false, then PROJECTED) (`AapTransport.kt:379-441`, `AapVideo.kt:97-109`) **[C]**. For us: if the CarLife decoder lost a frame, do the same **[G]** (AA 15.2 behaviour not checked).
9. Phone -> HU `VideoFocusRequestNotification{mode, reason}` (type 0x8007): `VIDEO_FOCUS_NATIVE` means "the user pressed Exit/Home in AA" and the native UI must be shown (`AapControl.kt:48-73`) **[C]**. Answering the native request is mandatory for a correct exit: on `NATIVE` the HU must return the native screen/close the session **[G]**.
10. `Stop` (0x8002) on the video channel: background/transition; headunit-revived ignores it during its own focus cycle (`AapControl.kt:158-178`) **[C]**.

---

## 5. Touch

INPUT channel (id 3) **[C]**:

1. After ChannelOpen the phone sends `KeyBindingRequest` (type 0x8002, a `keycodes` list), the HU answers `BindingResponse{status=STATUS_SUCCESS}` type 0x8003 (`AapControl.kt:216-237`, `input.proto`) **[C]**. Without it input will not work **[G]**.
2. Events: type `0x8001` (`Input.MsgType.EVENT`), proto `InputReport` (`HUR-PROTO/input.proto:28-78`):
   - `timestamp` (uint64, **nanoseconds**): headunit-revived takes `SystemClock.elapsedRealtime()` (ms) * 1_000_000 (`HUR/aap/protocol/messages/TouchEvent.kt:48`);
   - `touch_event` (field 3) = `TouchEvent{ repeated Pointer pointer_data (1), uint32 action_index (2), PointerAction action (3) }`;
   - `Pointer{ x=1, y=2, pointer_id=3 }` (uint32);
   - `PointerAction`: DOWN=0, UP=1, MOVE=2, CANCEL=3, OUTSIDE=4, POINTER_DOWN=5, POINTER_UP=6 (`input.proto:30-38`). Mapping from Android: `MotionEvent.ACTION_*` directly (`TouchEvent.kt:19-30`).
3. Coordinates: pixels of the **frame** announced in TouchConfig (i.e. 1280x720 for 720p), from 0 to width/height inclusive; with `FILL` and zero margins: `x = rawX / surfaceW * videoW`, `y = rawY / surfaceH * videoH`, clamped to `[0, videoW]`, `[0, videoH]` (`HUR/input/TouchCoordinateMapper.kt:24-72`; called from `AapProjectionActivity.kt:2141-2199`). In margin mode `margin` is subtracted from the width (uiW = videoW - marginW) **[C]**.
4. Multitouch: all active pointers in one message; `action_index` = the index of the pointer that caused POINTER_DOWN/UP (`AapProjectionActivity.kt:2199`) **[C]**. `pointer_id` comes from `MotionEvent.getPointerId`.
5. For CarLife: CarLife has its own touch protocol (in [CarProjection](https://github.com/aa112901/CarProjection) and [apollo-DuerOS](https://github.com/milesking/apollo-DuerOS)); the gateway's job: take coordinates in the head-unit screen system, normalise to 1280x720 and send DOWN/MOVE/UP in the same order. One finger goes with pointer id=0; the bridge turns CarLife's second finger (`action>>8`, pointerx/pointery, see `carlife-protocol.md` §6.1.1) into POINTER_DOWN/POINTER_UP with all active pointers, and the remaining finger's id does not change (`AaBridge.onCarlifeTouch`) **[G]**.

---

## 6. Audio

(`HUR/aap/AapAudio.kt`, `HUR/aap/AudioMediaPayload.kt`, `AapControl.kt`) **[C]**

- Each announced audio service (channels 4, 5, 6) goes through the same chain as video: ChannelOpen -> `MediaSetupRequest(type=PCM/AAC)` -> HU `Config{READY, max_unacked(30 over a socket), [0]}` -> phone `Start{session_id, config_index}` -> a `DATA` stream (`[type 0][ts u64 µs][PCM]`) + an `Ack` for every `DATA` (no ack for `CODEC_CONFIG`, only for AAC; `AudioMediaPayload.kt:14-27`).
- Ack: `Media.Ack{session_id (from this channel's Start), ack=1}` on that channel (`AapTransport.kt:1157-1159`; the audio call `AapMessageHandlerType.kt:67-78`).
- PCM format: see 3.2: system/speech 16 kHz/16/mono, media 48 kHz/16/stereo (little-endian signed, as AA gives it: `AudioTrack` ENCODING_PCM_16BIT in `AudioTrackWrapper`; **[G]** on byte order, but the code has a PCM decoder without reassembly).
- Announcing AAC is optional (`Media.MediaCodecType.MEDIA_CODEC_AUDIO_AAC_LC`; headunit-revived switches on 2.4 GHz, `NarrowBandProfilePolicy`); for loopback use PCM.
- Audio focus: the phone sends `AudioFocusRequestNotification{request: GAIN=1, GAIN_TRANSIENT=2, GAIN_TRANSIENT_MAY_DUCK=3, RELEASE=4}` (control type 0x0012), the HU answers at once with `AudioFocusNotification{focus_state}` (type 0x0013): GAIN->`STATE_GAIN(1)`, GAIN_TRANSIENT->`STATE_GAIN_TRANSIENT(2)`, MAY_DUCK->`STATE_GAIN_TRANSIENT_GUIDANCE_ONLY(7)`, RELEASE->`STATE_LOSS(3)` ("always-grant") (`AapControl.kt:395-436, 450-455`). After `MediaSetupRequest` on an audio channel the HU itself sends `AudioFocusNotification{STATE_GAIN, unsolicited=true}` (`AapControl.kt:123-131`) **[C]**.
- Navigation focus: `NavFocusRequestNotification` -> reply `NavFocusNotification{NAV_FOCUS_PROJECTED (2)}` (`AapControl.kt:358-370`) **[C]**.
- Microphone (if announced): the phone sends `MicrophoneRequest{open, max_unacked}` (0x8005) on the MIC channel; the HU answers `MicrophoneResponse{status, session_id}` (0x8006) and sends `DATA` with 16 kHz/16/mono PCM; the phone sends `Ack` (`AapControl.kt:188-206`, `MicrophoneResponse.kt`) **[C]**.
- For the "video+touch" minimum: it is fine to announce only the SYSTEM sink (as headunit-revived does on loopback), accept its Config/Start and just drain/drop the data, **not forgetting an ack for every DATA**, otherwise the phone's window closes **[G]**.

---

## 7. Ping, keepalive, shutdown

**[C]**
- Ping is initiated by **the phone**: control type 0x000b `PingRequest{timestamp, bug_report?}`, about once a second for the whole session (`AapTransport.kt:214-216` comment). The HU answers `PingResponse{timestamp}` (type 0x000c) on the same channel (`AapControl.kt:348-356`: `timestamp = System.nanoTime()`) **[C]**.
- The HU sends no ping of its own (not in the code) **[C]**. Timeouts: the phone may send a desired ping timeout in `VersionResponseOptions` (`AapTransport.kt:1016-1020`); the HU may propose its own in `ServiceDiscoveryResponse.connection_configuration` (15 s by default in headunit-revived) **[C]**.
- TCP: `keepAlive=true`, `tcpNoDelay=true`, a 15 s read soTimeout while waiting for the next header; on timeout the session is considered lost (`AapReadSingleMessage.kt:28-30,41-44`; `SocketProjectionConnection.kt:273-293`) **[C]**. So the phone's ping must arrive more often than every 15 s (it comes ~every 1 s).
- Shutdown HU -> phone: `ByeByeRequest{reason=USER_SELECTION(1)}` (control 0x000f), a 150 ms pause, close the socket (`AapTransport.kt:698-709`) **[C]**. Closing the socket is mandatory: otherwise the 5277 server stays "busy" (`TeardownGuard.kt:6`) **[C]**.
- Shutdown phone -> HU: a `ByeByeRequest` (reason) from the phone: the HU answers `ByeByeResponse` (0x0010), waits 500 ms and closes (`AapControl.kt:372-382`) **[C]**. If a `ByeByeResponse` arrived (the HU sent first), the session ends (`AapControl.kt:318-320`).
- "Magic garbage": 4+ bytes of 0xFF instead of a header = a clean exit from Wireless Helper (headunit-revived specific, we do not need it) (`AapReadSingleMessage.kt:56-61`).
- Framing errors: control type 0xFFFF `FRAMING_ERROR`, `0x00FF UNEXPECTED_MESSAGE` (`control.proto:37-38`) **[C]**.

---

## 8. Minimal sequence for "720p video + touch"

Each arrow = one AAP frame. "pl" = plain (flags 0x03), "enc" = flags 0x0b (0x0f for control types on a non-control channel). Channel numbers: headunit-revived.

Preconditions: developer mode and "Start head unit server" are on in the phone's AA (AA 17.x). An app with a foreground service and the permissions from 1.5.

0. TCP connect `127.0.0.1:5277` (timeout 5 s). Do not open a test connection and do not close it without a handshake.
1. HU -> AA (pl, ch 0): `VERSION_REQUEST` (1): `00 03 00 06 00 01 00 01 00 02`.
2. AA -> HU (pl, ch 0): `VERSION_RESPONSE` (2): major, minor, status (+options). Check `status == 0`.
3. TLS handshake: HU `wrap()` -> `ENCAPSULATED_SSL` (3) (pl), AA -> `ENCAPSULATED_SSL`, and so on until `FINISHED` (the client certificate from 2.4, trust anything).
4. HU -> AA (pl, ch 0): `AUTH_COMPLETE` (4): `00 03 00 04 00 04 08 00`.
5. AA -> HU (enc, ch 0): `SERVICE_DISCOVERY_REQUEST` (5).
6. HU -> AA (enc, ch 0): `SERVICE_DISCOVERY_RESPONSE` (6) with the services: SENSOR(1: DRIVING_STATUS, NIGHT), VIDEO(2: H264_BP, 1280x720, fps 30 or 60, margins 0, density N), INPUT(3: touchscreen 1280x720, keycodes), AUDIO SYSTEM(5, PCM 16k/16/1), (+ optionally SPEECH(4)/MEDIA(6)); vehicle_type MOTORCYCLE or MIC(7).
7. For each service AA sends `CHANNEL_OPEN_REQUEST` (7) on the corresponding channel; the HU answers `CHANNEL_OPEN_RESPONSE` (8, STATUS_SUCCESS). On channel 1, right after the reply, the HU sends `SENSOR_EVENT` (0x8003) with `DrivingStatus=UNRESTRICTED(0)`.
8. AA -> HU, ch 1: `SENSOR_START_REQUEST` (0x8001, sensor type) for each announced sensor; HU: `SENSOR_START_RESPONSE` (0x8002, STATUS_SUCCESS); for NIGHT also `SENSOR_EVENT{night=false}`.
9. AA -> HU, ch 3: `KEY_BINDING_REQUEST` (0x8002); HU: `BINDING_RESPONSE` (0x8003, STATUS_SUCCESS).
10. AA -> HU, ch 2: `MEDIA_SETUP` (0x8000, type=H264). HU -> AA: `MEDIA_CONFIG` (0x8003: READY, max_unacked=12, indices=[0]).
11. HU -> AA, ch 2: `VIDEO_FOCUS_NOTIFICATION` (0x8008: PROJECTED, unsolicited=true).
12. AA -> HU, ch 2: `MEDIA_START` (0x8001: session_id, config_index 0). Remember the session_id.
13. AA -> HU, ch 2: `CODEC_CONFIG` (SPS/PPS) and a `DATA` stream (Annex-B) with fragmentation; the HU assembles by flags 0x0b / 0x09,0x08*,0x0a. After processing each message the HU sends `MEDIA_ACK` (0x8004: session_id, ack=1) on ch 2.
14. Audio (if announced): the same steps 10 and 12 on channels 4/5/6, + `AUDIO_FOCUS_NOTIFICATION` (STATE_GAIN, unsolicited) after Setup; an Ack for every DATA.
15. AA -> HU, ch 0: `PING_REQUEST` (~1/s) -> HU `PING_RESPONSE`. `NAV_FOCUS_REQUEST` -> `NAV_FOCUS_NOTIFICATION(PROJECTED)`. `AUDIO_FOCUS_REQUEST` -> `AUDIO_FOCUS_NOTIFICATION`. `VOICE_SESSION_NOTIFICATION` can be ignored.
16. Touch: HU -> AA, ch 3: `INPUT_REPORT` (0x8001) with a `TouchEvent` (DOWN/MOVE/UP, coordinates in 1280x720 pixels).
17. Exit: HU -> AA `BYEBYE_REQUEST` (15), 150 ms, close the socket. AA -> HU `BYEBYE_REQUEST` -> answer `BYEBYE_RESPONSE` and close.

What is **not** confirmed as mandatory (check by experiment): the MEDIA_PLAYBACK(9) and NAVIGATION(10) services; the NIGHT sensor; SPEECH/MEDIA audio on loopback **[G]**.

---

## 9. Risks, versions, alternatives

### 9.1 Status of self mode / the head unit server in 2025-2026

- The headunit-revived README: on AA >= 17.4 almost all third-party triggers break (Wireless Helper, intent self mode); "Headunit Server" is called "the only remaining solution for Self-Mode" (headunit-revived README, NOTE; wiki https://github.com/andreknieriem/open-headunit/wiki/Wireless) **[C]**.
- For AA 16.4+ on Android <= 10 Google disabled the intent launch; workaround: Headunit Server on 127.0.0.1, confirmed working "on Android 10 with Android Auto 17.xx" (https://github.com/andreknieriem/open-headunit/discussions/533) **[C]**.
- Open/recent complaints (September 2026): #1022 "Self mode not responding on latest android auto" (the requirement to "open and close headunit server in dev settings" keeps coming back; closed without analysis) https://github.com/andreknieriem/open-headunit/issues/1022; #977 "refuses to work in Self mode" (gets to the Welcome screen and throws back; closed "Done/Testing") https://github.com/andreknieriem/open-headunit/issues/977; #698 "App is not working after android auto 17.4 release" (wontfix, the head unit server did not help either) https://github.com/andreknieriem/open-headunit/issues/698; #994 AA not a system app on CN HyperOS https://github.com/andreknieriem/open-headunit/issues/994; #929 AA treats the HU as the active media app in self mode https://github.com/andreknieriem/open-headunit/issues/929 **[C]** (page summaries; comment details via WebFetch are incomplete).
- No direct reports about Android 16 + the 5277 server specifically were found **[C]** (absence of data, not confirmation that it works). Our app uses the 5277 branch and was tested on AA 17.x.
- Known server fragility: accepts exactly one connection and hangs on an impolitely dropped one (`UnresponsivePeerPolicy.kt`, `TeardownGuard.kt`); recovery: Stop/Start the server, if needed Force stop AA and reboot the phone (`AapTransport.kt:1043-1050`) **[C]**. This must be built into the UX (a hint to the user, backoff of 10/60/300 s).
- The server starts only by hand (see 1.2) **[C]**; automation (ADB wireless debugging, accessibility) was not researched **[G]**.
- Google may close the server/change the framing at any time: the "snapshot_version" field in `VersionRequestOptions` (`control.proto:291-294`) and `FramingError` hint at protocol evolution; our HU should ignore unknown fields and messages **[G]**.
- Video in self mode: AA on the same phone will render a 720p frame in parallel with the phone's main UI; SoC load (AA encoder + our CarLife decoder/relay) **[G]**: critical on weak phones; the `VideoFocus` keyframe cycle may cause flicker.
- Audio: on loopback headunit-revived does not announce MEDIA/SPEECH (reason not established); in #533 audio plays from the phone with the sink off **[C]**. So output to the head unit over CarLife needs an experiment: announce a media sink and check whether the stream flows **[G]**; alternative: capture the phone's system audio separately (`MediaProjection`/`AudioPlaybackCapture`) **[G]**.

### 9.2 What the code lacks or does not confirm

- AA < 16.4 behaviour as a "server": no data; only 16.4/17.x are confirmed. **[G]**
- Whether the NIGHT / MPB / NAV sensors are needed to start: not checked. **[G]**
- The exact requirement on the input timestamp field: nanoseconds are used (ms*1e6), not checked against AA. **[C]** for the formula, **[G]** for how critical it is.
- License: headunit-revived is AGPL (its code cannot be copied without licensing the project under AGPL), aasdk is GPLv3 (check `LICENSE` in the repository).
- The protocol version AA actually picks (1.6/1.7?): not recorded in the document. **[G]**

### 9.3 Alternatives

1. **DHU style without an Android HU**: AA on the phone -> adb forward 5277 -> PC (DHU) (https://developer.android.com/training/cars/testing/dhu). Not relevant to us (we need a phone that works both as a HU and as the projection into the head unit) **[C]**.
2. **Wireless AA (Wi-Fi Direct/hotspot, Native mode)**: the HU app acts as a real wireless HU (BT handshake + Wi-Fi) (`HUR/connection/wifi/modes/nativeaa/`, README "2. Native Mode"). Not suitable for a single phone (a phone cannot be a HU for itself over BT/Wi-Fi) **[G]**.
3. **Wireless Helper + intent (LEGACY)**: works on AA <= 17.3 (README), but needs AA as a system app and is cut by BAL on Android 16 **[C]** (README), **[G]** (Android 16).
4. **A MediaProjection mirror of the phone screen** instead of the AA protocol: bypasses AA completely, but it is not the Android Auto UI **[G]**.
5. **AOA USB mode** (a PC/second phone as the HU): does not fit the "one phone" scheme **[G]**.

---

## Appendix: quick file links

- Network/handshake: `HUR/aap/AapTransport.kt:933-1084` (handshake), `HUR/aap/AapSslContext.kt:24-173`, `HUR/aap/protocol/messages/Messages.kt`.
- Receiving: `HUR/aap/AapReadSingleMessage.kt`, `HUR/aap/AapMessageIncoming.kt`, `HUR/aap/AapMessageHandlerType.kt`.
- Control/Media/Input/Sensor handlers: `HUR/aap/AapControl.kt`.
- Service discovery: `HUR/aap/protocol/messages/ServiceDiscoveryResponse.kt`, `HUR/aap/protocol/AudioConfigs.kt`.
- Video: `HUR/aap/AapVideo.kt`, `HUR/decoder/video/VideoFragmentAssembler.kt`, `HUR/aap/protocol/messages/VideoFocusEvent.kt`, `MediaAck.kt`.
- Touch: `HUR/aap/protocol/messages/TouchEvent.kt`, `HUR/input/TouchCoordinateMapper.kt`, `HUR/aap/AapProjectionActivity.kt:2141-2199`.
- Proto schemas (fit for generation): `HUR-PROTO/{control,media,input,sensors,common}.proto`; an alternative layout in `AASDK/protobuf/aap_protobuf/`.
- Self mode: `HUR/connection/self/*`, `HUR/connection/wifi/server/WirelessServer.kt`, `HUR/connection/UnresponsivePeerPolicy.kt`.
- Certificate: headunit-revived `app/src/main/res/raw/{cert,privkey}`, aasdk `cert/headunit.{crt,key}`.

---

## 10. Head unit server auto-start (2026-10-07, removed 2026-10-24)

An accessibility service (`autosrv/`, AccessibilityService) pressed AA menu items by itself. Removed: the user now turns the head unit server on (⋮ -> "Start head unit server"), and the app only opens the AA settings. Along with that, the app no longer closes a live AA session by itself (a video mode or DPI change applies after the server restarts): the server is one-shot, and there is nobody to restart it. Below is how the service worked and the menu item names. Menu item names in AA 17.7 (resources `menu_action_developer_head_unit_network_server[_stop]`) **[C]**:

| | en | ru (Russian AA UI, as the service matched it) |
|---|---|---|
| "start" item | `Start head unit server` | `Вкл. сервер головного устр-ва` (exactly so, without the word "Start") |
| "stop" item | `Stop head unit server` | `Остановить сервер головного устройства` |
| ⋮ menu button (contentDescription) | | `Ещё` (visible in `uiautomator dump`) |

In 17.7 the AA settings open as `Material3SettingsActivity` (a redirect from `DefaultSettingsActivity`); the toolbar has `ImageView desc='Ещё' clickable=true` **[C]**.

The service scenario (`ServerAutomation`, removed; checked by JVM tests on a fake screen): screen on and no keyguard -> `startActivity(DefaultSettingsActivity, NEW_TASK|CLEAR_TASK)` -> "More" -> if there is "Stop": press it, wait, "More" again, wait for "Start" (up to 5 attempts), press it -> check (the menu again; it must show "Stop") -> back to the app (`MainActivity` with `cmd=front`). Triggers (`Trigger`): the button / `--es cmd aa_server_restart [--ei delay_s N]`, USB_ATTACH (before the first `AaConnector` attempt, wait up to 8 s, then the connector as usual), AFTER_SESSION (the AA session ended while USB is alive, wait up to 12 s), RETRY (the previous attempt hit the lock screen while there is no server). A locked phone: the head unit shows an "Unlock the phone" placeholder.

Enabling the service: Settings -> Accessibility. On this phone (HyperOS, Android 16) `adb shell settings put secure enabled_accessibility_services ...` and `pm grant ... WRITE_SECURE_SETTINGS` give `SecurityException: must have WRITE_SECURE_SETTINGS` (the "USB debugging (security settings)" toggle is needed) **[C]**; enable it by hand. For a sideloaded app the item may be greyed out: Settings -> Apps -> Headswap -> ⋮ -> "Allow restricted settings" **[G]**.

## 11. The car microphone for AA (2026-10-07)

The AA side (`AapSession`, `AaMicUplink` (removed in 1.0.0); the format was checked against headunit-revived `MicSessionController`, `MicFlowControl`, `MicUplinkFrame`, `MicCaptureFormat`) **[C]**:
- `MicrophoneRequest{open=1, anc=2, ec=3, max_unacked=4}` (0x8005) on channel MIC=7. Open: reply `MicrophoneResponse{status=0, session_id}` (0x8006), session_id starting at 1; refusal: status -7, session_id 0 (as before). Close: a success reply with the previous session_id.
- DATA: channel 7, type `0x0000`, body `[timestamp u64 BE µs][PCM16 LE mono 16 kHz]`, an encrypted bulk frame (flags 0x0b). Frames of 2048 samples = 4096 B = 128 ms; the tail on close is dropped, not zero-padded. timestamp = the moment of the frame's first byte.
- Window: no more than `max_unacked` unacknowledged frames; `Ack{session_id=1, ack=2, receive_timestamp_ns=3}` on channel 7 (the count = the number of `receive_timestamp_ns` if present, otherwise `ack`). Beyond the window up to 4 frames queue; beyond that the session is aborted (`MicrophoneResponse` with an error). Data accumulates until the Open reply.

The CarLife side (CarLife 2.0 protocol, observations on the head unit) **[C]**:
- the head unit starts recording: CMD `MIC_RECORD_RECOG_START` 0x00010024 (empty body), then `MODULE_STATUS{cnt=1, VR(4)=1}`; stop: `MIC_RECORD_END` 0x00010023 and `MODULE_STATUS VR=0`. The stock app sends `MIC_RECORD_WAKEUP_START` 0x00010022 for continuous wake-word listening; we do not use it.
- data HU->MD: channel VR=5, type `0x00058001` (`CommonParams.MSG_VR_DATA = 360449`), 12-byte header `[len][time][type]`, body PCM16 mono 16 kHz, encryption off. The stock CarLife app drops the first 20 packets after recording starts; ours defaults to 0 (`AaMicRouter.HU_SKIP_PACKETS`) until the Honda head unit's packet size is known.
- The Honda head unit sends no `VOICE_MIC` key in FEATURE_CONFIG (4 keys: BLUETOOTH_AUTO_PAIR, BLUETOOTH_INTERNAL_UI, FOCUS_UI, VOICE_WAKEUP, per the logs of the 2026-10-07 drive) -> status MIC=0 (head-unit microphone).

Routing (`AaMicRouter`, a UI mode "Microphone: car / phone / auto"): car = head unit only; phone = only `AudioRecord` VOICE_RECOGNITION 16 kHz; auto = head unit, and if there is no data for 2 s, `MIC_RECORD_END` and a switch to the phone. Log lines prefixed `MIC` (open/close from AA, requests to the head unit, bytes from the head unit once a second, fallback). The phone microphone needs RECORD_AUDIO; to work in the background the service takes the foreground type `connectedDevice|microphone` if the permission is granted.
