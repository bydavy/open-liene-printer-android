package io.github.bydavy.openliene.printer

import io.github.bydavy.openliene.printer.sim.SimulatedFault
import io.github.bydavy.openliene.printer.sim.SimulatedPrinter
import io.github.bydavy.openliene.printer.sim.SimulatedPrinterConfig
import io.github.bydavy.openliene.protocol.Methods
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SimulatedPrinterTest {
    private class Harness(
        val repository: PrinterRepository,
        val sim: SimulatedPrinter,
        val scope: CoroutineScope,
    ) {
        fun close() = scope.cancel()
    }

    private fun fastPacing() = PrintPacing(
        prePollDelayMs = 5,
        pollIntervalMs = 5,
        frameDelayMs = 0,
        requestTimeoutMs = 200,
        statusTimeoutMs = 200,
        jobDeadlineMs = 1_500,
        resumeDelayMs = 5,
    )

    private fun harness(
        config: SimulatedPrinterConfig = SimulatedPrinterConfig(printDurationMs = 20),
        pacing: PrintPacing = fastPacing(),
    ): Harness {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        lateinit var sim: SimulatedPrinter
        val repository = PrinterRepository(
            transportFactory = { log ->
                SimulatedPrinter(config = config, log = log).also { sim = it }
            },
            scope = scope,
            pacing = pacing,
        )
        return Harness(repository, sim, scope)
    }

    private suspend fun PrinterRepository.await(
        timeoutMs: Long = 2_000,
        predicate: (PrinterUiState) -> Boolean,
    ): PrinterUiState = withTimeout(timeoutMs) { state.first(predicate) }

    private fun tempFile(bytes: ByteArray): File =
        Files.createTempFile("liene-sim-", ".jpg").toFile().apply {
            writeBytes(bytes)
            deleteOnExit()
        }

    @Test
    fun connectLoadsStatusAndInfoOverFramedChannel() = runBlocking {
        val h = harness(SimulatedPrinterConfig(battery = 3))
        try {
            h.repository.connect()
            val state = h.repository.await {
                it.connection.connected && it.status != null && it.info != null
            }
            assertEquals("Liene Pearl N200 Pro (Simulated)", state.connection.name)
            assertEquals(20, state.status!!.state)
            assertEquals(3, state.status!!.battery)
            assertEquals("Liene Pearl N200 Pro", state.info!!.model)
            assertEquals("SIM-1.0.0", state.info!!.firmware)
            assertNull(state.error)
            assertTrue(state.log.any { it.contains("Connected to") })
        } finally {
            h.close()
        }
    }

    @Test
    fun printUploadsFramesAndWaitsForFinishedJob() = runBlocking {
        val data = ByteArray(2_500) { (it % 251).toByte() }
        val file = tempFile(data)
        val h = harness(SimulatedPrinterConfig(printDurationMs = 20))
        try {
            h.repository.connect()
            h.repository.await { it.connection.connected && it.status != null }

            assertTrue(h.repository.print(file, copies = 1))

            val state = h.repository.state.value
            assertNull(state.error)
            val job = state.job!!
            assertEquals(9, job.state)
            assertEquals(1L, job.page)
            assertEquals(data.size.toLong(), job.transferSize)
            assertEquals(data.size.toLong(), job.fileSize)
            assertTrue(job.printTimeMs >= 20)
            assertEquals(3, job.totalFrames)
            assertEquals(3, state.uploadSent)
            assertEquals(3, state.uploadTotal)
            assertArrayEquals(data, h.sim.uploadedBytes(job.jobId))
            assertTrue(h.sim.violations().isEmpty())
            assertTrue(state.log.any { it.contains("Job #") })
        } finally {
            h.close()
        }
    }

    @Test
    fun cancelJobStopsRunningJob() = runBlocking {
        val file = tempFile(ByteArray(3_000) { 7 })
        val h = harness(SimulatedPrinterConfig(printDurationMs = 10_000))
        try {
            h.repository.connect()
            h.repository.await { it.connection.connected && it.status != null }
            val printing = async { h.repository.print(file, 1) }
            h.repository.await { it.job?.state == 3 }

            h.repository.cancelJob()

            val state = h.repository.await { it.job?.state == 8 }
            assertTrue(printing.await())
            assertEquals(8, state.job?.state)
            assertNull(state.error)
        } finally {
            h.close()
        }
    }

    @Test
    fun timesOutWhenJobNeverFinishes() = runBlocking {
        val file = tempFile(ByteArray(2_000) { 1 })
        val h = harness(
            SimulatedPrinterConfig(printDurationMs = 10_000),
            fastPacing().copy(jobDeadlineMs = 80),
        )
        try {
            h.repository.connect()
            h.repository.await { it.connection.connected && it.status != null }

            assertFalse(h.repository.print(file, 1))

            val state = h.repository.state.value
            assertEquals("Timed out waiting for job #20", state.error)
            assertFalse(state.connection.connected)
            assertFalse(state.busy)
        } finally {
            h.close()
        }
    }

    @Test
    fun retriesAfterJobPollTimeout() = runBlocking {
        val file = tempFile(ByteArray(1_000) { 2 })
        val h = harness(
            SimulatedPrinterConfig(
                printDurationMs = 10,
                faults = listOf(SimulatedFault.IgnoreMethod(Methods.GET_JOB_INFO, times = 1)),
            ),
            fastPacing().copy(requestTimeoutMs = 60),
        )
        try {
            h.repository.connect()
            h.repository.await { it.connection.connected && it.status != null }

            assertTrue(h.repository.print(file, 1))

            val state = h.repository.state.value
            assertEquals(9, state.job?.state)
            assertTrue(state.log.any { it.contains("Job poll failed") })
        } finally {
            h.close()
        }
    }

    @Test
    fun droppedConnectionDuringUploadFailsThePrint() = runBlocking {
        val file = tempFile(ByteArray(3_000) { 3 })
        val h = harness(
            SimulatedPrinterConfig(
                faults = listOf(SimulatedFault.DropDuringUpload(afterFrames = 2)),
            ),
            fastPacing().copy(frameDelayMs = 1),
        )
        try {
            h.repository.connect()
            h.repository.await { it.connection.connected && it.status != null }

            assertFalse(h.repository.print(file, 1))

            val state = h.repository.state.value
            assertTrue(state.error.orEmpty().contains("closed"))
            assertFalse(state.connection.connected)
            assertEquals(2, state.uploadSent)
        } finally {
            h.close()
        }
    }

    @Test
    fun printerErrorResponseSurfacesInState() = runBlocking {
        val file = tempFile(ByteArray(1_000) { 4 })
        val h = harness(
            SimulatedPrinterConfig(
                faults = listOf(SimulatedFault.FailMethod(Methods.PRINT_JOB, "Paper tray busy")),
            ),
        )
        try {
            h.repository.connect()
            h.repository.await { it.connection.connected && it.status != null }

            assertFalse(h.repository.print(file, 1))

            assertEquals("Paper tray busy", h.repository.state.value.error)
            assertFalse(h.repository.state.value.connection.connected)
        } finally {
            h.close()
        }
    }

    @Test
    fun uploadAbortIsReportedAsAbortedJob() = runBlocking {
        val file = tempFile(ByteArray(3_000) { 5 })
        val h = harness(
            SimulatedPrinterConfig(
                faults = listOf(
                    SimulatedFault.AbortDuringUpload(afterFrames = 2, reason = 90002),
                ),
            ),
        )
        try {
            h.repository.connect()
            h.repository.await { it.connection.connected && it.status != null }

            assertTrue(h.repository.print(file, 1))

            val state = h.repository.state.value
            val job = state.job!!
            assertEquals(7, job.state)
            assertEquals(90002L, job.reason)
            assertEquals(2L * 892, job.transferSize)
            assertNull(h.sim.uploadedBytes(job.jobId))
        } finally {
            h.close()
        }
    }

    @Test
    fun initialAlertIsClearedByResumePrinter() = runBlocking {
        val h = harness(SimulatedPrinterConfig(initialAlerts = listOf(5402)))
        try {
            h.repository.connect()
            val alerted = h.repository.await { it.connection.connected && it.status != null }
            assertEquals(60, alerted.status?.state)
            assertEquals(listOf(5402), alerted.status?.alerts)
            assertTrue(alerted.status?.hasAlert == true)

            h.repository.resumePrinter()

            val resumed = h.repository.await { it.status?.alerts == emptyList<Int>() }
            assertEquals(20, resumed.status?.state)
        } finally {
            h.close()
        }
    }

    @Test
    fun alertWhilePrintingPausesUntilResumed() = runBlocking {
        val file = tempFile(ByteArray(1_500) { 6 })
        val h = harness(
            SimulatedPrinterConfig(
                printDurationMs = 200,
                faults = listOf(SimulatedFault.AlertWhilePrinting(5402)),
            ),
            fastPacing().copy(jobDeadlineMs = 3_000),
        )
        try {
            h.repository.connect()
            h.repository.await { it.connection.connected && it.status != null }
            val printing = async { h.repository.print(file, 1) }
            h.repository.await { it.job?.state == 3 }

            // The alert pauses the job past its normal print duration.
            delay(250)
            assertEquals(3, h.repository.state.value.job?.state)
            assertTrue(printing.isActive)

            h.repository.resumePrinter()
            val resumed = h.repository.await {
                it.status?.alerts == emptyList<Int>() && it.status?.state == 40
            }
            assertFalse(resumed.status?.hasAlert == true)

            assertTrue(printing.await())
            assertEquals(9, h.repository.state.value.job?.state)
        } finally {
            h.close()
        }
    }

    @Test
    fun noiseBeforeResponsesDoesNotBreakStream() = runBlocking {
        val h = harness(
            SimulatedPrinterConfig(
                faults = listOf(
                    SimulatedFault.InjectNoise(
                        byteArrayOf(0x55, 0x7E, 0x02, 0x7E, 0x00, 0x13),
                    ),
                ),
            ),
        )
        try {
            h.repository.connect()
            val state = h.repository.await {
                it.connection.connected && it.status != null && it.info != null
            }
            assertEquals(20, state.status?.state)
            assertEquals("Liene Pearl N200 Pro", state.info?.model)
        } finally {
            h.close()
        }
    }
}
