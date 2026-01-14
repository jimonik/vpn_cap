package com.xyt.vpn_cap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SocketChannel
import kotlin.concurrent.thread

class VpnCaptureService : VpnService() {
    private var vpnInterface: ParcelFileDescriptor? = null
    private var isRunning = false
    private val tag = "VPN_CAPTURE"
    private var packageFilter: PackageFilter? = null
    
    companion object {
        const val ACTION_CONNECT = "com.xyt.vpn_cap.START"
        const val ACTION_DISCONNECT = "com.xyt.vpn_cap.STOP"
        
        // Intent extra keys
        const val EXTRA_TARGET_PACKAGES = "target_packages"  // 目标包名列表（逗号分隔）
        
        // 目标包名配置（空表示捕获所有）
        var targetPackages = mutableSetOf<String>()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return when (intent?.action) {
            ACTION_CONNECT -> {
                // 从Intent获取目标包名（宿主应用传入）
                val packagesString = intent.getStringExtra(EXTRA_TARGET_PACKAGES)
                targetPackages.clear()
                
                if (packagesString != null && packagesString.isNotEmpty()) {
                    packagesString.split(",").forEach { pkg ->
                        val trimmed = pkg.trim()
                        if (trimmed.isNotEmpty()) {
                            targetPackages.add(trimmed)
                        }
                    }
                    Log.d(tag, "🎯 目标包名: $targetPackages")
                } else {
                    Log.d(tag, "⚠️ 未指定目标包名，将捕获所有应用流量")
                }
                
                startVpn()
                START_STICKY
            }
            ACTION_DISCONNECT -> {
                stopVpn()
                stopSelf()
                START_NOT_STICKY
            }
            else -> START_NOT_STICKY
        }
    }

    private fun startVpn() {
        if (isRunning) {
            Log.d(tag, "VPN已经在运行中")
            return
        }

        try {
            // 创建前台服务通知
            startForegroundService()

            // 建立VPN连接
            val builder = Builder()
                .addAddress("10.0.0.2", 24)
                .addRoute("0.0.0.0", 0)
                // 不设置DNS服务器，让DNS查询走系统原生通道，不经过VPN
                // .addDnsServer("8.8.8.8")
                // .addDnsServer("8.8.4.4")
                .setSession("VPN流量捕获")
                .setBlocking(false)

            vpnInterface = builder.establish()
            
            if (vpnInterface == null) {
                Log.e(tag, "无法建立VPN连接")
                return
            }

            isRunning = true
            Log.d(tag, "VPN服务已启动")

            // 初始化包名过滤器
            packageFilter = PackageFilter(this).apply {
                targetPackages = VpnCaptureService.targetPackages
            }

            // 启动数据包处理线程
            startPacketProcessing()

        } catch (e: Exception) {
            Log.e(tag, "启动VPN失败", e)
            stopVpn()
        }
    }

    private fun startForegroundService() {
        val channelId = "vpn_capture_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "VPN流量捕获",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }

        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, notificationIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setContentTitle("VPN流量捕获")
            .setContentText("正在捕获网络流量...")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(1, notification)
        }
    }

    private fun startPacketProcessing() {
        val vpnInput = FileInputStream(vpnInterface!!.fileDescriptor)
        val vpnOutput = FileOutputStream(vpnInterface!!.fileDescriptor)
        
        val packetParser = PacketParser()
        val httpParser = HttpParser(packageFilter)
        val forwarder = PacketForwarder(this, httpParser, vpnOutput)

        // 读取VPN数据包线程
        thread(name = "VPN-Read") {
            val buffer = ByteBuffer.allocate(32767)
            
            try {
                while (isRunning) {
                    buffer.clear()
                    val length = vpnInput.channel.read(buffer)
                    
                    if (length > 0) {
                        buffer.flip()
                        val packet = ByteArray(length)
                        buffer.get(packet)
                        
                        // 解析数据包
                        val packetInfo = packetParser.parsePacket(packet)
                        
                        // 转发数据包
                        forwarder.forward(packet, packetInfo)
                    } else {
                        Thread.sleep(10)
                    }
                }
            } catch (e: Exception) {
                if (isRunning) {
                    Log.e(tag, "数据包读取错误", e)
                }
            }
        }
    }

    private fun stopVpn() {
        isRunning = false
        
        try {
            vpnInterface?.close()
            vpnInterface = null
            Log.d(tag, "VPN服务已停止")
        } catch (e: Exception) {
            Log.e(tag, "停止VPN失败", e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopVpn()
    }

    override fun onRevoke() {
        super.onRevoke()
        stopVpn()
    }
}
