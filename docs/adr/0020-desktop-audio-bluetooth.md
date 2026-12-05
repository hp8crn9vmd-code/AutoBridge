# 0020. In desktop mode audio goes over Bluetooth, music is not sent over USB

- Status: superseded by [0025](0025-desktop-audio-usb-toggle.md)
- Date: 2026-11-04
- Sources: Vezel drive on 04.11 (log `headswap-20261104-111645.log`, "USB audio off in the UI"),
  `dex/DexPrefs.kt` (`desktop_usb_playback_audio`), `dex/DesktopAudioLoopback.kt`

## Context

In desktop mode app audio could be sent to the head unit over USB: capturing the mix (media/game/unknown, and from 04.11
the navigator voice too) and sending it as the CarLife music channel. The owner tested on the Vezel with the Bluetooth
channel selected: music plays fine, navigator prompts go over Bluetooth too, everything sounds right.

## Decision

In desktop mode we drop music over USB. All phone audio, both music and the navigator voice, goes over Bluetooth (A2DP)
as for an ordinary phone in a car. To the head unit's MODULE_CONTROL MUSIC request we answer MUSIC=0.

## Alternatives

- Music over USB through mix capture — worked, but Bluetooth is better and simpler in the car. The navigator voice would
  have to be mixed into the capture separately (commit "Desktop: navigator voice into the media mix"). Bluetooth needs
  nothing.

## Consequences

- The code is not deleted but switched off: `DexPrefs.usbPlaybackAudio` is always false, the "Audio through Headswap"
  row in settings is dimmed in desktop mode with a Bluetooth caption. Mix capture (`DesktopAudioLoopback`) and the saved
  choice stay, so USB audio can come back with one edit.
- Without a Bluetooth connection to the head unit there is no audio in desktop mode: the UI needs a hint to connect the
  phone over Bluetooth.
- Android Auto mode does not change: audio stays on USB there.
