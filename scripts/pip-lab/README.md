# PiP lab

Experiment harness for the "back to library does not enter PiP"
investigation (Yosuke report, 2026-12-01 17:39 JST).

Isolation from main development:

- This tree is a separate clone (`~/workspace/yt-player-pip-lab`);
  the main checkout (`~/workspace/yt-offline-player`) is never
  switched, edited, or built from here.
- Everything lives on the `pip-lab` branch only. The lab workflow
  (`.github/workflows/pip-lab.yml`) triggers only on `pip-lab`;
  the release workflow triggers only on `main`.
- Debug builds only. No signing secrets are read, no release or
  tag is created, and `update.json` is never touched. Results are
  workflow artifacts (`pip-lab-results`).

Scenarios (verdicts from the app's `YtPip` log, not screenshots):

- S1: library -> play -> BACK (the reported path)
- S2: play -> HOME (auto-enter PiP) -> reopen player -> BACK
- S3: PlayerActivity launched directly (library never visited) -> BACK
- S4: play -> PiP button (control)

Run: push to `pip-lab`, or dispatch the `pip-lab` workflow with
`reps` / `scenarios` inputs.
