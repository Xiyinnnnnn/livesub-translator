package dev.davidv.translator.livesub.capture

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 帧协议：[4 bytes payload length, uint32 LE][N bytes PCM Int16 LE]
 * 输出 [-1, 1] Float32，严格按偶数字节对齐。
 */
class PcmFrameDecoder(input: InputStream) {
    private val dis = DataInputStream(input)
    private val header = ByteArray(4)
    private var payloadBuf = ByteArray(1280)

    fun readNextFrame(): FloatArray? {
        try {
            dis.readFully(header)
        } catch (_: EOFException) {
            return null
        }

        val len = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).int
        if (len <= 0 || len > 65536 || (len and 1) != 0) return null
        if (payloadBuf.size < len) payloadBuf = ByteArray(len)

        try {
            dis.readFully(payloadBuf, 0, len)
        } catch (_: EOFException) {
            return null
        }

        val count = len / 2
        val out = FloatArray(count)
        val bb = ByteBuffer.wrap(payloadBuf, 0, len).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            out[i] = bb.short / 32768.0f
        }
        return out
    }
}
