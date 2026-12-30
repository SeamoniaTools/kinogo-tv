package com.kinogotv.app.ui

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.kinogotv.app.R
import com.kinogotv.app.data.AppPrefs
import com.kinogotv.app.model.CapturedStream
import com.kinogotv.app.model.MovieCard
import com.kinogotv.app.model.PlayerSource
import com.kinogotv.app.player.StreamSnifferHelper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fullscreen Ad-Free Balancer Player for selecting Seasons, Episodes & Dubbings with a TV Remote:
 * - Blocks all VAST/VPAID ads at the network layer.
 * - Includes a smooth D-Pad Virtual Cursor so any dropdown in CCDN / ACDN / KINOGO works from a 6-button Xiaomi Stick remote.
 * - When cursor is off, D-Pad Left/Right seeks -15s/+15s and OK toggles Play/Pause directly on the HTML5 <video>.
 * - Captures the selected episode's live .m3u8 / .mpd stream so one click (or Auto-Exo mode) hands it straight to Native ExoPlayer!
 */
class WebPlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_CARD_JSON = "extra_card_json"
        const val EXTRA_SOURCE_JSON = "extra_source_json"
        const val EXTRA_ALL_SOURCES_JSON = "extra_all_sources_json"
    }

    private lateinit var rootLayout: FrameLayout
    private lateinit var webView: WebView
    private lateinit var virtualCursor: ImageView
    private lateinit var tvHud: TextView
    private lateinit var topBar: View
    private lateinit var btnToggleCursor: TextView
    private lateinit var btnOpenInExo: TextView
    private lateinit var btnToggleAutoExo: TextView
    private lateinit var btnOpenExternal: TextView
    private lateinit var btnSwitchBalancer: TextView
    private lateinit var btnHideBar: TextView
    private lateinit var btnExit: TextView

    private lateinit var card: MovieCard
    private lateinit var currentSource: PlayerSource
    private val allSources = mutableListOf<PlayerSource>()

    private var latestStream: CapturedStream? = null
    private var cursorActive: Boolean = false
    private var cursorX: Float = 480f
    private var cursorY: Float = 270f
    private var handoffTriggered: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private val hideHudRunnable = Runnable { tvHud.visibility = View.GONE }
    private val autoHideCursorRunnable = Runnable {
        if (cursorActive) {
            virtualCursor.visibility = View.GONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_web_player)

        card = try {
            MovieCard.fromJson(JSONObject(intent.getStringExtra(EXTRA_CARD_JSON).orEmpty()))
        } catch (_: Exception) {
            finish()
            return
        }
        currentSource = try {
            PlayerSource.fromJson(JSONObject(intent.getStringExtra(EXTRA_SOURCE_JSON).orEmpty()))
        } catch (_: Exception) {
            finish()
            return
        }

        val rawAll = intent.getStringExtra(EXTRA_ALL_SOURCES_JSON).orEmpty()
        try {
            val arr = JSONArray(rawAll)
            for (i in 0 until arr.length()) {
                allSources.add(PlayerSource.fromJson(arr.getJSONObject(i)))
            }
        } catch (_: Exception) {
        }
        if (allSources.isEmpty()) {
            allSources.add(currentSource)
        }

        bindViews()
        setupTopBarActions()
        loadActiveBalancer()
    }

    private fun bindViews() {
        rootLayout = findViewById(R.id.webPlayerRoot)
        webView = findViewById(R.id.balancerWebView)
        virtualCursor = findViewById(R.id.virtualCursor)
        tvHud = findViewById(R.id.tvWebHud)
        topBar = findViewById(R.id.webTopBar)
        btnToggleCursor = findViewById(R.id.btnToggleCursor)
        btnOpenInExo = findViewById(R.id.btnOpenInExo)
        btnToggleAutoExo = findViewById(R.id.btnToggleAutoExo)
        btnOpenExternal = findViewById(R.id.btnOpenExternalWeb)
        btnSwitchBalancer = findViewById(R.id.btnSwitchBalancer)
        btnHideBar = findViewById(R.id.btnHideBar)
        btnExit = findViewById(R.id.btnExitWeb)

        updateAutoExoLabel()
        updateExoReadyLabel()
        btnSwitchBalancer.text = "🔄 ${currentSource.label}"
        btnToggleCursor.requestFocus()
    }

    private fun setupTopBarActions() {
        btnToggleCursor.setOnClickListener {
            enableCursorMode()
        }

        btnOpenInExo.setOnClickListener {
            val stream = latestStream
            if (stream != null) {
                handoffToExoPlayer(stream)
            } else {
                Toast.makeText(
                    this,
                    "Сначала запустите видео (нажмите Play курсором), чтобы поймать поток выбранной серии",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        btnToggleAutoExo.setOnClickListener {
            val next = !AppPrefs.isAutoExoEnabled(this)
            AppPrefs.setAutoExoEnabled(this, next)
            updateAutoExoLabel()
            if (next) {
                showHud("⚡ Автопереход в ExoPlayer включён")
            } else {
                showHud("⚡ Автопереход выключен")
            }
        }

        btnOpenExternal.setOnClickListener {
            val stream = latestStream
            if (stream == null || stream.isLocalFile) {
                Toast.makeText(
                    this,
                    "Запустите воспроизведение серии, чтобы получить прямую ссылку для внешнего плеера",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }
            try {
                val flatHeaders = ArrayList<String>()
                stream.headers.forEach { (k, v) ->
                    flatHeaders.add(k)
                    flatHeaders.add(v)
                }
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(stream.streamUrl), stream.mimeType ?: "video/*")
                    putExtra("title", card.title)
                    putExtra("headers", flatHeaders.toTypedArray())
                }
                startActivity(Intent.createChooser(intent, "Внешний плеер"))
            } catch (_: Exception) {
                Toast.makeText(this, "Внешний плеер не найден", Toast.LENGTH_SHORT).show()
            }
        }

        btnSwitchBalancer.setOnClickListener {
            showBalancerPickerDialog()
        }

        btnHideBar.setOnClickListener {
            topBar.visibility = View.GONE
            showHud("Пульт: ◀/▶ ±15 сек • OK Пауза • ▲ Меню")
        }

        btnExit.setOnClickListener {
            finish()
        }
    }

    private fun loadActiveBalancer() {
        latestStream = null
        handoffTriggered = false
        updateExoReadyLabel()
        btnSwitchBalancer.text = "🔄 ${currentSource.label}"

        val helper = StreamSnifferHelper(
            context = this,
            refererPageUrl = card.url,
            autoClickPlay = false,
            onStreamCaptured = { captured ->
                latestStream = captured
                updateExoReadyLabel()
                if (AppPrefs.isAutoExoEnabled(this) && !handoffTriggered) {
                    handoffToExoPlayer(captured)
                } else {
                    showHud("✓ Поток пойман (доступна кнопка «🚀 В ExoPlayer»)")
                }
            }
        )
        helper.attachToWebView(webView, currentSource.embedUrl)

        // Start in cursor mode automatically after layout so user can pick season/episode right away!
        rootLayout.post {
            cursorX = (rootLayout.width / 2f).coerceAtLeast(200f)
            cursorY = (rootLayout.height / 2f).coerceAtLeast(150f)
            enableCursorMode()
        }
    }

    private fun enableCursorMode() {
        cursorActive = true
        topBar.visibility = View.GONE
        wakeCursor()
        showHud("🖱 Курсор: стрелки — двигать (автоскрытие 3.5с), Назад — убрать курсор")
    }

    private fun wakeCursor() {
        virtualCursor.visibility = View.VISIBLE
        updateCursorPosition()
        handler.removeCallbacks(autoHideCursorRunnable)
        handler.postDelayed(autoHideCursorRunnable, 3500L)
    }

    private fun disableCursorMode(showBar: Boolean) {
        cursorActive = false
        handler.removeCallbacks(autoHideCursorRunnable)
        virtualCursor.visibility = View.GONE
        if (showBar) {
            topBar.visibility = View.VISIBLE
            btnOpenInExo.requestFocus()
        } else {
            topBar.visibility = View.GONE
            showHud("✓ Курсор убран • ◀/▶ ±15 сек • OK Пауза • ▲ Верхнее меню")
        }
    }

    private fun updateCursorPosition() {
        val halfW = (virtualCursor.width.takeIf { it > 0 } ?: 36) / 2f
        val halfH = (virtualCursor.height.takeIf { it > 0 } ?: 36) / 2f
        virtualCursor.translationX = cursorX - halfW
        virtualCursor.translationY = cursorY - halfH
    }

    private fun dispatchClickAtCursor() {
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, cursorX, cursorY, 0)
        val up = MotionEvent.obtain(now, now + 45, MotionEvent.ACTION_UP, cursorX, cursorY, 0)
        webView.dispatchTouchEvent(down)
        webView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()

        // Visual tap feedback pulse on cursor
        virtualCursor.animate().scaleX(0.75f).scaleY(0.75f).setDuration(70).withEndAction {
            virtualCursor.animate().scaleX(1.0f).scaleY(1.0f).setDuration(90).start()
        }.start()
    }

    private fun handoffToExoPlayer(stream: CapturedStream) {
        if (handoffTriggered) return
        handoffTriggered = true

        val headersJson = JSONObject().apply {
            stream.headers.forEach { (k, v) -> put(k, v) }
        }.toString()

        val allArr = JSONArray()
        allSources.forEach { allArr.put(it.toJson()) }

        val entry = AppPrefs.getWatchEntry(this, card.url)
        val intent = Intent(this, ExoPlayerActivity::class.java).apply {
            putExtra(ExoPlayerActivity.EXTRA_CARD_JSON, card.toJson().toString())
            putExtra(ExoPlayerActivity.EXTRA_SOURCE_JSON, currentSource.toJson().toString())
            putExtra(ExoPlayerActivity.EXTRA_ALL_SOURCES_JSON, allArr.toString())
            putExtra(ExoPlayerActivity.EXTRA_RESUME_MS, entry?.positionMs ?: 0L)
            putExtra(ExoPlayerActivity.EXTRA_DIRECT_STREAM_URL, stream.streamUrl)
            putExtra(ExoPlayerActivity.EXTRA_DIRECT_MIME, stream.mimeType)
            putExtra(ExoPlayerActivity.EXTRA_DIRECT_HEADERS_JSON, headersJson)
            putExtra(ExoPlayerActivity.EXTRA_DIRECT_IS_LOCAL, stream.isLocalFile)
        }
        startActivity(intent)
        finish()
    }

    private fun showBalancerPickerDialog() {
        val labels = allSources.map { src ->
            if (src.embedUrl == currentSource.embedUrl) "✓ ${src.label}" else src.label
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Сменить видео-балансер")
            .setItems(labels) { _, which ->
                currentSource = allSources[which]
                AppPrefs.setPreferredBalancer(this, currentSource.sourceKey)
                loadActiveBalancer()
            }
            .show()
    }

    private fun updateAutoExoLabel() {
        val on = AppPrefs.isAutoExoEnabled(this)
        btnToggleAutoExo.text = if (on) "⚡ Авто-Exo: ВКЛ" else "⚡ Авто-Exo: ВЫКЛ"
    }

    private fun updateExoReadyLabel() {
        btnOpenInExo.text = if (latestStream != null) "🚀 В ExoPlayer (Готов!)" else "🚀 В ExoPlayer"
    }

    private fun jsSeekVideo(deltaSeconds: Int) {
        val js = """
            (function() {
                const v = document.querySelector('video');
                if (!v) return '';
                v.currentTime = Math.max(0, Math.min(v.duration || 999999, v.currentTime + ($deltaSeconds)));
                const fmt = function(sec) {
                    sec = Math.floor(sec || 0);
                    const h = Math.floor(sec / 3600);
                    const m = Math.floor((sec % 3600) / 60);
                    const s = sec % 60;
                    const mm = (m < 10 ? '0' : '') + m;
                    const ss = (s < 10 ? '0' : '') + s;
                    return h > 0 ? (h + ':' + mm + ':' + ss) : (mm + ':' + ss);
                };
                return fmt(v.currentTime) + (v.duration ? (' / ' + fmt(v.duration)) : '');
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { rawResult ->
            val cleaned = rawResult?.trim('"').orEmpty()
            val prefix = if (deltaSeconds > 0) "⏩ +${deltaSeconds}с" else "⏪ ${deltaSeconds}с"
            if (cleaned.isNotBlank()) {
                showHud("$prefix • $cleaned")
            } else {
                showHud(prefix)
            }
        }
    }

    private fun jsTogglePlayPause() {
        val js = """
            (function() {
                const v = document.querySelector('video');
                if (!v) return 'none';
                if (v.paused) { v.play(); return 'play'; }
                else { v.pause(); return 'pause'; }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { res ->
            when {
                res?.contains("play") == true -> showHud("▶ Воспроизведение")
                res?.contains("pause") == true -> showHud("⏸ Пауза")
            }
        }
    }

    private fun showHud(text: String) {
        tvHud.text = text
        tvHud.visibility = View.VISIBLE
        handler.removeCallbacks(hideHudRunnable)
        handler.postDelayed(hideHudRunnable, 2000L)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val isDown = event.action == KeyEvent.ACTION_DOWN

        // 1. Virtual Cursor Mode
        if (cursorActive) {
            if (isDown) {
                val repeat = event.repeatCount
                val step = when {
                    repeat > 10 -> 46f
                    repeat > 4 -> 30f
                    repeat > 1 -> 20f
                    else -> 13f
                }
                val maxW = (rootLayout.width.takeIf { it > 0 } ?: 1280).toFloat()
                val maxH = (rootLayout.height.takeIf { it > 0 } ?: 720).toFloat()

                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        cursorX = (cursorX - step).coerceIn(6f, maxW - 6f)
                        wakeCursor()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        cursorX = (cursorX + step).coerceIn(6f, maxW - 6f)
                        wakeCursor()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        cursorY = (cursorY - step).coerceIn(6f, maxH - 6f)
                        wakeCursor()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        cursorY = (cursorY + step).coerceIn(6f, maxH - 6f)
                        wakeCursor()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (repeat == 0) {
                            wakeCursor()
                            dispatchClickAtCursor()
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        // Pressing Back once cleanly dismisses the cursor into fullscreen video!
                        disableCursorMode(showBar = false)
                        return true
                    }
                    KeyEvent.KEYCODE_MENU -> {
                        disableCursorMode(showBar = true)
                        return true
                    }
                }
            } else if (keyCode in listOf(
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_BACK,
                    KeyEvent.KEYCODE_MENU
                )
            ) {
                return true
            }
        }

        // 2. Playback Mode (Top Bar hidden & Cursor hidden)
        if (!cursorActive && topBar.visibility != View.VISIBLE) {
            if (isDown) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        jsSeekVideo(-15)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        val delta = if (event.repeatCount > 0) 30 else 15
                        jsSeekVideo(delta)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (event.repeatCount == 0) jsTogglePlayPause()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BACK -> {
                        topBar.visibility = View.VISIBLE
                        if (latestStream != null) {
                            btnOpenInExo.requestFocus()
                        } else {
                            btnToggleCursor.requestFocus()
                        }
                        return true
                    }
                }
            } else if (keyCode in listOf(
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_MENU,
                    KeyEvent.KEYCODE_BACK
                )
            ) {
                return true
            }
        }

        // 3. Top Bar Visible Mode: pressing DOWN hides bar into clean playback mode; pressing BACK exits activity
        if (!cursorActive && topBar.visibility == View.VISIBLE && isDown) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                topBar.visibility = View.GONE
                showHud("Пульт: ◀/▶ ±15 сек • OK Пауза • ▲ Верхняя панель")
                return true
            }
        }

        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        StreamSnifferHelper.destroyWebViewSafely(webView)
        super.onDestroy()
    }
}
