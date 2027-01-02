package io.github.bydavy.openliene.printer

import io.github.bydavy.openliene.protocol.Frame
import io.github.bydavy.openliene.protocol.FrameReader
import io.github.bydavy.openliene.protocol.RpcResponse
import io.github.bydavy.openliene.protocol.parseResponse
import io.github.bydavy.openliene.protocol.requestJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private const val REQUEST_POLL_SLICE_MS = 250L
private const val READ_BUFFER_SIZE = 4096

/**
 * Framed JSON-RPC session over a [ByteLink].
 *
 * Reads are blocking, so a dedicated reader thread feeds complete frames into
 * a queue. Requests write one JSON frame and poll the queue for the response
 * with the matching id; uploads write data frames with a pacing delay.
 *
 * This is transport-independent: the Bluetooth transport and the in-process
 * simulator both run through it, so tests cover the same request loop.
 */
class FramedChannel(
    private val link: ByteLink,
    private val log: (String) -> Unit,
) {
    private var reader = FrameReader()
    private var nextId = 1
    private val ioMutex = Mutex()
    private val incoming = LinkedBlockingQueue<Frame>()
    private val readerLock = Any()

    @Volatile private var output: OutputStream? = link.output

    @Volatile private var reading = true

    @Volatile private var closed = false

    @Volatile private var readError: IOException? = null

    private val readThread: Thread

    init {
        readThread = Thread({ readLoop(link.input) }, "liene-framed-reader").apply {
            isDaemon = true
            start()
        }
    }

    val isOpen: Boolean
        get() = !closed && readError == null

    suspend fun request(
        method: String,
        params: Any?,
        timeoutMs: Int = 20_000,
    ): RpcResponse = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val out = output ?: throw IOException("Printer is not connected")
            val id = nextId++
            log("→ $method (id $id)")
            writeFrame(out, Frame.json(requestJson(id, method, params)))

            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                readError?.let {
                    throw IOException("Bluetooth read failed: ${it.message}", it)
                }
                if (closed) throw IOException("Printer is not connected")
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) {
                    throw IOException("Timed out waiting for '$method'")
                }
                val frame = incoming.poll(
                    minOf(remaining, REQUEST_POLL_SLICE_MS),
                    TimeUnit.MILLISECONDS,
                ) ?: continue
                val response = parseResponse(frame)
                if (response != null && response.id == id) {
                    if (response.error != null) {
                        throw IOException(response.errorText() ?: "Printer returned an error")
                    }
                    log("← $method ok (id $id)")
                    return@withLock response
                }
            }
            @Suppress("UNREACHABLE_CODE")
            throw IOException("Unreachable")
        }
    }

    suspend fun upload(
        frames: List<Frame>,
        frameDelayMs: Long = 20,
        onProgress: (sent: Int, total: Int) -> Unit,
    ) = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val out = output ?: throw IOException("Printer is not connected")
            frames.forEachIndexed { index, frame ->
                writeFrame(out, frame)
                onProgress(index + 1, frames.size)
                if (frameDelayMs > 0) delay(frameDelayMs)
            }
            runCatching { out.flush() }
            log("Uploaded ${frames.size} frames")
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) { closeNow() }

    fun closeNow() {
        reading = false
        closed = true
        readThread.interrupt()
        output = null
        runCatching { link.close() }
        synchronized(readerLock) { reader = FrameReader() }
        incoming.clear()
        readError = null
    }

    @Suppress("TooGenericExceptionCaught")
    private fun readLoop(stream: InputStream) {
        val buffer = ByteArray(READ_BUFFER_SIZE)
        try {
            while (reading) {
                val read = stream.read(buffer)
                if (read < 0) break
                synchronized(readerLock) {
                    reader.push(buffer.copyOf(read))
                    while (true) {
                        val frame = reader.nextFrame() ?: break
                        incoming.offer(frame)
                    }
                }
            }
            if (reading) readError = IOException("Printer closed the connection")
        } catch (e: IOException) {
            if (reading) readError = e
        } catch (e: Exception) {
            if (reading) readError = IOException("Bluetooth read failed", e)
        } finally {
            reading = false
        }
    }

    private fun writeFrame(out: OutputStream, frame: Frame) {
        out.write(frame.encode())
        out.flush()
    }
}
