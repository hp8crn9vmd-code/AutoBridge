# 0003. Server 5277 is one-shot: never shut it down, check liveness only by a full handshake

- Status: accepted (the home-screen probe is checked in the 3.0 beta)
- Date: 2026-10-24
- Sources: PR #108, #118, `aa/AaServerCheck.kt:38-45`, `aa/AaProbe.kt:11`, `aa/AapSession.kt:53-55`

## Context

The AA head-unit server goes dead after any session closes: it needs a manual restart. A bare `connect`/`close` on 5277
breaks it too: TCP is accepted, but `VERSION_RESPONSE` never comes again (24.10). A short "handshake → SDR → ByeBye"
probe is harmful: the next connection got 27 s of `ECONNREFUSED`. Without an accessibility service (0002) nobody can
restart it.

## Decision

- A session is always closed properly: ByeBye, `shutdownOutput`, read to EOF, `close` (`AapSession.kt:53`).
- The automatic probe at start was removed; the probe stayed as a button in "For developers" (PR #108), diagnostics go
  through `AaProbe` with ByeBye.
- The server status on the home screen is computed by a probe when the screen opens (PR #118) instead of a fake "Ready
  to drive" flag. The probe is a real AA session up to channel opening, held for `HOLD_MS = 1000` and closed with ByeBye
  (`AaServerCheck.kt:141`); closing exactly at SDR hangs the server (comment `AaServerCheck.kt:42`).
  The idea of not waiting for video but closing a session with NATIVE focus 1 s after AuthComplete came from Dima;
  tested clean 3/3.
- The bridge waits for a running probe to end before connecting (`AWAIT_MS`).

## Alternatives

- A bare connect as a liveness probe — breaks the server, rejected after the 24.10 test.
- An "SDR + ByeBye" probe — hangs the server: 85+ s without `VERSION_RESPONSE` (reproduced).

## Consequences

- Any new probe or diagnostic must complete the whole handshake and close properly.
- The "SDR + ByeBye" probe (85+ s of silence, note of 30.10) is the old variant. It was replaced by a full short session
  held for 1 s (6 clean runs in a row), which is what the 3.0 beta ships. Final confirmation is the 3.0 beta: if
  "AA no VERSION_RESPONSE" appears after opening the home screen, start with this probe.
