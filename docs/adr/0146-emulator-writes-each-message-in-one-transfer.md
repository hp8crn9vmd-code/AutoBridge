# 0146. The tablet emulator writes each CarLife message in one USB transfer

- Status: accepted
- Date: 2026-12-12
- Sources: Bridge log `HeadSwapDesk-20261212-180038` (Xiaomi 2508CRN2BE, emulator `AutoBridgeEmu01`), `android/emulator/src/main/java/com/autobridge/emulator/proto/HuEngine.kt` (`writeLoop`)

## Context

The emulator wrote the 8-byte outer header and the inner message in two bulk transfers, the way Baidu head units
write AOA (ADR 0009 describes the phone's side). In a 30-minute session the phone lost a 12-byte transfer several
times: at the start of a session, behind a heartbeat left over from the previous session, and after the tablet
stopped reading video for up to 56 s. Each loss left a header without its inner part, so every later frame was
shifted. The phone's parser then stopped understanding the emulator, and USB dropped seconds later (`EIO`/`ENODEV`).

## Decision

`HuEngine.writeLoop` builds the whole outer frame (`Frames.outer`) and writes it with one `io.write`. `AoaLink`
still splits a write larger than `AoaLink.CHUNK` (16 KiB), which only happens for microphone PCM.

## Alternatives

- Keep two transfers to stay byte-for-byte like a Baidu head unit. Rejected: a lost transfer then breaks message
  boundaries, and the emulator is used for long stand sessions where that ends the run. The phone's parsers read a
  byte stream and accept both forms; Mobis CCNC already sends header and body together (ADR 0009).
- Make it a per-profile switch. Not done: no profile depends on split writes so far. Add one if a car is found whose
  phone-side behaviour depends on them.

## Consequences

- The emulator no longer reproduces split header and body transfers; `pc-headunit/carlife_hu.py` already sends whole
  frames over TCP. Phone-side handling of split frames is covered only by the app's unit tests.
- The phone-side fix for the same logs (resync after a lost transfer) is in Bridge 0.7.6, not in this repository.
