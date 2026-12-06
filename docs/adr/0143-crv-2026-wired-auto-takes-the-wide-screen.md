# 0143. CR-V 2026 on the cable: "Auto" takes the wide screen

Status: accepted

## Context

The HSD 0.8.5 dump (see ADR 0142) has a rule for the Honda CR-V 2026 presets. On the cable, with the desktop size on
"Auto", a VIDEO_ENCODER_INIT asking for 1024×768 (or for no size) gets a 1920×720 desktop. The CR-V 2026 screen is
1920×720 (`CarPreset`), so a 4:3 desktop would be stretched or boxed. AutoBridge's CR-V presets already choose WIDE_HD
(1920×720), so this only matters when a CR-V user puts the video size back on "Auto".

## Decision

`DesktopVideoSelection.resolve(..., crvWired)` takes 1920×720 for a 1024×768 or 0×0 request, but only when all of these
hold:

- the size is "Auto";
- the CR-V 2026 preset is chosen (`crvDesktopPacing`);
- the link is not Wi-Fi;
- the phone's encoder accepts 1920×720.

The choice is locked for the session like any "Auto" choice.

## Consequences

- Only the CR-V 2026 presets. Other Hondas ask for their real size. This is a head-unit quirk, not a brand rule.
- Not confirmed with a CR-V log in AutoBridge. The request sizes come from HSD's code, not from a tester.
