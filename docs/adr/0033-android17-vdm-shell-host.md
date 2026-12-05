# 0033. On Android 17 the desktop display is held by the shell VirtualDevice host; USB debugging is required

- Status: accepted
- Date: 2026-11-07
- Sources: logs h782 (Pixel), h827 (S25 Ultra), h768 (A55), h821 (S24+), SM-S942B; checks on an A17 AVD;
  the MoonClicker (MIT) and Shizuku approach; `dex/VdmHostMain`, `VdmDesktop`, `VdmHostRestart`

## Context

Android 17 has the `separate_timeouts` flag built in: the desktop virtual display ends up in group 0 together with the
phone screen, `OWN_DISPLAY_GROUP` is ignored. The phone screen turns off — the head-unit screen turns off.

## Decision

Only VirtualDevice displays get their own group (`DEVICE_DISPLAY_GROUP`). Only uid 2000 on behalf of
`com.android.shell` can create a VirtualDevice. So the activation launcher starts `VdmHostMain` through app_process. The
host creates a CDM association on shell, holds the device and gives the binder to the app through `VdmHostProvider`. No
host — the display is created the old way. Enabled only from Android 17: no complaints on 16 (owner).

The host lives in adbd's process group. On Samsung every head-unit cable connect and disconnect changes the USB mode,
adbd is killed, and the host dies with it without a report. Without USB debugging adbd stays off. With it adbd comes back
on a new port, and within ~2.5 s the app restarts the host through its own wireless debugging (`VdmHostRestart`, the
port is found by mDNS); the head-unit screen waits for the host up to 12 s. So on 17 activation and the home screen
require "USB debugging", and restarts are limited only by failed attempts (SM-S942B: 5 successful in 2 minutes with USB
drops).

Without Wi-Fi (in a car) mDNS is empty and the restart cannot find the new port (h768, A55). So after the first
successful restart over Wi-Fi the app asks adbd once for the `tcpip:5555` service, like `adb tcpip`. adbd itself sets
`service.adb.tcp.port` and from then on also listens on 5555 on loopback; the host restart tries `127.0.0.1:5555` first.
The property lives until the phone reboots. Samsung only: not needed and not tested on Pixel. Tested with h768 on 08.11:
the host comes up in 1.5–2 s, also when connecting to the head unit, no debugging prompt.

A successful restart over Wi-Fi may never happen: Samsung turns wireless debugging off outside Wi-Fi, and a car has no
Wi-Fi (h913, h1038). So 5555 is also pinned right at the host's first connection, while the Wi-Fi from activation is
still there. Tested on 11.11 on A17: S24 and A55.

## Alternatives

- A CDM association on our package (vdm1): silently not created on 17.
- Moving the host out of adbd's group, as Shizuku does: on 17 shell cannot write to any `cgroup.procs`, there is no
  `/acct`.
- Restarting the host without USB debugging (vdm4–5): adbd does not come up, the old port refuses, mDNS is empty.
- `setprop service.adb.tcp.port` from the host (h768test1): on Samsung A17 shell is not allowed to set this property.

## Consequences

- The display belongs to shell: the app needs the `START_ACTIVITIES_FROM_BACKGROUND` permission.
- Windows with `canDisplayOnRemoteDevices=false` are probably not allowed on this display (the settings menu on
  SM-S942B) — not tested.
- Virtual desktop tasks are visible in Recents on the phone.
- Until reboot adb is open on TCP 5555 on all the phone's networks; it admits no one without our (or another trusted) key.
- The "USB debugging" requirement is Samsung only (h966, 08.11): on a Pixel 7 Pro with the box ticked the app read "off"
  and activation never started. Without the check activation on Pixel went through (h966test1).
