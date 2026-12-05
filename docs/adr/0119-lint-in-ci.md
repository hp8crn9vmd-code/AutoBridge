# 0119. Android lint in CI with a baseline

Status: accepted

## Context

The repository evaluation of 05.12: CI had the build, unit tests, the head-unit simulator and the release lintVital, but
not full lint. The first `:app:lintDebug` run: 159 errors, 611 warnings. Almost all of it is accumulated: unused resources
(301), `UseKtx` (155), incomplete translations (146), obsolete SDK checks (72), private APIs (27, intentional: VDM, CDM).

## Decision

- `lint { baseline = lint-baseline.xml; abortOnError = true; checkDependencies = false }` in `app/build.gradle.kts`, a
  Lint step in CI. The old issues are in the baseline; **a new error fails the build**. The report is the `lint-report`
  artifact.
- While the file does not exist, CI creates it and prints it to the log (gz+base64), like verification-metadata
  (ADR 0103).
- Real findings are fixed along the way: `NewApi` in `VdmHostMain` — the class is marked `@RequiresApi(34)` (it runs only
  on Android 16+ through `VdmHostPolicy.supported`).

## Consequences

- Do not add to the baseline by hand to get a green build: fix a new finding or suppress it locally with a reason.
- Shrinking the baseline — separate PRs (unused resources, translations).
