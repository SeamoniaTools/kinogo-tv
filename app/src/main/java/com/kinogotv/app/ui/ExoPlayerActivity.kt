package com.kinogotv.app.ui

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.kinogotv.app.R
import com.kinogotv.app.data.AppPrefs
import com.kinogotv.app.data.KinogoRepository
import com.kinogotv.app.model.CapturedStream
import com.kinogotv.app.model.MovieCard
import com.kinogotv.app.model.PlayerSource
import com.kinogotv.app.player.StreamSnifferHelper
import org.json.JSONObject

@OptIn(UnstableApi::class)
class ExoPlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_CARD_JSON = "extra_card_json"
        const val EXTRA_SOURCE_JSON = "extra_source_json"
        const val EXTRA_ALL_SOURCES_JSON = "extra_all_sources_json"
        const val EXTRA_RESUME_MS = "extra_resume_ms"

        // Optional direct handoff from WebPlayerActivity (skips sniffing!)
        const val EXTRA_DIRECT_STREAM_URL = "extra_direct_stream_url"
        const val EXTRA_DIRECT_MIME = "extra_direct_mime"
        const val EXTRA_DIRECT_HEADERS_JSON = "extra_direct_headers_json"
        const val EXTRA_DIRECT_IS_LOCAL = "extra_direct_is_local"
    }

    private lateinit var playerView: PlayerView
    private lateinit var snifferContainer: FrameLayout
    private lateinit var tvSeekHud: TextView
    private lateinit var osdContainer: View
    private lateinit var tvExoTitle: TextView
    private lateinit var tvExoSourceBadge: TextView
    private lateinit var tvExoPosition: TextView
    private lateinit var tvExoDuration: TextView
    private lateinit var exoSeekBar: SeekBar
    private lateinit var btnPlayPause: TextView
    private lateinit var btnRew: TextView
    private lateinit var btnFwd: TextView
    private lateinit var btnAudio: TextView
    private lateinit var btnQuality: TextView
    private lateinit var btnResize: TextView
    private lateinit var btnExternal: TextView
    private lateinit var btnSwitchWeb: TextView
    private lateinit var extractingOverlay: View
    private lateinit var tvExtractingStatus: TextView
    private lateinit var btnFallbackWeb: TextView
    private lateinit var btnCancelExtract: TextView

    private lateinit var card: MovieCard
    private lateinit var source: PlayerSource
    private var allSourcesJson: String = "[]"
    private var resumePositionMs: Long = 0L

    private var snifferWebView: WebView? = null
    private var exoPlayer: ExoPlayer? = null
    private var trackSelector: DefaultTrackSelector? = null
    private var activeStream: CapturedStream? = null
    private var streamStarted: Boolean = false
    private var resizeModeIndex: Int = 0

    private val handler = Handler(Looper.getMainLooper())
    private var isUserDraggingSeek = false

    private val hideHudRunnable = Runnable { tvSeekHud.visibility = View.GONE }
    private val hideOsdRunnable = Runnable { osdContainer.visibility = View.GONE }

    private val progressLoop = object : Runnable {
        override fun run() {
            updateTimelineUi()
            saveCurrentPosition()
            handler.postDelayed(this, 1000L)
        }
    }

    private val extractionTimeoutRunnable = Runnable {
        if (!streamStarted) {
            tvExtractingStatus.text = "Балансер требует выбора серии или ручного запуска"
            btnFallbackWeb.requestFocus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_exo_player)

        card = try {
            MovieCard.fromJson(JSONObject(intent.getStringExtra(EXTRA_CARD_JSON).orEmpty()))
        } catch (_: Exception) {
            finish()
            return
        }
        source = try {
            PlayerSource.fromJson(JSONObject(intent.getStringExtra(EXTRA_SOURCE_JSON).orEmpty()))
        } catch (_: Exception) {
            finish()
            return
        }
        allSourcesJson = intent.getStringExtra(EXTRA_ALL_SOURCES_JSON) ?: "[]"
        resumePositionMs = intent.getLongExtra(EXTRA_RESUME_MS, 0L)

        bindViews()
        setupOsdActions()

        val directUrl = intent.getStringExtra(EXTRA_DIRECT_STREAM_URL).orEmpty()
        if (directUrl.isNotBlank()) {
            val mime = intent.getStringExtra(EXTRA_DIRECT_MIME)
            val headersMap = parseHeadersJson(intent.getStringExtra(EXTRA_DIRECT_HEADERS_JSON))
            val isLocal = intent.getBooleanExtra(EXTRA_DIRECT_IS_LOCAL, false)
            startExoPlayback(
                CapturedStream(
                    streamUrl = directUrl,
                    mimeType = mime,
                    headers = headersMap,
                    isLocalFile = isLocal
                )
            )
        } else {
            startHeadlessExtraction()
        }
    }

    private fun bindViews() {
        playerView = findViewById(R.id.exoPlayerView)
        snifferContainer = findViewById(R.id.snifferContainer)
        tvSeekHud = findViewById(R.id.tvSeekHud)
        osdContainer = findViewById(R.id.exoOsdContainer)
        tvExoTitle = findViewById(R.id.tvExoTitle)
        tvExoSourceBadge = findViewById(R.id.tvExoSourceBadge)
        tvExoPosition = findViewById(R.id.tvExoPosition)
        tvExoDuration = findViewById(R.id.tvExoDuration)
        exoSeekBar = findViewById(R.id.exoSeekBar)
        btnPlayPause = findViewById(R.id.btnExoPlayPause)
        btnRew = findViewById(R.id.btnExoRew)
        btnFwd = findViewById(R.id.btnExoFwd)
        btnAudio = findViewById(R.id.btnExoAudio)
        btnQuality = findViewById(R.id.btnExoQuality)
        btnResize = findViewById(R.id.btnExoResize)
        btnExternal = findViewById(R.id.btnExoExternal)
        btnSwitchWeb = findViewById(R.id.btnExoSwitchWeb)
        extractingOverlay = findViewById(R.id.extractingOverlay)
        tvExtractingStatus = findViewById(R.id.tvExtractingStatus)
        btnFallbackWeb = findViewById(R.id.btnFallbackWebPlayer)
        btnCancelExtract = findViewById(R.id.btnCancelExtract)

        tvExoTitle.text = card.title
        tvExoSourceBadge.text = "${source.label} • ExoPlayer"
    }

    private fun setupOsdActions() {
        btnFallbackWeb.setOnClickListener { switchToWebPlayer() }
        btnCancelExtract.setOnClickListener { finish() }

        btnPlayPause.setOnClickListener {
            togglePlayPause()
            scheduleOsdAutoHide()
        }
        btnRew.setOnClickListener {
            seekRelative(-15_000L)
            scheduleOsdAutoHide()
        }
        btnFwd.setOnClickListener {
            seekRelative(30_000L)
            scheduleOsdAutoHide()
        }
        btnAudio.setOnClickListener {
            showAudioTrackDialog()
        }
        btnQuality.setOnClickListener {
            showVideoQualityDialog()
        }
        btnResize.setOnClickListener {
            cycleResizeMode()
            scheduleOsdAutoHide()
        }
        btnExternal.setOnClickListener {
            openInExternalPlayer()
        }
        btnSwitchWeb.setOnClickListener {
            switchToWebPlayer()
        }

        exoSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val p = exoPlayer ?: return
                    val dur = p.duration
                    if (dur > 0) {
                        val target = (dur * progress) / 1000L
                        p.seekTo(target)
                        tvExoPosition.text = formatTime(target)
                    }
                    scheduleOsdAutoHide()
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserDraggingSeek = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserDraggingSeek = false
            }
        })
    }

    private fun startHeadlessExtraction() {
        extractingOverlay.visibility = View.VISIBLE
        btnFallbackWeb.requestFocus()

        val wv = WebView(this)
        snifferWebView = wv
        snifferContainer.addView(
            wv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val helper = StreamSnifferHelper(
            context = this,
            refererPageUrl = card.url,
            autoClickPlay = true,
            onStreamCaptured = { captured ->
                if (!streamStarted) {
                    startExoPlayback(captured)
                }
            }
        )
        helper.attachToWebView(wv, source.embedUrl)
        handler.postDelayed(extractionTimeoutRunnable, 14_000L)
    }

    private fun startExoPlayback(captured: CapturedStream) {
        streamStarted = true
        activeStream = captured
        handler.removeCallbacks(extractionTimeoutRunnable)

        // Immediately destroy the background WebView to free 100% of Chromium RAM on Xiaomi Stick!
        StreamSnifferHelper.destroyWebViewSafely(snifferWebView)
        snifferWebView = null
        extractingOverlay.visibility = View.GONE

        val selector = DefaultTrackSelector(this)
        trackSelector = selector

        val okHttpFactory = OkHttpDataSource.Factory(KinogoRepository.httpClient)
            .setUserAgent(captured.headers["User-Agent"] ?: KinogoRepository.USER_AGENT)
            .setDefaultRequestProperties(captured.headers)

        // DefaultDataSource wraps OkHttpDataSource so both remote https:// streams AND local file:// Blob manifests work!
        val dataSourceFactory = DefaultDataSource.Factory(this, okHttpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(dataSourceFactory)

        val player = ExoPlayer.Builder(this)
            .setTrackSelector(selector)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()

        exoPlayer = player
        playerView.player = player

        val itemBuilder = MediaItem.Builder().setUri(Uri.parse(captured.streamUrl))
        if (!captured.mimeType.isNullOrBlank()) {
            itemBuilder.setMimeType(captured.mimeType)
        }

        player.setMediaItem(itemBuilder.build())
        if (resumePositionMs > 5_000L) {
            player.seekTo(resumePositionMs)
            showHud("▶ Продолжено с ${formatTime(resumePositionMs)}")
        }

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                btnPlayPause.text = if (isPlaying) "⏸ Пауза" else "▶ Играть"
            }

            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(
                    this@ExoPlayerActivity,
                    "Ошибка потока (${error.errorCodeName}), открываю веб-плеер с AdBlock...",
                    Toast.LENGTH_LONG
                ).show()
                switchToWebPlayer()
            }
        })

        player.prepare()
        player.playWhenReady = true
        handler.post(progressLoop)
    }

    private fun togglePlayPause() {
        val p = exoPlayer ?: return
        if (p.isPlaying) {
            p.pause()
            showHud("⏸ Пауза")
        } else {
            p.play()
            showHud("▶ Воспроизведение")
        }
    }

    private fun seekRelative(deltaMs: Long) {
        val p = exoPlayer ?: return
        val dur = p.duration.coerceAtLeast(0L)
        val next = (p.currentPosition + deltaMs).coerceAtLeast(0L).let {
            if (dur > 0) it.coerceAtMost(dur) else it
        }
        p.seekTo(next)
        val sign = if (deltaMs >= 0) "⏩ +${deltaMs / 1000}с" else "⏪ ${deltaMs / 1000}с"
        showHud("$sign • ${formatTime(next)}")
        updateTimelineUi()
    }

    private fun showHud(text: String) {
        tvSeekHud.text = text
        tvSeekHud.visibility = View.VISIBLE
        handler.removeCallbacks(hideHudRunnable)
        handler.postDelayed(hideHudRunnable, 1600L)
    }

    private fun showOsd() {
        osdContainer.visibility = View.VISIBLE
        updateTimelineUi()
        btnPlayPause.requestFocus()
        scheduleOsdAutoHide()
    }

    private fun scheduleOsdAutoHide() {
        handler.removeCallbacks(hideOsdRunnable)
        handler.postDelayed(hideOsdRunnable, 6000L)
    }

    private fun updateTimelineUi() {
        val p = exoPlayer ?: return
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = p.duration.coerceAtLeast(0L)
        tvExoPosition.text = formatTime(pos)
        tvExoDuration.text = if (dur > 0) formatTime(dur) else "--:--"
        if (!isUserDraggingSeek && dur > 0) {
            exoSeekBar.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
        }
    }

    private fun cycleResizeMode() {
        val modes = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "По размеру экрана",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "Заполнение (Zoom)",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "Растянуть (16:9)"
        )
        resizeModeIndex = (resizeModeIndex + 1) % modes.size
        playerView.resizeMode = modes[resizeModeIndex].first
        showHud("⛶ ${modes[resizeModeIndex].second}")
    }

    private fun showAudioTrackDialog() {
        val p = exoPlayer ?: return
        val selector = trackSelector ?: return
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }

        if (groups.isEmpty()) {
            Toast.makeText(this, "Дополнительных аудиодорожек в потоке нет", Toast.LENGTH_SHORT).show()
            return
        }

        val labels = mutableListOf<String>()
        val overrides = mutableListOf<TrackSelectionOverride?>()

        groups.forEachIndexed { gIdx, group ->
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                val name = buildList {
                    if (!fmt.label.isNullOrBlank()) add(fmt.label!!)
                    if (!fmt.language.isNullOrBlank()) add(fmt.language!!)
                    if (isEmpty()) add("Дорожка ${gIdx + 1}.${tIdx + 1}")
                }.joinToString(" • ")
                val mark = if (group.isTrackSelected(tIdx)) "✓ " else ""
                labels.add("$mark$name")
                overrides.add(TrackSelectionOverride(group.mediaTrackGroup, listOf(tIdx)))
            }
        }

        AlertDialog.Builder(this)
            .setTitle("Выбор аудиодорожки / озвучки")
            .setItems(labels.toTypedArray()) { _, which ->
                val ov = overrides[which]
                if (ov != null) {
                    selector.parameters = selector.buildUponParameters()
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .addOverride(ov)
                        .build()
                }
                scheduleOsdAutoHide()
            }
            .show()
    }

    private fun showVideoQualityDialog() {
        val p = exoPlayer ?: return
        val selector = trackSelector ?: return
        val groups = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }

        val labels = mutableListOf("✓ Автоматически")
        val overrides = mutableListOf<TrackSelectionOverride?>(null)

        for (group in groups) {
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                if (fmt.height > 0) {
                    val bitrateKbps = if (fmt.bitrate > 0) " (${fmt.bitrate / 1000} kbps)" else ""
                    labels.add("${fmt.height}p$bitrateKbps")
                    overrides.add(TrackSelectionOverride(group.mediaTrackGroup, listOf(tIdx)))
                }
            }
        }

        AlertDialog.Builder(this)
            .setTitle("Качество видео")
            .setItems(labels.toTypedArray()) { _, which ->
                val builder = selector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                val ov = overrides[which]
                if (ov != null) {
                    builder.addOverride(ov)
                    showHud("🎞 Качество: ${labels[which]}")
                } else {
                    showHud("🎞 Качество: Авто")
                }
                selector.parameters = builder.build()
                scheduleOsdAutoHide()
            }
            .show()
    }

    private fun openInExternalPlayer() {
        val stream = activeStream
        if (stream == null || stream.isLocalFile) {
            Toast.makeText(this, "Прямая сетевая ссылка недоступна для внешнего плеера", Toast.LENGTH_SHORT).show()
            return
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
                if (exoPlayer != null && exoPlayer!!.currentPosition > 0) {
                    putExtra("position", exoPlayer!!.currentPosition.toInt())
                }
            }
            startActivity(Intent.createChooser(intent, "Открыть поток во внешнем плеере"))
        } catch (e: Exception) {
            Toast.makeText(this, "Внешний видеоплеер не установлен", Toast.LENGTH_SHORT).show()
        }
    }

    private fun switchToWebPlayer() {
        saveCurrentPosition()
        val intent = Intent(this, WebPlayerActivity::class.java).apply {
            putExtra(WebPlayerActivity.EXTRA_CARD_JSON, card.toJson().toString())
            putExtra(WebPlayerActivity.EXTRA_SOURCE_JSON, source.toJson().toString())
            putExtra(WebPlayerActivity.EXTRA_ALL_SOURCES_JSON, allSourcesJson)
        }
        startActivity(intent)
        finish()
    }

    private fun saveCurrentPosition() {
        val p = exoPlayer ?: return
        val pos = p.currentPosition
        val dur = p.duration
        if (pos > 3_000L) {
            AppPrefs.saveWatchProgress(
                this,
                card = card,
                positionMs = pos,
                durationMs = if (dur > 0) dur else 0L,
                balancerKey = source.sourceKey
            )
        }
    }

    private fun parseHeadersJson(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, obj.optString(k))
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (extractingOverlay.visibility == View.VISIBLE) {
            return super.onKeyDown(keyCode, event)
        }

        val osdVisible = osdContainer.visibility == View.VISIBLE
        if (!osdVisible) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    seekRelative(-15_000L)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    // Rapid repeat jumps +30s to effortlessly skip hardcoded voiceover ads
                    val step = if ((event?.repeatCount ?: 0) > 0) 30_000L else 15_000L
                    seekRelative(step)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    togglePlayPause()
                    showOsd()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> {
                    showOsd()
                    return true
                }
            }
        } else {
            scheduleOsdAutoHide()
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                osdContainer.visibility = View.GONE
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                togglePlayPause()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {
        super.onPause()
        saveCurrentPosition()
        exoPlayer?.pause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        saveCurrentPosition()
        StreamSnifferHelper.destroyWebViewSafely(snifferWebView)
        snifferWebView = null
        exoPlayer?.release()
        exoPlayer = null
        super.onDestroy()
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }
}
