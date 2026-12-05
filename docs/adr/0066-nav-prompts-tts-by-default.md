# 0066. Navigator prompts go to TTS by default again

- Status: accepted, changes the default of ADR 0060; modes extended in ADR 0071
- Date: 2026-11-25
- Sources: h1455 (Hyundai ix35 HSAE 20022155), h1452 (Elantra CN7 20022179), h1450 (Vezel), `aa/NavChannel.kt`

## Context

In 4.3.4 prompts went to the VR channel by default (ADR 0060). On other head units this breaks music: HSAE answers
VR_INIT with MODULE_CONTROL MUSIC=0, the bridge pauses the AA player, and after the prompt music does not come back
(h1455). The CN7 drops MEDIA for 2–3 s on every navigator sound (h1452).

## Decision

TTS by default, as before 4.3. VR stays in "For developers" → "Navigation prompt channel" for head units that need a
separate voice volume (VW CNS3, h1318). The owner's decision on 25.11.

## Consequences

Those who did not touch the setting move to TTS from the next prompt. CNS3 users like h1318 have to enable VR by hand.
