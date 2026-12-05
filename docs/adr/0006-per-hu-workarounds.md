# 0006. Head-unit workarounds are enabled by a flag per channel/model, not globally

- Status: accepted
- Date: 2026-10-14 (PR #18, #10), through 2026-10-30 (PR #113)
- Sources: PR #10, #18, #56, #72, #89, #113, case h93, `aa/AaBridge.kt:192-214`, `:412-424`, `:642-710`

## Context

1.1.6 had a global keepalive on PAUSE. A fix for Mazda and VW broke Honda (h93). Different head units drop the link for
different reasons, and a workaround can only be tried in a live car.

## Decision

Each workaround is a separate flag in `AaBridge`: `huDesayG6S`, `huVw20082120`, `huVwBt1420`, `huVwCns2Delphi`,
`huHyundaiCn7`, `huMazda20622111`, `huMobisNx4c` (`AaBridge.kt:192-214`; since ADR 0122 they live in `HuQuirks`). The
head unit is identified by `HU_INFO` (manufacturer/model/product) or `STATISTIC_INFO.channel` (`:642-710`). Flags are
reset on every new session until the head unit introduces itself again (`:412-424`). A workaround applies only to its
head unit, in test builds too.

## Alternatives

- A global keepalive (1.1.6) — a mistake, split per head unit in PR #18.
- A self-learning `PauseKeepalive` — postponed until after 3.0.0. The fork github.com/mhzsajan/headswap (a reliability
  fork based on 2.5.0, builds `2.5.0-reliability5`), file `PauseKeepalive.kt`. Idea: a channel that dropped on PAUSE
  after ≥ 3.5 s with an empty VIDEO_DATA is remembered by the "channel/transport" pair, and from then on the heartbeat is
  sent at once. It would replace the manual flags h93, h222, h224, h425, h211. Exceptions: the user's "Stop", heartbeat
  already sent, Desay G6S over USB. Postponed so as not to mix it with passthrough (SPS crop, own IDR) in 3.0: otherwise
  you cannot tell what worked and what broke. Take it as a separate test build.

## Consequences

- The VW binding had to change. At first the workaround was enabled by the head unit's BT name ("VW BT 4370",
  "VW BT 9491"), but each car has its own name, and every new owner needed another line. PR #113 moved to the firmware
  channel (20082138) with an exception for "VW BT 1420", which the workaround harms, and where the channel is shared
  with other cars — to a "channel + name" pair (`AaBridge.kt:682-690`, `VW_ID_IDR_LIMIT_HUS`).
- All Hondas behave the same in logs — their fixes cover the whole brand. VW and Mazda all differ — their fixes go per
  model or channel.
- A new workaround is added with a log line when enabled and a reset on a new session; it must not change the behaviour
  of other head units.
