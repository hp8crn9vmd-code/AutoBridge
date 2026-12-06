# 0137. An app that hands its screen to another package stays open

Status: accepted

## Context

After Gemini became a regular app (ADR 0136), a 6.4.8 report showed it closing by itself. The Gemini app
(`com.google.android.apps.bard`) is a trampoline: `BardEntryPointActivity` starts the Google app's assistant
(`googlequicksearchbox`, robin `MainActivity`) and finishes. On the car window's child display the result is either a
task whose root is the assistant and has no Gemini activity left, or a Gemini-rooted task with the assistant on top.
`taskState` answered 0 ("no task") for the first and 1 ("in background") for the second, so:

- the watcher saw "no task" after the trampoline had been on top and closed the window about 2 s after every open
  (`app gone why=watch`, back to Home);
- a cold open never saw Gemini on top and waited the full 8 s, unconfirmed;
- a repeat show relaunched the trampoline over the assistant.

The same report counted one open twice: the start poll treats "not visible yet" (3) as on top and finishes the open, the
refresh right after asks strictly, sees 3 and relaunches, and that relaunch was counted as a new open about 100 ms later.

## Decision

- On the car window's own display (display known), a visible first task that is the app's own task (its root is the
  app) counts as on top (2), whatever activity is over the root.
- If none of the app's tasks is left there but a visible task of another package is first, `taskState` answers the new
  value 4, `HANDED_OFF`. `EmbedHost` treats it as on top unless the package on top is the app the slot showed before
  (`TaskCheck.handedOff`): an old app's task left on the display is not a hand-off. It logs the hand-off once and adds
  an `M app handoff` line.
- A display that cannot be read (display id unknown) keeps the old by-package answers: no guessing that a foreign task is
  on our screen.
- A relaunch of the same app within 1 s of its finished open continues that open (`TaskCheck.continuesOpen`): its
  confirmation is an `M app reopen` line, not a second `M app open`, and it is not added to the session summary.
- The log report adds the running session as `sessions/live-<time>.json` (`endReason` "live"), so a report made during
  a drive carries its numbers. `tools/metrics.py` reads it and prefers the finished `session-*.json` of the same
  session when a later report has it.

## Consequences

- Gemini, and any app that starts another package's screen in the car window, stays open until that screen is closed
  (Back to an empty display still closes the window).
- An app on the old by-package path (display id unreadable) still behaves as before.
- Rejected: matching Gemini's packages by name (ADR 0136 removed every Gemini special case).
