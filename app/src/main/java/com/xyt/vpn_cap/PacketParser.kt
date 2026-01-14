package com.xyt.vpn_cap

import android.util.Log
import java.net.InetAddress
import java.nio.ByteBuffer

data class PacketInfo(
    val protocol: Int,
    val sourceAddress: String,
    val destAddress: String,
    val sourcePort: Int,
    val destPort: Int,
    val data: ByteArray,
    val isTcp: Boolean,
    val isUdp: Boolean,
    val tcpFlags: Int = 0,
    val seqNumber: Long = 0,
    val ackNumber: Long = 0
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as PacketInfo
        if (protocol != other.protocol) return false
        if (sourceAddress != other.sourceAddress) return false
        if (destAddress != other.destAddress) return false
        if (sourcePort != other.sourcePort) return false
        if (destPort != other.destPort) return false
        if (!data.contentEquals(other.data)) return false
        return true
    }

    override fun hashCode(): Int {
        var result = protocol
        result = 31 * result + sourceAddress.hashCode()
        result = 31 * result + destAddress.hashCode()
        result = 31 * result + sourcePort
        result = 31 * result + destPort
        result = 31 * result + data.contentHashCode()
        return result
    }
}

class PacketParser {
    private val tag = "VPN_CAPTURE"

    fun parsePacket(packet: ByteArray): PacketInfo? {
        if (packet.size < 20) {
            return null
        }

        try {
            val buffer = ByteBuffer.wrap(packet)
            
            // 解析IP头
            val versionAndHeaderLength = buffer.get().toInt() and 0xFF
            val version = versionAndHeaderLength shr 4
            val headerLength = (versionAndHeaderLength and 0x0F) * 4

            if (version != 4 || packet.size < headerLength) {
                return null
            }

            buffer.get() // TOS
            val totalLength = buffer.short.toInt() and 0xFFFF
            buffer.short // ID
            buffer.short // Flags and Fragment Offset
            buffer.get() // TTL
            val protocol = buffer.get().toInt() and 0xFF
            buffer.short // Checksum

            val sourceAddress = InetAddress.getByAddress(ByteArray(4).apply { buffer.get(this) }).hostAddress ?: ""
            val destAddress = InetAddress.getByAddress(ByteArray(4).apply { buffer.get(this) }).hostAddress ?: ""

            // 跳过IP选项
            if (headerLength > 20) {
                buffer.position(headerLength)
            }

            when (protocol) {
                6 -> return parseTcp(buffer, sourceAddress, destAddress, protocol)
                17 -> return parseUdp(buffer, sourceAddress, destAddress, protocol)
            }

        } catch (e: Exception) {
            Log.e(tag, "解析数据包失败", e)
        }

        return null
    }

    private fun parseTcp(buffer: ByteBuffer, sourceAddress: String, destAddress: String, protocol: Int): PacketInfo? {
        if (buffer.remaining() < 20) {
            return null
        }

        try {
            val sourcePort = buffer.short.toInt() and 0xFFFF
            val destPort = buffer.short.toInt() and 0xFFFF
            val seqNumber = buffer.int.toLong() and 0xFFFFFFFFL
            val ackNumber = buffer.int.toLong() and 0xFFFFFFFFL
            val dataOffsetAndFlags = buffer.short.toInt() and 0xFFFF
            val dataOffset = ((dataOffsetAndFlags shr 12) and 0x0F) * 4
            val flags = dataOffsetAndFlags and 0x3F

            // 跳过窗口大小、校验和、紧急指针
            buffer.short // Window
            buffer.short // Checksum
            buffer.short // Urgent Pointer

            // 跳过TCP选项
            if (dataOffset > 20) {
                val optionsLength = dataOffset - 20
                if (buffer.remaining() >= optionsLength) {
                    buffer.position(buffer.position() + optionsLength)
                }
            }

            val data = ByteArray(buffer.remaining())
            buffer.get(data)

            return PacketInfo(
                protocol = protocol,
                sourceAddress = sourceAddress,
                destAddress = destAddress,
                sourcePort = sourcePort,
                destPort = destPort,
                data = data,
                isTcp = true,
                isUdp = false,
                tcpFlags = flags,
                seqNumber = seqNumber,
                ackNumber = ackNumber
            )
        } catch (e: Exception) {
            Log.e(tag, "解析TCP包失败", e)
            return null
        }
    }

    private fun parseUdp(buffer: ByteBuffer, sourceAddress: String, destAddress: String, protocol: Int): PacketInfo? {
        if (buffer.remaining() < 8) {
            return null
        }

        try {
            val sourcePort = buffer.short.toInt() and 0xFFFF
            val destPort = buffer.short.toInt() and 0xFFFF
            val length = buffer.short.toInt() and 0xFFFF
            buffer.short // Checksum

            val data = ByteArray(buffer.remaining())
            buffer.get(data)

            return PacketInfo(
                protocol = protocol,
                sourceAddress = sourceAddress,
                destAddress = destAddress,
                sourcePort = sourcePort,
                destPort = destPort,
                data = data,
                isTcp = false,
                isUdp = true
            )
        } catch (e: Exception) {
            Log.e(tag, "解析UDP包失败", e)
            return null
        }
    }
}
