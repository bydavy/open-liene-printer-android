# AGENTS.md

Guidance for coding agents working in this repository. The same information
for humans lives in README.md and docs/.

## What this is

Open Liene — an unofficial, open-source Android app (Kotlin + Jetpack Compose)
for Liene/Hannto photo printers. Share a photo from any gallery, frame it for
a 2×3 print, and send it over Bluetooth Classic SPP. No accounts, no network
permission, everything stays local. MIT licensed.

## Environment

- Gradle 8.11.1 **must run on a supported JVM**: Java 27 fails the build
  immediately with a bare version error. JDK 17 is the reference. The build
  pins a 17 toolchain (`jvmToolchain(17)`, auto-provisioned by the foojay
  resolver when no JDK 17 is installed), so compilation and tests always use
  17 once Gradle itself starts.
- Android SDK 37.1 / build-tools 37.0.0 (CI installs them; `local.properties`
  points at the local SDK and is gitignored).
- Release builds deliberately fail without the upload keystore (LIENE_* env
  vars); debug builds are unaffected.

## Commands

```sh
./gradlew :app:assembleDebug             # debug APK
./gradlew :app:verify                    # full CI gate: unit tests + goldens + lint + detekt
./gradlew :app:testDebugUnitTest         # JVM unit tests (Robolectric)
./gradlew :app:verifyRoborazziDebug      # compare UI against committed goldens
./gradlew :app:recordRoborazziDebug      # re-record goldens after intentional UI changes
./gradlew :app:lintDebug                 # Android lint
./gradlew :app:detekt                    # style gate (baseline: app/config/detekt-baseline.xml)
./gradlew :app:detektBaseline            # regenerate the baseline after intentional cleanups
./gradlew :app:connectedDebugAndroidTest # instrumented tests (emulator or phone)
```

CI (.github/workflows/android.yml) runs the same checks on every push to main
and on pull requests. docs/ci.md covers watching and debugging runs.

## Layout

```
app/src/main/java/io/github/bydavy/openliene/
├── MainActivity.kt        # share-intent handling, VM factory wiring
├── LieneApplication.kt    # owns the PrinterRepository
├── LieneViewModel.kt      # editor/collage state machine; factory() for production DI
├── ui/                    # Compose screens (MainScreen.kt is large; a split is planned)
├── printer/               # BluetoothPrinter (RFCOMM transport), FramedChannel (shared
│                          #   request/upload loop), PrinterRepository (state machine),
│                          #   PrintService (foreground job), PrinterController (interface),
│                          #   sim/SimulatedPrinter (in-process protocol fake, debug + tests)
├── protocol/              # Frame encoding/checksums, FrameReader stream resync, JSON-RPC Protocol
└── image/                 # ImageStore (EXIF/downsampling), ImageTransform (fit/zoom math),
                           #   Collage (layouts/rendering), PhotoLoader (interface), ImagePrep
```

The canonical protocol spec lives in the companion desktop project:
https://github.com/bydavy/open-liene-printer-desktop/blob/main/docs/PROTOCOL.md

## Conventions

- Conventional commits: `feat:`, `fix:`, `test:`, `docs:`, `chore:`, `ci:`,
  `build:`, `refactor:`; breaking changes use `feat!:` with a body note.
- CHANGELOG.md is keep-a-changelog style (Added/Changed/Fixed per version).
- Releases are annotated tags `vMAJOR.MINOR.PATCH` on main; versionCode is
  derived from versionName. See .opencode/skills/cut-release.
- All user-facing text belongs in `res/values/strings.xml` — never hardcode
  UI strings (localization was a deliberate pass).

## Testing notes

- `viewModelScope` starts on `Main.immediate`: coroutines can run to
  completion before an assertion executes on some schedulers. Assert on
  atomically replaced final state, never on intermediate flags (see the
  comment in LieneViewModelTest).
- Roborazzi goldens are deterministic across machines; a mismatch means a
  real visual change. Re-record only after reviewing the PNG diffs.
- UI screenshot/interaction tests run on the JVM (Robolectric, no emulator);
  the image pipeline also has instrumented tests in androidTest.
- LieneViewModel takes injected `PrinterController` + `PhotoLoader` in tests;
  production wiring goes through `LieneViewModel.factory`.

## Known gaps (useful work items)

- PrinterRepository/BluetoothPrinter error messages are hardcoded English and
  surface in the UI error banner (localization gap).
- MainScreen.kt (~1,900 lines) holds every screen; splitting it into
  per-screen composables is safe now (goldens + detekt baseline guard it).
- 4 of the 5 supported printer models are untested (README table).

## Skills

.opencode/skills/ holds repo skills: monitor-ci (watch/debug CI runs),
cut-release (tag-driven releases), printer-protocol (protocol work and the
hardware test loop). Read the relevant one before acting in those areas.