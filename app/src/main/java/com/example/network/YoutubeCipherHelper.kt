package com.example.network

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

internal object YoutubeCipherHelper {

    internal sealed class CipherOp {
        object Reverse : CipherOp()
        data class Splice(val index: Int) : CipherOp()
        data class Swap(val index: Int) : CipherOp()
    }

    private val cachedOpsByPlayerUrl = ConcurrentHashMap<String, List<CipherOp>>()

    fun resolveStreamUrl(
        item: org.json.JSONObject,
        playerJsUrl: String?,
        client: OkHttpClient,
        userAgent: String
    ): String {
        val directUrl = item.optString("url", "")
        if (directUrl.isNotBlank()) return directUrl

        val cipher = item.optString("signatureCipher", "")
            .ifBlank { item.optString("cipher", "") }
        if (cipher.isBlank()) return ""

        val params = parseQueryParams(cipher)
        val rawUrl = params["url"] ?: return ""
        val sig = params["s"]
        val sigParam = params["sp"] ?: "signature"

        if (sig.isNullOrBlank()) return rawUrl
        if (playerJsUrl.isNullOrBlank()) return ""

        val ops = getCipherOps(playerJsUrl, client, userAgent)
        if (ops.isEmpty()) return ""

        val decipheredSig = applyOps(sig, ops)
        val separator = if (rawUrl.contains("?")) "&" else "?"
        val encodedSig = java.net.URLEncoder.encode(decipheredSig, "UTF-8")
        return "$rawUrl$separator$sigParam=$encodedSig"
    }

    fun extractPlayerJsUrl(watchHtml: String): String? {
        val matcher = Pattern.compile("\"jsUrl\"\\s*:\\s*\"([^\"]+base\\.js)\"").matcher(watchHtml)
        if (matcher.find()) {
            val path = matcher.group(1)?.replace("\\/", "/") ?: return null
            return if (path.startsWith("http")) path else "https://www.youtube.com$path"
        }
        val scriptMatcher = Pattern.compile("src=\"(/s/player/[^\"]+base\\.js)\"").matcher(watchHtml)
        if (scriptMatcher.find()) {
            val path = scriptMatcher.group(1) ?: return null
            return "https://www.youtube.com$path"
        }
        return null
    }

    private fun getCipherOps(
        playerJsUrl: String,
        client: OkHttpClient,
        userAgent: String
    ): List<CipherOp> {
        cachedOpsByPlayerUrl[playerJsUrl]?.let { return it }

        val js = try {
            val request = Request.Builder()
                .url(playerJsUrl)
                .header("User-Agent", userAgent)
                .build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                resp.body?.string() ?: return emptyList()
            }
        } catch (_: Exception) {
            return emptyList()
        }

        val ops = parseCipherOpsFromJs(js)
        if (ops.isNotEmpty()) {
            cachedOpsByPlayerUrl[playerJsUrl] = ops
        }
        return ops
    }

    internal fun parseCipherOpsFromJs(js: String): List<CipherOp> {
        // Locate the signature decipher function: e.g., function(a){a=a.split("");XY.ab(a,3);...return a.join("")}
        val fnPatterns = listOf(
            Pattern.compile("=\\s*function\\(a\\)\\{a=a\\.split\\(\"\"\\);(.*?)return a\\.join\\(\"\"\\)\\}"),
            Pattern.compile("function\\s+[a-zA-Z0-9_$]+\\(a\\)\\{a=a\\.split\\(\"\"\\);(.*?)return a\\.join\\(\"\"\\)\\}")
        )

        var fnBody: String? = null
        for (p in fnPatterns) {
            val m = p.matcher(js)
            if (m.find()) {
                fnBody = m.group(1)
                break
            }
        }
        if (fnBody.isNullOrBlank()) return emptyList()

        // Extract helper object name from statements like XY.ab(a,3) or XY["ab"](a,3)
        val helperNameMatcher = Pattern.compile("([a-zA-Z0-9_$]+)(?:\\.[a-zA-Z0-9_$]+|\\[\"[a-zA-Z0-9_$]+\"\\])\\(a,").matcher(fnBody)
        if (!helperNameMatcher.find()) return emptyList()
        val helperName = Pattern.quote(helperNameMatcher.group(1) ?: return emptyList())

        // Find helper object definition: var/let/const XY={...}; or ,XY={...},
        val helperStartPattern = Pattern.compile("(?:^|(?:var|let|const)\\s+|[,;\\n\\r])$helperName\\s*=\\s*\\{")
        val helperStartMatcher = helperStartPattern.matcher(js)
        if (!helperStartMatcher.find()) return emptyList()
        val objOpenIdx = helperStartMatcher.end() - 1
        var depth = 0
        var objEndIdx = -1
        for (idx in objOpenIdx until js.length) {
            when (js[idx]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        objEndIdx = idx
                        break
                    }
                }
            }
        }
        if (objEndIdx <= objOpenIdx) return emptyList()
        val helperDef = js.substring(objOpenIdx + 1, objEndIdx)

        // Map each method name in helperDef to its operation type
        val methodTypes = mutableMapOf<String, String>()
        val methodRegex = Pattern.compile("([a-zA-Z0-9_$]+)\\s*:\\s*function\\([^)]*\\)\\{([^}]+)\\}")
        val mm = methodRegex.matcher(helperDef)
        while (mm.find()) {
            val name = mm.group(1) ?: continue
            val body = mm.group(2) ?: continue
            when {
                body.contains("reverse()") -> methodTypes[name] = "reverse"
                body.contains("splice(") -> methodTypes[name] = "splice"
                body.contains("var c=a[0]") || body.contains("a[0]=a[b%a.length]") || body.contains("%a.length") -> methodTypes[name] = "swap"
            }
        }
        if (methodTypes.isEmpty()) return emptyList()

        val ops = mutableListOf<CipherOp>()
        val callPattern = Pattern.compile("(?:[a-zA-Z0-9_$]+)(?:\\.([a-zA-Z0-9_$]+)|\\[\"([a-zA-Z0-9_$]+)\"\\])\\(a,(\\d+)\\)")
        val cm = callPattern.matcher(fnBody)
        while (cm.find()) {
            val methodName = cm.group(1) ?: cm.group(2) ?: continue
            val arg = cm.group(3)?.toIntOrNull() ?: 0
            when (methodTypes[methodName]) {
                "reverse" -> ops.add(CipherOp.Reverse)
                "splice" -> ops.add(CipherOp.Splice(arg))
                "swap" -> ops.add(CipherOp.Swap(arg))
            }
        }
        return ops
    }

    private fun applyOps(sig: String, ops: List<CipherOp>): String {
        val chars = sig.toMutableList()
        for (op in ops) {
            when (op) {
                is CipherOp.Reverse -> chars.reverse()
                is CipherOp.Splice -> {
                    val count = op.index.coerceAtMost(chars.size)
                    repeat(count) {
                        if (chars.isNotEmpty()) chars.removeAt(0)
                    }
                }
                is CipherOp.Swap -> {
                    if (chars.isNotEmpty()) {
                        val idx = op.index % chars.size
                        val tmp = chars[0]
                        chars[0] = chars[idx]
                        chars[idx] = tmp
                    }
                }
            }
        }
        return chars.joinToString("")
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        query.split("&").forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val key = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val value = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                map[key] = value
            }
        }
        return map
    }
}
