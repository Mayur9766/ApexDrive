package com.apexdrive.launcher

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.math.sin

data class TelemetryData(
    val speedKmh: Int = 0,
    val rpm: Int = 0,
    val coolantTempC: Int = 0,
    val engineLoadPct: Int = 0,
    val throttlePct: Int = 0,
    val voltage: String = "--.-V",
    val tripKm: Float = 0f,
    val driveSeconds: Long = 0L,
    val status: String = "Tap to Connect",
    val isConnected: Boolean = false,
    val isDemo: Boolean = false
)

class ObdManager {
    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    private var job: Job? = null

    private val _telemetry = MutableStateFlow(TelemetryData())
    val telemetry: StateFlow<TelemetryData> = _telemetry

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<BluetoothDevice> {
        return try {
            @Suppress("DEPRECATION")
            BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.toList() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun startDemo(scope: CoroutineScope) {
        disconnect()
        job = scope.launch(Dispatchers.Default) {
            var t = 0.0
            var trip = 0f
            var secs = 0L
            var tick = 0
            while (isActive) {
                t += 0.14
                val speed = (58 + 38 * sin(t * 0.65)).toInt().coerceIn(0, 140)
                val rpm = (1900 + speed * 32 + 300 * sin(t * 1.4)).toInt().coerceIn(750, 6200)
                val coolant = (88 + 6 * sin(t * 0.15)).toInt()
                val load = (32 + 28 * sin(t * 0.8 + 0.5)).toInt().coerceIn(10, 95)
                val throttle = (22 + 25 * sin(t * 0.8 + 0.2)).toInt().coerceIn(0, 90)
                trip += (speed / 3600f) * 0.1f
                tick++
                if (tick % 10 == 0) secs++

                _telemetry.value = TelemetryData(
                    speedKmh = speed,
                    rpm = rpm,
                    coolantTempC = coolant,
                    engineLoadPct = load,
                    throttlePct = throttle,
                    voltage = "13.9V",
                    tripKm = trip,
                    driveSeconds = secs,
                    status = "DEMO MODE",
                    isConnected = true,
                    isDemo = true
                )
                delay(100)
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connectAndPoll(targetAddress: String? = null, scope: CoroutineScope) {
        disconnect()
        job = scope.launch(Dispatchers.IO) {
            try {
                @Suppress("DEPRECATION")
                val adapter = BluetoothAdapter.getDefaultAdapter() ?: run {
                    _telemetry.value = TelemetryData(status = "No Bluetooth")
                    return@launch
                }

                val bonded = adapter.bondedDevices
                val device: BluetoothDevice = (if (targetAddress != null) {
                    bonded.firstOrNull { it.address == targetAddress }
                } else {
                    bonded.firstOrNull {
                        it.name?.contains("OBD", ignoreCase = true) == true ||
                            it.name?.contains("ELM", ignoreCase = true) == true ||
                            it.name?.contains("V-LINK", ignoreCase = true) == true
                    }
                }) ?: run {
                    _telemetry.value = TelemetryData(status = "Pair ELM327 in Settings")
                    return@launch
                }

                _telemetry.value = _telemetry.value.copy(status = "Connecting ${device.name ?: "OBD"}...", isDemo = false)
                socket = device.createRfcommSocketToServiceRecord(sppUuid)
                adapter.cancelDiscovery()
                socket?.connect()

                val outStream = socket!!.outputStream
                val inStream = socket!!.inputStream

                sendCommand(outStream, inStream, "ATZ")
                delay(700)
                sendCommand(outStream, inStream, "ATE0")
                sendCommand(outStream, inStream, "ATL0")
                sendCommand(outStream, inStream, "ATSP0")

                var lastTime = System.currentTimeMillis()
                var tripKm = 0f
                val startTime = lastTime
                var voltCounter = 0
                var voltageStr = "--.-V"

                _telemetry.value = TelemetryData(status = "Live: ${device.name ?: "ELM327"}", isConnected = true)

                while (isActive && socket?.isConnected == true) {
                    val speed = parseSingleBytePid(sendCommand(outStream, inStream, "010D"), "410D")
                        ?: _telemetry.value.speedKmh
                    val rpm = parseTwoBytePid(sendCommand(outStream, inStream, "010C"), "410C")?.div(4)
                        ?: _telemetry.value.rpm
                    val coolant = parseSingleBytePid(sendCommand(outStream, inStream, "0105"), "4105")?.minus(40)
                        ?: _telemetry.value.coolantTempC
                    val load = parseSingleBytePid(sendCommand(outStream, inStream, "0104"), "4104")?.let { (it * 100) / 255 }
                        ?: _telemetry.value.engineLoadPct
                    val throttle = parseSingleBytePid(sendCommand(outStream, inStream, "0111"), "4111")?.let { (it * 100) / 255 }
                        ?: _telemetry.value.throttlePct

                    if (voltCounter % 15 == 0) {
                        val rawVolt = sendCommand(outStream, inStream, "ATRV")
                        val match = Regex("\\d+\\.?\\d*V").find(rawVolt)
                        if (match != null) voltageStr = match.value
                    }
                    voltCounter++

                    val now = System.currentTimeMillis()
                    val dtHours = (now - lastTime) / 3600000f
                    tripKm += speed * dtHours
                    lastTime = now

                    _telemetry.value = TelemetryData(
                        speedKmh = speed,
                        rpm = rpm,
                        coolantTempC = coolant,
                        engineLoadPct = load,
                        throttlePct = throttle,
                        voltage = voltageStr,
                        tripKm = tripKm,
                        driveSeconds = (now - startTime) / 1000L,
                        status = "Live OBD2",
                        isConnected = true,
                        isDemo = false
                    )
                    delay(100)
                }
            } catch (e: Exception) {
                _telemetry.value = TelemetryData(status = "Disconnected (${e.localizedMessage ?: "Err"})")
                disconnect()
            }
        }
    }

    private fun sendCommand(out: OutputStream, input: InputStream, cmd: String): String {
        out.write("$cmd\r".toByteArray())
        out.flush()
        val sb = StringBuilder()
        var c: Int
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 1200) {
            if (input.available() > 0) {
                c = input.read()
                if (c == -1 || c.toChar() == '>') break
                sb.append(c.toChar())
            } else {
                Thread.sleep(10)
            }
        }
        return sb.toString().replace("\\s".toRegex(), "").uppercase()
    }

    private fun parseSingleBytePid(raw: String, header: String): Int? {
        val idx = raw.indexOf(header)
        if (idx == -1 || idx + header.length + 2 > raw.length) return null
        return raw.substring(idx + header.length, idx + header.length + 2).toIntOrNull(16)
    }

    private fun parseTwoBytePid(raw: String, header: String): Int? {
        val idx = raw.indexOf(header)
        if (idx == -1 || idx + header.length + 4 > raw.length) return null
        return raw.substring(idx + header.length, idx + header.length + 4).toIntOrNull(16)
    }

    fun disconnect() {
        job?.cancel()
        job = null
        try { socket?.close() } catch (_: Exception) {}
        socket = null
    }
}
