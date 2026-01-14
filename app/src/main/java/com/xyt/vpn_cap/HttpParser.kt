package com.xyt.vpn_cap

import android.util.Log

data class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String
)

data class HttpResponse(
    val statusCode: Int,
    val statusMessage: String,
    val headers: Map<String, String>,
    val body: String
)

class HttpParser(private val packageFilter: PackageFilter?) {
    private val tag = "VPN_CAPTURE"
    
    // 存储TCP连接的HTTP数据缓冲
    private val connectionBuffers = mutableMapOf<String, StringBuilder>()
    private val responseBuffers = mutableMapOf<String, StringBuilder>()
    
    // 记录哪些连接对应的包名
    private val connectionPackages = mutableMapOf<String, String>()

    fun parseRequest(data: ByteArray, packetInfo: PacketInfo): HttpRequest? {
        if (data.isEmpty()) return null

        try {
            val content = String(data, Charsets.UTF_8)
            
            // 检查是否是HTTP请求
            if (!content.startsWith("GET") && 
                !content.startsWith("POST") && 
                !content.startsWith("PUT") && 
                !content.startsWith("DELETE") && 
                !content.startsWith("HEAD") && 
                !content.startsWith("OPTIONS") && 
                !content.startsWith("PATCH") &&
                !content.startsWith("CONNECT")) {
                return null
            }

            val lines = content.split("\r\n")
            if (lines.isEmpty()) return null

            // 解析请求行
            val requestLine = lines[0].split(" ")
            if (requestLine.size < 3) return null

            val method = requestLine[0]
            val path = requestLine[1]
            val version = requestLine[2]

            // 解析请求头
            val headers = mutableMapOf<String, String>()
            var bodyStartIndex = -1

            for (i in 1 until lines.size) {
                if (lines[i].isEmpty()) {
                    bodyStartIndex = i + 1
                    break
                }
                
                val colonIndex = lines[i].indexOf(':')
                if (colonIndex > 0) {
                    val key = lines[i].substring(0, colonIndex).trim()
                    val value = lines[i].substring(colonIndex + 1).trim()
                    headers[key] = value
                }
            }

            // 解析请求体
            val body = if (bodyStartIndex > 0 && bodyStartIndex < lines.size) {
                lines.subList(bodyStartIndex, lines.size).joinToString("\r\n")
            } else {
                ""
            }

            val host = headers["Host"] ?: ""
            val url = if (host.isNotEmpty()) {
                "http://$host$path"
            } else {
                path
            }

            val request = HttpRequest(method, url, headers, body)
            
            // 查找请求来源的应用包名
            val connectionKey = "${packetInfo.sourceAddress}:${packetInfo.sourcePort}"
            val packageName = packageFilter?.getPackageNameByConnection(
                packetInfo.sourceAddress,
                packetInfo.sourcePort
            )
            
            // 缓存连接对应的包名
            if (packageName != null) {
                connectionPackages[connectionKey] = packageName
            }
            
            // 判断是否应该捕获这个请求
            val shouldCapture = packageFilter?.shouldCapture(packageName) ?: true
            
            if (shouldCapture) {
                // 打印HTTP请求（包含包名）
                logHttpRequest(request, packetInfo, packageName)
            }
            
            return request

        } catch (e: Exception) {
            Log.e(tag, "解析HTTP请求失败", e)
            return null
        }
    }

    fun parseResponse(data: ByteArray, packetInfo: PacketInfo): HttpResponse? {
        if (data.isEmpty()) return null

        try {
            val content = String(data, Charsets.UTF_8)
            
            // 检查是否是HTTP响应
            if (!content.startsWith("HTTP/")) {
                return null
            }

            val lines = content.split("\r\n")
            if (lines.isEmpty()) return null

            // 解析状态行
            val statusLine = lines[0].split(" ", limit = 3)
            if (statusLine.size < 3) return null

            val version = statusLine[0]
            val statusCode = statusLine[1].toIntOrNull() ?: return null
            val statusMessage = statusLine[2]

            // 解析响应头
            val headers = mutableMapOf<String, String>()
            var bodyStartIndex = -1

            for (i in 1 until lines.size) {
                if (lines[i].isEmpty()) {
                    bodyStartIndex = i + 1
                    break
                }
                
                val colonIndex = lines[i].indexOf(':')
                if (colonIndex > 0) {
                    val key = lines[i].substring(0, colonIndex).trim()
                    val value = lines[i].substring(colonIndex + 1).trim()
                    headers[key] = value
                }
            }

            // 解析响应体
            val body = if (bodyStartIndex > 0 && bodyStartIndex < lines.size) {
                lines.subList(bodyStartIndex, lines.size).joinToString("\r\n")
            } else {
                ""
            }

            val response = HttpResponse(statusCode, statusMessage, headers, body)
            
            // 获取对应连接的包名
            val connectionKey = "${packetInfo.destAddress}:${packetInfo.destPort}"
            val packageName = connectionPackages[connectionKey]
            
            // 判断是否应该捕获这个响应
            val shouldCapture = packageFilter?.shouldCapture(packageName) ?: true
            
            if (shouldCapture) {
                // 打印HTTP响应（包含包名）
                logHttpResponse(response, packetInfo, packageName)
            }
            
            return response

        } catch (e: Exception) {
            Log.e(tag, "解析HTTP响应失败", e)
            return null
        }
    }

