# 0047. Bon-Auto 20362105: video in small packets and a 1 Mbit/s cap, like Mazda 20622111

- Status: accepted
- Date: 2026-11-18
- Sources: h1063, h1111, `AaBridgeCore.huBonAuto20362105`, `CarLifeSession.huSmallPackets`

## Context

On a Mitsubishi Outlander with a Bon-Auto head unit (channel 20362105, protocol 1.1) the bottom of the screen is block
mush at any resolution and mode. Key frames on this head unit are 20–80 KB in one `VIDEO_DATA`. Looks like Mazda
20622111 (ADR 0009): the head unit cannot digest a packet above ~16 KiB.

## Decision

A `huBonAuto20362105` flag by channel. It enables the same as for Mazda: `VIDEO_DATA` above 15000 B is split into
consecutive packets, the cover ≤ 12 KB, other packets above the limit are not sent. Plus a 1 Mbit/s bitrate cap. Test
h1111test2 with h1063 (desktop): "the artefacts are gone"; on release 4.2.2 they came back.

## Alternatives

- Only splitting or only the cap. In the h1063 test both were on; the log cannot tell which helped. Both kept.

## Consequences

Splitting does not cure USB drops (EIO) on this head unit: 2 drops in 10 min in the test. That is a separate problem.
