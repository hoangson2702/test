package com.example.minimirror

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var host: EditText
    private lateinit var pairPort: EditText
    private lateinit var pairCode: EditText
    private lateinit var connectPort: EditText
    private lateinit var maxSize: EditText
    private lateinit var bitrate: EditText
    private lateinit var maxFps: EditText
    private lateinit var h265: CheckBox
    private lateinit var serverVersion: EditText
    private lateinit var status: TextView
    private lateinit var btnPair: Button
    private lateinit var btnConnect: Button

    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        // Android 15+: nội dung tràn viền -> chừa chỗ cho thanh trạng thái, thanh điều hướng, bàn phím
     supportActionBar?.hide()
     val root = findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
     androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
         val b = insets.getInsets(
             androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                 androidx.core.view.WindowInsetsCompat.Type.displayCutout() or
                 androidx.core.view.WindowInsetsCompat.Type.ime()
         )
         v.setPadding(b.left, b.top, b.right, b.bottom)
         insets
     }

        host = findViewById(R.id.host)
        pairPort = findViewById(R.id.pairPort)
        pairCode = findViewById(R.id.pairCode)
        connectPort = findViewById(R.id.connectPort)
        maxSize = findViewById(R.id.maxSize)
        bitrate = findViewById(R.id.bitrate)
        maxFps = findViewById(R.id.maxFps)
        h265 = findViewById(R.id.h265)
        serverVersion = findViewById(R.id.serverVersion)
        status = findViewById(R.id.status)
        btnPair = findViewById(R.id.btnPair)
        btnConnect = findViewById(R.id.btnConnect)

        loadPrefs()
        btnPair.setOnClickListener { pair() }
        btnConnect.setOnClickListener { connect() }
    }

    private fun pair() {
        val h = host.text.toString().trim()
        val port = pairPort.text.toString().toIntOrNull()
        val code = pairCode.text.toString().trim()
        if (h.isEmpty() || port == null || code.isEmpty()) {
            setStatus("Nhập IP, cổng ghép đôi và mã 6 số.")
            return
        }
        savePrefs()
        runBusy("Đang ghép đôi…") {
            val ok = AdbManager.get(this).pair(h, port, code)
            if (ok) "Ghép đôi thành công. Giờ nhập cổng kết nối rồi bấm Kết nối."
            else "Ghép đôi thất bại. Kiểm tra lại mã (mã đổi mỗi lần mở hộp thoại)."
        }
    }

    private fun connect() {
        val h = host.text.toString().trim()
        val port = connectPort.text.toString().toIntOrNull()
        if (h.isEmpty() || port == null) {
            setStatus("Nhập IP và cổng kết nối.")
            return
        }
        savePrefs()
        runBusy("Đang kết nối…") {
            val adb = AdbManager.get(this)
            runCatching { adb.disconnect() }
            val ok = adb.connect(h, port)
            if (!ok) return@runBusy "Không kết nối được. Đã ghép đôi chưa? Cổng kết nối có đúng không?"
            runOnUiThread { openMirror() }
            "Đã kết nối."
        }
    }

    private fun openMirror() {
        startActivity(
            Intent(this, MirrorActivity::class.java)
                .putExtra(MirrorActivity.EXTRA_VERSION, serverVersion.text.toString().trim().ifEmpty { "4.0" })
                .putExtra(MirrorActivity.EXTRA_MAX_SIZE, maxSize.text.toString().toIntOrNull() ?: 1280)
                .putExtra(MirrorActivity.EXTRA_BITRATE, (bitrate.text.toString().toIntOrNull() ?: 8) * 1_000_000)
                .putExtra(MirrorActivity.EXTRA_MAX_FPS, maxFps.text.toString().toIntOrNull() ?: 60)
                .putExtra(MirrorActivity.EXTRA_CODEC, if (h265.isChecked) "h265" else "h264"),
        )
    }

    private fun runBusy(msg: String, work: () -> String) {
        setStatus(msg)
        btnPair.isEnabled = false
        btnConnect.isEnabled = false
        thread {
            val result = try {
                work()
            } catch (e: Throwable) {
                "Lỗi: ${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread {
                setStatus(result)
                btnPair.isEnabled = true
                btnConnect.isEnabled = true
            }
        }
    }

    private fun setStatus(s: String) {
        status.text = s
    }

    private fun loadPrefs() {
        host.setText(prefs.getString("host", ""))
        connectPort.setText(prefs.getString("connectPort", ""))
        maxSize.setText(prefs.getString("maxSize", "1280"))
        bitrate.setText(prefs.getString("bitrate", "8"))
        maxFps.setText(prefs.getString("maxFps", "60"))
        h265.isChecked = prefs.getBoolean("h265", false)
        serverVersion.setText(prefs.getString("serverVersion", "4.0"))
    }

    private fun savePrefs() {
        prefs.edit {
            putString("host", host.text.toString().trim())
            putString("connectPort", connectPort.text.toString().trim())
            putString("maxSize", maxSize.text.toString())
            putString("bitrate", bitrate.text.toString())
            putString("maxFps", maxFps.text.toString())
            putBoolean("h265", h265.isChecked)
            putString("serverVersion", serverVersion.text.toString().trim())
        }
    }
}
