# 0050. The Yandex Navigator and Yandex Maps window: a buffer larger than the window

- Status: accepted, not tested on a head unit
- Date: 2026-11-20
- Sources: Ildar Sadykov's HSD (`DesktopRenderPolicy.geometry`, "compact map symbols", 0.8.3), `launcher/EmbedRenderPolicy.kt`,
  `EmbedHost.reconcileInternal`, stand 20.11 (window 712×501, desktop 200 DPI)

## Context

Complaints: Navigator's yellow arrow in a window is too large. On the head-unit desktop (160–200 DPI) the map in a
window is coarse: a huge arrow and icons, few labels, a small coverage (scale bar 150 m).

## Decision

As in HSD: for `ru.yandex.yandexnavi` and `ru.yandex.yandexmaps` the child display buffer and its density grow by
`400 / DPI`, TextureView shrinks the buffer into the window, touches are recomputed by the buffer size. Limits: 3840×2160,
1280 DPI and half of the host's total pixel budget per window. Navigator is not patched, `wm density` is not touched.
The 400 DPI target was chosen by the owner on the stand out of 320/400/480: HSD's 320 still gives a large arrow, at 480
small labels cannot be read. The arrow and the labels scale together; the arrow alone cannot be shrunk this way. Buttons
are unchanged, taps are exact.

## Consequences

The phone renders the map at 2–4 times more pixels; check the load on the Vezel. Other apps are unchanged.
