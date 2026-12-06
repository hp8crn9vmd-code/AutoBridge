# 0129. Car windows use the app's copy from another profile automatically

Status: accepted (experimental: not yet run on a phone)

## Context

Android keeps one task per app per user, so opening an app on the phone takes it out of its car window (research:
`docs/research/independent-space.md`). A second copy in another profile (work profile from Shelter/Island, Private Space,
dual apps) has its own task. Phase B planned a manual adb test; the user found that too complicated and asked AutoBridge
to do it by itself.

## Decision

- When a car window (navigator or app slot, not the assistant panel) launches an app, `SpaceProbe.copyOf` looks for the
  same package's launcher activity in another profile AutoBridge can see (`UserManager.getUserProfiles`, profiles in quiet
  mode skipped). If there is one, the window launches that copy through the public `LauncherApps.startMainActivity` with
  the window's display (`launchChildAppInProfile`, AIDL 23). No new permission; ADR 0126 holds.
- If the copy does not start (the platform refuses another user's activity on AutoBridge's display, the profile is locked,
  anything else), the main copy is launched as before. Both outcomes are logged: `SPACE <slot>: <pkg> — копия из профиля
  N (type)` or `… не запустилась (reason), основная копия`. That log line is the automatic test result.
- No setting yet: a phone without such a copy behaves exactly as before; installing an app inside a profile is the opt-in.
- Settings → Car apps shows it (phase C, design boards SpaceNoneAr / SpaceOnEn): with no second space, a card explains
  why and opens the security settings (Android 15+, Private Space) or Shelter's store page; with one, it counts the chosen
  apps that have a copy there, badges them "Independent" and marks the others "Not in the second space yet".

## Consequences

- One manual step remains, and only Android allows it: creating the profile (Private Space in settings, or Shelter) and
  installing the app inside it.
- Expected limits, not yet checked on a phone: Private Space may be invisible to non-launcher apps on Android 15+ (then
  nothing changes); the profile copy's track may not show in the music card (media sessions are per user); a work
  profile's corporate copy of an app would be preferred in the car.
