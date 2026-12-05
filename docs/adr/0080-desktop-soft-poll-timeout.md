# 0080. Desktop window polls do not bring the desktop down on a timeout

Status: accepted, 01.12.2026

## Context

All calls into `DexUserService` go through one `serialized()` queue. On a timeout `releaseCurrent()` runs and the
desktop stops ("The DeX system service did not answer in time"). The background window polls (`childTaskState`,
`childFullscreen`, `childTaskPackages`, `childProducerLifetime`) only read state. But on MIUI, HyperOS and MagicOS
reading the task list while windows launch takes 2.3–3.5 s, and the desktop went down (h1488, h1559, a VW with a HONOR
on Android 17).

## Decision

Read-only polls are called with `softTimeout = true`. On a timeout such a poll throws an error and the desktop stays
alive. `EmbedHost` treats the result as unknown (-1). Input and window launches keep the hard timeout.

## Consequences

While a slow poll holds the queue, a tap behind it may not get its 2 s and still bring the desktop down. Test build
4.3.5-dextest1 worked for the user with the HONOR.