    fun isHttpPort(port: Int): Boolean {
        return port == 80 || port == 8080 || port == 8000 || port == 3000 || 
               port == 5000 || port == 8888 || port == 9000
    }

    fun isHttpsPort(port: Int): Boolean {
        return port == 443 || port == 8443
    }

    private fun logHttpRequest(request: HttpRequest, packetInfo: PacketInfo, packageName: String? = null) {
        val separator = "="
        Log.d(tag, "\n${"=".repeat(80)}")
        Log.d(tag, "📤 HTTP请求")
        Log.d(tag, "=".repeat(80))
        if (packageName != null) {
            Log.d(tag, "📦 应用包名: $packageName")
            Log.d(tag, "-".repeat(80))
        }
        Log.d(tag, "方法: ${request.method}")
        Log.d(tag, "URL: ${request.url}")
        Log.d(tag, "源地址: ${packetInfo.sourceAddress}:${packetInfo.sourcePort}")
        Log.d(tag, "目标地址: ${packetInfo.destAddress}:${packetInfo.destPort}")
        Log.d(tag, "-".repeat(80))
        Log.d(tag, "请求头:")
        request.headers.forEach { (key, value) ->
            Log.d(tag, "  $key: $value")
        }
        if (request.body.isNotEmpty()) {
            Log.d(tag, "-".repeat(80))
            Log.d(tag, "请求体:")
            Log.d(tag, request.body.take(500)) // 限制长度
            if (request.body.length > 500) {
                Log.d(tag, "... (省略 ${request.body.length - 500} 字符)")
            }
        }
        Log.d(tag, "=".repeat(80) + "\n")
    }

    private fun logHttpResponse(response: HttpResponse, packetInfo: PacketInfo, packageName: String? = null) {
        Log.d(tag, "\n${"=".repeat(80)}")
        Log.d(tag, "📥 HTTP响应")
        Log.d(tag, "=".repeat(80))
        if (packageName != null) {
            Log.d(tag, "📦 应用包名: $packageName")
            Log.d(tag, "-".repeat(80))
        }
        Log.d(tag, "状态码: ${response.statusCode} ${response.statusMessage}")
        Log.d(tag, "源地址: ${packetInfo.sourceAddress}:${packetInfo.sourcePort}")
        Log.d(tag, "目标地址: ${packetInfo.destAddress}:${packetInfo.destPort}")
        Log.d(tag, "-".repeat(80))
        Log.d(tag, "响应头:")
        response.headers.forEach { (key, value) ->
            Log.d(tag, "  $key: $value")
        }
        if (response.body.isNotEmpty()) {
            Log.d(tag, "-".repeat(80))
            Log.d(tag, "响应体:")
            val bodyPreview = response.body.take(500)
            Log.d(tag, bodyPreview)
            if (response.body.length > 500) {
                Log.d(tag, "... (省略 ${response.body.length - 500} 字符)")
            }
        }
        Log.d(tag, "=".repeat(80) + "\n")
    }

    fun detectHttpsHandshake(data: ByteArray): Boolean {
        if (data.size < 5) return false
        
        // TLS握手记录类型：0x16
        // TLS版本：0x03 0x00-0x03 (SSL 3.0, TLS 1.0-1.2)
        return data[0] == 0x16.toByte() && 
               data[1] == 0x03.toByte() && 
               (data[2] >= 0x00.toByte() && data[2] <= 0x03.toByte())
    }

    fun logHttpsConnection(packetInfo: PacketInfo) {
        Log.d(tag, "\n${"=".repeat(80)}")
        Log.d(tag, "🔒 HTTPS连接")
        Log.d(tag, "=".repeat(80))
        Log.d(tag, "协议: TLS/SSL")
        Log.d(tag, "源地址: ${packetInfo.sourceAddress}:${packetInfo.sourcePort}")
        Log.d(tag, "目标地址: ${packetInfo.destAddress}:${packetInfo.destPort}")
        Log.d(tag, "说明: HTTPS流量已加密，无法查看明文内容")
        Log.d(tag, "=".repeat(80) + "\n")
    }
}
