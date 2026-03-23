package com.example.landgps.network

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages Bluetooth connection to external GNSS receivers (SPP Profile).
 */
class BluetoothGnssManager {
    private val TAG = "BluetoothGnss"
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    
    private var bluetoothSocket: BluetoothSocket? = null
    private val isConnected = AtomicBoolean(false)
    
    // Callbacks
    var nmeaCallback: ((String) -> Unit)? = null
    var statusCallback: ((String) -> Unit)? = null

    fun connect(device: BluetoothDevice) {
        if (isConnected.get()) return
        
        Thread {
            try {
                statusCallback?.invoke("Connecting to ${device.name}...")
                bluetoothSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                bluetoothSocket?.connect()
                
                isConnected.set(true)
                statusCallback?.invoke("Connected to GNSS Receiver")

                val inputStream = bluetoothSocket!!.inputStream
                val buffer = ByteArray(1024)
                
                // Read NMEA data from receiver
                val stringBuilder = StringBuilder()
                while (isConnected.get()) {
                    val bytesRead = inputStream.read(buffer)
                    if (bytesRead == -1) break
                    
                    val chunk = String(buffer, 0, bytesRead)
                    for (char in chunk) {
                        if (char == '\n') {
                            nmeaCallback?.invoke(stringBuilder.toString().trim())
                            stringBuilder.clear()
                        } else if (char != '\r') {
                            stringBuilder.append(char)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Bluetooth Connection Error", e)
                statusCallback?.invoke("BT Error: ${e.message}")
                disconnect()
            }
        }.start()
    }

    fun sendRtcm(data: ByteArray) {
        if (!isConnected.get()) return
        try {
            bluetoothSocket?.outputStream?.write(data)
            bluetoothSocket?.outputStream?.flush()
        } catch (e: Exception) {
            Log.e(TAG, "Error sending RTCM", e)
        }
    }

    fun disconnect() {
        isConnected.set(false)
        try {
            bluetoothSocket?.close()
        } catch (e: Exception) {
            // Ignore
        }
        bluetoothSocket = null
        statusCallback?.invoke("BT Disconnected")
    }
}
