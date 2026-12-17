package com.example.player

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.net.Uri
import android.view.SurfaceHolder
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.example.data.local.DownloadedMedia
import com.example.data.repository.EqualizerSettings
import com.example.data.repository.SettingsRepository
import com.example.network.YoutubeExtractor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.regex.Pattern

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

data class SubtitleCue(
    val startTimeMs: Long,
    val endTimeMs: Long,
    val text: String
)

data class PlayerState(
    val currentMedia: DownloadedMedia? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val repeatMode: RepeatMode = RepeatMode.ALL,
    val isShuffleEnabled: Boolean = false,
    val currentSubtitleText: String? = null,
    val isVideoPlayingFullscreen: Boolean = false,
    val playbackError: String? = null
)

@OptIn(UnstableApi::class, FlowPreview::class)
class MediaPlaybackManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository
) {

    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private var exoPlayer: ExoPlayer? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var videoSurfaceHolder: SurfaceHolder? = null

    private var progressTrackingJob: Job? = null
    private var subtitleLoadJob: Job? = null
    private var activeAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private val playlistQueue = mutableListOf<DownloadedMedia>()
    private var currentQueueIndex = 0
    private var activeStreamHeaders: Map<String, String> = emptyMap()
    private var activeAudioStreamUrl: String? = null

    private val parsedSubtitles = mutableListOf<SubtitleCue>()

    private val _playerState = MutableStateFlow(PlayerState())
    val playerState: StateFlow<PlayerState> = _playerState.asStateFlow()

    init {
        scope.launch {
            settingsRepository.equalizerSettings
                .debounce(50)
                .collect { eqSettings ->
                    applyEqualizerSettings(eqSettings)
                }
        }
    }

    fun attachVideoSurface(holder: SurfaceHolder?) {
        videoSurfaceHolder = holder
        try {
            val player = exoPlayer ?: return
            if (holder != null) {
                player.setVideoSurfaceHolder(holder)
                val size = player.videoSize
                if (size.width > 0 && size.height > 0) {
                    _playerState.value = _playerState.value.copy(
                        videoWidth = size.width,
                        videoHeight = size.height
                    )
                }
            } else {
                player.clearVideoSurface()
            }
        } catch (_: Throwable) {
        }
    }

    fun setPlaylist(items: List<DownloadedMedia>, startIndex: Int = 0) {
        playlistQueue.clear()
        playlistQueue.addAll(items)
        currentQueueIndex = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        if (items.isNotEmpty()) {
            playMedia(items[currentQueueIndex])
        }
    }

    fun playSingleStream(
        media: DownloadedMedia,
        audioStreamUrl: String? = null,
        streamHeaders: Map<String, String> = emptyMap()
    ) {
        playlistQueue.clear()
        playlistQueue.add(media)
        currentQueueIndex = 0
        playMedia(media, audioStreamUrl, streamHeaders)
    }

    fun playMedia(
        media: DownloadedMedia,
        audioStreamUrl: String? = null,
        streamHeaders: Map<String, String> = emptyMap()
    ) {
        releasePlayer()
        activeStreamHeaders = streamHeaders
        activeAudioStreamUrl = audioStreamUrl

        val isRemoteUrl = media.filePath.startsWith("http://", ignoreCase = true) ||
            media.filePath.startsWith("https://", ignoreCase = true)
        val isContentUri = media.filePath.startsWith("content://", ignoreCase = true)

        val mediaUri: Uri = when {
            isRemoteUrl -> Uri.parse(media.filePath)
            isContentUri -> {
                val parsed = Uri.parse(media.filePath)
                val accessible = try {
                    context.contentResolver.openFileDescriptor(parsed, "r")?.use { true } ?: false
                } catch (_: Exception) {
                    false
                }
                if (!accessible) {
                    _playerState.value = _playerState.value.copy(
                        currentMedia = media,
                        isPlaying = false,
                        isBuffering = false,
                        playbackError = "Media file is inaccessible or removed from selected folder."
                    )
                    return
                }
                parsed
            }
            else -> {
                val file = File(media.filePath)
                if (!file.exists()) {
                    _playerState.value = _playerState.value.copy(
                        currentMedia = media,
                        isPlaying = false,
                        isBuffering = false,
                        playbackError = "Media file not found on storage."
                    )
                    return
                }
                Uri.fromFile(file)
            }
        }

        _playerState.value = _playerState.value.copy(
            currentMedia = media,
            isPlaying = false,
            isBuffering = true,
            currentPositionMs = 0L,
            durationMs = media.durationSeconds * 1000L,
            videoWidth = 0,
            videoHeight = 0,
            playbackError = null
        )

        loadSubtitles(media.subtitlePath)

        try {
            val userAgent = streamHeaders["User-Agent"]
                ?.takeIf { it.isNotBlank() }
                ?: "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36"

            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(userAgent)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(25_000)
                .setAllowCrossProtocolRedirects(true)
            val otherHeaders = streamHeaders.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            if (otherHeaders.isNotEmpty()) {
                httpFactory.setDefaultRequestProperties(otherHeaders)
            }

            val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)

            val player = ExoPlayer.Builder(context)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .setUsage(C.USAGE_MEDIA)
                        .build(),
                    true
                )
                .build()

            exoPlayer = player
            player.playbackParameters = PlaybackParameters(_playerState.value.playbackSpeed)

            if (media.mediaType == "VIDEO" && videoSurfaceHolder != null) {
                player.setVideoSurfaceHolder(videoSurfaceHolder)
            }

            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (exoPlayer !== player) return
                    when (playbackState) {
                        Player.STATE_BUFFERING -> {
                            _playerState.value = _playerState.value.copy(isBuffering = true)
                        }
                        Player.STATE_READY -> {
                            val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                                ?: (media.durationSeconds * 1000L)
                            _playerState.value = _playerState.value.copy(
                                isBuffering = false,
                                isPlaying = player.isPlaying,
                                durationMs = dur
                            )
                            setupAudioEffects(player.audioSessionId)
                            startProgressTracker()
                        }
                        Player.STATE_ENDED -> {
                            _playerState.value = _playerState.value.copy(isBuffering = false)
                            handleTrackCompletion()
                        }
                        Player.STATE_IDLE -> Unit
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (exoPlayer !== player) return
                    _playerState.value = _playerState.value.copy(isPlaying = isPlaying)
                    if (isPlaying) {
                        startProgressTracker()
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (exoPlayer !== player) return
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        _playerState.value = _playerState.value.copy(
                            videoWidth = videoSize.width,
                            videoHeight = videoSize.height
                        )
                    }
                }

                override fun onAudioSessionIdChanged(audioSessionId: Int) {
                    if (exoPlayer !== player) return
                    setupAudioEffects(audioSessionId)
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (exoPlayer !== player) return
                    _playerState.value = _playerState.value.copy(
                        isPlaying = false,
                        isBuffering = false,
                        playbackError = "Playback failed (${error.errorCodeName}): ${error.localizedMessage ?: "Stream unreachable"}"
                    )
                }
            })

            val primarySource = ProgressiveMediaSource.Factory(dataSourceFactory)
                .createMediaSource(MediaItem.fromUri(mediaUri))

            if (!audioStreamUrl.isNullOrBlank() && media.mediaType == "VIDEO") {
                val audioSource = ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(audioStreamUrl)))
                player.setMediaSource(MergingMediaSource(primarySource, audioSource))
            } else {
                player.setMediaSource(primarySource)
            }

            player.prepare()
            player.playWhenReady = true
        } catch (e: Throwable) {
            _playerState.value = _playerState.value.copy(
                currentMedia = media,
                isPlaying = false,
                isBuffering = false,
                playbackError = "Could not open media stream for playback: ${e.message ?: "Unknown error"}"
            )
        }
    }

    fun togglePlayPause() {
        val player = exoPlayer ?: return
        if (player.isPlaying) {
            player.pause()
            _playerState.value = _playerState.value.copy(isPlaying = false)
        } else {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
            }
            player.play()
            _playerState.value = _playerState.value.copy(isPlaying = true)
            startProgressTracker()
        }
    }

    fun seekTo(positionMs: Long) {
        val player = exoPlayer ?: return
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it >= 0L } ?: _playerState.value.durationMs
        val safePos = positionMs.coerceIn(0L, dur.coerceAtLeast(0L))
        player.seekTo(safePos)
        _playerState.value = _playerState.value.copy(currentPositionMs = safePos)
        updateCurrentSubtitle(safePos)
    }

    fun setPlaybackSpeed(speed: Float) {
        exoPlayer?.let { player ->
            try {
                player.playbackParameters = PlaybackParameters(speed)
            } catch (_: Exception) {
            }
        }
        _playerState.value = _playerState.value.copy(playbackSpeed = speed)
    }

    fun toggleRepeatMode() {
        val nextMode = when (_playerState.value.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _playerState.value = _playerState.value.copy(repeatMode = nextMode)
    }

    fun toggleShuffle() {
        val newShuffle = !_playerState.value.isShuffleEnabled
        _playerState.value = _playerState.value.copy(isShuffleEnabled = newShuffle)
    }

    fun playNext() {
        if (playlistQueue.isEmpty()) return
        if (_playerState.value.isShuffleEnabled && playlistQueue.size > 1) {
            var nextIndex = (0 until playlistQueue.size).random()
            if (nextIndex == currentQueueIndex) {
                nextIndex = (nextIndex + 1) % playlistQueue.size
            }
            currentQueueIndex = nextIndex
        } else {
            currentQueueIndex = (currentQueueIndex + 1) % playlistQueue.size
        }
        playMedia(playlistQueue[currentQueueIndex], activeAudioStreamUrl, activeStreamHeaders)
    }

    fun playPrevious() {
        if (playlistQueue.isEmpty()) return
        val currentPos = exoPlayer?.currentPosition ?: 0L
        if (currentPos > 3000L) {
            seekTo(0L)
            return
        }
        currentQueueIndex = if (currentQueueIndex - 1 < 0) playlistQueue.size - 1 else currentQueueIndex - 1
        playMedia(playlistQueue[currentQueueIndex], activeAudioStreamUrl, activeStreamHeaders)
    }

    fun setVideoFullscreen(isFullscreen: Boolean) {
        _playerState.value = _playerState.value.copy(isVideoPlayingFullscreen = isFullscreen)
    }

    private fun handleTrackCompletion() {
        when (_playerState.value.repeatMode) {
            RepeatMode.ONE -> {
                exoPlayer?.seekTo(0L)
                exoPlayer?.play()
                _playerState.value = _playerState.value.copy(isPlaying = true)
            }
            RepeatMode.ALL -> {
                if (playlistQueue.size > 1) {
                    playNext()
                } else {
                    exoPlayer?.seekTo(0L)
                    exoPlayer?.play()
                    _playerState.value = _playerState.value.copy(isPlaying = true)
                }
            }
            RepeatMode.OFF -> {
                if (currentQueueIndex < playlistQueue.size - 1) {
                    playNext()
                } else {
                    _playerState.value = _playerState.value.copy(isPlaying = false, currentPositionMs = 0L)
                }
            }
        }
    }

    private fun startProgressTracker() {
        progressTrackingJob?.cancel()
        progressTrackingJob = scope.launch {
            while (isActive && exoPlayer != null) {
                val player = exoPlayer ?: break
                val currentPos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                    ?: _playerState.value.durationMs

                updateCurrentSubtitle(currentPos)

                _playerState.value = _playerState.value.copy(
                    currentPositionMs = currentPos,
                    durationMs = dur,
                    isPlaying = player.isPlaying
                )
                if (!player.isPlaying && player.playbackState != Player.STATE_BUFFERING) {
                    break
                }
                delay(300)
            }
        }
    }

    private fun loadSubtitles(subtitlePath: String?) {
        subtitleLoadJob?.cancel()
        parsedSubtitles.clear()
        _playerState.value = _playerState.value.copy(currentSubtitleText = null)

        if (subtitlePath.isNullOrBlank()) return

        subtitleLoadJob = scope.launch {
            val content = withContext(Dispatchers.IO) {
                try {
                    when {
                        subtitlePath.startsWith("http://", ignoreCase = true) ||
                            subtitlePath.startsWith("https://", ignoreCase = true) -> {
                            YoutubeExtractor.fetchAndConvertSubtitlesToSrt(subtitlePath)
                        }
                        subtitlePath.startsWith("content://", ignoreCase = true) -> {
                            context.contentResolver.openInputStream(Uri.parse(subtitlePath))
                                ?.bufferedReader()
                                ?.use { it.readText() }
                        }
                        else -> {
                            val subFile = File(subtitlePath)
                            if (subFile.exists()) subFile.readText() else null
                        }
                    }
                } catch (_: Exception) {
                    null
                }
            } ?: return@launch

            parseSrtContent(content)
        }
    }

    private fun parseSrtContent(content: String) {
        try {
            val normalized = content.replace("\r\n", "\n")
            val timePattern = Pattern.compile(
                "(\\d{2}):(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*(\\d{2}):(\\d{2}):(\\d{2})[,.](\\d{3})"
            )
            val blocks = normalized.split("\n\n")

            for (block in blocks) {
                val lines = block.lines().filter { it.isNotBlank() }
                val timeLineIdx = lines.indexOfFirst { timePattern.matcher(it).find() }
                if (timeLineIdx >= 0 && timeLineIdx + 1 < lines.size) {
                    val timeMatcher = timePattern.matcher(lines[timeLineIdx])
                    if (timeMatcher.find()) {
                        val startMs = parseTimeToMs(
                            timeMatcher.group(1)!!.toLong(),
                            timeMatcher.group(2)!!.toLong(),
                            timeMatcher.group(3)!!.toLong(),
                            timeMatcher.group(4)!!.toLong()
                        )
                        val endMs = parseTimeToMs(
                            timeMatcher.group(5)!!.toLong(),
                            timeMatcher.group(6)!!.toLong(),
                            timeMatcher.group(7)!!.toLong(),
                            timeMatcher.group(8)!!.toLong()
                        )
                        val text = lines.drop(timeLineIdx + 1).joinToString("\n")
                        parsedSubtitles.add(SubtitleCue(startMs, endMs, text))
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun parseTimeToMs(h: Long, m: Long, s: Long, ms: Long): Long {
        return (h * 3600 + m * 60 + s) * 1000 + ms
    }

    private fun updateCurrentSubtitle(currentPos: Long) {
        val cue = parsedSubtitles.firstOrNull { currentPos in it.startTimeMs..it.endTimeMs }
        _playerState.value = _playerState.value.copy(currentSubtitleText = cue?.text)
    }

    private fun setupAudioEffects(audioSessionId: Int) {
        if (audioSessionId == C.AUDIO_SESSION_ID_UNSET || audioSessionId == 0) return
        if (audioSessionId == activeAudioSessionId && equalizer != null) return
        activeAudioSessionId = audioSessionId

        scope.launch(Dispatchers.Default) {
            try {
                releaseAudioEffects()

                val eqSettings = settingsRepository.equalizerSettings.value
                equalizer = Equalizer(0, audioSessionId).apply {
                    enabled = eqSettings.isEnabled
                }
                bassBoost = BassBoost(0, audioSessionId).apply {
                    enabled = eqSettings.isEnabled
                    setStrength(eqSettings.bassBoostStrength.toShort())
                }
                virtualizer = Virtualizer(0, audioSessionId).apply {
                    enabled = eqSettings.isEnabled
                    setStrength(eqSettings.virtualizerStrength.toShort())
                }
                applyEqualizerSettingsSync(eqSettings)
            } catch (_: Throwable) {
                releaseAudioEffects()
            }
        }
    }

    fun applyEqualizerSettings(settings: EqualizerSettings) {
        scope.launch(Dispatchers.Default) {
            applyEqualizerSettingsSync(settings)
        }
    }

    @Synchronized
    private fun applyEqualizerSettingsSync(settings: EqualizerSettings) {
        try {
            equalizer?.enabled = settings.isEnabled
            bassBoost?.enabled = settings.isEnabled
            bassBoost?.setStrength(settings.bassBoostStrength.toShort())
            virtualizer?.enabled = settings.isEnabled
            virtualizer?.setStrength(settings.virtualizerStrength.toShort())

            equalizer?.let { eq ->
                val numBands = eq.numberOfBands.toInt().coerceAtMost(settings.bandLevels.size)
                for (i in 0 until numBands) {
                    val level = settings.bandLevels[i].toShort()
                    eq.setBandLevel(i.toShort(), level)
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun getEqualizerBandFrequencies(): List<Int> {
        val frequencies = mutableListOf<Int>()
        try {
            equalizer?.let { eq ->
                val count = eq.numberOfBands.toInt()
                for (i in 0 until count) {
                    frequencies.add(eq.getCenterFreq(i.toShort()) / 1000)
                }
            }
        } catch (_: Throwable) {
            return listOf(60, 230, 910, 3600, 14000)
        }
        return if (frequencies.isNotEmpty()) frequencies else listOf(60, 230, 910, 3600, 14000)
    }

    fun getBandRange(): Pair<Short, Short> {
        return try {
            val range = equalizer?.bandLevelRange
            if (range != null && range.size >= 2) {
                Pair(range[0], range[1])
            } else {
                Pair((-1000).toShort(), (1000).toShort())
            }
        } catch (_: Throwable) {
            Pair((-1000).toShort(), (1000).toShort())
        }
    }

    fun release() {
        releasePlayer()
    }

    private fun releasePlayer() {
        progressTrackingJob?.cancel()
        subtitleLoadJob?.cancel()
        activeAudioSessionId = C.AUDIO_SESSION_ID_UNSET
        releaseAudioEffects()
        try {
            exoPlayer?.stop()
        } catch (_: Throwable) {
        }
        try {
            exoPlayer?.release()
        } catch (_: Throwable) {
        }
        exoPlayer = null
    }

    @Synchronized
    private fun releaseAudioEffects() {
        try {
            equalizer?.release()
            bassBoost?.release()
            virtualizer?.release()
        } catch (_: Throwable) {
        }
        equalizer = null
        bassBoost = null
        virtualizer = null
    }
}


