package com.CXXX

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorApi
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.getQualityFromName
import com.lagradost.cloudstream3.utils.newExtractorLink

/**
 * HQporner plays everything through mydaddy.cc:
 *   /blocks/altplayer.php?i=//mydaddy.cc/video/<hash>/
 *
 * The embed is a plain FluidPlayer page with direct MP4 sources:
 *   <source src="//s25.bigcdn.cc/pubs/<id>/1080.mp4" title="1080p60">
 *
 * mydaddy rejects requests without an hqporner referer ("This domain has been
 * blocked"), so the referer must always be forwarded.
 */
open class Mydaddy : ExtractorApi() {
    override val name = "Mydaddy"
    override val mainUrl = "https://mydaddy.cc"
    override val requiresReferer = true

    private val userAgent =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val qualityRegex = Regex(
        """(?:https?:)?//([A-Za-z0-9.-]+)/pubs/([A-Za-z0-9.]+)/(\d{3,4})\.mp4"""
    )

    override suspend fun getUrl(
        url: String,
        referer: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ) {
        val embedUrl = url
            .trim()
            .replace("://www.mydaddy.cc", "://mydaddy.cc")

        val pageReferer = referer?.takeIf { it.isNotBlank() } ?: "https://hqporner.com/"
        val html = app.get(
            embedUrl,
            headers = mapOf("User-Agent" to userAgent),
            referer = pageReferer,
            timeout = 30L
        ).text

        if (html.contains("This domain has been blocked")) return

        val links = LinkedHashMap<Int, String>()
        qualityRegex.findAll(html).forEach { match ->
            val host = match.groupValues[1]
            val pub = match.groupValues[2]
            val quality = match.groupValues[3].toIntOrNull() ?: return@forEach
            if (quality !in listOf(240, 360, 480, 540, 720, 1080, 1440, 2160)) return@forEach
            links.putIfAbsent(quality, "https://$host/pubs/$pub/$quality.mp4")
        }

        if (links.isEmpty()) return

        links.entries.sortedByDescending { it.key }.forEach { (quality, link) ->
            callback.invoke(
                newExtractorLink(
                    source = name,
                    name = "$name ${quality}p",
                    url = link
                ) {
                    this.referer = "https://mydaddy.cc/"
                    this.quality = getQualityFromName("${quality}p")
                }
            )
        }
    }
}
