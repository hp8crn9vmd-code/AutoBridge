# 0091. Production signing: release key in GitHub Secrets, lab build for the tablet

Date: 2026-12-04

## Context

Stage 6 of the plan. Until 4.11.0 every GitHub release was the debug build, signed with the debug keystore
that is committed to the repository, with `BridgeService` exported (debug manifest) so that the STREAM tablet
could start the bridge over ADB. Anyone could sign an "update" with that key, and the exported service is a
debug door. The user approved moving to a private key when this stage was reached.

## Decision

- A private release key (PKCS12, RSA 4096, alias `autobridge`, store password = key password) was generated
  once; the owner keeps the file and the password. Certificate SHA-256:
  `63:3F:66:97:FA:59:8F:15:8F:45:7B:BB:A4:84:A9:E4:99:56:ED:31:2F:1C:7B:85:E5:15:5E:C8:D6:AB:6B:E7`.
- CI reads it from the repository secrets `AUTOBRIDGE_KEYSTORE_B64` (base64 of the .jks) and
  `AUTOBRIDGE_KEYSTORE_PASSWORD`, decodes it to the runner temp dir only for `assembleRelease`, deletes it
  after. `build.gradle.kts` takes `AUTOBRIDGE_KEYSTORE` / `AUTOBRIDGE_KEYSTORE_PASSWORD` from the environment
  (the local `~/.android-keys/autobridge-release.properties` still works). The key is never in the repository
  or the logs.
- CI checks with `apksigner verify --print-certs` that the release APK carries exactly that certificate.
- The release job publishes:
  - `autobridge-X.apk`: the release build (BridgeService not exported); this is what the in-app updater takes;
  - `autobridge-lab-X.apk`: the existing `smoke` build (package `com.autobridge.app.smoke`, debug key,
    exported BridgeService, debug transport) for the tablet and ADB experiments. It installs next to the
    release and never replaces it.
  Without the signed release APK the release job fails: a debug build is no longer published under the
  release name.

## Consequences

- One time: the phone has the debug-signed app; Android refuses an update with another signature. Uninstall
  AutoBridge once, install the new release, activate again (wireless debugging pairing).
- ADB commands on the tablet that start `com.autobridge.app/.BridgeService` must use
  `com.autobridge.app.smoke/com.autobridge.app.BridgeService` with the lab APK.
- Losing the key means every later update needs an uninstall again: keep two copies.
- The debug keystore stays in the repository for debug and lab builds only.
