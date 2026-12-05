# 0016. Diagnostics only from the app log; the log format is a contract

- Status: accepted
- Date: 2026-10-22 (PR #99, #102), started 2026-10-14 (PR #7)
- Sources: PR #7, #99, #102, #65 (external, closed), `tools/logdiag.py`, `tools/logdiag_rules.json`, `tools/logdigest.py`, `diag/LogDiag.kt`, `android/app/build.gradle.kts:77-96`

## Context

There are hundreds of connection reports, and users cannot capture `adb logcat`. The only source is the log the app
writes itself and the user sends as an archive.

## Decision

- `tools/logdiag.py`, using rules from `tools/logdiag_rules.json`, gives 1–3 causes with evidence, advice and a
  clarifying question; `logdigest.py` summarises a drive.
- The Kotlin port `diag/LogDiag.kt` reads the same rules file; the build copies it into `assets/logdiag_rules.json`
  (`build.gradle.kts:77-96`), there is no duplicate in git. Diagnostics work offline; the log does not leave the phone
  (PR #102).
- Python and Kotlin give the same top-3 on 340 logs; the `fixed_in` rule checks the app version.
- The log line format is a contract: rules depend on markers. Lines the rules rely on are not renamed or collapsed
  without changing `logdiag_rules.json` and the tests.

## Alternatives

- Asking users for `adb logcat` — does not work in practice, rejected.
- `LogThrottle` from external PR #65: not taken while `logdigest.py`/`logdiag.py` count media lines one by one —
  collapsing lines breaks the count.

## Consequences

- Any change to log text (especially session, EIO, PAUSE and probe lines) must pass `tools/test_logdiag.py` and the
  cross-check.
- Head-unit server probe lines must not match LogDiag markers (handled in commit 7e8e44c, 0003).
- Revisit if `logdigest.py`/`logdiag.py` stop counting media lines one by one: then change both parsers at once.
