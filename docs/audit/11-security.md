# Phase 11 — security audit

Date: 2026-12-05, on main after ADR 0112; updated after 6.0.0. The audit reads the code and the manifest without
changing behaviour.

## Result

No vulnerability that needs a change now. The notes below are for follow-up.

| Item | Status | Evidence |
|---|---|---|
| Exported components | safe | `MainActivity` (launcher), `UsbAttachActivity` (USB accessory filter, no UI; only scans the system accessory list, ADR 0117), `VdmHostProvider` protected by `INTERACT_ACROSS_USERS_FULL` and accepting uid 2000 only, `HeadswapNotificationListener` protected by `BIND_NOTIFICATION_LISTENER_SERVICE`, `CarAclReceiver` receives a protected system broadcast and compares the selected car's address. Everything else is `exported="false"` |
| Backup | off | `allowBackup="false"` |
| Cleartext traffic | restricted | Allowed only to `192.168.1.101` (smartBox web panel, `BoxFlasher`) |
| Self-update | safe | HTTPS to GitHub, SHA-256 check from the release, the installer enforces the same signature and a higher version (ADR 0091) |
| Log sharing | safe | `LogProvider` is not exported and grants read access to one file; `LogRedact` hides MAC addresses in the log, the report and the wireless log |
| Personal data in logs | nothing exposed | No SSID, Wi-Fi password or phone number; voice dictation is logged by length only; the car profile has no MAC and no name |
| Permissions | justified | Every permission has a user in the code; `READ_PHONE_STATE` has a real use (ADR 0111); the other phone permissions serve the "Phone" card on the car screen |
| Static analysis | in CI | Android lint with a baseline; new errors fail the build (ADR 0119) |

## Follow-up (not vulnerabilities)

1. `BoxFlasher` writes to the external CarLife box, not to the head unit, so it does not break rule 7, but it deserves an explicit confirmation in the UI before running. Review in phase 06.
2. The log goes through `LogRedact` only when shared; the files live in the app's private folder. Acceptable.
3. The four phone permissions (`READ_CALL_LOG` and others) are requested by a button only when needed; review with the phone UI redesign (06).
4. The repository is public: never commit user logs, photos or device identifiers.
