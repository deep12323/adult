package com.Eporner

import android.content.Context
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.utils.*
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Element
import java.math.BigInteger
import java.net.URLEncoder

data class CatalogueItem(
    val name: String,
    val path: String,
    val category: String
)

class Eporner : MainAPI() {
    override var mainUrl              = "https://www.eporner.com"
    override var name                 = "Eporner"
    override val hasMainPage          = true
    override var lang                 = "en"
    override val hasDownloadSupport   = true
    override val hasChromecastSupport = true
    override val supportedTypes       = setOf(TvType.NSFW)
    override val vpnStatus            = VPNStatus.MightBeNeeded

    companion object {
        var pluginContext: Context? = null
        const val PREFS_NAME = "eporner_settings"
        const val KEY_SELECTED_CATALOGUES = "selected_catalogues"

        val defaultSelectedCatalogues = setOf(
            "Recent Videos",
            "Best Videos",
            "Top Rated",
            "Most Viewed",
            "4K Ultra HD",
            "60 FPS"
        )

        val allCatalogues = listOf(
            // Essential (7)
            CatalogueItem("Recent Videos", "", "Essential"),
            CatalogueItem("Best Videos", "best-videos", "Essential"),
            CatalogueItem("Top Rated", "top-rated", "Essential"),
            CatalogueItem("Most Viewed", "most-viewed", "Essential"),
            CatalogueItem("4K Ultra HD", "cat/4k-porn", "Essential"),
            CatalogueItem("1080p HD", "cat/hd-1080p", "Essential"),
            CatalogueItem("60 FPS", "cat/60fps", "Essential"),

            // Categories (34)
            CatalogueItem("Amateur", "cat/amateur", "Categories"),
            CatalogueItem("Anal", "cat/anal", "Categories"),
            CatalogueItem("Asian", "cat/asian", "Categories"),
            CatalogueItem("ASMR", "cat/asmr", "Categories"),
            CatalogueItem("BBW", "cat/bbw", "Categories"),
            CatalogueItem("BDSM", "cat/bdsm", "Categories"),
            CatalogueItem("Big Ass", "cat/big-ass", "Categories"),
            CatalogueItem("Big Dick", "cat/big-dick", "Categories"),
            CatalogueItem("Big Tits", "cat/big-tits", "Categories"),
            CatalogueItem("Blonde", "cat/blonde", "Categories"),
            CatalogueItem("Blowjob", "cat/blowjob", "Categories"),
            CatalogueItem("Brunette", "cat/brunette", "Categories"),
            CatalogueItem("Cosplay", "cat/cosplay", "Categories"),
            CatalogueItem("Creampie", "cat/creampie", "Categories"),
            CatalogueItem("Cuckold", "cat/cuckold", "Categories"),
            CatalogueItem("Ebony", "cat/ebony", "Categories"),
            CatalogueItem("Footjob", "cat/footjob", "Categories"),
            CatalogueItem("Group Sex", "cat/group-sex", "Categories"),
            CatalogueItem("Hardcore", "cat/hardcore", "Categories"),
            CatalogueItem("Homemade", "cat/homemade", "Categories"),
            CatalogueItem("Interracial", "cat/interracial", "Categories"),
            CatalogueItem("Latina", "cat/latina", "Categories"),
            CatalogueItem("Lesbian", "cat/lesbian", "Categories"),
            CatalogueItem("Massage", "cat/massage", "Categories"),
            CatalogueItem("Mature", "cat/mature", "Categories"),
            CatalogueItem("MILF", "cat/milf", "Categories"),
            CatalogueItem("Orgy", "cat/orgy", "Categories"),
            CatalogueItem("POV", "cat/pov-porn", "Categories"),
            CatalogueItem("Pornstar", "cat/pornstar", "Categories"),
            CatalogueItem("Redhead", "cat/redhead", "Categories"),
            CatalogueItem("Stepmom", "cat/stepmom", "Categories"),
            CatalogueItem("Stepsister", "cat/stepsister", "Categories"),
            CatalogueItem("Teen", "cat/teens", "Categories"),
            CatalogueItem("Threesome", "cat/threesome", "Categories"),
            CatalogueItem("VR Porn", "cat/vr-porn", "Categories"),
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
                *active.map { it.path to it.name }.toTypedArray()
            )
        }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = when {
            request.data.isBlank() && page <= 1 -> "$mainUrl/"
            request.data.isBlank() -> "$mainUrl/$page/"
            page <= 1 -> "$mainUrl/${request.data}/"
            else -> "$mainUrl/${request.data}/$page/"
        }
        val document = app.get(url).document
        val home = document.select("div.mb").mapNotNull { it.toSearchResult() }
        return newHomePageResponse(
            list = HomePageList(
                name = request.name,
                list = home.distinctBy { it.url },
                isHorizontalImages = true
            ),
            hasNext = home.isNotEmpty()
        )
    }

    private fun parseSearchQuality(badge: String?): SearchQuality? {
        val text = badge?.uppercase() ?: return null
        return when {
            text.contains("4K") || text.contains("2160") -> SearchQuality.UHD
            text.contains("1440") || text.contains("1080") || text.contains("720") || text.contains("HD") -> SearchQuality.HD
            text.contains("480") || text.contains("360") || text.contains("240") -> SearchQuality.SD
            else -> null
        }
    }

    private fun Element.toSearchResult(): SearchResponse? {
        val linkElem = this.selectFirst("div.mbcontent a, div.mbunder p.mbtit a, a[href*='/video-']") ?: return null
        val href = fixUrlNull(linkElem.attr("href")) ?: return null
        val titleText = this.selectFirst("div.mbunder p.mbtit a")?.text()
            ?: linkElem.attr("title")
        if (titleText.isNullOrBlank()) return null
        val title = fixTitle(titleText).trim()

        val img = this.selectFirst("img")
        val rawPoster = listOf("data-src", "data-original", "src")
            .asSequence()
            .mapNotNull { attr -> img?.attr(attr)?.trim() }
            .firstOrNull { it.isNotBlank() && !it.startsWith("data:", ignoreCase = true) }
        val posterUrl = fixUrlNull(rawPoster)
        val badgeQuality = parseSearchQuality(this.selectFirst("div.mvhdico span")?.text())

        return newMovieSearchResponse(title, href, TvType.NSFW) {
            this.posterUrl = posterUrl
            this.quality = badgeQuality
        }
    }

    private data class ApiSearchPage(
        val results: List<SearchResponse>,
        val hasNext: Boolean
    )

    private suspend fun apiSearch(query: String, page: Int): ApiSearchPage {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val url = "$mainUrl/api/v2/video/search?query=$encoded&per_page=30&page=$page&thumbsize=big&gay=0&lq=1&format=json"
        val body = app.get(url, referer = "$mainUrl/").text
        val root = JSONObject(body)
        val totalPages = root.optInt("total_pages", 1)
        val videos = root.optJSONArray("videos") ?: return ApiSearchPage(emptyList(), false)

        val results = mutableListOf<SearchResponse>()
        for (i in 0 until videos.length()) {
            val video = videos.optJSONObject(i) ?: continue
            val link = video.optString("url").takeIf { it.isNotBlank() } ?: continue
            val title = video.optString("title").takeIf { it.isNotBlank() } ?: continue
            val poster = video.optJSONObject("default_thumb")?.optString("src")?.takeIf { it.isNotBlank() }
                ?: video.optJSONArray("thumbs")?.optJSONObject(0)?.optString("src")?.takeIf { it.isNotBlank() }

            results.add(
                newMovieSearchResponse(fixTitle(title), fixUrl(link), TvType.NSFW) {
                    this.posterUrl = fixUrlNull(poster)
                }
            )
        }
        return ApiSearchPage(results, page < totalPages && results.isNotEmpty())
    }

    private suspend fun htmlSearch(query: String, page: Int): List<SearchResponse> {
        val subquery = query.trim().replace(Regex("[^a-zA-Z0-9]+"), "-").trim('-')
        if (subquery.isBlank()) return emptyList()
        val document = app.get("$mainUrl/search/$subquery/$page/").document
        return document.select("div.mb").mapNotNull { it.toSearchResult() }
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val results = mutableListOf<SearchResponse>()
        for (page in 1..2) {
            val api = runCatching { apiSearch(query, page) }.getOrNull()
            val pageResults = if (api != null && api.results.isNotEmpty()) {
                api.results
            } else {
                runCatching { htmlSearch(query, page) }.getOrDefault(emptyList())
            }
            val newItems = pageResults.filterNot { item -> results.any { it.url == item.url } }
            if (newItems.isEmpty()) break
            results.addAll(newItems)
            if (api != null && !api.hasNext) break
        }
        return results.distinctBy { it.url }
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        val api = runCatching { apiSearch(query, page) }.getOrNull()
        val results: List<SearchResponse>
        val hasNext: Boolean
        if (api != null && api.results.isNotEmpty()) {
            results = api.results
            hasNext = api.hasNext
        } else {
            results = runCatching { htmlSearch(query, page) }.getOrDefault(emptyList())
            hasNext = results.isNotEmpty()
        }
        return newSearchResponseList(results.distinctBy { it.url }, hasNext)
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

    override suspend fun load(url: String): LoadResponse {
        val document = app.get(url).document

        var ldObj: JSONObject? = null
        for (script in document.select("script[type=application/ld+json]")) {
            val parsed = runCatching { JSONObject(script.data()) }.getOrNull() ?: continue
            if (parsed.optString("@type") == "VideoObject") {
                ldObj = parsed
                break
            }
        }

        val h1Clean = document.selectFirst("div.video-info h1, h1")?.clone()?.apply {
            select("span").remove()
        }?.text()?.trim()?.takeIf { it.isNotBlank() }

        val title = h1Clean
            ?: document.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
            ?: document.title().substringBefore(" - EPORNER").trim()

        val ldThumbs = ldObj?.optJSONArray("thumbnailUrl")
        val poster = fixUrlNull(
            document.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
                ?: ldThumbs?.optString(0)?.takeIf { it.isNotBlank() }
                ?: ldObj?.optString("image")?.takeIf { it.isNotBlank() }
        )

        val description = document.selectFirst("meta[property=og:description]")?.attr("content")?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: ldObj?.optString("description")?.trim()?.takeIf { it.isNotBlank() }

        // Scope tags strictly to the video's own tag box so global nav/sidebar categories aren't included
        val tags = document.select("div#video-info-tags li.vit-category a, div#video-info-tags li.vit-tag a")
            .map { it.text().trim() }
            .filter { it.isNotBlank() }
            .distinct()

        val actors = document.select("div#video-info-tags li.vit-pornstar a")
            .map { it.text().trim() }
            .filter { it.isNotBlank() }
            .ifEmpty {
                val actorArr = ldObj?.opt("actor")
                when (actorArr) {
                    is JSONArray -> (0 until actorArr.length())
                        .mapNotNull { actorArr.optJSONObject(it)?.optString("name")?.trim() }
                        .filter { it.isNotBlank() }
                    is JSONObject -> listOfNotNull(actorArr.optString("name").trim().takeIf { it.isNotBlank() })
                    else -> emptyList()
                }
            }
            .distinct()

        val durationMinutes = parseIsoDurationMinutes(ldObj?.optString("duration"))
            ?: Regex("""(\d+)\s*min""", RegexOption.IGNORE_CASE)
                .find(document.selectFirst("span.vid-length")?.text() ?: "")
                ?.groupValues?.getOrNull(1)?.toIntOrNull()

        val ratingOutOf100 = ldObj?.optJSONObject("aggregateRating")?.optString("ratingValue")?.toFloatOrNull()
        val year = ldObj?.optString("uploadDate")?.take(4)?.toIntOrNull()

        val recommendations = document.select("div#relateddiv div.mb")
            .ifEmpty { document.select("div.mb") }
            .mapNotNull { it.toSearchResult() }
            .distinctBy { it.url }
            .filter { it.url != url }

        return newMovieLoadResponse(title, url, TvType.NSFW, url) {
            this.posterUrl = poster
            this.plot = description
            this.tags = tags
            this.duration = durationMinutes
            this.year = year
            if (ratingOutOf100 != null) {
                this.score = Score.from10((ratingOutOf100 / 10f).toString())
            }
            if (actors.isNotEmpty()) {
                addActors(actors)
            }
            this.recommendations = recommendations
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        return runCatching {
            val doc = app.get(data).text
            val vid = Regex("""EP\.video\.player\.vid\s*=\s*['"]([^'"]+)['"]""").find(doc)?.groupValues?.getOrNull(1)
                ?: Regex("""/video-([a-zA-Z0-9]+)/""").find(data)?.groupValues?.getOrNull(1)
                ?: return false
            val hash = Regex("""EP\.video\.player\.hash\s*=\s*['"]([^'"]+)['"]""").find(doc)?.groupValues?.getOrNull(1)
                ?: return false

            val encodedHash = base36(hash)
            val xhrUrl = "$mainUrl/xhr/video/$vid?hash=$encodedHash"
            val json = app.get(xhrUrl, referer = "$mainUrl/").text
            val jsonObject = JSONObject(json)
            val sources = jsonObject.optJSONObject("sources") ?: return false

            var found = false

            val mp4Sources = sources.optJSONObject("mp4")
            if (mp4Sources != null) {
                val qualities = mp4Sources.keys()
                while (qualities.hasNext()) {
                    val qualityKey = qualities.next()
                    val sourceObject = mp4Sources.optJSONObject(qualityKey) ?: continue
                    val src = sourceObject.optString("src")
                    if (src.isBlank()) continue
                    val labelShort = sourceObject.optString("labelShort").trim()
                    val fpsSuffix = if (qualityKey.contains("60fps", ignoreCase = true)) " 60fps" else ""
                    val linkLabel = if (labelShort.isNotBlank()) "$name $labelShort$fpsSuffix" else "$name $qualityKey"
                    val qualityVal = getIndexQuality(labelShort.ifBlank { qualityKey })

                    callback.invoke(
                        newExtractorLink(
                            source = name,
                            name = linkLabel,
                            url = src,
                            type = ExtractorLinkType.VIDEO
                        ) {
                            this.referer = "$mainUrl/"
                            this.quality = qualityVal
                        }
                    )
                    found = true
                }
            }

            val hlsSources = sources.optJSONObject("hls")
            if (hlsSources != null) {
                val hlsKeys = hlsSources.keys()
                while (hlsKeys.hasNext()) {
                    val key = hlsKeys.next()
                    val sourceObject = hlsSources.optJSONObject(key) ?: continue
                    val src = sourceObject.optString("src")
                    if (src.isBlank()) continue
                    callback.invoke(
                        newExtractorLink(
                            source = name,
                            name = "$name HLS",
                            url = src,
                            type = ExtractorLinkType.M3U8
                        ) {
                            this.referer = "$mainUrl/"
                            this.quality = Qualities.Unknown.value
                        }
                    )
                    found = true
                }
            }

            found
        }.getOrDefault(false)
    }

    private fun base36(hash: String): String {
        return if (hash.length >= 32) {
            val part1 = BigInteger(hash.substring(0, 8), 16).toString(36)
            val part2 = BigInteger(hash.substring(8, 16), 16).toString(36)
            val part3 = BigInteger(hash.substring(16, 24), 16).toString(36)
            val part4 = BigInteger(hash.substring(24, 32), 16).toString(36)
            part1 + part2 + part3 + part4
        } else {
            hash
        }
    }

    private fun getIndexQuality(str: String?): Int {
        return Regex("""(\d{3,4})[pP]""").find(str ?: "")?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: Qualities.Unknown.value
    }
}
