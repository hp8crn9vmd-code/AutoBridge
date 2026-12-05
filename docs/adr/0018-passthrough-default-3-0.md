# 0018. From 3.0 video defaults to passthrough, frame rate "Auto"

- Status: accepted
- Date: 2026-11-01
- Sources: PR #129, supersedes 0004, `aa/AaSettings.kt` (`transcode`, `migrateTo30`), `aa/FpsSetting.kt`, `aa/CarPreset.kt`, `ui/Upgrade30Notice.kt`

## Context

Passthrough with our own IDR (0005) and the SPS crop (#120) works on Vezel, VW, Tucson/Mobis, Corolla Cross, Mazda G6S.
Transcoding heats the phone, drains the battery and adds ~60 ms of latency.

## Decision

Passthrough is the default: `transcode = false`, `FpsSetting.DEFAULT = AUTO`; all "My car" presets are on passthrough
and "Auto" too, resolutions unchanged. The exception is Elantra 7 (CN7 head unit): passthrough flickers (h638); the
preset sets transcoding 1280×480 at 15 fps, and without the preset the bridge itself enables transcoding by the
`huHyundaiCn7` flag (as for Pioneer RM56 and Mobis CCNC). Upgrading users are migrated once by `AaPrefs.migrateTo30()`
(from MainActivity and BridgeService, in case of a USB start). A "Video passthrough" dialog is shown once: if something
is wrong — enable transcoding, as before.

## Alternatives

- Changing only the default value — no: those who had touched the switch would keep transcoding.

## Consequences

- In passthrough AA sets the frame rate and the bitrate is not adjustable (0008).
- The migration overwrites the previous fps choice with "Auto". The CR-V presets (h72: stripes on "Auto") and Outlander
  (h10, h41: worked at 15) need checking with the new values.
