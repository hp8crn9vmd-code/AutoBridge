# CLAUDE.md

## Map and decisions

- `docs/ARCHITECTURE.md` — the app map: packages, data flow, head-unit flags, invariants, "symptom → where to look".
  Read it before exploring the code: it often replaces the exploration.
- Test stand without a car (head-unit window on a PC + smoke build on the phone): `pc-headunit\stand.ps1`, skill
  `.claude/skills/stand`. "Open the stand" = a live window on the desktop, not a windowless emulator.
- `docs/adr/` — why things are done the way they are. Before changing an approach (passthrough/transcoding, heartbeat,
  chunking, server 5277), read the ADRs on the topic.
- A non-obvious decision (one approach chosen out of several, an option rejected after testing in a car, a new
  invariant) gets a new ADR in the same PR; rules in `docs/adr/README.md`. Take the reason from the conversation with
  the user; if it is unknown, say so.
- A structural change (new package, head-unit flag, data path) updates ARCHITECTURE.md in the same PR.
- Repository text (docs, comments, commit messages) is in English. The app UI has two languages: English and Arabic.

## Ticket workflow

### Ticket isolation
- Each session owns exactly ONE ticket (hNNN). At session start, state the ticket ID, the reporter's name/handle and their head unit. Re-confirm it before any message, build or log analysis.
- Never message, build for, or act on another ticket's user (e.g. h319 vs h295) unless explicitly told to.
- If the user says stop or do nothing, stop all actions immediately.

### Research before building
- Default for a new ticket: collect ALL logs, photos and videos, then analyze and report a diagnosis.
- Do NOT build test APKs (hNNNtestN) or start implementing until the user explicitly says to build.
- Before adding a new video mode or fix, check existing branches, commits and open PRs for overlap (`git log --all --oneline | grep -i <keyword>`, `gh pr list`).

## How changes reach main

Repository github.com/hp8crn9vmd-code/AutoBridge (a Headswap fork). The order is always the same:

1. **Worktree.** Edit only in a separate worktree with its own `claude/...` branch. Other sessions work in the main checkout (`main`) in parallel; do not commit there.
2. **Branch.** Commit to the worktree's branch. `git add` explicit paths only, no `-a`. End the message with a `Co-Authored-By` line.
3. **Push the branch.** Through the personal gh account, not GCM (it switches to the work organization):
   `git -c credential.helper= -c "credential.helper=!gh auth git-credential" push -u origin <branch>`
   If main has moved on, first bring it into the branch (in Claude Desktop — `sync_with_base_branch`) and run the tests.
4. **PR** into `main`: `gh pr create --repo hp8crn9vmd-code/AutoBridge --base main --head <branch>`.
5. **Merge.** When the user says "merge it", merge right away without waiting for review — that is their permission:
   `gh pr merge <number> --repo hp8crn9vmd-code/AutoBridge --merge`
6. **After the merge** main on GitHub is updated. The local `main` in the main checkout is pulled by the session working there; do not touch it from a worktree.

The version (`versionCode`/`versionName` in `android/app/build.gradle.kts`) is bumped in a separate commit "Version X.Y.Z (versionCode N)" only when a release is published. Test builds (`-cx5test1` etc.) use a temporary version edit that is not committed.

Releases go to GitHub Releases, from where the app updates itself (`update/UpdateLogic.kt`). CI publishes them on a push to main with a new `versionName`: tag `vX.Y.Z`, file `autobridge-X.Y.Z.apk`; the release description (shown by the app before installing) comes from `docs/release-notes/X.Y.Z.md`. Manually:
`gh release create vX.Y.Z autobridge-X.Y.Z.apk --repo hp8crn9vmd-code/AutoBridge --title "AutoBridge X.Y.Z" --notes-file <what's new>`
Publish test builds on GitHub only with `--prerelease`: GitHub does not count them as the latest release, and the app will not offer them.

## Release

### Release checklist
- Before creating a GitHub release, run `gh release list` and check for drafts. If the release exists, publish it rather than create a new one.
- The release APK must be signed with the release key: CI verifies the certificate fingerprint (ADR 0091).

## Working conventions

### Design & scope
- For UI features, discuss the design first. Then show a real screen mockup in the Claude Design canvas, not an inline widget, before writing code.
- Car-brand fixes (e.g. Honda cluster) apply to all models and channels of that brand unless told otherwise.
- 'Install on phone' means adb install, not sending the APK via Telegram.
- Take the user's hypotheses seriously and test them before arguing against them.
