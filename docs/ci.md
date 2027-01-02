# Continuous integration

Two workflows run in CI:

- **Android CI** — every push to `main` and every pull request. Fresh Android
  SDK, unit tests, screenshot verification, lint, detekt, and a debug APK
  build. About 3–5 minutes end to end.
- **Release Android AAB and APK** — only on `vMAJOR.MINOR.PATCH` tags. Builds
  the signed APK/AAB, publishes the GitHub release, and uploads to Play when
  `PLAY_UPLOAD_ENABLED` is set. A normal push never publishes anything.

## Watching a run

In the browser: **Actions → Android CI**. Or with the
[GitHub CLI](https://cli.github.com):

```sh
gh run list --limit 5                      # recent runs and their status
gh run watch <run-id> --exit-status        # block until the run finishes
gh run view <run-id> --log-failed          # log of the failing step only
gh run rerun-failed-jobs <run-id>          # re-run after a suspected flake
```

## What the steps cover

1. **Unit tests** — protocol/frame tests, printer status parsing, and
   `LieneViewModelTest` (editor/collage state machine with fakes).
2. **Verify screenshots** — `:app:verifyRoborazziDebug` compares the rendered
   UI against the committed goldens in `app/src/test/screenshots`.
3. **Lint** — `:app:lintDebug`.
4. **Detekt** — `:app:detekt`, the style gate. Findings that existed when the
   gate was introduced live in `app/config/detekt-baseline.xml`; only new
   violations fail the build.
5. **Build debug APK** and upload it as a workflow artifact.

Locally, `./gradlew :app:verify` runs the first four checks in one command.

## When a run fails

- **Golden mismatch** — if the UI change was intentional, re-record locally
  (`./gradlew :app:recordRoborazziDebug`), review the changed PNGs, and
  commit them. Rendering is deterministic across machines, so treat an
  unexpected mismatch as a real visual change.
- **Detekt** — fix the new violation, or if it is deliberate, regenerate the
  baseline with `./gradlew :app:detektBaseline` and mention it in the commit.
- **A test that passes locally** — usually coroutine scheduling: the view
  model's scope starts on `Main.immediate`, so loads can finish before an
  intermediate assertion runs on some schedulers. Assert on final state only
  (see the comment in `LieneViewModelTest`).
- **Node.js 20 deprecation annotations** — emitted by the artifact and Gradle
  setup actions; a warning, not a failure.

## Local parity

CI uses JDK 17 and Android SDK 37.1 / build-tools 37.0.0. The build pins a
JDK 17 toolchain, so compilation and tests use 17 automatically; Gradle
itself still has to start on a supported JVM (Java 27 fails immediately
with a bare version error). On macOS:

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
./gradlew :app:verify
```