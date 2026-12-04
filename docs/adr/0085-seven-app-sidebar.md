# 0085. Seven-app sidebar, own launcher only, English and Arabic

Date: 2026-12-04

## Context

The user asked for AutoBridge on the car screen to be limited to seven apps: six they pick in the phone settings,
plus the Gemini app, which is always there and cannot be picked. The apps go in a small sidebar on the left or right
edge of the screen, and the side is a setting. The same request removed Smart Launcher (any foreign HOME launcher),
the "Mode" settings section (AutoBridge is the only mode left) and every interface language except English and Arabic.

## Decision

- `AppSidebar` (LauncherRoot.kt) draws `homeRowSlots`: the six chosen apps, "+" while fewer, then Gemini. The quick-apps
  row on the home screen is removed; the phone card takes its place.
- The side is `LauncherPrefs.sidebarRight` and is physical, whatever the language (in RTL the Row order is flipped).
  The launcher listens to the prefs and moves the sidebar at once.
- `DexPrefs.desktopComponent` always returns null: a Smart Launcher choice saved by an older version no longer applies.
- The "Mode" section is now called "Activation" (key `mode` is unchanged): it still holds activation, the calls
  permission, auto re-activation and hide-from-recents, which cannot go away.
- Languages: `AppLocale.TAGS` is system/en/ar, `localeFilters` keeps only en and ar in the APK. The settings show only
  English and Arabic; "system" counts as Arabic on an Arabic phone and English otherwise.
