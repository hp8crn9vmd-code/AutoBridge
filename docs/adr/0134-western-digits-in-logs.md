# 0134. Log lines always use Western digits

Status: accepted

## Context

A user log from an Arabic-language phone (6.4.5, December 2026) had lines such as
`BRIDGE видео[...]: выход в CarLife ١٨٫٦ fps`: Kotlin's `"%.1f".format(x)` and `%d` follow the default locale, so on an
Arabic phone they write Arabic-Indic digits and the Arabic decimal separator. The log tools (`tools/logdiag_rules.json`,
`carmetrics.py`, `scorecard.py`) match `\d` and `.` and silently miss such lines. More than twenty log formats use
`.format(...)` without a locale.

## Decision

- `AppLog` (`i`, `detail`, `e`) passes every line through `LogDigits.ascii`: Arabic-Indic (U+0660–0669) and Extended
  Arabic-Indic (U+06F0–06F9) digits become 0–9, U+066B and U+066C become `.` and `,`. One place covers every existing and
  future log line; a line without such characters is returned as is (no copy).
- The individual `.format(...)` calls are left alone: they are logs only, and changing each would miss the next one.
- The app UI is unaffected (ADR on Western digits in the UI is a separate rule).

## Consequences

- Arabic UI text quoted in a log keeps its letters; only its digits change, which the log reader does not need.
