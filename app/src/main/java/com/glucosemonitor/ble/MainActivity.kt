package com.glucosemonitor.ble

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var btnConnect: MaterialButton
    private lateinit var btnDemo: MaterialButton
    private lateinit var btnExport: MaterialButton
    private lateinit var tvVoltage: TextView
    private lateinit var tvCount: TextView
    private lateinit var tvElapsed: TextView
    private lateinit var tvChartInfo: TextView
    private lateinit var tvStatus: TextView
    private lateinit var voltageChart: VoltageChartView

    private lateinit var bleManager: BleVoltageManager
    private val samples = mutableListOf<Sample>()
    private var invalidLines = 0
    private var sessionStartMs = 0L
    private var isConnected = false
    private var isDemoRunning = false

    private val handler = Handler(Looper.getMainLooper())
    private var demoPhase = 0.0

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            startBleConnection()
        } else {
            tvStatus.text = "需要蓝牙/定位权限才能扫描并连接 HC-05。"
        }
    }

    private val createCsvLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        if (uri != null) {
            writeCsvToUri(uri)
        }
    }

    private val uiTickRunnable = object : Runnable {
        override fun run() {
            if (isDemoRunning) {
                demoPhase += 0.15
                val v = 1.65 + 0.85 * sin(demoPhase) + 0.12 * sin(demoPhase * 2.7)
                recordSample(v, "演示")
            }
            updateElapsed()
            handler.postDelayed(this, 100L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnConnect = findViewById(R.id.btnConnect)
        btnDemo = findViewById(R.id.btnDemo)
        btnExport = findViewById(R.id.btnExport)
        tvVoltage = findViewById(R.id.tvVoltage)
        tvCount = findViewById(R.id.tvCount)
        tvElapsed = findViewById(R.id.tvElapsed)
        tvChartInfo = findViewById(R.id.tvChartInfo)
        tvStatus = findViewById(R.id.tvStatus)
        voltageChart = findViewById(R.id.voltageChart)

        bleManager = BleVoltageManager(
            context = this,
            onStatus = { msg -> runOnUiThread { tvStatus.text = msg } },
            onVoltage = { v ->
                runOnUiThread {
                    if (!isConnected) {
                        isConnected = true
                        btnConnect.text = "断开 HC-05"
                    }
                    recordSample(v, "HC-05 (BLE)")
                }
            },
            onInvalidLine = {
                runOnUiThread {
                    invalidLines++
                    tvChartInfo.text = "图表显示最近 30 秒。已跳过 $invalidLines 条格式异常的数据。"
                }
            },
            onDisconnected = { reason ->
                runOnUiThread {
                    isConnected = false
                    btnConnect.text = "连接 HC-05"
                    tvStatus.text = reason
                }
            }
        )

        btnConnect.setOnClickListener {
            if (isConnected) {
                bleManager.disconnect()
                isConnected = false
                btnConnect.text = "连接 HC-05"
                tvStatus.text = "已断开 HC-05 (BLE)"
            } else {
                stopDemoIfRunning()
                ensurePermissionsAndConnect()
            }
        }

        btnDemo.setOnClickListener {
            if (isDemoRunning) {
                stopDemoIfRunning()
                tvStatus.text = "演示已停止。"
            } else {
                if (isConnected) {
                    bleManager.disconnect()
                    isConnected = false
                    btnConnect.text = "连接 HC-05"
                }
                resetSession()
                isDemoRunning = true
                btnDemo.text = "停止演示"
                tvStatus.text = "正在运行演示波形，可查看实时曲线和试导出 CSV。"
            }
        }

        btnExport.setOnClickListener {
            if (samples.isEmpty()) {
                Toast.makeText(this, "暂无可导出的样本数据", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            createCsvLauncher.launch("电压采集_$stamp.csv")
        }

        handler.post(uiTickRunnable)
    }

    private fun ensurePermissionsAndConnect() {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

        val missing = required.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isEmpty()) {
            startBleConnection()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun startBleConnection() {
        resetSession()
        isConnected = true
        btnConnect.text = "断开 HC-05"
        bleManager.startScanAndConnect()
    }

    private fun stopDemoIfRunning() {
        if (isDemoRunning) {
            isDemoRunning = false
            btnDemo.text = "演示"
        }
    }

    private fun resetSession() {
        samples.clear()
        invalidLines = 0
        sessionStartMs = System.currentTimeMillis()
        tvVoltage.text = "0.0000 V"
        tvCount.text = "0"
        tvElapsed.text = "00:00"
        tvChartInfo.text = "实时电压曲线（显示最近 30 秒，CSV 保存本次全部样本）"
        voltageChart.setData(emptyList())
    }

    private fun recordSample(voltage: Double, source: String) {
        val now = System.currentTimeMillis()
        if (sessionStartMs == 0L) sessionStartMs = now
        samples.add(Sample(now, voltage, source))
        tvVoltage.text = String.format(Locale.US, "%.4f V", voltage)
        tvCount.text = samples.size.toString()
        voltageChart.setData(samples.toList())
    }

    private fun updateElapsed() {
        if (sessionStartMs == 0L || (!isConnected && !isDemoRunning)) return
        val sec = ((System.currentTimeMillis() - sessionStartMs) / 1000L).coerceAtLeast(0L)
        val mm = sec / 60
        val ss = sec % 60
        tvElapsed.text = String.format(Locale.US, "%02d:%02d", mm, ss)
    }

    private fun writeCsvToUri(uri: Uri) {
        try {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS XXX", Locale.getDefault())
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                val sb = StringBuilder()
                sb.append("时间,电压(V),来源\n")
                for (s in samples) {
                    val ts = fmt.format(Date(s.timestampMs))
                    val v = String.format(Locale.US, "%.4f", s.voltage)
                    sb.append("$ts,$v,${s.source}\n")
                }
                out.write(sb.toString().toByteArray(Charsets.UTF_8))
            }
            tvStatus.text = "已导出 ${samples.size} 条记录。"
            Toast.makeText(this, "导出成功：${samples.size} 条记录", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            tvStatus.text = "导出失败：${e.message}"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(uiTickRunnable)
        bleManager.disconnect()
    }
}
