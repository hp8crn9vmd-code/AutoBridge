# 0135. Measurement lines and a per-session summary for comparing versions

Status: accepted

## Context

The user asked for logs and reports that measure everything in detail (connection speed, app behaviour, the app's own
behaviour) so they can be relied on when deciding about updates. The log is detailed, but each line has its own (mostly
Russian, ADR 0016) wording: every tool needs a regex per line, a wording change breaks a tool silently, and an Arabic phone
wrote Arabic-Indic digits (ADR 0134). There was no per-session summary and no way to compare two versions.

Options considered: more free-text lines (rejected: the same parsing problem), network telemetry to a server (rejected:
the repository is public, there is no server, and data must leave the phone only in the zip the user shares), and one
structured line format plus a summary file (chosen).

## Decision

- `metrics/Metrics`: every measurement is one line `M <area> <event> key=value … t=<ms from the session start>`, in the
  file and logcat only. Areas: `session`, `link`, `video`, `res`, `app`, `ui`, `voice`, `update`. Values are one word,
  decimals always with a dot. The existing log lines stay (logdiag rules depend on them); M lines are written next to them.
- `metrics/SessionSummary` collects a car session from the same events; at the session end it is written as the
  `M session summary` line and as `session-<time>.json` next to the logs (newest 30 kept), and the report zip carries
  the newest 20 under `sessions/`. The JSON has a `schema` number; a field is renamed only with a new schema number.
- Phase M1 events: session start/end, head unit, video INIT (and repeats), time to the first video frame, the 30 s video
  check, the 30 s resource sample (CPU, heap, native, threads, touch → frame median/p95, thermal status, throttle), app
  opens (ms, confirmed or not) and disappearances, launcher screens and resume, voice results (engine, ms, length only)
  and the clipboard result, update check/download/verification/install.
- Never measured: typed or dictated text (only its length), names, phone numbers, contacts, addresses, Wi-Fi names,
  song or video titles, keys. Package names are allowed, as in the rest of the log.

- Phase M2: the 30 s resource sample also carries the battery (level, temperature, charging; the service reads the
  sticky broadcast) and the thermal headroom; the summary has battery start/end, maximum temperature and drain per hour
  (only when not charging most of the time and the session is 10+ minutes). An app open is measured as the user sees
  it: from the first launch to "on screen" across relaunches, with the number of launches and the previous app.
- Phase M3: `tools/metrics.py` reads the session files (or the M lines of older logs), prints per-version tables and
  compares a baseline with a candidate. A metric is "worse" only when the median moves past both a relative and an
  absolute threshold with at least 3 sessions per side; any "worse" makes the exit code 1 for a release check.

## Consequences

- Not yet: the CI emulator e2e test still writes its own `e2e-metrics.txt`; bringing it to the session format is a
  later step.
- A few more log lines per 30 s; the summary file is a few KB per session.
