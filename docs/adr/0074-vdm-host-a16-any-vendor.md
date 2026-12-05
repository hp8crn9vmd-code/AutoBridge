# 0074. VirtualDevice host on Android 16: a switch not tied to the vendor

- Status: accepted, extends ADR 0033
- Date: 2026-11-29
- Sources: h1091 (Samsung A53), h1541 (vivo V2515), `dex/VdmHostPolicy.java`

## Context

The "VirtualDevice host on Android 16" switch was Samsung only (h1091). A vivo V2515 on Android 16 (h1541) has the same
trouble: the phone screen turns off on timeout, the desktop display group goes to Dozing although we hold a wake lock.
The launcher is paused, the picture on the head unit freezes, audio and touches still work.

## Decision

The switch is shown on any phone with Android 16, off by default (owner 29.11: "not tied to Samsung or every new vivo").
There is no auto-detection, as before.

## Consequences

The host on a non-Samsung Android 16 phone was not tested in a car. USB debugging is still required only on Samsung.
