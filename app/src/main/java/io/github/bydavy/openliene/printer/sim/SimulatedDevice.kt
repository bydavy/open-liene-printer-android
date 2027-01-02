package io.github.bydavy.openliene.printer.sim

import io.github.bydavy.openliene.protocol.CONNECT_DATA
import io.github.bydavy.openliene.protocol.DOCUMENT_FORMAT_JPEG
import io.github.bydavy.openliene.protocol.Frame
import io.github.bydavy.openliene.protocol.FrameReader
import io.github.bydavy.openliene.protocol.JOB_TYPE_PRINT
import io.github.bydavy.openliene.protocol.MEDIA_SIZE_2X3
import io.github.bydavy.openliene.protocol.Methods
import io.github.bydavy.openliene.protocol.frameCount
import io.github.bydavy.openliene.protocol.le32
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

private const val STATE_IDLE = 20
private const val STATE_PRINTING = 40
private const val STATE_ERROR = 60
private const val SUB_STATE_IDLE = 2000
private const val SUB_STATE_PRINTING = 3004
private const val SUB_STATE_ERROR = 0
private const val JOB_STATE_PROCESSING = 3
private const val JOB_STATE_ABORTED = 7
private const val JOB_STATE_CANCELED = 8
private const val JOB_STATE_FINISHED = 9
private const val REASON_FINISHED = 90001L
private const val JOB_ID_SIZE = 4
private const val METHOD_ERROR_CODE = -5001
private const val AUTO_OFF_INTERVAL = "600"
private const val MEDIA_SIZE_PLACEHOLDER = "media-size"
private const val STATE_IDLE_KEY = "printer-state"
private const val STATE_SUB_KEY = "printer-sub-state"
private const val ALERTS_KEY = "printer-state-alerts"
private const val BATTERY_KEY = "battery"

/**
 * In-process model of a Liene printer.
 *
 * Consumes client bytes through a real [FrameReader] and answers with
 * [Frame.response]-encoded JSON, so tests cover framing, checksums, chunk
 * reassembly, request correlation, and the printer's job state machine.
 */
