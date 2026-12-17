package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.DownloadTaskItem
import com.example.data.local.DownloadedMedia
import com.example.data.local.MediaDatabase
import com.example.data.repository.AppSettings
import com.example.data.repository.EqualizerSettings
import com.example.data.repository.SettingsRepository
import com.example.data.repository.StorageLocationType
import com.example.network.ExtractedPlaylistInfo
import com.example.network.ExtractedVideoInfo
import com.example.network.MediaDownloadManager
import com.example.network.SubtitleOption
import com.example.network.VideoFormatOption
import com.example.network.YoutubeExtractor
import com.example.network.YoutubeSearchFilter
import com.example.network.YoutubeSearchItem
import com.example.player.MediaPlaybackManager
import com.example.player.PlayerState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

import android.os.StatFs
import com.example.data.local.DownloadHistoryEntity
import kotlinx.coroutines.flow.map

enum class AppNavScreen {
    DOWNLOAD,
    QUEUE,
    LIBRARY,
    STATS,
    SETTINGS
}

data class StorageUsageStats(
    val totalConsumedBytes: Long = 0L,
    val videoBytes: Long = 0L,
    val audioBytes: Long = 0L,
    val videoCount: Int = 0,
    val audioCount: Int = 0,
    val subtitleCount: Int = 0,
    val deviceAvailableBytes: Long = 0L,
    val deviceTotalBytes: Long = 0L
)

enum class LibraryFilter {
    ALL,
    AUDIO,
    VIDEO,
    FAVORITES
}

data class ExplorerTopic(
    val label: String,
    val query: String
)

sealed class ExplorerState {
    object Idle : ExplorerState()
    object Loading : ExplorerState()
    data class Success(val items: List<YoutubeSearchItem>, val query: String) : ExplorerState()
    data class Error(val message: String, val query: String) : ExplorerState()
}

