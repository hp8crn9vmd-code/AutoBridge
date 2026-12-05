# 0065. "Hide numbers" on the home screen

- Status: accepted
- Date: 2026-11-25
- Sources: `launcher/PhoneCard.phoneView`, `launcher/LauncherSettings` ("System" section), pref `hide_caller`; ticket h1431

## Decision

- A taxi driver asked that passengers not see numbers on the head-unit screen. The flag replaces only the name in the
  "Phone" card and in the portrait call strip: "2 calls" with the time, the time of the last call, "Call". Headers,
  buttons and call-back stay.
- The last call shows the time instead of the name: at first it was the word "Phone"; on the stand the owner asked what
  the point was. They chose the variant with the time on the mockup.
- Incoming and talking are also without a name: the owner decided so on the mockup.
- The "Calls" screen is not affected by the flag. The driver goes there deliberately when the log is needed.
- The setting is in "System" on the head unit. In landscape all five rows are taken, so it shares a row with
  "Notifications" and has no caption. In portrait it has its own row with a caption.

## Consequences

A new item in landscape "System" will hit the five-row limit again.
