# The Baidu CarLife protocol (wired Android / AOA)

The spec was compiled from open CarLife sources (listed below) and from observing a real head unit. The first part
(sections 1-10) was derived by reading the code of open repositories (protocol version 1.0); for what the head unit
actually does with CarLife 2.0, see [carlife-v2-handshake.md](carlife-v2-handshake.md).

## 0. How to read

Marks on statements:

- **[C]** confirmed by code (a path:line reference next to it).
- **[G]** a guess, an inference from indirect signs or outside knowledge; no direct confirmation in the code.

Path aliases (the repositories are public on GitHub):

| Alias | Path |
|---|---|
| `HUJ` | [milesking/apollo-DuerOS](https://github.com/milesking/apollo-DuerOS), `CarLife-Android-Vehicle/src/com/baidu/carlifevehicle` (Baidu's HU app, Java, HU role) |
| `HUC` | same repo, `CarLife-Vehicle-Lib/LibSource` (the HU C++ library) |
| `PB` | `HUC/protobuf/proto` (all `.proto`, proto2) |
| `DOC` | same repo, `CarLife-Vehicle-Lib/CarLifeVehicleLib动态链接库使用说明.docx` (API description) |
| `MDL` | [Doris-duo/CarLife-MD-Lib](https://github.com/Doris-duo/CarLife-MD-Lib), `LibSource` |
| `CP` | [aa112901/CarProjection](https://github.com/aa112901/CarProjection), `app/src/main/java/com/projection/car` (an MD client without root, works over AOA) |

What the sources are and what they really contain:

- `HUJ` and `HUC`: the **HU** side implementation. It is protocol version 1.0 (`PROTOCOL_VERSION_MAJOR=1`, `MINOR=0`,
  `HUJ/CommonParams.java:79-82`), from 2015-2017.
- `MDL`: a port of `HUC` for the MD. It differs from `HUC` only in four added functions for sending MD→HU data over the
  video/media/vr/tts channels (`MDL/core/CTranRecvPackageProcess.cpp:3184-3279`, plus declarations in
  `MDL/include/CConnectManager.h` and `CTranRecvPackageProcess.h`). There are no functions for sending CMD messages from
  the MD. As a reference for MD logic the library is useless. [C]
- `CP`: the only working open MD implementation over AOA. It is shallow: it answers 5 messages and ignores the rest. [C]
  (`CP/MsgProcess.java:444-575`)
- `icar`: the directory holds only `README.md` and pictures, no protocol sources. README: "Carlife 8.4.2"; it uses the
  real CarLife app on the phone ("参考MultiService服务获取Carlife状态和触摸事件", "系统权限基于Shizuku",
  "音频同步使用蓝牙传输车机"). So icar does not implement the protocol but rides on Baidu's original app. It gives nothing
  for the spec; it indirectly confirms that in real head units audio may go over Bluetooth rather than USB (see §7.4).
  [C] README of the repository [yenole/icar](https://github.com/yenole/icar).
- Android Auto (aasdk, headunit-revived) has nothing to do with CarLife, see [aa-headunit.md](aa-headunit.md).

Application messages are encoded everywhere with Protocol Buffers **proto2** (almost all fields in the `.proto` are
`required`).

---

## 1. AOA (USB Accessory)

The HU role = USB host (in our test, a PC). The phone (MD) is switched into accessory mode.

### 1.1 Identification strings [C]

`HUJ/connect/AOAHostSetup.java:71-76`:

| index (wIndex) | Field | Value |
|---|---|---|
| 0 | manufacturer | `Baidu` |
| 1 | model | `CarLife` |
| 2 | description | `Baidu CarLife` |
| 3 | version | `1.0.0` |
| 4 | URI | `http://carlife.baidu.com/` |
| 5 | serial | `0720SerialNo.` |

The strings are sent as `String.getBytes()`, **without a terminating NUL** (`AOAHostSetup.java:511-538`). Length =
wLength. [C]

The CarProjection MD client matches the accessory filter `manufacturer="Baidu" model="CarLife" version="1.0.0"`
(`CP/../res/xml/accessory_filter.xml:4-7`, wired in `AndroidManifest.xml` through `USB_ACCESSORY_ATTACHED`). [C] So our
MD app must declare the same filter (better only manufacturer+model, so as not to depend on the version). Which strings
a real Honda head unit sends is unknown [G]: logically the same, since CarProjection works with real head units.

### 1.2 HU request order [C]

All requests go as vendor control transfers on EP0 with timeout 0 (infinite) (`AOAHostSetup.java:425-439`, `TIME_OUT=0`
at :64).

| Step | Request | bmRequestType | bRequest | wValue | wIndex | Data | Source |
|---|---|---|---|---|---|---|---|
| 1 | GET_PROTOCOL | `0xC0` (IN\|VENDOR) | 51 | 0 | 0 | read 2 bytes, version LE: `buf[1]<<8 \| buf[0]`; 1 or 2 allowed, otherwise refuse | :495-509, :66 |
| 2 | SEND_IDENT x6 | `0x40` (OUT\|VENDOR) | 52 | 0 | 0..5 | a string (table 1.1) | :511-538, :67 |
| 3 | START_ACCESSORY | `0x40` | 53 | 0 | 0 | none | :540-547, :68 |

Other:

- `AOA_AUDIO_SUPPORT = 58` is declared (:69) but **never called**. HID requests (54-57) are absent. There is no audio
  over AOA audio. [C]
- Before that the HU skips devices: Apple (VID `0x05AC`) and devices with a single mass-storage interface (class 8,
  subclass 6, protocol 80) (`AOAHostSetup.java:203-219`, `HUJ/util/CarlifeUtil.java:54-58,390-407`). [C]
- If the device is already in accessory mode (see 1.3), steps 1-3 are skipped (`AOAHostSetup.java:249-296`).
- After `START_ACCESSORY` the phone re-enumerates. The HU scans the USB list every second
  (`AOAConnectManager.java:39,225-229`), at most 10 switch attempts and 5 empty scans after switching
  (`AOAHostSetup.java:103-104,146-158,256-262`). [C]

### 1.3 VID/PID after switching [C]

`AOAHostSetup.java:47-55,441-472`: the HU considers the device in accessory mode if VID = `0x18D1` and PID is one of
`0x2D00` (accessory), `0x2D01` (accessory+adb), `0x2D02` (audio), `0x2D03` (audio+adb), `0x2D04` (accessory+audio),
`0x2D05` (accessory+audio+adb). The `PID_ACCESSORY = 0x2D05` constant is declared but not used in the logic.

In our test we expect `18D1:2D00` or `18D1:2D01` (a phone with ADB on). [G] from the AOA spec, not from the code.

### 1.4 Interface, endpoints, buffers

- The HU takes the interface `getInterface(0)`, `claimInterface(force=true)` (`AOAHostSetup.java:239-241`). [C]
- It takes endpoints **by index**: `getEndpoint(0)` = IN, `getEndpoint(1)` = OUT (:62-63,272-273). The address
  constants `0x81` / `0x02` are declared (:60-61) but unused. [C] With pyusb, find endpoints by direction
  (`usb.util.endpoint_direction`), not by index. [G]
- All transfers are bulk. The chunk size is **16 KiB**: `AOA_MAX_BUFFER_BYTES = 16*1024` (:98); both reads and writes
  longer than 16 KiB are cut into 16 KiB chunks (:327-350, :378-397). [C]
- The HU writes the channel header (8 bytes, see §2) **in a separate bulk transfer**, then the body in separate one(s)
  (`bulkTransferOut(head,8,msg,len)`: two consecutive writes, :413-423). Reading likewise: first exactly 8 bytes, then
  the body (`AOAConnectManager.java:266-290`). [C]
- The maximum of one channel message: `AOA_MAX_BYTES = 64 MiB`, the minimum 8 (`AOAConnectManager.java:45,277`). [C]
- [G] Why this matters: on an Android device a read of the accessory fd returns data at USB transfer boundaries; the
  remainder of a transfer that did not fit the buffer is lost (the `f_accessory` kernel driver, `BULK_BUFFER_SIZE=16384`;
  not in the open CarLife sources, this is outside knowledge). The CarProjection MD client does `read(8)` then
  `read(msgLen)` (`CP/MsgProcess.java:447-455`) and works only if the HU sends the header and the body in separate
  transfers. So a fake HU **must** send the 8-byte outer header in a separate bulk write and the body after it in a
  separate write (up to 16384 bytes per write). For an MD app: read in a loop until the needed number of bytes.

---

## 2. Channel multiplexing over one bulk pair

### 2.1 Outer header (USB/AOA only) [C]

Every message of any channel in both directions is preceded by 8 bytes, big-endian:

```
 0       4       8
 +-------+-------+----------------------------+
 | chan  | len   |  inner message (len bytes) |
 | u32BE | u32BE |                            |
 +-------+-------+----------------------------+
```

- `chan`: the channel id (table 2.2). The HU accepts only 1..6 (`AOAConnectManager.java:277`).
- `len`: the length of the "inner message" (inner header + data), without these 8 bytes. The HU computes
  `lenMsgHead + lenMsgData` (`AOAConnectManager.java:493-495`).
- Evidence: assembly on the HU side `AOAConnectManager.java:341-364,493,505`; parsing on the HU side :266-314; on the MD
  side (CarProjection) `Utils.java:19-22`, `MsgProcess.java:198-201,448-452,612-617`: `head[3]=channel`,
  `intToBytes2(len, head, 4)`.

### 2.2 Channel ids [C]

`HUJ/CommonParams.java:450-455`, `HUC/include/CTranRecvPackageProcess.h:50-57`:

| id | Name | Inner header | Who writes |
|---|---|---|---|
| 1 | CMD | 8 bytes | both |
| 2 | VIDEO | 12 bytes | MD→HU |
| 3 | MEDIA (music) | 12 bytes | MD→HU |
| 4 | TTS (navigation prompts) | 12 bytes | MD→HU |
| 5 | VR (voice) | 12 bytes | MD→HU: answer audio; HU→MD: microphone |
| 6 | TOUCH/CTRL | 8 bytes | HU→MD (except the rare `UI_ACTION_SOUND`) |

### 2.3 Inner headers [C]

The CMD and TOUCH channels (8 bytes) (`HUJ/connect/CarlifeCmdMessage.java:29-99`,
`HUC/core/CTranRecvPackageProcess.cpp:348-420,1591-1621`):

```
0       2       4               8
+-------+-------+---------------+---------------+
| len   | resv  | service type  | data (len B)  |
| u16BE | u16BE | u32BE         |               |
+-------+-------+---------------+---------------+
```

`len` is the length of the protobuf data (at most 32 KiB: `MSG_CMD_MAX_DATA_LEN`, `CommonParams.java:63`; the C++ buffer
is 40 KiB, `CTranRecvPackageProcess.h:30`). `resv` is always 0 (`CarlifeCmdMessage.java:36`; in C++ the bytes are not
initialised, `new u8[]`, in practice 0) [C/G].

The VIDEO/MEDIA/TTS/VR channels (12 bytes):

```
0       4       8       12
+-------+-------+-------+----------------+
| len   | time  | type  | data (len B)   |
| u32BE | u32BE | u32BE |                |
+-------+-------+-------+----------------+
```

`len` is the data length (without the 12 bytes). `time` is a timestamp (see §5). Confirmed on the HU
(`CTranRecvPackageProcess.cpp:348-420`, `HUJ/util/DecodeUtil.java:296-320`, `PackageHeadAnalyseModule.java:75-97`) and on
the MD (`CP/Utils.java:144-166`).

So on the wire for the VIDEO channel: `[00 00 00 02][outerLen u32]` + `[dataLen u32][ts u32][00 02 00 01]` + H.264. For
the CMD channel: `[00 00 00 01][outerLen u32]` + `[dataLen u16][00 00][type u32]` + protobuf.

### 2.4 Difference from TCP/Wi-Fi mode [C]

- In TCP mode there is **no outer header**. Each channel is a separate TCP connection; the stream of inner messages goes
  as is.
- Ports (`HUJ/CommonParams.java:425-437`, `HUC/include/CConnectManager.h:23-44`): the MD listens on 7240 (CMD), 8240
  (VIDEO), 9240 (MEDIA), 9241 (TTS), 9242 (VR), 9340 (TOUCH). For Wi-Fi the HU connects as a client to these phone ports.
  For ADB mode the HU C++ library does `adb forward tcp:7200 tcp:7240` etc. and connects to local 7200, 8200, 9200, 9201,
  9202, 9300.
- In **AOA mode** the Java HU itself brings up local TCP servers on 127.0.0.1:7200/8200/9200/9201/9202/9300
  (`AOAConnectManager.java:133-157`), connects to them as a client on the same ports (`ConnectManager.java:122-131,298-351`)
  and "pumps" bytes between these sockets and USB, adding/removing the outer header. The inner messages are identical to
  TCP mode. What matters for us: USB has the outer header, inside everything is as in TCP. We do not need the ports.
- "Connection complete" for the HU = 6 sockets up (`TOTAL_SOCKET=6`, `ConnectManager.java:87,469-475`); after that the HU
  sends `HU_PROTOCOL_VERSION` at once. Between opening the accessory and connecting the sockets the HU sleeps 1 s
  (`AOAHostSetup.java:286-291`). [C]

---
## 3. CMD channel messages (channel id 1)

The direction is encoded in the code itself: bit `0x8000` in the low word = HU→MD, no bit = MD→HU. Exception: `GEAR_INFO`
(0x00010029, HU→MD, the bit is not set). [C] from the enumeration in `HUC/include/CTranRecvPackageProcess.h:63-165` and
`HUJ/CommonParams.java:89-234`.

The "proto" column follows `PB/*.proto`; "empty" = `len=0`, no data.

| Code | Name | proto | Dir. | Note |
|---|---|---|---|---|
| 0x00018001 | HU_PROTOCOL_VERSION | CarlifeProtocolVersion{majorVersion,minorVersion} | HU→MD | HU sends `{1,0}` first (`CarlifeProtocolVersionInfoManager.java:51-57,79-92`) |
| 0x00010002 | PROTOCOL_VERSION_MATCH_STATUS | CarlifeProtocolVersionMatchStatus{matchStatus} | MD→HU | 1=match, 2=not match (`CommonParams.java:82-83`) |
| 0x00018003 | HU_INFO | CarlifeDeviceInfo | HU→MD | the HU's Build.* fields (`CarlifeDeviceInfoManager.java:51-94`) |
| 0x00010004 | MD_INFO | CarlifeDeviceInfo | MD→HU | HU only stores it; checks `sdk_int >= 21` for AOA (`CarlifeActivity.java:502-518`) |
| 0x00018005 | HU_BT_OOB_INFO (C++: HU_BT_PAIR_INFO) | CarlifeBTPairInfo | HU→MD | |
| 0x00010006 | MD_BT_OOB_INFO | CarlifeBTPairInfo | MD→HU | |
| 0x00018007 | VIDEO_ENCODER_INIT | CarlifeVideoEncoderInfo{width,height,frameRate} | HU→MD | |
| 0x00010008 | VIDEO_ENCODER_INIT_DONE | CarlifeVideoEncoderInfo | MD→HU | the real encoder size |
| 0x00018009 | VIDEO_ENCODER_START | empty | HU→MD | |
| 0x0001800A | VIDEO_ENCODER_PAUSE | empty | HU→MD | HU sends it in `onPause` (`CarlifeActivity.java:285`) |
| 0x0001800B | VIDEO_ENCODER_RESET | empty | HU→MD | unused in the Java HU |
| 0x0001800C | VIDEO_ENCODER_FRAME_RATE_CHANGE | CarlifeVideoFrameRate{frameRate} | HU→MD | adaptive fps (`DecodeUtil.java:336-345,655-667`) |
| 0x0001000D | VIDEO_ENCODER_FRAME_RATE_CHANGE_DONE | CarlifeVideoFrameRate | MD→HU | the Java HU does not handle it |
| 0x0001800E | PAUSE_MEDIA (obsolete) | empty | HU→MD | |
| 0x0001800F | CAR_VELOCITY | CarlifeCarSpeed | HU→MD | |
| 0x00018010 | CAR_GPS | CarlifeCarGps | HU→MD | |
| 0x00018011 | CAR_GYROSCOPE | CarlifeGyroscope | HU→MD | |
| 0x00018012 | CAR_ACCELERATION | CarlifeAcceleration | HU→MD | |
| 0x00018013 | CAR_OIL | CarlifeOil | HU→MD | |
| 0x00010014 | TELE_STATE_CHANGE_INCOMING | empty | MD→HU | |
| 0x00010015 | TELE_STATE_CHANGE_OUTGOING | empty | MD→HU | |
| 0x00010016 | TELE_STATE_CHANGE_IDLE | empty | MD→HU | |
| 0x00010017 | TELE_STATE_CHANGE_INCALLING | empty | MD→HU | |
| 0x00010018 | SCREEN_ON | empty | MD→HU | |
| 0x00010019 | SCREEN_OFF | empty | MD→HU | |
| 0x0001001A | SCREEN_USERPRESENT | empty | MD→HU | |
| 0x0001001B | FOREGROUND | empty | MD→HU | CarProjection sends it right after INIT_DONE (`MsgProcess.java:636-646`) |
| 0x0001001C | BACKGROUND | empty | MD→HU | HU shows a placeholder screen (`CarlifeActivity.java:530-536`) |
| 0x0001801D | LAUNCH_MODE_NORMAL | empty | HU→MD | |
| 0x0001801E | LAUNCH_MODE_PHONE | empty | HU→MD | |
| 0x0001801F | LAUNCH_MODE_MAP | empty | HU→MD | |
| 0x00018020 | LAUNCH_MODE_MUSIC | empty | HU→MD | |
| 0x00010021 | GO_TO_DESKTOP | empty | MD→HU | |
| 0x00010022 | MIC_RECORD_WAKEUP_START | empty | MD→HU | |
| 0x00010023 | MIC_RECORD_END | empty | MD→HU | |
| 0x00010024 | MIC_RECORD_RECOG_START | empty | MD→HU | |
| 0x00018025 | GO_TO_FOREGROUND | empty | HU→MD | `CarlifeUtil.java:295-301` |
| 0x00010026 | MODULE_STATUS | CarlifeModuleStatusList{cnt, repeated CarlifeModuleStatus{moduleID,statusID}} | MD→HU | see 4.9 |
| 0x00018027 | STATISTIC_INFO | CarlifeStatisticsInfo | HU→MD | |
| 0x00018028 | MODULE_CONTROL | CarlifeModuleStatus{moduleID,statusID} | HU→MD | |
| 0x00010029 | GEAR_INFO | CarlifeGearInfo{gear} | HU→MD | C++ only |
| 0x00010030 | NAVI_NEXT_TURN_INFO | CarlifeNaviNextTurnInfo | MD→HU | |
| 0x00010031 | CAR_DATA_SUBSCRIBE (Java: _REQ) | CarlifeVehicleInfoList | MD→HU | |
| 0x00010032 (C++) / 0x00018032 (Java) | CAR_DATA_SUBSCRIBE_DONE / _RSP | CarlifeVehicleInfoList | HU→MD | **code mismatch** between `HUC/.../CTranRecvPackageProcess.h:125` and `HUJ/CommonParams.java:210`; [C] both values are in the code; which one a real MD expects is unknown |
| 0x00010033 | CAR_DATA_START_REQ (C++: SUBSCRIBE_START) | CarlifeVehicleInfoList (Java parses it as a single CarlifeVehicleInfo) | MD→HU | |
| 0x00010034 | CAR_DATA_STOP_REQ (C++: SUBSCRIBE_STOP) | same | MD→HU | |
| 0x00010035 | MEDIA_INFO | CarlifeMediaInfo | MD→HU | |
| 0x00010036 | MEDIA_PROGRESS_BAR | CarlifeMediaProgressBar{progressBar} | MD→HU | |
| 0x00010037 | CONNECT_EXCEPTION | CarlifeConnectException{exceptionType} | MD→HU | |
| 0x00010038 | REQUEST_GO_TO_FOREGROUND | empty | MD→HU | HU answers `GO_TO_FOREGROUND` |
| 0x00010039 | UI_ACTION_SOUND | empty | MD→HU | |
| 0x00010040 | BT_HFP_REQUEST | CarlifeBTHfpRequest | MD→HU | |
| 0x00018041 | BT_HFP_INDICATION | CarlifeBTHfpIndication | HU→MD | |
| 0x00018042 | BT_HFP_CONNECTION | CarlifeBTHfpConnection | HU→MD | |
| 0x00018043 | CARLIFE_DATA_SUBSCRIBE | CarlifeSubscribeMobileCarLifeInfoList | HU→MD | C++ only |
| 0x00010044 | CARLIFE_DATA_SUBSCRIBE_DONE | same | MD→HU | C++ only |
| 0x00018045 | CARLIFE_DATA_SUBSCRIBE_START | same | HU→MD | C++ only |
| 0x00018046 | CARLIFE_DATA_SUBSCRIBE_STOP | same | HU→MD | C++ only |
| 0x00010047 | NAVI_ASSITANTGUIDE_INFO | CarlifeNaviAssitantGuideInfo | MD→HU | C++ only |
| 0x00018048 | HU_AUTHEN_REQUEST | CarlifeAuthenRequest{randomValue:string} | HU→MD | see 4.3 |
| 0x00010049 | MD_AUTHEN_RESPONSE | CarlifeAuthenResponse{encryptValue:string} | MD→HU | |
| 0x0001804A | HU_AUTHEN_RESULT | CarlifeAuthenResult{authenResult:bool} | HU→MD | |
| 0x0001004B | MD_AUTHEN_RESULT | CarlifeAuthenResult{authenResult:bool} | MD→HU | C++ comments wrongly say "0x0001804B"; the code and Java have 0x0001004B (DOC, changelog: "修复MSG_CMD_MD_AUTHEN_RESULT消息的错误定义") |
| 0x0001004C | GO_TO_FOREGROUND_RESPONSE | empty | MD→HU | MD sends it if it did not come to the foreground within 5 s (DOC) |
| 0x0001004D | START_BT_AUTOPAIR_REQUEST | CarlifeBTStartPairReq | MD→HU | |
| 0x0001804E | BT_HFP_RESPONSE | CarlifeBTHfpResponse | HU→MD | |
| 0x0001004F | BT_HFP_STATUS_REQUEST | CarlifeBTHfpStatusRequest{type} | MD→HU | mostly a request for the head-unit microphone state (DOC) |
| 0x00018050 | BT_HFP_STATUS_RESPONSE | CarlifeBTHfpStatusResponse | HU→MD | |
| 0x00010051 | MD_FEATURE_CONFIG_REQUEST | empty | MD→HU | |
| 0x00018052 | HU_FEATURE_CONFIG_RESPONSE | CarlifeFeatureConfigList{cnt, repeated {key:string, value:int32}} | HU→MD | |
| 0x00018053 | BT_START_IDENTIFY_REQ | CarlifeBTStartIdentifyReq | HU→MD | |
| 0x00010054 | BT_IDENTIFY_RESULT_IND | CarlifeBTIdentifyResultInd | MD→HU | |
| 0x00018055 | ERROR_CODE | CarlifeErrorCode{errorCode:string} | HU→MD | |
| 0x00018056 | VIDEO_ENCODER_JPEG | empty | HU→MD | "send JPEG instead of H.264" (DOC) |
| 0x00010057 | VIDEO_ENCODER_JPEG_ACK | empty | MD→HU | |
| 0x00010058 | BT_HFP_CALL_STATUS_COVER | CarlifeBTHfpCallStatusCover{state,phoneNum,name} | MD→HU | Java only, "deprecated" in C++ |
| 0x00010059 | MD_EXIT | empty | MD→HU | HU treats the connection as closed (`CarlifeActivity.java:855-857`) |
| 0x0001006A | MD_RSA_PUBLIC_KEY_REQUEST | empty | MD→HU | Java only, §8 |
| 0x0001806B | HU_RSA_PUBLIC_KEY_RESPONSE | CarlifeHuRsaPublicKeyResponse{rsaPublicKey:string} | HU→MD | |
| 0x0001006C | MD_AES_KEY_SEND_REQUEST | CarlifeMdAesKeyRequest{aesKey:string} | MD→HU | |
| 0x0001806D | HU_AES_REC_RESPONSE | empty | HU→MD | |
| 0x0001006E | MD_ENCRYPT_READY | empty | MD→HU | |

Table sources: names and codes `HUJ/CommonParams.java:89-234`, the C++ enumeration
`HUC/include/CTranRecvPackageProcess.h:63-165`, directions from the send functions
`HUC/core/CTranRecvPackageProcess.cpp:1630-3131` and the receive handlers `:420-878,971-1590`. The `.proto` files for
Java-only messages (`HuRsaPublicKeyResponse`, `MdAesKeyRequest`, `BTHfpCallStatusCover`) exist only as generated Java
(apollo-DuerOS, `CarLife-Android-Vehicle/src/com/baidu/carlife/protobuf/*.java`, descriptors inside). Their schemas:
`rsaPublicKey = 1 (required string)`, `aesKey = 1 (required string)`, `state = 1 (int32), phoneNum = 2 (string),
name = 3 (string)` (all required). [C]

Key bodies for the minimum (all fields proto2 varint/string):

- `CarlifeProtocolVersion`: `08 <major> 10 <minor>`; for {1,0}: `08 01 10 00`.
- `CarlifeProtocolVersionMatchStatus`: `08 <status>`; match = `08 01`.
- `CarlifeVideoEncoderInfo`: `08 <width> 10 <height> 18 <frameRate>` (varint). 1280x720, fps 0: `08 80 0A 10 D0 05 18 00`.
- `CarlifeAuthenResult`: `08 01` (true).
- `CarlifeTouchAction`: `08 <action> 10 <x> 18 <y>`.
- `CarlifeCarHardKeyCode`: `08 <keycode>`.
- `CarlifeMusicInit` / `CarlifeTTSInit`: `08 <sampleRate> 10 <channelConfig> 18 <sampleFormat>`.
- `CarlifeStatisticsInfo`: cuid(1,string), versionName(2,string), versionCode(3,int32), channel(4,string),
  connectCount(5,int32), connectSuccessCount(6,int32), connectTime(7,int32), crashLog(8,optional string).
- `CarlifeDeviceInfo` (23 fields, all optional): os(1), board(2), bootloader(3), brand(4), cpu_abi(5), cpu_abi2(6),
  device(7), display(8), fingerprint(9), hardware(10), host(11), cid(12), manufacturer(13), model(14), product(15),
  serial(16), codename(17), incremental(18), release(19), sdk(20, string), sdk_int(21, int32), token(22), btaddress(23).
- Full examples: see §9.

---

## 4. Handshake step by step

The sequence is taken from the Java HU (`CarlifeActivity.java`), the C++ tester (`HUC/CarLifeLibTest.cpp`) and the
CarProjection MD client. There are no sources of what Baidu's real MD does; its behaviour is fixed only by the messages
of it that the HU handles.

### 4.1 Starting point

1. The HU does the AOA switch (§1), opens 6 local sockets, sleeps 1 s, connects them (§2.4). [C]
2. The HU sends `HU_PROTOCOL_VERSION` **first**. Even the C++ tester sends it first in every scenario: "it is necessary
   to send MSG_CMD_HU_PROTOCOL_VERSION (0x00018001) message" (`HUC/CarLifeLibTest.cpp:253-293`). [C] The condition in
   Java: for the AOA connection type (`!= USBMUXD`) (`CarlifeActivity.java:341-346`).

### 4.2 Protocol version

- HU→MD `HU_PROTOCOL_VERSION {major=1, minor=0}`.
- MD→HU `PROTOCOL_VERSION_MATCH_STATUS {matchStatus}`. 1 = matched, 2 = not. CarProjection answers 1 unconditionally
  (`MsgProcess.java:466-473`). [C]
- If the HU got anything but 1, it drops the connection (`CarlifeActivity.java:465-470`). [C]
- There is **no** `MD_PROTOCOL_VERSION` message in the code: the HU does not learn the MD version. [C]

### 4.3 Authentication (AUTHEN)

What the sources have:

- **HU API**: `cmdHuAuthenRequest(randomValue)` → 0x00018048; `cmdHuAuthenResult(bool)` → 0x0001804A; receiving
  0x00010049 and 0x0001004B (`HUC/core/CTranRecvPackageProcess.cpp:2542-2610`, `HUC/libwrapper/CCarLifeLib.cpp:530-546`).
  [C]
- **The intended scheme** (DOC, the Command channel section): the HU generates a random string and sends it in
  `HU_AUTHEN_REQUEST`; the MD encrypts it with its **private key** and returns it in `MD_AUTHEN_RESPONSE.encryptValue`;
  the HU checks it (with the public key) and sends `HU_AUTHEN_RESULT`; the MD sends `MD_AUTHEN_RESULT`. After a
  successful "handshake" the MD asks the HU for its features (`MD_FEATURE_CONFIG_REQUEST`, DOC:
  "双方握手认证通过后，手机端会发送该消息来请求车机端的功能定制项"). The algorithm, key format and string encoding are not
  shown in the code. [C from DOC; details G]
- **Baidu's Java HU (`HUJ`) does not implement authentication**: `HU_AUTHEN_REQUEST`, `MD_AUTHEN_RESPONSE`,
  `HU_AUTHEN_RESULT`, `MD_AUTHEN_RESULT` appear only in `CommonParams.java` (grep over `HUJ`). Neither sending nor
  handling. [C]
- **The C++ tester**: the `cmdHuAuthenRequest(&authenRequest)` call is commented out, `randomValue = "CarLife_1.0.0"`
  (`HUC/CarLifeLibTest.cpp:130,264-266`); the reply handler only prints `encryptValue` (:738-741). [C]
- **CarProjection (MD)**: `HU_AUTHEN_REQUEST` is not handled at all (the `switch` over CMD types has no such case,
  `MsgProcess.java:465-545`), `MD_AUTHEN_RESPONSE` is not sent. The only thing present: right after `STATISTIC_INFO` the
  MD sends `MD_AUTHEN_RESULT {result=true}` (`MsgProcess.java:524-541`; its local `.proto` names the field `result`,
  number 1, type bool, wire-compatible with `authenResult`,
  `CarProjection/app/src/main/proto/CarlifeAuthenResultProto.proto`). This gives a working connection with real head
  units, judging by the project's purpose. [C about the code, G about "working"]
- **icar**: no sources.
- **Baidu CarLife 8.6.7 (MD)** answers with a signature
  (`com.baidu.carlife.authorization.PrivateKeyManager.encryptContentProcess`, the `PRIVATE_KEY` key built into the app):
  `randomValue` goes through `versionVerify` (the suffix after the first `_` is compared with the app version "8.6.7"
  component by component: newer or of a different length -> `<string without the suffix>_00.00.00`, otherwise the
  string as is), the result is encrypted with the **private key** (`RSA/ECB/PKCS1Padding`, `Cipher.ENCRYPT_MODE`) and
  goes as Base64 NO_WRAP into `MD_AUTHEN_RESPONSE.encryptValue`. For `"txGaIEnzYVCaFOEArS9O_0"` the string
  `"txGaIEnzYVCaFOEArS9O_00.00.00"` is signed. If `randomValue.split(";")` gives >= 2 parts and the first is `"2.0"`,
  the native `EncryptionUtils.getVerifyCode(ctx, brand + model + sdk + <second part>)` is used (brand/model/sdk from
  MD_INFO, `CarlifeDeviceInfoManager.java:174`). In `libencryption.so` it checks the APK signature against
  `APP_SIGNATURE_CARLIFE` (returns null for a foreign one) and returns `md5hex("CARLIFE" + str)` in lower case
  (`MD5_HEAD = "CARLIFE"`, the `MD5` class from `md5.cpp`); `getVerifyResult(info, code)` for the HU is the same md5 and
  `strcmp`. Ours is `HuAuth.verifyCode`. [C from the disassembly]
- Conclusion for us: answer `HU_AUTHEN_REQUEST` at once with a Baidu-key signature (`HuAuth` in `Handshake.kt`), as
  Baidu does; `MD_AUTHEN_RESULT{true}` after `STATISTIC_INFO` goes in any case (Baidu does the same). If the HU sends no
  `HU_AUTHEN_REQUEST` (Honda Vezel 2024), only `MD_AUTHEN_RESULT{true}` remains, encryption is not enabled. The VW Tharu
  XR 2026 head unit does send `HU_AUTHEN_REQUEST` (`randomValue="txGaIEnzYVCaFOEArS9O_0"`), with the inner header and
  the body in separate outer frames; they are assembled in `InnerAssembler` (`Protocol.kt`). See §10.

### 4.4 Statistics and device information

After `MATCH_STATUS = 1` the HU does, in this order (`CarlifeActivity.java:439-457`):

1. starts the "heartbeat" monitor (4.8);
2. `STATISTIC_INFO` (HU→MD) (`CarlifeUtil.java:303-326`);
3. `HU_INFO` (HU→MD) (`CarlifeDeviceInfoManager.java:108-121`);
4. `VIDEO_ENCODER_INIT` (HU→MD) (see 4.5), **except** when the HU has `CONTENT_ENCRYPTION` on and
   `AES_ENCRYPT_AS_BEGINE=false`: then the HU waits for `MD_ENCRYPT_READY` (§8);
5. starts the decoder, the PCM player, touch;
6. `MODULE_CONTROL {moduleID=5 (CONNECT), statusID=2 (AOA)}` (`ConnectManager.java:659-671`, `ModuleStatusModel.java:43`).

The MD sends `MD_INFO` on its own initiative; CarProjection sends it in reply to `HU_INFO` (`MsgProcess.java:474-495`).
The HU only stores `MD_INFO` and checks `sdk_int >= LOLLIPOP`; otherwise after 2 s it shows "AOA not supported"
(`CarlifeActivity.java:502-518`). So `MD_INFO` must carry `sdk_int >= 21`. [C]

### 4.5 Video: INIT / INIT_DONE / START

- HU→MD `VIDEO_ENCODER_INIT {width, height, frameRate}`. The Java HU: `width/height` = the size of its SurfaceView in
  pixels, `frameRate = 0` ("if 0, means no limit to frame rate", `CarlifeUtil.java:233-248`; called at
  `CarlifeActivity.java:447`). The C++ tester: 768x480@30 (`CarLifeLibTest.cpp:120`). [C]
- MD→HU `VIDEO_ENCODER_INIT_DONE {width, height, frameRate}`: the **real** size the MD will encode at. The HU uses
  **these** values to initialise MediaCodec and as the "phone container" for mapping touch coordinates
  (`CarlifeActivity.java:472-494`). So the MD may answer with another resolution (for example, one fitted to the aspect
  ratio). CarProjection echoes the received `msgdata` (`MsgProcess.java:515`; the `builder` formed before it is unused).
  [C]
- The HU after INIT_DONE: `initDecoder(surface, w, h)`; sends `VIDEO_ENCODER_START`; sends `LAUNCH_MODE_*`
  (`CarlifeActivity.java:486-497`). [C]
- The MD starts sending video after `VIDEO_ENCODER_START`. On `START` CarProjection first sends `MEDIA_INIT` (48000/2/16),
  then starts MediaProjection+MediaCodec (`MsgProcess.java:651-670`). [C]
- In `onResume` the HU sends `VIDEO_ENCODER_START` without a preceding `INIT` (`CarlifeActivity.java:231-233`); in
  `onPause` — `VIDEO_ENCODER_PAUSE` (:285). The MD must survive repeated `START`/`PAUSE`. [C]

### 4.6 Foreground / background

- MD→HU `FOREGROUND` (empty): if the decoder is ready, the HU shows video after 2 s (`CarlifeActivity.java:537-542`).
  CarProjection sends it right after `INIT_DONE` (`MsgProcess.java:636-646`).
- MD→HU `BACKGROUND`: the HU shows a placeholder (`CarlifeActivity.java:530-536`).
- The decoder counts as ready after outputting 16 frames (`DecodeUtil.java:555,616`, `mOutputCount >= 16`), after which
  the HU shows the projection screen. [C]

### 4.7 Feature config

- MD→HU `MD_FEATURE_CONFIG_REQUEST` (empty) → HU→MD `HU_FEATURE_CONFIG_RESPONSE {cnt, [key,value]...}`
  (`HUJ/logic/FeatureConfigManager.java:87-138`). If the HU has no entries, it **answers nothing**
  (`getFeatureConfigCount() > 0` at :94). [C]
- Java HU keys (`FeatureConfigManager.java:117-137`, names `CarlifeConfUtil.java:166-188`): `VOICE_WAKEUP`,
  `BLUETOOTH_AUTO_PAIR`, `BLUETOOTH_INTERNAL_UI`, `FOCUS_UI`, `VOICE_MIC` (0 = head-unit microphone, 1 = phone
  microphone, 2 = none), `MEDIA_SAMPLE_RATE` (0 = original, 1 = 48 kHz), `AUDIO_TRANSMISSION_MODE`,
  `CONTENT_ENCRYPTION`, `ENGINE_TYPE`, `INPUT_DISABLE`. Values come from the encrypted config `assets/bdcf` (contents not
  read). [C for keys; values G]
- CarProjection does not send `MD_FEATURE_CONFIG_REQUEST` (not in the code), i.e. it works with the HU's default
  settings. [C]
- A real MD usually sends this request after successful authentication (DOC). [C from DOC]

### 4.8 Heartbeat

- There is no separate CMD heartbeat. The "heartbeat" lives on the VIDEO channel: the MD sends video messages; the HU
  treats a message with `len = 0` as a heartbeat (`DecodeUtil.java:320-323`: "empty package, used for heart beat"), its
  type is `MSG_VIDEO_HEARTBEAT = 0x00020002` (`CommonParams.java:198`, handled at
  `HUC/core/CTranRecvPackageProcess.cpp:746`). [C]
- The HU counts reads of the video socket (`numOfHeartBeat`, `ConnectManager.java:521-528`) once a second; for AOA (not
  Wi-Fi/tether/usbmuxd) it drops the connection after 6 ticks in a row without a read (the timer starts after 5 s, then
  1 s; `ConnectManager.java:585-633`), i.e. about 11 s after the last video read. [C]
- So the MD must send a VIDEO message at least every ~5 s: a frame or an empty `VIDEO_HEARTBEAT`. CarProjection
  deliberately repeats frames (`KEY_REPEAT_PREVIOUS_FRAME_AFTER = 100000 us`, `MediaCodecTool.java:74`) and sends no
  heartbeat. The real MD's period is unknown. [G]
- Disconnect: the HU on `MD_EXIT` and on any read/write error (`ConnectClient.setIsConnected(false)`).

### 4.9 Modules (MODULE_STATUS)

MD→HU `MODULE_STATUS {cnt, [moduleID,statusID]...}` when module states change. Ids
(`HUJ/model/ModuleStatusModel.java:20-48`): PHONE=1 (0 idle, 1 incoming, 2 outgoing), NAVI=2 (0 idle, 1 start, 2 stop),
MUSIC=3 (0 idle, 1 running), VR=4 (0 idle, 1 running), CONNECT=5 (HU→MD, iOS connection type only; the Java HU sends `2`
for AOA), MIC=6 (0 head-unit microphone, 1 phone microphone, 2 not supported). The HU stores the statuses and reacts:
phone — a "call in progress" placeholder, VR — the voice UI. For the minimum the MD may skip `MODULE_STATUS`. [C]

### 4.10 Other

- `STATISTIC_INFO.cuid` is the head-unit id; CarProjection shows it to the user as "VIS ID" (`MsgProcess.java:526-537`).
- `HU_LOG = 0x7FFF0001` exists only locally inside the Java HU (`CommonParams.java:89`) and never goes over the wire.

---
## 5. Video channel (id 2)

### 5.1 Frame format [C]

An MD→HU message: `[outer: 00 00 00 02, len]` + `[dataLen u32][timestamp u32][00 02 00 01]` + data.

- Type: `MSG_VIDEO_DATA = 0x00020001`; heartbeat `0x00020002` with `dataLen = 0`.
- Data: one encoded **H.264 frame, Annex-B, 4-byte start codes** `00 00 00 01`. The HU configures `MediaCodec` for `video/avc` (`DecodeUtil.java:195-197`) and also parses the stream itself.
- Maximum frame: Java HU `1920*1080*3/2 = 3 110 400` bytes (`DecodeUtil.java:26,304-306`); the C++ buffer is 600 KiB (`CTranRecvPackageProcess.h:33`).
- `timestamp`: the Java HU reads it and **ignores** it (`DecodeUtil.java:310-314`). CarProjection puts `(int)System.currentTimeMillis()` (`Utils.java:149,161`); in the C++ MD-Lib it is just a `timeStamp` parameter too. [C]
- Encryption (if enabled): only the data block is encrypted; `dataLen` in the header = ciphertext size (`DecodeUtil.java:354-362`).

### 5.2 SPS/PPS and IDR [C]

Java HU requirements (`DecodeUtil.java:485-520`):

- The first received frame must start with SPS (NAL type 7): checked as `(buf[4] & 0x1F) == 7`. The HU looks for the next two start codes `00 00 00 01` (`findFlag2`, :465-485), i.e. **SPS and PPS back to back at the start of the first frame**, and stores that prefix as `mSpsPps`. If the first frame does not start with SPS, it is silently dropped (`byteCount == 0`, return).
- If something other than IDR follows SPS+PPS, it waits for an IDR later.
- After an internal decoder reset, the HU prepends the stored `mSpsPps` to a frame that starts **directly with IDR** (`(buf[4] & 0x1F) == 5`, `isIFrame`, :455-463; :375-398); frames that are not a "bare IDR" are dropped while in the reset state.
- CarProjection attaches SPS+PPS (BUFFER_FLAG_CODEC_CONFIG) **only to the first keyframe**; later keyframes go without SPS/PPS (`MediaCodecTool.java:97-124`), `I_FRAME_INTERVAL = 1` (s) (:73). Recommendation: do the same (first frame = SPS+PPS+IDR in one message; later IDRs bare). If SPS/PPS is sent with every IDR, such a frame is not recognised as IDR in the reset state and is dropped until the next "bare" IDR. [C from the HU code; the risk conclusion G]

### 5.3 Profile, resolution, fps

- The HU code has **no** limits on profile/level/resolution; `MediaFormat` is created with only width/height from INIT_DONE, no csd is passed (SPS comes from the stream) (`DecodeUtil.java:195-203`). [C]
- CarProjection encodes `COLOR_FormatSurface`, profile not set (`profile=1`, `level=256` are commented out; :77-78), default bitrate 3 000 000, fps 30 (`MainActivity.java:176-177`; in `MediaCodecTool.java:70-72` the arguments are swapped in the code, so the bit rate actually gets "frame" = 3 000 000 and the frame rate gets "bit" = 30). Initial resolution 1280x720 (`MsgProcess.java:106-107`). [C]
- Recommendations [G]: Baseline/Main/High 4:2:0, no B-frames (the Changan branch of the HU sets `disreorder=1`, `DecodeUtil.java:25,198-202`, so reordering in the decoder is on by default), sizes that are multiples of 16, 720p@30.
- fps control: the HU itself lowers the target fps from 30 down to 3 and sends `VIDEO_ENCODER_FRAME_RATE_CHANGE` (`DecodeUtil.java:336-346,636-666`); the MD should change the encoder rate and (per the protocol) answer `FRAME_RATE_CHANGE_DONE`. CarProjection handles neither. [C]

---

## 6. Touch and controls (TOUCH channel, id 6)

8-byte inner header, as on CMD. Direction HU→MD. [C]

### 6.1 Main mode (MSG_TOUCH_ACTION = 0x00068001)

`CarlifeTouchAction {action:int32 = 1, x:int32 = 2, y:int32 = 3, optional pointerx:int32 = 4, optional pointery:int32 = 5}` (`PB/CarlifeTouchActionProto.proto`; fields 4, 5 are in `re/carlife-8.6.7/resources/CarlifeTouchActionProto.proto`).

- `action`: a `MotionEvent` code: 0 = DOWN, 1 = UP, 2 = MOVE (the HU writes `event.getAction()`, `HUJ/touch/TouchListenerManager.java:207-231`; MD side `CP/Utils.java:24-26`, `MsgProcess.java:242-310`). The protocol has multitouch (up to two fingers), see §6.1.1. [C]
- `x`, `y`: **pixels in the coordinate system of the encoded video**, converted from head-unit screen coordinates: `x*phoneW/carW`, `y*phoneH/carH`, where `phoneW/H` = the size from `VIDEO_ENCODER_INIT_DONE`, `carW/H` = the head unit's SurfaceView size (`TouchListenerManager.java:211-212`, :488-494 `CarlifeActivity`). Origin at the top-left corner. [C]
- The mode is enabled by the `TRANSPARENT_SEND_TOUCH_EVENT` flag from the head-unit config: `true` → this mode (`CarlifeActivity.java:453-454`, `TouchListenerManager.java:60-73,88-101`). Which mode a real Honda uses is unknown. [G]
- CarProjection on the MD side handles **only** `MSG_TOUCH_ACTION` and `MSG_TOUCH_CAR_HARD_KEY_CODE` (`MsgProcess.java:546-575`). It ignores the other types. So for our MD we implement these two, and accept and drop the others (below), or map them. [C]

#### 6.1.1 Multitouch (second finger)

Reference for phone-side handling: Baidu CarLife 8.6.7, `CarlifeTouchManager.onActionEvent` (`re/carlife-8.6.7/sources/com/baidu/carlife/core/screen/touch/CarlifeTouchManager.java:640-662`). [C]

- `action` as in `MotionEvent`: `action & 255` = code (0 DOWN, 1 UP, 2 MOVE, 5 POINTER_DOWN, 6 POINTER_UP), `action >> 8` = finger index. The second finger goes down/up with `261` (5|1<<8) / `262` (6|1<<8); `6` = finger index 0 lifted. Baidu does not handle more than two fingers (drops `action > 261/262`). [C]
- `x, y` = finger index 0, `pointerx, pointery` = finger index 1, including in MOVE. `pointerx == 0 && pointery == 0` = no second finger: on POINTER_DOWN Baidu places the second finger at (x, y), on POINTER_UP it takes its last coordinates from MOVE. [C]
- After POINTER_UP with index 0, the remaining finger comes in x, y; in Headswap its pointer_id for AA does not change (1). [G]
- Whether the head unit sends a second finger depends on the head unit; Headswap logs `TOUCH action=… пальцев=… тело=… байт` and a one-time line `== МУЛЬТИТАЧ`. If on a pinch the log shows only action 0/1/2 and a body of up to 8 bytes, the head unit does not send the second finger. [G]

### 6.2 "Gesture" mode (if `TRANSPARENT_SEND_TOUCH_EVENT=false`)

The HU parses touches with a `GestureDetector` and sends the following, all with the body `CarlifeTouchSinglePoint {x=1, y=2, optional pointerx=3, optional pointery=4}` in the same pixels (`TouchListenerManager.java:233-355`, `GestureListenerImp.java:36-161`):

| Code | Name | When |
|---|---|---|
| 0x0006800A | TOUCH_ACTION_BEGIN | `onDown` |
| 0x00068002 | TOUCH_ACTION_DOWN | scroll start (or in `onDown` if `SEND_ACTION_DOWN`) |
| 0x00068004 | TOUCH_ACTION_MOVE | `onScroll` |
| 0x00068003 | TOUCH_ACTION_UP | fling / 150 ms timeout after the last MOVE / long press |
| 0x00068005 | TOUCH_SINGLE_CLICK | `onSingleTapUp` |
| 0x00068006 | TOUCH_DOUBLE_CLICK | double tap |
| 0x00068007 | TOUCH_LONG_PRESS | `onShowPress` |
| 0x0006800B | TOUCH_ACTION_POINTER_DOWN | second finger down; Baidu: like action 261 without pointer fields |
| 0x0006800C | TOUCH_ACTION_POINTER_UP | finger index 0 lifted; Baidu: like action 6 |
| 0x0006800D | TOUCH_ACTION_OTHERPOINTER_UP | second finger lifted; Baidu: like action 262 |

Codes 0x6800B-D and the pointer fields of `CarlifeTouchSinglePoint {x=1, y=2, pointerx=3, pointery=4}` are known only from Baidu 8.6.7's phone side (`CarlifeTouchManager.java:519-561`); which head units send them is unknown. [G]

`PB/` also has `CarlifeTouchEvent`, `TouchFling`, `TouchScroll`, `TouchEventDevice/AllDevice` (for raw evdev events and gestures); the Java HU and the HU C++ API do not use them. [C]

### 6.3 Hardware keys

`MSG_TOUCH_CAR_HARD_KEY_CODE = 0x00068008`, body `CarlifeCarHardKeyCode {keycode = 1}` (`TouchListenerManager.java:399-415`). keycode values (`HUJ/CommonParams.java:244-292`): HOME=1, PHONE_CALL=2, PHONE_END=3, PHONE_END_MUTE=4, HFP=5, SELECTOR_NEXT=6, SELECTOR_PREVIOUS=7, SETTING=8, MEDIA=9, RADIO=0x0A, NAVI=0x0B, SRC=0x0C, MODE=0x0D, BACK=0x0E, SEEK_SUB=0x0F, SEEK_ADD=0x10, VOLUME_SUB=0x11, VOLUME_ADD=0x12, MUTE=0x13, OK=0x14, MOVE_LEFT=0x15, MOVE_RIGHT=0x16, MOVE_UP=0x17, MOVE_DOWN=0x18, MOVE_UP_LEFT=0x19, MOVE_UP_RIGHT=0x1A, MOVE_DOWN_LEFT=0x1B, MOVE_DOWN_RIGHT=0x1C, TEL=0x1D, MAIN=0x1E, MEDIA_START=0x1F, MEDIA_STOP=0x20, VR_START=0x21, VR_STOP=0x22, NUMBER_0..9 = 0x23..0x2C, STAR=0x2D, POUND=0x2E, DEL=0x2F, CLEAR=0x30, ADD=0x31. CarProjection reacts to SEEK_SUB/SEEK_ADD (previous/next track) (`MsgProcess.java:549-564`). The names in the C++ enumeration go up to 0x1E (`CTranRecvPackageProcess.h:208-237`). [C]

`MSG_TOUCH_UI_ACTION_SOUND = 0x00060009` (MD→HU, click sound) is defined in both codebases; the HU library receives nothing on the CTRL channel (`CTranRecvPackageProcess.cpp:293-345` has no CTRL_CHANNEL branch); for us it is dead code. [C]

---

## 7. Audio

### 7.1 Channels

| Channel | id | Purpose | Source → sink |
|---|---|---|---|
| MEDIA | 3 | music | MD→HU |
| TTS | 4 | navigation voice prompts | MD→HU |
| VR | 5 | voice assistant: replies MD→HU, microphone HU→MD | both |

Format of all three: **uncompressed PCM**, no codec. There is no AAC/Opus in the protocol. [C] (`HUJ/audioplayer/audiotrackmanager/AudioTrackManagerSingle.java:84-134` creates an `AudioTrack` with `ENCODING_PCM_8BIT/16BIT`; `MEDIA_DATA` is written to the `AudioTrack` as is).

### 7.2 Init messages

Initiator: the **MD** (the HU asks for nothing). Before the data stream the MD sends `*_INIT` with `CarlifeMusicInit` (media/VR) or `CarlifeTTSInit` (tts); the fields are the same:

`{sampleRate:int32 = 1, channelConfig:int32 = 2, sampleFormat:int32 = 3}`, where `channelConfig` = **number of channels** (1 = mono, 2 = stereo; anything else is treated as stereo), `sampleFormat` = **bit depth** (8 → 8-bit PCM, anything else → 16 bit) (`AudioTrackManagerSingle.java:113-125`). [C]

HU defaults on a parse error: music 44100/2/16, TTS 16000/1/16 (`PackageHeadAnalyseModule.java:208,256`). CarProjection sends `MEDIA_INIT` 48000/2/16 (`MsgProcess.java:654-658`) and data: internal audio capture (`AudioPlaybackCapture` or REMOTE_SUBMIX) 48000 Hz, stereo, PCM16, in chunks of 2560 bytes (`MsgProcess.java:345-372,386-397`). [C]

Codes:

| Channel | INIT | DATA | Others |
|---|---|---|---|
| MEDIA | 0x00030001 | 0x00030006 | STOP 0x30002, PAUSE 0x30003, RESUME_PLAY 0x30004, SEEK_TO 0x30005 |
| TTS | 0x00040001 | 0x00040003 | END/STOP 0x40002 |
| VR (MD→HU) | 0x00050002 (INIT) | 0x00050003 (DATA) | STOP 0x50004, INTERRUPT 0x50006 (Java only) |
| VR (HU→MD) | | 0x00058001 MIC DATA | |

(`CommonParams.java:200-224`; C++ `CTranRecvPackageProcess.h:169-196`; in Java `MSG_VR_DATA = 0x00058001` is the microphone, in C++ the same constant is named `MSG_VR_MIC_DATA`, and `MSG_VR_DATA = 0x00050003` is the reply audio.) [C]

Sizes: music up to 100 KiB per message (`PCMPlayerUtils.java:103`, `CTranRecvPackageProcess.h:36`), TTS/VR up to 50 KiB (`:39,42`). 12-byte header, as in §2.3. [C]

### 7.3 Microphone (VR record)

- HU→MD on the VR channel (id 5), type `0x00058001`, 12-byte header, `timestamp = 0` (`HUJ/logic/voice/PcmSender.java:188-217`; C++ `sendMicData`, `CTranRecvPackageProcess.cpp:2865-2886`). Data: PCM16 mono **16 kHz** (`logic/voice/PcmRecorder.java:29-35,56`), optionally downsampled to 8 kHz by simple decimation (`PcmSender.java:151-181`). Chunk of up to 320 queue elements. [C]
- When the HU records the microphone: driven by MD statuses. `MIC_RECORD_WAKEUP_START` (0x00010022), `MIC_RECORD_RECOG_START` (0x00010024), `MIC_RECORD_END` (0x00010023) and `MODULE_STATUS` of the VR module (`logic/voice/VoiceManager.java:84-120,160-190`). The head-unit microphone is used at all only if `VOICE_MIC = 0`. [C]

### 7.4 Audio transmission mode

The HU config `AUDIO_TRANSMISSION_MODE` (`FeatureConfigManager.java:129-130`) and `PCMPlayerUtils.isBTTransmissionMode()`: if audio goes over Bluetooth (A2DP), the HU drops PCM that came over USB, `if (!PCMPlayerUtils.isBTTransmissionMode()) mQueue.add(...)` (`MediaReceiveProcessor.java:126,148,171`). Values not decoded. [C for the flag; values G]

---
## 8. AES / RSA encryption [C]

Files: `HUJ/encryption/{EncryptConfig,EncryptSetupManager,RSAManager,AESManager}.java`.

- **Not mandatory in the Java HU by default.** It is enabled only on the MD's initiative: the MD sends `MD_RSA_PUBLIC_KEY_REQUEST` (0x0001006A). Without it `isEncryptEnable()` = false (`EncryptConfig.java:22-24`: `DEBUG_ENABLE = true`, `AES_ENCRYPT_AS_BEGINE = false`; `EncryptSetupManager.java:87-97`). CarProjection does not use encryption. [C]
- Exception: if the HU config has `CONTENT_ENCRYPTION = 1`, the HU **does not send** `VIDEO_ENCODER_INIT` after `MATCH_STATUS` and waits for `MD_ENCRYPT_READY` instead (`CarlifeActivity.java:445-449,902-905`). Then the MD must initiate RSA/AES. [C]
- If `AES_ENCRYPT_AS_BEGINE = true` (test mode), both sides encrypt everything from the very start with the key `"1234567890123456"` (`EncryptSetupManager.java:37,87-97`, `AESManager.java:32-40`). [C]

Sequence (CMD channel):

1. MD→HU `MD_RSA_PUBLIC_KEY_REQUEST` (empty).
2. HU→MD `HU_RSA_PUBLIC_KEY_RESPONSE {rsaPublicKey}`: RSA-2048, the key is generated when the HU starts (`RSAManager.java:122-134`), as Base64 (NO_WRAP) of `PublicKey.getEncoded()`, i.e. DER X.509 SubjectPublicKeyInfo (`:133-134`). (The HU's `getmPubkey` parser oddly uses `PKCS8EncodedKeySpec`, but it is never called.)
3. MD→HU `MD_AES_KEY_SEND_REQUEST {aesKey}`: a 16-character key (ASCII), encrypted with RSA `RSA/ECB/PKCS1Padding` using the HU's public key, then Base64 (NO_WRAP) (`RSAManager.java:80-120`, `EncryptConfig.java:29`; `EncryptSetupManager.java:67-85`). The HU decrypts it and **enables encryption at once**, before sending the reply (`CarlifeActivity.java:890-901`).
4. HU→MD `HU_AES_REC_RESPONSE` (empty; the body is zero-length, so it is not encrypted).
5. MD→HU `MD_ENCRYPT_READY` (empty). The HU reacts by sending `VIDEO_ENCODER_INIT` (`CarlifeActivity.java:902-905`).

Once enabled:

- The **body of any message with length > 0** is encrypted on all channels and in both directions: CMD and TOUCH (`ConnectSocket.java:140-152,258-266`), VIDEO (`DecodeUtil.java:354-362`), MEDIA/TTS/VR data and init (`MediaReceiveProcessor.java:114`, `NaviReceiveProcessor.java:101`, `VRReceiveProcessor.java:108`, `PackageHeadAnalyseModule.java:185,233`), microphone (`PcmSender.java:203-212`). Headers stay in the clear.
- Algorithm: `Cipher.getInstance("AES")` on Android = **AES/ECB/PKCS5Padding**, 16-byte key = the bytes of the `aesKey` string (`AESManager.java:56-63`). [C; that the default "AES" = ECB/PKCS5 is G from JCE knowledge]
- The `len` header field = ciphertext length (`ConnectSocket.java:146`).

---

## 9. Minimal path "the MD shows 720p video and accepts touches"

Preconditions: both ends use the outer header from §2.1; the 8-byte channel header is sent as a **separate** bulk transfer, then the body (§1.4). No encryption or authentication.

### 9.1 Sequence

| # | Dir. | Channel | Message | Body |
|---|---|---|---|---|
| 0 | HU | USB | AOA: GET_PROTOCOL, 6x SEND_IDENT, START_ACCESSORY, wait for `18D1:2D0x`, claim interface 0 | see §1 |
| 1 | HU→MD | CMD | `HU_PROTOCOL_VERSION` 0x00018001 | `08 01 10 00` |
| 2 | MD→HU | CMD | `PROTOCOL_VERSION_MATCH_STATUS` 0x00010002 | `08 01` |
| 3 | HU→MD | CMD | `STATISTIC_INFO` 0x00018027 | cuid etc. (the MD may ignore it) |
| 4 | HU→MD | CMD | `HU_INFO` 0x00018003 | CarlifeDeviceInfo |
| 5 | MD→HU | CMD | `MD_INFO` 0x00010004 | CarlifeDeviceInfo with `os="Android"`, `sdk_int >= 21` |
| 6 | MD→HU | CMD | `MD_AUTHEN_RESULT` 0x0001004B | `08 01` (as CarProjection does, after step 3) |
| 7 | HU→MD | CMD | `VIDEO_ENCODER_INIT` 0x00018007 | `08 80 0A 10 D0 05 18 00` (1280x720, fps 0) |
| 8 | MD→HU | CMD | `VIDEO_ENCODER_INIT_DONE` 0x00010008 | `08 80 0A 10 D0 05 18 1E` (1280x720, 30) |
| 9 | MD→HU | CMD | `FOREGROUND` 0x0001001B | empty |
| 10 | HU→MD | CMD | `VIDEO_ENCODER_START` 0x00018009 | empty |
| 11 | HU→MD | CMD | `LAUNCH_MODE_NORMAL` 0x0001801D | empty (optional) |
| 12 | HU→MD | CMD | `MODULE_CONTROL` 0x00018028 (CONNECT=2) | `08 05 10 02` |
| 13 | MD→HU | VIDEO | `VIDEO_DATA` 0x00020001: first frame SPS+PPS+IDR, then P-frames/bare IDRs; heartbeat `0x00020002` (len 0) when idle | H.264 Annex-B |
| 14 | HU→MD | TOUCH | `TOUCH_ACTION` 0x00068001 (DOWN=0, MOVE=2, UP=1) | `08 act 10 x 18 y` |
| 15 | HU→MD | TOUCH | `TOUCH_CAR_HARD_KEY_CODE` 0x00068008 (optional) | `08 key` |

Not needed for minimal video+touch: MEDIA/TTS/VR, MODULE_STATUS, FEATURE_CONFIG, FRAME_RATE_CHANGE (but they should be accepted without crashing).

### 9.2 Bytes on the wire (examples)

`HU_PROTOCOL_VERSION`:
```
outer: 00 00 00 01  00 00 00 0C
inner: 00 04 00 00  00 01 80 01  08 01 10 00
```
`MATCH_STATUS`:
```
outer: 00 00 00 01  00 00 00 0A
inner: 00 02 00 00  00 01 00 02  08 01
```
`VIDEO_ENCODER_INIT` 1280x720, fps 0:
```
outer: 00 00 00 01  00 00 00 10
inner: 00 08 00 00  00 01 80 07  08 80 0A 10 D0 05 18 00
```
`VIDEO_ENCODER_START`:
```
outer: 00 00 00 01  00 00 00 08
inner: 00 00 00 00  00 01 80 09
```
`TOUCH_ACTION` DOWN (640,360):
```
outer: 00 00 00 06  00 00 00 10
inner: 00 08 00 00  00 06 80 01  08 00 10 80 05 18 E8 02
```
`VIDEO_DATA` (n bytes of H.264):
```
outer: 00 00 00 02  <u32: n+12>
inner: <u32 n> <u32 ts>  00 02 00 01  <n bytes Annex-B>
```

### 9.3 What to implement

**Fake HU (Python, pyusb + libusb/WinUSB)**:

- Switch to AOA and open interface 0; find endpoints by direction.
- Writing: `write(outer8)` as a separate transfer, then `write(body)` in chunks ≤ 16384.
- Reading: a large buffer (16384); accumulate bytes as a stream, parse by the outer header `chan/len`, then by the channel's inner header (§2.3). Do not rely on transfer boundaries when parsing.
- States: CONNECTED → send VERSION → wait for MATCH (if ≠1, stop) → STATISTIC, HU_INFO, INIT(1280x720,0) → wait for INIT_DONE → START → receive video, decode it (ffplay/PyAV) → send TOUCH_ACTION.
- "Is the MD alive" timeout: no video messages for > 6 s = disconnect (as on a real HU).
- Accept and log all unknown types without crashing.

**MD app (Android)**:

- `uses-feature android.hardware.usb.accessory`, accessory filter `manufacturer="Baidu" model="CarLife"`, `USB_ACCESSORY_ATTACHED`; `UsbManager.openAccessory()` → `FileInputStream/FileOutputStream` (following `CP/MainActivity.java:238-262`).
- Read the stream with the outer header, dispatch by `chan`, parse the inner 8-byte header on CMD.
- Replies for steps 2, 5, 6, 8, 9; on `START` start the encoder (MediaCodec, Surface, H.264) and send frames on VIDEO; at least one message every ~5 s (a frame or a heartbeat).
- Touch: build events from `TOUCH_ACTION` (x, y in pixels of the INIT_DONE frame) for the projected UI. The exact size to put into `INIT_DONE` is decided at integration time.
- Write from a single thread only: header + body back to back, without interleaving messages of different channels.

---

## 10. Open questions and risks

1. **AUTHEN on other head units.** In the open sources neither Baidu's HU (Java) nor the MD (CarProjection) checks the signature. The DOC scheme (random string, signature on the MD side) cannot be reproduced without a third-party key. The tested Honda Vezel 2024 head unit does not send `HU_AUTHEN_REQUEST` and accepts a "fake" `MD_AUTHEN_RESULT{true}`; other head units may behave differently. [G]
2. **Protocol version of a real head unit.** The sources are version 1.0 (2015-2017); `icar` refers to CarLife 8.4.2. Newer versions may have other fields, mandatory encryption (`CONTENT_ENCRYPTION`), extra messages. We do not know what the head unit will announce in `HU_FEATURE_CONFIG_RESPONSE`. [G]
3. **AOA strings on the head unit.** Our app filters on `Baidu/CarLife`; if the head unit sends other strings (an OEM variant), the app will not get `USB_ACCESSORY_ATTACHED`. A dump is needed. [G]
4. **NUL terminator in AOA strings.** Baidu sends them without NUL (§1.1). What the head-unit host really does and how Android handles it depends on the kernel; for the PC test we copy Baidu. If the phone does not accept it, try with NUL. [G]
5. **Transfer boundaries.** It is critical to send the header as a separate transfer and the body in one transfer ≤ 16 KiB (§1.4). With the head unit as host, check that a real head unit does the same (Baidu's code does). For our MD, read as a stream; do not rely on one `read` = one message. [G, external knowledge about the kernel]
6. **Windows/WinUSB/libusb.** For the PC test, the phone in normal mode must be bound to WinUSB (Zadig); after the switch 18D1:2D0x appears as a new device and WinUSB must be bound again; `claimInterface(0)`. The open sources say nothing about this. [G]
7. **Frame size from the MD.** Baidu's real HU accepts frames up to ~3.1 MB; the Honda head unit's hardware decoder may be stricter about profile/level and the number of reorder frames. Start with Baseline, 720p, no B-frames, 30 fps, 3-4 Mbit/s. [G]
8. **SPS/PPS with every IDR or only in the first frame.** The Java HU code expects the first frame with SPS+PPS and "bare" IDRs after a reset (§5.2). A real Honda HU may behave differently. Make it a setting. [G]
9. **Heartbeat.** A real MD probably sends `VIDEO_HEARTBEAT` periodically (period unknown). If the picture is static and the encoder does not repeat frames, send a heartbeat or force frames. [G]
10. **Code mismatch for `CAR_DATA_SUBSCRIBE_DONE` (0x00010032 in C++ vs 0x00018032 in Java)** and the body type of `CAR_DATA_START` (list vs single). Affects only car data (speed/GPS), not video or touch. [C, both values are in the code]
11. **Head-unit touch mode.** The `TRANSPARENT_SEND_TOUCH_EVENT` mode (a single `TOUCH_ACTION` versus a set of gesture messages) is set by the head-unit config; both must be accepted. Multitouch: up to two fingers via `action>>8` and pointerx/pointery (§6.1.1); whether a given head unit sends it shows only in the log. [C/G]
12. **Audio.** If the head unit is in BT audio mode (`AUDIO_TRANSMISSION_MODE`), PCM over USB is ignored and audio has to go over A2DP. [C for the HU flag, G for the value]
13. **`MD_INFO.sdk_int`.** With `sdk_int < 21` the Java HU shows "AOA not supported" (§4.4); put the phone's real SDK. [C]
14. **`icar` and `CarLife-MD-Lib`.** Not a source of truth for the MD side (`icar` has no code, `MDL` has no MD commands). The only sample of MD logic is `CarProjection`, and it is stripped down (no feature config, no heartbeat, no FRAME_RATE_CHANGE, no encryption, no multimedia metadata). [C]
