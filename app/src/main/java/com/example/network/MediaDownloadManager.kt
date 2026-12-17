package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.DocumentsContract
import com.example.data.local.DownloadHistoryDao
import com.example.data.local.DownloadHistoryEntity
import com.example.data.local.DownloadTaskDao
import com.example.data.local.DownloadTaskItem
import com.example.data.local.DownloadedMedia
import com.example.data.local.DownloadedMediaDao
import com.example.data.repository.SettingsRepository
import com.example.service.DownloadForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class MediaDownloadManager(
    private val context: Context,
    private val downloadTaskDao: DownloadTaskDao,
    private val downloadedMediaDao: DownloadedMediaDao,
    private val downloadHistoryDao: DownloadHistoryDao,
    private val settingsRepository: SettingsRepository
) {

    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val queueMutex = Mutex()
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, Call>()
    private val pausedTasks = ConcurrentHashMap.newKeySet<String>()
    private val cancelledTasks = ConcurrentHashMap.newKeySet<String>()

    private val _isServiceActive = MutableStateFlow(false)
    val isServiceActive: StateFlow<Boolean> = _isServiceActive.asStateFlow()

    init {
        scope.launch {
            downloadTaskDao.requeueInterruptedDownloads()
            checkAndProcessQueue()
        }
    }

    suspend fun enqueueDownload(
        videoInfo: ExtractedVideoInfo,
        formatOption: VideoFormatOption,
        includeSubtitles: Boolean = false,
        selectedSubtitle: SubtitleOption? = null
    ): String {
        val taskId = UUID.randomUUID().toString()
        val targetDir = settingsRepository.getEffectiveDownloadDirectory()
        val sanitizedTitle = videoInfo.title.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().take(60)
            .ifBlank { "youtube_${videoInfo.videoId}" }
        val ext = formatOption.container
        val destFile = File(targetDir, "${sanitizedTitle}_${taskId.take(4)}.$ext")

        val task = DownloadTaskItem(
            id = taskId,
            title = videoInfo.title,
            author = videoInfo.author,
            url = formatOption.downloadUrl,
            audioStreamUrl = formatOption.audioStreamUrl,
            sourceVideoUrl = videoInfo.originalUrl,
            userAgent = formatOption.userAgent,
            mediaType = formatOption.mediaType,
            formatLabel = formatOption.label,
            resolutionOrBitrate = formatOption.resolutionOrBitrate,
            thumbnailUrl = videoInfo.thumbnailUrl,
            targetExtension = ext,
            status = "QUEUED",
            progressPercent = 0,
            downloadedBytes = 0,
            totalBytes = formatOption.estimatedSizeBytes,
            speedFormatted = "0 KB/s",
            etaFormatted = "--",
            includeSubtitles = includeSubtitles,
            subtitleLanguage = selectedSubtitle?.languageName,
            subtitleUrl = selectedSubtitle?.url,
            destinationDirectory = settingsRepository.getCustomSafTreeUri()?.toString() ?: targetDir.absolutePath,
            destinationFilePath = destFile.absolutePath,
            createdAt = System.currentTimeMillis()
        )

        downloadTaskDao.insertTask(task)
        triggerQueueProcessing()
        return taskId
    }

    suspend fun enqueuePlaylist(
        playlistInfo: ExtractedPlaylistInfo,
        formatOption: VideoFormatOption
    ): List<String> {
        val taskIds = mutableListOf<String>()
        val targetDir = settingsRepository.getEffectiveDownloadDirectory()

        for (item in playlistInfo.items) {
            val taskId = UUID.randomUUID().toString()
            val sanitizedTitle = item.title.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().take(60)
                .ifBlank { "youtube_${item.videoId}" }
            val ext = formatOption.container
            val destFile = File(targetDir, "${sanitizedTitle}_${taskId.take(4)}.$ext")

            val task = DownloadTaskItem(
                id = taskId,
                title = item.title,
                author = item.author,
                url = "yt_resolve://${item.videoId}",
                audioStreamUrl = null,
                sourceVideoUrl = item.originalUrl,
                userAgent = "",
                mediaType = formatOption.mediaType,
                formatLabel = formatOption.label,
                resolutionOrBitrate = formatOption.resolutionOrBitrate,
                thumbnailUrl = item.thumbnailUrl,
                targetExtension = ext,
                status = "QUEUED",
                progressPercent = 0,
                downloadedBytes = 0,
                totalBytes = formatOption.estimatedSizeBytes,
                speedFormatted = "0 KB/s",
                etaFormatted = "--",
                includeSubtitles = false,
                destinationDirectory = settingsRepository.getCustomSafTreeUri()?.toString() ?: targetDir.absolutePath,
                destinationFilePath = destFile.absolutePath,
                createdAt = System.currentTimeMillis()
            )
            downloadTaskDao.insertTask(task)
            taskIds.add(taskId)
        }

        triggerQueueProcessing()
        return taskIds
    }

    fun pauseDownload(taskId: String) {
        pausedTasks.add(taskId)
        activeCalls.remove(taskId)?.cancel()
        activeJobs.remove(taskId)?.cancel()
        scope.launch {
            downloadTaskDao.markTaskPaused(taskId)
            updateForegroundServiceState()
            checkAndProcessQueue()
        }
    }

    fun resumeDownload(taskId: String) {
        pausedTasks.remove(taskId)
        cancelledTasks.remove(taskId)
        scope.launch {
            downloadTaskDao.updateTaskStatus(taskId, "QUEUED")
            checkAndProcessQueue()
        }
    }

    fun cancelDownload(taskId: String) {
        cancelledTasks.add(taskId)
        pausedTasks.remove(taskId)
        activeCalls.remove(taskId)?.cancel()
        activeJobs.remove(taskId)?.cancel()
        scope.launch {
            val task = downloadTaskDao.getTaskById(taskId)
            if (task != null) {
                deleteTaskFiles(task)
                downloadTaskDao.deleteTaskById(taskId)
            }
            updateForegroundServiceState()
            checkAndProcessQueue()
        }
    }

    fun retryDownload(taskId: String) {
        pausedTasks.remove(taskId)
        cancelledTasks.remove(taskId)
        scope.launch {
            val task = downloadTaskDao.getTaskById(taskId)
            if (task != null) {
                deleteTaskFiles(task)
            }
            downloadTaskDao.updateTaskStatus(taskId, "QUEUED")
            downloadTaskDao.updateTaskProgress(taskId, 0, 0, task?.totalBytes ?: 0L, "0 KB/s", "--")
            checkAndProcessQueue()
        }
    }

    fun pauseAll() {
        scope.launch {
            val snapshot = downloadTaskDao.getActiveQueueTasksSnapshot()
            for (task in snapshot) {
                if (task.status == "DOWNLOADING" || task.status == "QUEUED") {
                    pausedTasks.add(task.id)
                    activeCalls.remove(task.id)?.cancel()
                    activeJobs.remove(task.id)?.cancel()
                    downloadTaskDao.markTaskPaused(task.id)
                }
            }
            updateForegroundServiceState()
        }
    }

    fun resumeAll() {
        scope.launch {
            val snapshot = downloadTaskDao.getActiveQueueTasksSnapshot()
            for (task in snapshot) {
                if (task.status == "PAUSED") {
                    pausedTasks.remove(task.id)
                    cancelledTasks.remove(task.id)
                    downloadTaskDao.updateTaskStatus(task.id, "QUEUED")
                }
            }
            checkAndProcessQueue()
        }
    }

    fun cancelAllActive() {
        scope.launch {
            val snapshot = downloadTaskDao.getActiveQueueTasksSnapshot()
            for (task in snapshot) {
                cancelledTasks.add(task.id)
                pausedTasks.remove(task.id)
                activeCalls.remove(task.id)?.cancel()
                activeJobs.remove(task.id)?.cancel()
                deleteTaskFiles(task)
                downloadTaskDao.deleteTaskById(task.id)
            }
            updateForegroundServiceState()
        }
    }

    fun retryAllFailed() {
        scope.launch {
            downloadTaskDao.retryAllFailedTasks()
            checkAndProcessQueue()
        }
    }

    fun clearFailed() {
        scope.launch {
            downloadTaskDao.clearFailedTasks()
        }
    }

    private fun deleteTaskFiles(task: DownloadTaskItem) {
        val destFile = File(task.destinationFilePath)
        if (destFile.exists()) destFile.delete()
        File(destFile.parentFile, "${destFile.name}.done").takeIf { it.exists() }?.delete()
        val muxCache = settingsRepository.getWorkingCacheDirectory()
        listOf("vid_${task.id}.mp4", "vid_${task.id}.webm", "aud_${task.id}.m4a", "aud_${task.id}.webm")
            .forEach { name ->
                File(muxCache, name).takeIf { it.exists() }?.delete()
                File(muxCache, "$name.done").takeIf { it.exists() }?.delete()
            }
    }

    private fun triggerQueueProcessing() {
        scope.launch {
            checkAndProcessQueue()
        }
    }

    private suspend fun checkAndProcessQueue() {
        queueMutex.withLock {
            val maxConcurrent = settingsRepository.settings.value.maxConcurrentDownloads.coerceAtLeast(1)
            while (activeJobs.size < maxConcurrent) {
                val nextTask = downloadTaskDao.getNextQueuedTask() ?: break
                if (pausedTasks.contains(nextTask.id) || cancelledTasks.contains(nextTask.id)) break
                if (activeJobs.containsKey(nextTask.id)) break
                startDownloadTask(nextTask)
            }
            updateForegroundServiceState()
        }
    }

    private fun updateForegroundServiceState(title: String? = null, progress: Int = 0, speed: String = "") {
        val bgEnabled = settingsRepository.settings.value.backgroundDownloadEnabled
        if (!bgEnabled || activeJobs.isEmpty()) {
            _isServiceActive.value = false
            try {
                DownloadForegroundService.stop(context)
            } catch (_: Throwable) {
            }
        } else {
            _isServiceActive.value = true
            if (title != null) {
                try {
                    DownloadForegroundService.start(context, title, progress, speed)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

    private fun startDownloadTask(initialTask: DownloadTaskItem) {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var task = initialTask
            _isServiceActive.value = true
            downloadTaskDao.updateTaskStatus(task.id, "DOWNLOADING")
            updateForegroundServiceState(task.title, 0, "Connecting...")

            try {
                // If this task came from a playlist batch, resolve its real YouTube stream URLs first
                if (task.url.startsWith("yt_resolve://")) {
                    task = refreshTaskStreamUrls(task)
                }

                if (task.url.isBlank()) {
                    throw IllegalStateException("Empty stream URL.")
                }

                // 1. Download Thumbnail locally if enabled
                val localThumbnailPath = if (settingsRepository.settings.value.autoDownloadThumbnails) {
                    downloadThumbnailLocally(task.thumbnailUrl, task.id)
                } else ""

                // 2. Download Real Subtitles (.srt) if requested
                val localSubtitlePath = if (task.includeSubtitles && !task.subtitleUrl.isNullOrBlank() && task.subtitleLanguage != null) {
                    downloadRealSubtitleFile(task.subtitleUrl, task.subtitleLanguage, task.id)
                } else null

                val destFile = File(task.destinationFilePath)
                destFile.parentFile?.mkdirs()

                // 3. Download stream(s) with automatic 1-time stream URL refresh if CDN returns 403/410
                var retriedFreshUrls = false
                while (true) {
                    try {
                        val userAgent = task.userAgent.ifBlank {
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
                        }
                        val audioUrl = task.audioStreamUrl
                        val currentDestFile = File(task.destinationFilePath)
                        currentDestFile.parentFile?.mkdirs()

                        if (task.mediaType == "VIDEO" && !audioUrl.isNullOrBlank()) {
                            val muxCache = settingsRepository.getWorkingCacheDirectory()
                            val isWebmTarget = task.targetExtension.equals("webm", ignoreCase = true)
                            val tempVideo = File(muxCache, "vid_${task.id}.${if (isWebmTarget) "webm" else "mp4"}")
                            val tempAudio = File(muxCache, "aud_${task.id}.${if (isWebmTarget) "webm" else "m4a"}")

                            downloadStreamToFile(
                                task = task,
                                streamUrl = task.url,
                                userAgent = userAgent,
                                outputFile = tempVideo,
                                progressStart = 0,
                                progressSpan = 80
                            )

                            if (!isActive || pausedTasks.contains(task.id)) return@launch

                            downloadStreamToFile(
                                task = task,
                                streamUrl = audioUrl,
                                userAgent = userAgent,
                                outputFile = tempAudio,
                                progressStart = 80,
                                progressSpan = 15
                            )

                            if (!isActive || pausedTasks.contains(task.id)) return@launch

                            downloadTaskDao.updateTaskProgress(
                                task.id,
                                96,
                                currentDestFile.length(),
                                task.totalBytes.coerceAtLeast(tempVideo.length() + tempAudio.length()),
                                "Muxing HD...",
                                "~2s"
                            )
                            updateForegroundServiceState(task.title, 96, "Muxing HD...")

                            val muxOk = MediaMuxerHelper.muxVideoAndAudio(tempVideo, tempAudio, currentDestFile)
                            tempVideo.delete()
                            tempAudio.delete()
                            File(tempVideo.parentFile, "${tempVideo.name}.done").delete()
                            File(tempAudio.parentFile, "${tempAudio.name}.done").delete()

                            if (!muxOk || !currentDestFile.exists() || currentDestFile.length() == 0L) {
                                throw IllegalStateException("Failed to mux HD video and audio tracks.")
                            }
                        } else {
                            downloadStreamToFile(
                                task = task,
                                streamUrl = task.url,
                                userAgent = userAgent,
                                outputFile = currentDestFile,
                                progressStart = 0,
                                progressSpan = 100
                            )
                        }
                        break
                    } catch (httpErr: HttpStatusException) {
                        if (!retriedFreshUrls &&
                            (httpErr.code == 403 || httpErr.code == 410) &&
                            task.sourceVideoUrl.isNotBlank()
                        ) {
                            retriedFreshUrls = true
                            updateForegroundServiceState(task.title, 0, "Refreshing stream...")
                            deleteTaskFiles(task)
                            task = refreshTaskStreamUrls(task)
                        } else {
                            throw httpErr
                        }
                    }
                }

                if (!isActive || pausedTasks.contains(task.id) || cancelledTasks.contains(task.id)) return@launch

                // 4. If user selected a Custom SAF Folder (content://...), copy the finished file there
                val finalSourceFile = File(task.destinationFilePath)
                File(finalSourceFile.parentFile, "${finalSourceFile.name}.done").takeIf { it.exists() }?.delete()
                val safTreeUri = settingsRepository.getCustomSafTreeUri()
                var finalMediaPath = finalSourceFile.absolutePath
                val finalFileSize = finalSourceFile.length()

                if (safTreeUri != null) {
                    val mimeType = when (task.targetExtension.lowercase()) {
                        "mp4" -> "video/mp4"
                        "m4a" -> "audio/mp4"
                        "webm" -> if (task.mediaType == "VIDEO") "video/webm" else "audio/webm"
                        else -> "application/octet-stream"
                    }
                    val savedUri = copyFileToSafTree(
                        treeUri = safTreeUri,
                        sourceFile = finalSourceFile,
                        mimeType = mimeType,
                        displayName = finalSourceFile.name
                    )
                    if (savedUri != null) {
                        finalMediaPath = savedUri.toString()
                        finalSourceFile.delete() // Clean up staging cache file
                    }

                    // Also export .srt subtitle file to the custom folder if present
                    if (!localSubtitlePath.isNullOrBlank()) {
                        val subFile = File(localSubtitlePath)
                        if (subFile.exists()) {
                            copyFileToSafTree(
                                treeUri = safTreeUri,
                                sourceFile = subFile,
                                mimeType = "application/x-subrip",
                                displayName = "${finalSourceFile.nameWithoutExtension}_${task.subtitleLanguage ?: "sub"}.srt"
                            )
                        }
                    }
                }

                // 5. Mark task completed & insert into Library database
                downloadTaskDao.updateTaskProgress(
                    task.id,
                    100,
                    finalFileSize,
                    finalFileSize,
                    "Done",
                    "0s"
                )
                downloadTaskDao.updateTaskStatus(task.id, "COMPLETED")

                val media = DownloadedMedia(
                    title = task.title,
                    author = task.author,
                    videoUrl = task.sourceVideoUrl.ifBlank { task.url },
                    mediaType = task.mediaType,
                    formatName = task.formatLabel,
                    filePath = finalMediaPath,
                    thumbnailPath = localThumbnailPath,
                    thumbnailUrl = task.thumbnailUrl,
                    durationSeconds = 0, // Read cleanly from ExoPlayer on play
                    fileSizeBytes = finalFileSize,
                    subtitlePath = localSubtitlePath,
                    subtitleLanguage = task.subtitleLanguage,
                    downloadTimestamp = System.currentTimeMillis()
                )
                downloadedMediaDao.insertMedia(media)

                downloadHistoryDao.insertHistory(
                    DownloadHistoryEntity(
                        taskId = task.id,
                        title = task.title,
                        author = task.author,
                        mediaType = task.mediaType,
                        formatLabel = task.formatLabel,
                        bytesTransferred = finalFileSize,
                        networkType = getActiveNetworkType(),
                        status = "COMPLETED",
                        thumbnailUrl = task.thumbnailUrl,
                        timestamp = System.currentTimeMillis()
                    )
                )

            } catch (e: Exception) {
                if (e !is CancellationException &&
                    isActive &&
                    !pausedTasks.contains(task.id) &&
                    !cancelledTasks.contains(task.id)
                ) {
                    val errorMsg = e.message ?: "Download failed"
                    downloadTaskDao.markTaskFailed(task.id, errorMsg)
                    downloadHistoryDao.insertHistory(
                        DownloadHistoryEntity(
                            taskId = task.id,
                            title = task.title,
                            author = task.author,
                            mediaType = task.mediaType,
                            formatLabel = task.formatLabel,
                            bytesTransferred = downloadTaskDao.getTaskById(task.id)?.downloadedBytes ?: 0L,
                            networkType = getActiveNetworkType(),
                            status = "FAILED",
                            thumbnailUrl = task.thumbnailUrl,
                            timestamp = System.currentTimeMillis()
                        )
                    )
                }
            } finally {
                activeCalls.remove(task.id)
                activeJobs.remove(task.id)
                updateForegroundServiceState()
                checkAndProcessQueue()
            }
        }

        activeJobs[initialTask.id] = job
        job.start()
    }

    private suspend fun refreshTaskStreamUrls(task: DownloadTaskItem): DownloadTaskItem {
        val resolved = YoutubeExtractor.fetchVideoInfo(task.sourceVideoUrl).getOrThrow()
        val desiredHeight = Regex("(\\d{3,4})p").find(task.formatLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val chosenFormat = if (task.mediaType == "AUDIO") {
            resolved.audioFormats.firstOrNull { it.container.equals(task.targetExtension, ignoreCase = true) }
                ?: resolved.audioFormats.firstOrNull { it.container == "m4a" }
                ?: resolved.audioFormats.firstOrNull()
        } else {
            resolved.videoFormats.firstOrNull {
                desiredHeight != null && it.height == desiredHeight && it.container.equals(task.targetExtension, ignoreCase = true)
            } ?: resolved.videoFormats.firstOrNull {
                desiredHeight != null && it.height == desiredHeight
            } ?: resolved.videoFormats.firstOrNull { it.height >= 1080 }
                ?: resolved.videoFormats.firstOrNull { it.height >= 720 }
                ?: resolved.videoFormats.firstOrNull()
        } ?: throw IllegalStateException("No compatible ${task.mediaType} stream found.")

        val updatedDest = File(
            File(task.destinationFilePath).parentFile ?: settingsRepository.getEffectiveDownloadDirectory(),
            "${task.title.replace(Regex("[^a-zA-Z0-9._ -]"), "_").trim().take(60).ifBlank { "youtube" }}_${task.id.take(4)}.${chosenFormat.container}"
        )

        val updatedTask = task.copy(
            url = chosenFormat.downloadUrl,
            audioStreamUrl = chosenFormat.audioStreamUrl,
            userAgent = chosenFormat.userAgent,
            formatLabel = chosenFormat.label,
            resolutionOrBitrate = chosenFormat.resolutionOrBitrate,
            targetExtension = chosenFormat.container,
            totalBytes = chosenFormat.estimatedSizeBytes,
            destinationFilePath = updatedDest.absolutePath
        )
        downloadTaskDao.updateTask(updatedTask)
        return updatedTask
    }

    private suspend fun downloadStreamToFile(
        task: DownloadTaskItem,
        streamUrl: String,
        userAgent: String,
        outputFile: File,
        progressStart: Int,
        progressSpan: Int
    ) {
        val doneMarker = File(outputFile.parentFile, "${outputFile.name}.done")
        if (doneMarker.exists() && outputFile.exists() && outputFile.length() > 0L) {
            return
        }

        var downloadedSoFar = if (outputFile.exists()) outputFile.length() else 0L
        var totalContentLength = -1L
        var lastTime = System.currentTimeMillis()
        var bytesSinceLastTime = 0L
        var resetAfter416 = false

        val isWebClient = userAgent.contains("Mozilla/5.0", ignoreCase = true) ||
            userAgent.contains("Cobalt", ignoreCase = true)

        while (currentCoroutineContext().isActive &&
            !pausedTasks.contains(task.id) &&
            !cancelledTasks.contains(task.id)
        ) {
            val requestBuilder = Request.Builder()
                .url(streamUrl)
                .header("User-Agent", userAgent)
                .header("Accept", "*/*")
                .header("Accept-Encoding", "identity")
            if (isWebClient) {
                requestBuilder.header("Origin", "https://www.youtube.com")
                requestBuilder.header("Referer", "https://www.youtube.com/")
            }
            if (downloadedSoFar > 0L) {
                requestBuilder.header("Range", "bytes=$downloadedSoFar-")
            }

            var completedStream = false
            val call = client.newCall(requestBuilder.build())
            activeCalls[task.id] = call

            try {
                call.execute().use { response ->
                    if (response.code == 416 && downloadedSoFar > 0L && !resetAfter416) {
                        resetAfter416 = true
                        downloadedSoFar = 0L
                        if (outputFile.exists()) outputFile.delete()
                        return@use
                    }

                    if (!response.isSuccessful && response.code != 206) {
                        throw HttpStatusException(response.code, "HTTP ${response.code} from stream server")
                    }

                    val append: Boolean
                    if (response.code == 206) {
                        val contentRange = response.header("Content-Range")
                        val parsedTotal = contentRange?.substringAfter("/", "")?.trim()?.toLongOrNull()
                        if (parsedTotal != null && parsedTotal > 0L) {
                            totalContentLength = parsedTotal
                        } else {
                            val remainingLen = response.body?.contentLength() ?: -1L
                            if (remainingLen > 0L) {
                                totalContentLength = downloadedSoFar + remainingLen
                            }
                        }
                        append = downloadedSoFar > 0L
                    } else {
                        val len = response.body?.contentLength() ?: -1L
                        if (len > 0L) {
                            totalContentLength = len
                        }
                        downloadedSoFar = 0L
                        append = false
                    }

                    val body = response.body ?: throw IllegalStateException("Empty response body")
                    val inputStream = body.byteStream()

                    FileOutputStream(outputFile, append).use { out ->
                        val buffer = ByteArray(32 * 1024)
                        var bytesRead: Int
                        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                            if (!currentCoroutineContext().isActive ||
                                pausedTasks.contains(task.id) ||
                                cancelledTasks.contains(task.id)
                            ) {
                                return
                            }
                            out.write(buffer, 0, bytesRead)
                            downloadedSoFar += bytesRead
                            bytesSinceLastTime += bytesRead

                            val now = System.currentTimeMillis()
                            val timeDiff = now - lastTime
                            if (timeDiff >= 450) {
                                val speedBytesPerSec = (bytesSinceLastTime * 1000) / timeDiff
                                val speedFormatted = formatSpeed(speedBytesPerSec)
                                val expectedTotal = if (totalContentLength > 0) totalContentLength else task.totalBytes.coerceAtLeast(downloadedSoFar)
                                val fraction = if (expectedTotal > 0) (downloadedSoFar.toFloat() / expectedTotal.toFloat()).coerceIn(0f, 1f) else 0.5f
                                val overallProgress = (progressStart + (fraction * progressSpan).toInt()).coerceIn(0, 99)
                                val remainingBytes = (expectedTotal - downloadedSoFar).coerceAtLeast(0L)
                                val etaSec = if (speedBytesPerSec > 0) remainingBytes / speedBytesPerSec else 0L
                                val etaFormatted = formatEta(etaSec)

                                downloadTaskDao.updateTaskProgress(
                                    task.id,
                                    overallProgress,
                                    downloadedSoFar,
                                    expectedTotal,
                                    speedFormatted,
                                    etaFormatted
                                )
                                updateForegroundServiceState(task.title, overallProgress, speedFormatted)

                                lastTime = now
                                bytesSinceLastTime = 0L
                            }
                        }
                    }
                    completedStream = true
                }
            } finally {
                activeCalls.remove(task.id, call)
            }

            if (completedStream) {
                try {
                    doneMarker.createNewFile()
                } catch (_: Exception) {
                }
                break
            }
        }
    }

    private fun copyFileToSafTree(
        treeUri: Uri,
        sourceFile: File,
        mimeType: String,
        displayName: String
    ): Uri? {
        return try {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            val targetDocUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                mimeType,
                displayName
            ) ?: return null

            context.contentResolver.openOutputStream(targetDocUri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out)
                }
            }
            targetDocUri
        } catch (e: Throwable) {
            e.printStackTrace()
            null
        }
    }

    private fun downloadThumbnailLocally(thumbnailUrl: String, taskId: String): String {
        if (thumbnailUrl.isBlank()) return ""
        return try {
            val thumbDir = settingsRepository.getThumbnailsDirectory()
            val thumbFile = File(thumbDir, "thumb_$taskId.jpg")
            val request = Request.Builder().url(thumbnailUrl).build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    response.body?.byteStream()?.use { input ->
                        FileOutputStream(thumbFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    thumbFile.absolutePath
                } else {
                    ""
                }
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun downloadRealSubtitleFile(subtitleUrl: String, languageName: String, taskId: String): String? {
        val srtContent = YoutubeExtractor.fetchAndConvertSubtitlesToSrt(subtitleUrl)
        if (srtContent.isNullOrBlank()) return null

        return try {
            val subDir = settingsRepository.getSubtitlesDirectory()
            val safeLang = languageName.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val subFile = File(subDir, "sub_${taskId}_$safeLang.srt")
            subFile.writeText(srtContent)
            subFile.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        return when {
            bytesPerSec >= 1024 * 1024 -> String.format("%.1f MB/s", bytesPerSec / (1024.0 * 1024.0))
            bytesPerSec >= 1024 -> String.format("%.0f KB/s", bytesPerSec / 1024.0)
            else -> "$bytesPerSec B/s"
        }
    }

    private fun formatEta(seconds: Long): String {
        return when {
            seconds <= 0 -> "--"
            seconds >= 3600 -> String.format("%dh %02dm", seconds / 3600, (seconds % 3600) / 60)
            seconds >= 60 -> String.format("%dm %02ds", seconds / 60, seconds % 60)
            else -> "${seconds}s"
        }
    }

    private fun getActiveNetworkType(): String {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "Other"
            val network = cm.activeNetwork ?: return "Other"
            val caps = cm.getNetworkCapabilities(network) ?: return "Other"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
                else -> "Other"
            }
        } catch (_: Throwable) {
            "Other"
        }
    }
}
