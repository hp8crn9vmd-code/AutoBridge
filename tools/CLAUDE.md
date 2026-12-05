# tools/ — log analysis

- Analysing a user's log: first `python -X utf8 tools/logdiag.py <zip|log>` (cause + advice), then `logdigest.py` (summary).
- `logdiag_rules.json` is shared with the app: gradle `copyLogdiagRules` puts it into assets, `diag/LogDiag.kt` reads the
  same rules. A new cause = a rule in the JSON + a case in `logdiag_cases/` from a real log. Python and Kotlin must give the
  same result (`tools/test_logdiag.py`, `LogDiagTest.kt`).
- Markers are regexes over raw log lines. The `AppLog`/`WLog` line format is a contract (ADR 0016): log text in the code
  is still partly Russian; translating a log line means changing its rule and cases in the same commit.
- Never put user logs into the repo: it is public.
