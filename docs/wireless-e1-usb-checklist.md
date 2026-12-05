# E1: USB regression on the Vezel after CarTransport

Branch `claude/wireless-e1-transport`. The same branch raises targetSdk to 37: the session checks that too (on Android 16 behaviour should not change). USB now goes through `link/StreamTransport` (the read and write code was moved from `CarLifeSession` unchanged). Nothing should change on the wire. One session in the car, about 10 minutes.

## Build

A test release build with a temporary version (for example `1.1.9-e1test1`, leave versionCode alone or +1 locally); the version edit is not committed. AA certificates in `android/app/src/main/assets/aa/` (not in git). Installs over the release.

## In the car

1. Phone unlocked, cable in the head unit's USB. Wait for AA on the head-unit screen.
2. AA is visible, the picture does not stutter. Touch: scroll a list, open the map, press a button.
3. Audio: play music (MEDIA), start navigation with a voice prompt (TTS).
4. Microphone: the voice button on the wheel, say a command, AA should recognise it.
5. Grace: pull the cable; the phone screen shows the status "USB lost, AA alive N s" with a countdown; plug the cable back within 8 s. AA should come back without a restart (log: «USB вернулся в grace-окно»).
6. Second drop: pull the cable and wait more than 8 s. The status must not hang at "alive 0 s"; after plugging the cable back the session comes up again.
7. The Headswap screen on the phone: looks as before (status card, reconnect indicator in step 5).
8. Send the report with the button (zip with logs).

## What to check in the log (compare with `logs/car-20261011-meta/headswap-20261011-161228.log`)

- A new line `сессия: транспорт=usb-aoa (<аксессуар>)` right after the video-mode description.
- New lines `WL link …` and `WL hs …` (structured phase log). There must be no other new lines.
- `видео: отправлено кадров=… сброшено=… очередь=…`: frame pace and `сброшено` (dropped; no more than 1 per session) as in the reference.
- 0 «битрейт энкодера» lines, `отброшено энкодер/гейт` 0/0.
- Drain in the AA statistics lines of the same order (4.7–7.8 MiB/s).
- Session summary: bytes received, touch, frames; the close reason when the cable is pulled is as before: «аксессуар отключён (broadcast)» or «EOF чтения (ГУ отключилось)».
- `python tools/logdigest.py <log>` passes without errors; the output is comparable to the reference.

## If something is wrong

Send the log from the report and the checklist step where it diverged. Rollback: install release 1.1.9 from the site.
