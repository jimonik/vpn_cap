package com.xyt.vpn_cap

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import java.io.BufferedReader
import java.io.FileReader

/**
 * 包名过滤器 - 根据TCP/UDP连接查找对应的应用包名
 */
class PackageFilter(private val context: Context) {
    private val tag = "PACKAGE_FILTER"
    private val packageManager = context.packageManager
    
    // 缓存UID到包名的映射
    private val uidToPackageCache = mutableMapOf<Int, String>()
    
    // 目标包名列表（如果为空则捕获所有）
    var targetPackages = mutableSetOf<String>()
    
    /**
     * 根据本地端口查找对应的应用包名
     */
    fun getPackageNameByConnection(localAddress: String, localPort: Int): String? {
        try {
            // 先查找TCP连接
            val uid = findUidByPort(localPort, "/proc/net/tcp") 
                ?: findUidByPort(localPort, "/proc/net/tcp6")
            
            if (uid != null && uid > 0) {
                return getPackageNameByUid(uid)
            }
        } catch (e: Exception) {
            Log.e(tag, "查找包名失败: ${e.message}")
        }
        return null
    }
    
    /**
     * 从 /proc/net/tcp 或 /proc/net/tcp6 文件中查找端口对应的UID
     */
    private fun findUidByPort(port: Int, procFile: String): Int? {
        try {
            BufferedReader(FileReader(procFile)).use { reader ->
                reader.readLine() // 跳过标题行
                
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val parts = line!!.trim().split("\\s+".toRegex())
                    if (parts.size < 8) continue
                    
                    // 格式: sl local_address rem_address st tx_queue rx_queue tr tm->when retrnsmt uid ...
                    // 例: 0: 0100007F:1F90 00000000:0000 0A 00000000:00000000 00:00000000 00000000 10068
                    val localAddr = parts[1]
                    val localPortHex = localAddr.split(":").getOrNull(1) ?: continue
                    val localPortDec = localPortHex.toIntOrNull(16) ?: continue
                    
                    if (localPortDec == port) {
                        val uid = parts[7].toIntOrNull() ?: continue
                        return uid
                    }
                }
            }
        } catch (e: Exception) {
            // /proc/net/tcp 可能无权限访问，这是正常的
            // Log.w(tag, "读取 $procFile 失败: ${e.message}")
        }
        return null
    }
    
    /**
     * 根据UID获取包名
     */
    private fun getPackageNameByUid(uid: Int): String? {
        // 先查缓存
        uidToPackageCache[uid]?.let { return it }
        
        try {
            val packages = packageManager.getPackagesForUid(uid)
            if (!packages.isNullOrEmpty()) {
                val packageName = packages[0]
                uidToPackageCache[uid] = packageName
                return packageName
            }
        } catch (e: Exception) {
            Log.e(tag, "获取包名失败: ${e.message}")
        }
        return null
    }
    
    /**
     * 检查包名是否应该被捕获
     */
    fun shouldCapture(packageName: String?): Boolean {
        if (packageName == null) return false
        if (targetPackages.isEmpty()) return true  // 如果没有设置目标包名，则捕获所有
        return targetPackages.contains(packageName)
    }
    
    /**
     * 清除缓存
     */
    fun clearCache() {
        uidToPackageCache.clear()
    }
}
