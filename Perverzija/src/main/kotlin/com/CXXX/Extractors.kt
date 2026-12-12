package com.CXXX

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorApi
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

        coroutineScope {
            // The legacy player stores its video id on the last line of a 1 MB
            // page, but the id is already present in the iframe URL, so the
            // playlist probe only needs the loader endpoint. Running it next to
            // the page request removes a full round trip from legacy playback.
            val earlyProbe = async { probeQualitiesFor(cleanUrl) }

            val response = try {
                app.get(
                    cleanUrl,
                    headers = mapOf(
                        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
                        "Referer" to (referer ?: "https://tube.perverzija.com/"),
                        "User-Agent" to USER_AGENT
                    ),
                    timeout = 30L
                )
            } catch (e: Exception) {
                earlyProbe.cancel()
                return@coroutineScope
            }

            val finalUrl = response.url
            val host = runCatching { URI(finalUrl).host }.getOrNull()
                ?: cleanUrl.substringAfter("://").substringBefore("/")
            val html = response.text

            // 1. Modern XSFTK boot player
            val bootMatch = Regex("""XSFTK\.boot\(\s*["']([^"']+)["']\s*,\s*["']([^"']+)["']""").find(html)
            if (bootMatch != null) {
                earlyProbe.cancel()
                extractXsftk(host, finalUrl, bootMatch.groupValues[1], bootMatch.groupValues[2], callback)
                return@coroutineScope
            }

            // 2. Legacy player: only qualities that returned a real playlist are
            // emitted, so the first entry is never a dead 1080p/1440p link.
            val probed = earlyProbe.await()
            if (probed.isNotEmpty()) {
                emitProbed(probed, finalUrl, callback)
                return@coroutineScope
            }
            extractLegacy(html, finalUrl, callback)
        }
    }

    private suspend fun probeQualitiesFor(playerUrl: String): List<Pair<Int, String>> {
        val uri = runCatching { URI(playerUrl) }.getOrNull() ?: return emptyList()
        val host = uri.host ?: return emptyList()
        val data = uri.query
            ?.split("&")
            ?.firstOrNull { it.startsWith("data=") }
            ?.substringAfter("data=")
            ?.takeIf { it.isNotBlank() }
            ?: return emptyList()
        val encodedData = URLEncoder.encode(data, "UTF-8")
        return probeQualities("https://$host/player/xs1.php?data=", encodedData, playerUrl)
    }

    /**
     * Requests every quality at once instead of one after another and keeps
     * only the ones that answer with an actual HLS playlist.
     */
    private suspend fun probeQualities(
        loaderUrl: String,
        videoId: String,
        referer: String
    ): List<Pair<Int, String>> {
        val headers = mapOf(
            "Referer" to referer,
            "User-Agent" to USER_AGENT
        )
        return coroutineScope {
            listOf(2160, 1440, 1080, 720, 480).map { quality ->
                async {
                    val streamUrl = "$loaderUrl$videoId&q=$quality"
                    val valid = runCatching {
                        val resp = app.get(streamUrl, headers = headers, timeout = 15L)
                        resp.isSuccessful && resp.text.contains("#EXTM3U")
                    }.getOrDefault(false)
                    if (valid) quality to streamUrl else null
                }
            }.awaitAll().filterNotNull()
        }
    }

    private suspend fun emitProbed(
        links: List<Pair<Int, String>>,
        playerUrl: String,
        callback: (ExtractorLink) -> Unit
    ) {
        val headers = mapOf(
            "Referer" to playerUrl,
            "User-Agent" to USER_AGENT
        )
        links.sortedByDescending { it.first }.forEach { (qualityVal, streamUrl) ->
            emitM3u8Link("$name ${qualityVal}p", streamUrl, qualityVal, playerUrl, headers, callback)
        }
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
            // The player endpoint rejects castmaster with "cast-proof" unless
            // manifest has been requested for this vt token (mirroring
            // XSFTK.boot initialization).
            runCatching {
                app.get("$apiBase&op=key&vt=$encodedVt", headers = xsHeaders, timeout = 20L)
            }
            app.get("$apiBase&op=manifest&vt=$encodedVt", headers = playerHeaders, timeout = 20L)

            val castSignResp = app.get("$apiBase&op=castsign&vt=$encodedVt", headers = xsHeaders, timeout = 20L)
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
            val masterResp = app.get(castMasterUrl, headers = playerHeaders, timeout = 20L)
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
                    val resp2160 = app.get(url2160, headers = playerHeaders, timeout = 20L)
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

        val probed = probeQualities(m3u8LoaderUrl, videoId, playerUrl)
        if (probed.isNotEmpty()) {
            emitProbed(probed, playerUrl, callback)
            return
        }

        // Best-effort fallback when every probe failed transiently: 720/480 are
        // present on virtually every legacy upload, while 1080 is often absent.
        val headers = mapOf(
            "Referer" to playerUrl,
            "User-Agent" to USER_AGENT
        )
        listOf(720, 480).forEach { resolution ->
            emitM3u8Link(
                linkName = "$name ${resolution}p",
                streamUrl = "$m3u8LoaderUrl$videoId&q=$resolution",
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