@Suppress("TooManyFunctions")
internal class SimulatedDevice(
    private val config: SimulatedPrinterConfig,
    private val clock: () -> Long,
) {
    private val reader = FrameReader()
    private val faults = config.faults.toMutableList()
    private val jobs = LinkedHashMap<Int, SimJob>()
    private val recordedViolations = mutableListOf<String>()
    private var nextJobId = config.jobIdStart

    private var printerState = if (config.initialAlerts.isEmpty()) STATE_IDLE else STATE_ERROR
    private var printerSubState = if (config.initialAlerts.isEmpty()) SUB_STATE_IDLE else SUB_STATE_ERROR
    private val alerts = config.initialAlerts.toMutableList()

    /**
     * Feeds client bytes into the frame reader. Returns the encoded response
     * bytes, an empty array when no reply is due, or null to drop the link.
     */
    @Synchronized
    fun receive(bytes: ByteArray): ByteArray? {
        reader.push(bytes)
        val out = ByteArrayOutputStream()
        var drop = false
        var frame = reader.nextFrame()
        while (frame != null && !drop) {
            drop = processFrame(frame, out)
            frame = reader.nextFrame()
        }
        return if (drop) null else out.toByteArray()
    }

    /** Returns true to drop the connection after this frame. */
    private fun processFrame(frame: Frame, out: ByteArrayOutputStream): Boolean {
        return if (frame.connectType == CONNECT_DATA) {
            !handleDataFrame(frame)
        } else {
            val reply = handleJsonFrame(frame)
            if (reply != null) {
                takeNoise()?.let { out.write(it) }
                out.write(reply)
            }
            false
        }
    }

    @Synchronized
    fun uploadedBytes(jobId: Int): ByteArray? = jobs[jobId]?.uploaded?.copyOf()

    @Synchronized
    fun violations(): List<String> = recordedViolations.toList()

    private fun handleJsonFrame(frame: Frame): ByteArray? {
        val request = runCatching {
            JSONObject(String(frame.body, StandardCharsets.UTF_8))
        }.getOrNull()
        return if (request == null) null else handleRequest(request)
    }

    private fun handleRequest(request: JSONObject): ByteArray? {
        val id = request.optInt("id", 0)
        val method = request.optString("method")
        val params = request.opt("params")
        if (consumeIgnore(method)) return null
        val failure = consumeFail(method)
        return if (failure != null) {
            errorFrame(id, failure)
        } else {
            dispatch(id, method, params)
        }
    }

    private fun dispatch(id: Int, method: String, params: Any?): ByteArray {
        advanceJobs()
        val result = try {
            when (method) {
                Methods.GET_PROP -> handleGetProp(params)
                Methods.PRINT_JOB -> handlePrintJob(params)
                Methods.GET_JOB_INFO -> handleGetJobInfo(params)
                Methods.CANCEL_JOB -> handleCancelJob(params)
                Methods.RESUME_PRINTER -> handleResumePrinter()
                Methods.JOB_ID_LIST -> JSONArray(jobs.keys.toList())
                else -> null
            }
        } catch (e: SimulatedRequestException) {
            return errorFrame(id, e.message ?: "Simulated printer error")
        }
        return if (result == null) {
            errorFrame(id, "Unsupported method: $method")
        } else {
            successFrame(id, result)
        }
    }

    private fun handleGetProp(params: Any?): Any {
        val names = params as? JSONArray
            ?: throw SimulatedRequestException("get-prop expects an array of property names")
        val result = JSONArray()
        for (index in 0 until names.length()) {
            result.put(property(names.optString(index)))
        }
        return result
    }

    private fun property(prop: String): Any = when (prop) {
        STATE_IDLE_KEY -> printerState.toString()
        STATE_SUB_KEY -> printerSubState.toString()
        ALERTS_KEY -> alertString()
        MEDIA_SIZE_PLACEHOLDER -> JSONObject()
        BATTERY_KEY -> config.battery.toString()
        "model" -> config.model
        "mac-address" -> config.macAddress
        "serial-number" -> config.serialNumber
        "sn-pcba" -> config.snPcba
        "firmware-revision" -> config.firmwareRevision
        "hardware-revision" -> config.hardwareRevision
        "auto-off-interval" -> AUTO_OFF_INTERVAL
        else -> ""
    }

    private fun alertString(): String =
        if (alerts.isEmpty()) "::0" else alerts.joinToString("") { "::$it" }

    private fun handlePrintJob(params: Any?): Any {
        val body = params as? JSONObject
            ?: throw SimulatedRequestException("print-job expects an object")
        validatePrintJob(body)?.let { problem -> throw SimulatedRequestException(problem) }

        val jobId = nextJobId++
        val fileSize = body.getLong("file-size")
        jobs[jobId] = SimJob(
            id = jobId,
            copies = body.getInt("copies"),
            documentName = body.optString("document-name"),
            fileSize = fileSize,
            totalFrames = frameCount(fileSize.toInt()),
        )
        return JSONObject().put("job-id", jobId)
    }

    private fun validatePrintJob(body: JSONObject): String? {
        val copies = body.optInt("copies", -1)
        val fileSize = body.optLong("file-size", -1)
        return when {
            copies <= 0 -> "Invalid copies"
            fileSize <= 0 || fileSize > Int.MAX_VALUE -> "Invalid file-size"
            body.optInt("media-size", -1) != MEDIA_SIZE_2X3 -> "Unsupported media-size"
            body.optInt("document-format", -1) != DOCUMENT_FORMAT_JPEG ->
                "Unsupported document-format"
            body.optInt("job-type", -1) != JOB_TYPE_PRINT -> "Unsupported job-type"
            else -> null
        }
    }

    /** Returns false when the connection should be dropped. */
    private fun handleDataFrame(frame: Frame): Boolean {
        val job = jobFor(frame)
        var drop = false
        if (job != null && acceptChunk(job, frame)) {
            drop = consumeDrop(job.receivedFrames)
            if (!drop) {
                consumeAbort(job, job.receivedFrames)
                if (job.state == JOB_STATE_PROCESSING && job.receivedFrames == job.totalFrames) {
                    completeUpload(job)
                }
            }
        }
        return !drop
    }

    private fun jobFor(frame: Frame): SimJob? {
        if (frame.body.size < JOB_ID_SIZE) {
            recordedViolations += "data frame shorter than job id"
            return null
        }
        val jobId = le32(frame.body, 0).toInt()
        val job = jobs[jobId]
        if (job == null) recordedViolations += "data frame for unknown job #$jobId"
        return job
    }

    private fun acceptChunk(job: SimJob, frame: Frame): Boolean {
        if (job.state != JOB_STATE_PROCESSING || job.uploadComplete) return false
        val index = frame.pkgNum - 1
        val problem = when {
            frame.pkgTotal != job.totalFrames || index !in 0 until job.totalFrames ->
                "bad package index ${frame.pkgNum}/${frame.pkgTotal}"
            job.chunks[index] != null -> "duplicate package ${frame.pkgNum}"
            else -> null
        }
        return if (problem != null) {
            recordedViolations += problem
            false
        } else {
            val chunk = frame.body.copyOfRange(JOB_ID_SIZE, frame.body.size)
            job.chunks[index] = chunk
            job.receivedFrames += 1
            job.receivedBytes += chunk.size
            job.transferSize = job.receivedBytes.coerceAtMost(job.fileSize)
            true
        }
    }

    private fun completeUpload(job: SimJob) {
        val bytes = ByteArray(job.fileSize.toInt())
        var offset = 0
        for (chunk in job.chunks) {
            val part = chunk ?: return
            val length = minOf(part.size, bytes.size - offset)
            part.copyInto(bytes, offset, 0, length)
            offset += length
        }
        job.uploaded = bytes
        job.uploadComplete = true
        job.transferSize = job.fileSize
        job.page = 1
        job.printStartedAt = clock()
        printerState = STATE_PRINTING
        printerSubState = SUB_STATE_PRINTING

        val alert = takeFault<SimulatedFault.AlertWhilePrinting>()
        if (alert != null) {
            alerts += alert.code
            printerState = STATE_ERROR
            printerSubState = SUB_STATE_ERROR
            job.printStartedAt = null
        }
    }

    private fun handleGetJobInfo(params: Any?): Any {
        val jobId = when (params) {
            is JSONObject -> params.optInt("job-id", params.optInt("job_id", -1))
            is JSONArray -> params.optInt(0, -1)
            else -> -1
        }
        val job = jobs[jobId] ?: throw SimulatedRequestException("Unknown job id $jobId")
        val now = clock()
        if (job.state == JOB_STATE_PROCESSING && job.printStartedAt != null) {
            job.printTimeMs = now - job.printStartedAt!!
        }
        val info = JSONObject()
            .put("job-id", job.id)
            .put("job-state", job.state)
            .put("job-sub-state", job.printerSubState())
            .put("transfer-size", job.transferSize)
            .put("file-size", job.fileSize)
            .put("printing-page-number", job.page)
            .put("print-time", job.printTimeMs)
            .put("copies", job.copies)
            .put("document-name", job.documentName)
        job.reason?.let { info.put("job-state-reason", it) }
        return JSONArray().put(info)
    }

    private fun handleCancelJob(params: Any?): Any {
        val jobId = when (params) {
            is JSONArray -> params.optInt(0, -1)
            is JSONObject -> params.optInt("job-id", params.optInt("job_id", -1))
            else -> -1
        }
        val job = jobs[jobId] ?: throw SimulatedRequestException("Unknown job id $jobId")
        if (faults.any { it is SimulatedFault.IgnoreCancel }) return true
        advanceJobs()
        if (job.state == JOB_STATE_PROCESSING) {
            job.printStartedAt?.let { job.printTimeMs = clock() - it }
            job.state = JOB_STATE_CANCELED
            job.printStartedAt = null
            if (alerts.isEmpty() && jobs.values.none { it.state == JOB_STATE_PROCESSING }) {
                printerState = STATE_IDLE
                printerSubState = SUB_STATE_IDLE
            }
        }
        return true
    }

    private fun handleResumePrinter(): Any {
        alerts.clear()
        val now = clock()
        var printing = false
        for (job in jobs.values) {
            if (job.state == JOB_STATE_PROCESSING && job.uploadComplete) {
                if (job.printStartedAt == null) job.printStartedAt = now
                printing = true
            }
        }
        printerState = if (printing) STATE_PRINTING else STATE_IDLE
        printerSubState = if (printing) SUB_STATE_PRINTING else SUB_STATE_IDLE
        return true
    }

    private fun advanceJobs() {
        val now = clock()
        var printing = false
        for (job in jobs.values) {
            if (job.state != JOB_STATE_PROCESSING) continue
            val startedAt = job.printStartedAt
            if (startedAt != null && alerts.isEmpty()) {
                val elapsed = now - startedAt
                if (elapsed >= config.printDurationMs) {
                    job.state = JOB_STATE_FINISHED
                    job.reason = REASON_FINISHED
                    job.printTimeMs = elapsed
                    job.page = 1
                    job.transferSize = job.fileSize
                    job.printStartedAt = null
                } else {
                    printing = true
                }
            } else if (job.uploadComplete) {
                printing = true
            }
        }
        if (alerts.isEmpty() && (printerState == STATE_PRINTING || printerState == STATE_ERROR)) {
            printerState = if (printing) STATE_PRINTING else STATE_IDLE
            printerSubState = if (printing) SUB_STATE_PRINTING else SUB_STATE_IDLE
        }
    }

    private fun takeNoise(): ByteArray? {
        val index = faults.indexOfFirst { it is SimulatedFault.InjectNoise }
        if (index < 0) return null
        val fault = faults[index] as SimulatedFault.InjectNoise
        if (fault.times <= 1) faults.removeAt(index) else faults[index] = fault.copy(times = fault.times - 1)
        return fault.bytes
    }

    private fun consumeFail(method: String): String? {
        val index = faults.indexOfFirst {
            it is SimulatedFault.FailMethod && it.method == method
        }
        if (index < 0) return null
        val fault = faults[index] as SimulatedFault.FailMethod
        if (fault.times <= 1) faults.removeAt(index) else faults[index] = fault.copy(times = fault.times - 1)
        return fault.message
    }

    private fun consumeIgnore(method: String): Boolean {
        val index = faults.indexOfFirst {
            it is SimulatedFault.IgnoreMethod && it.method == method
        }
        if (index < 0) return false
        val fault = faults[index] as SimulatedFault.IgnoreMethod
        if (fault.times <= 1) faults.removeAt(index) else faults[index] = fault.copy(times = fault.times - 1)
        return true
    }

    private fun consumeDrop(receivedFrames: Int): Boolean {
        val index = faults.indexOfFirst {
            it is SimulatedFault.DropDuringUpload && receivedFrames >= it.afterFrames
        }
        if (index < 0) return false
        faults.removeAt(index)
        return true
    }

    private fun consumeAbort(job: SimJob, receivedFrames: Int) {
        val index = faults.indexOfFirst {
            it is SimulatedFault.AbortDuringUpload && receivedFrames >= it.afterFrames
        }
        if (index < 0) return
        val fault = faults.removeAt(index) as SimulatedFault.AbortDuringUpload
        job.state = JOB_STATE_ABORTED
        job.reason = fault.reason
        job.printStartedAt = null
    }

    private inline fun <reified T : SimulatedFault> takeFault(): T? {
        val index = faults.indexOfFirst { it is T }
        if (index < 0) return null
        return faults.removeAt(index) as T
    }

    private fun successFrame(id: Int, result: Any): ByteArray {
        val json = JSONObject().put("id", id).put("result", result)
        return encode(json)
    }

    private fun errorFrame(id: Int, message: String): ByteArray {
        val error = JSONObject().put("code", METHOD_ERROR_CODE).put("message", message)
        val json = JSONObject().put("id", id).put("error", error)
        return encode(json)
    }

    private fun encode(json: JSONObject): ByteArray {
        val body = json.toString().toByteArray(StandardCharsets.UTF_8)
        return Frame.response(body).encode()
    }

    private class SimJob(
        val id: Int,
        val copies: Int,
        val documentName: String,
        val fileSize: Long,
        val totalFrames: Int,
    ) {
        var state: Int = JOB_STATE_PROCESSING
        var reason: Long? = null
        var transferSize: Long = 0
        var page: Long = 0
        var printTimeMs: Long = 0
        var printStartedAt: Long? = null
        var uploadComplete: Boolean = false
        var receivedFrames: Int = 0
        var receivedBytes: Long = 0
        val chunks: Array<ByteArray?> = arrayOfNulls(totalFrames)
        var uploaded: ByteArray? = null

        fun printerSubState(): Int =
            if (state == JOB_STATE_PROCESSING) SUB_STATE_PRINTING else SUB_STATE_IDLE
    }

    private class SimulatedRequestException(message: String) : Exception(message)
}
