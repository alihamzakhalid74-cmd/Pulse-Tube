package com.example.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class VideoFormatOption(
    val id: String,
    val label: String,
    val resolutionOrBitrate: String,
    val mediaType: String, // "VIDEO" or "AUDIO"
    val container: String, // "mp4", "m4a", "webm"
    val estimatedSizeBytes: Long,
    val isHd: Boolean = false,
    val downloadUrl: String = "",
    val audioStreamUrl: String? = null,
    val userAgent: String = "",
    val height: Int = 0,
    val bitrate: Int = 0
)

data class SubtitleOption(
    val languageCode: String,
    val languageName: String,
    val format: String = "srt",
    val url: String = ""
)

data class ExtractedVideoInfo(
    val videoId: String,
    val title: String,
    val author: String,
    val authorUrl: String = "",
    val thumbnailUrl: String,
    val durationSeconds: Long = 0,
    val viewCountText: String = "",
    val videoFormats: List<VideoFormatOption>,
    val audioFormats: List<VideoFormatOption>,
    val subtitles: List<SubtitleOption>,
    val originalUrl: String
)

data class ExtractedPlaylistItem(
    val videoId: String,
    val title: String,
    val author: String,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val originalUrl: String
)

data class ExtractedPlaylistInfo(
    val playlistId: String,
    val title: String,
    val channelTitle: String,
    val videoCount: Int,
    val thumbnailUrl: String,
    val items: List<ExtractedPlaylistItem>
)

enum class YoutubeSearchFilter(val label: String, val spParam: String?) {
    ALL("All", null),
    VIDEOS("Videos", "EgIQAQ%3D%3D"),
    PLAYLISTS("Playlists", "EgIQAw%3D%3D")
}

sealed class YoutubeSearchItem {
    abstract val id: String
    abstract val title: String
    abstract val channelName: String
    abstract val thumbnailUrl: String
    abstract val targetUrl: String

    data class Video(
        override val id: String,
        override val title: String,
        override val channelName: String,
        override val thumbnailUrl: String,
        val durationText: String,
        val viewCountText: String,
        val publishedTimeText: String,
        val channelAvatarUrl: String = ""
    ) : YoutubeSearchItem() {
        override val targetUrl: String get() = "https://www.youtube.com/watch?v=$id"
    }

    data class Playlist(
        override val id: String,
        override val title: String,
        override val channelName: String,
        override val thumbnailUrl: String,
        val videoCountText: String
    ) : YoutubeSearchItem() {
        override val targetUrl: String get() = "https://www.youtube.com/playlist?list=$id"
    }
}

private data class InnerTubeClientProfile(
    val name: String,
    val clientId: String,
    val version: String,
    val userAgent: String,
    val isNativeMobileClient: Boolean = false,
    val attachVisitorData: Boolean = false,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val osName: String? = null,
    val osVersion: String? = null,
    val androidSdkVersion: Int? = null
)

object YoutubeExtractor {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val fallbackClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"

    private val URL_EXTRACT_PATTERN = Pattern.compile(
        "(https?://[^\\s\"'<>]+|(?:www\\.|m\\.|music\\.|kids\\.)?(?:youtube(?:-nocookie)?\\.com|youtu\\.be)/[^\\s\"'<>]+)",
        Pattern.CASE_INSENSITIVE
    )

    private val VIDEO_ID_PATTERN = Pattern.compile(
        "(?:youtu\\.be/|youtube(?:-nocookie)?\\.com/(?:embed/|e/|v/|vi/|u/\\w/|shorts/|live/|watch/|watch\\?(?:[^#\\s]*&)?v=)|[?&]vi?=)([a-zA-Z0-9_-]{11})",
        Pattern.CASE_INSENSITIVE
    )

    private val PLAYLIST_ID_PATTERN = Pattern.compile(
        "[?&]list=([a-zA-Z0-9_-]+)",
        Pattern.CASE_INSENSITIVE
    )

    private val BARE_VIDEO_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")
    private val REDIRECT_PARAM_REGEX = Regex("[?&](?:u|q|url)=([^&\\s]+)", RegexOption.IGNORE_CASE)

    @Volatile
    private var cachedVisitorData: String? = null
    @Volatile
    private var visitorDataFetchedAtMs: Long = 0L
    @Volatile
    private var cachedPlayerJsUrl: String? = null

    private val CLIENT_PROFILES = listOf(
        InnerTubeClientProfile(
            name = "ANDROID_VR",
            clientId = "28",
            version = "1.71.26",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            isNativeMobileClient = true,
            attachVisitorData = false,
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            osName = "Android",
            osVersion = "12L",
            androidSdkVersion = 32
        ),
        InnerTubeClientProfile(
            name = "ANDROID_VR",
            clientId = "28",
            version = "1.65.10",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            isNativeMobileClient = true,
            attachVisitorData = false,
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            osName = "Android",
            osVersion = "12L",
            androidSdkVersion = 32
        ),
        InnerTubeClientProfile(
            name = "WEB_EMBEDDED_PLAYER",
            clientId = "56",
            version = "1.20250212.01.00",
            userAgent = WEB_USER_AGENT,
            isNativeMobileClient = false,
            attachVisitorData = true
        ),
        InnerTubeClientProfile(
            name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            clientId = "85",
            version = "2.0",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            isNativeMobileClient = false,
            attachVisitorData = true
        ),
        InnerTubeClientProfile(
            name = "TVHTML5",
            clientId = "7",
            version = "7.20250212.16.00",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            isNativeMobileClient = false,
            attachVisitorData = true
        ),
        InnerTubeClientProfile(
            name = "ANDROID_VR",
            clientId = "28",
            version = "1.60.19",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            isNativeMobileClient = true,
            attachVisitorData = false,
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            osName = "Android",
            osVersion = "12L",
            androidSdkVersion = 32
        ),
        InnerTubeClientProfile(
            name = "IOS",
            clientId = "5",
            version = "20.10.4",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            isNativeMobileClient = true,
            attachVisitorData = false,
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            osName = "iPhone",
            osVersion = "18.3.2.22D82"
        ),
        InnerTubeClientProfile(
            name = "ANDROID",
            clientId = "3",
            version = "20.10.38",
            userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
            isNativeMobileClient = true,
            attachVisitorData = false,
            osName = "Android",
            osVersion = "14",
            androidSdkVersion = 34
        ),
        InnerTubeClientProfile(
            name = "MWEB",
            clientId = "2",
            version = "2.20250212.01.00",
            userAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36",
            isNativeMobileClient = false,
            attachVisitorData = true
        )
    )

    private val DIRECT_YT_HOST_REGEX = Regex(
        "^(?:https?://)?(?:www\\.|m\\.|music\\.|kids\\.)?(?:youtube(?:-nocookie)?\\.com|youtu\\.be)/",
        RegexOption.IGNORE_CASE
    )

