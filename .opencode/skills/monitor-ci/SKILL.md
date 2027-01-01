---
name: monitor-ci
description: Monitor and debug GitHub Actions CI for the open-liene-printer-android repo after committing or pushing. Use when asked to check, watch, or investigate an Android CI run, or after pushing changes that should be validated on CI.
---

# Monitoring Android CI

The repo's CI is the **Android CI** workflow (`.github/workflows/android.yml`),
triggered on pushes to `main` and on pull requests. The **Release Android AAB
and APK** workflow only runs on `v*` tags — a normal push never publishes
anything.

A full run takes ~3–5 minutes: fresh Android SDK install, unit tests,
Roborazzi screenshot verification, lint, detekt, debug APK build, artifact
upload.

## Watch a run

```sh
# Recent runs (status, duration, branch)
gh run list --limit 5

# Watch a run to completion; exits non-zero when the run fails
gh run watch <run-id> --exit-status --compact

# Failure details for one run (only the failed step's log)
gh run view <run-id> --log-failed

# Full log of a run
gh run view <run-id> --log

# Re-run failed jobs after fixing nothing (flaky suspicion)
gh run rerun-failed-jobs <run-id>
```

Get the newest run id with:

```sh
gh run list --workflow "Android CI" --limit 1 --json databaseId --jq '.[0].databaseId'
```

`gh run watch` blocks until the run finishes. When doing other work in
parallel, start it in the background and poll `gh run list` instead.

## What the steps cover

1. **Unit tests** — `:app:testDebugUnitTest`, including `LieneViewModelTest`
   and the protocol/status parsing tests.
2. **Verify screenshots** — `:app:verifyRoborazziDebug`, compares rendered UI
   against committed goldens in `app/src/test/screenshots`.
3. **Lint** — `:app:lintDebug`.
4. **Detekt** — `:app:detekt`, the style gate. Pre-existing findings are
   recorded in `app/config/detekt-baseline.xml`; only new violations fail.
5. **Build debug APK** + upload as a workflow artifact.

## Common failures and fixes

- **Roborazzi golden mismatch** — if the UI change is intentional, re-record
  locally (`./gradlew :app:recordRoborazziDebug`), inspect the changed PNGs
  under `app/src/test/screenshots`, and commit them. Rendering is
  deterministic across machines, so a mismatch usually means a real visual
  change (or an unintended one).
- **Detekt failure** — a new style violation. Fix the code; if the finding is
  deliberate, regenerate the baseline with `./gradlew :app:detektBaseline`
  and say so in the commit message.
- **Test failure that passes locally** — usually coroutine scheduling:
  `viewModelScope` starts on `Main.immediate`, so coroutines can run
  synchronously on some schedulers. Assert only on atomically replaced final
  state, never on intermediate flags (see the comment in
  `LieneViewModelTest.loadImageStoresSourcePreviewAndName`).
- **Node.js 20 deprecation annotations** — emitted by
  `actions/upload-artifact@v4` and `gradle/actions/setup-gradle@v4`; a
  warning, not a failure.

## Environment notes

- CI runs JDK 17 (temurin) with Android SDK 36 / build-tools 36.0.0.
- Local builds also need JDK 17 (e.g. Corretto 17): Gradle 8.11.1 fails on
  newer JDKs with a cryptic version error.
- The release/Play upload workflow is tag-driven (`vMAJOR.MINOR.PATCH`) and
  requires the `LIENE_*` keystore secrets plus `PLAY_UPLOAD_ENABLED`.