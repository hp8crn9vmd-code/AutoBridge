# 0025. Desktop audio over USB or Bluetooth again, one switch for both modes

- Status: accepted, supersedes 0020
- Date: 2026-11-05
- Sources: complaints after beta 7 (4.0), h658 (Desay G6SA RAV4 drops A2DP when CarLife starts), `dex/DexPrefs.kt`,
  `ui/SettingsScreen.kt` (`refreshUsbAudio`)

## Context

In beta 7 all desktop audio went over Bluetooth (ADR 0020). On many head units Bluetooth audio and CarLife do not work
together: the sound goes to the phone speaker.

## Decision

The choice comes back. The "Audio through Headswap" row is active in desktop mode again and controls both modes:
`DexPrefs.usbPlaybackAudio` reads and writes the same `usbAudio` key as AA mode. On by default — audio over USB/Wi-Fi.

## Alternatives

- A separate switch for the desktop — an extra row, and the car is usually the same in both modes.

## Consequences

- Audio capture comes only from an activation with the switch on. Those who activated in beta 7 get a hint in settings
  to activate again; until then audio goes over Bluetooth.
- The old `desktop_usb_playback_audio` key is no longer read.
