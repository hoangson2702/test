package com.example.minimirror

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.addCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Màn hình điều khiển: CHỈ có hình ảnh máy đích, không có nút bàn phím hay nút ghi hình.
 *  - Chạm / vuốt / nhiều ngón  -> gửi sang máy đích
 *  - Cử chỉ Back của máy này   -> Back trên máy đích
 *  - Nút Home / chuyển app     -> kết thúc phiên
 */
class MirrorActivity : AppCompatActivity(), SurfaceHolder.Callback, ScrcpySession.Listener {

    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private var session: ScrcpySession? = null
    private var lastW = 0
    private var lastH = 0

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            window.attributes = window.attributes.also {
                it.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        surfaceView = SurfaceView(this)
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER,
            ),
        )
        setContentView(root)
        hideSystemBars()

        root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (r - l != oldR - oldL || b - t != oldB - oldT) fitSurface()
        }
        surfaceView.holder.addCallback(this)
        surfaceView.setOnTouchListener { v, e -> handleTouch(v.width, v.height, e) }

        onBackPressedDispatcher.addCallback(this) { session?.pressBack() }
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onStop() {
        super.onStop()
        // Rời màn hình (Home / app khác) thì kết thúc phiên
        if (!isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        session?.stop()
        session = null
        super.onDestroy()
    }

    // ------------------------------------------------------------ Surface

    override fun surfaceCreated(holder: SurfaceHolder) {
        session?.stop()
        val cfg = readConfig()
        session = ScrcpySession(this, cfg, this).also { it.start(holder.surface) }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        session?.stop()
        session = null
    }

    // ------------------------------------------------------------ ScrcpySession.Listener

    override fun onVideoSize(width: Int, height: Int) {
        runOnUiThread {
            lastW = width
            lastH = height
            fitSurface()
        }
    }

    override fun onError(message: String) {
        runOnUiThread {
            if (isFinishing) return@runOnUiThread
            AlertDialog.Builder(this)
                .setTitle("Lỗi kết nối")
                .setMessage(message)
                .setPositiveButton("Đóng") { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .show()
        }
    }

    /** Co SurfaceView theo đúng tỉ lệ khung hình máy đích (viền đen nếu lệch tỉ lệ). */
    private fun fitSurface() {
        val rw = root.width
        val rh = root.height
        if (rw == 0 || rh == 0 || lastW == 0 || lastH == 0) return
        val scale = minOf(rw.toFloat() / lastW, rh.toFloat() / lastH)
        val lp = surfaceView.layoutParams as FrameLayout.LayoutParams
        val w = (lastW * scale).toInt()
        val h = (lastH * scale).toInt()
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            surfaceView.layoutParams = lp
        }
    }

    // ------------------------------------------------------------ Cảm ứng

    private fun handleTouch(viewW: Int, viewH: Int, e: MotionEvent): Boolean {
        val s = session ?: return true
        val vw = s.videoWidth
        val vh = s.videoHeight
        if (viewW == 0 || viewH == 0 || vw == 0 || vh == 0) return true

        fun send(action: Int, i: Int, pressure: Float) {
            val x = (e.getX(i) * vw / viewW).toInt().coerceIn(0, vw - 1)
            val y = (e.getY(i) * vh / viewH).toInt().coerceIn(0, vh - 1)
            s.sendTouch(action, e.getPointerId(i).toLong(), x, y, pressure)
        }

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                send(ACTION_DOWN, e.actionIndex, 1f)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                send(ACTION_UP, e.actionIndex, 0f)
            MotionEvent.ACTION_MOVE ->
                for (i in 0 until e.pointerCount) send(ACTION_MOVE, i, e.getPressure(i).coerceAtLeast(0.5f))
            MotionEvent.ACTION_CANCEL ->
                for (i in 0 until e.pointerCount) send(ACTION_UP, i, 0f)
        }
        return true
    }

    private fun readConfig(): ScrcpySession.Config = ScrcpySession.Config(
        serverVersion = intent.getStringExtra(EXTRA_VERSION) ?: "4.0",
        maxSize = intent.getIntExtra(EXTRA_MAX_SIZE, 1280),
        bitRate = intent.getIntExtra(EXTRA_BITRATE, 8_000_000),
        maxFps = intent.getIntExtra(EXTRA_MAX_FPS, 60),
        codec = intent.getStringExtra(EXTRA_CODEC) ?: "h264",
    )

    companion object {
        const val EXTRA_VERSION = "version"
        const val EXTRA_MAX_SIZE = "max_size"
        const val EXTRA_BITRATE = "bitrate"
        const val EXTRA_MAX_FPS = "max_fps"
        const val EXTRA_CODEC = "codec"

        private const val ACTION_DOWN = 0
        private const val ACTION_UP = 1
        private const val ACTION_MOVE = 2
    }
}
