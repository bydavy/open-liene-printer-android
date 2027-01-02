---
name: printer-protocol
description: Work on the Liene/Hannto Bluetooth printer protocol in open-liene-printer-android — frames, checksums, JSON-RPC, job upload — or test against real hardware. Use when touching the protocol/ or printer/ transport packages or debugging print failures.
---

# Printer protocol

The protocol was reverse-engineered in the companion desktop project; the
canonical spec lives there:
https://github.com/bydavy/open-liene-printer-desktop/blob/main/docs/PROTOCOL.md

## Where it lives (Android)

- `app/src/main/java/io/github/bydavy/openliene/protocol/` — Frame.kt
  (encoding/checksums), FrameReader.kt (stream resync), Protocol.kt
  (JSON-RPC methods, params, response parsing)
- `printer/BluetoothPrinter.kt` — RFCOMM transport: SPP UUID record first,
  then insecure SPP, then direct channel 1 + insecure fallback; blocking
  connects get a watchdog timer
- `printer/PrinterRepository.kt` — connect/refresh/print state machine;
  polls job state every 2 s; appends timestamped diagnostics log lines

## Testing without hardware

- `FrameTest` and `ProtocolTest` (JVM): frame round-trips, checksums, stream
  resync, JSON-RPC shapes, chunking
- `SimulatedPrinterTest` (JVM): drives `PrinterRepository` against
  `SimulatedPrinter`, an in-process fake that speaks real frames over a
  loopback link through the same `FramedChannel` request loop used over
  Bluetooth. Covers connect/status/info, upload reassembly, cancel, resume,
  poll retries, timeouts, dropped connections, aborted jobs, printer errors,
  alert pauses, and noise resync. Script failures with
  `SimulatedPrinterConfig.faults` (`FailMethod`, `IgnoreMethod`,
  `DropDuringUpload`, `AbortDuringUpload`, `AlertWhilePrinting`,
  `IgnoreCancel`, `InjectNoise`).
- `PrintPacing` and `clock` are injected into `PrinterRepository`; tests
  shrink the real timings instead of changing production defaults.
- Debug builds select the simulator when no Bluetooth adapter exists, or
  force it with
  `adb shell am start -S -n io.github.bydavy.openliene/.MainActivity --ez simulate_printer true`
  (device name "Liene Pearl N200 Pro (Simulated)").
- Run with `./gradlew :app:testDebugUnitTest` (or `:app:verify` for the
  full gate)
- Cover protocol changes there before touching BluetoothPrinter — the
  hardware loop is slow.

## Hardware loop

- Verified: Liene Pearl N200 Pro (`cumin`, PID 3015) on a Pixel 11 Pro /
  Android 17. Untested models are listed in the README (perilla/3101,
  laurel/3007, fennel/3005, kiwi/1021).
- Pairing: the printer's Bluetooth name contains "Liene", "Pearl", or
  "Hannto"; its data channel is RFCOMM channel 1.
- User reports come via
  .github/ISSUE_TEMPLATE/printer-support.md (model, PID, firmware, Android
  version/device, Diagnostics log). The in-app Diagnostics card shows the
  timestamped protocol lines.

## Caveats

- Printer errors surface as raw exception messages (humanError in
  PrinterRepository); these strings are still hardcoded English — a known
  localization gap.
- Upload pacing: 892-byte frames with a 20 ms delay; the printer buffers,
  so do not raise throughput without hardware verification.