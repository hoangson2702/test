package com.example.minimirror

import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/** Giao thức "sync:" của ADB, chỉ phần đẩy file (tương đương `adb push`). */
object AdbSync {
    private const val MAX_CHUNK = 64 * 1024

    fun push(adb: AbsAdbConnectionManager, data: ByteArray, remotePath: String, mode: Int = 420 /* 0644 */) {
        val stream = adb.openStream("sync:")
        try {
            val out = stream.openOutputStream()
            val inp = DataInputStream(stream.openInputStream())

            val spec = "$remotePath,$mode".toByteArray()
            out.write(header("SEND", spec.size))
            out.write(spec)

            var off = 0
            while (off < data.size) {
                val n = min(MAX_CHUNK, data.size - off)
                out.write(header("DATA", n))
                out.write(data, off, n)
                off += n
            }
            out.write(header("DONE", (System.currentTimeMillis() / 1000).toInt()))
            out.flush()

            val resp = ByteArray(8)
            inp.readFully(resp)
            val id = String(resp, 0, 4)
            val len = ByteBuffer.wrap(resp, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (id != "OKAY") {
                val msg = ByteArray(len.coerceIn(0, 4096))
                inp.readFully(msg)
                throw IOException("Đẩy file thất bại: ${String(msg)}")
            }
            out.write(header("QUIT", 0))
            out.flush()
        } finally {
            runCatching { stream.close() }
        }
    }

    private fun header(id: String, value: Int): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .put(id.toByteArray(Charsets.US_ASCII))
            .putInt(value)
            .array()
}
