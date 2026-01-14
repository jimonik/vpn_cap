package com.xyt.vpn_cap

import android.net.VpnService
import android.util.Log
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

data class TcpConnection(
    val channel: SocketChannel,
    val key: String,
    val localPort: Int,
    val sourceIp: String,
    val sourcePort: Int,
    val destIp: String,
    val destPort: Int,
    var seqNumber: Long = 0,
    var ackNumber: Long = 0,
    var isHttpsLogged: Boolean = false
)

class PacketForwarder(
    private val vpnService: VpnService,
    private val httpParser: HttpParser,
    private val vpnOutput: java.io.FileOutputStream
) {
    private val tag = "VPN_CAPTURE"
    private val tcpConnections = ConcurrentHashMap<String, TcpConnection>()
    private val udpChannels = ConcurrentHashMap<String, DatagramChannel>()
    private val udpConnectionInfo = ConcurrentHashMap<String, Pair<String, String>>() // key -> (sourceIp, destIp)
    private val selector: Selector = Selector.open()

    init {
        // 启动响应处理线程
        startResponseHandler()
    }

    fun forward(packet: ByteArray, packetInfo: PacketInfo?) {
        if (packetInfo == null) {
            return
        }

        when {
            packetInfo.isTcp -> forwardTcp(packet, packetInfo)
            packetInfo.isUdp -> forwardUdp(packet, packetInfo)
        }
    }

    private fun forwardTcp(packet: ByteArray, packetInfo: PacketInfo) {
        try {
            val connectionKey = "${packetInfo.sourceAddress}:${packetInfo.sourcePort}-${packetInfo.destAddress}:${packetInfo.destPort}"
            
            // 检查TCP标志
            val isSyn = (packetInfo.tcpFlags and 0x02) != 0
            val isAck = (packetInfo.tcpFlags and 0x10) != 0
            val isFin = (packetInfo.tcpFlags and 0x01) != 0
            val isRst = (packetInfo.tcpFlags and 0x04) != 0

            var connection = tcpConnections[connectionKey]

            // 处理新连接 (SYN)
            if (isSyn && !isAck && connection == null) {
                Log.d(tag, "【TCP】收到SYN: $connectionKey, seq=${packetInfo.seqNumber}")
                
                val channel = SocketChannel.open()
                channel.configureBlocking(false)
                
                // 通过VPN保护socket（让这个socket不走VPN）
                vpnService.protect(channel.socket())
                
                val destAddress = InetSocketAddress(packetInfo.destAddress, packetInfo.destPort)
                channel.connect(destAddress)
                
                connection = TcpConnection(
                    channel = channel,
                    key = connectionKey,
                    localPort = packetInfo.sourcePort,
                    sourceIp = packetInfo.sourceAddress,
                    sourcePort = packetInfo.sourcePort,
                    destIp = packetInfo.destAddress,
                    destPort = packetInfo.destPort,
                    seqNumber = packetInfo.seqNumber,
                    ackNumber = packetInfo.ackNumber
                )
                tcpConnections[connectionKey] = connection
                
                // 注册到selector
                channel.register(selector, SelectionKey.OP_CONNECT or SelectionKey.OP_READ, connection)
                
                Log.d(tag, "【TCP】已发起连接: ${packetInfo.destAddress}:${packetInfo.destPort}")
            }

            // 处理连接关闭
            if ((isFin || isRst) && connection != null) {
                closeTcpConnection(connectionKey)
                // Log.d(tag, "关闭TCP连接: $connectionKey") // 静默TCP关闭
                return
            }

            // 转发数据
            if (connection != null && packetInfo.data.isNotEmpty()) {
                val channel = connection.channel
                
                if (!channel.isConnected && channel.isConnectionPending) {
                    channel.finishConnect()
                }
                
                if (channel.isConnected) {
                    // 检查是否是HTTP流量
                    val isHttpPort = httpParser.isHttpPort(packetInfo.destPort)
                    val isHttpsPort = httpParser.isHttpsPort(packetInfo.destPort)
                    
                    if (isHttpPort) {
                        // 尝试解析HTTP请求
                        httpParser.parseRequest(packetInfo.data, packetInfo)
                    } else if (isHttpsPort && !connection.isHttpsLogged) {
                        // 检测HTTPS握手
                        if (httpParser.detectHttpsHandshake(packetInfo.data)) {
                            httpParser.logHttpsConnection(packetInfo)
                            connection.isHttpsLogged = true
                        }
                    }
                    
                    // 转发数据到目标服务器
                    val buffer = ByteBuffer.wrap(packetInfo.data)
                    while (buffer.hasRemaining()) {
                        channel.write(buffer)
                    }
                }
            }

        } catch (e: Exception) {
            Log.e(tag, "TCP转发失败: ${e.message}")
        }
    }

    private fun forwardUdp(packet: ByteArray, packetInfo: PacketInfo) {
        try {
            val connectionKey = "${packetInfo.sourceAddress}:${packetInfo.sourcePort}-${packetInfo.destAddress}:${packetInfo.destPort}"
            
            var channel = udpChannels[connectionKey]
            
            if (channel == null) {
                channel = DatagramChannel.open()
                channel.configureBlocking(false)
                vpnService.protect(channel.socket())
                channel.connect(InetSocketAddress(packetInfo.destAddress, packetInfo.destPort))
                udpChannels[connectionKey] = channel
                udpConnectionInfo[connectionKey] = Pair(packetInfo.sourceAddress, packetInfo.destAddress)
                
                channel.register(selector, SelectionKey.OP_READ, connectionKey)
                
                // Log.d(tag, "建立UDP连接: $connectionKey") // 静默UDP日志
            }

            // 转发UDP数据
            if (packetInfo.data.isNotEmpty()) {
                val buffer = ByteBuffer.wrap(packetInfo.data)
                channel.write(buffer)
            }

        } catch (e: Exception) {
            Log.e(tag, "UDP转发失败: ${e.message}")
        }
    }

    private fun startResponseHandler() {
        thread(name = "Response-Handler") {
            val buffer = ByteBuffer.allocate(32767)
            
            while (true) {
                try {
                    val readyCount = selector.select(100)
                    
                    if (readyCount > 0) {
                        val keys = selector.selectedKeys()
                        val iterator = keys.iterator()
                        
                        while (iterator.hasNext()) {
                            val key = iterator.next()
                            iterator.remove()
                            
                            try {
                                if (key.isValid && key.isConnectable) {
                                    handleConnect(key)
                                }
                                
                                if (key.isValid && key.isReadable) {
                                    handleRead(key, buffer)
                                }
                            } catch (e: Exception) {
                                Log.e(tag, "处理响应失败", e)
                                key.cancel()
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e(tag, "响应处理线程错误", e)
                }
            }
        }
    }

    private fun handleConnect(key: SelectionKey) {
        val connection = key.attachment() as? TcpConnection ?: return
        val channel = key.channel() as SocketChannel
        
        Log.d(tag, "handleConnect被调用: ${connection.key}")
        
        try {
            if (channel.finishConnect()) {
                key.interestOps(SelectionKey.OP_READ)
                Log.d(tag, "TCP连接成功建立: ${connection.key}")
                
                // 发送 SYN-ACK 响应给应用
                try {
                    Log.d(tag, "准备发送SYN-ACK: ${connection.destIp}:${connection.destPort} -> ${connection.sourceIp}:${connection.sourcePort}")
                    
                    val synAckPacket = PacketBuilder.buildTcpResponsePacket(
                        sourceIp = connection.destIp,
                        destIp = connection.sourceIp,
                        sourcePort = connection.destPort,
                        destPort = connection.sourcePort,
                        seqNumber = 0, // 服务器的初始序列号
                        ackNumber = connection.seqNumber + 1,
                        flags = 0x12, // SYN + ACK
                        data = ByteArray(0)
                    )
                    
                    Log.d(tag, "SYN-ACK包大小: ${synAckPacket.size} 字节")
                    
                    synchronized(vpnOutput) {
                        vpnOutput.write(synAckPacket)
                        vpnOutput.flush()
                    }
                    
                    Log.d(tag, "SYN-ACK已发送")
                } catch (e: Exception) {
                    Log.e(tag, "发送SYN-ACK失败", e)
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "完成连接失败", e)
            key.cancel()
            channel.close()
        }
    }

    private fun handleRead(key: SelectionKey, buffer: ByteBuffer) {
        when (val attachment = key.attachment()) {
            is TcpConnection -> handleTcpRead(key, attachment, buffer)
            is String -> handleUdpRead(key, attachment, buffer)
        }
    }

    private fun handleTcpRead(key: SelectionKey, connection: TcpConnection, buffer: ByteBuffer) {
        val channel = key.channel() as SocketChannel
        
        try {
            buffer.clear()
            val bytesRead = channel.read(buffer)
            
            if (bytesRead > 0) {
                buffer.flip()
                val responseData = ByteArray(bytesRead)
                buffer.get(responseData)
                
                // 解析HTTP响应
                val packetInfo = PacketInfo(
                    protocol = 6,
                    sourceAddress = connection.destIp,
                    destAddress = connection.sourceIp,
                    sourcePort = connection.destPort,
                    destPort = connection.sourcePort,
                    data = responseData,
                    isTcp = true,
                    isUdp = false
                )
                
                // 检查是否是HTTP响应
                if (httpParser.isHttpPort(connection.destPort)) {
                    httpParser.parseResponse(responseData, packetInfo)
                }
                
                // 构造TCP响应包并写回VPN
                try {
                    // 更新序列号和确认号
                    connection.ackNumber += responseData.size
                    
                    val responsePacket = PacketBuilder.buildTcpResponsePacket(
                        sourceIp = connection.destIp,
                        destIp = connection.sourceIp,
                        sourcePort = connection.destPort,
                        destPort = connection.sourcePort,
                        seqNumber = connection.ackNumber,
                        ackNumber = connection.seqNumber + 1,
                        flags = 0x18, // PSH + ACK
                        data = responseData
                    )
                    
                    synchronized(vpnOutput) {
                        vpnOutput.write(responsePacket)
                        vpnOutput.flush()
                    }
                } catch (e: Exception) {
                    Log.e(tag, "写入TCP响应失败", e)
                }
                
            } else if (bytesRead < 0) {
                // 连接关闭
                closeTcpConnection(connection.key)
                key.cancel()
            }
        } catch (e: Exception) {
            Log.e(tag, "读取TCP响应失败", e)
            closeTcpConnection(connection.key)
            key.cancel()
        }
    }

    private fun handleUdpRead(key: SelectionKey, connectionKey: String, buffer: ByteBuffer) {
        val channel = key.channel() as DatagramChannel
        
        try {
            buffer.clear()
            val address = channel.receive(buffer)
            
            if (address != null) {
                buffer.flip()
                val responseData = ByteArray(buffer.remaining())
                buffer.get(responseData)
                
                // Log.d(tag, "收到UDP响应: ${responseData.size} 字节") // 静默UDP日志
                
                // 构造UDP响应包并写回VPN
                val connectionInfo = udpConnectionInfo[connectionKey]
                if (connectionInfo != null) {
                    try {
                        val parts = connectionKey.split("-")
                        val sourceParts = parts[0].split(":")
                        val destParts = parts[1].split(":")
                        
                        val responsePacket = PacketBuilder.buildUdpResponsePacket(
                            sourceIp = destParts[0],
                            destIp = sourceParts[0],
                            sourcePort = destParts[1].toInt(),
                            destPort = sourceParts[1].toInt(),
                            data = responseData
                        )
                        
                        synchronized(vpnOutput) {
                            vpnOutput.write(responsePacket)
                            vpnOutput.flush()
                        }
                    } catch (e: Exception) {
                        Log.e(tag, "写入UDP响应失败", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(tag, "读取UDP响应失败", e)
        }
    }

    private fun closeTcpConnection(connectionKey: String) {
        tcpConnections.remove(connectionKey)?.let { connection ->
            try {
                connection.channel.close()
            } catch (e: Exception) {
                Log.e(tag, "关闭连接失败", e)
            }
        }
    }

    fun close() {
        tcpConnections.values.forEach { connection ->
            try {
                connection.channel.close()
            } catch (e: Exception) {
                Log.e(tag, "关闭TCP连接失败", e)
            }
        }
        tcpConnections.clear()
        
        udpChannels.values.forEach { channel ->
            try {
                channel.close()
            } catch (e: Exception) {
                Log.e(tag, "关闭UDP通道失败", e)
            }
        }
        udpChannels.clear()
        
        selector.close()
    }
}
