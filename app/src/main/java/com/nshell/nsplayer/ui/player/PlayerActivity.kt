package com.nshell.nsplayer.ui.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.Rational
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.nshell.nsplayer.data.cache.ActivityListStore
import com.nshell.nsplayer.data.recent.RecentPlaybackStore
import com.nshell.nsplayer.data.settings.SettingsRepository
import com.nshell.nsplayer.ui.base.BaseActivity
import com.nshell.nsplayer.ui.base.themeColor
import com.nshell.nsplayer.R
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import androidx.media3.ui.PlayerView
import java.util.Locale

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerActivity : BaseActivity() {
    private lateinit var playerView: PlayerView
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var playbackIntents: PlaybackIntents? = null
    private var postedNotification: PlaybackNotificationState? = null
    private lateinit var overlayContainer: View
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var playPauseButton: ImageButton
    private lateinit var prevButton: ImageButton
    private lateinit var nextButton: ImageButton
    private lateinit var rotateButton: ImageButton
    private lateinit var pipButton: ImageButton
    private lateinit var seekBar: SeekBar
    private lateinit var positionText: TextView
    private lateinit var durationText: TextView
    private lateinit var titleText: TextView
    private lateinit var gestureText: TextView
    private lateinit var subtitleButton: ImageButton
    private lateinit var speedButton: TextView
    private lateinit var repeatButton: ImageButton
    private lateinit var shuffleButton: ImageButton
    private lateinit var resumeButton: TextView
    private lateinit var loadingSpinner: View
    private lateinit var errorText: TextView

    private val uiHandler = Handler(Looper.getMainLooper())
    private val seekController = SeekController { android.os.SystemClock.elapsedRealtime() }
    private var previewFramePosted = false
    private val previewFrame = Runnable {
        previewFramePosted = false
        val activePlayer = player ?: return@Runnable
        if (!activePlayer.isScrubbingModeEnabled) return@Runnable
        val target = seekController.takePreviewTarget(activePlayer.toPlaybackSnapshot()) ?: return@Runnable
        activePlayer.seekTo(target)
    }
    private lateinit var subtitleCoordinator: SubtitleCoordinator
    private var subtitleRefreshPending = false
    private var subtitleRefreshPosted = false
    private val refreshSubtitle = Runnable {
        subtitleRefreshPosted = false
        refreshCurrentSubtitle()
    }
    private var progressPosted = false
    private val progressUpdater = Runnable {
        progressPosted = false
        syncProgress()
    }
    private val checkPendingSeek = Runnable {
        val activePlayer = player ?: return@Runnable
        if (!seekController.isSeeking()) return@Runnable
        seekController.onPlayerProgress(activePlayer.toPlaybackSnapshot())
        updatePlaybackUi()
    }
    private var isOverlayHiding = false
    private val hideOverlayRunnable = Runnable { hideOverlay(animate = false) }
    private val hideGestureTextRunnable = Runnable { gestureText.visibility = View.GONE }
    private val hideResumeButtonRunnable = Runnable { resumeButton.visibility = View.GONE }
    private val showLoadingSpinnerRunnable = Runnable {
        pendingLoadingSpinner = false
        loadingSpinner.visibility = View.VISIBLE
    }

    private lateinit var gestureDetector: GestureDetector
    private var swipeThresholdPx = 0f
    private var swipeTarget: View? = null
    private var swipePointerId = MotionEvent.INVALID_POINTER_ID
    private var swipeMode = SwipeMode.NONE
    private var startX = 0f
    private var startY = 0f
    private var adjustLeftSide = false
    private var startBrightness = -1f
    private var startVolume = 0
    private var swipeSeekStartPositionMs = 0L
    private var swipeMsPerPixel = 0.0
    private var maxVolume = 0
    private var audioManager: AudioManager? = null
    private lateinit var videoUri: Uri
    private var playlistEntries: List<PlaylistEntry> = emptyList()
    private var playlistIndex: Int = 0
    private var userOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    private val subtitlePreferences by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val recentPlaybackStore by lazy { RecentPlaybackStore(this) }
    private val settingsRepository by lazy { SettingsRepository(this) }
    private var autoPipEnabled = false
    private var supportsPictureInPicture = false
    private var subtitleEnabled = false
    private var preferredSubtitleLanguage: String? = null
    private var preferredSubtitleEncoding = ENCODING_UTF8
    private var selectedSubtitle: SubtitleSource? = null
    private var subtitleSelectionMode = SubtitleSelectionMode.AUTO
    private var subtitleCandidates: List<SubtitleSource> = emptyList()
    private var subtitleDialogSelectValue: TextView? = null
    private var subtitleDialogEnableSwitch: SwitchCompat? = null
    private var updatingSubtitleDialog = false
    private var subtitleSelectionRevision = 0L
    private var playbackSpeed = 1.0f
    private var repeatMode = Player.REPEAT_MODE_OFF
    private var shuffleEnabled = false
    private var pendingResumePrompt: Uri? = null
    private var resumeAnchorMs = 0L
    private var recordStartWhenReady = false
    private var currentDurationMs = 0L
    private var stoppedPlayback: StoppedPlayback? = null
    private var pendingLoadingSpinner = false
    private var playbackSessionId = 1L
    private var replacingSubtitleItem = false
    private var renderedPlaybackAction: PlaybackAction? = null
    private var renderedPositionSeconds = Long.MIN_VALUE
    private var renderedDurationSeconds = Long.MIN_VALUE

    private val subtitlePickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) {
                return@registerForActivityResult
            }
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Ignore if persistable permission is not granted.
            }
            val selectionRevision = ++subtitleSelectionRevision
            cancelSubtitleRefresh()
            val targetVideo = videoUri
            // A document URI can end in an opaque ID. Only attach immediately
            // when its last segment actually identifies a subtitle format.
            val provisionalName = uri.lastPathSegment
                ?.substringAfterLast('/')
                ?.substringAfterLast(':')
                ?: getString(R.string.subtitle_settings)
            val provisionalExtension = provisionalName.substringAfterLast('.', "")
                .lowercase(Locale.US)
            val hasKnownFormat = provisionalExtension in setOf("srt", "sub", "vtt", "ass", "ssa")
            val provisional = SubtitleSource(
                uri,
                provisionalName,
                SubtitleRepository.mimeTypeForName(provisionalName),
                provisionalName.substringAfterLast('.', "")
            )
            if (hasKnownFormat) {
                selectedSubtitle = provisional
                subtitleSelectionMode = SubtitleSelectionMode.MANUAL
                subtitleEnabled = true
                persistSubtitleEnabled()
                subtitleDialogSelectValue?.text = provisional.label
                updateSubtitleDialogEnabled(true)
                applySubtitleSelection(provisional)
            } else {
                subtitleEnabled = true
                persistSubtitleEnabled()
                updateSubtitleDialogEnabled(true)
                subtitleDialogSelectValue?.text = getString(R.string.status_loading)
            }
            subtitleCoordinator.resolveSource(uri, provisionalName) { source ->
                if (videoUri != targetVideo || selectionRevision != subtitleSelectionRevision) {
                    return@resolveSource
                }
                if (hasKnownFormat && selectedSubtitle?.uri != uri) return@resolveSource
                subtitleDialogSelectValue?.text = source.label
                if (!hasKnownFormat || selectedSubtitle?.mimeType != source.mimeType) {
                    subtitleSelectionMode = SubtitleSelectionMode.MANUAL
                    subtitleEnabled = true
                    persistSubtitleEnabled()
                    updateSubtitleDialogEnabled(true)
                    applySubtitleSelection(source)
                } else {
                    selectedSubtitle = source
                    persistSubtitleSelection(source)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        subtitleCoordinator = SubtitleCoordinator(this)
        setContentView(R.layout.activity_player)

        supportActionBar?.hide()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemUi()
        createPlaybackNotificationChannel()

        playerView = findViewById(R.id.playerView)
        overlayContainer = findViewById(R.id.overlayContainer)
        topBar = findViewById(R.id.topBar)
        bottomBar = findViewById(R.id.bottomBar)
        playPauseButton = findViewById(R.id.playPauseButton)
        prevButton = findViewById(R.id.prevButton)
        nextButton = findViewById(R.id.nextButton)
        rotateButton = findViewById(R.id.rotateButton)
        pipButton = findViewById(R.id.pipButton)
        seekBar = findViewById(R.id.seekBar)
        positionText = findViewById(R.id.positionText)
        durationText = findViewById(R.id.durationText)
        titleText = findViewById(R.id.titleText)
        gestureText = findViewById(R.id.gestureText)
        subtitleButton = findViewById(R.id.subtitleButton)
        speedButton = findViewById(R.id.speedButton)
        repeatButton = findViewById(R.id.repeatButton)
        shuffleButton = findViewById(R.id.shuffleButton)
        resumeButton = findViewById(R.id.resumeButton)
        loadingSpinner = findViewById(R.id.loadingSpinner)
        errorText = findViewById(R.id.errorText)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager?
        if (audioManager != null) {
            maxVolume = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
        }
        supportsPictureInPicture =
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

        swipeThresholdPx = resources.displayMetrics.density * 8f
        gestureDetector = GestureDetector(this, GestureListener())

        playPauseButton.setOnClickListener { togglePlayback() }
        prevButton.setOnClickListener { playPrevious() }
        nextButton.setOnClickListener { playNext() }
        rotateButton.setOnClickListener { toggleOrientation() }
        pipButton.setOnClickListener { enterPipMode() }
        subtitleButton.setOnClickListener { showSubtitleSettingsDialog() }
        speedButton.setOnClickListener { showSpeedDialog() }
        repeatButton.setOnClickListener { toggleRepeatMode() }
        shuffleButton.setOnClickListener { toggleShuffleMode() }
        resumeButton.setOnClickListener { restartFromBeginning() }

        // A second finger on the bar must not take over a swipe already in progress.
        var ignoreBarTouch = false
        seekBar.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                ignoreBarTouch = swipeTarget != null
            }
            if (ignoreBarTouch) return@setOnTouchListener true
            // Android calls onStopTrackingTouch for both UP and CANCEL.
            if (event.actionMasked == MotionEvent.ACTION_CANCEL && player?.isScrubbingModeEnabled == true) {
                finishTouchPreview(canceled = true)
                showOverlay()
            }
            false
        }
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            private var trackingTouch = false

            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val activePlayer = player ?: return
                if (!trackingTouch) {
                    // Keyboard and accessibility changes have no touch callbacks.
                    requestSeek(progress.toLong(), SeekSource.SEEK_BAR)
                    return
                }
                updateTouchPreview(activePlayer, progress.toLong())
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                trackingTouch = true
                val trackWidthPx = (bar.width - bar.paddingLeft - bar.paddingRight).coerceAtLeast(1)
                startTouchPreview(SeekSource.SEEK_BAR, trackWidthPx)
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                trackingTouch = false
                if (player?.isScrubbingModeEnabled != true) return
                finishTouchPreview(canceled = false)
                showOverlay()
            }
        })

        val root = findViewById<View>(R.id.playerRoot)
        val touchListener = View.OnTouchListener { v, event ->
            // Decide ownership only on DOWN. The finger may finish over the controls.
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                if (isTouchOnControls(event) || player?.isScrubbingModeEnabled == true) {
                    return@OnTouchListener false
                }
                swipeTarget = v
            }
            if (swipeTarget !== v) return@OnTouchListener false
            gestureDetector.onTouchEvent(event)
            handleSwipeAdjustments(event, v.width, v.height)
            true
        }
        root.setOnTouchListener(touchListener)
        playerView.setOnTouchListener(touchListener)
        overlayContainer.setOnTouchListener(touchListener)

        if (savedInstanceState != null) {
            userOrientation = savedInstanceState.getInt(
                STATE_USER_ORIENTATION,
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            )
        }

        if (!loadPlaylistFromIntent(intent)) {
            finish()
            return
        }
        if (savedInstanceState != null) {
            playlistIndex = savedInstanceState.getInt(STATE_PLAYLIST_INDEX, playlistIndex)
                .coerceIn(0, playlistEntries.lastIndex)
            videoUri = playlistEntries[playlistIndex].uri
        }
        titleText.text = playlistEntries.getOrNull(playlistIndex)?.title ?: titleText.text
        requestExternalVideoTitle()
        loadSubtitlePreferences()
        loadPlaybackOptions()
        loadPlaybackSpeed()
        requestNearbySubtitleCandidates()
        updateSubtitleButtonState()
        updateRepeatButton()
        updateShuffleButton()
        updateNavigationButtons()
        updateSpeedButtonLabel()
        refreshPipSettings()
        if (userOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            requestedOrientation = userOrientation
        }
    }

    override fun onStart() {
        super.onStart()
        initializePlayer()
        updatePictureInPictureParams()
        showOverlay()
    }

    override fun onResume() {
        super.onResume()
        refreshPipSettings()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (autoPipEnabled && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            enterPipMode()
        }
    }

    override fun onStop() {
        super.onStop()
        cancelSubtitleRefresh()
        player?.let { activePlayer ->
            val position = saveCurrentPlayback(activePlayer)
            stoppedPlayback = StoppedPlayback(
                positionMs = position,
                playWhenReady = activePlayer.playWhenReady && activePlayer.playbackState != Player.STATE_ENDED,
                resumeAnchorMs = resumeAnchorMs
            )
        }
        dismissResumePrompt()
        cancelSeeking()
        stopProgressUpdates()
        uiHandler.removeCallbacks(hideOverlayRunnable)
        overlayContainer.animate().cancel()
        uiHandler.removeCallbacks(hideGestureTextRunnable)
        uiHandler.removeCallbacks(showLoadingSpinnerRunnable)
        pendingLoadingSpinner = false
        loadingSpinner.visibility = View.GONE
        releasePlayer()
    }

    override fun onDestroy() {
        subtitleCoordinator.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_USER_ORIENTATION, userOrientation)
        outState.putInt(STATE_PLAYLIST_INDEX, playlistIndex)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemUi()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            if (swipeMode == SwipeMode.HORIZONTAL || player?.isScrubbingModeEnabled == true) {
                finishTouchPreview(canceled = false)
            }
            resetSwipe()
            hideOverlay(animate = false)
            resumeButton.visibility = View.GONE
        } else {
            player?.let { applyAutoOrientation(it.videoSize) }
            showOverlay()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val notificationControl = try {
            if (intent.getBooleanExtra(EXTRA_OPENED_FROM_NOTIFICATION, false)) {
                intent.getStringExtra(EXTRA_MEDIA_CONTROL).orEmpty()
            } else {
                null
            }
        } catch (error: RuntimeException) {
            Log.w("PlayerActivity", "Failed to read playback intent", error)
            return
        }
        if (notificationControl != null) {
            when (notificationControl) {
                MEDIA_CONTROL_PLAY_PAUSE -> togglePlayback()
                MEDIA_CONTROL_PREVIOUS -> playPrevious()
                MEDIA_CONTROL_NEXT -> playNext()
            }
            return
        }
        handlePlaybackIntent(intent)
    }

    private fun initializePlayer() {
        if (player != null || playlistEntries.isEmpty()) {
            return
        }
        player = ExoPlayer.Builder(this)
            .setLoadControl(createPlaybackLoadControl())
            .setSeekParameters(SeekParameters.CLOSEST_SYNC)
            .build()
        mediaSession = player?.let { activePlayer ->
            MediaSession.Builder(this, activePlayer)
                .setSessionActivity(createPlaybackIntents().open)
                .build()
        }
        playerView.player = player
        player?.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                val activePlayer = this@PlayerActivity.player ?: return
                if (player !== activePlayer) return
                if (events.contains(Player.EVENT_TIMELINE_CHANGED) || recordStartWhenReady) {
                    activePlayer.duration.takeIf { it > 0L }?.let { currentDurationMs = it }
                }
                if (recordStartWhenReady && player.playbackState == Player.STATE_READY &&
                    !activePlayer.isScrubbingModeEnabled
                ) {
                    recordStartWhenReady = false
                    recordRecentPlayback(videoUri, titleText.text.toString(), player.currentPosition, currentDurationMs)
                    maybeShowResumePrompt()
                }
                // While buffering, playWhenReady can change without isPlaying changing.
                val controlsChanged = events.containsAny(
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED,
                    Player.EVENT_PLAYER_ERROR,
                    Player.EVENT_MEDIA_ITEM_TRANSITION
                )
                if (controlsChanged) updatePlaybackControls()
                val progressChanged = events.containsAny(
                    Player.EVENT_POSITION_DISCONTINUITY,
                    Player.EVENT_IS_PLAYING_CHANGED
                )
                if (controlsChanged || progressChanged) {
                    updatePlaybackUi()
                } else if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_AVAILABLE_COMMANDS_CHANGED)) {
                    syncProgress()
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                val activePlayer = player ?: return
                if (state == Player.STATE_ENDED && seekController.isSeeking()) {
                    seekController.cancel()
                }
                if (seekController.isSeeking()) {
                    seekController.onPlayerProgress(activePlayer.toPlaybackSnapshot())
                }
                if (state == Player.STATE_ENDED && !activePlayer.isScrubbingModeEnabled && !replacingSubtitleItem) {
                    markCompleted()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                val activePlayer = player ?: return
                if (replacingSubtitleItem || reason != Player.DISCONTINUITY_REASON_SEEK) return
                if (oldPosition.mediaItemIndex != newPosition.mediaItemIndex) {
                    // The player's getters already refer to the destination at this point.
                    saveDepartingItem(oldPosition)
                    return
                }
                if (seekController.isSeeking()) {
                    seekController.onPositionDiscontinuity(activePlayer.toPlaybackSnapshot())
                }
            }

            override fun onRenderedFirstFrame() {
                val activePlayer = player ?: return
                if (!seekController.isSeeking()) return
                seekController.onPlayerProgress(activePlayer.toPlaybackSnapshot())
                if (!seekController.isSeeking()) updatePlaybackUi()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                applyAutoOrientation(videoSize)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (replacingSubtitleItem) {
                    return
                }
                cancelSubtitleRefresh()
                val activePlayer = player ?: return
                if (activePlayer.isScrubbingModeEnabled || swipeTarget != null) cancelSeeking()
                val index = activePlayer.currentMediaItemIndex
                if (index < 0 || index >= playlistEntries.size) {
                    return
                }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
                ) {
                    markCompleted()
                }
                seekController.onPlayerProgress(activePlayer.toPlaybackSnapshot())
                playlistIndex = index
                val entry = playlistEntries[index]
                currentDurationMs = activePlayer.duration.coerceAtLeast(0L)
                recordStartWhenReady = true
                resumeAnchorMs = if (pendingResumePrompt == entry.uri) {
                    subtitlePreferences.getLong(resumePositionKey(entry.uri), 0L)
                } else {
                    dismissResumePrompt()
                    0L
                }
                if (entry.uri != videoUri) {
                    subtitleSelectionRevision++
                    videoUri = entry.uri
                    titleText.text = entry.title
                    selectedSubtitle = null
                    subtitleCandidates = subtitleCoordinator.candidatesFor(videoUri)
                    loadSubtitlePreferences()
                    autoSelectSubtitleIfAvailable()
                    applySubtitleEnabled(subtitleEnabled)
                }
                requestSubtitleRefresh()
                requestNearbySubtitleCandidates()
                updateNavigationButtons()
            }

            override fun onPlayerErrorChanged(error: PlaybackException?) {
                if (error != null) {
                    cancelSubtitleRefresh()
                    cancelSeeking()
                }
            }
        })

        val stopped = stoppedPlayback
        stoppedPlayback = null
        val resumePosition = stopped?.positionMs ?: resolveResumePosition(videoUri)
        val items = buildMediaItems()
        val startIndex = playlistIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        player?.setMediaItems(items, startIndex, resumePosition)
        if (stopped != null) resumeAnchorMs = stopped.resumeAnchorMs
        player?.prepare()
        applySubtitleEnabled(subtitleEnabled)
        applyPlaybackOptions()
        applyPlaybackSpeed()
        player?.playWhenReady = stopped?.playWhenReady ?: true
        updateNavigationButtons()
        updatePictureInPictureParams()
    }

    private fun handlePlaybackIntent(newIntent: Intent) {
        if (!::titleText.isInitialized) {
            setIntent(newIntent)
            return
        }
        if (::videoUri.isInitialized) {
            player?.let { saveCurrentPlayback(it) }
        }
        if (!loadPlaylistFromIntent(newIntent)) {
            return
        }
        setIntent(newIntent)
        cancelSubtitleRefresh()
        subtitleSelectionRevision++
        titleText.text = playlistEntries.getOrNull(playlistIndex)?.title ?: titleText.text
        stoppedPlayback = null
        subtitleCoordinator.clearPrepared()
        subtitleCoordinator.resetDiscovery()
        selectedSubtitle = null
        loadSubtitlePreferences()
        loadPlaybackOptions()
        loadPlaybackSpeed()
        subtitleCandidates = emptyList()
        requestExternalVideoTitle()
        requestNearbySubtitleCandidates()
        updateSubtitleButtonState()
        updateRepeatButton()
        updateShuffleButton()
        updateNavigationButtons()
        updateSpeedButtonLabel()

        val activePlayer = player ?: return
        playbackSessionId++
        mediaSession?.setSessionActivity(createPlaybackIntents().open)
        cancelSeeking()
        val resumePosition = resolveResumePosition(videoUri)
        val items = buildMediaItems()
        val startIndex = playlistIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        activePlayer.setMediaItems(items, startIndex, resumePosition)
        activePlayer.prepare()
        applySubtitleEnabled(subtitleEnabled)
        applyPlaybackOptions()
        applyPlaybackSpeed()
        activePlayer.play()
        updatePictureInPictureParams()
    }

    private fun refreshPipSettings() {
        autoPipEnabled = settingsRepository.loadAutoPipEnabled()
        pipButton.visibility = if (supportsPictureInPicture) View.VISIBLE else View.GONE
        pipButton.isEnabled = supportsPictureInPicture
        val pipColor = if (autoPipEnabled) {
            themeColor(com.google.android.material.R.attr.colorPrimary)
        } else {
            getColor(android.R.color.white)
        }
        pipButton.setColorFilter(pipColor)
        updatePictureInPictureParams()
    }

    private fun updatePictureInPictureParams() {
        if (!supportsPictureInPicture || isFinishing || isDestroyed) {
            return
        }
        try {
            setPictureInPictureParams(createPictureInPictureParams())
        } catch (error: RuntimeException) {
            Log.w("PlayerActivity", "Could not update picture-in-picture parameters", error)
        }
    }

    private fun createPictureInPictureParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        if (playerView.width > 0 && playerView.height > 0) {
            val aspectRatio = Rational(playerView.width, playerView.height)
            // Android only accepts PiP aspect ratios between 1:2.39 and 2.39:1.
            builder.setAspectRatio(aspectRatio.coerceIn(Rational(100, 239), Rational(239, 100)))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoPipEnabled)
        }
        return builder.build()
    }

    private fun enterPipMode(): Boolean {
        if (!supportsPictureInPicture || isInPictureInPictureMode || isFinishing || isDestroyed) {
            return false
        }
        if (player == null) {
            return false
        }
        updatePictureInPictureParams()
        return runCatching {
            enterPictureInPictureMode(createPictureInPictureParams())
        }.getOrDefault(false)
    }

    private fun releasePlayer() {
        cancelPlaybackNotification()
        playerView.player = null
        mediaSession?.release()
        mediaSession = null
        playbackIntents = null
        player?.release()
        player = null
    }

    private fun createPlaybackNotificationChannel() {
        val channel = NotificationChannel(
            PLAYBACK_NOTIFICATION_CHANNEL_ID,
            getString(R.string.playback_notification_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.setShowBadge(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun updatePlaybackControls() {
        val activePlayer = player ?: return
        val action = activePlayer.playbackAction()
        // Preview seeks change buffering state repeatedly without changing the button.
        if (activePlayer.isScrubbingModeEnabled && renderedPlaybackAction == action) return
        if (renderedPlaybackAction != action) {
            renderedPlaybackAction = action
            playPauseButton.setImageResource(action.icon)
            playPauseButton.contentDescription = getString(action.label)
        }
        val activeSession = mediaSession ?: return
        val intents = playbackIntents ?: return
        val title = playlistEntries.getOrNull(playlistIndex)?.title
            ?.takeIf { it.isNotBlank() }
            ?: titleText.text?.toString()?.takeIf { it.isNotBlank() }
            ?: getString(R.string.app_name)
        val stateText = when (action) {
            PlaybackAction.RETRY -> R.string.playback_error
            PlaybackAction.REPLAY -> R.string.playback_ended
            PlaybackAction.PLAY -> R.string.playback_notification_paused
            PlaybackAction.PAUSE -> if (activePlayer.playbackState == Player.STATE_BUFFERING) {
                R.string.status_loading
            } else {
                R.string.playback_notification_playing
            }
        }
        val state = PlaybackNotificationState(playlistIndex, title, action, stateText)
        if (state == postedNotification) return
        val notification = NotificationCompat.Builder(this, PLAYBACK_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_video)
            .setContentTitle(title)
            .setContentText(getString(stateText))
            .setContentIntent(intents.open)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(action == PlaybackAction.PAUSE)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(
                R.drawable.ic_prev,
                getString(R.string.playback_previous),
                intents.previous
            )
            .addAction(
                action.icon,
                getString(action.label),
                intents.toggle
            )
            .addAction(
                R.drawable.ic_next,
                getString(R.string.playback_next),
                intents.next
            )
            .setStyle(
                MediaStyleNotificationHelper.MediaStyle(activeSession)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
        try {
            NotificationManagerCompat.from(this).notify(PLAYBACK_NOTIFICATION_ID, notification)
            postedNotification = state
        } catch (_: SecurityException) {
            // Notification permission can change while the player is active.
        }
    }

    private data class PlaybackNotificationState(
        val itemIndex: Int,
        val title: String,
        val action: PlaybackAction,
        val stateText: Int
    )

    private data class PlaybackIntents(
        val open: PendingIntent,
        val previous: PendingIntent,
        val toggle: PendingIntent,
        val next: PendingIntent
    )

    // The launch intent references the playlist snapshot. Refresh it only when its owner changes.
    private fun createPlaybackIntents(): PlaybackIntents {
        postedNotification = null
        return PlaybackIntents(
            open = createPlayerPendingIntent(),
            previous = createPlayerPendingIntent(1, MEDIA_CONTROL_PREVIOUS),
            toggle = createPlayerPendingIntent(2, MEDIA_CONTROL_PLAY_PAUSE),
            next = createPlayerPendingIntent(3, MEDIA_CONTROL_NEXT)
        ).also { playbackIntents = it }
    }

    private fun createPlayerPendingIntent(
        requestCode: Int = 0,
        mediaControl: String? = null
    ): PendingIntent {
        val openPlayerIntent = Intent(intent).apply {
            setClass(this@PlayerActivity, PlayerActivity::class.java)
            // Keep only the data needed to restore playback in the notification.
            replaceExtras(Bundle())
            val playlistId = this@PlayerActivity.intent.getStringExtra(EXTRA_PLAYLIST_ID)
            if (playlistId != null) {
                putExtra(EXTRA_PLAYLIST_ID, playlistId)
                putExtra(EXTRA_PLAYLIST_INDEX, playlistIndex)
            } else {
                playlistEntries.getOrNull(playlistIndex)?.let { entry ->
                    putExtra(EXTRA_URI, entry.uri.toString())
                    putExtra(EXTRA_TITLE, entry.title)
                }
            }
            putExtra(EXTRA_OPENED_FROM_NOTIFICATION, true)
            if (mediaControl != null) {
                putExtra(EXTRA_MEDIA_CONTROL, mediaControl)
            }
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            this,
            requestCode,
            openPlayerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelPlaybackNotification() {
        postedNotification = null
        NotificationManagerCompat.from(this).cancel(PLAYBACK_NOTIFICATION_ID)
    }

    private enum class PlaybackAction(val icon: Int, val label: Int) {
        PLAY(R.drawable.ic_play, R.string.playback_notification_play),
        PAUSE(R.drawable.ic_pause, R.string.playback_notification_pause),
        REPLAY(R.drawable.ic_play, R.string.playback_replay),
        RETRY(R.drawable.ic_play, R.string.playback_retry)
    }

    private fun Player.playbackAction(): PlaybackAction = when {
        !Util.shouldShowPlayButton(this) -> PlaybackAction.PAUSE
        playbackState == Player.STATE_ENDED -> PlaybackAction.REPLAY
        playerError != null -> PlaybackAction.RETRY
        else -> PlaybackAction.PLAY
    }

    private fun togglePlayback(showFeedback: Boolean = false) {
        val activePlayer = player ?: return
        val action = activePlayer.playbackAction()
        if (!Util.handlePlayPauseButtonAction(activePlayer)) return
        if (showFeedback) showGestureText(getString(action.label))
        showOverlay()
    }

    private fun playPrevious() {
        player?.let { navigateToItem(it, it.previousMediaItemIndex) }
    }

    private fun playNext() {
        player?.let { navigateToItem(it, it.nextMediaItemIndex) }
    }

    private fun navigateToItem(activePlayer: ExoPlayer, index: Int) {
        val entry = playlistEntries.getOrNull(index) ?: return
        if (index == activePlayer.currentMediaItemIndex) return
        val startMs = resolveResumePosition(entry.uri)
        activePlayer.setSeekParameters(SeekParameters.EXACT)
        activePlayer.seekTo(index, startMs)
        showOverlay()
    }

    private fun updateNavigationButtons() {
        val hasPlaylist = playlistEntries.size > 1
        if (!hasPlaylist) {
            prevButton.isEnabled = false
            nextButton.isEnabled = false
            prevButton.alpha = 0.4f
            nextButton.alpha = 0.4f
            return
        }
        val canWrap = repeatMode == Player.REPEAT_MODE_ALL
        val hasPrev = canWrap ||
            (player?.hasPreviousMediaItem() ?: (playlistIndex > 0))
        val hasNext = canWrap ||
            (player?.hasNextMediaItem() ?: (playlistIndex < playlistEntries.lastIndex))
        prevButton.isEnabled = hasPrev
        nextButton.isEnabled = hasNext
        prevButton.alpha = if (hasPrev) 1f else 0.4f
        nextButton.alpha = if (hasNext) 1f else 0.4f
    }

    private fun stopProgressUpdates() {
        if (!progressPosted) return
        uiHandler.removeCallbacks(progressUpdater)
        progressPosted = false
    }

    private fun syncProgress() {
        val activePlayer = player ?: return
        if (isOverlayHiding || overlayContainer.visibility != View.VISIBLE || isInPictureInPictureMode) {
            stopProgressUpdates()
            return
        }
        val seeking = activePlayer.isScrubbingModeEnabled || seekController.isSeeking()
        val position = if (seeking) {
            seekController.interactivePosition(activePlayer.toPlaybackSnapshot())
        } else {
            activePlayer.currentPosition
        }
        updateProgress(position, activePlayer.duration)
        if (!activePlayer.isPlaying || seeking) {
            stopProgressUpdates()
        } else if (!progressPosted) {
            progressPosted = uiHandler.postDelayed(progressUpdater, UI_UPDATE_INTERVAL_MS)
        }
    }

    private fun updateProgress(positionMs: Long, durationMs: Long) {
        val positionSeconds = positionMs.coerceAtLeast(0L) / 1000L
        if (durationMs == C.TIME_UNSET || durationMs <= 0) {
            if (seekBar.isEnabled) {
                seekBar.isEnabled = false
            }
            if (renderedDurationSeconds != C.TIME_UNSET) {
                renderedDurationSeconds = C.TIME_UNSET
                durationText.text = "--:--"
            }
            if (renderedPositionSeconds != positionSeconds) {
                renderedPositionSeconds = positionSeconds
                positionText.text = formatTime(positionMs)
            }
            return
        }
        if (player?.isScrubbingModeEnabled != true) {
            val canSeek = player?.canSeekByTouch() == true
            if (seekBar.isEnabled != canSeek) seekBar.isEnabled = canSeek
        }
        val safeDuration = durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (seekBar.max != safeDuration) {
            seekBar.max = safeDuration
        }
        val safePosition = positionMs.coerceIn(0L, safeDuration.toLong()).toInt()
        if (seekBar.progress != safePosition) {
            seekBar.progress = safePosition
        }
        if (renderedPositionSeconds != positionSeconds) {
            renderedPositionSeconds = positionSeconds
            positionText.text = formatTime(positionMs)
        }
        val durationSeconds = durationMs / 1000L
        if (renderedDurationSeconds != durationSeconds) {
            renderedDurationSeconds = durationSeconds
            durationText.text = formatTime(durationMs)
        }
    }

    private fun Player.toPlaybackSnapshot(): PlaybackSnapshot {
        val knownDuration = duration.takeIf { it != C.TIME_UNSET && it > 0L }
        return PlaybackSnapshot(
            sessionId = playbackSessionId,
            mediaItemIndex = currentMediaItemIndex,
            positionMs = currentPosition.coerceAtLeast(0L),
            durationMs = knownDuration,
            isReady = playbackState == Player.STATE_READY
        )
    }

    private fun Player.canSeekByTouch(): Boolean =
        isCurrentMediaItemSeekable && isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)

    private fun startTouchPreview(source: SeekSource, widthPx: Int): Boolean {
        val activePlayer = player ?: return false
        if (!activePlayer.canSeekByTouch()) return false

        val snapshot = activePlayer.toPlaybackSnapshot()
        val duration = snapshot.durationMs
        val rangeMs = if (source == SeekSource.SWIPE) {
            minOf(duration ?: SWIPE_SEEK_MAX_RANGE_MS, SWIPE_SEEK_MAX_RANGE_MS)
        } else {
            duration ?: return false
        }
        cancelPreviewFrame()
        stopProgressUpdates()
        uiHandler.removeCallbacks(checkPendingSeek)
        uiHandler.removeCallbacks(hideOverlayRunnable)
        updateLoadingSpinner(false)
        val startMs = seekController.startPreview(source, snapshot)
        if (source == SeekSource.SWIPE) {
            swipeSeekStartPositionMs = startMs
            swipeMsPerPixel = rangeMs.toDouble() / widthPx
        }
        // Media3 expresses tolerance as a fraction of the entire video, even for a short swipe.
        val tolerance = if (duration != null) {
            (SCRUB_TOLERANCE_DP * resources.displayMetrics.density / widthPx * rangeMs / duration)
                .coerceAtMost(1.0)
        } else {
            0.0
        }
        activePlayer.setScrubbingModeParameters(
            activePlayer.scrubbingModeParameters.buildUpon()
                .setFractionalSeekTolerance(tolerance, tolerance)
                .build()
        )
        activePlayer.setScrubbingModeEnabled(true)
        return true
    }

    private fun updateTouchPreview(activePlayer: ExoPlayer, targetMs: Long): Long? {
        if (!activePlayer.isScrubbingModeEnabled) return null
        val snapshot = activePlayer.toPlaybackSnapshot()
        val previous = seekController.interactivePosition(snapshot)
        val preview = seekController.updatePreview(targetMs, snapshot)
        if (!preview.isPreviewing) return null
        val position = preview.displayedPositionMs
        if (position != previous) {
            updateProgress(position, activePlayer.duration)
            if (!previewFramePosted) {
                previewFramePosted = true
                playerView.postOnAnimation(previewFrame)
            }
        }
        return position
    }

    private fun cancelPreviewFrame() {
        if (!previewFramePosted) return
        playerView.removeCallbacks(previewFrame)
        previewFramePosted = false
    }

    private fun finishTouchPreview(canceled: Boolean) {
        cancelPreviewFrame()
        val activePlayer = player ?: return
        // Leave scrub mode before issuing either an exact commit or a rollback.
        activePlayer.setScrubbingModeEnabled(false)
        val snapshot = activePlayer.toPlaybackSnapshot()
        val command = seekController.finishPreview(snapshot, canceled)
        if (command != null) {
            dispatchSeek(command)
        } else {
            updatePlaybackUi()
        }
        // A paused drag may finish without another playback event to publish a resolved title.
        updatePlaybackControls()
    }

    private fun cancelSeeking() {
        cancelPreviewFrame()
        uiHandler.removeCallbacks(checkPendingSeek)
        val wasDragging = swipeMode != SwipeMode.NONE || player?.isScrubbingModeEnabled == true
        resetSwipe()
        seekController.cancel()
        player?.setScrubbingModeEnabled(false)
        if (wasDragging && !isInPictureInPictureMode) showOverlay()
    }

    private fun requestSeek(targetMs: Long, source: SeekSource) {
        val activePlayer = player ?: return
        dispatchSeek(seekController.seekTo(targetMs, source, activePlayer.toPlaybackSnapshot()))
    }

    private fun dispatchSeek(command: SeekCommand) {
        val activePlayer = player ?: return
        val parameters = when (command.accuracy) {
            SeekAccuracy.EXACT -> SeekParameters.EXACT
            SeekAccuracy.CLOSEST_SYNC -> SeekParameters.CLOSEST_SYNC
        }
        activePlayer.setSeekParameters(parameters)
        updatePlaybackUi()
        activePlayer.seekTo(command.targetMs)
    }

    private fun seekBy(deltaMs: Long) {
        val activePlayer = player ?: return
        dispatchSeek(
            seekController.seekBy(
                deltaMs,
                SeekSource.DOUBLE_TAP,
                activePlayer.toPlaybackSnapshot()
            )
        )
        showGestureText(if (deltaMs > 0) "+10s" else "-10s")
        showOverlay()
    }

    private fun toggleOverlay() {
        if (overlayContainer.visibility == View.VISIBLE && !isOverlayHiding) {
            hideOverlay(animate = true)
        } else {
            showOverlay()
        }
    }

    private fun hideOverlay(animate: Boolean) {
        stopProgressUpdates()
        uiHandler.removeCallbacks(hideOverlayRunnable)
        overlayContainer.animate().cancel()
        if (animate && overlayContainer.visibility == View.VISIBLE) {
            isOverlayHiding = true
            overlayContainer.animate()
                .alpha(0f)
                .setDuration(OVERLAY_FADE_OUT_MS)
                .withEndAction {
                    overlayContainer.visibility = View.GONE
                    overlayContainer.alpha = 1f
                    isOverlayHiding = false
                }
                .start()
        } else {
            overlayContainer.visibility = View.GONE
            overlayContainer.alpha = 1f
            isOverlayHiding = false
        }
    }

    private fun ensureOverlayVisible() {
        val wasHidden = isOverlayHiding || overlayContainer.visibility != View.VISIBLE
        overlayContainer.animate().cancel()
        isOverlayHiding = false
        overlayContainer.alpha = 1f
        overlayContainer.visibility = View.VISIBLE
        if (wasHidden) syncProgress()
    }

    private fun showOverlay() {
        ensureOverlayVisible()
        uiHandler.removeCallbacks(hideOverlayRunnable)
        if (swipeMode != SwipeMode.NONE || player?.isScrubbingModeEnabled == true) return
        uiHandler.postDelayed(hideOverlayRunnable, OVERLAY_AUTO_HIDE_MS)
    }

    private fun showGestureText(text: String) {
        gestureText.text = text
        gestureText.visibility = View.VISIBLE
        uiHandler.removeCallbacks(hideGestureTextRunnable)
        uiHandler.postDelayed(hideGestureTextRunnable, GESTURE_TEXT_HIDE_MS)
    }

    private fun isTouchOnControls(event: MotionEvent): Boolean {
        return isPointInsideView(event, playPauseButton) ||
            isPointInsideView(event, prevButton) ||
            isPointInsideView(event, nextButton) ||
            isPointInsideView(event, rotateButton) ||
            isPointInsideView(event, pipButton) ||
            isPointInsideView(event, seekBar) ||
            isPointInsideView(event, repeatButton) ||
            isPointInsideView(event, shuffleButton) ||
            isPointInsideView(event, speedButton) ||
            isPointInsideView(event, subtitleButton) ||
            isPointInsideView(event, resumeButton) ||
            isPointInsideView(event, positionText) ||
            isPointInsideView(event, durationText) ||
            isPointInsideView(event, topBar) ||
            isPointInsideView(event, bottomBar) ||
            isPointInsideView(event, errorText)
    }

    private fun isPointInsideView(event: MotionEvent, view: View?): Boolean {
        if (view == null || !view.isShown) {
            return false
        }
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val x = event.rawX
        val y = event.rawY
        return x >= location[0] &&
            x <= location[0] + view.width &&
            y >= location[1] &&
            y <= location[1] + view.height
    }

    private fun resetSwipe() {
        swipeTarget = null
        swipePointerId = MotionEvent.INVALID_POINTER_ID
        swipeMode = SwipeMode.NONE
    }

    private fun swipePositionMs(dx: Float): Long =
        swipeSeekStartPositionMs + kotlin.math.round(dx * swipeMsPerPixel).toLong()

    private fun finishSwipe(canceled: Boolean, finalX: Float? = null) {
        val mode = swipeMode
        resetSwipe()
        if (mode == SwipeMode.NONE) return
        if (canceled) {
            uiHandler.removeCallbacks(hideGestureTextRunnable)
            gestureText.visibility = View.GONE
        }
        if (mode == SwipeMode.HORIZONTAL) {
            // UP may contain a newer coordinate than the last MOVE. Only send the exact seek.
            if (!canceled && finalX != null) {
                player?.let {
                    seekController.updatePreview(swipePositionMs(finalX - startX), it.toPlaybackSnapshot())
                }
            }
            finishTouchPreview(canceled)
        }
        showOverlay()
    }

    private fun handleSwipeAdjustments(event: MotionEvent, width: Int, height: Int) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipePointerId = event.getPointerId(0)
                startX = event.x
                startY = event.y
                adjustLeftSide = startX < width / 2f
                swipeMode = SwipeMode.NONE
                startBrightness = getCurrentBrightness()
                startVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            }
            MotionEvent.ACTION_MOVE -> {
                val pointerIndex = event.findPointerIndex(swipePointerId)
                if (pointerIndex < 0) return finishSwipe(canceled = true)
                if (width <= 0 || height <= 0) return
                val dy = event.getY(pointerIndex) - startY
                val dx = event.getX(pointerIndex) - startX
                if (swipeMode == SwipeMode.NONE) {
                    val absDx = kotlin.math.abs(dx)
                    val absDy = kotlin.math.abs(dy)
                    if (absDx <= swipeThresholdPx && absDy <= swipeThresholdPx) {
                        return
                    }
                    swipeMode = if (absDx > absDy) {
                        SwipeMode.HORIZONTAL
                    } else {
                        SwipeMode.VERTICAL
                    }
                    if (swipeMode == SwipeMode.HORIZONTAL && !startTouchPreview(SeekSource.SWIPE, width)) {
                        resetSwipe()
                        return
                    }
                    showOverlay()
                }
                if (swipeMode == SwipeMode.HORIZONTAL) {
                    val activePlayer = player ?: return
                    val duration = activePlayer.duration
                    val target = updateTouchPreview(activePlayer, swipePositionMs(dx)) ?: return
                    val deltaLabel = formatTime(kotlin.math.abs(target - swipeSeekStartPositionMs))
                    val direction = if (target >= swipeSeekStartPositionMs) "+" else "-"
                    val positionLabel = formatTime(target)
                    val durationLabel = if (duration > 0 && duration != C.TIME_UNSET) {
                        formatTime(duration)
                    } else {
                        "--:--"
                    }
                    showGestureText("$direction$deltaLabel ($positionLabel/$durationLabel)")
                } else {
                    val delta = -dy / height
                    if (adjustLeftSide) {
                        val target = clamp(startBrightness + delta, 0.02f, 1f)
                        setWindowBrightness(target)
                        val percent = kotlin.math.round(target * 100f).toInt()
                        showGestureText("Brightness $percent%")
                    } else {
                        val manager = audioManager
                        if (manager != null && maxVolume > 0) {
                            val target = clampVolume(startVolume + kotlin.math.round(delta * maxVolume).toInt())
                            manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                            val percent = kotlin.math.round(target / maxVolume.toFloat() * 100f).toInt()
                            showGestureText("Volume $percent%")
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val ownerLifted = event.getPointerId(event.actionIndex) == swipePointerId
                if (!ownerLifted && event.actionMasked == MotionEvent.ACTION_POINTER_UP) return
                val rejected = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    (event.flags and MotionEvent.FLAG_CANCELED) != 0
                finishSwipe(canceled = !ownerLifted || rejected, finalX = event.getX(event.actionIndex))
            }
            MotionEvent.ACTION_CANCEL -> finishSwipe(canceled = true)
        }
    }

    private fun getCurrentBrightness(): Float {
        val current = window.attributes.screenBrightness
        if (current >= 0f) {
            return current
        }
        return try {
            val system = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            clamp(system / 255f, 0.02f, 1f)
        } catch (_: Settings.SettingNotFoundException) {
            0.5f
        }
    }

    private fun setWindowBrightness(value: Float) {
        val params = window.attributes
        params.screenBrightness = value
        window.attributes = params
    }

    private fun clampVolume(target: Int): Int {
        return when {
            target < 0 -> 0
            target > maxVolume -> maxVolume
            else -> target
        }
    }

    private fun clamp(value: Float, min: Float, max: Float): Float {
        return kotlin.math.max(min, kotlin.math.min(value, max))
    }

    private fun formatTime(ms: Long): String {
        val totalSeconds = kotlin.math.max(0, ms / 1000)
        val seconds = totalSeconds % 60
        val minutes = (totalSeconds / 60) % 60
        val hours = totalSeconds / 3600
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private fun hideSystemUi() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun applyAutoOrientation(videoSize: VideoSize) {
        if (userOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED ||
            videoSize.width <= 0 || videoSize.height <= 0 || isInPictureInPictureMode
        ) {
            return
        }
        // Media3 already applies display rotation to the reported video size.
        val displayWidth = videoSize.width * videoSize.pixelWidthHeightRatio
        val landscape = displayWidth > videoSize.height
        val orientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (requestedOrientation != orientation) {
            requestedOrientation = orientation
        }
    }

    private fun toggleOrientation() {
        val current = resources.configuration.orientation
        userOrientation = if (current == Configuration.ORIENTATION_LANDSCAPE) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        requestedOrientation = userOrientation
        showOverlay()
    }

    private fun showSubtitleSettingsDialog() {
        subtitleCandidates = subtitleCoordinator.candidatesFor(videoUri)
        if (subtitleCandidates.isEmpty()) {
            // The media index can finish scanning after the first lookup.
            subtitleCoordinator.invalidateCandidate(videoUri)
            requestSubtitleCandidates(videoUri, playlistIndex)
        }
        val content = layoutInflater.inflate(R.layout.dialog_subtitle_settings, null)
        val enableSwitch = content.findViewById<SwitchCompat>(R.id.subtitleEnableSwitch)
        val selectRow = content.findViewById<View>(R.id.subtitleSelectRow)
        val selectValue = content.findViewById<TextView>(R.id.subtitleSelectValue)
        val languageRow = content.findViewById<View>(R.id.subtitleLanguageRow)
        val languageValue = content.findViewById<TextView>(R.id.subtitleLanguageValue)
        val encodingRow = content.findViewById<View>(R.id.subtitleEncodingRow)
        val encodingValue = content.findViewById<TextView>(R.id.subtitleEncodingValue)

        enableSwitch.isChecked = subtitleEnabled
        selectValue.text = selectedSubtitle?.label ?: if (!subtitleCoordinator.hasCandidateResult(videoUri)) {
            getString(R.string.status_loading)
        } else {
            getString(R.string.subtitle_none)
        }
        languageValue.text = getSubtitleLanguageLabel(preferredSubtitleLanguage)
        encodingValue.text = getSubtitleEncodingLabel(preferredSubtitleEncoding)

        subtitleDialogSelectValue = selectValue
        subtitleDialogEnableSwitch = enableSwitch

        enableSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (updatingSubtitleDialog) {
                return@setOnCheckedChangeListener
            }
            subtitleSelectionRevision++
            subtitleEnabled = isChecked
            persistSubtitleEnabled()
            if (isChecked && selectedSubtitle == null) {
                subtitleSelectionMode = SubtitleSelectionMode.AUTO
                persistSubtitleSelection(selectedSubtitle)
                if (subtitleCandidates.isNotEmpty()) {
                    selectedSubtitle = preferredSubtitleCandidate(subtitleCandidates)
                    persistSubtitleSelection(selectedSubtitle)
                    selectValue.text =
                        selectedSubtitle?.label ?: getString(R.string.subtitle_none)
                    applySubtitleSelection(selectedSubtitle)
                    return@setOnCheckedChangeListener
                }
            } else if (!isChecked && selectedSubtitle == null) {
                subtitleSelectionMode = SubtitleSelectionMode.NONE
                persistSubtitleSelection(null)
            }
            applySubtitleEnabled(subtitleEnabled)
            if (isChecked) requestSubtitleRefresh()
        }

        selectRow.setOnClickListener {
            showSubtitleSelectionDialog(selectValue, enableSwitch)
        }
        languageRow.setOnClickListener {
            showSubtitleLanguageDialog(languageValue)
        }
        encodingRow.setOnClickListener {
            showSubtitleEncodingDialog(encodingValue)
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.subtitle_settings)
            .setView(content)
            .setPositiveButton(R.string.confirm, null)
            .create()
        dialog.setOnDismissListener {
            subtitleDialogSelectValue = null
            subtitleDialogEnableSwitch = null
        }
        dialog.show()
    }

    private fun showSubtitleSelectionDialog(
        selectValue: TextView,
        enableSwitch: SwitchCompat
    ) {
        val options = mutableListOf<SubtitleChoice>()
        options.add(SubtitleChoice.None)
        orderedSubtitleCandidates(subtitleCandidates).forEach {
            options.add(SubtitleChoice.Source(it))
        }
        val current = selectedSubtitle
        if (current != null && options.none { it is SubtitleChoice.Source && it.source.uri == current.uri }) {
            options.add(SubtitleChoice.Source(current))
        }
        options.add(SubtitleChoice.Pick)

        val labels = options.map { choice ->
            when (choice) {
                SubtitleChoice.None -> getString(R.string.subtitle_none)
                SubtitleChoice.Pick -> getString(R.string.subtitle_select_file)
                is SubtitleChoice.Source -> choice.source.label
            }
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.subtitle_select)
            .setItems(labels) { _, which ->
                when (val choice = options[which]) {
                    SubtitleChoice.None -> {
                        subtitleSelectionRevision++
                        selectedSubtitle = null
                        subtitleSelectionMode = SubtitleSelectionMode.NONE
                        subtitleEnabled = false
                        persistSubtitleEnabled()
                        persistSubtitleSelection(null)
                        updateSubtitleDialogEnabled(false, enableSwitch)
                        selectValue.text = getString(R.string.subtitle_none)
                        applySubtitleEnabled(false)
                    }
                    SubtitleChoice.Pick -> {
                        subtitlePickerLauncher.launch(SUBTITLE_MIME_TYPES)
                    }
                    is SubtitleChoice.Source -> {
                        subtitleSelectionRevision++
                        selectedSubtitle = choice.source
                        subtitleSelectionMode = SubtitleSelectionMode.MANUAL
                        subtitleEnabled = true
                        persistSubtitleEnabled()
                        persistSubtitleSelection(selectedSubtitle)
                        updateSubtitleDialogEnabled(true, enableSwitch)
                        selectValue.text = choice.source.label
                        applySubtitleSelection(choice.source)
                    }
                }
            }
            .show()
    }

    private fun updateSubtitleDialogEnabled(
        enabled: Boolean,
        enableSwitch: SwitchCompat? = subtitleDialogEnableSwitch
    ) {
        updatingSubtitleDialog = true
        try {
            enableSwitch?.isChecked = enabled
        } finally {
            updatingSubtitleDialog = false
        }
    }

    private fun showSubtitleLanguageDialog(valueView: TextView) {
        val options = listOf(
            SubtitleLanguage(null, getString(R.string.language_system)),
            SubtitleLanguage("ko", getString(R.string.language_korean)),
            SubtitleLanguage("en", getString(R.string.language_english))
        )
        val labels = options.map { it.label }.toTypedArray()
        val currentIndex = options.indexOfFirst { it.code == preferredSubtitleLanguage }
            .takeIf { it >= 0 } ?: 0
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.subtitle_language)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                subtitleSelectionRevision++
                preferredSubtitleLanguage = options[which].code
                subtitlePreferences.edit()
                    .putString(KEY_SUBTITLE_LANGUAGE, preferredSubtitleLanguage)
                    .apply()
                valueView.text = options[which].label
                if (subtitleSelectionMode == SubtitleSelectionMode.AUTO) {
                    selectedSubtitle = preferredSubtitleCandidate(subtitleCandidates)
                }
                subtitleDialogSelectValue?.text =
                    selectedSubtitle?.label ?: getString(R.string.subtitle_none)
                applySubtitleSelection(selectedSubtitle)
                dialog.dismiss()
            }
            .show()
    }

    private fun showSubtitleEncodingDialog(valueView: TextView) {
        val options = listOf(
            SubtitleEncoding(ENCODING_UTF8, getString(R.string.subtitle_encoding_utf8)),
            SubtitleEncoding(ENCODING_EUC_KR, getString(R.string.subtitle_encoding_euc_kr)),
            SubtitleEncoding(ENCODING_CP949, getString(R.string.subtitle_encoding_cp949))
        )
        val labels = options.map { it.label }.toTypedArray()
        val currentIndex = options.indexOfFirst { it.code == preferredSubtitleEncoding }
            .takeIf { it >= 0 } ?: 0
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.subtitle_encoding)
            .setSingleChoiceItems(labels, currentIndex) { dialog, which ->
                subtitleSelectionRevision++
                preferredSubtitleEncoding = options[which].code
                subtitlePreferences.edit()
                    .putString(KEY_SUBTITLE_ENCODING, preferredSubtitleEncoding)
                    .apply()
                valueView.text = options[which].label
                if (selectedSubtitle != null) {
                    applySubtitleSelection(selectedSubtitle)
                }
                dialog.dismiss()
            }
            .show()
    }

    private fun applySubtitleSelection(source: SubtitleSource?) {
        selectedSubtitle = source
        persistSubtitleSelection(source)
        applySubtitleEnabled(subtitleEnabled)
        requestSubtitleRefresh()
    }

    private fun cancelSubtitleRefresh() {
        subtitleRefreshPending = false
        subtitleRefreshPosted = false
        uiHandler.removeCallbacks(refreshSubtitle)
    }

    private fun requestSubtitleRefresh() {
        if (!subtitleEnabled || player == null || subtitleRefreshPending) return
        // Read the latest selection after listener dispatch, never a captured track or position.
        subtitleRefreshPending = true
        scheduleSubtitleRefresh()
    }

    private fun ExoPlayer.canRefreshSubtitle(): Boolean =
        !isScrubbingModeEnabled && !seekController.isSeeking() && playbackState != Player.STATE_ENDED

    private fun scheduleSubtitleRefresh() {
        if (!subtitleRefreshPending || subtitleRefreshPosted || player?.canRefreshSubtitle() != true) return
        subtitleRefreshPosted = uiHandler.post(refreshSubtitle)
    }

    private fun refreshCurrentSubtitle() {
        if (!subtitleRefreshPending) return
        val activePlayer = player ?: return
        // A gesture can start between posting this task and running it.
        if (!activePlayer.canRefreshSubtitle()) return
        subtitleRefreshPending = false
        if (!subtitleEnabled) return
        val index = activePlayer.currentMediaItemIndex
        val current = activePlayer.currentMediaItem ?: return
        if (index != playlistIndex || current.localConfiguration?.uri != videoUri ||
            playlistEntries.getOrNull(index)?.uri != videoUri
        ) return
        val desired = selectedSubtitle?.let { buildSubtitleConfiguration(it) ?: return }
        val replacement = current.subtitleReplacement(desired) ?: return

        // Keep the other entries and their resolved configurations.
        val items = List(activePlayer.mediaItemCount) { itemIndex ->
            if (itemIndex == index) replacement else activePlayer.getMediaItemAt(itemIndex)
        }
        val position = activePlayer.currentPosition.coerceAtLeast(0L)
        val playWhenReady = activePlayer.playWhenReady
        val previousSeekParameters = activePlayer.seekParameters
        // Media3 can treat an item with the same video URI as update-compatible and keep its
        // existing media source. Recreate the sources so a newly added external subtitle becomes
        // an actual text track rather than only updated MediaItem metadata.
        replacingSubtitleItem = true
        try {
            activePlayer.setSeekParameters(SeekParameters.EXACT)
            activePlayer.setMediaItems(items, index, position)
            if (activePlayer.playbackState == Player.STATE_IDLE) activePlayer.prepare()
            activePlayer.playWhenReady = playWhenReady
        } finally {
            activePlayer.setSeekParameters(previousSeekParameters)
            replacingSubtitleItem = false
        }
    }

    private fun buildMediaItems(): List<MediaItem> {
        return playlistEntries.map { entry ->
            val subtitle = when {
                !subtitleEnabled -> null
                entry.uri == videoUri -> selectedSubtitle
                preferredSubtitleEncoding.equals(ENCODING_UTF8, true) ->
                    preferredSubtitleCandidate(subtitleCoordinator.candidatesFor(entry.uri))
                else -> null
            }
            buildMediaItem(entry, subtitle)
        }
    }

    private fun buildMediaItem(
        entry: PlaylistEntry,
        subtitle: SubtitleSource?
    ): MediaItem {
        val builder = MediaItem.Builder().setUri(entry.uri)
        if (subtitle != null) {
            buildSubtitleConfiguration(subtitle)?.let { configuration ->
                builder.setSubtitleConfigurations(listOf(configuration))
            }
        }
        if (entry.title.isNotEmpty()) {
            builder.setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(entry.title)
                    .build()
            )
        }
        return builder.build()
    }

    private fun buildSubtitleConfiguration(source: SubtitleSource): MediaItem.SubtitleConfiguration? {
        val uri = prepareSubtitleUri(source) ?: return null
        val builder = MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(source.mimeType)
            .setLabel(source.label)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
        val detectedLanguage = source.nameMatch?.languageTag
        if (!detectedLanguage.isNullOrEmpty()) {
            builder.setLanguage(detectedLanguage)
        }
        return builder.build()
    }

    private fun applySubtitleEnabled(enabled: Boolean) {
        if (!enabled) cancelSubtitleRefresh()
        updateSubtitleButtonState()
        val activePlayer = player ?: return
        val parameters = activePlayer.trackSelectionParameters
        val textEnabled = C.TRACK_TYPE_TEXT !in parameters.disabledTrackTypes
        if (textEnabled == enabled) return
        activePlayer.trackSelectionParameters = parameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
            .build()
    }

    private fun resolveResumePosition(uri: Uri): Long {
        dismissResumePrompt()
        val position = subtitlePreferences.getLong(resumePositionKey(uri), -1L)
        if (position < 0L) return 0L
        val duration = subtitlePreferences.getLong(resumeDurationKey(uri), 0L)
        val startMs = resumeStartMs(position, duration)
        if (startMs > 0L) pendingResumePrompt = uri else clearResumePosition(uri)
        return startMs
    }

    private fun saveDepartingItem(old: Player.PositionInfo) {
        val entry = playlistEntries.getOrNull(old.mediaItemIndex) ?: return
        if (old.contentPositionMs < 0L || old.mediaItemIndex != playlistIndex || entry.uri != videoUri ||
            old.mediaItem?.localConfiguration?.uri != entry.uri
        ) return
        val position = seekController.positionForSave(
            playbackSessionId, old.mediaItemIndex, old.contentPositionMs
        )
        savePlayback(entry.uri, entry.title, position, currentDurationMs)
    }

    private fun saveCurrentPlayback(activePlayer: ExoPlayer): Long {
        if (activePlayer.playbackState == Player.STATE_ENDED && !activePlayer.isScrubbingModeEnabled) {
            return 0L
        }
        val snapshot = activePlayer.toPlaybackSnapshot()
        val position = seekController.positionForSave(snapshot)
        savePlayback(videoUri, titleText.text.toString(), position, snapshot.durationMs ?: currentDurationMs)
        return position
    }

    private fun savePlayback(uri: Uri, title: String, actualPositionMs: Long, durationMs: Long) {
        // Skipping an item before it was ready must not erase its existing resume point.
        if (recordStartWhenReady) return
        val positionMs = positionAfterResume(actualPositionMs, resumeAnchorMs)
        if (resumeStartMs(positionMs, durationMs) == 0L) {
            clearResumePosition(uri)
            recordRecentPlayback(uri, title, 0L, 0L)
            return
        }
        subtitlePreferences.edit()
            .putLong(resumePositionKey(uri), positionMs)
            .putLong(resumeDurationKey(uri), durationMs)
            .apply()
        recordRecentPlayback(uri, title, positionMs, durationMs)
    }

    private fun markCompleted() {
        dismissResumePrompt()
        resumeAnchorMs = 0L
        recordStartWhenReady = false
        clearResumePosition(videoUri)
        recordRecentPlayback(videoUri, titleText.text.toString(), 0L, 0L)
    }

    private fun recordRecentPlayback(uri: Uri, title: String, positionMs: Long, durationMs: Long) {
        recentPlaybackStore.recordPlayback(uri, title, positionMs, durationMs)
    }

    private fun clearResumePosition(uri: Uri) {
        subtitlePreferences.edit()
            .remove(resumePositionKey(uri))
            .remove(resumeDurationKey(uri))
            .apply()
    }

    private fun resumePositionKey(uri: Uri): String = KEY_RESUME_PREFIX + uri.toString()

    private fun resumeDurationKey(uri: Uri): String = KEY_RESUME_DURATION_PREFIX + uri.toString()

    private fun maybeShowResumePrompt() {
        if (pendingResumePrompt != videoUri) return
        pendingResumePrompt = null
        showResumeButton()
    }

    private fun dismissResumePrompt() {
        pendingResumePrompt = null
        uiHandler.removeCallbacks(hideResumeButtonRunnable)
        resumeButton.visibility = View.GONE
    }

    private fun showResumeButton() {
        resumeButton.visibility = View.VISIBLE
        uiHandler.removeCallbacks(hideResumeButtonRunnable)
        uiHandler.postDelayed(hideResumeButtonRunnable, RESUME_PROMPT_MS)
    }

    private fun restartFromBeginning() {
        dismissResumePrompt()
        resumeAnchorMs = 0L
        clearResumePosition(videoUri)
        requestSeek(0L, SeekSource.RESTART)
        showOverlay()
    }

    private fun showPlaybackError(error: PlaybackException) {
        val reason = error.message?.trim().orEmpty()
        errorText.text = if (reason.isNotEmpty()) {
            getString(R.string.playback_error_with_reason, reason)
        } else {
            getString(R.string.playback_error)
        }
        errorText.visibility = View.VISIBLE
        updateLoadingSpinner(false)
        ensureOverlayVisible()
        uiHandler.removeCallbacks(hideOverlayRunnable)
    }

    private fun clearPlaybackError() {
        if (errorText.visibility != View.GONE) errorText.visibility = View.GONE
    }

    private fun updateLoadingSpinner(visible: Boolean) {
        if (!visible) {
            if (!pendingLoadingSpinner && loadingSpinner.visibility != View.VISIBLE) return
            pendingLoadingSpinner = false
            uiHandler.removeCallbacks(showLoadingSpinnerRunnable)
            loadingSpinner.visibility = View.GONE
            return
        }
        if (loadingSpinner.visibility == View.VISIBLE || pendingLoadingSpinner) {
            return
        }
        pendingLoadingSpinner = true
        uiHandler.postDelayed(showLoadingSpinnerRunnable, LOADING_SPINNER_DELAY_MS)
    }

    private fun updatePlaybackUi() {
        val activePlayer = player ?: return
        // Scrub seeks generate frequent callbacks without changing playback intent.
        if (activePlayer.isScrubbingModeEnabled) return
        syncProgress()
        // Seek deadlines and deferred subtitles must work even with no visible progress bar.
        uiHandler.removeCallbacks(checkPendingSeek)
        seekController.nextCheckDelayMs()?.let { uiHandler.postDelayed(checkPendingSeek, it) }
        scheduleSubtitleRefresh()
        val error = activePlayer.playerError
        if (error != null) {
            showPlaybackError(error)
        } else {
            clearPlaybackError()
        }
        val buffering = activePlayer.playWhenReady && activePlayer.playbackState == Player.STATE_BUFFERING
        val seeking = seekController.isSeeking()
        updateLoadingSpinner((buffering || seeking) && error == null)
    }

    private fun loadPlaybackSpeed() {
        val saved = subtitlePreferences.getFloat(KEY_PLAYBACK_SPEED, 1.0f)
        playbackSpeed = saved.coerceIn(0.5f, 4.0f)
    }

    private fun persistPlaybackSpeed() {
        subtitlePreferences.edit()
            .putFloat(KEY_PLAYBACK_SPEED, playbackSpeed)
            .apply()
    }

    private fun applyPlaybackSpeed() {
        updateSpeedButtonLabel()
        val activePlayer = player ?: return
        activePlayer.setPlaybackParameters(PlaybackParameters(playbackSpeed, 1.0f))
    }

    private fun setPlaybackSpeed(speed: Float) {
        playbackSpeed = speed.coerceIn(0.5f, 4.0f)
        persistPlaybackSpeed()
        applyPlaybackSpeed()
        showOverlay()
    }

    private fun loadPlaybackOptions() {
        repeatMode = subtitlePreferences.getInt(KEY_REPEAT_MODE, Player.REPEAT_MODE_OFF)
        shuffleEnabled = subtitlePreferences.getBoolean(KEY_SHUFFLE_ENABLED, false)
    }

    private fun applyPlaybackOptions() {
        val activePlayer = player ?: return
        activePlayer.repeatMode = repeatMode
        activePlayer.shuffleModeEnabled = shuffleEnabled
        requestNearbySubtitleCandidates()
        updateRepeatButton()
        updateShuffleButton()
    }

    private fun persistPlaybackOptions() {
        subtitlePreferences.edit()
            .putInt(KEY_REPEAT_MODE, repeatMode)
            .putBoolean(KEY_SHUFFLE_ENABLED, shuffleEnabled)
            .apply()
    }

    private fun toggleRepeatMode() {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_OFF
            else -> Player.REPEAT_MODE_OFF
        }
        player?.repeatMode = repeatMode
        requestNearbySubtitleCandidates()
        persistPlaybackOptions()
        updateRepeatButton()
        showOverlay()
    }

    private fun toggleShuffleMode() {
        shuffleEnabled = !shuffleEnabled
        player?.shuffleModeEnabled = shuffleEnabled
        requestNearbySubtitleCandidates()
        persistPlaybackOptions()
        updateShuffleButton()
        showOverlay()
    }

    private fun updateRepeatButton() {
        val label = when (repeatMode) {
            Player.REPEAT_MODE_ONE -> getString(R.string.playback_repeat_one)
            Player.REPEAT_MODE_ALL -> getString(R.string.playback_repeat_all)
            else -> getString(R.string.playback_repeat_off)
        }
        repeatButton.contentDescription = label
        val icon = if (repeatMode == Player.REPEAT_MODE_ONE) {
            R.drawable.ic_repeat_one
        } else {
            R.drawable.ic_repeat
        }
        repeatButton.setImageResource(icon)
        val active = repeatMode != Player.REPEAT_MODE_OFF
        val color = if (active) {
            themeColor(com.google.android.material.R.attr.colorPrimary)
        } else {
            getColor(android.R.color.white)
        }
        repeatButton.setColorFilter(color)
        repeatButton.alpha = if (active) 1f else 1f
        updateNavigationButtons()
    }

    private fun updateShuffleButton() {
        val label = if (shuffleEnabled) {
            getString(R.string.playback_shuffle_on)
        } else {
            getString(R.string.playback_shuffle_off)
        }
        shuffleButton.contentDescription = label
        val color = if (shuffleEnabled) {
            themeColor(com.google.android.material.R.attr.colorPrimary)
        } else {
            getColor(android.R.color.white)
        }
        shuffleButton.setColorFilter(color)
        shuffleButton.alpha = if (shuffleEnabled) 1f else 0.7f
    }

    private fun showSpeedDialog() {
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 3.0f, 4.0f)
        val labels = speeds.map { formatSpeedLabel(it) }.toTypedArray()
        val checked = speeds.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.01f }
            .takeIf { it >= 0 } ?: 2
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.playback_speed)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                setPlaybackSpeed(speeds[which])
                dialog.dismiss()
            }
            .show()
    }

    private fun updateSpeedButtonLabel() {
        speedButton.text = formatSpeedLabel(playbackSpeed)
    }

    private fun formatSpeedLabel(speed: Float): String {
        val label = if (speed % 1f == 0f) {
            String.format(Locale.US, "%.1f", speed)
        } else {
            String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')
        }
        return "${label}x"
    }

    private fun loadPlaylistFromIntent(sourceIntent: Intent): Boolean {
        val entries: List<PlaylistEntry>
        val startIndex: Int
        try {
            val playlistId = sourceIntent.getStringExtra(EXTRA_PLAYLIST_ID)
            if (playlistId != null) {
                val stored = ActivityListStore.loadPlaylist(this, playlistId)
                if (stored.isNullOrEmpty()) {
                    Toast.makeText(this, R.string.playlist_load_failed, Toast.LENGTH_SHORT).show()
                    return false
                }
                entries = stored.map { (uri, title) -> PlaylistEntry(Uri.parse(uri), title) }
                startIndex = sourceIntent.getIntExtra(EXTRA_PLAYLIST_INDEX, 0)
            } else {
                val uriList = sourceIntent.getStringArrayListExtra(EXTRA_PLAYLIST_URIS)
                val titleList = sourceIntent.getStringArrayListExtra(EXTRA_PLAYLIST_TITLES)
                if (!uriList.isNullOrEmpty() && titleList != null && uriList.size == titleList.size) {
                    entries = uriList.mapIndexed { index, uri ->
                        PlaylistEntry(Uri.parse(uri), titleList.getOrNull(index) ?: "")
                    }
                    startIndex = sourceIntent.getIntExtra(EXTRA_PLAYLIST_INDEX, 0)
                    // Preserve playlists restored from versions that passed arrays in the intent.
                    ActivityListStore.savePlaylist(this, entries.map { it.uri.toString() to it.title })?.let { id ->
                        sourceIntent.putExtra(EXTRA_PLAYLIST_ID, id)
                        sourceIntent.removeExtra(EXTRA_PLAYLIST_URIS)
                        sourceIntent.removeExtra(EXTRA_PLAYLIST_TITLES)
                    }
                } else {
                    val uriText = sourceIntent.getStringExtra(EXTRA_URI)
                    entries = if (uriText != null) {
                        listOf(PlaylistEntry(Uri.parse(uriText), sourceIntent.getStringExtra(EXTRA_TITLE) ?: ""))
                    } else {
                        listOf(buildExternalViewEntry(sourceIntent) ?: return false)
                    }
                    startIndex = 0
                }
            }
        } catch (error: RuntimeException) {
            Log.w("PlayerActivity", "Failed to load playback intent", error)
            Toast.makeText(this, R.string.playlist_load_failed, Toast.LENGTH_SHORT).show()
            return false
        }
        playlistEntries = entries
        playlistIndex = startIndex.coerceIn(0, entries.lastIndex)
        videoUri = playlistEntries[playlistIndex].uri
        return true
    }

    private fun buildExternalViewEntry(sourceIntent: Intent): PlaylistEntry? {
        if (sourceIntent.action != Intent.ACTION_VIEW) {
            return null
        }
        val uri = sourceIntent.data ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "content" && scheme != "file") {
            return null
        }
        val title = uri.lastPathSegment?.substringAfterLast('/') ?: ""
        return PlaylistEntry(uri, title)
    }

    private fun requestExternalVideoTitle() {
        if (intent.action != Intent.ACTION_VIEW || intent.data != videoUri) {
            return
        }
        val uri = videoUri
        subtitleCoordinator.resolveDisplayName(uri) { title ->
            if (videoUri != uri || title.isNullOrEmpty()) return@resolveDisplayName
            playlistEntries = playlistEntries.map { entry ->
                if (entry.uri == uri) entry.copy(title = title) else entry
            }
            titleText.text = title
            updatePlaybackControls()
        }
    }

    private data class PlaylistEntry(
        val uri: Uri,
        val title: String
    )

    private data class StoppedPlayback(
        val positionMs: Long,
        val playWhenReady: Boolean,
        val resumeAnchorMs: Long
    )

    private fun updateSubtitleButtonState() {
        val active = subtitleEnabled
        val color = if (active) {
            themeColor(com.google.android.material.R.attr.colorPrimary)
        } else {
            getColor(android.R.color.white)
        }
        subtitleButton.setColorFilter(color)
        subtitleButton.isSelected = active
        subtitleButton.alpha = if (active) 1f else 0.6f
    }

    private fun loadSubtitlePreferences() {
        subtitleEnabled = subtitlePreferences.getBoolean(KEY_SUBTITLE_ENABLED, false)
        preferredSubtitleLanguage = subtitlePreferences.getString(KEY_SUBTITLE_LANGUAGE, null)
        preferredSubtitleEncoding =
            subtitlePreferences.getString(KEY_SUBTITLE_ENCODING, ENCODING_UTF8) ?: ENCODING_UTF8
        val savedVideo = subtitlePreferences.getString(KEY_SUBTITLE_VIDEO_URI, null)
        if (savedVideo != null && savedVideo == videoUri.toString()) {
            val storedMode = subtitlePreferences
                .getString(KEY_SUBTITLE_SELECTION_MODE, null)
                ?.let { stored ->
                    runCatching { SubtitleSelectionMode.valueOf(stored) }.getOrNull()
                }
            if (storedMode == SubtitleSelectionMode.NONE) {
                selectedSubtitle = null
                subtitleSelectionMode = SubtitleSelectionMode.NONE
                return
            }
            val uriString = subtitlePreferences.getString(KEY_SUBTITLE_URI, null)
            val label = subtitlePreferences.getString(KEY_SUBTITLE_LABEL, null)
            val mime = subtitlePreferences.getString(KEY_SUBTITLE_MIME, null)
            val ext = subtitlePreferences.getString(KEY_SUBTITLE_EXT, "") ?: ""
            if (!uriString.isNullOrEmpty() && !label.isNullOrEmpty() && !mime.isNullOrEmpty()) {
                subtitleSelectionMode = storedMode ?: SubtitleSelectionMode.LEGACY
                selectedSubtitle = if (subtitleSelectionMode == SubtitleSelectionMode.AUTO) {
                    null
                } else {
                    SubtitleSource(Uri.parse(uriString), label, mime, ext)
                }
                return
            }
        }
        selectedSubtitle = null
        subtitleSelectionMode = SubtitleSelectionMode.AUTO
    }

    private fun autoSelectSubtitleIfAvailable() {
        reconcileSavedSubtitleSelection(subtitleCandidates)
        if (subtitleSelectionMode != SubtitleSelectionMode.AUTO || subtitleCandidates.isEmpty()) {
            return
        }
        selectedSubtitle = preferredSubtitleCandidate(subtitleCandidates) ?: return
        subtitleSelectionMode = SubtitleSelectionMode.AUTO
        if (!subtitlePreferences.contains(KEY_SUBTITLE_ENABLED)) {
            subtitleEnabled = true
        }
        persistSubtitleSelection(selectedSubtitle)
        persistSubtitleEnabled()
    }

    private fun reconcileSavedSubtitleSelection(candidates: List<SubtitleSource>) {
        val selected = selectedSubtitle
        when (subtitleSelectionMode) {
            SubtitleSelectionMode.AUTO -> selectedSubtitle = null
            SubtitleSelectionMode.MANUAL -> {
                val discoveredSource = selected?.let { saved ->
                    candidates.firstOrNull { candidate -> candidate.uri == saved.uri }
                }
                if (discoveredSource != null) {
                    selectedSubtitle = discoveredSource
                }
            }
            SubtitleSelectionMode.NONE -> Unit
            SubtitleSelectionMode.LEGACY -> {
                if (candidates.isEmpty()) {
                    return
                }
                val referenceMatch = candidates.firstOrNull()?.nameMatch
                val wasAutomaticallyDiscoverable = selected?.let { saved ->
                    candidates.any { candidate -> candidate.uri == saved.uri } ||
                        referenceMatch?.let { match ->
                            SubtitleCandidatePolicy.matchesSameVideo(match, saved.label)
                        } == true
                } == true
                subtitleSelectionMode = if (wasAutomaticallyDiscoverable) {
                    selectedSubtitle = null
                    SubtitleSelectionMode.AUTO
                } else {
                    SubtitleSelectionMode.MANUAL
                }
                persistSubtitleSelection(selectedSubtitle)
            }
        }
    }

    private fun preferredSubtitleCandidate(candidates: List<SubtitleSource>): SubtitleSource? {
        return SubtitleCandidatePolicy.preferredCandidate(
            candidates = candidates,
            preferredLanguages = resolvePreferredSubtitleLanguages(),
            matchOf = { source -> requireNotNull(source.nameMatch) }
        )
    }

    private fun orderedSubtitleCandidates(candidates: List<SubtitleSource>): List<SubtitleSource> {
        return SubtitleCandidatePolicy.orderedCandidates(
            candidates = candidates,
            preferredLanguages = resolvePreferredSubtitleLanguages(),
            matchOf = { source -> requireNotNull(source.nameMatch) }
        )
    }

    private fun resolvePreferredSubtitleLanguages(): List<String> {
        val localeList = resources.configuration.locales
        val effectiveLanguageTags = mutableListOf<String>()
        for (index in 0 until localeList.size()) {
            effectiveLanguageTags.add(localeList[index].toLanguageTag())
        }
        if (effectiveLanguageTags.isEmpty()) {
            effectiveLanguageTags.add(Locale.getDefault().toLanguageTag())
        }
        return SubtitleCandidatePolicy.resolvePreferredLanguages(
            selectedLanguage = preferredSubtitleLanguage,
            effectiveLanguageTags = effectiveLanguageTags
        )
    }

    private fun requestNearbySubtitleCandidates() {
        val currentUri = playlistEntries.getOrNull(playlistIndex)?.uri ?: return
        requestSubtitleCandidates(currentUri, playlistIndex)
        // Let the current video's query finish before spending provider time on
        // adjacent entries. A failed query can be retried from subtitle settings.
        if (!subtitleCoordinator.hasCandidateResult(currentUri)) return

        val indices = linkedSetOf<Int>()
        val activePlayer = player
        if (activePlayer != null && activePlayer.mediaItemCount > 0) {
            indices.add(activePlayer.nextMediaItemIndex)
            indices.add(activePlayer.previousMediaItemIndex)
        } else {
            indices.add(playlistIndex + 1)
            indices.add(playlistIndex - 1)
        }
        indices.forEach { index ->
            val uri = playlistEntries.getOrNull(index)?.uri ?: return@forEach
            requestSubtitleCandidates(uri, index)
        }
    }

    private fun requestSubtitleCandidates(uri: Uri, index: Int) {
        val isCurrent = index == playlistIndex && uri == videoUri
        subtitleCoordinator.requestCandidates(uri, isCurrent) { result ->
            val entry = playlistEntries.getOrNull(index)
            if (entry?.uri != uri) return@requestCandidates
            val resolved = subtitleCoordinator.candidatesFor(uri)
            if (uri == videoUri && index == playlistIndex) {
                subtitleCandidates = resolved
                loadSubtitlePreferences()
                autoSelectSubtitleIfAvailable()
                subtitleDialogSelectValue?.text =
                    selectedSubtitle?.label ?: getString(R.string.subtitle_none)
                updateSubtitleDialogEnabled(subtitleEnabled)
                applySubtitleEnabled(subtitleEnabled)
                requestSubtitleRefresh()
                if (result != null) requestNearbySubtitleCandidates()
            } else {
                attachResolvedSubtitleToQueuedItem(
                    index,
                    entry,
                    preferredSubtitleCandidate(resolved)
                )
            }
        }
    }

    private fun attachResolvedSubtitleToQueuedItem(
        index: Int,
        entry: PlaylistEntry,
        source: SubtitleSource?
    ) {
        if (!subtitleEnabled || source == null ||
            !preferredSubtitleEncoding.equals(ENCODING_UTF8, true)
        ) {
            return
        }
        val activePlayer = player ?: return
        // Avoid editing the shuffle order or the timeline during a seek. Cached candidates
        // are checked again when the item becomes current.
        if (index == activePlayer.currentMediaItemIndex || index >= activePlayer.mediaItemCount ||
            activePlayer.shuffleModeEnabled || activePlayer.isScrubbingModeEnabled || seekController.isSeeking()
        ) return
        val queued = activePlayer.getMediaItemAt(index)
        if (queued.localConfiguration?.uri != entry.uri) return
        val desired = buildSubtitleConfiguration(source) ?: return
        val replacement = queued.subtitleReplacement(desired) ?: return

        // replaceMediaItem can update only the metadata for the same video URI. Insert
        // a fresh source before removing the old one so its external text track exists.
        activePlayer.addMediaItem(index + 1, replacement)
        activePlayer.removeMediaItem(index)
    }

    private fun persistSubtitleEnabled() {
        subtitlePreferences.edit()
            .putBoolean(KEY_SUBTITLE_ENABLED, subtitleEnabled)
            .apply()
    }

    private fun persistSubtitleSelection(source: SubtitleSource?) {
        val editor = subtitlePreferences.edit()
        when (subtitleSelectionMode) {
            SubtitleSelectionMode.AUTO -> {
                val savedVideo = subtitlePreferences.getString(KEY_SUBTITLE_VIDEO_URI, null)
                if (savedVideo == videoUri.toString()) {
                    clearPersistedSubtitleSelection(editor)
                }
            }
            SubtitleSelectionMode.MANUAL -> {
                if (source == null) {
                    clearPersistedSubtitleSelection(editor)
                } else {
                    editor.putString(KEY_SUBTITLE_SELECTION_MODE, SubtitleSelectionMode.MANUAL.name)
                    editor.putString(KEY_SUBTITLE_VIDEO_URI, videoUri.toString())
                    editor.putString(KEY_SUBTITLE_URI, source.uri.toString())
                    editor.putString(KEY_SUBTITLE_LABEL, source.label)
                    editor.putString(KEY_SUBTITLE_MIME, source.mimeType)
                    editor.putString(KEY_SUBTITLE_EXT, source.extension)
                }
            }
            SubtitleSelectionMode.NONE -> {
                editor.putString(KEY_SUBTITLE_SELECTION_MODE, SubtitleSelectionMode.NONE.name)
                editor.putString(KEY_SUBTITLE_VIDEO_URI, videoUri.toString())
                editor.remove(KEY_SUBTITLE_URI)
                editor.remove(KEY_SUBTITLE_LABEL)
                editor.remove(KEY_SUBTITLE_MIME)
                editor.remove(KEY_SUBTITLE_EXT)
            }
            SubtitleSelectionMode.LEGACY -> return
        }
        editor.apply()
    }

    private fun clearPersistedSubtitleSelection(editor: SharedPreferences.Editor) {
        editor.remove(KEY_SUBTITLE_SELECTION_MODE)
        editor.remove(KEY_SUBTITLE_VIDEO_URI)
        editor.remove(KEY_SUBTITLE_URI)
        editor.remove(KEY_SUBTITLE_LABEL)
        editor.remove(KEY_SUBTITLE_MIME)
        editor.remove(KEY_SUBTITLE_EXT)
    }

    private fun prepareSubtitleUri(source: SubtitleSource): Uri? {
        val encoding = preferredSubtitleEncoding
        val revision = subtitleSelectionRevision
        val session = playbackSessionId
        val index = playlistIndex
        val video = videoUri
        return subtitleCoordinator.prepare(source, encoding) { preparedUri ->
            if (session != playbackSessionId || index != playlistIndex || video != videoUri ||
                revision != subtitleSelectionRevision || !subtitleEnabled ||
                selectedSubtitle?.uri != source.uri || preferredSubtitleEncoding != encoding
            ) return@prepare
            if (preparedUri != null) requestSubtitleRefresh()
            else Toast.makeText(this, R.string.subtitle_load_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun getSubtitleLanguageLabel(language: String?): String {
        return when (language) {
            "ko" -> getString(R.string.language_korean)
            "en" -> getString(R.string.language_english)
            else -> getString(R.string.language_system)
        }
    }

    private fun getSubtitleEncodingLabel(encoding: String): String {
        return when (encoding) {
            ENCODING_EUC_KR -> getString(R.string.subtitle_encoding_euc_kr)
            ENCODING_CP949 -> getString(R.string.subtitle_encoding_cp949)
            else -> getString(R.string.subtitle_encoding_utf8)
        }
    }

    private sealed class SubtitleChoice {
        object None : SubtitleChoice()
        object Pick : SubtitleChoice()
        data class Source(val source: SubtitleSource) : SubtitleChoice()
    }

    private data class SubtitleLanguage(val code: String?, val label: String)

    private data class SubtitleEncoding(val code: String, val label: String)

    private enum class SubtitleSelectionMode {
        AUTO,
        MANUAL,
        NONE,
        LEGACY
    }

    private enum class SwipeMode {
        NONE,
        VERTICAL,
        HORIZONTAL
    }

    private inner class GestureListener : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            toggleOverlay()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (player == null) return false
            val x = e.x
            val width = playerView.width
            if (width <= 0) {
                return false
            }
            val third = width / 3f
            if (x < third) {
                seekBy(-SEEK_JUMP_MS)
            } else if (x < third * 2f) {
                togglePlayback(showFeedback = true)
            } else {
                seekBy(SEEK_JUMP_MS)
            }
            showOverlay()
            return true
        }
    }

    companion object {
        const val EXTRA_URI = "extra_uri"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_PLAYLIST_ID = "extra_playlist_id"
        const val EXTRA_PLAYLIST_URIS = "extra_playlist_uris"
        const val EXTRA_PLAYLIST_TITLES = "extra_playlist_titles"
        const val EXTRA_PLAYLIST_INDEX = "extra_playlist_index"

        fun createLaunchIntent(context: Context): Intent {
            return Intent(context, PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }

        private const val STATE_USER_ORIENTATION = "state_user_orientation"
        private const val STATE_PLAYLIST_INDEX = "state_playlist_index"
        private const val SEEK_JUMP_MS = 10_000L
        private const val SCRUB_TOLERANCE_DP = 2.0
        private const val UI_UPDATE_INTERVAL_MS = 250L
        private const val OVERLAY_AUTO_HIDE_MS = 2500L
        private const val OVERLAY_FADE_OUT_MS = 300L
        private const val GESTURE_TEXT_HIDE_MS = 1000L
        private const val SWIPE_SEEK_MAX_RANGE_MS = 10 * 60 * 1000L
        private const val LOADING_SPINNER_DELAY_MS = 150L
        private const val PREFS = "nsplayer_prefs"
        private const val KEY_SUBTITLE_ENABLED = "subtitle_enabled"
        private const val KEY_SUBTITLE_LANGUAGE = "subtitle_language"
        private const val KEY_SUBTITLE_ENCODING = "subtitle_encoding"
        private const val KEY_SUBTITLE_VIDEO_URI = "subtitle_video_uri"
        private const val KEY_SUBTITLE_URI = "subtitle_uri"
        private const val KEY_SUBTITLE_LABEL = "subtitle_label"
        private const val KEY_SUBTITLE_MIME = "subtitle_mime"
        private const val KEY_SUBTITLE_EXT = "subtitle_ext"
        private const val KEY_SUBTITLE_SELECTION_MODE = "subtitle_selection_mode"
        private const val KEY_PLAYBACK_SPEED = "playback_speed"
        private const val KEY_REPEAT_MODE = "playback_repeat_mode"
        private const val KEY_SHUFFLE_ENABLED = "playback_shuffle_enabled"
        private const val KEY_RESUME_PREFIX = "resume_pos_"
        private const val KEY_RESUME_DURATION_PREFIX = "resume_dur_"
        private const val ENCODING_UTF8 = "UTF-8"
        private const val ENCODING_EUC_KR = "EUC-KR"
        private const val ENCODING_CP949 = "CP949"
        private const val RESUME_PROMPT_MS = 2_500L
        private const val PLAYBACK_NOTIFICATION_CHANNEL_ID = "playback"
        private const val PLAYBACK_NOTIFICATION_ID = 1001
        private const val EXTRA_OPENED_FROM_NOTIFICATION =
            "com.nshell.nsplayer.extra.OPENED_FROM_NOTIFICATION"
        private const val EXTRA_MEDIA_CONTROL = "com.nshell.nsplayer.extra.MEDIA_CONTROL"
        private const val MEDIA_CONTROL_PLAY_PAUSE = "play_pause"
        private const val MEDIA_CONTROL_PREVIOUS = "previous"
        private const val MEDIA_CONTROL_NEXT = "next"
        private val SUBTITLE_MIME_TYPES = arrayOf(
            "text/*",
            "application/x-subrip",
            "application/octet-stream",
            "text/vtt",
            "text/x-ssa",
            "application/x-ass",
            "application/x-ssa"
        )
    }
}
