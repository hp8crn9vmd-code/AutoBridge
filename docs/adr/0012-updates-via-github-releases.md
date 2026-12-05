# 0012. The app updates itself from GitHub Releases

- Status: accepted
- Date: 2026-10-14 (1.1.11)
- Sources: PR #16, #49, #53, case h85, `update/UpdateLogic.kt`, `update/Updater.kt`, CLAUDE.md ("Release…")

## Context

Request h85: update without downloading the APK by hand. The app is distributed as an APK file (website and GitHub);
Headswap updates itself.

## Decision

Every 6 hours (`CHECK_INTERVAL_MS`, `UpdateLogic.kt:14`) the app requests `releases/latest`: GitHub does not return
drafts or pre-releases there. On a non-200 (a limit of 60 requests/h per IP) the fallback is the tag from the
`/releases/latest` redirect (`tagFromLocation`, `assetUrl`). Before installing, these are checked: size, SHA-256 from
the release asset's `digest` field, package name and `versionCode`. Installed through `PackageInstaller`
(`update/Updater.kt`); the system checks the signature. The release description is shown to the user before installing.
Tag `vX.Y.Z`, file `headswap-X.Y.Z.apk` (the name as on the website; AutoBridge uses `autobridge-X.Y.Z.apk`).
Test builds are published on GitHub only with `--prerelease`: `releases/latest` does not return them, so the app will
not offer them.

## Alternatives

- Google Play: will not accept an app that works through Android Auto developer mode.
- The redirect tag as the main path: not used; it stays a fallback, it has no size or SHA-256 (`size = -1`,
  `sha256 = null`).

## Consequences

- A pre-release cannot become "latest": never publish a test build without `--prerelease`.
- The file name and tag are hard-coded in `UpdateLogic.pickApk`/`assetUrl`; the name format cannot change without
  changing the app.
- Before creating a release, check for drafts (`gh release list`): if a draft exists, publish it (CLAUDE.md).
- In the legacy APK (0013) the update check is off.
