# Experimental CarLife content encryption

Scope: add the previously unimplemented optional RSA/AES session content negotiation without modifying the existing HuAuth or standard clear CarLife handshake. Enabled only on explicit CONTENT_ENCRYPTION=1, initially on a fresh single ordered stream (USB AOA/debug/USB TCP); TCP6 requires independent transition validation.

References: AutoBridge docs/carlife-protocol.md §8; FT (https://github.com/OneAboveAll1964/ft-app, Apache-2.0) CarLifeCrypto and DroidCar (https://github.com/ezn24/DroidCar, GPL-3.0). This implementation was written against the documented wire behavior; no third-party private credentials or dependency additions.

Known limitations: the legacy AES-ECB/PKCS padding provides no authenticated integrity; it is not modern security. Actual HU acceptance, encrypted audio/video/VR/touch, transition ordering, reconnect, queue priority and performance require bench and parked-car tests. Invalid keys, missing acknowledgement and invalid ciphertext must not silently fall back to plaintext. No claim of solving OEM viewport restrictions.

Acceptance: all existing regression tests and Android build pass; simulator with independently generated RSA key verifies all channel bodies and header lengths; clear-mode captures unchanged; test timeout, duplicate replies, refusal, reconnect, queue bounds, small-packet limits, sustained video/audio, and real parked HU. Do not merge before review and evidence.

## Receiver lab

Select the synthetic **CarLife RSA/AES LAB (USB)** profile in the AutoBridge head-unit emulator. It requires the content encryption exchange before video INIT, uses an independently generated RSA identity, encrypts/decrypts bodies, and rejects invalid transitions/ciphertext. The existing car profiles remain unchanged. The JVM receiver tests use a scripted phone (not an installed AutoBridge APK); real USB end-to-end testing remains mandatory. Do not select the profile over Wi-Fi/TCP6.

## Cross-engine JVM test

`CarLifeContentInteroperabilityTest` links the actual production `CarLifeContentCrypto` class to the actual emulator `HuSession` via the inner-message boundary. Tests cover all six channels, receiver touch and microphone, pause/resume, per-session ciphertext differences and malformed data rejection. The test-only source set imports the pure JVM receiver protocol (not an APK/runtime dependency). Phone orchestration is scripted; physical USB, full Android session orchestration and real receiver acceptance remain untested by this test.

## Ordered transport transition and telemetry

Before the RSA request, `StreamTransport.sendAfterPending` drains prior clear packets in its single writer. The session monitor gates new submissions during the transition; command priority cannot move the RSA request ahead of already queued media/video. Queue and actual stream writer regression tests check this order. Encrypted video NAL metadata is captured before encryption and consumed on write completion, instead of attempting H.264 parsing on ciphertext. Truncated encrypted frames and nonempty data arriving before ACK are rejected. These checks do not establish physical USB or TCP6 compatibility.
