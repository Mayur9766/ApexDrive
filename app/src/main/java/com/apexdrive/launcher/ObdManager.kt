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

data class TelemetryData(
    val speedKmh: Int = 0,
    val coolantTempC: Int = 0,
    val engineLoadPct: Int = 0,
    val throttlePct: Int = 0,
    val status: String = "Disconnected",
    val isConnected: Boolean = false
)

class ObdManager {
    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    private var pollingJob: Job? = null

    private val _telemetry = MutableStateFlow(TelemetryData())
    val telemetry: StateFlow<TelemetryData> = _telemetry

    @SuppressLint("MissingPermission")
    fun connectAndPoll(deviceNameKeyword: String = "OBD", scope: CoroutineScope) {
        pollingJob?.cancel()
        pollingJob = scope.launch(Dispatchers.IO) {
            try {
                @Suppress("DEPRECATION")
                val adapter = BluetoothAdapter.getDefaultAdapter() ?: run {
                    _telemetry.value = TelemetryData(status = "No Bluetooth")
                    return@launch
                }

                val device: BluetoothDevice = adapter.bondedDevices.firstOrNull {
                    it.name?.contains(deviceNameKeyword, ignoreCase = true) == true ||
                        it.name?.contains("ELM", ignoreCase = true) == true ||
                        it.name?.contains("V-LINK", ignoreCase = true) == true
                } ?: run {
                    _telemetry.value = TelemetryData(status = "Pair ELM327 in Settings")
                    return@launch
                }

                _telemetry.value = _telemetry.value.copy(status = "Connecting to ${device.name}...")
                socket = device.createRfcommSocketToServiceRecord(sppUuid)
                adapter.cancelDiscovery()
                socket?.connect()

                val outStream = socket!!.outputStream
                val inStream = socket!!.inputStream

                sendCommand(outStream, inStream, "ATZ")
                delay(800)
                sendCommand(outStream, inStream, "ATE0")
                sendCommand(outStream, inStream, "ATL0")
                sendCommand(outStream, inStream, "ATSP0")

                _telemetry.value = TelemetryData(status = "Connected", isConnected = true)

                while (isActive && socket?.isConnected == true) {
                    val speed = parseSingleBytePid(sendCommand(outStream, inStream, "010D"), "410D")
                    val coolant = parseSingleBytePid(sendCommand(outStream, inStream, "0105"), "4105")?.minus(40)
                    val load = parseSingleBytePid(sendCommand(outStream, inStream, "0104"), "4104")?.let { (it * 100) / 255 }
                    val throttle = parseSingleBytePid(sendCommand(outStream, inStream, "0111"), "4111")?.let { (it * 100) / 255 }

                    _telemetry.value = TelemetryData(
                        speedKmh = speed ?: _telemetry.value.speedKmh,
                        coolantTempC = coolant ?: _telemetry.value.coolantTempC,
                        engineLoadPct = load ?: _telemetry.value.engineLoadPct,
                        throttlePct = throttle ?: _telemetry.value.throttlePct,
                        status = "Live OBD2",
                        isConnected = true
                    )
                    delay(120)
                }
            } catch (e: Exception) {
                _telemetry.value = TelemetryData(status = "Retrying... (${e.localizedMessage ?: "Err"})")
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
        while (System.currentTimeMillis() - start < 1500) {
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
        val hexByte = raw.substring(idx + header.length, idx + header.length + 2)
        return hexByte.toIntOrNull(16)
    }

    fun disconnect() {
        pollingJob?.cancel()
        try { socket?.close() } catch (_: Exception) {}
        socket = null
    }
}
