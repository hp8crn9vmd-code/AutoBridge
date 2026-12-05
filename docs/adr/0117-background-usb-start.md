# 0117. A USB connection starts the bridge in the background, without the app window

Status: accepted

## Context

Item 10 of the task: the app is opened only for settings, everything else runs in the background. Android delivers the
`USB_ACCESSORY_ATTACHED` event only to an activity; it belonged to `MainActivity`, so the AutoBridge window opened on the
phone on every car connection.

## Decision

A UI-less `UsbAttachActivity` (a transparent theme, out of Recents, noHistory, its own taskAffinity) receives the event:
onboarding done and the accessory permission granted → `Actions.scan` → `BridgeService` (the foreground service starts
while the activity is visible) and an immediate `finish()`. Otherwise the same event is forwarded to `MainActivity`, as
before (first start, permission request).

## Consequences

- The log has the line `== USB_ACCESSORY_ATTACHED (фон): …` (logdigest recognises it).
- If the user had chosen "Always open AutoBridge" for the accessory, Android may ask again: it is a new component. Phone
  check — an item in `docs/audit/12-qa.md`.
