# 0056. Honda XR-V 20772122: a 6 Mbit/s cap and a cut by IDR size

- Status: accepted
- Date: 2026-11-22
- Sources: h1235, `AaBridgeCore.huHonda20772122`, `CarLifeSession.honda20772122KeyFrame`

## Context

On a Honda XR-V 2022 (head-unit channel 20772122, CarLife 1.1.0) the desktop drops during a drive: write/read EIO, a
second later VBUS disappears, then DETACHED. The head unit resets the port. All drops fall in the first 4 s after an IDR
≥ 605 KiB; IDRs up to 597 KiB caused no drops. On FullHD (4.2.1) IDRs were 616–699 KiB, sessions lived 8–21 s. At 720p
and 8 Mbit/s a full-screen navigator gives 605–612 KiB. After the 6 Mbit/s thermal step IDRs were ~440 KiB and there
were no drops. The mechanism is the same as on VW ID (ADR 0008).

## Decision

A `huHonda20772122` flag by the STATISTIC_INFO channel. The starting bitrate cap is 6 Mbit/s (the placeholder too). An
IDR above 450 KB lowers the cap to ×0.75 of the current one, not below 3 Mbit/s and at most once per second. As for VW
ID, only with its own thresholds.

## Alternatives

- Changing the HONDA_VEZEL_2022 preset (R1080) for everyone: the owner's Vezel (20832125) lives on it, so no.
- A common cap for all Hondas (`huHonda`): no other channels have such drops, so only this channel.

## Consequences

h1235test1 with the user on 20.11: no drops, "no lag". Within 30 s the cap went to the 3 Mbit/s floor, IDRs then ~250
KiB. The full-screen navigator picture is slightly softer. If drops remain at 6 Mbit/s, lower the IDR threshold further.
