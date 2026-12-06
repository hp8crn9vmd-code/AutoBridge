# CarLife 2.0: the MD <-> HU sequence

How the app (MD role, the phone) talks to the head unit (HU role) over CarLife 2.0. Implemented in `android/` (`CarLifeSession.kt`, `Handshake.kt`, `Protocol.kt`). Based on observations of a real Honda Vezel 2024 head unit and on the open sources listed in [carlife-protocol.md](carlife-protocol.md). Framing is unchanged from version 1.0: outer `[chan u32 BE][8+len u32 BE]`, CMD 8 bytes `[len u16][reserved u16=0][type u32]`, video 12 bytes `[len u32][time u32][type u32]`.

Observed on the Honda Vezel head unit: it sends `HU_PROTOCOL_VERSION {2.0}` twice, then `CARLIFE_DATA_SUBSCRIBE`, and stays silent while the MD has sent nothing but MATCH. This head unit does not send `HU_AUTHEN_REQUEST`, and the channel is not encrypted (`HU_FEATURE_CONFIG_RESPONSE` does not announce `CONTENT_ENCRYPTION`).

The VW Tharu XR 2026 sends `HU_AUTHEN_REQUEST` and splits messages differently: the inner header (8 bytes) and the body come in separate outer frames (`00 00 00 01 00 00 00 08` + `00 04 00 64 00 01 80 01`, then `00 00 00 01 00 00 00 04` + `08 02 10 01`). `InnerAssembler` holds a frame that is exactly one header with declared len > 0 and appends the following frames of the same channel up to the declared len (cmd channel: 8-byte header, data channels: 12; a declared len > 1 MB for cmd or > `MAX_RX_LEN` (1 MiB) for data is not held). Messages that arrive whole in one frame pass through unchanged.

## Sequence

```
HU -> MD  0x18001 HU_PROTOCOL_VERSION {major=2 minor=0}      (a repeat is ignored, no second MATCH)
MD -> HU  0x10002 PROTOCOL_VERSION_MATCH_STATUS {1}           \
MD -> HU  0x1001B FOREGROUND (empty)                           |  one batch, at once,
MD -> HU  0x10018 SCREEN_ON (empty, if the screen is on)       |  nothing awaited from the HU
MD -> HU  0x10004 MD_INFO CarlifeDeviceInfo                    /
MD -> HU  0x10026 MODULE_STATUS, after 500 ms (44 bytes, cnt=7)
HU -> MD  0x18043 CARLIFE_DATA_SUBSCRIBE  `08 01 12 02 08 00`
MD -> HU  0x10044 CARLIFE_DATA_SUBSCRIBE_DONE  `08 01 12 04 08 00 10 01`
HU -> MD  0x18003 HU_INFO                 (store and log, no reply)
HU -> MD  0x18027 STATISTIC_INFO
MD -> HU  0x1004B MD_AUTHEN_RESULT {true}   `08 01`
MD -> HU  0x10051 MD_FEATURE_CONFIG_REQUEST (empty)
MD -> HU  0x10031 CAR_DATA_SUBSCRIBE        (empty)
HU -> MD  0x18048 HU_AUTHEN_REQUEST {randomValue}  (Honda does not send it; VW Tharu does)
MD -> HU  0x10049 MD_AUTHEN_RESPONSE {encryptValue}  (immediate reply: RSA signature with Baidu's private key, Base64; the "2.0;" branch is an md5 code, see below)
HU -> MD  0x1804A HU_AUTHEN_RESULT                 (log)
HU -> MD  0x18052 HU_FEATURE_CONFIG_RESPONSE       (log all keys; CONTENT_ENCRYPTION=1 -> experimental RSA/AES negotiation)
HU -> MD  0x18045/0x18046 SUBSCRIBE_START/STOP     (log, no data sent)
HU -> MD  0x18007 VIDEO_ENCODER_INIT {w,h,fps}
MD -> HU  0x10008 VIDEO_ENCODER_INIT_DONE {w,h,fps}  (encoder size in steps by the head-unit width)
MD -> HU  0x1001B FOREGROUND
HU -> MD  0x18009 VIDEO_ENCODER_START  -> only here does the encoder start
MD -> HU  VIDEO [len][time=unix-sec][0x20001] + H.264 Annex-B; keepalive when idle: 0x20001 len=0
```

Before START the MD is silent on the VIDEO channel (no 0x20002). The order inside the start batch after MATCH and the reply to STATISTIC_INFO are fixed in `Handshake.startBatch` / `Handshake.onStatisticInfo` and covered by tests.

## Codes

