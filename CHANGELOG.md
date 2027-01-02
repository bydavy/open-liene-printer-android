# Changelog

## [0.6.0] - 2027-01-02

### Added

- In-process simulated printer for the full print flow: models printer
  state, alerts, and the job lifecycle (pending/printing/canceled/aborted/
  finished) with 892-byte chunk reassembly, job-id validation, and
  scriptable faults (method errors, upload drops and aborts, printing
  alerts, ignored cancels, stream noise). Debug builds select it when no
  Bluetooth adapter is present, or when launched with
  `--ez simulate_printer true`, so the connect → upload → print flow can
  be exercised without hardware.
- 11 JVM tests covering connect, upload integrity, cancel, resume,
  timeouts, retries, dropped uploads, method errors, aborts, and stream
  resync.

### Changed

- Extracted the transport-independent framed JSON-RPC session into
  `FramedChannel` over a `ByteLink`, shared by `BluetoothPrinter` and the
  new `SimulatedPrinter`. `PrinterRepository` now takes an injected
  transport, print pacing, and clock, so tests exercise the same request
  loop and frame encoding that run over Bluetooth.

## [0.5.0] - 2027-01-01

### Added

- Machine-readable diagnostics export: the Diagnostics card can now export
  the printer state and timestamped log as a JSON file
  (`open-liene-diagnostics` format) to attach to issue reports.
- "Get it on Google Play" badge and listing link in the README.
- Repository tooling: AGENTS.md agent guide, `./gradlew :app:verify`,
  JDK 17 Gradle toolchain with auto-provisioning, Gradle build and
  configuration caches, CI failure-report artifacts, Dependabot, a
  pull-request checklist, and a structured bug-report issue template.
- Agent skills (CI monitoring, releases, printer protocol) with
  permission guardrails for pushes, releases, and credentials.

## [0.4.0] - 2026-12-04

### Added

- Google Play release: signed Android App Bundle (AAB), Play App Signing
  setup, production-track upload automation in GitHub Actions, store listing
  copy and graphics, and a privacy policy.

### Changed

- Target Android 16 (API 36), as required by Google Play for new apps and
  updates. Build with AGP 8.9.3 and Gradle 8.11.1.
- `versionCode` is derived from `versionName` (`0.4.0` → 400) so Play uploads
  stay monotonic.
- Release APK/AAB builds now require the upload keystore; the debug-signing
  fallback was removed.

## [0.3.0] - 2026-11-22

### Changed

- **Breaking:** change the Android application ID and Kotlin namespace to
  `io.github.bydavy.openliene`. Android treats this as a new app, so uninstall
  the previous `io.github.bydavy.liene` build before installing this one.

## [0.2.0] - 2026-11-22

### Added

- Roborazzi + Robolectric screenshot and interaction tests for the collage
  editor, frame editor, print preview, single-photo editor, print confirmation,
  printer/job cards, and diagnostics, with committed golden images.
- Unit tests for printer status, alert, and job-state parsing.

### Changed

- Renamed the app to **Open Liene**. The launcher label, share-target name,
  notification title, and release APK name use the new name. The application ID
  remains `io.github.bydavy.liene` so existing installs update in place.

## [0.1.3] - 2026-11-22

### Added

- Collage mode for 2–4 photos: multi-photo share auto-opens it, with vertical,
  horizontal, focused, and grid layouts, live preview, and a print-preview
  screen for copies and final printing.
- Collage layout options use white/grey diagram icons instead of text labels.
- Per-photo zoom/pan directly in the collage preview, plus a frame editor with
  rotate, replace, and reset for one photo at a time.
- A Borders checkbox (on by default) and an explicit Randomize photos button.

## [0.1.2] - 2026-11-22

### Changed

- The photo editor, empty photo area, and final print preview now have square
  corners so the framing matches the printed paper.

## [0.1.1] - 2026-11-21

### Added

- A final 2:3 preview and confirmation dialog before a print job starts,
  showing resolution, framing, copies, printer, and low-battery warning.
- Android launcher icon based on the desktop app's photo-in-printer artwork.
- Hardware-tested printing on a Pixel 11 Pro (Android 17) with an N200 Pro.

### Fixed

- Changing the system light/dark theme no longer reloads the shared photo and
  resets rotation, framing, or zoom.
- Battery status now maps the printer's 0–4 level to empty/low/50%/75%/full;
  level `4` was previously mislabeled as 4%.

### Changed

- Print resolution is fixed at 1200×1800; the 600×900 quality selector was
  removed.

## [0.1.0] - 2026-11-21

### Added

- Share target for `image/*`, so any gallery app can send a photo to Liene.
- Mobile-first Compose editor with rotate, Fit/Fill framing, pinch-to-zoom,
  drag-to-pan, and a live 2:3 print preview.
- 600×900 and 1200×1800 output, copies 1–9, JPEG compressed to the printer's
  ~1 MiB transfer target.
- Bluetooth Classic SPP transport with SPP and direct-RFCOMM-channel fallbacks.
- Protocol port: frames, checksums, JSON-RPC, status/info, job upload and
  tracking, resume/cancel.
- Foreground `connectedDevice` print service with notification progress.
- Light/dark Material 3 theme and diagnostics log.
- CI and tag-based APK release workflows.
