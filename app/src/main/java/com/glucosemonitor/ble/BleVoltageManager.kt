package com.glucosemonitor.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.nio.charset.StandardCharsets
import java.util.UUID

class BleVoltageManager(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onVoltage: (Double) -> Unit,
    private val onInvalidLine: () -> Unit,
    private val onDisconnected: (String) -> Unit
) {
    companion object {
        val UART_SERVICE_UUID: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        val UART_CHAR_UUID: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val SCAN_TIMEOUT_MS = 10_000L
    }

    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        mgr.adapter
    }

    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var scanning = false
    private val lineBuffer = StringBuilder()

    private val scanTimeoutRunnable = Runnable {
        if (scanning) {
            stopScan()
            onDisconnected("扫描超时：未找到 HC-05 BLE 模块，请确认模块已上电且未被其他设备连接。")
        }
    }

    @SuppressLint("MissingPermission")
    fun startScanAndConnect() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            onDisconnected("请先在手机设置中开启蓝牙。")
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            onDisconnected("当前设备不支持 BLE 扫描。")
            return
        }

        disconnect()
        scanning = true
        onStatus("正在扫描 HC-05 BLE 广播...")
        handler.postDelayed(scanTimeoutRunnable, SCAN_TIMEOUT_MS)

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner.startScan(null, settings, scanCallback)
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        if (!scanning) return
        scanning = false
        handler.removeCallbacks(scanTimeoutRunnable)
        bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val name = device.name ?: result.scanRecord?.deviceName ?: ""
            val hasFfe0 = result.scanRecord?.serviceUuids?.any { it.uuid == UART_SERVICE_UUID } == true

            if (name.contains("HC-05", ignoreCase = true) || hasFfe0) {
                stopScan()
                val label = if (name.isNotBlank()) name else device.address
                onStatus("已找到 $label，正在连接...")
                connectToDevice(device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            stopScan()
            onDisconnected("BLE 扫描失败（错误码 $errorCode）")
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice) {
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, gattCallback)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                onStatus("已连接，正在读取 FFE0 数据服务...")
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                disconnect()
                onDisconnected("HC-05 已断开连接 (status=$status)")
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                onDisconnected("读取 BLE 服务失败 ($status)")
                return
            }
            val service = gatt.getService(UART_SERVICE_UUID)
            if (service == null) {
                onDisconnected("未找到 FFE0 数据服务，请确认模块固件支持 BLE。")
                return
            }
            val ch = service.getCharacteristic(UART_CHAR_UUID)
            if (ch == null) {
                onDisconnected("在 FFE0 服务中找不到 FFE1 数据通道。")
                return
            }

            gatt.setCharacteristicNotification(ch, true)
            val descriptor = ch.getDescriptor(CCCD_UUID)
            if (descriptor != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(descriptor)
                }
            }
            onStatus("HC-05 已连接并订阅 FFE1，等待 Nano 数据...")
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val bytes = characteristic.value ?: return
            handleIncomingBytes(bytes)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleIncomingBytes(value)
        }
    }

    private fun handleIncomingBytes(bytes: ByteArray) {
        val text = String(bytes, StandardCharsets.UTF_8)
        synchronized(lineBuffer) {
            for (ch in text) {
                if (ch == '\n' || ch == '\r') {
                    if (lineBuffer.isNotEmpty()) {
                        val line = lineBuffer.toString().trim()
                        lineBuffer.setLength(0)
                        parseVoltageLine(line)
                    }
                } else {
                    if (lineBuffer.length < 128) {
                        lineBuffer.append(ch)
                    } else {
                        lineBuffer.setLength(0)
                        onInvalidLine()
                    }
                }
            }
        }
    }

    private fun parseVoltageLine(line: String) {
        val v = line.toDoubleOrNull()
        if (v != null && v.isFinite() && v in -0.5..10.0) {
            onVoltage(v)
        } else {
            onInvalidLine()
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        stopScan()
        gatt?.let {
            it.disconnect()
            it.close()
        }
        gatt = null
        synchronized(lineBuffer) {
            lineBuffer.setLength(0)
        }
    }
}