sealed class UrlInspectState {
    object Idle : UrlInspectState()
    object Loading : UrlInspectState()
    data class VideoSuccess(val info: ExtractedVideoInfo) : UrlInspectState()
    data class PlaylistSuccess(val info: ExtractedPlaylistInfo) : UrlInspectState()
    data class Error(val message: String) : UrlInspectState()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        val EXPLORER_TOPICS = listOf(
            ExplorerTopic("Music", "lofi chill beats music"),
            ExplorerTopic("Tech", "android kotlin technology review"),
            ExplorerTopic("Podcasts", "science technology podcast full episode"),
            ExplorerTopic("4K Cinema", "4k hdr nature wildlife documentary"),
            ExplorerTopic("Gaming", "indie game soundtrack ost"),
            ExplorerTopic("Education", "physics cosmos documentary explained")
        )
    }

    private val database = MediaDatabase.getDatabase(application)
    private val downloadedMediaDao = database.downloadedMediaDao()
    private val downloadTaskDao = database.downloadTaskDao()
    private val downloadHistoryDao = database.downloadHistoryDao()

    val settingsRepository = SettingsRepository(application)
    val downloadManager = MediaDownloadManager(
        context = application,
        downloadTaskDao = downloadTaskDao,
        downloadedMediaDao = downloadedMediaDao,
        downloadHistoryDao = downloadHistoryDao,
        settingsRepository = settingsRepository
    )
    val playbackManager = MediaPlaybackManager(
        context = application,
        settingsRepository = settingsRepository
    )

    // Navigation & UI State
    private val _currentScreen = MutableStateFlow(AppNavScreen.DOWNLOAD)
    val currentScreen: StateFlow<AppNavScreen> = _currentScreen.asStateFlow()

    private val _isPlayerExpanded = MutableStateFlow(false)
    val isPlayerExpanded: StateFlow<Boolean> = _isPlayerExpanded.asStateFlow()

    private val _isEqualizerOpen = MutableStateFlow(false)
    val isEqualizerOpen: StateFlow<Boolean> = _isEqualizerOpen.asStateFlow()

    // URL Inspector & NewPipe-style YouTube Explorer State
    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _inspectState = MutableStateFlow<UrlInspectState>(UrlInspectState.Idle)
    val inspectState: StateFlow<UrlInspectState> = _inspectState.asStateFlow()

    private val _explorerFilter = MutableStateFlow(YoutubeSearchFilter.ALL)
    val explorerFilter: StateFlow<YoutubeSearchFilter> = _explorerFilter.asStateFlow()

    private val _selectedTopic = MutableStateFlow<String?>(EXPLORER_TOPICS.first().label)
    val selectedTopic: StateFlow<String?> = _selectedTopic.asStateFlow()

    private val _lastExplorerQuery = MutableStateFlow(EXPLORER_TOPICS.first().query)
    val lastExplorerQuery: StateFlow<String> = _lastExplorerQuery.asStateFlow()

    private val _explorerState = MutableStateFlow<ExplorerState>(ExplorerState.Idle)
    val explorerState: StateFlow<ExplorerState> = _explorerState.asStateFlow()

    private var searchJob: Job? = null
    private var inspectJob: Job? = null

    init {
        searchYouTube(EXPLORER_TOPICS.first().query, YoutubeSearchFilter.ALL)
    }

    // Library State
    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val allMedia: StateFlow<List<DownloadedMedia>> = downloadedMediaDao.getAllMedia()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredMedia: StateFlow<List<DownloadedMedia>> = combine(
        allMedia,
        _libraryFilter,
        _searchQuery
    ) { mediaList, filter, query ->
        mediaList.filter { media ->
            val matchesFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.AUDIO -> media.mediaType == "AUDIO"
                LibraryFilter.VIDEO -> media.mediaType == "VIDEO"
                LibraryFilter.FAVORITES -> media.isFavorite
            }
            val matchesQuery = query.isBlank() ||
                    media.title.contains(query, ignoreCase = true) ||
                    media.author.contains(query, ignoreCase = true)

            matchesFilter && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Queue State
    val allTasks: StateFlow<List<DownloadTaskItem>> = downloadTaskDao.getAllTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeTasks: StateFlow<List<DownloadTaskItem>> = downloadTaskDao.getActiveQueueTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Player State
    val playerState: StateFlow<PlayerState> = playbackManager.playerState
    val equalizerSettings: StateFlow<EqualizerSettings> = settingsRepository.equalizerSettings
    val appSettings: StateFlow<AppSettings> = settingsRepository.settings

    // Data Usage & Download History Stats
    val downloadHistory: StateFlow<List<DownloadHistoryEntity>> = downloadHistoryDao.getAllHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val storageUsageStats: StateFlow<StorageUsageStats> = allMedia
        .map { mediaList ->
            val videoItems = mediaList.filter { it.mediaType == "VIDEO" }
            val audioItems = mediaList.filter { it.mediaType == "AUDIO" }
            val videoBytes = videoItems.sumOf { it.fileSizeBytes }
            val audioBytes = audioItems.sumOf { it.fileSizeBytes }
            val subCount = mediaList.count { !it.subtitlePath.isNullOrBlank() }

            val (availBytes, totalBytes) = try {
                val dir = settingsRepository.getEffectiveDownloadDirectory()
                val statFs = StatFs(dir.absolutePath)
                Pair(statFs.availableBytes, statFs.totalBytes)
            } catch (_: Throwable) {
                Pair(0L, 0L)
            }

            StorageUsageStats(
                totalConsumedBytes = videoBytes + audioBytes,
                videoBytes = videoBytes,
                audioBytes = audioBytes,
                videoCount = videoItems.size,
                audioCount = audioItems.size,
                subtitleCount = subCount,
                deviceAvailableBytes = availBytes,
                deviceTotalBytes = totalBytes
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StorageUsageStats())

    fun clearDownloadHistory() {
        viewModelScope.launch {
            downloadHistoryDao.clearAllHistory()
        }
    }

    fun setScreen(screen: AppNavScreen) {
        _currentScreen.value = screen
    }

    fun setPlayerExpanded(expanded: Boolean) {
        _isPlayerExpanded.value = expanded
    }

    fun setEqualizerOpen(open: Boolean) {
        _isEqualizerOpen.value = open
    }

    fun setUrlInput(url: String) {
        _urlInput.value = url
    }

    fun setLibraryFilter(filter: LibraryFilter) {
        _libraryFilter.value = filter
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun submitInputOrSearch(input: String) {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return
        if (YoutubeExtractor.isYouTubeUrl(trimmed)) {
            inspectUrl(trimmed)
        } else {
            _selectedTopic.value = null
            _inspectState.value = UrlInspectState.Idle
            searchYouTube(trimmed, _explorerFilter.value)
        }
    }

    fun searchYouTube(
        query: String,
        filter: YoutubeSearchFilter = _explorerFilter.value
    ) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        _lastExplorerQuery.value = trimmed
        _explorerState.value = ExplorerState.Loading

        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val result = YoutubeExtractor.searchYouTube(trimmed, filter)
            result.onSuccess { items ->
                _explorerState.value = ExplorerState.Success(items = items, query = trimmed)
            }.onFailure { err ->
                _explorerState.value = ExplorerState.Error(
                    message = err.message ?: "Unable to search YouTube right now.",
                    query = trimmed
                )
            }
        }
    }

    fun setExplorerFilter(filter: YoutubeSearchFilter) {
        if (_explorerFilter.value == filter) return
        _explorerFilter.value = filter
        _inspectState.value = UrlInspectState.Idle
        searchYouTube(_lastExplorerQuery.value, filter)
    }

    fun selectExplorerTopic(topic: ExplorerTopic) {
        _selectedTopic.value = topic.label
        _inspectState.value = UrlInspectState.Idle
        searchYouTube(topic.query, _explorerFilter.value)
    }

    fun openSearchItem(item: YoutubeSearchItem) {
        inspectUrl(item.targetUrl)
    }

    fun clearInspection() {
        inspectJob?.cancel()
        _inspectState.value = UrlInspectState.Idle
    }

    fun inspectUrl(url: String) {
        val targetUrl = url.trim()
        if (targetUrl.isBlank()) return
        _urlInput.value = targetUrl
        _inspectState.value = UrlInspectState.Loading
        _currentScreen.value = AppNavScreen.DOWNLOAD

        inspectJob?.cancel()
        inspectJob = viewModelScope.launch {
            if (YoutubeExtractor.isPlaylistUrl(targetUrl)) {
                val result = YoutubeExtractor.fetchPlaylistInfo(targetUrl)
                result.onSuccess { info ->
                    _inspectState.value = UrlInspectState.PlaylistSuccess(info)
                }.onFailure { err ->
                    _inspectState.value = UrlInspectState.Error(err.message ?: "Failed to inspect playlist")
                }
            } else {
                val result = YoutubeExtractor.fetchVideoInfo(targetUrl)
                result.onSuccess { info ->
                    _inspectState.value = UrlInspectState.VideoSuccess(info)
                }.onFailure { err ->
                    _inspectState.value = UrlInspectState.Error(err.message ?: "Failed to inspect video URL")
                }
            }
        }
    }

    fun startDownload(
        videoInfo: ExtractedVideoInfo,
        formatOption: VideoFormatOption,
        includeSubtitles: Boolean,
        selectedSubtitle: SubtitleOption?
    ) {
        viewModelScope.launch {
            downloadManager.enqueueDownload(
                videoInfo = videoInfo,
                formatOption = formatOption,
                includeSubtitles = includeSubtitles,
                selectedSubtitle = selectedSubtitle
            )
            // Switch to Queue screen so the user can immediately observe progress
            _currentScreen.value = AppNavScreen.QUEUE
        }
    }

    fun startPlaylistConversion(
        playlistInfo: ExtractedPlaylistInfo,
        formatOption: VideoFormatOption
    ) {
        viewModelScope.launch {
            downloadManager.enqueuePlaylist(playlistInfo, formatOption)
            _currentScreen.value = AppNavScreen.QUEUE
        }
    }

    fun pauseTask(taskId: String) {
        downloadManager.pauseDownload(taskId)
    }

    fun resumeTask(taskId: String) {
        downloadManager.resumeDownload(taskId)
    }

    fun cancelTask(taskId: String) {
        downloadManager.cancelDownload(taskId)
    }

    fun retryTask(taskId: String) {
        downloadManager.retryDownload(taskId)
    }

    fun clearCompletedTasks() {
        viewModelScope.launch {
            downloadTaskDao.clearCompletedTasks()
        }
    }

    fun pauseAllTasks() {
        downloadManager.pauseAll()
    }

    fun resumeAllTasks() {
        downloadManager.resumeAll()
    }

    fun cancelAllActiveTasks() {
        downloadManager.cancelAllActive()
    }

    fun retryAllFailedTasks() {
        downloadManager.retryAllFailed()
    }

    fun clearFailedTasks() {
        downloadManager.clearFailed()
    }

    fun playCompletedTask(task: DownloadTaskItem) {
        val matchingMedia = allMedia.value.firstOrNull {
            it.title == task.title && it.mediaType == task.mediaType
        } ?: DownloadedMedia(
            id = -1L,
            title = task.title,
            author = task.author,
            videoUrl = task.sourceVideoUrl.ifBlank { task.url },
            mediaType = task.mediaType,
            formatName = task.formatLabel,
            filePath = task.destinationFilePath,
            thumbnailPath = "",
            thumbnailUrl = task.thumbnailUrl,
            durationSeconds = 0L,
            fileSizeBytes = task.totalBytes,
            subtitleLanguage = task.subtitleLanguage
        )
        playbackManager.playSingleStream(matchingMedia)
        _isPlayerExpanded.value = true
    }

    fun playResolvedStream(
        videoInfo: ExtractedVideoInfo,
        selectedFormat: VideoFormatOption?,
        selectedSubtitle: SubtitleOption?
    ) {
        val playableFormat = selectedFormat?.takeIf { it.downloadUrl.isNotBlank() }
            ?: videoInfo.videoFormats.firstOrNull { it.downloadUrl.isNotBlank() }
            ?: videoInfo.audioFormats.firstOrNull { it.downloadUrl.isNotBlank() }
            ?: return

        val chosenSub = selectedSubtitle ?: videoInfo.subtitles.firstOrNull()
        val transientMedia = DownloadedMedia(
            id = -1L,
            title = videoInfo.title,
            author = videoInfo.author,
            videoUrl = videoInfo.originalUrl,
            mediaType = playableFormat.mediaType,
            formatName = "${playableFormat.label} • Stream",
            filePath = playableFormat.downloadUrl,
            thumbnailPath = "",
            thumbnailUrl = videoInfo.thumbnailUrl,
            durationSeconds = videoInfo.durationSeconds,
            fileSizeBytes = playableFormat.estimatedSizeBytes,
            subtitlePath = chosenSub?.url,
            subtitleLanguage = chosenSub?.languageName,
            downloadTimestamp = System.currentTimeMillis()
        )
        val headers = buildMap {
            if (playableFormat.userAgent.isNotBlank()) {
                put("User-Agent", playableFormat.userAgent)
                if (playableFormat.userAgent.contains("Mozilla/5.0", ignoreCase = true) ||
                    playableFormat.userAgent.contains("Cobalt", ignoreCase = true)
                ) {
                    put("Origin", "https://www.youtube.com")
                    put("Referer", "https://www.youtube.com/")
                }
            }
        }
        playbackManager.playSingleStream(
            media = transientMedia,
            audioStreamUrl = playableFormat.audioStreamUrl,
            streamHeaders = headers
        )
        _isPlayerExpanded.value = true
    }

    fun playMedia(media: DownloadedMedia) {
        val list = filteredMedia.value
        val index = list.indexOfFirst { it.id == media.id }.coerceAtLeast(0)
        playbackManager.setPlaylist(list, index)
        _isPlayerExpanded.value = true
    }

    fun togglePlayPause() {
        playbackManager.togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        playbackManager.seekTo(positionMs)
    }

    fun playNext() {
        playbackManager.playNext()
    }

    fun playPrevious() {
        playbackManager.playPrevious()
    }

    fun toggleRepeat() {
        playbackManager.toggleRepeatMode()
    }

    fun toggleShuffle() {
        playbackManager.toggleShuffle()
    }

    fun setPlaybackSpeed(speed: Float) {
        playbackManager.setPlaybackSpeed(speed)
    }

    fun toggleFavorite(media: DownloadedMedia) {
        viewModelScope.launch {
            downloadedMediaDao.updateFavorite(media.id, !media.isFavorite)
        }
    }

    fun deleteMedia(media: DownloadedMedia) {
        viewModelScope.launch {
            downloadedMediaDao.deleteMedia(media)
            if (media.filePath.startsWith("content://")) {
                try {
                    android.provider.DocumentsContract.deleteDocument(
                        getApplication<Application>().contentResolver,
                        android.net.Uri.parse(media.filePath)
                    )
                } catch (_: Exception) {
                }
            } else {
                val file = java.io.File(media.filePath)
                if (file.exists()) file.delete()
            }
            val thumb = java.io.File(media.thumbnailPath)
            if (thumb.exists()) thumb.delete()
        }
    }

    fun updateStorageLocation(type: StorageLocationType, path: String = "") {
        settingsRepository.updateStorageLocation(type, path)
    }

    fun updateAutoThumbnails(enabled: Boolean) {
        settingsRepository.updateAutoDownloadThumbnails(enabled)
    }

    fun updateThemeMode(mode: String) {
        settingsRepository.updateThemeMode(mode)
    }

    fun updateBackgroundDownloadEnabled(enabled: Boolean) {
        settingsRepository.updateBackgroundDownloadEnabled(enabled)
    }

    fun updateMaxConcurrent(count: Int) {
        settingsRepository.updateMaxConcurrentDownloads(count)
    }

    fun updateEqualizer(settings: EqualizerSettings) {
        settingsRepository.updateEqualizer(settings)
    }

    override fun onCleared() {
        super.onCleared()
        playbackManager.release()
    }
}
