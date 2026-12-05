# 0079. "Car Wi-Fi": retry the request after an instant refusal

- Status: accepted, complements ADR 0053
- Date: 2026-11-30
- Sources: h1527 (VW Unyx, head unit "VW BT 2013", S24 A17), logs 28.11 (4.3.5) and 30.11 (h1527test1)

## Context

Android refuses the car network within tens of milliseconds without even searching for it: the head unit has not
brought up its access point yet, or the phone has its own hotspot on (the S24 cannot do both at once). There was no
retry; the next request came only on the wait timeout 10 minutes later.

## Decision

After a "no network" refusal the request is repeated after 5, 10, then every 20 s while waiting for the head unit
without a session. Only for a network the phone has joined before: for a new network the refusal may be a "no" in the
system dialog, and a retry would show it every 20 s. After a connection the pauses start from 5 s again.

## Consequences

On h1527test1 the car network was found on the 6th attempt after 77 s, then 13 minutes without drops. While the phone's
hotspot is on, retries are useless — there is no warning about it yet.
