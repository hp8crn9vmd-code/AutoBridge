# 0021. The desktop navigator runs through our own Car App Library host

- Status: accepted
- Date: 2026-11-04
- Sources: stand 04.11 (2GIS, head-unit emulator 1280×720), handoff `2026-11-04-car-app-host-feature`, package `carapp/`,
  `launcher/NavHostUi.kt`

## Context

A navigator in a desktop window is a phone UI: small and without manoeuvre hints for the head unit. The owner rejected
showing an Android Auto screen inside the desktop: "having AA inside makes no sense". 2GIS (and other Car App Library
navigators) has a car part: a CarAppService to which the host gives a surface and from which it gets templates and the
route. 2GIS accepts any host (HostValidator allowAll).

## Decision

Headswap itself becomes a Car App host: it finds navigators by CarAppService + the NAVIGATION category, the map is drawn
into our surface, the launcher draws templates in AA style in Headswap gold, Trip goes to the head unit as manoeuvre
hints. The host and rendering are not tied to a vendor. Invariants found on the stand:

- **visible ≠ stable.** With equal areas 2GIS hides the speed limit, cameras and the mini-map. Our cards on the left, the
  button strip on the right and the top row are subtracted from visible; stable is a further 15% of the height lower.
- **One full-screen surface.** The home-screen card shows a cut-out (TextureView.setTransform). Handing over the same
  Surface with a new size hangs 2GIS.
- **The host keeps state, as AA does.** 2GIS does not send back the selected list row or switches.
- **APP_ICON in the header is an icon, not "Back".** 2GIS puts it on the start page.
- **"Map scale" is the dpi we give the navigator.** The ceiling is the window density (160 dpi on 1280×720),
  "Auto" = ceiling / 1.5. Our cards scale with the map. The 2GIS cursor keeps one screen size at any zoom; only dpi can
  change it.
- **Headswap has no location permission of its own.** The user sets 2GIS to "Allow all the time".

## Alternatives

- A shadow AA in a window — rejected by the owner.
- The navigator as a regular window + Ildar's DPI fix — stays for navigators that reject the host.

## Consequences

- Map day/night: the 2GIS car part takes it only from the host. CarLife has no headlights, head units do not send
  CHANGE_MD_THEME. Now UNDEFINED, i.e. by the phone theme. Why not otherwise: ? (the owner's decision is open).
- The 2GIS mini-map after "scale → mini-map" is empty until settings are reopened — a 2GIS bug, not the host's. At small
  scale steps the mini-map drifts to the edge.
- 2GIS sends the manoeuvre arrow as a 64×64 PNG at any dpi.
