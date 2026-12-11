package com.CXXX

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorApi
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLEncoder

open class Xtremestream : ExtractorApi() {
    override var name = "Xtremestream"
    override var mainUrl = "https://pervl4.xtremestream.xyz"
    override val requiresReferer = true

    override suspend fun getUrl(
        url: String,
        referer: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ) {
        val cleanUrl = if (url.startsWith("//")) "https:$url" else url
        val response = try {
            app.get(
                cleanUrl,
                headers = mapOf(
                    "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
                    "Referer" to (referer ?: "https://tube.perverzija.com/"),
                    "User-Agent" to USER_AGENT
                )
            )
        } catch (e: Exception) {
            return
        }

        val finalUrl = response.url
        val host = runCatching { URI(finalUrl).host }.getOrNull()
            ?: cleanUrl.substringAfter("://").substringBefore("/")
        val html = response.text

        // 1. Modern XSFTK boot player extractor
        val bootMatch = Regex("""XSFTK\.boot\(\s*["']([^"']+)["']\s*,\s*["']([^"']+)["']""").find(html)
        if (bootMatch != null) {
            val videoId = bootMatch.groupValues[1]
            val vt = bootMatch.groupValues[2]
            if (extractXsftk(host, finalUrl, videoId, vt, callback)) {
                return
            }
        }

        // 2. Legacy var video_id extractor
        extractLegacy(html, finalUrl, callback)
    }

    private suspend fun extractXsftk(
        host: String,
        playerUrl: String,
        videoId: String,
        vt: String,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val encodedData = URLEncoder.encode(videoId, "UTF-8")
        val encodedVt = URLEncoder.encode(vt, "UTF-8")
        val apiBase = "https://$host/player/proto_api.php?data=$encodedData"
        val playerHeaders = mapOf(
            "Referer" to playerUrl,
            "User-Agent" to USER_AGENT
        )
        val xsHeaders = playerHeaders + ("X-XS-P" to "1")

        return try {
            // The player endpoint rejects castmaster with "cast-proof" unless manifest
            // has been requested for this vt token (mirroring XSFTK.boot initialization).
            runCatching {
                app.get("$apiBase&op=key&vt=$encodedVt", headers = xsHeaders)
            }
            app.get("$apiBase&op=manifest&vt=$encodedVt", headers = playerHeaders)

            val castSignResp = app.get("$apiBase&op=castsign&vt=$encodedVt", headers = xsHeaders)
            val castToken = castSignResp.text.trim()
            if (!castSignResp.isSuccessful ||
                castToken.isBlank() ||
                castToken.contains("error", ignoreCase = true) ||
                castToken.contains("forbidden", ignoreCase = true) ||
                castToken.contains("403")
            ) {
                return false
            }

            val encodedCt = URLEncoder.encode(castToken, "UTF-8")
            val castMasterUrl = "$apiBase&op=castmaster&vt=$encodedVt&ct=$encodedCt"
            val masterResp = app.get(castMasterUrl, headers = playerHeaders)
            val masterRes = masterResp.text
            if (!masterResp.isSuccessful || !masterRes.contains("#EXT-X-STREAM-INF")) {
                return false
            }

            var currentQuality: Int? = null
            var pendingStream = false
            var emitted = false
            val emittedQualities = mutableSetOf<Int>()

            for (line in masterRes.lines()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue

                if (trimmed.startsWith("#EXT-X-STREAM-INF")) {
                    val resMatch = Regex("""RESOLUTION=\d+x(\d+)""").find(trimmed)
                    currentQuality = resMatch?.groupValues?.get(1)?.toIntOrNull()
                    pendingStream = true
                } else if (pendingStream && !trimmed.startsWith("#")) {
                    val streamUrl = resolveStreamUrl(host, playerUrl, trimmed)
                    val qualityVal = currentQuality
                        ?: Regex("""[?&]q=(\d+)""").find(streamUrl)?.groupValues?.get(1)?.toIntOrNull()
                        ?: Qualities.Unknown.value
                    val label = if (qualityVal != Qualities.Unknown.value) "$name ${qualityVal}p" else "$name Stream"

                    emitM3u8Link(label, streamUrl, qualityVal, playerUrl, playerHeaders, callback)
                    emittedQualities.add(qualityVal)
                    emitted = true
                    currentQuality = null
                    pendingStream = false
                }
            }

            if (emitted && 2160 !in emittedQualities) {
                // castmaster caps its variant list at 1080p even when a 2160p (4K) stream exists on castmedia
                val url2160 = "$apiBase&vt=$encodedVt&ct=$encodedCt&op=castmedia&q=2160"
                runCatching {
                    val resp2160 = app.get(url2160, headers = playerHeaders)
                    if (resp2160.isSuccessful && resp2160.text.contains("#EXTM3U")) {
                        emitM3u8Link("$name 2160p", url2160, 2160, playerUrl, playerHeaders, callback)
                    }
                }
            }

            if (emitted) {
                emitM3u8Link("$name Auto", castMasterUrl, Qualities.Unknown.value, playerUrl, playerHeaders, callback)
            }
            emitted
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun extractLegacy(
        html: String,
        playerUrl: String,
        callback: (ExtractorLink) -> Unit
    ) {
        val playerScript = Jsoup.parse(html)
            .selectXpath("//script[contains(text(),'var video_id')]")
            .html()
        if (playerScript.isBlank()) return

        val videoId = playerScript.substringAfter("var video_id = `").substringBefore("`;")
        val m3u8LoaderUrl = playerScript.substringAfter("var m3u8_loader_url = `").substringBefore("`;")
        if (videoId.isBlank() || m3u8LoaderUrl.isBlank()) return

        val headers = mapOf(
            "Accept" to "*/*",
            "Referer" to playerUrl,
            "User-Agent" to USER_AGENT
        )
        listOf(1080, 720, 480).forEach { resolution ->
            emitM3u8Link(
                linkName = "$name ${resolution}p",
                streamUrl = "$m3u8LoaderUrl/$videoId&q=$resolution",
                qualityVal = resolution,
                playerUrl = playerUrl,
                headers = headers,
                callback = callback
            )
        }
    }

    private suspend fun emitM3u8Link(
        linkName: String,
        streamUrl: String,
        qualityVal: Int,
        playerUrl: String,
        headers: Map<String, String>,
        callback: (ExtractorLink) -> Unit
    ) {
        callback.invoke(
            newExtractorLink(
                source = name,
                name = linkName,
                url = streamUrl,
                type = ExtractorLinkType.M3U8
            ) {
                this.quality = qualityVal
                this.referer = playerUrl
                this.headers = headers
            }
        )
    }

    private fun resolveStreamUrl(host: String, playerUrl: String, rawUrl: String): String {
        return when {
            rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
            rawUrl.startsWith("//") -> "https:$rawUrl"
            rawUrl.startsWith("/") -> "https://$host$rawUrl"
            else -> runCatching { URI(playerUrl).resolve(rawUrl).toString() }.getOrDefault(rawUrl)
        }
    }
}
