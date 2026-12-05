# 0115. The head-unit connect screen: the AutoBridge icon only

Status: accepted

## Context

The user wants only the AutoBridge icon on the car screen while connecting: no name, captions or extra messages, no
traces of HeadSwap. A code check: the phone itself draws this screen — the `VideoSource.drawBanner` placeholder is encoded
as H.264 and goes into the CarLife video channel before the first desktop frame. HeadSwap is not involved here: there
were a bridge icon, an "AutoBridge" wordmark and a bridge status line.

What the car itself draws before video (CarLife's own splash in the head-unit firmware, the device name from Bluetooth)
is outside the phone; the head-unit firmware is not touched (it also controls the climate system).

## Decision

- The placeholder: only the animated icon (a bridge, a running dot, a ring), centred.
- Progress lines ("Starting the desktop…", "waiting for a frame…", "desktop ready…", "recovering…") are not drawn:
  `ConnectScreen.routineTexts` from the service's resources; templates are compared by the part before `%`.
- A line stays only when the driver needs to act (unlock the phone, activate, check USB, errors): otherwise an endless
  screen with an icon would look like a hang without a reason.

## Consequences

- Car check: a photo of the screen while connecting (an item in `docs/audit/12-qa.md`).
- Test `ConnectScreenTest`.