| Code | Name | Dir. | Body |
|---|---|---|---|
| 0x18001 | HU_PROTOCOL_VERSION | HU->MD | `08 major 10 minor` (a repeat is ignored) |
| 0x10002 | PROTOCOL_VERSION_MATCH_STATUS | MD->HU | `08 01` |
| 0x1001B | FOREGROUND | MD->HU | empty |
| 0x10018 | SCREEN_ON | MD->HU | empty |
| 0x10004 | MD_INFO | MD->HU | CarlifeDeviceInfo |
| 0x10026 | MODULE_STATUS | MD->HU | CarlifeModuleStatusList; 500 ms after MATCH |
| 0x18043 | CARLIFE_DATA_SUBSCRIBE | HU->MD | CarlifeSubscribeMobileCarLifeInfoList |
| 0x10044 | CARLIFE_DATA_SUBSCRIBE_DONE | MD->HU | the same, + supportFlag |
| 0x18045 / 0x18046 | SUBSCRIBE_START / STOP | HU->MD | list of moduleID (we only log) |
| 0x18003 | HU_INFO | HU->MD | CarlifeDeviceInfo (HU) |
| 0x18027 | STATISTIC_INFO | HU->MD | CarlifeStatisticsInfo |
| 0x1004B | MD_AUTHEN_RESULT | MD->HU | `08 01` |
| 0x10051 | MD_FEATURE_CONFIG_REQUEST | MD->HU | empty |
| 0x10031 | CAR_DATA_SUBSCRIBE | MD->HU | empty |
| 0x18048 | HU_AUTHEN_REQUEST | HU->MD | randomValue (string); Honda does not send it, VW Tharu does |
| 0x10049 | MD_AUTHEN_RESPONSE | MD->HU | encryptValue (string): Base64 of the signature of `versionVerify(randomValue)` |
| 0x1804A | HU_AUTHEN_RESULT | HU->MD | authenResult (bool) |
| 0x18052 | HU_FEATURE_CONFIG_RESPONSE | HU->MD | CarlifeFeatureConfigList |
| 0x18007 | VIDEO_ENCODER_INIT | HU->MD | `{w,h,fps}` |
| 0x10008 | VIDEO_ENCODER_INIT_DONE | MD->HU | `{w,h,fps}` |
| 0x18009 | VIDEO_ENCODER_START | HU->MD | empty |
| 0x1800A / 0x1800B | PAUSE / RESET | HU->MD | empty |
| 0x1800C / 0x1000D | FRAME_RATE_CHANGE / _DONE | HU<->MD | `{fps}`, 3..30 allowed |
| 0x20001 | VIDEO_DATA / keepalive (len=0) | MD->HU | H.264 |
| 0x20002 | VIDEO_HEARTBEAT | MD->HU | none; sent only while "mobile pausing", we do not use it |
| 0x18056 / 0x10057 | VIDEO_ENCODER_JPEG / ACK | HU<->MD | empty ACK (we ACK, but still send H.264) |
| 0x18079 / 0x10080 | REQUEST / RESPONSE_MD_THEME_STATE | HU<->MD | `{themeModes}`: 0 light, 1 dark, 2 auto |

Other CMD channel codes: [carlife-protocol.md](carlife-protocol.md), §3.

## MD_INFO (CarlifeDeviceInfo)

Fields: os="Android", board, bootloader, brand, cpu_abi(2), device, display, fingerprint, hardware, host, cid=Build.ID, manufacturer, model, product, serial="unknown", codename, incremental, release=Build.VERSION.RELEASE, btaddress="unknown", carlifeversion (a constant in the app), carlifeType=1.

SDK: with `SDK_INT >= 33` we send `sdk="29"`, `sdk_int=29`. Android 16 / SDK 36 falls into this case. Otherwise the real values.

## MODULE_STATUS

For a head unit with major >= 2: `cnt=7`, pairs (moduleID, statusID) = (1,0)(2,0)(3,0)(4,0)(6,0)(8,0)(9,0). Body of 44 bytes: `08 07 12 04 08 01 10 00 ...`. For major < 2 only five pairs.

## Video size

Not "what the head unit asks for", but steps by the head-unit width. For major 2 (this is not a "new head unit", no wide): width < 800 -> 768x432; < 1024 -> 848x480; < 1280 -> 1024x576; otherwise 1280x720. "New head unit" = major 4 or 3.2: wide at w/h >= 2.3 gives 1024x384 / 1280x480 / 1920x720, and >= 1920 without wide gives 1920x1080. fps in INIT_DONE = fps from INIT (if 1..60), otherwise 30. The `force720` switch gives 1280x720. The layer of user/server resolutions is not reproduced.

## Not implemented

- MD_AUTHEN_RESPONSE for the `randomValue = "2.0;<rnd>"` branch (Baidu's native `EncryptionUtils.getVerifyCode`): `encryptValue = md5hex("CARLIFE" + brand + model + sdk + <rnd>)`, lower-case hex, brand/model/sdk from the MD_INFO we sent, `<rnd>` is the second part of `split(";")`. Sent by the Honda CR-V 2026 head unit (China, `honda_3ya`, CarLife HU v2.3.4); `<rnd>` there is a date like `2026-10-14-12-01-33`; without a reply the head unit says "device not authorised" and drops USB every ~40 s. An ordinary `randomValue` is signed as in Baidu 8.6.7, see above.
- Channel encryption: the tested head unit does not announce it. If `HU_FEATURE_CONFIG_RESPONSE` contains CONTENT_ENCRYPTION=1, the experimental `CarLifeContentCrypto` negotiates the chain 0x1006A..0x1006E (RSA public key -> AES key -> ENCRYPT_READY, described in carlife-protocol.md, §8) on a fresh single-stream session or a fresh TCP6 session before non-CMD payloads. Nonempty message bodies are encrypted, headers remain clear. Keys are per session; timeout/invalid ciphertext closes the session without plaintext fallback. TCP6 uses a conservative pre-media gate and waits for encrypted video INIT before releasing media. Real wireless interoperability is experimental. Real head-unit acceptance is not yet verified; the legacy cipher is not authenticated encryption.
- Subscription data (turn-by-turn, music): DONE reports supportFlag=true for moduleID 0 and 2, but no data is sent after SUBSCRIBE_START.
- JPEG video mode is not supported; we send H.264 only.
