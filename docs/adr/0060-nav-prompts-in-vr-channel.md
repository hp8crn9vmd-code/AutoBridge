# 0060. Navigator prompts in the CarLife VR channel: a separate volume on the head unit

- Status: accepted; the VR default was replaced by TTS in ADR 0066; modes extended in ADR 0071
- Date: 2026-11-23
- Sources: h1318 (VW Tiguan L Pro, CNS3 channel 20082141; log 21.11, the owner's checks 20–23.11), `aa/NavChannel.kt`,
  `AaBridgeCore.sendNavViaVr` / `closeNavVr`, `dex/DesktopAudioLoopback.kt`, `DesktopAudioCapture.runNav`

## Context

Navigator prompts went to the CarLife TTS channel (4) with MODULE_STATUS NAVI=1, as Baidu does. Head units (VW CNS3,
Honda) play them with the same "music" slider: turn music to zero and prompts vanish too. The CarLife protocol has no
volume messages; the head unit picks the slider. In launcher mode the navigator voice was even mixed with music in one
AudioMix and went to MEDIA.

## Decision

- A "Navigation prompt channel" setting ("For developers" screen), **VR** by default: AA SPEECH goes to the VR channel
  (VR_INIT 16 kHz mono → VR_DATA), without NAVI=1 and without VR=1. 1500 ms after the phrase ends, VR_STOP and
  MODULE_STATUS VR=0 on any head unit (insurance against the volume sticking on voice, h425). TTS is the old path.
- After VR_STOP, MEDIA prompts again through INIT + MUSIC=1 on the first data: CNS3 kills its music source on a VR stream
  and does not bring it back itself (until going to the head unit's "Music" menu and back).
- In an AA voice session (the head-unit microphone open) ch4 does not go into the prompt VR path: in the 21.11 log the
  "listening" chime went there, and VR_STOP + VR=0 killed the open session. The launcher's Alice panel also holds prompt
  VR=0.
- Launcher: a second AudioMix of the same policy by **navigator app uids** (`NavigatorPick.KNOWN` + `KNOWN_ZH`); the
  main mix excludes those uids (`excludeMixRule`). Selecting by usage does not work: Yandex Navigator speaks prompts as
  USAGE_MEDIA/CONTENT_TYPE_SPEECH and does not set NAVIGATION_GUIDANCE (stand 20.11). A 400 ms silence gate → SPEECH
  START/STOP, downmix 48 kHz stereo → 16 kHz mono. If the mix was not created — one mix as before.

## Alternatives

- Keeping TTS: Baidu does it, but there is no separate volume.
- Sending prompts to VR with MODULE_STATUS VR=1: opens the voice UI on the head unit.
- Selecting the launcher voice by usage NAVIGATION_GUIDANCE: Yandex does not set it.

## Consequences

On CNS3 (h1318) and the Vezel the slider during a prompt is "voice", music is adjusted separately (confirmed by the user
and the owner on 23.11). The price: during the phrase the head unit mutes music entirely instead of ducking — that is how
it handles the voice channel. The launcher navigator's sound (including clicks and other sounds from the same app) goes
to the voice channel. The VR channel was not tested on other head units — rollback to TTS in settings without
reinstalling. The stand (`carlife_hu.py --view`) plays the VR channel and models the head unit's two volumes ("Vol−/Vol+":
Music/Voice).
