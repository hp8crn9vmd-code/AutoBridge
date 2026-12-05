# 0036. Custom desktop colours: sliders instead of presets

- Status: accepted
- Date: 2026-11-08
- Sources: `launcher/LauncherColors`, `launcher/LauncherSettings` (`SettingsPage.COLORS`), Claude Design mockup
  "Desktop colour schemes"

## Context

The desktop was only gold: dark or light. Users want colours to match their car. Owner: "give the user a palette choice
so they can change the colour there with sliders".

## Decision

"Look › Colours": three sliders — accent hue, background hue, background saturation (0 — grey). Night and day sets are
separate; "Theme" chooses which one is shown. Brightness is not adjustable; a formula sets it, so text stays readable at
any values. The default set reproduces the current hand-made palettes `Palettes.DARK/LIGHT` without recomputation.

While the "Colours" page is open, the whole desktop shows the set being edited, even the day set at night: no separate
preview window is needed.

In the daytime the accent tints cards and buttons. Without that only the navigation button changed on a light
background (owner: "rubbish").

## Alternatives

- Six ready-made scheme tiles: the owner declined in favour of sliders. Presets based on photos of users' stock head-unit
  themes can be added on top of the sliders later.

## Consequences

Sliders move only by touch, not by the head-unit knob. The music cover and its icon in "Layers" stayed gold-brown.
