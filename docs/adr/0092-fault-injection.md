# 0092. Fault injection in CI: faultproxy for the simulator, fault tests for the bridge transport

Date: 2026-12-04

## Context

Stage 8 of the plan. CI checked the happy path: the head-unit simulator (pc-headunit) against a scripted
bridge, and the Kotlin transport with clean streams. Field failures are not clean: writes split at random
places, a head unit that stops reading, a pulled cable (RST, EOF in the middle of a frame), a flipped byte.
The Python simulator does not run the Kotlin session, so the two sides need their own fault tests.

## Decision

- `pc-headunit/faultproxy.py`: a TCP proxy between the bridge and the head unit (standard library only).
  Per direction (up = bridge -> HU, down = HU -> bridge): `--chop` (pieces of at most N bytes), `--stall`
  (hold bytes from AT for FOR seconds), `--kbps` (throttle), `--corrupt` (flip byte N), `--cut-after` /
  `--cut-bytes` (abort both sides: shutdown + close with linger 0), `--sessions N` (plug/unplug cycles).
  The same tool works on the stand with the real phone: phone debug-TCP -> proxy :7241 -> carlife_hu :7240.
- `tests/test_faultproxy.py` (runs in the CI simulator job): handshake survives any split; a stalled link
  delays but does not break; a pulled cable ends both sides within seconds (no waiting for the session
  duration); a corrupted header is reported as "bad outer header", not a hang; throttling holds; 100
  plug/unplug cycles cut mid-handshake leave no stuck head-unit session and no leaked threads.
- Kotlin `TransportTest`: the stream parser survives any split (1..13 bytes), a corrupted outer header
  stops parsing (raw dump) but only a real EOF closes the session and only once, EOF in the middle of a
  frame closes once without a half message, and a hanging write is visible in `writeStallMs` before it
  fails (ADR 0089).

## Consequences

- A regression in framing, close handling or stall detection fails CI instead of a drive.
- Not covered: the full Kotlin session against the simulator in CI (needs an Android emulator; the stand does
  that by hand, now with faults).
