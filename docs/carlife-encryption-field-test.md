# CarLife encryption: field qualification (not executed)

Use the Android LAB or debug APK and the CarLife emulator APK from the same successful CI commit. Keep the stable installation available; do not replace it with a candidate until qualification. Use USB data cables and stationary devices. Wi-Fi lab tests must use a trusted isolated network. Never test while driving.

| ID | Procedure | Required observation |
|---|---|---|
| CL-E01 | Ordinary CarLife profile, connect and project | Clear mode remains unchanged; video, touch, audio, OEM controls work |
| CL-E02 | Synthetic CarLife RSA/AES LAB profile, USB | CONTENT_ENCRYPTION=1, RSA/AES/READY, valid encrypted INIT, visible projection |
| CL-E03 | LAB profile, touch and audio/mic | No incorrect touch, playable audio; mic only when requested |
| CL-E04 | Disconnect USB during active encrypted session, reconnect 5 times | Fresh handshake every time, no stale touch/audio, no stuck transport |
| CL-E05 | LAB profile over TCP6 | Encrypted INIT before media; no early input; stable connection |
| CL-E06 | Interrupt TCP6 after streaming and reconnect 5 times | All sockets close; fresh handshake, no stale session data |
| CL-E07 | 20-minute parked LAB run | Record frames, drops, latency, CPU, memory, temperature and failures; compare to clear baseline |
| CL-E08 | Parked Honda e:NS1 with ordinary CarLife | Record actual FEATURE_CONFIG and negotiated size; clear mode works if encryption not requested |
| CL-E09 | Parked e:NS1, OEM camera and overlay priority | OEM controls always take priority; projection returns normally; no forced OEM fullscreen |

For each test record commit SHA, APK variant, device/OS, receiver/profile, transport, start/end time, requested/negotiated encryption state, result, and diagnostic log. Redact device identifiers, personal data and any key material before sharing. A passing build does not count as a field pass. If e:NS1 does not announce CONTENT_ENCRYPTION=1, the encrypted path is not exercised on that vehicle. This work does not change the OEM viewport.

Release gate: all applicable tests pass, no critical regressions, and reviewed evidence is linked to the PR. Missing evidence remains NOT TESTED. Legacy CarLife content encryption is not authenticated transport security.
