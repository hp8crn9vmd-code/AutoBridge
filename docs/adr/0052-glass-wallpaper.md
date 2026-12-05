# 0052. Desktop wallpaper only in the "Glass" style

- Status: accepted
- Date: 2026-11-21
- Sources: the owner's request for wallpaper under the glass (21.11), `launcher/WallpaperLayer.kt`, `launcher/WallpaperImport.kt`,
  `LauncherRoot.kt`, `SettingsPage.COLORS`; continues ADR 0049

## Context

In "Glass" the panels and tiles are translucent, but there is only the palette gradient beneath them. We wanted a
picture across the whole desktop with adjustable blur and dimming.

## Decision

- Wallpaper exists only in "Glass". In "Solid" the wallpaper settings are dimmed and inactive; the choice is kept.
  Default "No wallpaper": the desktop looks as before.
- Two built-in pictures (Headswap, "Mountains") were generated (fal.ai) and live in `drawable-nodpi` at 2560 px. Custom
  photos are chosen on the phone: the system file picker does not open on the head unit's virtual display. On the
  `wallpaper_pick` command `MainActivity` opens the picker, scales the photo down to 2560 px and puts it in
  `filesDir/launcher_wallpaper.jpg`; the launcher reads the file.
- The blur is applied on the picture layer (`Modifier.blur`, Android 12+), not as a backdrop blur under the glass: the
  glass stays a flat translucent fill, as in ADR 0049. The picture is slightly enlarged for this so the edges do not
  show through.
- The `WallpaperLayer` layer is drawn only once the picture is read. While it loads or with no file, the area to the
  right of the rail is painted `bgSolid`, as without wallpaper.

Rejected: a backdrop blur under every glass surface (the launcher has none); choosing a file on the head unit itself (it
does not open).

## Consequences

The wallpaper settings live on the "Look › Colours" page and are not shown in portrait, although the "Glass" style
applies there too from the saved value, so wallpaper is drawn in portrait but has to be changed in landscape.

Updated by ADR 0054: portrait has both the style and the "Colours and wallpaper" page.
