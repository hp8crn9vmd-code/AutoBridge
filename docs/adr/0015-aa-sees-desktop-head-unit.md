# 0015. AA sees the head unit as "Google / Desktop Head Unit"; the car brand is not part of the head-unit identity

- Status: accepted (the Android Auto stack was later removed from AutoBridge)
- Date: 2026-10-16
- Sources: PR #39, #70, `aa/AapMessages.kt:331-335`, `:388-394`, test `AapProtocolTest.serviceDiscoveryResponseHeadUnitIdentityIgnoresCarMake` (`AapProtocolTest.kt:219`), `ui/HuApps.kt:13`

## Context

On pc-headunit on 16.10, with a brand selected, Fermata and the mirror disappeared from the AA grid. Without a brand
(`make = Google`) they are there. With another brand AA stops treating the head unit as a developer one and hides
third-party video apps.

## Decision

In `ServiceDiscoveryResponse` the `head_unit_make`/`head_unit_model` fields are always "Google" / "Desktop Head Unit"
(`AapMessages.kt:390`, `:393-394`); neither the brand nor the "My car" preset changes them (PR #70). The brand the user
picks goes only into the `make` field (default `Google`, `:335`), into `vehicleId` and into the exit-tile label in the
AA launcher. Brand choice stays and is labelled in settings ("No brand (video and YouTube via Fermata work)"). The
behaviour is pinned by a test.

## Alternatives

- Presenting as the real car's head unit entirely — rejected: the "dev head unit" apps disappear (Fermata, mirror),
  tested on pc-headunit.
- Removing brand choice altogether — not done: a user asked for it. The default is no brand.

## Consequences

- The app list on a "dev head unit" (`ui/HuApps.kt`) depends on this identity: the `head_unit_*` fields must not change
  without checking in live AA.
- The `serviceDiscoveryResponseHeadUnitIdentityIgnoresCarMake` test must stay green.
- If the user picks a brand, some video apps in AA disappear — a known price, not a bug.
