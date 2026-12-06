# Experimental CarLife content encryption

Scope: add the previously unimplemented optional RSA/AES session content negotiation without modifying the existing HuAuth or standard clear CarLife handshake. Enabled only on explicit CONTENT_ENCRYPTION=1, on a fresh single ordered stream (USB AOA/debug/USB TCP) or experimental TCP6 with a pre-media transition gate.

References: AutoBridge docs/carlife-protocol.md §8; FT (https://github.com/OneAboveAll1964/ft-app, Apache-2.0) CarLifeCrypto and DroidCar (https://github.com/ezn24/DroidCar, GPL-3.0). This implementation was written against the documented wire behavior; no third-party private credentials or dependency additions.

Known limitations: the legacy AES-ECB/PKCS padding provides no authenticated integrity; it is not modern security. Actual HU acceptance, encrypted audio/video/VR/touch, transition ordering, reconnect, queue priority and performance require bench and parked-car tests. Invalid keys, missing acknowledgement and invalid ciphertext must not silently fall back to plaintext. No claim of solving OEM viewport restrictions.

Acceptance: all existing regression tests and Android build pass; simulator with independently generated RSA key verifies all channel bodies and header lengths; clear-mode captures unchanged; test timeout, duplicate replies, refusal, reconnect, queue bounds, small-packet limits, sustained video/audio, and real parked HU. Do not merge before review and evidence.

## Receiver lab

Select the synthetic **CarLife RSA/AES LAB** profile in the AutoBridge head-unit emulator. It requires the content encryption exchange before video INIT, uses an independently generated RSA identity, encrypts/decrypts bodies, and rejects invalid transitions/ciphertext. The existing car profiles remain unchanged. The JVM receiver tests use a scripted phone (not an installed AutoBridge APK); real USB end-to-end testing remains mandatory. TCP6 lab mode is experimental; use an isolated trusted network.

## Cross-engine JVM test

`CarLifeContentInteroperabilityTest` links the actual production `CarLifeContentCrypto` class to the actual emulator `HuSession` via the inner-message boundary. Tests cover all six channels, receiver touch and microphone, pause/resume, per-session ciphertext differences and malformed data rejection. The test-only source set imports the pure JVM receiver protocol (not an APK/runtime dependency). Phone orchestration is scripted; physical USB, full Android session orchestration and real receiver acceptance remain untested by this test.

## Ordered transport transition and telemetry

Before the RSA request, `StreamTransport.sendAfterPending` drains prior clear packets in its single writer. The session monitor gates new submissions during the transition; command priority cannot move the RSA request ahead of already queued media/video. Queue and actual stream writer regression tests check this order. Encrypted video NAL metadata is captured before encryption and consumed on write completion, instead of attempting H.264 parsing on ciphertext. Truncated encrypted frames and nonempty data arriving before ACK are rejected. These checks do not establish physical USB or TCP6 compatibility.

## Experimental TCP6 pre-media gate

No remote ordering between six sockets is assumed. The RSA command stays on the CMD FIFO; negotiation is refused if any nonempty non-CMD payload was sent or received before it. New non-CMD payloads are suppressed until a valid encrypted VIDEO_ENCODER_INIT confirms receiver READY processing. Nonempty non-CMD arrivals before acknowledgement fail the session; empty heartbeats remain valid. The existing clear-mode transport is unchanged. Gate tests and loopback socket tests are provided. No real wireless head unit has been verified; this legacy cipher does not authenticate peers or provide message integrity.

## Reconnect and field qualification

The TCP6 loopback test repeats the encrypted session after closing the first receiver link, checks a single transport disconnect notification per session and compares ciphertext for identical video packets across independent sessions. This is not a test of Android service automatic reconnect. Early non-CMD input after ACK but before INIT is discarded, not dispatched; protected inner lengths must match exactly. The laboratory test matrix and evidence template are in `carlife-encryption-field-test.md`.
