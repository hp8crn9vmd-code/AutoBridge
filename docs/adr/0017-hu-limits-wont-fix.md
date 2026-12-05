# 0017. Head-unit limitations are closed as "won't fix"; the registry

- Status: accepted (the registry grows)
- Date: 2026-10-19 (PR #40, #41 closed)
- Sources: PR #40, #41 (both about h177, closed: "cannot be solved on the app side"), cases h177, h100, h291

## Context

Some complaints come not from Headswap bugs but from limitations of the head unit itself. So that such complaints are
not analysed again, the limitations are recorded here. Details of each case are in the hNN cards.

## Decision

Closed as a head-unit limitation, not fixed in the app:

- Mazda G6S sends no touch while driving (h177); LifeAuto has the same. Clicks as taps (PR #40) and modules without 8/9
  (PR #41) did not help.
- HSAE portrait units: the head unit draws CarLife in a 16:9 window, portrait cannot be done. Advice to the user: R720.
- Honda e:NS1 without music (h100): Baidu plays, we do not. Closed without a solution; continuing needs a log from Baidu
  itself.
- Tharu XR cluster (CNS3): the head unit does not show navigation without a subscription.
- Honda Vezel (20832125, the owner's head unit): the cluster does not show the song cover and title.

## Alternatives

- A workaround in the app — tried on h177 (PR #40, #41), did not help.

## Consequences

- Such complaints get an answer with advice (R720 instead of portrait, the cable, etc.), not a task.
- The registry is revisited when a new source of knowledge about the head unit appears (a Baidu log for h100, a
  subscription to cluster data).
