package local.animesources

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder

@OptIn(UnstableApi::class)
class StreamActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private lateinit var surface: PlayerView
    private lateinit var controls: FrameLayout
    private lateinit var transport: LinearLayout
    private lateinit var opening: TransportButton
    private lateinit var audio: Button
    private lateinit var quality: Button
    private lateinit var playPause: TransportButton
    private lateinit var transportHint: TextView
    private lateinit var timeline: SeekBar
    private lateinit var time: TextView
    private lateinit var parameters: TransportButton
    private var dragging = false
    private var displayedQuality = ""
    private lateinit var ref: TitleRef
    private var number = 1
    private var played = false
    private val checkpoints = PlaybackCheckpointGate()
    private var progressVariant = ""
    private var initialPosition = 0L
    private lateinit var resumeGate: PlaybackResumeGate
    private var controllerShown = false
    private var foreground = false
    private val hideControls = Runnable {
        if (player?.isPlaying == true) hideControls()
    }
    private val updateControls = object : Runnable {
        override fun run() {
            updateTimeline()
            handler.postDelayed(this, 1_000)
        }
    }
    private val saveProgress = object : Runnable {
        override fun run() {
            checkpoint()
            LibrarySync.request(this@StreamActivity)
            handler.postDelayed(this, SYNC_INTERVAL_MS)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val title = intent.titleRef()
        val item = publicStream(
            intent.getStringExtra(PAGE_STREAM).orEmpty(), intent.getStringExtra(PAGE_VARIANT).orEmpty(),
            intent.getStringExtra(PAGE_MIME).orEmpty()
        )
        number = intent.getIntExtra(PAGE_EPISODE, 1)
        if (title == null || item == null || number !in 1..10000) {
            finish()
            return
        }
        ref = title
        progressVariant = item.resumeKey
        initialPosition = (state?.getLong(PAGE_POSITION) ?: intent.getLongExtra(PAGE_POSITION, 0)).coerceIn(0, MAX_VIDEO_MS)
        resumeGate = PlaybackResumeGate(initialPosition)
        if (!supportedPlaybackProvider(intent.getStringExtra(PAGE_PROVIDER).orEmpty())) {
            playerResult(PLAYER_FAILED, initialPosition, "provider-removed")
            return
        }
        displayedQuality = intent.getStringExtra(PAGE_QUALITY_LABEL).orEmpty()
        setPlayerView(intent.getStringExtra(PAGE_VOICE).orEmpty(), intent.getBooleanExtra("fileVariants", false))

        val referer = intent.getStringExtra(PAGE_REFERER)
            ?.takeIf { it == CvhPlayback.REFERER ||
                it == "https://animelib.org/" || KodikPlayback.acceptsEmbed(it) }
            ?: ref.url
        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(mapOf("Referer" to referer))
            .setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000)
        intent.getStringExtra(PAGE_AGENT)?.takeIf(String::isNotBlank)?.let(http::setUserAgent)
        player = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .build().also { exo ->
                surface.player = exo
                var startPending = true
                fun restorePosition() {
                    val target = resumeGate.resolve(exo.contentDuration) ?: return
                    initialPosition = target
                    AppDiagnostics.event("player_resume", ref, episode = number,
                        outcome = if (target != resumeGate.savedPosition) "restarted" else "restored",
                        metrics = mapOf("saved" to resumeGate.savedPosition, "position" to target, "duration" to exo.contentDuration))
                    exo.seekTo(target)
                    if (target != resumeGate.savedPosition) Toast.makeText(this@StreamActivity,
                        R.string.resume_outside_duration, Toast.LENGTH_LONG).show()
                }
                exo.addListener(object : Player.Listener {
                    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                        restorePosition()
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.height <= 0 || videoSize.width <= 0) return
                        AppDiagnostics.event("player_video", ref, episode = number,
                            metrics = mapOf("width" to videoSize.width.toLong(), "height" to videoSize.height.toLong()))
                        val display = if (videoSize.width >= 3800) {
                            getString(R.string.quality_4k_size, videoSize.width, videoSize.height)
                        } else getString(R.string.quality_height, videoSize.height)
                        quality.text = getString(R.string.quality_current, display)
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        AppDiagnostics.event("player_playing", ref, episode = number, outcome = if (isPlaying) "playing" else "paused",
                            metrics = mapOf("position" to currentPosition()))
                        playPause.setIcon(
                            if (isPlaying) R.drawable.player_ic_pause_circle_filled
                            else R.drawable.player_ic_play_circle_filled,
                            getString(if (isPlaying) R.string.pause else R.string.play)
                        )
                        if (playPause.hasFocus()) transportHint.text = playPause.contentDescription
                        if (controllerShown) scheduleHide()
                        if (isPlaying && !played) {
                            played = true
                            val voice = intent.getStringExtra(PAGE_VOICE_KEY).orEmpty()
                            PlaybackPreferences(this@StreamActivity).succeeded(ref, voice)
                        } else if (!isPlaying && played) {
                            checkpoint()
                            LibrarySync.request(this@StreamActivity)
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY && startPending) {
                            startPending = false
                            restorePosition()
                            if (foreground) exo.play()
                        }
                        AppDiagnostics.event("player_state", ref, episode = number, metrics = mapOf("state" to playbackState.toLong(), "position" to currentPosition()))
                        if (playbackState == Player.STATE_ENDED) {
                            checkpoint(ended = true)
                            LibrarySync.request(this@StreamActivity)
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        AppDiagnostics.event("player_error", ref, episode = number, outcome = "failed", error = error,
                            metrics = mapOf("code" to error.errorCode.toLong()))
                        if (!isFinishing) playerResult(PLAYER_FAILED, currentPosition(), "native-${error.errorCodeName}")
                    }
                })
                val media = MediaItem.Builder().setUri(item.url).setMimeType(item.mime).build()
                // A seek past the real duration can emit ENDED before the first frame.
                // Prepare at zero; restore only after this stream publishes its duration.
                exo.setMediaItem(media, 0L)
                exo.prepare()
            }
        if (isTv) surface.requestFocus()
        showControls(playPause)
    }

    @Suppress("DEPRECATION")
    private fun setPlayerView(voice: String, fileVariants: Boolean) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val frame = FrameLayout(this)
        surface = PlayerView(this).apply {
            useController = false
            isFocusable = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        }
        frame.addView(surface, FrameLayout.LayoutParams(fill, fill))
        audio = action(getString(R.string.audio)) { playerResult(PLAYER_AUDIO, currentPosition()) }
        quality = action(getString(R.string.quality_current, qualityLabel(displayedQuality))) {
            if (fileVariants) playerResult(PLAYER_QUALITY, currentPosition())
            else tracks(R.string.quality, C.TRACK_TYPE_VIDEO)
        }
        controls = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(0x44000000)
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(26), dp(16), dp(26), dp(16))
            val route = listOf(ref.source.label, intent.getStringExtra(PAGE_PROVIDER).orEmpty())
                .filter(String::isNotBlank).joinToString(" · ")
            addView(column().apply {
                append(label(getString(R.string.player_title, ref.name, number), 18f).apply { maxLines = 2 })
                append(label(route, 11f).apply { setTextColor(MUTED) }, 0)
            }, LinearLayout.LayoutParams(0, wrap, 1f))
            audio.text = voice.ifBlank { getString(R.string.audio) }
            addView(actionRow(audio, quality), LinearLayout.LayoutParams(dp(if (resources.configuration.screenWidthDp < 600) 180 else 310), wrap))
        }
        controls.addView(top, FrameLayout.LayoutParams(fill, wrap, Gravity.TOP))
        transportHint = label("", 14f).apply {
            gravity = Gravity.CENTER
            setTextColor(INK)
            minHeight = dp(28)
            visibility = View.INVISIBLE
            background = surface(0xB0000000.toInt(), 6)
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        playPause = transportAction(R.string.pause, R.drawable.player_ic_pause_circle_filled) {
            togglePlayback()
        }
        opening = transportAction(R.string.skip_opening, R.drawable.player_ic_forward, "90") {
            seekBy(90_000L)
            hideControls()
        }
        val previous = transportAction(R.string.previous_series, R.drawable.player_ic_skip_previous) {
            playerResult(PLAYER_PREVIOUS, currentPosition())
        }.apply {
                isEnabled = intent.getBooleanExtra(PAGE_HAS_PREVIOUS, false)
        }
        val next = transportAction(R.string.next_series, R.drawable.player_ic_skip_next) {
            playerResult(PLAYER_NEXT, currentPosition())
        }.apply {
                isEnabled = intent.getBooleanExtra(PAGE_HAS_NEXT, false)
        }
        val rewind = transportAction(R.string.seek_back, R.drawable.player_ic_rewind, "10") {
            seekBy(-10_000L)
            showControls()
        }
        val forward = transportAction(R.string.seek_forward, R.drawable.player_ic_forward, "10") {
            seekBy(10_000L)
            showControls()
        }
        val compact = resources.configuration.screenWidthDp < 600
        val side = dp(if (isTablet) 56 else if (compact) 36 else 44)
        val center = dp(if (isTablet) 76 else if (compact) 64 else 68)
        val gap = dp(if (compact) 6 else 14)
        transport = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            for (button in listOf(previous, rewind, playPause, forward, next, opening)) {
                val size = if (button === playPause) center else side
                addView(button, LinearLayout.LayoutParams(if (button === opening) dp(if (compact) 90 else 128) else size, size).apply {
                    if (childCount > 0) marginStart = gap
                })
            }
        }
        val centerControls = column().apply {
            gravity = Gravity.CENTER
            addView(transport, LinearLayout.LayoutParams(wrap, wrap))
            addView(transportHint, LinearLayout.LayoutParams(wrap, wrap).apply {
                topMargin = dp(6)
                gravity = Gravity.CENTER
            })
        }
        controls.addView(centerControls, FrameLayout.LayoutParams(fill, wrap, Gravity.CENTER))
        time = label("", 14f)
        timeline = SeekBar(this).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(ACCENT, INK)
            )
            contentDescription = getString(R.string.playback_position)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(view: SeekBar) { dragging = true; handler.removeCallbacks(hideControls) }
                override fun onStopTrackingTouch(view: SeekBar) {
                    dragging = false
                    seekTimeline(view.progress)
                }
                override fun onProgressChanged(view: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser && !dragging) seekTimeline(progress)
                }
            })
        }
        parameters = TransportButton(
            this, getString(R.string.player_settings), R.drawable.player_ic_settings, ""
        ).apply { setOnClickListener { showParameters() } }
        val bottom = column().apply {
            setPadding(dp(20), dp(8), dp(20), dp(12))
            setBackgroundColor(0xB0101216.toInt())
            append(timeline)
            append(LinearLayout(this@StreamActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(time, LinearLayout.LayoutParams(0, wrap, 1f))
                addView(parameters, LinearLayout.LayoutParams(dp(48), dp(48)))
            })
        }
        controls.addView(bottom, FrameLayout.LayoutParams(fill, wrap, Gravity.BOTTOM))
        frame.addView(controls, FrameLayout.LayoutParams(fill, fill))
        frame.setOnClickListener { if (controllerShown) hideControls() else showControls(playPause) }
        if (isTablet) attachTabletGestures()
        setContentView(frame)
    }

    // performClick is dispatched by onSingleTapConfirmed, after ruling out a double tap.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun attachTabletGestures() {
        val gestures = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: android.view.MotionEvent) = true
            override fun onSingleTapConfirmed(event: android.view.MotionEvent): Boolean {
                surface.performClick()
                if (controllerShown) hideControls() else showControls()
                return true
            }
            override fun onDoubleTap(event: android.view.MotionEvent): Boolean {
                seekBy(if (event.x < surface.width / 2f) -10_000L else 10_000L)
                showControls()
                return true
            }
        })
        surface.setOnTouchListener { _, event -> gestures.onTouchEvent(event) }
    }

    private fun transportAction(label: Int, icon: Int, amount: String = "", action: () -> Unit) =
        TransportButton(this, getString(label), icon, amount).apply {
            setOnClickListener { action() }
            setOnFocusChangeListener { _, focused ->
                transportHint.visibility = if (focused) View.VISIBLE else View.INVISIBLE
                if (focused) transportHint.text = contentDescription
            }
        }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::playPause.isInitialized && event.keyCode in listOf(
                KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            )) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY -> player?.play()
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> player?.pause()
                    else -> togglePlayback()
                }
                showControls(playPause)
            }
            return true
        }
        if (isTv && ::surface.isInitialized) {
            val horizontal = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
            if (!controllerShown && horizontal) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    seekBy(if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10_000L else 10_000L)
                }
                return true
            }
            if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
            if (event.keyCode == KeyEvent.KEYCODE_MENU) { showControls(parameters); showParameters(); return true }
            if (event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) scheduleHide()
            if (!controllerShown && event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) {
                showControls(if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) audio else playPause)
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                when {
                    audio.hasFocus() || quality.hasFocus() -> playPause.requestFocus()
                    transport.hasFocus() -> timeline.requestFocus()
                    timeline.hasFocus() -> parameters.requestFocus()
                    else -> return super.dispatchKeyEvent(event)
                }
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                when {
                    parameters.hasFocus() -> timeline.requestFocus()
                    timeline.hasFocus() -> playPause.requestFocus()
                    transport.hasFocus() -> audio.requestFocus()
                    else -> return super.dispatchKeyEvent(event)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun togglePlayback() {
        player?.let { exo -> if (exo.isPlaying) exo.pause() else exo.play() }
        showControls(playPause)
    }

    @Suppress("DEPRECATION")
    @Deprecated("Android TV uses the hardware Back key.")
    override fun onBackPressed() {
        if (::surface.isInitialized && controllerShown) hideControls()
        else super.onBackPressed()
    }

    private fun showControls(focus: View? = null) {
        controllerShown = true
        controls.visibility = View.VISIBLE
        updateTimeline()
        if (isTv) focus?.requestFocus()
        scheduleHide()
    }

    private fun hideControls() {
        handler.removeCallbacks(hideControls)
        if (isTv) surface.requestFocus()
        controls.visibility = View.GONE
        controllerShown = false
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideControls)
        handler.postDelayed(hideControls, 3_000)
    }

    private fun updateTimeline() {
        val exo = player ?: return
        if (!controllerShown) return
        val duration = exo.duration.coerceAtLeast(0)
        timeline.isEnabled = duration > 0 && exo.isCurrentMediaItemSeekable
        if (!dragging) timeline.progress = if (duration > 0) (exo.currentPosition * 1000 / duration).toInt() else 0
        time.text = getString(R.string.playback_time, positionLabel(exo.currentPosition), positionLabel(duration))
    }

    private fun seekTimeline(progress: Int) {
        val exo = player ?: return
        if (exo.duration > 0 && exo.isCurrentMediaItemSeekable) exo.seekTo(exo.duration * progress / 1000)
        showControls()
    }

    private fun showParameters() {
        handler.removeCallbacks(hideControls)
        val items = intArrayOf(R.string.subtitles, R.string.audio_track, R.string.playback_speed)
        AlertDialog.Builder(this).setTitle(R.string.player_settings)
            .setItems(items.map(::getString).toTypedArray()) { _, index ->
                when (index) {
                    0 -> tracks(R.string.subtitles, C.TRACK_TYPE_TEXT)
                    1 -> tracks(R.string.audio_track, C.TRACK_TYPE_AUDIO)
                    2 -> {
                        val speeds = floatArrayOf(0.75f, 1f, 1.25f, 1.5f, 2f)
                        AlertDialog.Builder(this).setTitle(R.string.playback_speed)
                            .setItems(speeds.map { "${it}×" }.toTypedArray()) { _, which ->
                                player?.setPlaybackSpeed(speeds[which])
                            }.setOnDismissListener { showControls(parameters) }.show()
                    }
                }
            }.setOnDismissListener { scheduleHide() }.show()
    }

    private fun seekBy(delta: Long) {
        val exo = player ?: return
        if (!exo.isCurrentMediaItemSeekable) return
        val from = exo.currentPosition
        val to = seekPosition(from, delta, exo.duration)
        Log.d("AnimePlayback", "seek episode=$number delta=$delta from=$from to=$to")
        exo.seekTo(to)
    }

    private fun tracks(label: Int, type: Int) {
        val exo = player ?: return
        if (exo.currentTracks.groups.none { it.type == type && it.isSupported }) {
            Toast.makeText(this, R.string.tracks_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        TrackSelectionDialogBuilder(this, getString(label), exo, type).build().show()
    }

    private fun currentPosition(): Long = player?.contentPosition?.takeIf { played && !resumeGate.pending && it >= 0 } ?: initialPosition

    private fun checkpoint(ended: Boolean = false) {
        val exo = player ?: return
        if (!played || resumeGate.pending) return
        if (!checkpoints.changed(exo.contentPosition, exo.contentDuration, ended)) return
        LibraryStore.get(this).checkpoint(
            ref, number, ref.url, exo.contentPosition, exo.contentDuration, ended, progressVariant
        )
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (::timeline.isInitialized) updateControls.run()
        if (player != null) handler.postDelayed(saveProgress, SYNC_INTERVAL_MS)
    }

    override fun onPause() {
        foreground = false
        handler.removeCallbacks(saveProgress)
        handler.removeCallbacks(updateControls)
        handler.removeCallbacks(hideControls)
        checkpoint()
        player?.pause()
        LibrarySync.request(this)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(PAGE_POSITION, currentPosition())
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}

private class TransportButton(context: Context, description: String, icon: Int, amount: String) : FrameLayout(context) {
    private val image = ImageView(context).apply {
        setImageResource(icon)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = context.isTv
        isClickable = true
        contentDescription = description
        val inset = context.dp(6)
        setPadding(inset, inset, inset, inset)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xD01C2026.toInt())
                setStroke(context.dp(2), ACCENT)
            })
            addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x60FFFFFF)
            })
            addState(intArrayOf(), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xB0101216.toInt()); setStroke(context.dp(1), 0x40FFFFFF) })
        }
        val openingLabel = amount == "90"
        val iconSize = if (amount.isEmpty() && icon in intArrayOf(R.drawable.player_ic_play_circle_filled, R.drawable.player_ic_pause_circle_filled)) fill else context.dp(24)
        addView(image, LayoutParams(iconSize, if (iconSize == fill) fill else context.dp(24),
            if (openingLabel) Gravity.START or Gravity.CENTER_VERTICAL else if (amount.isNotEmpty()) Gravity.TOP or Gravity.CENTER_HORIZONTAL else Gravity.CENTER))
        if (openingLabel) {
            background = context.focusBackground(0xD0101216.toInt())
        }
        if (amount.isNotEmpty()) {
            addView(TextView(context).apply {
                text = if (openingLabel) "Опенинг +90" else amount
                textSize = 11f
                gravity = if (openingLabel) Gravity.END or Gravity.CENTER_VERTICAL else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                setTextColor(INK)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setPadding(0, context.dp(3), 0, 0)
            }, LayoutParams(fill, fill))
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.3f
    }

    fun setIcon(icon: Int, description: String) {
        image.setImageResource(icon)
        contentDescription = description
    }
}
