package com.xyt.vpn_cap

import java.nio.ByteBuffer

/**
 * 数据包构造器 - 用于构造完整的IP/TCP/UDP响应包
 */
object PacketBuilder {
    
    /**
     * 构造TCP响应包（用于返回给VPN接口）
     */
    fun buildTcpResponsePacket(
        sourceIp: String,
        destIp: String,
        sourcePort: Int,
        destPort: Int,
        seqNumber: Long,
        ackNumber: Long,
        flags: Int,
        data: ByteArray
    ): ByteArray {
        val ipHeader = buildIpHeader(sourceIp, destIp, 6, 20 + 20 + data.size)
        val tcpHeader = buildTcpHeader(sourcePort, destPort, seqNumber, ackNumber, flags, data.size)
        val tcpChecksum = calculateTcpChecksum(sourceIp, destIp, tcpHeader, data)
        
        // 更新TCP校验和
        ByteBuffer.wrap(tcpHeader).putShort(16, tcpChecksum.toShort())
        
        // 组合完整包
        return ipHeader + tcpHeader + data
    }
    
    /**
     * 构造UDP响应包
     */
    fun buildUdpResponsePacket(
        sourceIp: String,
        destIp: String,
        sourcePort: Int,
        destPort: Int,
        data: ByteArray
    ): ByteArray {
        val ipHeader = buildIpHeader(sourceIp, destIp, 17, 20 + 8 + data.size)
        val udpHeader = buildUdpHeader(sourcePort, destPort, data.size)
        val udpChecksum = calculateUdpChecksum(sourceIp, destIp, udpHeader, data)
        
        // 更新UDP校验和
        ByteBuffer.wrap(udpHeader).putShort(6, udpChecksum.toShort())
        
        return ipHeader + udpHeader + data
    }
    
    /**
     * 构造IP头
     */
    private fun buildIpHeader(sourceIp: String, destIp: String, protocol: Int, totalLength: Int): ByteArray {
        val header = ByteArray(20)
        val buffer = ByteBuffer.wrap(header)
        
        // 版本(4) + 头长度(5) = 0x45
        buffer.put(0x45.toByte())
        // 服务类型
        buffer.put(0)
        // 总长度
        buffer.putShort(totalLength.toShort())
        // 标识
        buffer.putShort(0)
        // 标志 + 片偏移
        buffer.putShort(0x4000.toShort()) // Don't Fragment
        // TTL
        buffer.put(64)
        // 协议
        buffer.put(protocol.toByte())
        // 校验和（稍后计算）
        buffer.putShort(0)
        // 源IP
        buffer.put(ipToBytes(sourceIp))
        // 目标IP
        buffer.put(ipToBytes(destIp))
        
        // 计算IP头校验和
        val checksum = calculateChecksum(header, 0, 20)
        buffer.putShort(10, checksum.toShort())
        
        return header
    }
    
    /**
     * 构造TCP头
     */
    private fun buildTcpHeader(
        sourcePort: Int,
        destPort: Int,
        seqNumber: Long,
        ackNumber: Long,
        flags: Int,
        dataLength: Int
    ): ByteArray {
        val header = ByteArray(20)
        val buffer = ByteBuffer.wrap(header)
        
        buffer.putShort(sourcePort.toShort())
        buffer.putShort(destPort.toShort())
        buffer.putInt(seqNumber.toInt())
        buffer.putInt(ackNumber.toInt())
        // 数据偏移(5) + 保留(0) + 标志
        buffer.putShort(((5 shl 12) or flags).toShort())
        // 窗口大小
        buffer.putShort(65535.toShort())
        // 校验和（稍后计算）
        buffer.putShort(0)
        // 紧急指针
        buffer.putShort(0)
        
        return header
    }
    
    /**
     * 构造UDP头
     */
    private fun buildUdpHeader(sourcePort: Int, destPort: Int, dataLength: Int): ByteArray {
        val header = ByteArray(8)
        val buffer = ByteBuffer.wrap(header)
        
        buffer.putShort(sourcePort.toShort())
        buffer.putShort(destPort.toShort())
        buffer.putShort((8 + dataLength).toShort())
        // 校验和（稍后计算）
        buffer.putShort(0)
        
        return header
    }
    
    /**
     * 计算TCP校验和
     */
    private fun calculateTcpChecksum(sourceIp: String, destIp: String, tcpHeader: ByteArray, data: ByteArray): Int {
        val pseudoHeader = ByteArray(12)
        val buffer = ByteBuffer.wrap(pseudoHeader)
        
        buffer.put(ipToBytes(sourceIp))
        buffer.put(ipToBytes(destIp))
        buffer.put(0)
        buffer.put(6) // TCP协议
        buffer.putShort((tcpHeader.size + data.size).toShort())
        
        return calculateChecksum(pseudoHeader + tcpHeader + data, 0, pseudoHeader.size + tcpHeader.size + data.size)
    }
    
    /**
     * 计算UDP校验和
     */
    private fun calculateUdpChecksum(sourceIp: String, destIp: String, udpHeader: ByteArray, data: ByteArray): Int {
        val pseudoHeader = ByteArray(12)
        val buffer = ByteBuffer.wrap(pseudoHeader)
        
        buffer.put(ipToBytes(sourceIp))
        buffer.put(ipToBytes(destIp))
        buffer.put(0)
        buffer.put(17) // UDP协议
        buffer.putShort((udpHeader.size + data.size).toShort())
        
        return calculateChecksum(pseudoHeader + udpHeader + data, 0, pseudoHeader.size + udpHeader.size + data.size)
    }
    
    /**
     * 计算校验和
     */
    private fun calculateChecksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        
        while (i < offset + length - 1) {
            sum += ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            i += 2
        }
        
        // 处理奇数字节
        if (i < offset + length) {
            sum += (data[i].toInt() and 0xFF) shl 8
        }
        
        // 折叠进位
        while (sum shr 16 != 0L) {
            sum = (sum and 0xFFFF) + (sum shr 16)
        }
        
        return (sum.inv() and 0xFFFF).toInt()
    }
    
    /**
     * IP地址字符串转字节数组
     */
    private fun ipToBytes(ip: String): ByteArray {
        return ip.split(".").map { it.toInt().toByte() }.toByteArray()
    }
}
