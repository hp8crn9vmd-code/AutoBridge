# 0144. Car windows survive a disconnect (experiment)

Status: proposed (test build; not released until a phone test confirms it)

## Context

The user asked (December 2026) to take what is useful from HSD 0.8.5 to keep app state, with app independence and
session recovery as the top priority. In AutoBridge every car window (app, navigator, assistant) is a child virtual display
of the desktop session. When the car link drops, the desktop stops and its child displays are released. The apps' tasks
on them end, so after a reconnect every app starts cold: the open chat, video or route is gone. HSD does not release
those displays. It detaches them from the car, parks them, and hands them back on the next connection.

The behaviour was studied in the dump and written again independently.

## Decision

- **Before the desktop stops** (`DelegatedDexConnector.parkChildren`, called before the gateway deactivates), the app and
  navigator windows that have a launched app detach from their Surface (`VirtualDisplay.setSurface(null)`) instead of
  being released. The assistant window is always released (`ChildParkPolicy`).
- **The parked displays live in `ChildParking`** in the `:delegated` process, which outlives one `DexUserService`. A
  VirtualDevice display is marked parked in `VdmHostLink`, so `releaseAll` at deactivate keeps it. Its owner's death
  still closes it.
- **The next session asks by slot name** (`createChildDisplayInSlot`, protocol 6). A parked display goes onto the new
  Surface, is resized if needed, and keeps its tasks. The usual launch then brings the app forward (ADR 0140).
- **The same applies within a session** (protocol 7, `parkChild`). When the launcher moves a window to a new Surface
  (a screen change gives the TextureView a new texture), the window used to be released and the app's task with it, so
  the app restarted cold in the same session. `EmbeddedSessionRegistry.park` now parks the display, and the window
  created on the new Surface takes it back at once.
- **Parked displays go first when memory is short** (6.4.14, `ChildParkPolicy.releaseOnTrim`): Android's trim
  callback (running-critical, or moderate and above in the background) releases them before Android has to kill the
  helper process.
- **A parked display is closed after 10 minutes** (`ChildParkPolicy.PARK_MS`, the user agreed to 10 minutes).
- **Measured:** `M app park result=adopted|none|lost|failed helper=same|new` and the summary fields `parkAdopts` and
  `parkMisses`.

## Open questions this test build answers

- Does Android keep the tasks on a display with no Surface (Android 16 local display, Android 17 VirtualDevice display)?
- Does the `:delegated` process survive while unbound (`helper=same`)? If not, the next step is to keep it bound during
  the parking time.

## First test result

On Android 15 (Xiaomi, local display path) every reconnect adopted both windows, the helper process survived
(`helper=same`), and YouTube came back on the same task in 12 ms. The test also showed the in-session release on a
screen change (fixed above, protocol 7), and a false `M app gone why=watch` at disconnect: the watch tick read the
lost window as a missing task. A window the registry lost is now left to reconcile.

## Consequences

- After a disconnect, the chosen apps stay in the background for up to 10 minutes, not drawing (the display is off).
- If the helper process is killed, the apps start cold, as before.
