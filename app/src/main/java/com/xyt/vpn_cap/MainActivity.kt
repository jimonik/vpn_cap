package com.xyt.vpn_cap

import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.xyt.vpn_cap.databinding.ActivityMainBinding
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    private var isVpnRunning = false
    private lateinit var binding: ActivityMainBinding
    private val tag = "VPN_CAPTURE"
    

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpnService()
        } else {
            Toast.makeText(this, "需要VPN权限才能捕获流量", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        


        // 显示当前应用包名
        binding.tvPackageInfo?.text = "📦 当前应用: $packageName"
        
        updateUI()
        setupListeners()
    }

    private fun setupListeners() {
        binding.btnToggleVpn.setOnClickListener {
            if (isVpnRunning) {
                stopVpnService()
            } else {
                requestVpnPermission()
            }
        }

        binding.btnTestRequest?.setOnClickListener {
            if (!isVpnRunning) {
                Toast.makeText(this, "请先启动VPN捕获", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            sendTestRequest()
        }
    }

    private fun sendTestRequest() {
        Toast.makeText(this, "发送测试请求中...", Toast.LENGTH_SHORT).show()
        
        thread {
            try {
                // 使用HTTP明文（port 80）测试，国内可访问
                val url = URL("https://www.baidu.com/?test=vpn_capture&timestamp=${System.currentTimeMillis()}")
                val connection = url.openConnection() as HttpURLConnection
                
                connection.requestMethod = "GET"
                connection.setRequestProperty("User-Agent", "VPN-Capture-Test/1.0")
                connection.setRequestProperty("X-App-VPN-Capture", "true")  // 本应用标识
                connection.setRequestProperty("X-Test-Header", "Hello from VPN Capture")
                connection.connectTimeout = 10000
                connection.readTimeout = 10000
                
                val responseCode = connection.responseCode
                val responseMessage = connection.responseMessage
                
                val response = if (responseCode == 200) {
                    connection.inputStream.bufferedReader().use { it.readText() }
                } else {
                    "Error: $responseCode $responseMessage"
                }
                
                connection.disconnect()
                
                Log.d(tag, "测试请求响应: $responseCode - ${response.take(200)}")
                
                runOnUiThread {
                    Toast.makeText(
                        this, 
                        "测试请求完成！\n响应码: $responseCode\n请查看Logcat", 
                        Toast.LENGTH_LONG
                    ).show()
                }
                
            } catch (e: Exception) {
                Log.e(tag, "测试请求失败: ${e.javaClass.simpleName} - ${e.message}", e)
                e.printStackTrace()
                runOnUiThread {
                    Toast.makeText(this, "请求失败: ${e.javaClass.simpleName}\n${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun requestVpnPermission() {
        val intent = VpnService.prepare(this)
        if (intent != null) {
            vpnPermissionLauncher.launch(intent)
        } else {
            startVpnService()
        }
    }

    private fun startVpnService() {
        // 自动传入本应用的包名作为过滤目标
        val intent = Intent(this, VpnCaptureService::class.java).apply {
            action = VpnCaptureService.ACTION_CONNECT
            // 传入本应用包名，只捕获本应用的流量
            putExtra(VpnCaptureService.EXTRA_TARGET_PACKAGES, packageName)
        }
        startService(intent)
        isVpnRunning = true
        updateUI()
        
        Toast.makeText(
            this,
            "VPN流量捕获已启动\n📦 目标: $packageName\n🔍 请查看Logcat（标签：VPN_CAPTURE）",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun stopVpnService() {
        val intent = Intent(this, VpnCaptureService::class.java).apply {
            action = VpnCaptureService.ACTION_DISCONNECT
        }
        startService(intent)
        isVpnRunning = false
        updateUI()
        Toast.makeText(this, "VPN流量捕获已停止", Toast.LENGTH_SHORT).show()
    }

    private fun updateUI() {
        if (isVpnRunning) {
            binding.btnToggleVpn.text = "停止捕获"
            binding.tvStatus?.text = "状态: 正在捕获流量..."
            binding.tvStatus?.setTextColor(getColor(android.R.color.holo_green_dark))
        } else {
            binding.btnToggleVpn.text = "开始捕获"
            binding.tvStatus?.text = "状态: 未运行"
            binding.tvStatus?.setTextColor(getColor(android.R.color.holo_red_dark))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isVpnRunning) {
            stopVpnService()
        }
    }
}