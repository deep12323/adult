package com.Phisher98

import android.content.Context
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.utils.*
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder

data class CatalogueItem(
    val name: String,
    val path: String,
    val category: String
)

class CornHubProvider : MainAPI() {
    private val globalTvType = TvType.NSFW
    override var mainUrl              = "https://www.pornhub.org"
    override var name                 = "CornHub"
    override val hasMainPage          = true
    override var lang                 = "en"
    override val hasQuickSearch       = false
    override val hasDownloadSupport   = true
    override val hasChromecastSupport = true
    override val supportedTypes       = setOf(TvType.NSFW)
    override val vpnStatus            = VPNStatus.MightBeNeeded

    companion object {
        var pluginContext: Context? = null
        const val PREFS_NAME = "cornhub_settings"
        const val KEY_SELECTED_CATALOGUES = "selected_catalogues"

        val defaultSelectedCatalogues = setOf(
            "Recently Featured",
            "Top Rated",
            "Most Viewed",
            "Hottest",
            "Professional",
            "Longest",
            "Homemade",
            "Newest"
        )

        val allCatalogues = listOf(
            // Essential (8)
            CatalogueItem("Recently Featured", "/video?o=mr&hd=1&page=", "Essential"),
            CatalogueItem("Top Rated", "/video?o=tr&t=w&hd=1&page=", "Essential"),
            CatalogueItem("Most Viewed", "/video?o=mv&t=w&hd=1&page=", "Essential"),
            CatalogueItem("Hottest", "/video?o=ht&t=w&hd=1&page=", "Essential"),
            CatalogueItem("Professional", "/video?p=professional&hd=1&page=", "Essential"),
            CatalogueItem("Longest", "/video?o=lg&hd=1&page=", "Essential"),
            CatalogueItem("Homemade", "/video?p=homemade&hd=1&page=", "Essential"),
            CatalogueItem("Newest", "/video?o=cm&t=w&hd=1&page=", "Essential"),

            // Categories (32)
            CatalogueItem("60FPS", "/video?c=105", "Categories"),
            CatalogueItem("18-25", "/categories/teen", "Categories"),
            CatalogueItem("Amateur", "/video?c=3", "Categories"),
            CatalogueItem("Anal", "/video?c=35", "Categories"),
            CatalogueItem("Asian", "/video?c=1", "Categories"),
            CatalogueItem("Babe", "/categories/babe", "Categories"),
            CatalogueItem("BBW", "/video?c=6", "Categories"),
            CatalogueItem("Big Ass", "/video?c=4", "Categories"),
            CatalogueItem("Big Dick", "/video?c=7", "Categories"),
            CatalogueItem("Big Tits", "/video?c=8", "Categories"),
            CatalogueItem("Blonde", "/video?c=9", "Categories"),
            CatalogueItem("Blowjob", "/video?c=13", "Categories"),
            CatalogueItem("Brunette", "/video?c=11", "Categories"),
            CatalogueItem("College (18+)", "/categories/college", "Categories"),
            CatalogueItem("Cosplay", "/video?c=241", "Categories"),
            CatalogueItem("Creampie", "/video?c=15", "Categories"),
            CatalogueItem("Cuckold", "/video?c=242", "Categories"),
            CatalogueItem("Cumshot", "/video?c=16", "Categories"),
            CatalogueItem("Ebony", "/video?c=17", "Categories"),
            CatalogueItem("Euro", "/video?c=55", "Categories"),
            CatalogueItem("Feet", "/video?c=93", "Categories"),
            CatalogueItem("Hardcore", "/video?c=21", "Categories"),
            CatalogueItem("Interracial", "/video?c=25", "Categories"),
            CatalogueItem("Latina", "/video?c=26", "Categories"),
            CatalogueItem("Lesbian", "/video?c=27", "Categories"),
            CatalogueItem("Massage", "/video?c=78", "Categories"),
            CatalogueItem("MILF", "/video?c=29", "Categories"),
            CatalogueItem("POV", "/video?c=41", "Categories"),
            CatalogueItem("Threesome", "/video?c=65", "Categories"),
            CatalogueItem("Verified Amateurs", "/video?c=138", "Categories"),
            CatalogueItem("Verified Couples", "/video?c=482", "Categories"),
            CatalogueItem("Verified Models", "/video?c=139", "Categories"),
        )

        fun getSelectedCatalogues(ctx: Context? = pluginContext): Set<String> {
            val context = ctx ?: pluginContext ?: return defaultSelectedCatalogues
            return try {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.getStringSet(KEY_SELECTED_CATALOGUES, null)?.toSet() ?: defaultSelectedCatalogues
            } catch (e: Exception) {
                defaultSelectedCatalogues
            }
        }

        fun setSelectedCatalogues(ctx: Context, set: Set<String>) {
            try {
                val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putStringSet(KEY_SELECTED_CATALOGUES, HashSet(set)).apply()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    override val mainPage: List<MainPageData>
        get() {
            val selected = getSelectedCatalogues(pluginContext)
            val filtered = allCatalogues.filter { selected.contains(it.name) }
            val active = if (filtered.isEmpty()) {
                allCatalogues.take(1)
            } else {
                filtered
            }
            return mainPageOf(
                *active.map { "$mainUrl${it.path}" to it.name }.toTypedArray()
            )
        }

    private val cookies = mapOf(
        "hasVisited" to "1",
        "accessAgeDisclaimerPH" to "1",
        "age_verified" to "1",
        "platform" to "pc"
    )

    private val defaultHeaders = mapOf(
        "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
        "Accept-Language" to "en-US,en;q=0.9"
    )

    private suspend fun fetchPagePreferringFastly(url: String, maxAttempts: Int = 3): Pair<String, Document> {
        var bestResponse = app.get(url, headers = defaultHeaders, cookies = cookies)
        var bestHtml = bestResponse.text
        var bestCdn77Count = countOccurrences(bestHtml, "pix-cdn77.phncdn.com")
        var bestFastlyCount = countOccurrences(bestHtml, "pix-fl.phncdn.com")

        // Pornhub randomly serves pix-cdn77.phncdn.com (blocked/timing out on some ISPs) vs pix-fl.phncdn.com;
        // retry when cdn77 dominates so cards/posters resolve from working Fastly/ei CDNs.
        if (bestCdn77Count <= bestFastlyCount) {
            return bestResponse.url to bestResponse.document
        }

        for (attempt in 2..maxAttempts) {
            val candidate = runCatching { app.get(url, headers = defaultHeaders, cookies = cookies) }.getOrNull() ?: continue
            val html = candidate.text
            val cdn77Count = countOccurrences(html, "pix-cdn77.phncdn.com")
            val fastlyCount = countOccurrences(html, "pix-fl.phncdn.com")
            if (cdn77Count < bestCdn77Count || (cdn77Count == bestCdn77Count && fastlyCount > bestFastlyCount)) {
                bestResponse = candidate
                bestHtml = html
                bestCdn77Count = cdn77Count
                bestFastlyCount = fastlyCount
            }
            if (bestCdn77Count <= bestFastlyCount) break
        }
        return bestResponse.url to bestResponse.document
    }

    private fun countOccurrences(text: String, needle: String): Int {
        var count = 0
        var index = 0
        while (true) {
            val found = text.indexOf(needle, index)
            if (found < 0) break
            count++
            index = found + needle.length
        }
        return count
    }

    private fun extractOrigin(url: String): String {
        return try {
            val uri = URI(url)
            if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
                "${uri.scheme}://${uri.host}"
            } else {
                mainUrl
            }
        } catch (_: Exception) {
            mainUrl
        }
    }

    private fun parseSearchQuality(el: Element): SearchQuality? {
        val badgeText = el.selectFirst("span.hd-thumbnail")?.text()?.trim()?.uppercase() ?: return null
        return when {
            badgeText.contains("4K") || badgeText.contains("2160") -> SearchQuality.UHD
            badgeText.contains("HD") -> SearchQuality.HD
            else -> null
        }
    }

    private fun Element.toVideoSearchResponse(baseOrigin: String = mainUrl): SearchResponse? {
        val anchor = selectFirst("span.title a[href*=view_video], a[href*=view_video], div.phimage a[href*=view_video]")
            ?: return null
        val rawHref = anchor.attr("href").trim()
        if (rawHref.isBlank() || rawHref == "#" || rawHref.startsWith("javascript:")) return null

        val link = when {
            rawHref.startsWith("http://") || rawHref.startsWith("https://") -> rawHref
            rawHref.startsWith("//") -> "https:$rawHref"
            rawHref.startsWith("/") -> "$baseOrigin$rawHref"
            else -> fixUrlNull(rawHref) ?: return null
        }

        val title = selectFirst("span.title a")?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: anchor.attr("title").trim().takeIf { it.isNotBlank() }
            ?: selectFirst("div.phimage a")?.attr("title")?.trim()?.takeIf { it.isNotBlank() }
            ?: return null

        val img = fetchImgUrl(selectFirst("div.phimage img, img"))
        val badgeQuality = parseSearchQuality(this)

        return newMovieSearchResponse(
            name = title,
            url = link,
            type = globalTvType,
        ) {
            this.posterUrl = img
            this.quality = badgeQuality
        }
    }

    private fun parseVideoList(document: Document, baseOrigin: String = mainUrl): List<SearchResponse> {
        val items = document.select("li.pcVideoListItem, li.videoblock")
            .ifEmpty { document.select("div.sectionWrapper div.wrap") }
        return items.mapNotNull { it.toVideoSearchResponse(baseOrigin) }.distinctBy { it.url }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val categoryData = request.data
        val categoryName = request.name
        val pagedLink = if (page > 0) {
            when {
                categoryData.endsWith("=") -> "$categoryData$page"
                categoryData.contains("?") -> "$categoryData&page=$page"
                else -> "$categoryData?page=$page"
            }
        } else {
            categoryData
        }
        val (resolvedUrl, document) = fetchPagePreferringFastly(pagedLink)
        val baseOrigin = extractOrigin(resolvedUrl)
        val home = parseVideoList(document, baseOrigin)
        if (home.isEmpty()) {
            throw ErrorLoadingException("No homepage data found!")
        }
        return newHomePageResponse(
            list = HomePageList(
                name = categoryName,
                list = home,
                isHorizontalImages = true
            ),
            hasNext = true
        )
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val url = "$mainUrl/video/search?search=$encoded"
        val (resolvedUrl, document) = fetchPagePreferringFastly(url)
        return parseVideoList(document, extractOrigin(resolvedUrl))
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val url = if (page > 1) {
            "$mainUrl/video/search?search=$encoded&page=$page"
        } else {
            "$mainUrl/video/search?search=$encoded"
        }
        val (resolvedUrl, document) = fetchPagePreferringFastly(url)
        val results = parseVideoList(document, extractOrigin(resolvedUrl))
        val hasNext = results.isNotEmpty() && document.selectFirst("li.page_next a") != null
        return newSearchResponseList(results, hasNext)
    }

    private fun parseIsoDurationMinutes(iso: String?): Int? {
        if (iso.isNullOrBlank()) return null
        val match = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""", RegexOption.IGNORE_CASE).find(iso) ?: return null
        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val mins = match.groupValues[2].toIntOrNull() ?: 0
        val secs = match.groupValues[3].toIntOrNull() ?: 0
        val total = hours * 60 + mins + if (secs >= 30) 1 else 0
        return total.takeIf { it > 0 }
    }

    private fun extractLdThumbnail(ldObj: JSONObject?): String? {
        val thumb = ldObj?.opt("thumbnailUrl") ?: return null
        val raw = when (thumb) {
            is JSONArray -> thumb.optString(0)
            is String -> thumb
            else -> null
        }?.trim()
        return raw?.takeIf { it.isNotBlank() && !it.startsWith("data:", ignoreCase = true) }
    }

    override suspend fun load(url: String): LoadResponse {
        val (resolvedUrl, soup) = fetchPagePreferringFastly(url)
        val baseOrigin = extractOrigin(resolvedUrl)

        var ldObj: JSONObject? = null
        for (script in soup.select("script[type=application/ld+json]")) {
            val parsed = runCatching { JSONObject(script.data()) }.getOrNull() ?: continue
            if (parsed.optString("@type") == "VideoObject") {
                ldObj = parsed
                break
            }
        }

        val flashvars = extractFlashvarsJson(soup)

        val title = soup.selectFirst(".title span, h1.title")?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: soup.selectFirst("head meta[property=og:title]")?.attr("content")?.trim()
            ?: ldObj?.optString("name")?.trim()
            ?: ""

        val posterCandidates = listOfNotNull(
            flashvars?.optString("image_url")?.trim()?.takeIf { it.isNotBlank() },
            soup.selectFirst("head meta[property=og:image]")?.attr("content")?.trim()?.takeIf { it.isNotBlank() },
            extractLdThumbnail(ldObj),
            fetchImgUrl(soup.selectFirst("div.video-wrapper .mainPlayerDiv img"))
        )
        val poster = posterCandidates.firstOrNull { !it.contains("pix-cdn77.phncdn.com") }
            ?: posterCandidates.firstOrNull()

        val description = ldObj?.optString("description")?.trim()?.takeIf { it.isNotBlank() }
            ?: soup.selectFirst("meta[name=description], meta[property=og:description]")?.attr("content")?.trim()
                ?.takeIf { it.isNotBlank() }
            ?: title

        val tags = soup.select("div.categoriesWrapper a, div.tagsWrapper a")
            .mapNotNull { el ->
                val t = el.text().trim().replace(", ", "")
                t.takeIf { it.isNotBlank() && !it.equals("Suggest", ignoreCase = true) && !it.startsWith("+") }
            }
            .distinct()

        val actors = soup.select("div.pornstarsWrapper a.pstar-list-btn")
            .mapNotNull { it.ownText().trim().ifBlank { it.text().trim() }.takeIf { a -> a.isNotBlank() } }
            .ifEmpty {
                soup.select("div.video-wrapper div.video-info-row.userRow div.userInfo div.usernameWrap a")
                    .mapNotNull { it.text().trim().takeIf { a -> a.isNotBlank() } }
            }
            .distinct()

        val durationMinutes = parseIsoDurationMinutes(ldObj?.optString("duration"))
            ?: flashvars?.optInt("video_duration", 0)?.takeIf { it > 0 }?.let { (it + 30) / 60 }

        val year = ldObj?.optString("uploadDate")?.take(4)?.toIntOrNull()

        val votesUp = soup.selectFirst("span.votesUp")?.attr("data-rating")?.toFloatOrNull()
        val votesDown = soup.selectFirst("span.votesDown")?.attr("data-rating")?.toFloatOrNull()
        val scoreVal = if (votesUp != null && votesDown != null && (votesUp + votesDown) > 0f) {
            Score.from10(((votesUp * 10f) / (votesUp + votesDown)).toString())
        } else {
            val pct = soup.selectFirst("span.percent")?.text()?.replace("%", "")?.trim()?.toFloatOrNull()
            pct?.let { Score.from10((it / 10f).toString()) }
        }

        val relatedVideo = soup.select("li.fixedSizeThumbContainer, ul#recommendedVideos li.pcVideoListItem, ul#relatedVideosCenter li.pcVideoListItem")
            .mapNotNull { it.toVideoSearchResponse(baseOrigin) }
            .distinctBy { it.url }

        return newMovieLoadResponse(title, url, globalTvType, url) {
            this.posterUrl = poster
            this.plot = description
            this.tags = tags
            this.duration = durationMinutes
            this.year = year
            this.score = scoreVal
            addActors(actors)
            this.recommendations = relatedVideo
        }
    }

    private fun extractFlashvarsJson(document: Document): JSONObject? {
        val flashvarsRegex = Regex("""var\s+flashvars_\d+\s*=\s*(\{.*?\})\s*;""", RegexOption.DOT_MATCHES_ALL)
        for (script in document.select("script")) {
            val data = script.data()
            if (!data.contains("mediaDefinitions")) continue
            val candidate = flashvarsRegex.find(data)?.groupValues?.get(1)
                ?: data.substringAfter("=", "").substringBeforeLast(";").trim()
            if (candidate.startsWith("{")) {
                try {
                    return JSONObject(candidate)
                } catch (_: Exception) {
                }
            }
        }
        return null
    }

    private suspend fun emitMediaDefinitions(
        mediaDefinitions: JSONArray,
        baseOrigin: String,
        refererUrl: String,
        seenUrls: MutableSet<String>,
        callback: (ExtractorLink) -> Unit,
        allowNestedGetMedia: Boolean = true
    ): Boolean {
        var found = false
        for (i in 0 until mediaDefinitions.length()) {
            val item = mediaDefinitions.optJSONObject(i) ?: continue
            val rawUrl = item.optString("videoUrl").trim()
            if (rawUrl.isBlank()) continue

            val videoUrl = when {
                rawUrl.startsWith("http://") || rawUrl.startsWith("https://") -> rawUrl
                rawUrl.startsWith("//") -> "https:$rawUrl"
                rawUrl.startsWith("/") -> "$baseOrigin$rawUrl"
                else -> "$baseOrigin/$rawUrl"
            }

            if (allowNestedGetMedia && videoUrl.contains("/video/get_media")) {
                val resText = runCatching {
                    app.get(
                        url = videoUrl,
                        headers = defaultHeaders + ("Referer" to refererUrl),
                        cookies = cookies
                    ).text.trim()
                }.getOrNull()
                if (!resText.isNullOrBlank() && resText.startsWith("[")) {
                    val nested = runCatching { JSONArray(resText) }.getOrNull()
                    if (nested != null && emitMediaDefinitions(nested, baseOrigin, refererUrl, seenUrls, callback, false)) {
                        found = true
                    }
                    continue
                }
            }

            if (!seenUrls.add(videoUrl)) continue

            val qualityObj = item.opt("quality")
            val parsedQuality = if (qualityObj != null && qualityObj !is JSONArray) {
                Regex("(\\d+)").find(qualityObj.toString())?.groupValues?.get(1)
                    ?.let { getQualityFromName(it) }
            } else {
                null
            } ?: item.optInt("height", 0).takeIf { it > 0 }?.let { getQualityFromName(it.toString()) }
                ?: Qualities.Unknown.value

            val qualityTag = if (parsedQuality != Qualities.Unknown.value) " ${parsedQuality}p" else ""
            val format = item.optString("format").lowercase()

            if (format == "hls" || videoUrl.contains(".m3u8")) {
                val generated = runCatching {
                    M3u8Helper.generateM3u8(
                        source = name,
                        streamUrl = videoUrl,
                        referer = "$baseOrigin/",
                        headers = defaultHeaders
                    )
                }.getOrDefault(emptyList())

                if (generated.isNotEmpty()) {
                    generated.forEach(callback)
                    found = true
                } else {
                    callback(
                        newExtractorLink(
                            source = name,
                            name = "$name$qualityTag (HLS)",
                            url = videoUrl,
                            type = ExtractorLinkType.M3U8
                        ) {
                            this.quality = parsedQuality
                            this.referer = "$baseOrigin/"
                        }
                    )
                    found = true
                }
            } else {
                callback(
                    newExtractorLink(
                        source = name,
                        name = "$name$qualityTag (MP4)",
                        url = videoUrl,
                        type = ExtractorLinkType.VIDEO
                    ) {
                        this.quality = parsedQuality
                        this.referer = "$baseOrigin/"
                    }
                )
                found = true
            }
        }
        return found
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val request = app.get(url = data, headers = defaultHeaders, cookies = cookies)
        val baseOrigin = extractOrigin(request.url)
        val flashvars = extractFlashvarsJson(request.document) ?: return false
        val mediaDefinitions = flashvars.optJSONArray("mediaDefinitions") ?: return false
        return emitMediaDefinitions(mediaDefinitions, baseOrigin, request.url, mutableSetOf(), callback)
    }

    private fun fetchImgUrl(imgsrc: Element?): String? {
        if (imgsrc == null) return null
        val attrs = listOf("data-src", "data-image", "data-thumb_url", "data-mediumthumb", "src")
        for (attr in attrs) {
            val value = imgsrc.attr(attr).trim()
            if (value.isNotBlank() && !value.startsWith("data:", ignoreCase = true)) {
                return if (value.startsWith("//")) "https:$value" else value
            }
        }
        return null
    }
}
