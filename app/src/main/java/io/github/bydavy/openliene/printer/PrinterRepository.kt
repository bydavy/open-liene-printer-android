package io.github.bydavy.openliene.printer

import io.github.bydavy.openliene.protocol.Frame
import io.github.bydavy.openliene.protocol.INFO_PROPS
import io.github.bydavy.openliene.protocol.JobInfo
import io.github.bydavy.openliene.protocol.Methods
import io.github.bydavy.openliene.protocol.STATUS_PROPS
import io.github.bydavy.openliene.protocol.cancelJobParams
import io.github.bydavy.openliene.protocol.dataFrames
import io.github.bydavy.openliene.protocol.getPropParams
import io.github.bydavy.openliene.protocol.jobInfoParams
import io.github.bydavy.openliene.protocol.parseJobInfo
import io.github.bydavy.openliene.protocol.printJobParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Connect/refresh/print state machine.
 *
 * The transport is injected through [transportFactory] (which receives the
 * diagnostics log sink); production wires [BluetoothPrinter] or, in debug
 * builds, the in-process simulator. Timing comes from [PrintPacing] and
 * [clock] so tests can run timeout and cancellation paths quickly.
 */
class PrinterRepository(
    transportFactory: ((String) -> Unit) -> PrinterTransport?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val pacing: PrintPacing = PrintPacing(),
    private val clock: () -> Long = System::currentTimeMillis,
) : PrinterController {
    private val _state = MutableStateFlow(PrinterUiState())
    override val state: StateFlow<PrinterUiState> = _state.asStateFlow()

    private val timestamp = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val printer: PrinterTransport? = transportFactory { line -> appendLog(line) }

    private val printMutex = Mutex()
    private var connectJob: Job? = null
    private var refreshJob: Job? = null

    override fun connect() {
        val current = _state.value
        if (current.connection.connected || current.connection.connecting || current.busy) return
        val p = printer ?: run {
            setError("This device does not expose a Bluetooth adapter.")
            return
        }

        connectJob = scope.launch {
            _state.update {
                it.copy(connection = it.connection.copy(connecting = true), error = null)
            }
            try {
                p.connect()
                markConnected(p)
                appendLog("Connected to ${p.name ?: p.address}")
                runCatching { refreshStatusInternal(p) }
                    .onFailure { appendLog("Status unavailable: ${humanError(it)}") }
                runCatching { refreshInfoInternal(p) }
                    .onFailure { appendLog("Device info unavailable: ${humanError(it)}") }
            } catch (e: Exception) {
                runCatching { p.close() }
                _state.update {
                    it.copy(connection = ConnectionState(), error = humanError(e))
                }
                appendLog("Connection failed: ${humanError(e)}")
            }
        }
    }

    override fun disconnect() {
        connectJob?.cancel()
        refreshJob?.cancel()
        scope.launch {
            runCatching { printer?.close() }
            _state.update {
                it.copy(
                    connection = ConnectionState(),
                    status = null,
                    info = null,
                    job = null,
                    uploadSent = 0,
                    uploadTotal = 0,
                )
            }
            appendLog("Disconnected")
        }
    }

    override fun refresh() {
        val current = _state.value
        if (!current.connection.connected || current.busy || refreshJob?.isActive == true) return
        val p = printer ?: return
        refreshJob = scope.launch {
            runCatching { refreshStatusInternal(p) }
                .onFailure { appendLog("Status refresh failed: ${humanError(it)}") }
            runCatching { refreshInfoInternal(p) }
                .onFailure { appendLog("Info refresh failed: ${humanError(it)}") }
            if (!p.isConnected) {
                _state.update { it.copy(connection = ConnectionState()) }
            }
        }
    }

    override fun resumePrinter() {
        val p = printer ?: return
        scope.launch {
            try {
                p.request(Methods.RESUME_PRINTER, JSONArray(), pacing.requestTimeoutMs)
                appendLog("Printer resumed")
                delay(pacing.resumeDelayMs)
                refreshStatusInternal(p)
            } catch (e: Exception) {
                setError(humanError(e))
            }
        }
    }

    override fun cancelJob() {
        val jobId = _state.value.job?.jobId ?: return
        val p = printer ?: return
        scope.launch {
            try {
                p.request(Methods.CANCEL_JOB, cancelJobParams(jobId), pacing.requestTimeoutMs)
                appendLog("Cancellation requested for job #$jobId")
            } catch (e: Exception) {
                setError(humanError(e))
            }
        }
    }

    /** Runs in the foreground service; keeps the printer alive for the job. */
    suspend fun print(file: File, copies: Int): Boolean = printMutex.withLock {
        val p = printer ?: run {
            setError("This device does not expose a Bluetooth adapter.")
            return@withLock false
        }

        _state.update {
            it.copy(
                busy = true,
                error = null,
                job = null,
                uploadSent = 0,
                uploadTotal = 0,
            )
        }

        var success = false
        try {
            if (!p.isConnected) {
                p.connect()
                markConnected(p)
            }

            val job = startJob(p, file, copies)
            p.upload(job.frames, pacing.frameDelayMs) { sent, total ->
                _state.update { it.copy(uploadSent = sent, uploadTotal = total) }
            }
            _state.update {
                it.copy(uploadSent = job.frames.size, uploadTotal = job.frames.size)
            }

            // Give the printer a moment to start consuming the job before
            // polling; it is often busy during this window.
            delay(pacing.prePollDelayMs)
            watchJob(p, job.id, job.fileSize, job.frames.size)
            success = true
        } catch (e: Exception) {
            runCatching { p.close() }
            _state.update {
                it.copy(
                    connection = ConnectionState(),
                    status = null,
                    info = null,
                    error = humanError(e),
                )
            }
            appendLog("Print failed: ${humanError(e)}")
        } finally {
            _state.update { it.copy(busy = false) }
        }
        success
    }

    override fun clearError() {
        _state.update { it.copy(error = null) }
    }

    override fun clearJob() {
        _state.update {
            it.copy(
                job = null,
                uploadSent = 0,
                uploadTotal = 0,
            )
        }
    }

    private suspend fun refreshStatusInternal(p: PrinterTransport) {
        val response = p.request(
            Methods.GET_PROP,
            getPropParams(STATUS_PROPS),
            pacing.statusTimeoutMs,
        )
        val status = parseStatus(response.result)
        if (status == null) throw IOException("Unexpected printer status response")
        _state.update { it.copy(status = status) }
    }

    private suspend fun refreshInfoInternal(p: PrinterTransport) {
        val address = _state.value.connection.address.orEmpty()
        val response = p.request(
            Methods.GET_PROP,
            getPropParams(INFO_PROPS),
            pacing.statusTimeoutMs,
        )
        val info = parseInfo(response.result, address)
        if (info != null) {
            _state.update { it.copy(info = info) }
        }
    }

    private suspend fun watchJob(
        p: PrinterTransport,
        jobId: Int,
        fileSize: Long,
        totalFrames: Int,
    ) {
        val deadline = clock() + pacing.jobDeadlineMs
        var lastError: Exception? = null

        while (clock() < deadline) {
            try {
                val response = p.request(
                    Methods.GET_JOB_INFO,
                    jobInfoParams(jobId),
                    pacing.requestTimeoutMs,
                )
                val info = parseJobInfo(response.result)
                if (info != null && applyJobInfo(jobId, fileSize, totalFrames, info)) return
            } catch (e: Exception) {
                lastError = e
                appendLog("Job poll failed (will retry): ${humanError(e)}")
            }
            delay(pacing.pollIntervalMs)
        }

        throw IOException(
            "Timed out waiting for job #$jobId" +
                (lastError?.message?.let { ": $it" } ?: ""),
            lastError,
        )
    }

    private suspend fun startJob(p: PrinterTransport, file: File, copies: Int): CreatedJob {
        val data = file.readBytes()
        if (data.isEmpty()) throw IOException("Prepared print file is empty")
        val response = p.request(
            Methods.PRINT_JOB,
            printJobParams(copies, file.name, data.size.toLong()),
            pacing.requestTimeoutMs,
        )
        val jobId = response.jobId()
            ?: throw IOException("The printer did not return a job id")
        val frames = dataFrames(jobId, data)
        _state.update {
            it.copy(
                job = JobProgress(
                    jobId = jobId,
                    totalFrames = frames.size,
                    fileSize = data.size.toLong(),
                ),
                uploadSent = 0,
                uploadTotal = frames.size,
            )
        }
        appendLog("Job #$jobId created (${frames.size} frames, ${data.size} bytes)")
        return CreatedJob(jobId, frames, data.size.toLong())
    }

    private class CreatedJob(
        val id: Int,
        val frames: List<Frame>,
        val fileSize: Long,
    )

    private suspend fun markConnected(p: PrinterTransport) {
        val name = p.name
        val address = p.address
        _state.update {
            it.copy(
                connection = ConnectionState(
                    connected = true,
                    name = name ?: "Printer",
                    address = address,
                ),
            )
        }
    }

    private fun applyJobInfo(
        jobId: Int,
        fileSize: Long,
        totalFrames: Int,
        info: JobInfo,
    ): Boolean {
        _state.update {
            it.copy(
                job = JobProgress(
                    jobId = jobId,
                    totalFrames = totalFrames,
                    state = info.state,
                    reason = info.reason,
                    transferSize = info.transferSize,
                    fileSize = info.fileSize.takeIf { size -> size > 0 } ?: fileSize,
                    page = info.page,
                    printTimeMs = info.printTimeMs,
                ),
            )
        }
        return info.isFinished
    }

    private fun setError(message: String) {
        _state.update { it.copy(error = message) }
        appendLog("Error: $message")
    }

    private fun appendLog(line: String) {
        val stamped = "${LocalTime.now().format(timestamp)} $line"
        _state.update { current ->
            current.copy(log = (current.log + stamped).takeLast(200))
        }
    }

    private fun humanError(error: Throwable): String {
        val message = error.message?.takeIf { it.isNotBlank() }
            ?: error.javaClass.simpleName
        return when {
            error is SecurityException ||
                message.contains("permission", ignoreCase = true) ->
                "Bluetooth permission is required. Allow Nearby devices access and try again."
            message.contains("not connected", ignoreCase = true) ->
                "The printer is not connected."
            else -> message
        }
    }
}
