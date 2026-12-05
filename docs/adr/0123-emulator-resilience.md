# 0123. Emulator 2.4.0: recovers like a real head unit

Status: accepted

## Context

The user asked for a more realistic, robust and reliable head-unit emulator. Three behaviours differed from a car:
a damaged frame crashed the decoder thread and ended the whole session; every reconnect came after a fixed 1.5 s,
so a phone that kept failing was hammered; a phone that stopped sending left no trace in the log.

## Decision

- `DecoderRecovery`: a decoder exception (`MediaCodec.CodecException`) releases the decoder and waits for the next
  IDR; the session ends only after more than 5 failures within 10 s.
- `ReconnectBackoff`: 1.5 → 3 → 6 → 10 s between reconnects, back to 1.5 s once a session shows a picture.
- `HuSession`: 10 s without any message from the phone is logged once (`no data from the phone…`), the session keeps
  waiting as a car does; `phone talks again` marks the end of the gap.
- With ADR 0120 (the first AOA write waits up to 30 s for the phone's app).

## Consequences

- Pure logic in `proto/Resilience.kt`, covered by `ResilienceTest` and `HuSessionTest`.
