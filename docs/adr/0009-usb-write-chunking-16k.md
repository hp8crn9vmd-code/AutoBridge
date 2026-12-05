# 0009. USB writes: header separately, body in chunks up to 16 KiB, with exceptions

- Status: accepted
- Date: 2026-10-20 (PR #89), 2026-10-30 (PR #119)
- Sources: PR #89, #119, cases h238, h242, h359, `Protocol.kt:249`, `:300-321`, `link/StreamTransport.kt:25`, `:150`, `CarLifeSession.kt:746-752`, `:1150`

## Context

Some head units stop reading USB after a packet larger than about 16 KiB. Mazda 20622111: `VIDEO_DATA` of 16518 and
19104 B hang reading, 16163 B passes. Mobis CCNC, on the contrary, expects the body in one write, the way Baidu writes it.

## Decision

- Globally: the 8-byte outer header in a separate write, the body in chunks of at most `Wire.CHUNK = 16384`
  (`Protocol.kt:249`, `writeSequence`; applied in `StreamTransport.kt:150`). This is how the Baidu head unit writes, and
  `f_accessory` is designed for it (comment in `Protocol.kt:300`, spec §1.4 `docs/carlife-protocol.md`).
- Mazda 20622111: `VIDEO_DATA` above 15000 B is split into consecutive packets (`MAZDA_20622111_MAX_VIDEO_PACKET`,
  `AaBridge.kt:2645`), the cover in `MEDIA_INFO` at most 12000 B, `send()` drops any packet above the limit with a log
  line (`CarLifeSession.kt:1150`).
- Mobis CCNC: the header and the whole inner part in two writes (`Wire.writeWhole`, `setWholeWrites`,
  `CarLifeSession.kt:603`).

## Alternatives

- For Mazda, splitting the USB write is not enough: the size of the `VIDEO_DATA` message itself is the problem, so the
  message is split. The head unit's threshold is between 16163 and 16518 B (looks like 16 KiB including headers). 15000
  is a round number with a margin; PR #89 and the h359 logs give no other reasoning.

## Consequences

- The Mazda split assumes the head unit joins the pieces before the decoder (an assumption, recorded in a code comment).
- Any new packet towards Mazda 20622111 must fit the limit, otherwise `send()` drops it (with a log line).
- In `Protocol.kt` the 16384 figure is explained only by a reference to the spec; PR #89 does not spell out the reason
  for the number.
