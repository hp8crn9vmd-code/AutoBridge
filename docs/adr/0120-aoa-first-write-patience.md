# 0120. Head-unit emulator: the first AOA write waits up to 30 s for the phone

Status: accepted

## Context

Audit P2: the tablet log showed five failed USB connections with "USB write failed (the phone is not reading)" before a
working session. The cause is in the emulator code: the phone has already switched to accessory mode, but the app has
not opened it yet (starting, a permission dialog). The head unit's first write waited 3 s, dropped the link and started
over: each cycle waits for the phone again. Real head units wait in this phase.

## Decision

`AoaLink.write`: while the phone has sent no byte and less than 30 s have passed since opening (`WritePatience`), a
write timeout means a 250 ms pause and a retry of the same chunk, not a drop. After the first byte from the phone a
timeout drops the link, as before.

## Consequences

- A cold connection: one session instead of a series of reconnects; no false "the phone is not reading" in the log.
- If the app is not on the phone, the error appears after 30 s instead of 3.
- The phone side was sped up separately: ADR 0117 (starting the bridge without a window).
