package io.github.bydavy.openliene.printer.sim

/** Settings and injectable faults for [SimulatedPrinter]. */
data class SimulatedPrinterConfig(
    val deviceName: String = "Liene Pearl N200 Pro (Simulated)",
    val model: String = "Liene Pearl N200 Pro",
    val serialNumber: String = "SIM-3015-0001",
    val snPcba: String = "SIM-PCBA-0001",
    val firmwareRevision: String = "SIM-1.0.0",
    val hardwareRevision: String = "SIM-1.0",
    val bluetoothAddress: String = "02:00:00:00:00:01",
    val macAddress: String = "02:00:00:00:00:01",
    val battery: Int = 4,
    val initialAlerts: List<Int> = emptyList(),
    val printDurationMs: Long = 3_000,
    val jobIdStart: Int = 20,
    val faults: List<SimulatedFault> = emptyList(),
)

/** Scripted misbehaviour the simulator can inject into a session. */
sealed interface SimulatedFault {
    /** Answer the next [times] requests for [method] with a JSON-RPC error. */
    data class FailMethod(
        val method: String,
        val message: String = "Simulated printer error",
        val times: Int = 1,
    ) : SimulatedFault

    /** Do not answer the next [times] requests for [method] (client times out). */
    data class IgnoreMethod(val method: String, val times: Int = 1) : SimulatedFault

    /** Close the connection once an upload has received [afterFrames] frames. */
    data class DropDuringUpload(val afterFrames: Int) : SimulatedFault

    /** Abort the job (state 7) after [afterFrames] frames, like a buffer overflow. */
    data class AbortDuringUpload(val afterFrames: Int, val reason: Long = 90002) : SimulatedFault

    /** Raise [code] when printing starts; pause until `resume-printer`. */
    data class AlertWhilePrinting(val code: Int) : SimulatedFault

    /** Accept `cancel-job` but keep the job running. */
    data object IgnoreCancel : SimulatedFault

    /** Prepend raw bytes before the next [times] responses to test stream resync. */
    data class InjectNoise(val bytes: ByteArray, val times: Int = 1) : SimulatedFault
}
