package com.CXXX

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.utils.*
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import org.jsoup.nodes.Element
import java.net.URLEncoder

class Hqporner : MainAPI() {
    override var mainUrl              = "https://hqporner.com"
    override var name                 = "Hqporner"
    override val hasMainPage          = true
    override var lang                 = "en"
    override val hasDownloadSupport   = true
    override val supportedTypes       = setOf(TvType.NSFW)
    override val vpnStatus            = VPNStatus.MightBeNeeded

    // Cloudflare challenges every request from flagged IPs. The interceptor only
    // kicks in on a 403/503 from Cloudflare and reuses the solved cookies afterwards.
    private val cfInterceptor = CloudflareKiller()

    override val mainPage = mainPageOf(
        "${mainUrl}/category/milf" to "Milf",
        "${mainUrl}/category/asian" to "Asian",
        "${mainUrl}/category/japanese-girls-porn" to "Japanese",
        "${mainUrl}/studio/free-brazzers-videos" to "Brazzers",
        "${mainUrl}/category/big-tits" to "Big Tits",
        "${mainUrl}/category/1080p-porn" to "1080p Porn",
        "${mainUrl}/category/4k-porn" to "4k Porn",
        "${mainUrl}/top/week" to "Week TOP",
        "${mainUrl}/top/month" to "Month TOP",
        "${mainUrl}/top" to "All Time Best Porn",
    )

    private suspend fun getDocument(url: String) = app.get(
        url,
        referer = "$mainUrl/",
        interceptor = cfInterceptor,
        timeout = 30L
    ).document

    // Categories and top lists paginate as /category/milf/2, /top/week/2, ...
    private fun pageUrl(base: String, page: Int): String {
        val clean = base.trimEnd('/')
        return if (page <= 1) clean else "$clean/$page"
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val document = getDocument(pageUrl(request.data, page))
        val home = document.select("section.box.feature").mapNotNull { it.toSearchResult() }

        return newHomePageResponse(
            list = HomePageList(
                name = request.name,
                list = home,
                isHorizontalImages = true
            ),
            hasNext = home.isNotEmpty()
        )
    }

    private fun Element.toSearchResult(): SearchResponse? {
        val anchor = selectFirst("h3.meta-data-title a")
            ?: selectFirst("h3 a[href*=/hdporn/]")
            ?: return null
        val href = fixUrl(anchor.attr("href"))
        if (href.isBlank()) return null

        val title = anchor.text().trim().ifBlank { "No Title" }

        // The cover is lazy-loaded: either already in the img src or stored in
        // the defaultImage("//fastporndelivery.../main.jpg") hover handler.
        val hover = selectFirst("[onmouseleave]")?.attr("onmouseleave").orEmpty()
        val posterUrl = fixUrlNull(
            selectFirst("img[id^=cover_]")?.attr("src")
                ?: Regex("""defaultImage\(\s*["']([^"']+)["']""")
                    .find(hover)?.groupValues?.get(1)
        )

        return newMovieSearchResponse(title, LoadUrl(href, posterUrl).toJson(), TvType.NSFW) {
            this.posterUrl = posterUrl
        }
    }

    override suspend fun search(query: String): List<SearchResponse> {
        if (query.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val seen = LinkedHashSet<String>()
        val results = mutableListOf<SearchResponse>()

        for (page in 1..3) {
            val url = if (page == 1) "$mainUrl/?q=$encoded" else "$mainUrl/?q=$encoded&p=$page"
            val document = getDocument(url)
            val pageResults = document.select("section.box.feature").mapNotNull { it.toSearchResult() }
            if (pageResults.isEmpty()) break

            var added = 0
            pageResults.forEach { item ->
                if (seen.add(item.url)) {
                    results.add(item)
                    added++
                }
            }
            if (added == 0) break
        }

        return results
    }

    override suspend fun load(url: String): LoadResponse? {
        val d = tryParseJson<LoadUrl>(url) ?: return null
        val document = getDocument(d.href)

        val title = document.selectFirst("header h1")?.text()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: document.selectFirst("meta[property=og:title]")?.attr("content")
                ?.substringBefore(" - HQporner")?.trim()
            ?: "No Title"

        val plot = document.selectFirst("meta[name=description]")?.attr("content")?.trim()

        return newMovieLoadResponse(title, d.href, TvType.NSFW, d.href) {
            this.posterUrl = d.posterUrl
            this.plot = plot ?: "Hqporner"
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val document = getDocument(data)
        val html = document.html()
        val embeds = LinkedHashSet<String>()

        document.select("iframe[src]").forEach { iframe ->
            val src = iframe.attr("src").trim()
            if (src.contains("mydaddy", ignoreCase = true)) embeds.add(normalizeUrl(src))
        }

        // /blocks/altplayer.php?i=//mydaddy.cc/video/<hash>/
        Regex("""(?:altplayer|nativeplayer)\.php\?i=(//[^'"&\s]+)""")
            .findAll(html)
            .forEach { embeds.add(normalizeUrl(it.groupValues[1])) }

        Regex("""(?:https?:)?//(?:www\.)?mydaddy\.cc/video/[A-Za-z0-9]+/?""")
            .findAll(html)
            .forEach { embeds.add(normalizeUrl(it.value)) }

        if (embeds.isEmpty()) return false

        var emitted = false
        val extractor = Mydaddy()
        for (embed in embeds) {
            try {
                extractor.getUrl(embed, "$mainUrl/", subtitleCallback) { link ->
                    emitted = true
                    callback(link)
                }
            } catch (e: Exception) {
                logError(e)
            }
        }
        return emitted
    }

    private fun normalizeUrl(raw: String): String {
        val url = raw.trim()
        return when {
            url.startsWith("//") -> "https:$url"
            url.startsWith("http", ignoreCase = true) -> url
            else -> fixUrl(url)
        }
    }

    data class LoadUrl(
        val href: String,
        val posterUrl: String?
    )
}
