# 0132. Updates install only with a verified checksum and the installed app's key

Status: accepted

## Context

An engineering review (item K03) noted that the SHA-256 check of a downloaded update was optional: the digest came only
from the GitHub API, and when the API was rate-limited (fallback to the release page redirect) or returned no digest, the
APK was installed unverified. Android itself refuses an update signed with a different key, but only after the user
confirms, with an unclear "app not installed".

## Decision

- No APK is installed without a checksum. The GitHub API digest is used when present; otherwise the `<apk>.sha256` file
  CI publishes next to every release APK (`sha256sum` output). With neither, the update is cancelled with
  `upd_err_no_checksum`.
- Before the installer is opened, the APK's signing certificates are compared with the installed app's
  (`UpdateLogic.sameSigner`): equal signer sets, or a single rotated key whose history contains the installed key.
  A mismatch deletes the file and cancels with `upd_err_signature`.
- If the platform returns no signing info for the archive, the check is left to the system installer (logged): refusing
  then could block every future update on such a phone.

## Consequences

- A release without the `.sha256` file and without an API digest can no longer be installed from the app; CI always
  publishes both.
- One extra small HTTP request when the API digest is missing.
