# 0146. Automatic report upload to a private repository

Status: accepted

## Context

Reports reach the developer only when a tester taps "Share report" and sends the zip by hand. Many drives are never
reported, so `metrics.py` compares releases on a handful of sessions and crashes are found late. The user asked for
the log and reports to go to GitHub automatically after every session, to drive development. ADR 0135 had rejected
network telemetry because the app repository is public and there was no server; data was to leave the phone only in a
zip the user shares. The user then created the private repository `hp8crn9vmd-code/AutoBridgeReport` for this.

## Decision

- After every CarLife session (`CarLifeSession` close, 3 s later so the last lines are in the file) the report zip
  from `LogShare.buildZip` (`device.txt`, the 2 newest logs, `sessions/*.json`, `wireless.log`, MACs masked) is
  queued in `filesDir/report-outbox` (at most 10, oldest dropped) and sent with `PUT /repos/{repo}/contents/…` to
  `reports/<version>/<yyyy-MM>/<time>-<model>-<install id>.zip`. The install id is random per install.
- A failed send stays queued and goes out at the next session end or app start. 401/403/404 pause uploading until the
  settings change; 422 (the path exists after a lost answer) counts as sent.
- **No token in the APK.** A token that can write a private repository can also read it, and anyone can unpack a
  public APK, so a built-in token would expose every report. The developer pastes a fine-grained token (Contents: read
  and write on the reports repository only) on the developer screen; it lives in a private prefs file, is never logged
  and is not in the report. Without it nothing is uploaded: ADR 0135 still holds for every other install.
- The reports repository's own workflow (`Analyze reports`) runs `tools/logdiag.py`, `logdigest.py`,
  `carmetrics.py` on every new zip, rebuilds `analysis/metrics.md` with `metrics.py`, and opens an issue for a report
  whose log has a crash or ANR.

## Alternatives

- Issues in the public AutoBridge repository: device data would be public; rejected.
- A built-in token for every user: see above; rejected.
- A relay server (for example a Cloudflare Worker) that holds the token and accepts uploads from every install: the
  only way to collect from all testers safely; it needs a consent switch in the UI and a service to run. Not done now;
  the question of who uploads was left open by the user.

## Consequences

- Upload works on the developer's (and trusted testers') phones after a one-time setup; sessions there reach the
  reports repository with no tap.
- Each session costs one upload of a few hundred KiB to a few MiB on any network (the user chose "after every
  session", not Wi-Fi only).
- The developer screen gained a "Reports to GitHub" block reusing the existing components; there was no design mockup
  for it.
