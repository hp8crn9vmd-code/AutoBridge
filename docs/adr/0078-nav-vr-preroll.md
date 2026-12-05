# 0078. Prompts in the VR channel: 400 ms of silence after VR_INIT on all head units

- Status: accepted, complements ADR 0060 and 0071
- Date: 2026-11-30
- Sources: the owner's log of 30.11 18:28–18:33 (Vezel, desktop, audio over USB, "VR" mode), `aa/AaBridge.kt` (`sendNavViaVr`)

## Context

Owner: in "VR" mode the start of a prompt is swallowed. In the log speech comes right after VR_INIT: a loud packet
already after ~25 ms, no silence. Meanwhile the head unit mutes music and opens the voice path — the first syllables are
lost. For TTS the same was cured by a pre-roll on VW (h222); the VR path did not get it.

## Decision

After the prompt's VR_INIT — zeros, 400 ms by default on all head units: "VR" mode is enabled by hand, and an extra
0.4 s before a phrase is harmless. The "Silence before a prompt" setting overrides the value for VR too; "None" turns it
off.

## Consequences

A prompt in "VR" sounds 0.4 s later. Not tested in a car whether 400 ms is enough for the Vezel.