    private fun normalizeInputUrl(rawInput: String): String {
        val trimmed = rawInput.trim().trim('"', '\'', '<', '>')
        if (trimmed.isEmpty()) return ""

        val urlMatcher = URL_EXTRACT_PATTERN.matcher(trimmed)
        var firstMatch: String? = null
        var ytMatch: String? = null
        while (urlMatcher.find()) {
            val found = urlMatcher.group(1) ?: continue
            if (firstMatch == null) firstMatch = found
            if (found.contains("youtube", ignoreCase = true) || found.contains("youtu.be", ignoreCase = true)) {
                ytMatch = found
                break
            }
        }
        var candidate = (ytMatch ?: firstMatch ?: trimmed)
            .trimEnd('.', ',', ';', ')', ']', '>', '"', '\'')

        val isRedirectWrapper = candidate.contains("attribution_link", ignoreCase = true) ||
            !DIRECT_YT_HOST_REGEX.containsMatchIn(candidate)
        if (isRedirectWrapper) {
            val match = REDIRECT_PARAM_REGEX.find(candidate)
            val encodedTarget = match?.groupValues?.getOrNull(1)
            if (!encodedTarget.isNullOrBlank()) {
                try {
                    val decoded = java.net.URLDecoder.decode(encodedTarget, "UTF-8")
                    if (decoded.contains("youtube", ignoreCase = true) ||
                        decoded.contains("youtu.be", ignoreCase = true) ||
                        decoded.startsWith("/watch", ignoreCase = true)
                    ) {
                        candidate = if (decoded.startsWith("http", ignoreCase = true)) {
                            decoded
                        } else {
                            "https://www.youtube.com$decoded"
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        return candidate
    }

    fun extractVideoId(url: String): String? {
        val normalized = normalizeInputUrl(url)
        if (normalized.isBlank()) return null

        val matcher = VIDEO_ID_PATTERN.matcher(normalized)
        if (matcher.find()) {
            val id = matcher.group(1)
            if (id != null && id.length == 11) return id
        }

        // Also check raw trimmed input in case it was only an 11-char ID
        val trimmed = url.trim()
        return if (trimmed.matches(BARE_VIDEO_ID_REGEX)) trimmed else null
    }

    fun extractPlaylistId(url: String): String? {
        val normalized = normalizeInputUrl(url)
        if (normalized.isBlank()) return null
        val matcher = PLAYLIST_ID_PATTERN.matcher(normalized)
        return if (matcher.find()) matcher.group(1) else null
    }

    fun isPlaylistUrl(url: String): Boolean {
        val normalized = normalizeInputUrl(url)
        val playlistId = extractPlaylistId(normalized)
        val hasVideoId = extractVideoId(normalized) != null
        return (playlistId != null && !hasVideoId) || normalized.contains("/playlist", ignoreCase = true)
    }

    fun isYouTubeUrl(input: String): Boolean {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return false
        return trimmed.contains("youtube.com", ignoreCase = true) ||
            trimmed.contains("youtu.be", ignoreCase = true) ||
            trimmed.contains("youtube-nocookie.com", ignoreCase = true) ||
            trimmed.matches(BARE_VIDEO_ID_REGEX) ||
            extractVideoId(trimmed) != null ||
            extractPlaylistId(trimmed) != null
    }

    suspend fun searchYouTube(
        query: String,
        filter: YoutubeSearchFilter = YoutubeSearchFilter.ALL
    ): Result<List<YoutubeSearchItem>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(emptyList())

        try {
            val json = callInnerTubeSearch(trimmed, filter)
                ?: fetchSearchHtmlJson(trimmed, filter)
                ?: return@withContext Result.failure(IllegalStateException("Could not reach YouTube search."))

            val results = mutableListOf<YoutubeSearchItem>()
            collectSearchItems(json, results, filter)

            val deduplicated = results.distinctBy { "${it::class.simpleName}_${it.id}" }
            Result.success(deduplicated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun callInnerTubeSearch(query: String, filter: YoutubeSearchFilter): JSONObject? {
        val payload = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20240726.00.00")
                    put("hl", "en")
                    put("gl", "US")
                })
            })
            put("query", query)
            filter.spParam?.let { put("params", java.net.URLDecoder.decode(it, "UTF-8")) }
        }

        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
            .header("Content-Type", "application/json")
            .header("Origin", "https://www.youtube.com")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                JSONObject(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchSearchHtmlJson(query: String, filter: YoutubeSearchFilter): JSONObject? {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val spPart = filter.spParam?.let { "&sp=$it" } ?: ""
        val request = Request.Builder()
            .url("https://www.youtube.com/results?search_query=$encoded$spPart")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val html = response.body?.string() ?: return null
                extractJsonObjectAfterMarker(html, "var ytInitialData = ")
                    ?: extractJsonObjectAfterMarker(html, "ytInitialData = ")
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun collectSearchItems(
        node: Any?,
        out: MutableList<YoutubeSearchItem>,
        filter: YoutubeSearchFilter
    ) {
        when (node) {
            is JSONObject -> {
                if (node.has("videoRenderer") && filter != YoutubeSearchFilter.PLAYLISTS) {
                    val renderer = node.getJSONObject("videoRenderer")
                    val vid = renderer.optString("videoId", "")
                    val durationText = extractRunsOrSimpleText(renderer.optJSONObject("lengthText")) ?: ""
                    // Skip active livestreams without static duration
                    if (vid.isNotBlank() && durationText.isNotBlank()) {
                        val title = extractRunsOrSimpleText(renderer.optJSONObject("title")) ?: "YouTube Video"
                        val channelName = extractRunsOrSimpleText(renderer.optJSONObject("ownerText"))
                            ?: extractRunsOrSimpleText(renderer.optJSONObject("longBylineText"))
                            ?: "YouTube"
                        val viewCountText = extractRunsOrSimpleText(renderer.optJSONObject("shortViewCountText"))
                            ?: extractRunsOrSimpleText(renderer.optJSONObject("viewCountText"))
                            ?: ""
                        val publishedText = extractRunsOrSimpleText(renderer.optJSONObject("publishedTimeText")) ?: ""

                        val thumbs = renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                        val thumbUrl = if (thumbs != null && thumbs.length() > 0) {
                            normalizeThumbUrl(thumbs.getJSONObject(thumbs.length() - 1).optString("url", ""))
                        } else {
                            "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                        }

                        val avatarThumbs = renderer
                            .optJSONObject("channelThumbnailSupportedRenderers")
                            ?.optJSONObject("channelThumbnailWithLinkRenderer")
                            ?.optJSONObject("thumbnail")
                            ?.optJSONArray("thumbnails")
                        val avatarUrl = if (avatarThumbs != null && avatarThumbs.length() > 0) {
                            normalizeThumbUrl(avatarThumbs.getJSONObject(avatarThumbs.length() - 1).optString("url", ""))
                        } else ""

                        out.add(
                            YoutubeSearchItem.Video(
                                id = vid,
                                title = title,
                                channelName = channelName,
                                thumbnailUrl = thumbUrl,
                                durationText = durationText,
                                viewCountText = viewCountText,
                                publishedTimeText = publishedText,
                                channelAvatarUrl = avatarUrl
                            )
                        )
                    }
                } else if (node.has("playlistRenderer") && filter != YoutubeSearchFilter.VIDEOS) {
                    val renderer = node.getJSONObject("playlistRenderer")
                    val pid = renderer.optString("playlistId", "")
                    if (pid.isNotBlank()) {
                        val title = extractRunsOrSimpleText(renderer.optJSONObject("title")) ?: "YouTube Playlist"
                        val channelName = extractRunsOrSimpleText(renderer.optJSONObject("shortBylineText"))
                            ?: extractRunsOrSimpleText(renderer.optJSONObject("longBylineText"))
                            ?: "YouTube"
                        val videoCount = renderer.optString("videoCount", "").let {
                            if (it.isNotBlank()) "$it videos"
                            else extractRunsOrSimpleText(renderer.optJSONObject("videoCountText")) ?: "Playlist"
                        }
                        val thumbArr = renderer.optJSONArray("thumbnails")?.optJSONObject(0)?.optJSONArray("thumbnails")
                        val thumbUrl = if (thumbArr != null && thumbArr.length() > 0) {
                            normalizeThumbUrl(thumbArr.getJSONObject(thumbArr.length() - 1).optString("url", ""))
                        } else ""

                        out.add(
                            YoutubeSearchItem.Playlist(
                                id = pid,
                                title = title,
                                channelName = channelName,
                                thumbnailUrl = thumbUrl,
                                videoCountText = videoCount
                            )
                        )
                    }
                } else {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        collectSearchItems(node.opt(k), out, filter)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectSearchItems(node.opt(i), out, filter)
                }
            }
        }
    }

    private fun normalizeThumbUrl(url: String): String {
        return if (url.startsWith("//")) "https:$url" else url
    }

    suspend fun fetchVideoInfo(url: String): Result<ExtractedVideoInfo> = withContext(Dispatchers.IO) {
        val normalizedUrl = normalizeInputUrl(url)
        val videoId = extractVideoId(normalizedUrl) ?: return@withContext Result.failure(
            IllegalArgumentException("Invalid YouTube URL. Please enter a valid YouTube link (e.g. https://youtu.be/...)")
        )

        val canonicalUrl = "https://www.youtube.com/watch?v=$videoId"
        val visitorData = getVisitorData()
        var lastErrorMessage = "Could not extract playable streams from YouTube."
        var bestFallbackInfo: ExtractedVideoInfo? = null

        fun considerCandidate(candidate: ExtractedVideoInfo?, isWebClient: Boolean): ExtractedVideoInfo? {
            if (candidate == null || (candidate.videoFormats.isEmpty() && candidate.audioFormats.isEmpty())) {
                return null
            }
            val verified = filterReachableStreams(candidate, isWebClient)
            if (verified.videoFormats.isEmpty() && verified.audioFormats.isEmpty()) {
                lastErrorMessage = "YouTube returned stream URLs that were rejected (HTTP 403). Trying another client..."
                return null
            }
            val hasHdOrAdaptive = verified.videoFormats.any { it.height >= 720 || !it.audioStreamUrl.isNullOrBlank() }
            if (hasHdOrAdaptive && verified.audioFormats.isNotEmpty()) {
                return verified
            }
            val existingScore = (bestFallbackInfo?.videoFormats?.maxOfOrNull { it.height } ?: 0) +
                (if (bestFallbackInfo?.audioFormats?.isNotEmpty() == true) 100 else 0)
            val newScore = (verified.videoFormats.maxOfOrNull { it.height } ?: 0) +
                (if (verified.audioFormats.isNotEmpty() == true) 100 else 0)
            if (bestFallbackInfo == null || newScore > existingScore) {
                bestFallbackInfo = verified
            }
            return null
        }

        for (profile in CLIENT_PROFILES) {
            try {
                val playerJson = callInnerTubePlayer(videoId, profile, visitorData)
                if (playerJson != null) {
                    val playability = playerJson.optJSONObject("playabilityStatus")
                    val status = playability?.optString("status", "") ?: ""
                    val streamingData = playerJson.optJSONObject("streamingData")

                    if (status == "OK" && streamingData != null) {
                        val playerJsUrl = if (!profile.isNativeMobileClient) {
                            resolvePlayerJsUrlIfNeeded(streamingData, videoId)
                        } else {
                            null
                        }
                        val parsed = parsePlayerResponse(
                            videoId = videoId,
                            originalUrl = canonicalUrl,
                            playerJson = playerJson,
                            userAgent = profile.userAgent,
                            playerJsUrl = playerJsUrl
                        )
                        considerCandidate(parsed, !profile.isNativeMobileClient)?.let {
                            return@withContext Result.success(it)
                        }
                    } else if (playability != null) {
                        val reason = playability.optString("reason", "")
                        if (reason.isNotBlank()) {
                            lastErrorMessage = reason
                        }
                    }
                }
            } catch (e: Exception) {
                lastErrorMessage = e.message ?: lastErrorMessage
            }
        }

        // Fallback 1: parse ytInitialPlayerResponse + base.js signature decipher from YouTube watch page
        try {
            val watchPage = fetchWatchPagePlayerJson(videoId)
            if (watchPage != null) {
                val (watchJson, playerJsUrl) = watchPage
                val parsed = parsePlayerResponse(
                    videoId = videoId,
                    originalUrl = canonicalUrl,
                    playerJson = watchJson,
                    userAgent = WEB_USER_AGENT,
                    playerJsUrl = playerJsUrl
                )
                considerCandidate(parsed, true)?.let {
                    return@withContext Result.success(it)
                }
            }
        } catch (e: Exception) {
            lastErrorMessage = e.message ?: lastErrorMessage
        }

        // Fallback 2: Piped / Invidious public API fallback (with local proxy fallback on Invidious)
        fetchViaPipedFallback(videoId, canonicalUrl)?.let { piped ->
            considerCandidate(piped, true)?.let {
                return@withContext Result.success(it)
            }
        }
        fetchViaInvidiousFallback(videoId, canonicalUrl)?.let { inv ->
            return@withContext Result.success(inv)
        }

        bestFallbackInfo?.let {
            return@withContext Result.success(it)
        }

        Result.failure(IllegalStateException(lastErrorMessage))
    }

    private fun probeStreamReachable(
        url: String,
        userAgent: String,
        isWebClient: Boolean
    ): Boolean {
        if (url.isBlank()) return false
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=0-1023")
            if (isWebClient) {
                builder.header("Origin", "https://www.youtube.com")
                builder.header("Referer", "https://www.youtube.com/")
            }
            fallbackClient.newCall(builder.build()).execute().use { resp ->
                resp.code == 200 || resp.code == 206
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun filterReachableStreams(
        info: ExtractedVideoInfo,
        isWebClient: Boolean
    ): ExtractedVideoInfo {
        val m4aSample = info.audioFormats.firstOrNull { it.container == "m4a" }
        val webmAudioSample = info.audioFormats.firstOrNull { it.container == "webm" }
        val m4aReachable = m4aSample == null || probeStreamReachable(m4aSample.downloadUrl, m4aSample.userAgent, isWebClient)
        val webmAudioReachable = webmAudioSample == null || probeStreamReachable(webmAudioSample.downloadUrl, webmAudioSample.userAgent, isWebClient)

        val validAudio = info.audioFormats.filter {
            (it.container == "m4a" && m4aReachable) || (it.container != "m4a" && webmAudioReachable)
        }

        val muxedSample = info.videoFormats.firstOrNull { it.audioStreamUrl.isNullOrBlank() }
        val adaptiveMp4Sample = info.videoFormats.firstOrNull { !it.audioStreamUrl.isNullOrBlank() && it.container == "mp4" }
        val adaptiveWebmSample = info.videoFormats.firstOrNull { !it.audioStreamUrl.isNullOrBlank() && it.container == "webm" }

        val muxedReachable = muxedSample == null || probeStreamReachable(muxedSample.downloadUrl, muxedSample.userAgent, isWebClient)
        val adaptiveMp4Reachable = adaptiveMp4Sample == null ||
            (m4aReachable && probeStreamReachable(adaptiveMp4Sample.downloadUrl, adaptiveMp4Sample.userAgent, isWebClient))
        val adaptiveWebmReachable = adaptiveWebmSample == null ||
            (webmAudioReachable && probeStreamReachable(adaptiveWebmSample.downloadUrl, adaptiveWebmSample.userAgent, isWebClient))

        val validVideo = info.videoFormats.filter { fmt ->
            when {
                fmt.audioStreamUrl.isNullOrBlank() -> muxedReachable
                fmt.container == "mp4" -> adaptiveMp4Reachable
                else -> adaptiveWebmReachable
            }
        }

        return info.copy(
            videoFormats = validVideo,
            audioFormats = validAudio
        )
    }

    private fun getVisitorData(): String? {
        val now = System.currentTimeMillis()
        cachedVisitorData?.let { existing ->
            if (now - visitorDataFetchedAtMs < 30 * 60 * 1000L) return existing
        }

        val fetched = try {
            val req = Request.Builder()
                .url("https://www.youtube.com/sw.js_data")
                .header("User-Agent", WEB_USER_AGENT)
                .header("Accept", "*/*")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string() ?: return@use null
                val m = Pattern.compile("\"(Cgt[a-zA-Z0-9_%-]{10,})\"").matcher(body)
                if (m.find()) m.group(1) else null
            }
        } catch (_: Exception) {
            null
        }

        if (!fetched.isNullOrBlank()) {
            cachedVisitorData = fetched
            visitorDataFetchedAtMs = now
        }
        return fetched ?: cachedVisitorData
    }

    private fun resolvePlayerJsUrlIfNeeded(streamingData: JSONObject, videoId: String): String? {
        val formats = streamingData.optJSONArray("formats") ?: JSONArray()
        val adaptive = streamingData.optJSONArray("adaptiveFormats") ?: JSONArray()
        var needsDecipher = false
        for (arr in listOf(formats, adaptive)) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("url", "").isBlank() &&
                    (item.optString("signatureCipher", "").isNotBlank() || item.optString("cipher", "").isNotBlank())
                ) {
                    needsDecipher = true
                    break
                }
            }
            if (needsDecipher) break
        }
        if (!needsDecipher) return null

        cachedPlayerJsUrl?.let { return it }
        val fetched = try {
            val req = Request.Builder()
                .url("https://www.youtube.com/embed/$videoId")
                .header("User-Agent", WEB_USER_AGENT)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val html = resp.body?.string() ?: return@use null
                YoutubeCipherHelper.extractPlayerJsUrl(html)
            }
        } catch (_: Exception) {
            null
        }
        if (!fetched.isNullOrBlank()) {
            cachedPlayerJsUrl = fetched
        }
        return fetched ?: cachedPlayerJsUrl
    }

    private fun callInnerTubePlayer(
        videoId: String,
        profile: InnerTubeClientProfile,
        visitorData: String?
    ): JSONObject? {
        val effectiveVisitorData = if (profile.attachVisitorData) visitorData else null
        val clientObj = JSONObject().apply {
            put("clientName", profile.name)
            put("clientVersion", profile.version)
            put("hl", "en")
            put("gl", "US")
            if (!effectiveVisitorData.isNullOrBlank()) put("visitorData", effectiveVisitorData)
            profile.deviceMake?.let { put("deviceMake", it) }
            profile.deviceModel?.let { put("deviceModel", it) }
            profile.osName?.let { put("osName", it) }
            profile.osVersion?.let { put("osVersion", it) }
            profile.androidSdkVersion?.let { put("androidSdkVersion", it) }
        }

        val contextObj = JSONObject().apply {
            put("client", clientObj)
            if (profile.name == "TVHTML5_SIMPLY_EMBEDDED_PLAYER" || profile.name == "WEB_EMBEDDED_PLAYER") {
                put("thirdParty", JSONObject().apply {
                    put("embedUrl", "https://www.youtube.com/")
                })
            }
        }

        val payload = JSONObject().apply {
            put("context", contextObj)
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            if (!profile.isNativeMobileClient) {
                put("playbackContext", JSONObject().apply {
                    put("contentPlaybackContext", JSONObject().apply {
                        put("signatureTimestamp", 20100)
                    })
                })
            }
        }

        val endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"

        val builder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", profile.userAgent)
            .header("Content-Type", "application/json")
            .header("X-YouTube-Client-Name", profile.clientId)
            .header("X-YouTube-Client-Version", profile.version)

        if (!profile.isNativeMobileClient) {
            builder.header("Origin", "https://www.youtube.com")
            builder.header("Referer", "https://www.youtube.com/watch?v=$videoId")
        }

        if (!effectiveVisitorData.isNullOrBlank()) {
            builder.header("X-Goog-Visitor-Id", effectiveVisitorData)
        }

        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string() ?: return null
            return JSONObject(body)
        }
    }

    private fun fetchWatchPagePlayerJson(videoId: String): Pair<JSONObject, String?>? {
        val request = Request.Builder()
            .url("https://www.youtube.com/watch?v=$videoId&bpctr=9999999999&has_verified=1")
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val html = response.body?.string() ?: return null
            val playerJson = extractJsonObjectAfterMarker(html, "var ytInitialPlayerResponse = ")
                ?: extractJsonObjectAfterMarker(html, "ytInitialPlayerResponse = ")
                ?: return null
            val playerJsUrl = YoutubeCipherHelper.extractPlayerJsUrl(html)
            return Pair(playerJson, playerJsUrl)
        }
    }

    private data class RankedVideoOption(
        val option: VideoFormatOption,
        val priority: Int,
        val fps: Int
    )

    private fun videoFormatKey(height: Int, fps: Int): String {
        val fpsTier = if (fps > 45) 60 else 30
        return "${height}_$fpsTier"
    }

    private fun codecPriorityForAdaptive(mimeOrType: String, isMp4Container: Boolean): Int {
        val lower = mimeOrType.lowercase()
        return when {
            isMp4Container && lower.contains("av01") -> 1
            isMp4Container -> 3 // avc1 / H.264 MP4
            else -> 2 // VP9 / VP8 WebM
        }
    }

    private fun putRankedVideo(
        map: MutableMap<String, RankedVideoOption>,
        height: Int,
        fps: Int,
        priority: Int,
        option: VideoFormatOption
    ) {
        val key = videoFormatKey(height, fps)
        val existing = map[key]
        if (existing == null ||
            priority > existing.priority ||
            (priority == existing.priority && option.bitrate > existing.option.bitrate)
        ) {
            map[key] = RankedVideoOption(option, priority, fps)
        }
    }

    private fun sortRankedVideos(map: Map<String, RankedVideoOption>): List<VideoFormatOption> {
        return map.values
            .sortedWith(
                compareByDescending<RankedVideoOption> { it.option.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.priority }
                    .thenByDescending { it.option.bitrate }
            )
            .map { it.option }
    }

    private fun parsePlayerResponse(
        videoId: String,
        originalUrl: String,
        playerJson: JSONObject,
        userAgent: String,
        playerJsUrl: String?
    ): ExtractedVideoInfo? {
        val videoDetails = playerJson.optJSONObject("videoDetails") ?: return null
        val streamingData = playerJson.optJSONObject("streamingData") ?: return null

        val title = videoDetails.optString("title", "YouTube Video ($videoId)")
        val author = videoDetails.optString("author", "YouTube Creator")
        val channelId = videoDetails.optString("channelId", "")
        val durationSeconds = videoDetails.optString("lengthSeconds", "0").toLongOrNull() ?: 0L
        val viewCountRaw = videoDetails.optString("viewCount", "0").toLongOrNull() ?: 0L
        val viewCountText = formatViewCount(viewCountRaw)

        var thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        val thumbArray = videoDetails.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        if (thumbArray != null && thumbArray.length() > 0) {
            thumbnailUrl = thumbArray.getJSONObject(thumbArray.length() - 1).optString("url", thumbnailUrl)
        }

        val muxedFormats = streamingData.optJSONArray("formats") ?: JSONArray()
        val adaptiveFormats = streamingData.optJSONArray("adaptiveFormats") ?: JSONArray()

        // 1. Find audio-only formats (adaptiveFormats starting with audio/)
        val audioOptions = mutableListOf<VideoFormatOption>()
        var bestAudioMp4Url: String? = null
        var bestAudioMp4Bitrate = -1
        var bestAudioMp4Size = 0L

        var bestAudioWebmUrl: String? = null
        var bestAudioWebmBitrate = -1
        var bestAudioWebmSize = 0L

        for (i in 0 until adaptiveFormats.length()) {
            val item = adaptiveFormats.getJSONObject(i)
            val streamUrl = YoutubeCipherHelper.resolveStreamUrl(item, playerJsUrl, client, userAgent)
            if (streamUrl.isBlank()) continue

            val mimeType = item.optString("mimeType", "")
            if (!mimeType.startsWith("audio/")) continue

            val bitrate = item.optInt("bitrate", 128000)
            val bitrateKbps = (bitrate / 1000).coerceAtLeast(32)
            val contentLength = item.optString("contentLength", "0").toLongOrNull()
                ?: ((bitrate.toLong() * durationSeconds.coerceAtLeast(60)) / 8L)

            val isMp4Audio = mimeType.contains("audio/mp4", ignoreCase = true)
            val container = if (isMp4Audio) "m4a" else "webm"
            val codecLabel = if (isMp4Audio) "AAC / M4A" else "Opus / WebM"
            val qualityTag = when {
                bitrateKbps >= 192 -> "Studio Quality"
                bitrateKbps >= 110 -> "High Quality"
                else -> "Standard (Compact)"
            }

            if (isMp4Audio && bitrate > bestAudioMp4Bitrate) {
                bestAudioMp4Bitrate = bitrate
                bestAudioMp4Url = streamUrl
                bestAudioMp4Size = contentLength
            } else if (!isMp4Audio && bitrate > bestAudioWebmBitrate) {
                bestAudioWebmBitrate = bitrate
                bestAudioWebmUrl = streamUrl
                bestAudioWebmSize = contentLength
            }

            val itag = item.optInt("itag", i)
            audioOptions.add(
                VideoFormatOption(
                    id = "audio_${itag}_$bitrateKbps",
                    label = "${container.uppercase()} $qualityTag",
                    resolutionOrBitrate = "$bitrateKbps kbps ($codecLabel)",
                    mediaType = "AUDIO",
                    container = container,
                    estimatedSizeBytes = contentLength,
                    isHd = bitrateKbps >= 110,
                    downloadUrl = streamUrl,
                    audioStreamUrl = null,
                    userAgent = userAgent,
                    bitrate = bitrate
                )
            )
        }

        val sortedAudioFormats = audioOptions
            .sortedWith(compareByDescending<VideoFormatOption> { it.container == "m4a" }.thenByDescending { it.bitrate })
            .distinctBy { "${it.container}_${it.bitrate / 20000}" }

        // 2. Build Video Formats (muxed direct MP4 + adaptive MP4 (avc1/av01) + adaptive WebM (VP9 for 1440p/4K & all tiers))
        val rankedVideoMap = linkedMapOf<String, RankedVideoOption>()

        for (i in 0 until muxedFormats.length()) {
            val item = muxedFormats.getJSONObject(i)
            val streamUrl = YoutubeCipherHelper.resolveStreamUrl(item, playerJsUrl, client, userAgent)
            if (streamUrl.isBlank()) continue

            val mimeType = item.optString("mimeType", "")
            if (!mimeType.startsWith("video/")) continue

            val height = item.optInt("height", 360)
            val width = item.optInt("width", 640)
            val fps = item.optInt("fps", 30)
            val bitrate = item.optInt("bitrate", 500000)
            val contentLength = item.optString("contentLength", "0").toLongOrNull()
                ?: ((bitrate.toLong() * durationSeconds.coerceAtLeast(60)) / 8L)
            val itag = item.optInt("itag", i)

            val fpsSuffix = if (fps > 45) " 60fps" else ""
            val qualityLabel = "${resolutionLabel(height)}$fpsSuffix (MP4)"
            putRankedVideo(
                map = rankedVideoMap,
                height = height,
                fps = fps,
                priority = 4,
                option = VideoFormatOption(
                    id = "video_muxed_${itag}_${height}p_${fps}fps",
                    label = qualityLabel,
                    resolutionOrBitrate = "${width}x$height • ${fps}fps • Direct MP4",
                    mediaType = "VIDEO",
                    container = "mp4",
                    estimatedSizeBytes = contentLength,
                    isHd = height >= 720,
                    downloadUrl = streamUrl,
                    audioStreamUrl = null,
                    userAgent = userAgent,
                    height = height,
                    bitrate = bitrate
                )
            )
        }

        for (i in 0 until adaptiveFormats.length()) {
            val item = adaptiveFormats.getJSONObject(i)
            val streamUrl = YoutubeCipherHelper.resolveStreamUrl(item, playerJsUrl, client, userAgent)
            if (streamUrl.isBlank()) continue

            val mimeType = item.optString("mimeType", "")
            val isMp4 = mimeType.startsWith("video/mp4", ignoreCase = true)
            val isWebm = mimeType.startsWith("video/webm", ignoreCase = true)
            if (!isMp4 && !isWebm) continue

            val pairedAudioUrl = if (isMp4) bestAudioMp4Url else bestAudioWebmUrl
            val pairedAudioSize = if (isMp4) bestAudioMp4Size else bestAudioWebmSize
            if (pairedAudioUrl == null) continue

            val height = item.optInt("height", 0)
            if (height <= 0) continue
            val width = item.optInt("width", (height * 16) / 9)
            val fps = item.optInt("fps", 30)
            val bitrate = item.optInt("bitrate", 1500000)
            val videoLength = item.optString("contentLength", "0").toLongOrNull()
                ?: ((bitrate.toLong() * durationSeconds.coerceAtLeast(60)) / 8L)
            val totalLength = videoLength + pairedAudioSize
            val itag = item.optInt("itag", i)

            val container = if (isMp4) "mp4" else "webm"
            val containerUpper = container.uppercase()
            val codecTag = when {
                mimeType.contains("av01", ignoreCase = true) -> "AV1 $containerUpper"
                isMp4 -> "H.264 $containerUpper"
                else -> "VP9 $containerUpper"
            }
            val fpsSuffix = if (fps > 45) " 60fps" else ""
            val qualityLabel = "${resolutionLabel(height)}$fpsSuffix ($containerUpper)"
            val priority = codecPriorityForAdaptive(mimeType, isMp4)

            putRankedVideo(
                map = rankedVideoMap,
                height = height,
                fps = fps,
                priority = priority,
                option = VideoFormatOption(
                    id = "video_adaptive_${itag}_${height}p_${fps}fps_$container",
                    label = qualityLabel,
                    resolutionOrBitrate = "${width}x$height • ${fps}fps • $codecTag Audio+Video",
                    mediaType = "VIDEO",
                    container = container,
                    estimatedSizeBytes = totalLength,
                    isHd = height >= 720,
                    downloadUrl = streamUrl,
                    audioStreamUrl = pairedAudioUrl,
                    userAgent = userAgent,
                    height = height,
                    bitrate = bitrate
                )
            )
        }

        val sortedVideoFormats = sortRankedVideos(rankedVideoMap)

        // 3. Extract Real Subtitles
        val subtitles = mutableListOf<SubtitleOption>()
        val captionTracks = playerJson
            .optJSONObject("captions")
            ?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks")

        if (captionTracks != null) {
            for (i in 0 until captionTracks.length()) {
                val track = captionTracks.getJSONObject(i)
                val langCode = track.optString("languageCode", "")
                val baseUrl = track.optString("baseUrl", "")
                if (langCode.isBlank() || baseUrl.isBlank()) continue

                val nameObj = track.optJSONObject("name")
                val langName = nameObj?.optString("simpleText")
                    ?.takeIf { it.isNotBlank() }
                    ?: nameObj?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                    ?: langCode.uppercase()

                subtitles.add(
                    SubtitleOption(
                        languageCode = langCode,
                        languageName = langName,
                        format = "srt",
                        url = baseUrl
                    )
                )
            }
        }

        return ExtractedVideoInfo(
            videoId = videoId,
            title = title,
            author = author,
            authorUrl = if (channelId.isNotBlank()) "https://www.youtube.com/channel/$channelId" else "",
            thumbnailUrl = thumbnailUrl,
            durationSeconds = durationSeconds,
            viewCountText = viewCountText,
            videoFormats = sortedVideoFormats,
            audioFormats = sortedAudioFormats,
            subtitles = subtitles,
            originalUrl = originalUrl
        )
    }

    private fun fetchViaPipedFallback(videoId: String, canonicalUrl: String): ExtractedVideoInfo? {
        val hosts = listOf(
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.adminforge.de",
            "https://api.piped.private.coffee",
            "https://pipedapi.darkness.services"
        )
        for (host in hosts) {
            try {
                val req = Request.Builder()
                    .url("$host/streams/$videoId")
                    .header("User-Agent", WEB_USER_AGENT)
                    .build()
                fallbackClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) continue
                    val body = resp.body?.string() ?: continue
                    val json = JSONObject(body)
                    if (json.has("error")) continue

                    val title = json.optString("title", "YouTube Video ($videoId)")
                    val author = json.optString("uploader", "YouTube Creator")
                    val duration = json.optLong("duration", 0L)
                    val views = json.optLong("views", 0L)
                    val thumb = json.optString("thumbnailUrl", "https://i.ytimg.com/vi/$videoId/hqdefault.jpg")

                    val audioOptions = mutableListOf<VideoFormatOption>()
                    var bestM4aUrl: String? = null
                    var bestM4aBitrate = -1
                    var bestM4aSize = 0L

                    var bestWebmAudioUrl: String? = null
                    var bestWebmAudioBitrate = -1
                    var bestWebmAudioSize = 0L

                    val audioArr = json.optJSONArray("audioStreams") ?: JSONArray()
                    for (i in 0 until audioArr.length()) {
                        val a = audioArr.getJSONObject(i)
                        val url = a.optString("url", "")
                        if (url.isBlank()) continue
                        val mime = a.optString("mimeType", "")
                        val isM4a = mime.contains("mp4", ignoreCase = true) || a.optString("format").contains("M4A", true)
                        val container = if (isM4a) "m4a" else "webm"
                        val bitrate = a.optInt("bitrate", 128000)
                        val kbps = (bitrate / 1000).coerceAtLeast(32)
                        val size = a.optLong("contentLength", -1L).takeIf { it > 0 }
                            ?: ((bitrate.toLong() * duration.coerceAtLeast(60)) / 8L)

                        if (isM4a && bitrate > bestM4aBitrate) {
                            bestM4aBitrate = bitrate
                            bestM4aUrl = url
                            bestM4aSize = size
                        } else if (!isM4a && bitrate > bestWebmAudioBitrate) {
                            bestWebmAudioBitrate = bitrate
                            bestWebmAudioUrl = url
                            bestWebmAudioSize = size
                        }

                        audioOptions.add(
                            VideoFormatOption(
                                id = "piped_audio_${i}_$kbps",
                                label = "${container.uppercase()} ${if (kbps >= 110) "High Quality" else "Standard"}",
                                resolutionOrBitrate = "$kbps kbps (${if (isM4a) "AAC / M4A" else "Opus / WebM"})",
                                mediaType = "AUDIO",
                                container = container,
                                estimatedSizeBytes = size,
                                isHd = kbps >= 110,
                                downloadUrl = url,
                                userAgent = WEB_USER_AGENT,
                                bitrate = bitrate
                            )
                        )
                    }

                    val rankedVideoMap = linkedMapOf<String, RankedVideoOption>()
                    val videoArr = json.optJSONArray("videoStreams") ?: JSONArray()
                    for (i in 0 until videoArr.length()) {
                        val v = videoArr.getJSONObject(i)
                        val url = v.optString("url", "")
                        if (url.isBlank()) continue
                        val mime = v.optString("mimeType", "")
                        val formatStr = v.optString("format", "")
                        val isMp4 = mime.contains("mp4", ignoreCase = true) || formatStr.contains("MPEG_4", true)
                        val isWebm = mime.contains("webm", ignoreCase = true) || formatStr.contains("WEBM", true)
                        if (!isMp4 && !isWebm) continue

                        val videoOnly = v.optBoolean("videoOnly", false)
                        val pairedAudioUrl = if (isMp4) bestM4aUrl else bestWebmAudioUrl
                        val pairedAudioSize = if (isMp4) bestM4aSize else bestWebmAudioSize
                        if (videoOnly && pairedAudioUrl == null) continue

                        val height = v.optInt("height", 0)
                        if (height <= 0) continue
                        val width = v.optInt("width", (height * 16) / 9)
                        val fps = v.optInt("fps", 30)
                        val bitrate = v.optInt("bitrate", 1500000)
                        val vSize = v.optLong("contentLength", -1L).takeIf { it > 0 }
                            ?: ((bitrate.toLong() * duration.coerceAtLeast(60)) / 8L)

                        val container = if (isMp4) "mp4" else "webm"
                        val codec = v.optString("codec", mime)
                        val fpsSuffix = if (fps > 45) " 60fps" else ""
                        val priority = if (!videoOnly) 4 else codecPriorityForAdaptive(codec, isMp4)

                        putRankedVideo(
                            map = rankedVideoMap,
                            height = height,
                            fps = fps,
                            priority = priority,
                            option = VideoFormatOption(
                                id = "piped_video_${i}_${height}p_${fps}fps_$container",
                                label = "${resolutionLabel(height)}$fpsSuffix (${container.uppercase()})",
                                resolutionOrBitrate = "${width}x$height • ${fps}fps • ${if (videoOnly) "${container.uppercase()} Audio+Video" else "Direct MP4"}",
                                mediaType = "VIDEO",
                                container = container,
                                estimatedSizeBytes = if (videoOnly) vSize + pairedAudioSize else vSize,
                                isHd = height >= 720,
                                downloadUrl = url,
                                audioStreamUrl = if (videoOnly) pairedAudioUrl else null,
                                userAgent = WEB_USER_AGENT,
                                height = height,
                                bitrate = bitrate
                            )
                        )
                    }

                    val subs = mutableListOf<SubtitleOption>()
                    val subArr = json.optJSONArray("subtitles") ?: JSONArray()
                    for (i in 0 until subArr.length()) {
                        val s = subArr.getJSONObject(i)
                        val code = s.optString("code", "")
                        val sUrl = s.optString("url", "")
                        val name = s.optString("name", code.uppercase())
                        if (code.isNotBlank() && sUrl.isNotBlank()) {
                            subs.add(SubtitleOption(code, name, "srt", sUrl))
                        }
                    }

                    if (rankedVideoMap.isNotEmpty() || audioOptions.isNotEmpty()) {
                        return ExtractedVideoInfo(
                            videoId = videoId,
                            title = title,
                            author = author,
                            thumbnailUrl = thumb,
                            durationSeconds = duration,
                            viewCountText = formatViewCount(views),
                            videoFormats = sortRankedVideos(rankedVideoMap),
                            audioFormats = audioOptions
                                .sortedWith(compareByDescending<VideoFormatOption> { it.container == "m4a" }.thenByDescending { it.bitrate })
                                .distinctBy { "${it.container}_${it.bitrate / 20000}" },
                            subtitles = subs,
                            originalUrl = canonicalUrl
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun extractItagFromItem(obj: JSONObject, rawUrl: String): String {
        val direct = obj.optString("itag", "")
        if (direct.isNotBlank()) return direct
        val match = Regex("[?&]itag=(\\d+)").find(rawUrl)
        return match?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun fetchViaInvidiousFallback(videoId: String, canonicalUrl: String): ExtractedVideoInfo? {
        val hosts = listOf(
            "https://inv.nadeko.net",
            "https://yewtu.be",
            "https://invidious.nerdvpn.de",
            "https://invidious.f5.si"
        )
        for (host in hosts) {
            try {
                val req = Request.Builder()
                    .url("$host/api/v1/videos/$videoId")
                    .header("User-Agent", WEB_USER_AGENT)
                    .build()
                fallbackClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) continue
                    val body = resp.body?.string() ?: continue
                    val json = JSONObject(body)
                    if (json.has("error")) continue

                    val title = json.optString("title", "YouTube Video ($videoId)")
                    val author = json.optString("author", "YouTube Creator")
                    val duration = json.optLong("lengthSeconds", 0L)
                    val views = json.optLong("viewCount", 0L)
                    val thumbArr = json.optJSONArray("videoThumbnails")
                    val thumb = thumbArr?.optJSONObject(0)?.optString("url")
                        ?.takeIf { it.isNotBlank() }
                        ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

                    val subs = mutableListOf<SubtitleOption>()
                    val capArr = json.optJSONArray("captions") ?: JSONArray()
                    for (i in 0 until capArr.length()) {
                        val c = capArr.getJSONObject(i)
                        val code = c.optString("languageCode", "")
                        val name = c.optString("label", code.uppercase())
                        val relUrl = c.optString("url", "")
                        if (code.isNotBlank() && relUrl.isNotBlank()) {
                            val fullSubUrl = if (relUrl.startsWith("http")) relUrl else "$host$relUrl"
                            subs.add(SubtitleOption(code, name, "srt", fullSubUrl))
                        }
                    }

                    // Try direct CDN URLs first, then host local=true proxy if direct CDN rejects with 403
                    for (useLocalProxy in listOf(false, true)) {
                        val audioOptions = mutableListOf<VideoFormatOption>()
                        var bestM4aUrl: String? = null
                        var bestM4aBitrate = -1
                        var bestM4aSize = 0L

                        var bestWebmAudioUrl: String? = null
                        var bestWebmAudioBitrate = -1
                        var bestWebmAudioSize = 0L

                        val adaptive = json.optJSONArray("adaptiveFormats") ?: JSONArray()
                        for (i in 0 until adaptive.length()) {
                            val a = adaptive.getJSONObject(i)
                            val type = a.optString("type", "")
                            if (!type.startsWith("audio/")) continue
                            val rawUrl = a.optString("url", "")
                            if (rawUrl.isBlank()) continue
                            val itag = extractItagFromItem(a, rawUrl)
                            val url = if (useLocalProxy) {
                                if (itag.isBlank()) continue
                                "$host/latest_version?id=$videoId&itag=$itag&local=true"
                            } else {
                                if (rawUrl.startsWith("/")) "$host$rawUrl" else rawUrl
                            }
                            val isM4a = type.contains("audio/mp4", ignoreCase = true)
                            val container = if (isM4a) "m4a" else "webm"
                            val bitrate = a.optString("bitrate", "128000").toIntOrNull() ?: 128000
                            val kbps = (bitrate / 1000).coerceAtLeast(32)
                            val size = a.optString("clen", "0").toLongOrNull()
                                ?: ((bitrate.toLong() * duration.coerceAtLeast(60)) / 8L)

                            if (isM4a && bitrate > bestM4aBitrate) {
                                bestM4aBitrate = bitrate
                                bestM4aUrl = url
                                bestM4aSize = size
                            } else if (!isM4a && bitrate > bestWebmAudioBitrate) {
                                bestWebmAudioBitrate = bitrate
                                bestWebmAudioUrl = url
                                bestWebmAudioSize = size
                            }

                            audioOptions.add(
                                VideoFormatOption(
                                    id = "inv_audio_${itag.ifBlank { i.toString() }}_$kbps",
                                    label = "${container.uppercase()} ${if (kbps >= 110) "High Quality" else "Standard"}",
                                    resolutionOrBitrate = "$kbps kbps (${if (isM4a) "AAC / M4A" else "Opus / WebM"})",
                                    mediaType = "AUDIO",
                                    container = container,
                                    estimatedSizeBytes = size,
                                    isHd = kbps >= 110,
                                    downloadUrl = url,
                                    userAgent = WEB_USER_AGENT,
                                    bitrate = bitrate
                                )
                            )
                        }

                        val rankedVideoMap = linkedMapOf<String, RankedVideoOption>()
                        val formatStreams = json.optJSONArray("formatStreams") ?: JSONArray()
                        for (i in 0 until formatStreams.length()) {
                            val v = formatStreams.getJSONObject(i)
                            val rawUrl = v.optString("url", "")
                            if (rawUrl.isBlank()) continue
                            val itag = extractItagFromItem(v, rawUrl)
                            val url = if (useLocalProxy) {
                                if (itag.isBlank()) continue
                                "$host/latest_version?id=$videoId&itag=$itag&local=true"
                            } else {
                                if (rawUrl.startsWith("/")) "$host$rawUrl" else rawUrl
                            }
                            val res = v.optString("resolution", "360p")
                            val height = res.replace(Regex("[^0-9]"), "").toIntOrNull() ?: 360
                            val fps = v.optInt("fps", 30)
                            putRankedVideo(
                                map = rankedVideoMap,
                                height = height,
                                fps = fps,
                                priority = 4,
                                option = VideoFormatOption(
                                    id = "inv_muxed_${itag.ifBlank { i.toString() }}_${height}p_${fps}fps",
                                    label = "${resolutionLabel(height)} (MP4)",
                                    resolutionOrBitrate = "$res • Direct MP4",
                                    mediaType = "VIDEO",
                                    container = "mp4",
                                    estimatedSizeBytes = ((1_000_000L * duration.coerceAtLeast(60)) / 8L),
                                    isHd = height >= 720,
                                    downloadUrl = url,
                                    userAgent = WEB_USER_AGENT,
                                    height = height
                                )
                            )
                        }

                        for (i in 0 until adaptive.length()) {
                            val v = adaptive.getJSONObject(i)
                            val type = v.optString("type", "")
                            val isMp4 = type.startsWith("video/mp4", ignoreCase = true)
                            val isWebm = type.startsWith("video/webm", ignoreCase = true)
                            if (!isMp4 && !isWebm) continue

                            val pairedAudioUrl = if (isMp4) bestM4aUrl else bestWebmAudioUrl
                            val pairedAudioSize = if (isMp4) bestM4aSize else bestWebmAudioSize
                            if (pairedAudioUrl == null) continue

                            val rawUrl = v.optString("url", "")
                            if (rawUrl.isBlank()) continue
                            val itag = extractItagFromItem(v, rawUrl)
                            val url = if (useLocalProxy) {
                                if (itag.isBlank()) continue
                                "$host/latest_version?id=$videoId&itag=$itag&local=true"
                            } else {
                                if (rawUrl.startsWith("/")) "$host$rawUrl" else rawUrl
                            }
                            val res = v.optString("resolution", "")
                            val height = res.replace(Regex("[^0-9]"), "").toIntOrNull() ?: continue
                            val fps = v.optInt("fps", 30)
                            val bitrate = v.optString("bitrate", "1500000").toIntOrNull() ?: 1500000
                            val vSize = v.optString("clen", "0").toLongOrNull()
                                ?: ((bitrate.toLong() * duration.coerceAtLeast(60)) / 8L)

                            val container = if (isMp4) "mp4" else "webm"
                            val fpsSuffix = if (fps > 45) " 60fps" else ""
                            val priority = codecPriorityForAdaptive(type, isMp4)

                            putRankedVideo(
                                map = rankedVideoMap,
                                height = height,
                                fps = fps,
                                priority = priority,
                                option = VideoFormatOption(
                                    id = "inv_adaptive_${itag.ifBlank { i.toString() }}_${height}p_${fps}fps_$container",
                                    label = "${resolutionLabel(height)}$fpsSuffix (${container.uppercase()})",
                                    resolutionOrBitrate = "$res • ${fps}fps • ${container.uppercase()} Audio+Video",
                                    mediaType = "VIDEO",
                                    container = container,
                                    estimatedSizeBytes = vSize + pairedAudioSize,
                                    isHd = height >= 720,
                                    downloadUrl = url,
                                    audioStreamUrl = pairedAudioUrl,
                                    userAgent = WEB_USER_AGENT,
                                    height = height,
                                    bitrate = bitrate
                                )
                            )
                        }

                        if (rankedVideoMap.isNotEmpty() || audioOptions.isNotEmpty()) {
                            val candidate = ExtractedVideoInfo(
                                videoId = videoId,
                                title = title,
                                author = author,
                                thumbnailUrl = thumb,
                                durationSeconds = duration,
                                viewCountText = formatViewCount(views),
                                videoFormats = sortRankedVideos(rankedVideoMap),
                                audioFormats = audioOptions
                                    .sortedWith(compareByDescending<VideoFormatOption> { it.container == "m4a" }.thenByDescending { it.bitrate })
                                    .distinctBy { "${it.container}_${it.bitrate / 20000}" },
                                subtitles = subs,
                                originalUrl = canonicalUrl
                            )
                            val verified = filterReachableStreams(candidate, !useLocalProxy)
                            if (verified.videoFormats.isNotEmpty() || verified.audioFormats.isNotEmpty()) {
                                return verified
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    suspend fun fetchPlaylistInfo(url: String): Result<ExtractedPlaylistInfo> = withContext(Dispatchers.IO) {
        val playlistId = extractPlaylistId(url) ?: return@withContext Result.failure(
            IllegalArgumentException("Invalid YouTube playlist URL.")
        )

        try {
            val initialData = fetchPlaylistBrowseJson(playlistId)
                ?: fetchPlaylistHtmlJson(playlistId)

            if (initialData != null) {
                val items = mutableListOf<ExtractedPlaylistItem>()
                collectPlaylistItems(initialData, items)

                val uniqueItems = items.distinctBy { it.videoId }
                if (uniqueItems.isNotEmpty()) {
                    val headerTitle = initialData
                        .optJSONObject("header")
                        ?.optJSONObject("playlistHeaderRenderer")
                        ?.optJSONObject("title")
                        ?.optString("simpleText")
                        ?.takeIf { it.isNotBlank() }
                        ?: initialData
                            .optJSONObject("metadata")
                            ?.optJSONObject("playlistMetadataRenderer")
                            ?.optString("title")
                            ?.takeIf { it.isNotBlank() }
                        ?: "YouTube Playlist"

                    val channelTitle = initialData
                        .optJSONObject("header")
                        ?.optJSONObject("playlistHeaderRenderer")
                        ?.optJSONObject("ownerText")
                        ?.optJSONArray("runs")
                        ?.optJSONObject(0)
                        ?.optString("text")
                        ?.takeIf { it.isNotBlank() }
                        ?: uniqueItems.first().author

                    return@withContext Result.success(
                        ExtractedPlaylistInfo(
                            playlistId = playlistId,
                            title = headerTitle,
                            channelTitle = channelTitle,
                            videoCount = uniqueItems.size,
                            thumbnailUrl = uniqueItems.first().thumbnailUrl,
                            items = uniqueItems
                        )
                    )
                }
            }

            fetchPlaylistViaPipedFallback(playlistId)?.let {
                return@withContext Result.success(it)
            }

            Result.failure(IllegalStateException("Could not load playlist from YouTube (it may be private or empty)."))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchPlaylistViaPipedFallback(playlistId: String): ExtractedPlaylistInfo? {
        val hosts = listOf(
            "https://pipedapi.kavin.rocks",
            "https://api.piped.private.coffee"
        )
        for (host in hosts) {
            try {
                val req = Request.Builder()
                    .url("$host/playlists/$playlistId")
                    .header("User-Agent", WEB_USER_AGENT)
                    .build()
                fallbackClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) continue
                    val body = resp.body?.string() ?: continue
                    val json = JSONObject(body)
                    if (json.has("error")) continue

                    val title = json.optString("name", "YouTube Playlist")
                    val uploader = json.optString("uploader", "YouTube")
                    val related = json.optJSONArray("relatedStreams") ?: continue
                    val items = mutableListOf<ExtractedPlaylistItem>()
                    for (i in 0 until related.length()) {
                        val r = related.getJSONObject(i)
                        val relUrl = r.optString("url", "")
                        val vid = extractVideoId("https://www.youtube.com$relUrl") ?: continue
                        items.add(
                            ExtractedPlaylistItem(
                                videoId = vid,
                                title = r.optString("title", "Video $vid"),
                                author = r.optString("uploaderName", uploader),
                                thumbnailUrl = r.optString("thumbnail", "https://i.ytimg.com/vi/$vid/hqdefault.jpg"),
                                durationSeconds = r.optLong("duration", 0L),
                                originalUrl = "https://www.youtube.com/watch?v=$vid"
                            )
                        )
                    }
                    val unique = items.distinctBy { it.videoId }
                    if (unique.isNotEmpty()) {
                        return ExtractedPlaylistInfo(
                            playlistId = playlistId,
                            title = title,
                            channelTitle = uploader,
                            videoCount = unique.size,
                            thumbnailUrl = json.optString("thumbnailUrl", unique.first().thumbnailUrl),
                            items = unique
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun fetchPlaylistBrowseJson(playlistId: String): JSONObject? {
        val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
        val payload = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20240726.00.00")
                    put("hl", "en")
                    put("gl", "US")
                })
            })
            put("browseId", browseId)
        }

        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
            .header("Content-Type", "application/json")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                JSONObject(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchPlaylistHtmlJson(playlistId: String): JSONObject? {
        val request = Request.Builder()
            .url("https://www.youtube.com/playlist?list=$playlistId")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val html = response.body?.string() ?: return null
                extractJsonObjectAfterMarker(html, "var ytInitialData = ")
                    ?: extractJsonObjectAfterMarker(html, "ytInitialData = ")
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun collectPlaylistItems(node: Any?, out: MutableList<ExtractedPlaylistItem>) {
        when (node) {
            is JSONObject -> {
                val renderer = when {
                    node.has("playlistVideoRenderer") -> node.getJSONObject("playlistVideoRenderer")
                    node.has("playlistPanelVideoRenderer") -> node.getJSONObject("playlistPanelVideoRenderer")
                    else -> null
                }
                if (renderer != null) {
                    val vid = renderer.optString("videoId", "")
                    if (vid.isNotBlank()) {
                        val title = extractRunsOrSimpleText(renderer.optJSONObject("title")) ?: "Video $vid"
                        val author = extractRunsOrSimpleText(renderer.optJSONObject("shortBylineText"))
                            ?: extractRunsOrSimpleText(renderer.optJSONObject("longBylineText"))
                            ?: "YouTube"
                        val lengthSec = renderer.optString("lengthSeconds", "0").toLongOrNull() ?: 0L
                        val thumbs = renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                        val thumbUrl = if (thumbs != null && thumbs.length() > 0) {
                            normalizeThumbUrl(thumbs.getJSONObject(thumbs.length() - 1).optString("url", ""))
                        } else {
                            "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                        }

                        out.add(
                            ExtractedPlaylistItem(
                                videoId = vid,
                                title = title,
                                author = author,
                                thumbnailUrl = thumbUrl,
                                durationSeconds = lengthSec,
                                originalUrl = "https://www.youtube.com/watch?v=$vid"
                            )
                        )
                    }
                } else {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        collectPlaylistItems(node.opt(k), out)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectPlaylistItems(node.opt(i), out)
                }
            }
        }
    }

    fun fetchAndConvertSubtitlesToSrt(subtitleUrl: String): String? {
        if (subtitleUrl.isBlank()) return null
        return try {
            val cleanUrl = if (subtitleUrl.contains("fmt=")) subtitleUrl else "$subtitleUrl&fmt=srv1"
            val request = Request.Builder()
                .url(cleanUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val xml = response.body?.string() ?: return null
                convertTimedTextXmlToSrt(xml)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun convertTimedTextXmlToSrt(xml: String): String {
        val pattern = Pattern.compile("<text\\s+start=\"([0-9.]+)\"(?:\\s+dur=\"([0-9.]+)\")?[^>]*>(.*?)</text>", Pattern.DOTALL)
        val matcher = pattern.matcher(xml)
        val sb = StringBuilder()
        var index = 1

        while (matcher.find()) {
            val startSec = matcher.group(1)?.toDoubleOrNull() ?: 0.0
            val durSec = matcher.group(2)?.toDoubleOrNull() ?: 2.5
            val endSec = startSec + durSec
            val rawText = matcher.group(3) ?: ""
            val cleanText = decodeXmlEntities(rawText).replace(Regex("<[^>]+>"), "").trim()

            if (cleanText.isNotEmpty()) {
                sb.appendLine(index++)
                sb.appendLine("${formatSrtTimestamp(startSec)} --> ${formatSrtTimestamp(endSec)}")
                sb.appendLine(cleanText)
                sb.appendLine()
            }
        }
        return sb.toString()
    }

    private fun formatSrtTimestamp(seconds: Double): String {
        val totalMs = (seconds * 1000).toLong().coerceAtLeast(0L)
        val hours = totalMs / 3_600_000
        val minutes = (totalMs % 3_600_000) / 60_000
        val secs = (totalMs % 60_000) / 1000
        val millis = totalMs % 1000
        return String.format("%02d:%02d:%02d,%03d", hours, minutes, secs, millis)
    }

    private fun decodeXmlEntities(text: String): String {
        return text
            .replace("&amp;#39;", "'")
            .replace("&#39;", "'")
            .replace("&amp;quot;", "\"")
            .replace("&quot;", "\"")
            .replace("&amp;lt;", "<")
            .replace("&lt;", "<")
            .replace("&amp;gt;", ">")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("\n", " ")
    }

    private fun extractRunsOrSimpleText(obj: JSONObject?): String? {
        if (obj == null) return null
        val simple = obj.optString("simpleText", "")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return null
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.getJSONObject(i).optString("text", ""))
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    private fun extractJsonObjectAfterMarker(source: String, marker: String): JSONObject? {
        val startMarkerIdx = source.indexOf(marker)
        if (startMarkerIdx == -1) return null
        val jsonStart = source.indexOf('{', startMarkerIdx + marker.length)
        if (jsonStart == -1) return null

        var depth = 0
        var inString = false
        var escaped = false
        for (i in jsonStart until source.length) {
            val c = source[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        val jsonStr = source.substring(jsonStart, i + 1)
                        return try {
                            JSONObject(jsonStr)
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
        }
        return null
    }

    private fun resolutionLabel(height: Int): String {
        return when {
            height >= 2160 -> "2160p 4K UHD"
            height >= 1440 -> "1440p QHD"
            height >= 1080 -> "1080p Full HD"
            height >= 720 -> "720p HD"
            height >= 480 -> "480p SD"
            height >= 360 -> "360p"
            else -> "${height}p"
        }
    }

    private fun formatViewCount(views: Long): String {
        return when {
            views >= 1_000_000_000 -> String.format("%.1fB views", views / 1_000_000_000.0)
            views >= 1_000_000 -> String.format("%.1fM views", views / 1_000_000.0)
            views >= 1_000 -> String.format("%.1fK views", views / 1_000.0)
            views > 0 -> "$views views"
            else -> "YouTube"
        }
    }
}
