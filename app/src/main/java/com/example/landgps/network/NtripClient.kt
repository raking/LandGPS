package com.example.landgps.network

import android.util.Base64
import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * NTRIP Client to connect to NGII (or other) NTRIP Casters.
 * Streams RTCM correction data from the caster.
 */
class NtripClient(
    private val host: String,
    private val port: Int,
    private val mountPoint: String,
    private val user: String,
    private val pass: String
) {
    private val TAG = "NtripClient"
    private var socket: Socket? = null
    private val isRunning = AtomicBoolean(false)
    
    // Callback to send RTCM data to Bluetooth/USB GNSS receiver
    var rtcmCallback: ((ByteArray) -> Unit)? = null
    var statusCallback: ((String) -> Unit)? = null

    fun start() {
        if (isRunning.get()) return
        isRunning.set(true)
        
        Thread {
            try {
                statusCallback?.invoke("Connecting to $host:$port...")
                socket = Socket(host, port)
                val outputStream = socket!!.getOutputStream()
                val inputStream = socket!!.getInputStream()

                // 1. Send NTRIP Request
                val auth = Base64.encodeToString("$user:$pass".toByteArray(), Base64.NO_WRAP)
                val request = "GET /$mountPoint HTTP/1.0\r\n" +
                        "User-Agent: NTRIP LandGPS/1.0\r\n" +
                        "Authorization: Basic $auth\r\n" +
                        "Connection: close\r\n" +
                        "\r\n"
                
                outputStream.write(request.toByteArray())
                outputStream.flush()

                // 2. Read Response Header
                val responseHeader = readLine(inputStream)
                Log.d(TAG, "Response: $responseHeader")
                
                if (responseHeader.contains("ICY 200 OK") || responseHeader.contains("HTTP/1.0 200 OK") || responseHeader.contains("HTTP/1.1 200 OK")) {
                    statusCallback?.invoke("Connected to $mountPoint")
                    
                    // 3. Stream RTCM data
                    val buffer = ByteArray(2048)
                    while (isRunning.get()) {
                        val bytesRead = inputStream.read(buffer)
                        if (bytesRead == -1) break
                        
                        val data = buffer.copyOf(bytesRead)
                        rtcmCallback?.invoke(data)
                    }
                } else {
                    statusCallback?.invoke("Auth Failed: $responseHeader")
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error in NTRIP connection", e)
                statusCallback?.invoke("Error: ${e.message}")
            } finally {
                stop()
            }
        }.start()
    }

    fun stop() {
        isRunning.set(false)
        try {
            socket?.close()
        } catch (e: Exception) {
            // Ignore
        }
        socket = null
        statusCallback?.invoke("Disconnected")
    }

    private fun readLine(inputStream: InputStream): String {
        val sb = StringBuilder()
        var b: Int
        while (inputStream.read().also { b = it } != -1) {
            if (b == '\n'.toInt()) break
            if (b != '\r'.toInt()) sb.append(b.toChar())
        }
        return sb.toString()
    }
}
