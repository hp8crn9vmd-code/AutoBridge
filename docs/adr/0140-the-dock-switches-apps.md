# 0140. The dock switches between running apps instead of opening them

Status: accepted

## Context

The user proposed (December 2026) that the car apps be running from the moment the car connects and the dock only switch
between them, not open them. Studying it showed a bigger problem: every dock tap started the app's main activity with
`NEW_TASK | CLEAR_TOP | SINGLE_TOP` (inherited, no recorded reason), which finishes every activity above the root. Each
switch dropped the user back to the app's first screen: the WhatsApp chat list instead of the chat, the YouTube home
instead of the video. A 6.4.9 report also showed the navigator window recreated (and Maps relaunched and lost) when the
user went back to the map after a minute in other apps: the hidden TextureView had dropped its texture and offered a new
one, and the slot released its window for it.

## Decision

1. **Switch, do not open.** Launcher apps in a car window start the way a home screen starts them:
   `NEW_TASK | RESET_TASK_IF_NEEDED` with the launcher intent (`EmbeddedDisplayPolicy.launchFlags`). An existing task comes
   to the front as the user left it and gets no new intent. A launch still starts the app when it has no task. Our own
   activities and Alice's ASSIST keep the old flags.
2. **The window survives being hidden.** When a TextureView offers a fresh texture while the slot's texture is still alive,
   the slot's texture is put back (`EmbedHost.textureKept`) instead of recreating the window.
3. **Pre-launch at connection.** Once per desktop session, 3 s after the launcher has its catalog, the dock apps (Phone and
   the chosen apps; the navigator has its own window that starts with the connection) are started one by one, 1 s apart,
   into the app window kept hidden (1x1). Pre-launch stops when the user opens an app, or when Android reports low memory
   or less than 800 MB free. An app that hands its screen to another package (ADR 0137, e.g. the Gemini app opening the
   Google assistant) is remembered and never pre-launched again, so no assistant is started unseen. Pre-launches are
   logged as `M app prewarm` and counted in the summary, not as opens.

Rejected: one live window per app. Switching would be instant, but every app would render all the time, multiplying CPU,
GPU, battery and heat, against the priority on resource use.

## Consequences

- After the first open, and for pre-launched apps from the first tap, a dock tap is a switch: the app keeps its screen.
- Android (Xiaomi especially) may still kill a background app under memory pressure; it then starts again on the tap.
- An app that hands off is pre-launched at most once (the session that learns it).
- `tools/metrics.py` shows the effect: warm opens %, open -> first frame, relaunches, memory and low-memory exits.
