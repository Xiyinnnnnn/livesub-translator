package dev.davidv.translator.livesub.pipeline

class RingBuffer(private val capacity: Int) {
    private val data = FloatArray(capacity)
    private var readPos = 0
    private var writePos = 0
    private var count = 0

    @Synchronized
    fun write(samples: FloatArray) {
        for (s in samples) {
            data[writePos] = s
            writePos = (writePos + 1) % capacity
            if (count == capacity) {
                readPos = (readPos + 1) % capacity
            } else {
                count++
            }
        }
    }

    @Synchronized
    fun read(maxSamples: Int): FloatArray {
        val n = minOf(maxSamples, count)
        if (n <= 0) return FloatArray(0)
        val out = FloatArray(n)
        for (i in 0 until n) {
            out[i] = data[readPos]
            readPos = (readPos + 1) % capacity
        }
        count -= n
        return out
    }

    @Synchronized
    fun clear() {
        readPos = 0
        writePos = 0
        count = 0
    }
}
