# 0141. The pre-launch waits for a healthy link and belongs to one connection

Status: accepted (amends 0140)

## Context

The first 6.4.12 report had three short sessions (7-9 s) in a row that ended with USB EIO: the head unit stopped reading
in the first second (`LINK WEAK: запись в ГУ висит` 1.6-2.3 s), writes hung up to 5.6 s, then the link broke. The stall
started before the pre-launch (3 s after the launcher was ready), and the USB accessory was attached and detached
several times, so the pre-launch is not shown to be the cause; no earlier report had such a stall. Two things still made
it worse: the pre-launch kept starting apps (one per second) while the link was stuck, and the pre-launch key left from
the previous connection opened the hidden app window in the new connection's first second.

## Decision

- While the head unit is not reading (`Metrics.linkWeak`, from LINK WEAK until LINK OK) the next pre-launch waits 2 s, up
  to 15 times, then the pre-launch stops for that connection.
- The window takes the pre-launch key only if it belongs to the current desktop session (`currentPrewarmKey`); a new
  connection clears it before scheduling its own pre-launch.

## Consequences

- On a stuck link the phone does no optional work; a healthy connection pre-launches as before.
- Whether the early stalls come from the stand (emulator / cable) is still open; the next reports will show it.
