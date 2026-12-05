# 0122. Heavy `aa/` refactor (splitting AaBridge, renaming the package) — after the car test

Status: accepted

## Context

The repository evaluation of 05.12 flagged `AaBridge.kt` (~2900 lines) and the `aa`/`Aa*` names left over from the
removed Android Auto. The user asked to close the weak points and ship 6.0.0 as the first stable release.

## Decision

- In 6.0.0 the bridge core is not split and the package is not renamed. The core holds ~25 head-unit flags, audio, video
  and touch under one lock; splitting it without a regression run in a car is the main risk for a "stable" release, and
  tests cover logic but not the behaviour of specific head units. Renaming `aa` to another name touches hundreds of
  imports and parallel branches and gives the driver nothing.
- The meaning of the names is fixed: `aa/` is the desktop video/audio/touch layer and the bridge core (`AaBridgeCore`);
  "AA" in names is historical.
- The order after the 6.0.0 car test (items in `docs/audit/12-qa.md`): 1) head-unit flags into a separate class with one
  `reset()` (today the reset is a list in `attach()`); 2) CarLife events (~750 lines) into their own class; 3) AA audio
  into its own class; each step is a separate PR with green tests and an emulator run.

## Consequences

- `AaBridge.kt` keeps its size for now; the rule from `aa/CLAUDE.md` (a new head-unit flag — reset in `attach()`) stays
  in force.
- Update: step 1 is done (`HuQuirks`, emulator 2.4.0 cycle); the rule is now "a new flag goes into `HuQuirks`", and steps
  2–3 wait for the car session.
