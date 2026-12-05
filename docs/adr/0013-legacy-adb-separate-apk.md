# 0013. Legacy ADB mode is a separate APK with the package com.baidu.carlife

- Status: accepted (not merged into `main`, lives in the `claude/carlife-adb-release` branch)
- Date: 2026-10-19 (the separate-APK decision), 2026-10-30 (do not delete the branches)
- Sources: case h60, branches `claude/carlife-adb-release`, `claude/carlife-adb-diag` (`origin`), `link/CarTransport.kt`

## Context

Old head units (h60, Subaru) start CarLife themselves: `am start com.baidu.carlife/.CarlifeActivity`, push `bdim.jar`
and look for the `com.baidu.carlife` package specifically. Regular Headswap (`com.autobridge.app`) is invisible to such
a head unit.

## Decision

A separate build with `applicationId = com.baidu.carlife`, `versionName = 8.6.7`, `versionCode = 259` (as in the real
CarLife: the head unit may check the package version). Built with `gradlew assembleDebug -PcarlifePackage` (in the
branch: `android/app/build.gradle.kts:15`). The link to the head unit over ADB goes through `MultiSocketTransport` with
`TransportCaps.TCP_ADB` (branch, `CarTransport.kt:23`; `main` has no such constant, only `USB_AOA`, `TCP_DEBUG`,
`TCP6`). The update check is off (0012).
Owner, 30.10: do not delete the `claude/carlife-adb-release` and `claude/carlife-adb-diag` branches; support continues.

## Alternatives

- A mode switch in regular Headswap — does not work: the head unit looks for a package with a specific name.
- A stub APK with a flag in the main app (19.10) — rejected, so as not to mix legacy and production.

## Consequences

- Two app lines: changes in shared code (`aa/`, `CarLifeSession`) have to be brought into the branch by hand.
- The branch lives separately and is not merged into `main` — for the same reason: legacy and production are not mixed.
