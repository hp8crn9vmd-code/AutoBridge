# 0083. The desktop is recreated on the restarted VDM host

Status: accepted, 02.12.2026

## Context

vivo on Android 16 restarts adbd every time the phone screen turns on or off (h1598, vivo I2507). The shell
VirtualDevice host dies, `VdmHostRestart` brings it back in 1.7–2.9 s, but the desktop display disappeared together with
the host, input got "Display already closed", and the desktop ended with a placeholder: recovery waited only for
`DeadObjectException`.

## Decision

`VdmHostLink` remembers displays lost with the host's death, and calls to them fail with `HOST_RESTARTING`. The
connector reports `DesktopFailure.VDM_HOST_RESTARTING`: recovery runs over Wi-Fi as well as with the screen off and
locked (`HELPER_UNAVAILABLE` still needs USB and the screen on), `DesktopRecoveryPolicy` recreates the desktop, and the
new display waits for the restarted host. The budget of two attempts is renewed if the desktop lived 30 s after the last
one. All of this only on vivo (`VdmHostRestart.isVivo`), as is the pinned port 5555 with mandatory USB debugging: other
phones behave as before.

## Consequences

Every time the screen turns off there is a 2–3 s pause on the head unit while the desktop is recreated. If the host does
not come up, the desktop goes to a regular display and turns off with the phone, as before.
