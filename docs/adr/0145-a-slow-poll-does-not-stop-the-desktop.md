# 0145. A slow poll does not stop the desktop

Status: accepted

## Context

All calls to the delegated `DexUserService` run one at a time on one thread. Each call has a timeout. When a timeout
passes, the service treats the thread as hung: it releases the desktop and, if that fails too, ends its process. The
car screen then shows "desktop connection lost".

A car test on a Honor phone (Android 14) lost the desktop in the middle of a drive this way. A read-only task poll
for the navigator window took 5.7 s inside Android. A desktop touch queued behind it reached its 2 s input timeout
without ever starting, and the desktop was torn down although nothing was hung. A similar slow poll was seen on MIUI
before (h1488, 3.4 s), which is why polls already use a soft timeout. But a soft timeout covers only the poll itself,
not the calls queued behind it.

## Decision

- A call whose timeout passes **before it started** keeps waiting while the call running on the thread has run less
  than 15 s (`QueueWait`, `HUNG_MS`). The input arrives late, in order, and the desktop stays.
- A call that **started and ran too long**, or that waits behind a call running 15 s or more, stops the desktop as
  before. A real hang still ends the session.

## Consequences

- During a slow poll, touches and keys are delayed instead of lost, and the session survives.
- Every call to the service now records when it started (one volatile field).
