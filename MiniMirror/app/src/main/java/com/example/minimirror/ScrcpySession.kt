package com.example.minimirror

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.ArrayDeque
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Một phiên điều khiển: đẩy scrcpy-server sang máy đích, nhận video H.264/H.265,
 * giải mã thẳng lên Surface và gửi thao tác chạm ngược lại.
 *
 * Giao thức theo scrcpy-server 4.0 (tunnel_forward, không audio).
 */
class ScrcpySession(
    private val ctx: Context,
    private val cfg: Config,
    private val listener: Listener,
) {
    data class Config(
        val serverVersion: String = "4.0",
        val maxSize: Int = 1280,
        val bitRate: Int = 8_000_000,
        val maxFps: Int = 60,
        val codec: String = "h264", // "h264" hoặc "h265"
    )

    interface Listener {
        fun onVideoSize(width: Int, height: Int)
        fun onError(message: String)
    }

    @Volatile private var running = false
    @Volatile
    var videoWidth = 0
        private set

    @Volatile
    var videoHeight = 0
        private set

    private var serverStream: AdbStream? = null
    private var videoStream: AdbStream? = null
    private var controlStream: AdbStream? = null
    // Gom các lệnh chạm lại, gửi một lần: libadb phải chờ máy đích xác nhận sau mỗi lần ghi,
    // nên ghi từng sự kiện riêng lẻ sẽ khiến cảm ứng trễ dần.
    private val ctlLock = Object()
    private val ctlPending = ByteArrayOutputStream()

    private var decoder: Decoder? = null
    private lateinit var surface: Surface
    private val serverLog = ArrayDeque<String>()

    fun start(surface: Surface) {
        this.surface = surface
        running = true
        thread(name = "scrcpy-video") {
            try {
                run()
            } catch (e: Exception) {
                if (running) {
                    Log.e(TAG, "session error", e)
                    listener.onError(buildError(e))
                }
            } finally {
                releaseCodec()
            }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        synchronized(ctlLock) { ctlLock.notifyAll() }
        thread(name = "scrcpy-stop") {
            listOf(controlStream, videoStream, serverStream).forEach { s ->
                runCatching { s?.close() }
            }
        }
    }

    // ---------------------------------------------------------------- kết nối

    private fun run() {
        val adb = AdbManager.get(ctx)

        val jar = try {
            ctx.assets.open(SERVER_ASSET).use { it.readBytes() }
        } catch (e: IOException) {
            throw IOException("Thiếu file assets/$SERVER_ASSET trong app")
        }
        AdbSync.push(adb, jar, REMOTE_PATH)

        val scid = String.format("%08x", Random.nextInt(0, Int.MAX_VALUE))
        val cmd = buildString {
            append("CLASSPATH=$REMOTE_PATH app_process / com.genymobile.scrcpy.Server ")
            append(cfg.serverVersion)
            append(" scid=$scid log_level=info tunnel_forward=true")
            append(" audio=false control=true")
            append(" video_codec=${cfg.codec}")
            append(" max_size=${cfg.maxSize} video_bit_rate=${cfg.bitRate} max_fps=${cfg.maxFps}")
            append(" stay_awake=true send_device_meta=false send_dummy_byte=true")
        }
        val server = adb.openStream("shell:$cmd")
        serverStream = server
        thread(name = "scrcpy-server-log", isDaemon = true) { pumpServerLog(server) }

        val socket = "localabstract:scrcpy_$scid"

        // Socket 1: video. Server cần chút thời gian để mở socket nên thử lại vài lần.
        val video = openWithRetry(adb, socket)
        videoStream = video
        val vin = DataInputStream(BufferedInputStream(video.openInputStream(), 1 shl 16))
        vin.readUnsignedByte() // dummy byte (chỉ có ở socket đầu tiên khi dùng forward)

        // Socket 2: control (vì audio=false)
        val control = openWithRetry(adb, socket)
        controlStream = control
        startControlWriter(control.openOutputStream())
        thread(name = "scrcpy-control-rx", isDaemon = true) {
            // Đọc bỏ tin nhắn từ máy đích (clipboard...) để luồng không bị nghẽn
            runCatching {
                val buf = ByteArray(4096)
                val inp = control.openInputStream()
                while (running && inp.read(buf) >= 0) { /* bỏ qua */ }
            }
        }

        val codecId = vin.readInt()
        if (codecId == 0 || codecId == 1) {
            throw IOException("Máy đích không gửi được video (mã $codecId)")
        }
        val mime = when (codecId) {
            CODEC_H265 -> MediaFormat.MIMETYPE_VIDEO_HEVC
            else -> MediaFormat.MIMETYPE_VIDEO_AVC
        }

        videoLoop(vin, mime)
    }

    private fun openWithRetry(adb: AbsAdbConnectionManager, dest: String): AdbStream {
        var last: Exception? = null
        repeat(60) {
            if (!running) throw IOException("Đã dừng")
            try {
                return adb.openStream(dest)
            } catch (e: Exception) {
                last = e
                Thread.sleep(100)
            }
        }
        throw IOException("Không kết nối được tới scrcpy-server", last)
    }

    private fun pumpServerLog(server: AdbStream) {
        runCatching {
            server.openInputStream().bufferedReader().forEachLine { line ->
                Log.i(TAG, "server: $line")
                synchronized(serverLog) {
                    serverLog.addLast(line)
                    while (serverLog.size > 15) serverLog.removeFirst()
                }
            }
        }
    }

    private fun buildError(e: Exception): String {
        val log = synchronized(serverLog) { serverLog.joinToString("\n") }
        return buildString {
            append(e.message ?: e.javaClass.simpleName)
            if (log.isNotBlank()) append("\n\nLog server:\n").append(log)
        }
    }

    // ---------------------------------------------------------------- video

    private fun videoLoop(vin: DataInputStream, mime: String) {
        val header = ByteArray(12)
        val hb = ByteBuffer.wrap(header) // big-endian
        while (running) {
            vin.readFully(header)
            val first = hb.getLong(0)
            if (first < 0L) {
                // Bit cao nhất = 1 -> gói "session": kích thước mới (lần đầu hoặc khi xoay màn hình)
                val w = hb.getInt(4)
                val h = hb.getInt(8)
                onNewSession(mime, w, h)
            } else {
                val size = hb.getInt(8)
                val data = ByteArray(size)
                vin.readFully(data)
                val isConfig = (first and FLAG_CONFIG) != 0L
                val pts = first and PTS_MASK
                feed(data, isConfig, pts)
            }
        }
    }

    private fun onNewSession(mime: String, w: Int, h: Int) {
        videoWidth = w
        videoHeight = h
        listener.onVideoSize(w, h)
        releaseCodec()
        decoder = Decoder(mime, w, h, surface)
    }

    private fun feed(data: ByteArray, isConfig: Boolean, pts: Long) {
        val c = decoder?.codec ?: return
        var index: Int
        while (true) {
            index = c.dequeueInputBuffer(20_000)
            if (index >= 0) break
            if (!running) return
        }
        val buf = c.getInputBuffer(index) ?: return
        buf.clear()
        if (data.size > buf.capacity()) {
            c.queueInputBuffer(index, 0, 0, 0, 0)
            return
        }
        buf.put(data)
        c.queueInputBuffer(
            index, 0, data.size,
            if (isConfig) 0 else pts,
            if (isConfig) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0,
        )
    }

    private fun releaseCodec() {
        decoder?.release()
        decoder = null
    }

    /**
     * Bộ giải mã có luồng hiển thị riêng: khung nào giải mã xong là lên màn hình ngay.
     * Nếu bị chậm và có nhiều khung chờ, chỉ hiện khung mới nhất (bỏ khung cũ) để không bị trễ dồn.
     */
    private class Decoder(mime: String, w: Int, h: Int, surface: Surface) {
        val codec: MediaCodec = MediaCodec.createDecoderByType(mime)
        @Volatile private var alive = true
        private val renderThread: Thread

        init {
            try {
                codec.configure(format(mime, w, h, boost = true), surface, null, 0)
            } catch (e: Exception) {
                // Một số máy không nhận KEY_OPERATING_RATE: cấu hình lại không có nó
                codec.reset()
                codec.configure(format(mime, w, h, boost = false), surface, null, 0)
            }
            codec.start()
            renderThread = thread(name = "scrcpy-render", isDaemon = true) { renderLoop() }
        }

        private fun renderLoop() {
            val info = MediaCodec.BufferInfo()
            try {
                while (alive) {
                    var idx = codec.dequeueOutputBuffer(info, 10_000)
                    if (idx < 0) continue
                    // Còn khung mới hơn đang chờ? -> bỏ khung hiện tại, chỉ hiện khung mới nhất
                    while (true) {
                        val next = codec.dequeueOutputBuffer(info, 0)
                        if (next < 0) break
                        codec.releaseOutputBuffer(idx, false)
                        idx = next
                    }
                    codec.releaseOutputBuffer(idx, true)
                }
            } catch (e: IllegalStateException) {
                // codec đã bị dừng
            }
        }

        fun release() {
            alive = false
            runCatching { renderThread.join(300) }
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }

        private fun format(mime: String, w: Int, h: Int, boost: Boolean) =
            MediaFormat.createVideoFormat(mime, w, h).apply {
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, w * h)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                if (boost) {
                    setInteger(MediaFormat.KEY_PRIORITY, 0) // realtime
                    setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt()) // chạy xung nhịp cao
                }
            }
    }

    // ---------------------------------------------------------------- điều khiển

    /** action: 0 = down, 1 = up, 2 = move (giống MotionEvent). x, y theo toạ độ khung video. */
    fun sendTouch(action: Int, pointerId: Long, x: Int, y: Int, pressure: Float) {
        val w = videoWidth
        val h = videoHeight
        if (w == 0 || h == 0) return
        val p = (pressure.coerceIn(0f, 1f) * 0xFFFF).toInt()
        val msg = ByteBuffer.allocate(32)
            .put(TYPE_INJECT_TOUCH.toByte())
            .put(action.toByte())
            .putLong(pointerId)
            .putInt(x)
            .putInt(y)
            .putShort(w.toShort())
            .putShort(h.toShort())
            .putShort(p.toShort())
            .putInt(0) // actionButton
            .putInt(0) // buttons
            .array()
        send(msg)
    }

    /** Nút Back (nếu màn hình máy đích đang tắt thì bật lên). */
    fun pressBack() {
        send(byteArrayOf(TYPE_BACK_OR_SCREEN_ON.toByte(), 0))
        send(byteArrayOf(TYPE_BACK_OR_SCREEN_ON.toByte(), 1))
    }

    private fun send(bytes: ByteArray) {
        if (!running) return
        synchronized(ctlLock) {
            ctlPending.write(bytes)
            ctlLock.notify()
        }
    }

    private fun startControlWriter(out: OutputStream) {
        thread(name = "scrcpy-control-tx", isDaemon = true) {
            try {
                while (running) {
                    val chunk = synchronized(ctlLock) {
                        while (running && ctlPending.size() == 0) ctlLock.wait()
                        if (!running) return@thread
                        ctlPending.toByteArray().also { ctlPending.reset() }
                    }
                    out.write(chunk) // mọi sự kiện đang chờ đi chung một gói
                    out.flush()
                }
            } catch (e: Exception) {
                if (running) Log.w(TAG, "control write failed", e)
            }
        }
    }

    companion object {
        private const val TAG = "MiniMirror"
        private const val SERVER_ASSET = "scrcpy-server.jar"
        private const val REMOTE_PATH = "/data/local/tmp/minimirror-server.jar"

        private const val FLAG_CONFIG = 1L shl 62
        private const val PTS_MASK = (1L shl 61) - 1

        private const val CODEC_H265 = 0x68323635

        private const val TYPE_INJECT_TOUCH = 2
        private const val TYPE_BACK_OR_SCREEN_ON = 4
    }
}
