# 0022. The Car App host declares and takes TEMPLATE_RENDERER so navigators with a host list accept it

- Status: accepted
- Date: 2026-11-04
- Sources: stand 04.11 (Yandex Navigator 31.1.4, head-unit emulator 1280×720), `AndroidManifest.xml`, ADR 0021

## Context

2GIS accepts any host. Yandex Navigator ships the standard `hosts_allowlist_sample` from Car App Library, which holds
only the Android Auto and Automotive templates host signatures. The handshake answers our host with "Unknown host", and
the navigator opens as a window. In a window the cursor is huge and there are no hints on the head unit.

## Decision

The Car App Library `HostValidator` also accepts a host that holds `android.car.permission.TEMPLATE_RENDERER`. Nobody
declares this permission on a phone. Headswap declares it itself (`protectionLevel="normal"`) and requests it. Android 16
grants it at install. On the stand Yandex accepted the host: route, guidance, the speed limit with cameras and manoeuvre
hints on the head unit work.

Yandex's car part works only with a Yandex Plus subscription. That is Yandex's design, not ours.

## Alternatives

- Yandex as a window + the DPI fix: gives no hints on the head unit.
- Faking the Android Auto signature: impossible.

## Consequences

- If an app that declares this permission before us is installed (Android Automotive or a future Google host), the
  Headswap install may fail on a permission conflict. No phone app declares it now.
- Any Car App Library app with the standard validator accepts us. The host is built for any vendor anyway (ADR 0021).
- New versions of Car App Library or Android may tighten the protection. Then the navigator falls back to a window, the
  normal failure path.
