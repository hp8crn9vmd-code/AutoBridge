# Independent space: car apps that do not fight the phone (phase B)

## The problem

Android keeps one task per app per user. When an app is open in a car-screen window and the driver (or a passenger) opens
the same app on the phone, Android moves that one task to the phone: the car window goes empty. No launch flag fixes this
for apps that use `singleTask`/`singleInstance` activities (most media and maps apps). The only real fix is a **second
copy of the app in another profile**: its own task, data, accounts and app store.

## What Android already offers (no device-owner code in AutoBridge)

| Profile | Where it comes from | Own Play Store / accounts | Notes |
|---|---|---|---|
| Work profile (`profile.MANAGED`) | Shelter, Island or an employer's MDM | Play Store inside the profile | stops when "work apps" are paused |
| Private Space (`profile.PRIVATE`) | Android 15+ settings | its own Play Store and accounts | stops when locked: set "lock only after restart" |
| Dual apps (`profile.CLONE` or vendor user 95/999) | Samsung Dual Messenger, Xiaomi Dual apps, Android 14+ app cloning | shares the main accounts | only some apps can be cloned |

AutoBridge already starts car-window apps itself (`DelegatedDesktopRuntime.launch` with a launch display), so using such a
profile needs only a different user for the launch: `LauncherApps.startMainActivity(component, profile, null, options)`
for an app that is a launcher of another profile in the same group. That is a public API with no new permission
(ADR 0126 holds). Before building it (phase C), phase B proves the platform allows it on a real phone.

## Phase B: what ships

- `device.txt` gets a line `Профили: id=… тип=managed|private|clone приложений=N` (`dex/SpaceProbe`), so a report shows
  which profiles AutoBridge can see (Private Space is hidden from apps while locked, or on some builds always).
- This test plan. Nothing in the app changes behaviour.

## Automatic use (ADR 0129)

AutoBridge now does the test by itself: when a car window opens an app that also has a copy in another profile, it opens
that copy (`LauncherApps.startMainActivity` with the window's display) and falls back to the main copy if Android refuses.
The log line `SPACE …` in a shared report is the result. The only manual step is creating the profile and installing the
app inside it. The adb steps below stay as a fallback for debugging.

## Test on a phone (a computer with adb, the car or the head-unit stand)

1. Create a profile: Private Space (Android 15+: Settings → Security & privacy → Private space) or a work profile with
   Shelter. Install one app inside it from its Play Store, e.g. YouTube or Google Maps.
2. `adb shell pm list users` → the profile's id (e.g. 10 or 11).
3. `adb shell cmd package resolve-activity --brief --user <id> -c android.intent.category.LAUNCHER <package>` → its
   component.
4. Start a car session, open any app in a car window from the dock. `adb shell dumpsys display | grep -E "mDisplayId|AutoBridge"`
   → the window's display id (not 0 and not the desktop).
5. `adb shell am start --user <id> --display <display id> -n <component>`.

Pass criteria (each one is a separate answer; a photo of the car screen helps):

| # | Check | Pass |
|---|---|---|
| 1 | The profile app opens in the car window | its picture is in the window, with the profile's briefcase/lock badge in recents |
| 2 | Touch | taps and scrolls in the window reach it |
| 3 | Keyboard | a text field opens the phone's keyboard on the car screen (6.4.0 default) |
| 4 | Sound | its audio plays through the car |
| 5 | Independence | open the **same** app on the phone (the main copy): the car window keeps the profile copy |
| 6 | Music card | does the profile app's track show in AutoBridge's music card (likely not: media sessions are per user) |
| 7 | Locked phone | lock the phone: the window keeps working (Private Space: set "lock only after restart" first) |

Then share the report from the app (it now carries the profiles line). Checks 1, 2 and 5 decide phase C; 3, 4, 6 and 7
say how much extra work it needs (audio capture and media sessions are per user).

## Not tested

None of this has run on a phone yet. If check 1 fails with a SecurityException in `adb logcat`, the system blocks other
users' activities on AutoBridge's virtual display, and phase C would need another route (or is not possible without
privileges, which ADR 0126 rules out).
