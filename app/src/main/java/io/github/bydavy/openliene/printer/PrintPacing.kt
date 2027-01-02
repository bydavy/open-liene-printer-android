package io.github.bydavy.openliene.printer

/**
 * Timing knobs for [PrinterRepository]. Defaults match the real printer's
 * pacing (20 ms per frame, 2 s poll interval, 240 s job deadline); tests
 * shrink them so cancel and timeout paths run in milliseconds.
 */
data class PrintPacing(
    val prePollDelayMs: Long = 2_000,
    val pollIntervalMs: Long = 2_000,
    val frameDelayMs: Long = 20,
    val requestTimeoutMs: Int = 20_000,
    val statusTimeoutMs: Int = 10_000,
    val jobDeadlineMs: Long = 240_000,
    val resumeDelayMs: Long = 1_000,
)
