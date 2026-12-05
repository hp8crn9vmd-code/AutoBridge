# 0067. Cover on the CR-V 6 cluster (SEMIDRIVE X9): a unique songId, a repeated MEDIA_INFO, 16 KB

- Status: accepted
- Date: 2026-11-26
- Sources: PR #214 (author — a CR-V 2026 owner), `aa/AaMeta.MetaRelay`, `CarLifeSession.sendMediaInfo`, flag `huSemidriveX9` (ch 21580005); tickets h219, h606

## Decision

- `songId` = the track number within the session instead of a constant "-1". Some head units cache the cover by it. It is
  a protocol field, not a workaround, so it applies to all head units.
- Only a repeated MEDIA_INFO changes the cover on the X9 cluster. The author tuned a 0.7 s repeat on their own car. We do
  it only for ch 21580005: other head units have no use for a duplicate, and Mazda and Bon-Auto with small packets dislike
  extra traffic.
- The repeat goes through the `cl-meta` thread and only if no newer MEDIA_INFO was sent. In the PR it went from
  `cl-sched` without a check, and on a fast switch a copy of the old track landed over the new one.
- The X9 does not show covers above ~16 KB: 25.8 KB — the CarLife icon, 13–16 KB — the cover. For the X9 the 16 KB limit
  turns on by itself; for others it is the `metaArt16k` switch.

## Consequences

Other SEMIDRIVE head units with the same problem must be added by channel.
