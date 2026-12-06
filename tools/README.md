# tools

## logdiag.py — the likely cause and what to do

Input: a user log; output: 1–3 likely causes with evidence from the log, advice
for the user and a question worth asking. Works on top of `logdigest.py`. Python 3 stdlib only,
runs the same on Windows and Linux.

```
python -X utf8 tools/logdiag.py <archive.zip | folder | file.log> [--json] [--all]
```

- `--all`: all rules that fired, not only the best 3; `--json`: facts and causes as a structure.
- Rules live as data in `logdiag_rules.json`: `markers` (regexes over the raw log; matches within
  2 s count as one event) and `rules` with `all`/`any`/`none` conditions of the form
  `[fact, operator, value]`. Operators: `== != >= <= > < ~` (regex) and `<v`/`>=v` (version).
  Facts: `m.<marker>` is the number of events; summary facts from the digest: `n_sessions`, `frames_max`,
  `aa_video_max` (video from AA, not placeholder frames), `eio_sessions`, `eio_short` (dropped over USB within ≤15 s),
  `no_gms`, `pause_eio` (EIO 3–10 s after VIDEO_ENCODER_PAUSE), `version`, `sdk`, `hu`, `channel`,
  `requested`, `ep_<drop type>`. No data (`None`) is not zero.
- `score` is the rule's confidence; `boost` adds to it; `suppresses` mutes more general rules;
  `fixed_in`: the rule does not fire if the user's version is not lower, otherwise "update" is added to the advice.
  `category: note` is a note under the causes (old version, "everything worked").
- A new cause = a new rule in the JSON and a log line from a real case in `markers`. Check:
  `python -X utf8 -m unittest tools/test_logdiag.py`.

The log line format is a contract (ADR 0016): markers match the app's log lines verbatim, including the
non-English ones that have not been migrated yet.

## metrics.py — session numbers per version, release comparison

Reads `sessions/session-*.json` from the app's report zips (6.4.7+; older zips: the `M session` log lines) and prints a
per-version table (median and worst per session). `--baseline X --candidate Y` gives each metric a verdict (better /
same / worse / not enough data, fewer than 3 sessions per side) and exits with 1 when any metric is worse. Metrics,
directions and thresholds are in `METRICS` at the top of the file. ADR 0135. Since 6.4.10 (schema 2) the `ux` block adds
the UX score, screen change and open -> first frame times, launcher jank and freezes, slow touches, crashes/ANRs, window
resizes, warm opens and battery current (ADR 0138); `sessions/live-*.json` is the session that was still running.

```
python -X utf8 tools/metrics.py <reports…> [--json]
python -X utf8 tools/metrics.py <reports…> --baseline 6.4.6 --candidate 6.4.7
```

## carmetrics.py — car numbers from testers' reports

Car on → picture, recovery after a drop and cable verdicts, pooled over any number of reports (zip, folder or log).
Prints only numbers. `scorecard.py --cars <reports…>` adds them to the scorecard. Python 3 stdlib only.

```
python -X utf8 tools/carmetrics.py <report> [<report> …] [--json]
```

## logdigest.py — a summary of a drive's logs

Compresses a Headswap log archive into a 40–80 line digest: environment, session table,
drops, fps, errors, AUTOSRV, audio and microphone, navigation, touch. Python 3 stdlib only.

```
python -X utf8 tools/logdigest.py <archive.zip | folder | file.log> [--json]
```

Input:
- a zip from the app ("Share report"/"Save archive"): `device.txt` + `logs/headswap-*.log`
  (`probe-*.log` in old versions), logs trimmed to the last 4 MiB;
- a folder with full logs taken via adb (searched recursively; `logcat-*.txt` is picked up too);
- a single `.log`.

`--json` outputs the same data as a structure; the text is built from it.

What the sections contain and where from:
1. **Environment**: `device.txt`; the head unit only from `HU_INFO` (the `аксессуар:` line is always Baidu CarLife, not the head unit).
2. **Sessions**: from `== USB_ACCESSORY_ATTACHED` / `сессия: старт` to `== РЕЗЮМЕ СЕССИИ`; duration and cause
   from the summary. `~` at the start time means the session began before the log was trimmed (time estimated). "log ended" means there is no summary.
   The AA column is the main AA session (`AA итог`, the largest data), with the count in brackets (usually the second one is
   a short "bridge stopped" placeholder).
3. **Drops**: EOF, EIO/ENODEV, BYEBYE_REQUEST, USB_ACCESSORY_DETACHED, peer closed, POWER_DISCONNECTED
   from logcat ("ignition"); events within 15 s are merged into one episode. The "no GMS" flag: EOF within ≤5 s after
   MEDIA_START (not MEDIA_PLAYBACK) with config=0 and 0 video frames.
4. **Video**: `BRIDGE видео[...]` and `видео: отправлено ... (+N за 5с)`; intervals outside 3–15 s are dropped.
5. **Errors**: `ERROR` and lines with `Exception`, digits normalised.
6–9. AUTOSRV, audio/microphone (`MIC_REQUEST` on NAVIGATION(10) is not the microphone), navigation (0x18043/0x18045,
   NAVI_NEXT_TURN_INFO), touch.

After that the scout greps the log only in windows around the times from the digest.

Test: `python -X utf8 -m unittest tools/test_logdigest.py`
