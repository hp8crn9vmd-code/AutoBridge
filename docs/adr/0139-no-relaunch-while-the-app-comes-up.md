# 0139. No relaunch while the app is still coming up

Status: accepted

## Context

A 6.4.9 report showed most app opens taking two launches: 17 to 35 relaunches per session, and every Dialer open in
one drive. Opening an app from the dock does two things: `EmbedHost.want` (launch the new key) and `EmbedHost.refresh`
(relaunch if the window's app is gone). The refresh ran about 65 ms after the launch, asked strictly, found the app's
existing task still behind the previous app (1) or not visible yet (3), and `needsRelaunch` launched it again. The second
launch delivers a new intent to a task that was already coming forward: wasted work, a possible activity restart, and
the double-counted opens of ADR 0137.

## Decision

- A refresh within `TaskCheck.SETTLE_MS` (1.5 s) of our own launch, with no Back pending, does not relaunch when the task
  is background (1) or not visible (3). It logs `не перезапускаю` and an `M app relaunch-skipped` line.
- "No task" (0) and unknown (-1) still relaunch, and so does anything after Back.
- Safety net: if the start poll still sees the app in the background after the settle time, it launches once more
  (at most two launches per open).

## Consequences

- An open from the dock is one launch; relaunches per session in `tools/metrics.py` should drop sharply.
- An app whose first launch really does not bring its task forward is relaunched after 1.5 s instead of at once.
