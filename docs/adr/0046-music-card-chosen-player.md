# 0046. The music card shows only the player chosen on the chip

- Status: accepted
- Date: 2026-11-17
- Sources: the owner's drives 16–17.11 (Vezel, Xiaomi), `MusicController.kt`, `MusicCard.kt`, `LauncherActions.kt`

## Context

The card took any active media session. With Yandex Music not running and Telegram and Teams sessions paused, Play and
the cover led into Telegram, and the player chosen on the chip did not start.

## Decision

The card shows and controls only chip players; the choice is `musicPlayer ?: localPlayer ?: lastLocalPlayer`. If
another chip player starts playing on the phone, the choice moves to it and is remembered. Play without a session wakes
the player through MediaBrowser and MEDIA_BUTTON PLAY on its receiver; after 4 s without a session it opens the app on
the head unit. Tested on the 17.11 drive on 4.2.1-play3: Xiaomi Music came up from MEDIA_BUTTON within a second, Yandex
Music into its own session.

## Consequences

Telegram voice messages and other foreign sessions do not take over the card. A player not on the chip is not shown in
the card.
