# Architecture decision records (ADR)

Decisions that cannot be seen in the code: why it is done this way, what else was tried and why it was rejected.
The code shows "how", an ADR keeps "why". One record per decision, 20–40 lines.

## When to write one

A record is needed if in half a year someone asks "why is it like this?" and the code has no answer:

- one approach was chosen out of several (transcoding vs passthrough, P2P vs hotspot);
- an option was rejected after testing in a car (and someone will want to try it again);
- an invariant was introduced that is easy to break by accident ("START only on RSP");
- a workaround for a class of head units changes common behaviour.

Not needed for a one-off fix, a rename or a text edit. Cases of specific head units live in memory (the hNN base), not here.

## How it is written

Claude writes records in the same PR where the decision is made; the owner only corrects them. The source of the "why" is
the session conversation, the PR description, a car log. If the reason is unknown, the record keeps
`Why: ? (ask the owner)`: an empty spot is better than an invented reason.

A revised decision does not rewrite the old record. The old one gets the status "Superseded by NNNN", and the new
record links to the old one.

Records are in English. Log lines quoted in backticks stay verbatim, because the log format is a contract (ADR 0016).

## Format

File `NNNN-short-latin-name.md`, numbered in order. Template — [0000-template.md](0000-template.md).

## List

| # | Decision | Status |
|---|---------|--------|
| 0001 | [The bridge is a client of the head unit's Android Auto server on 127.0.0.1:5277, without an intent into Gearhead](0001-aa-client-of-hu-server-5277.md) | accepted |
| 0002 | [No accessibility service: the user enables the head-unit server by hand](0002-no-accessibility-service.md) | accepted |
| 0003 | [Server 5277 is one-shot: never shut it down, check liveness only by a full handshake](0003-server-5277-one-shot.md) | accepted |
| 0004 | [Default video: transcoding 1280x720 / 15 fps, passthrough as an exception](0004-video-transcode-default.md) | superseded by 0018 |
| 0005 | [In passthrough the phone builds and sends the head unit its own IDR](0005-own-idr-in-passthrough.md) | accepted; removed in 0107 |
| 0006 | [Head-unit workarounds are enabled by a flag per channel/model, not globally](0006-per-hu-workarounds.md) | accepted |
| 0007 | [VIDEO_HEARTBEAT on PAUSE: an empty message every 100 ms](0007-video-heartbeat-on-pause.md) | accepted |
| 0008 | [The bitrate cap by IDR size is enabled per head-unit channel](0008-idr-size-bitrate-ceiling.md) | accepted |
| 0009 | [USB writes: header separately, body in chunks up to 16 KiB, with exceptions](0009-usb-write-chunking-16k.md) | accepted |
| 0010 | [Baidu CarLife 8.6.7 is the reference behaviour; a difference from it is a bug](0010-baidu-carlife-reference.md) | accepted |
| 0011 | [A separate thread (FeedQueue) feeds frames to the transcoder's decoder](0011-decoder-feed-thread.md) | accepted |
| 0012 | [The app updates itself from GitHub Releases](0012-updates-via-github-releases.md) | accepted |
| 0013 | [Legacy ADB mode is a separate APK with the package com.baidu.carlife](0013-legacy-adb-separate-apk.md) | accepted |
| 0014 | [Wireless CarLife: CarTransport, Wi-Fi Direct and the car network beacon](0014-wireless-transport.md) | accepted |
| 0015 | [AA sees the head unit as "Google / Desktop Head Unit"; the car brand is not part of the head-unit identity](0015-aa-sees-desktop-head-unit.md) | accepted |
| 0016 | [Diagnostics only from the app log; the log format is a contract](0016-diagnostics-from-app-log.md) | accepted |
| 0017 | [Head-unit limitations are closed as "won't fix"; the registry](0017-hu-limits-wont-fix.md) | accepted |
| 0018 | [From 3.0 video defaults to passthrough, frame rate "Auto"](0018-passthrough-default-3-0.md) | accepted |
| 0019 | [Full-screen YouTube in the launcher hides the rail; the signal is the task's requestedVisibleTypes](0019-launcher-youtube-fullscreen.md) | accepted |
| 0020 | [In desktop mode audio goes over Bluetooth, music is not sent over USB](0020-desktop-audio-bluetooth.md) | superseded by 0025 |
| 0021 | [The desktop navigator runs through our own Car App Library host](0021-own-car-app-host.md) | accepted |
| 0022 | [The Car App host declares and takes TEMPLATE_RENDERER (Yandex Navigator)](0022-car-host-template-renderer.md) | accepted |
| 0023 | [Desktop density by screen height so Gboard is not split in half](0023-desktop-density-by-height.md) | accepted |
| 0024 | [Head-unit knob and buttons in our launcher go to the app process, not injected into the display](0024-knob-in-own-launcher.md) | accepted |
| 0025 | [Desktop audio over USB or Bluetooth again, one switch for both modes](0025-desktop-audio-usb-toggle.md) | accepted |
| 0026 | [The desktop voice button opens Alice in the left panel](0026-desktop-voice-key-phone-assistant.md) | accepted |
| 0027 | [Home screen: two tiles 2:1 and 1:2, "Layers" pages the large one, ⇄ swaps them](0027-home-two-tiles.md) | accepted |
| 0028 | ["Hints on the cluster": each navigator has its own choice between car mode and a window](0028-nav-hints-toggle.md) | accepted |
| 0030 | [What "Layers" pages is chosen in the "Screen" settings: built-in views and any apps](0030-home-layers-list.md) | accepted |
| 0031 | [Telegram in a tile is launched in multi-window mode](0031-telegram-multi-window.md) | accepted |
| 0032 | [Without a status bar notifications hang as a notch; the tab and the shade grow from it](0032-hidden-status-bar-notch.md) | accepted |
| 0033 | [On Android 17 the desktop display is held by the shell VirtualDevice host; USB debugging is required](0033-android17-vdm-shell-host.md) | accepted |
| 0034 | [Alice voice only: a hidden display and a plate](0034-alice-voice-only-hidden-display.md) | accepted |
| 0035 | [Gemini by voice: the assistant key and a Google Maps catcher](0035-gemini-voice-assistant-key.md) | superseded by 0136 |
| 0036 | [Custom desktop colours: sliders instead of presets](0036-desktop-own-colors.md) | accepted |
| 0037 | [The head-unit knob goes into a full-area embedded window as DPAD arrows](0037-knob-into-windowed-apps.md) | accepted |
| 0038 | [Two-finger volume on the desktop](0038-desktop-two-finger-volume.md) | accepted |
| 0039 | [The desktop bitrate cap comes from the video mode; the own IDR is not sent when the queue is full](0039-desktop-bitrate-and-own-idr.md) | accepted |
| 0041 | [In the Chinese UI the only navigators are Amap and Amap Auto](0041-amap-chinese-navigators.md) | accepted; Chinese UI later removed |
| 0042 | [UI autotests on the head-unit stand are our own, via Windows OCR and references, no LLM](0042-own-ui-autotests-ocr.md) | accepted |
| 0043 | [Glass rail, the navigator collapses on a second tap, clock and date in "Look"](0043-glass-rail-nav-toggle-look-list.md) | accepted |
| 0044 | [Hyundai CN7: after a call the head unit itself restores audio](0044-cn7-wait-hu-music-after-call.md) | accepted |
| 0045 | [VW CNS3 20082122: calls are reported to the head unit by a flag, as on Delphi](0045-vw-cns3-20082122-calls-to-hu.md) | accepted |
| 0046 | [The music card shows only the player chosen on the chip](0046-music-card-chosen-player.md) | accepted |
| 0047 | [Bon-Auto 20362105: video in small packets and a 1 Mbit/s cap, like Mazda 20622111](0047-bonauto-20362105-small-video-packets.md) | accepted |
| 0048 | [A double "Home" on the knob opens the head-unit menu](0048-knob-double-home-hu-menu.md) | accepted |
| 0049 | ["Glass/Solid" style across the whole home screen, a new "Phone" card](0049-home-style-glass-phone-card.md) | accepted |
| 0050 | [The Yandex Navigator and Yandex Maps window: a buffer larger than the window](0050-yandex-maps-supersampled-window.md) | accepted |
| 0051 | [An app window gets the density at which it is at least 600 dp wide](0051-app-window-density-600dp.md) | accepted |
| 0052 | [Desktop wallpaper only in the "Glass" style: blur on the picture layer, a custom photo chosen on the phone](0052-glass-wallpaper.md) | accepted |
| 0053 | [Do not reconnect an already-up car Wi-Fi through a specifier: otherwise a new MAC and a new device](0053-keep-saved-car-wifi-mac.md) | accepted |
| 0054 | [Glass and wallpaper in portrait: a bottom glass strip, "Colors and wallpaper" as a separate page](0054-portrait-glass-wallpaper.md) | accepted |
| 0055 | [The navigator window gets the desktop density and "Map scale"](0055-nav-window-map-scale.md) | accepted |
| 0056 | [Honda XR-V 20772122: a 6 Mbit/s cap and a cut by IDR size](0056-honda-20772122-idr-ceiling.md) | accepted |
| 0057 | [Toyota Desay G6SA: after a call, play on MUSIC=1 from the head unit](0057-toyota-desay-resume-on-music1.md) | accepted |
| 0059 | [Hyundai CN7: SPS/PPS on FRAME_RATE_CHANGE, the desktop placeholder with the encoder's SPS](0059-hyundai-cn7-sps-on-frame-rate-change.md) | accepted |
| 0060 | [Navigator prompts in the CarLife VR channel: a separate volume on the head unit](0060-nav-prompts-in-vr-channel.md) | accepted, default superseded in 0066 |
| 0061 | [Desktop: pause the player as soon as the session drops](0061-desktop-pause-on-link-close.md) | accepted |
| 0062 | [The left rail hides on a swipe on the head-unit screen: caught in the bridge without delaying the touch](0062-rail-swipe-hide.md) | accepted |
| 0063 | [A player plate over the full-screen navigator](0063-nav-player-plate.md) | accepted, consequences changed in 0068 |
| 0063 | [New Year look: presets, garland, countdown in the clock tile](0063-new-year-ui.md) | accepted |
| 0064 | [MainActivity debug commands only in debug; in release an allowlist](0064-debug-cmds-debug-only.md) | accepted |
| 0065 | ["Hide numbers" on the home screen](0065-hide-caller.md) | accepted |
| 0066 | [Navigator prompts go to TTS by default again](0066-nav-prompts-tts-by-default.md) | accepted |
| 0067 | [Cover on the CR-V 6 cluster (SEMIDRIVE X9): a unique songId, a repeated MEDIA_INFO, 16 KB](0067-semidrive-x9-media-info-repeat.md) | accepted |
| 0068 | [The player plate on our Car App host too](0068-nav-player-plate-car-host.md) | accepted |
| 0069 | [Honda XR-V 20772122: a large IDR is not sent to the head unit, minimum I-frame QP, a learned cap](0069-honda-20772122-idr-qp-cut.md) | accepted |
| 0070 | ["Over the air": one of four methods is chosen once, the box is picked like a Bluetooth device](0070-wireless-mode-choice.md) | accepted |
| 0071 | [Navigator prompts: three modes in "Sound and microphone"](0071-nav-prompts-three-modes.md) | accepted |
| 0072 | [Activation and swiping away from Recents: the "Hide Headswap from Recents" setting](0072-hide-from-recents.md) | accepted |
| 0073 | [Silent re-activation on open and port 5555 on all brands](0073-auto-reactivate.md) | accepted |
| 0074 | [VirtualDevice host on Android 16: a switch not tied to the vendor](0074-vdm-host-a16-any-vendor.md) | accepted |
| 0075 | [smartBox flasher in the app: files from GitHub, md5 in the code, reboot with a retry](0075-box-flasher.md) | accepted |
| 0076 | ["Mode" screen: everything on one page, manual port entry is primary](0076-mode-screen-one-page.md) | accepted; AA part later removed |
| 0077 | [Audio not through Headswap: the bridge itself pauses music during speech](0077-bt-assistant-music-pause.md) | accepted |
| 0078 | [Prompts in the VR channel: 400 ms of silence after VR_INIT on all head units](0078-nav-vr-preroll.md) | accepted |
| 0079 | ["Car Wi-Fi": retry the request after an instant refusal](0079-car-wifi-retry.md) | accepted |
| 0080 | [Desktop window polls do not bring the desktop down on a timeout](0080-desktop-soft-poll-timeout.md) | accepted |
| 0083 | [The desktop is recreated on the restarted VDM host after the host dies when the screen turns off](0083-vdm-host-death-recovery.md) | accepted |
| 0084 | [App tasks return from the desktop into the app slot window: an 8 s catcher, as for Alice](0084-app-slot-pullback.md) | accepted |
| 0085 | [Seven-app sidebar, own launcher only, English and Arabic](0085-seven-app-sidebar.md) | accepted |
| 0086 | [Car screen rebuilt: sidebar + one app](0086-car-screen-rebuild.md) | accepted |
| 0087 | [Video in three columns: car asks / applied / measured](0087-video-report.md) | accepted |
| 0088 | [Encoder ladder with a real trial and memory per head unit](0088-encoder-ladder.md) | accepted |
| 0089 | [Link resilience: priority send queue, write-stall watch, single close](0089-link-resilience.md) | accepted |
| 0090 | [Desktop settings remembered per head-unit screen](0090-screen-profiles.md) | accepted |
| 0091 | [Production signing: release key in GitHub Secrets, lab build for the tablet](0091-release-signing.md) | accepted |
| 0092 | [Fault injection in CI: faultproxy for the simulator, fault tests for the bridge transport](0092-fault-injection.md) | accepted |
| 0093 | [CarLife head-unit emulator: the `:emulator` module, USB AOA first](0093-carlife-hu-emulator.md) | accepted |
| 0094 | ["Glass" car home screen: Phone, Maps, four apps, Gemini Live](0094-glass-home.md) | accepted |
| 0095 | [Gemini opens as a window; the in-app panel is a narrow glass capsule](0095-gemini-window-glass-sidebar.md) | superseded by 0136 |
| 0096 | [Voice input instead of the keyboard in app windows](0096-voice-type-instead-of-keyboard.md) | accepted |
| 0097 | [Glass motion at ~8 steps per second, the in-app panel is static](0097-glass-motion-budget.md) | accepted |
| 0098 | [App full screen, an iPhone-like dock instead of the side panel](0098-iphone-dock.md) | accepted |
| 0099 | [Home screen: sky by time of day, clock and a dock of six apps; Gemini removed](0099-dock-home-sky.md) | accepted |
| 0100 | [An assistant on the Gemini Live API inside AutoBridge](0100-gemini-live-assistant.md) | accepted; removed in 0101 |
| 0101 | [An Apple-like dock always at the bottom, "two windows", no motion; Gemini Live removed](0101-apple-dock-split.md) | accepted |
| 0102 | [Plan phase 1: "two windows" by orientation, a large head-unit request with the same ratio, resilience and report privacy](0102-phase1-adaptive-split-and-resilience.md) | accepted |
| 0103 | [Plan phase 2: end-to-end protocol test against the head-unit emulator, session metrics, dependency verification](0103-phase2-e2e-and-session-metrics.md) | accepted |
| 0104 | [Plan phase 3: big files are split by responsibility, without behaviour change](0104-phase3-core-split.md) | accepted |
| 0105 | [Honda e:NS1: a square 1080×1080 frame over the whole CarLife window, a car preset](0105-ens1-square-full-area.md) | accepted, waits for the car test |
| 0106 | ["Stable release" plan, phase 02: removing dead code and settings without effect](0106-stable-02-dead-code.md) | accepted |
| 0107 | [Remove the own IDR in passthrough (IdrSplice, IdrIntra, RefDecoder)](0107-remove-own-idr-splice.md) | accepted |
| 0108 | [Phase 02, step 3: Android Auto leftovers and the dead "Apps for video" block](0108-stable-02-aa-leftovers.md) | accepted |
| 0109 | [Phase 02, step 4: splitting big files, in portions](0109-stable-02-split-big-files.md) | accepted |
| 0110 | [Phase 07, step 1: remove "AA interface scale" (`aaDensity`)](0110-stable-07-remove-aa-density.md) | accepted |
| 0111 | [Phase 07, step 2: bring back "Tell the head unit about calls" (`callsToHu`)](0111-stable-07-rewire-calls.md) | accepted, waits for the car test |
| 0112 | [Phase 07, step 3: the session settings ledger (`SettingsLedger`)](0112-stable-07-settings-ledger.md) | accepted |
| 0113 | [Head-unit emulator: CarLife over Wi-Fi and a tablet instead of a PC for `adb tcpip 5555`; FT study](0113-emulator-wifi-and-adb.md) | accepted |
| 0114 | [Head-unit emulator: FT compatibility, ADB over USB and Wi-Fi (tcpip, shell)](0114-emulator-ft-and-adb-wifi.md) | accepted |
| 0115 | [The head-unit connect screen: the AutoBridge icon only](0115-connect-screen-icon-only.md) | accepted |
| 0116 | [Activation with "USB debugging" only, via 5555 (no wireless debugging)](0116-usb-only-activation.md) | accepted |
| 0117 | [A USB connection starts the bridge in the background, without the app window](0117-background-usb-start.md) | accepted |
| 0118 | [The head-unit dock at any of the four edges (instead of the fake "left/right")](0118-dock-four-sides.md) | accepted |
| 0119 | [Android lint in CI with a baseline](0119-lint-in-ci.md) | accepted |
| 0120 | [Head-unit emulator: the first AOA write waits up to 30 s for the phone](0120-aoa-first-write-patience.md) | accepted |
| 0121 | [USB session drop with the cable in: reopening the accessory](0121-usb-reopen.md) | accepted |
| 0122 | [Heavy `aa/` refactor — after the car test](0122-aabridge-split-deferred.md) | accepted |
| 0123 | [Emulator 2.4.0: recovers like a real head unit](0123-emulator-resilience.md) | accepted |
| 0124 | [Emulator: no CarLife while ADB owns the USB link, no heartbeat before the phone speaks](0124-emulator-adb-and-first-message.md) | accepted |
| 0125 | [Phone UI: navy glass palette with a blue accent](0125-phone-ui-navy-glass.md) | accepted |
| 0126 | [User space only: what root projects get from Magisk and boot services, AutoBridge gets from Android APIs](0126-user-space-only.md) | accepted |
| 0127 | [AutoBridge touches only its own tasks: never close or move the user's phone tasks by package name](0127-task-ownership.md) | accepted |
| 0128 | [The phone's keyboard in app windows by default, voice only as a choice](0128-car-keyboard-in-app-windows.md) | accepted |
| 0129 | [Car windows use the app's copy from another profile automatically](0129-profile-copy-in-car-windows.md) | accepted |
| 0130 | [Compact car dock with large touch cells, quieter home clock](0130-compact-car-dock.md) | accepted |
| 0131 | [Resume the last map or app after a short break](0131-resume-after-reconnect.md) | accepted |
| 0132 | [Updates install only with a verified checksum and the installed app's key](0132-verified-updates-only.md) | accepted |
| 0133 | [Voice input puts the previous clipboard back after pasting](0133-voice-type-restores-clipboard.md) | accepted |
| 0134 | [Log lines always use Western digits](0134-western-digits-in-logs.md) | accepted |
| 0135 | [Measurement lines and a per-session summary for comparing versions](0135-measurement-lines-and-session-summary.md) | accepted |
| 0136 | [Gemini is a regular app: no special handling](0136-gemini-is-a-regular-app.md) | accepted |
| 0137 | [An app that hands its screen to another package stays open](0137-app-hands-its-screen-to-another-package.md) | accepted |
| 0138 | [User-experience measurements](0138-user-experience-measurements.md) | accepted |
| 0139 | [No relaunch while the app is still coming up](0139-no-relaunch-while-the-app-comes-up.md) | accepted |
| 0140 | [The dock switches between running apps instead of opening them](0140-the-dock-switches-apps.md) | accepted |
| 0141 | [The pre-launch waits for a healthy link and belongs to one connection](0141-prewarm-waits-for-a-healthy-link.md) | accepted |
| 0142 | [The frame rate follows link congestion](0142-frame-rate-follows-link-congestion.md) | accepted |
| 0143 | [CR-V 2026 on the cable: "Auto" takes the wide screen](0143-crv-2026-wired-auto-takes-the-wide-screen.md) | accepted |
| 0144 | [Car windows survive a disconnect (experiment)](0144-car-windows-survive-a-disconnect.md) | proposed |
| 0145 | [A slow poll does not stop the desktop](0145-a-slow-poll-does-not-stop-the-desktop.md) | accepted |
| 0146 | [Honda e:NS1: the desktop takes the size the head unit asks for](0146-ens1-desktop-follows-the-head-unit-request.md) | accepted |
