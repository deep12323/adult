package com.CXXX

import android.content.Context
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.fixUrl
import com.lagradost.cloudstream3.fixUrlNull
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

data class CatalogueItem(
    val name: String,
    val path: String,
    val category: String
)

class Perverzija : MainAPI() {
    override var name = "Perverzija"
    override var mainUrl = "https://tube.perverzija.com"
    override val supportedTypes = setOf(TvType.NSFW)

    override val hasDownloadSupport = true
    override val hasMainPage = true

    private val cfInterceptor = CloudflareKiller()

    private data class CachedPage(
        val document: Document,
        val finalUrl: String,
        val timestamp: Long
    )

    private val pageCache = ConcurrentHashMap<String, CachedPage>()

    companion object {
        var pluginContext: Context? = null
        const val PREFS_NAME = "perverzija_settings"
        const val KEY_SELECTED_CATALOGUES = "selected_catalogues"

        // Short-lived cache so returning to the home screen, opening a video and
        // then resolving its links never re-downloads the same page.
        private const val PAGE_CACHE_TTL_MS = 5 * 60 * 1000L

        val defaultSelectedCatalogues = setOf(
            "Home",
            "Featured",
            "Most Popular",
            "4K Quality",
            "Subtitled"
        )

        val allCatalogues = listOf(
            // Essential (7)
            CatalogueItem("Home", "/page/%d/", "Essential"),
            // Default date ordering; avoids the Cloudflare-challenged
            // "/page/N/?orderby=date" URL while returning the same items.
            CatalogueItem("Featured", "/featured-scenes/page/%d/", "Essential"),
            CatalogueItem("Most Popular", "/studio/page/%d/?orderby=view", "Essential"),
            CatalogueItem("Top Rated", "/featured-scenes/page/%d/?orderby=rating", "Essential"),
            CatalogueItem("Most Liked", "/featured-scenes/page/%d/?orderby=likes", "Essential"),
            CatalogueItem("4K Quality", "/tag/4k-quality/page/%d/", "Essential"),
            CatalogueItem("Subtitled", "/tag/subtitles/page/%d/", "Essential"),

            // Studios (75)
            CatalogueItem("3D G-Spot", "/studio/adulttime/3dgspot/page/%d/", "Studios"),
            CatalogueItem("AdultTime", "/studio/adulttime/page/%d/", "Studios"),
            CatalogueItem("Alex Adams Media", "/studio/alexadamsmedia/page/%d/", "Studios"),
            CatalogueItem("All Her Luv", "/studio/missax/allherluv/page/%d/", "Studios"),
            CatalogueItem("Animated / 3D Hentai", "/studio/animated/page/%d/", "Studios"),
            CatalogueItem("Bang Bus", "/studio/bangbros/bangbus/page/%d/", "Studios"),
            CatalogueItem("Bangbros", "/studio/bangbros/page/%d/", "Studios"),
            CatalogueItem("Bangbros 18", "/studio/bangbros/bangbros18/page/%d/", "Studios"),
            CatalogueItem("Blacked", "/studio/vxn/blacked/page/%d/", "Studios"),
            CatalogueItem("Blacked Raw", "/studio/vxn/blacked/blackedraw/page/%d/", "Studios"),
            CatalogueItem("Brazzers", "/studio/brazzers/page/%d/", "Studios"),
            CatalogueItem("Brazzers Exxtra", "/studio/brazzers/brazzersexxtra/page/%d/", "Studios"),
            CatalogueItem("Brazzers VIP", "/studio/brazzers/brazzersvip/page/%d/", "Studios"),
            CatalogueItem("Breed Me", "/studio/tugpass/breedme/page/%d/", "Studios"),
            CatalogueItem("Brown Bunnies", "/studio/bangbros/brownbunnies/page/%d/", "Studios"),
            CatalogueItem("Caught Fapping", "/studio/adulttime/caughtfapping/page/%d/", "Studios"),
            CatalogueItem("Dad Crush", "/studio/teamskeet/dadcrush/page/%d/", "Studios"),
            CatalogueItem("DDF Busty", "/studio/pornworld/ddfnetwork/ddfbusty/page/%d/", "Studios"),
            CatalogueItem("DDF Network", "/studio/pornworld/ddfnetwork/page/%d/", "Studios"),
            CatalogueItem("Deeper", "/studio/vxn/deeper/page/%d/", "Studios"),
            CatalogueItem("Digital Playground", "/studio/digitalplayground/page/%d/", "Studios"),
            CatalogueItem("Dogfart", "/studio/dogfart/page/%d/", "Studios"),
            CatalogueItem("Don't Break Me", "/studio/mofos/dontbreakme/page/%d/", "Studios"),
            CatalogueItem("Dorcel Club", "/studio/dorcelclub/page/%d/", "Studios"),
            CatalogueItem("Fake Taxi", "/studio/fakehub/faketaxi/page/%d/", "Studios"),
            CatalogueItem("FakeHub", "/studio/fakehub/page/%d/", "Studios"),
            CatalogueItem("Faphouse", "/studio/faphouse/page/%d/", "Studios"),
            CatalogueItem("FrolicMe", "/studio/frolicme/page/%d/", "Studios"),
            CatalogueItem("Gender X", "/studio/adulttime/genderx/page/%d/", "Studios"),
            CatalogueItem("Gender X Films", "/studio/adulttime/genderx/genderxfilms/page/%d/", "Studios"),
            CatalogueItem("Girls Gone Pink", "/studio/mofos/girlsgonepink/page/%d/", "Studios"),
            CatalogueItem("Glowing Desire", "/studio/nubiles/glowingdesire/page/%d/", "Studios"),
            CatalogueItem("Hunt 4K", "/studio/vip4k/hunt4k/page/%d/", "Studios"),
            CatalogueItem("I Know That Girl", "/studio/mofos/iknowthatgirl/page/%d/", "Studios"),
            CatalogueItem("Kink", "/studio/kink/page/%d/", "Studios"),
            CatalogueItem("LegalPorno", "/studio/legalporno/page/%d/", "Studios"),
            CatalogueItem("Let's Post It", "/studio/mofos/letspostit/page/%d/", "Studios"),
            CatalogueItem("Love Her Films", "/studio/loveherfilms/page/%d/", "Studios"),
            CatalogueItem("ManyVids", "/studio/manyvids/page/%d/", "Studios"),
            CatalogueItem("Men In Pain", "/studio/kink/meninpain/page/%d/", "Studios"),
            CatalogueItem("MetArt Network", "/studio/metartnetwork/page/%d/", "Studios"),
            CatalogueItem("Missax", "/studio/missax/page/%d/", "Studios"),
            CatalogueItem("Mofos", "/studio/mofos/page/%d/", "Studios"),
            CatalogueItem("Mom Comes First", "/studio/alexadamsmedia/momcomesfirst/page/%d/", "Studios"),
            CatalogueItem("Mylf", "/studio/mylf/page/%d/", "Studios"),
            CatalogueItem("Naughty America", "/studio/naughtyamerica/page/%d/", "Studios"),
            CatalogueItem("Nubiles", "/studio/nubiles/page/%d/", "Studios"),
            CatalogueItem("Nuru Massage", "/studio/adulttime/nurumassage/page/%d/", "Studios"),
            CatalogueItem("Onlyfans", "/studio/onlyfans/page/%d/", "Studios"),
            CatalogueItem("Perfect Girlfriend", "/studio/alexadamsmedia/perfectgirlfriend/page/%d/", "Studios"),
            CatalogueItem("Porn World", "/studio/pornworld/page/%d/", "Studios"),
            CatalogueItem("Pornbox", "/studio/legalporno/pornbox/page/%d/", "Studios"),
            CatalogueItem("PornPros", "/studio/pornpros/page/%d/", "Studios"),
            CatalogueItem("Pornstar Wife", "/studio/naughtyamerica/pornstar-wife/page/%d/", "Studios"),
            CatalogueItem("Private", "/studio/private/page/%d/", "Studios"),
            CatalogueItem("Public Agent", "/studio/fakehub/publicagent/page/%d/", "Studios"),
            CatalogueItem("Public Pickups", "/studio/mofos/publicpickups/page/%d/", "Studios"),
            CatalogueItem("Reality Kings", "/studio/realitykings/page/%d/", "Studios"),
            CatalogueItem("Rim 4K", "/studio/vip4k/rim4k/page/%d/", "Studios"),
            CatalogueItem("SexArt", "/studio/metartnetwork/sexart/page/%d/", "Studios"),
            CatalogueItem("SexMex", "/studio/sexmex/page/%d/", "Studios"),
            CatalogueItem("She's In My Bed", "/studio/nubiles/shesinmybed/page/%d/", "Studios"),
            CatalogueItem("Sinful XXX", "/studio/adulttime/sinfulxxx/page/%d/", "Studios"),
            CatalogueItem("Spizoo", "/studio/spizoo/page/%d/", "Studios"),
            CatalogueItem("Sweet Femdom", "/studio/kink/sweetfemdom/page/%d/", "Studios"),
            CatalogueItem("Taboo Heat", "/studio/tabooheat/page/%d/", "Studios"),
            CatalogueItem("TeamSkeet", "/studio/teamskeet/page/%d/", "Studios"),
            CatalogueItem("Tomboyz", "/studio/teamskeet/tomboyz/page/%d/", "Studios"),
            CatalogueItem("Tugpass", "/studio/tugpass/page/%d/", "Studios"),
            CatalogueItem("Tushy", "/studio/vxn/tushy/page/%d/", "Studios"),
            CatalogueItem("VIP4K", "/studio/vip4k/page/%d/", "Studios"),
            CatalogueItem("Vixen", "/studio/vxn/vixen/page/%d/", "Studios"),
            CatalogueItem("Vxn", "/studio/vxn/page/%d/", "Studios"),
            CatalogueItem("Wicked Pictures", "/studio/wicked/page/%d/", "Studios"),
            CatalogueItem("ZZ Series", "/studio/brazzers/zzseries/page/%d/", "Studios"),

            // Tags & Categories (52)
            CatalogueItem("Anal", "/tag/anal/page/%d/", "Tags"),
            CatalogueItem("Babe", "/tag/babe/page/%d/", "Tags"),
            CatalogueItem("Big Ass", "/tag/big-ass/page/%d/", "Tags"),
            CatalogueItem("Big Cock", "/tag/big-cock/page/%d/", "Tags"),
            CatalogueItem("Big Dick", "/tag/big-dick/page/%d/", "Tags"),
            CatalogueItem("Big Tits", "/tag/big-tits/page/%d/", "Tags"),
            CatalogueItem("Black Hair", "/tag/black-hair/page/%d/", "Tags"),
            CatalogueItem("Blonde", "/tag/blonde/page/%d/", "Tags"),
            CatalogueItem("Blowjob", "/tag/blowjob/page/%d/", "Tags"),
            CatalogueItem("Brunette", "/tag/brunette/page/%d/", "Tags"),
            CatalogueItem("Bubble Butt", "/tag/bubble-butt/page/%d/", "Tags"),
            CatalogueItem("Cheating", "/tag/cheating/page/%d/", "Tags"),
            CatalogueItem("Cowgirl", "/tag/cowgirl/page/%d/", "Tags"),
            CatalogueItem("Creampie", "/tag/creampie/page/%d/", "Tags"),
            CatalogueItem("Cuckold", "/tag/cuckold/page/%d/", "Tags"),
            CatalogueItem("Cumshot", "/tag/cumshot/page/%d/", "Tags"),
            CatalogueItem("Deep Throat", "/tag/deep-throat/page/%d/", "Tags"),
            CatalogueItem("Doggystyle", "/tag/doggystyle/page/%d/", "Tags"),
            CatalogueItem("European", "/tag/european/page/%d/", "Tags"),
            CatalogueItem("Face Fuck", "/tag/face-fuck/page/%d/", "Tags"),
            CatalogueItem("Facial", "/tag/facial/page/%d/", "Tags"),
            CatalogueItem("Fake Tits", "/tag/fake-tits/page/%d/", "Tags"),
            CatalogueItem("Family Taboo", "/tag/family-taboo/page/%d/", "Tags"),
            CatalogueItem("Fingering", "/tag/fingering/page/%d/", "Tags"),
            CatalogueItem("Freeuse", "/tag/freeuse/page/%d/", "Tags"),
            CatalogueItem("Handjob", "/tag/handjob/page/%d/", "Tags"),
            CatalogueItem("Hardcore", "/tag/hardcore/page/%d/", "Tags"),
            CatalogueItem("High Heels", "/tag/high-heels/page/%d/", "Tags"),
            CatalogueItem("Indoors", "/tag/indoors/page/%d/", "Tags"),
            CatalogueItem("Interracial", "/tag/interracial/page/%d/", "Tags"),
            CatalogueItem("Kissing", "/tag/kissing/page/%d/", "Tags"),
            CatalogueItem("Latina", "/tag/latina/page/%d/", "Tags"),
            CatalogueItem("Lesbian", "/tag/lesbian/page/%d/", "Tags"),
            CatalogueItem("Lingerie", "/tag/lingerie/page/%d/", "Tags"),
            CatalogueItem("Masturbating", "/tag/masturbating/page/%d/", "Tags"),
            CatalogueItem("MILF", "/tag/milf/page/%d/", "Tags"),
            CatalogueItem("Missionary", "/tag/missionary/page/%d/", "Tags"),
            CatalogueItem("Natural Tits", "/tag/natural-tits/page/%d/", "Tags"),
            CatalogueItem("Orgasm", "/tag/orgasm/page/%d/", "Tags"),
            CatalogueItem("Piercing", "/tag/piercing/page/%d/", "Tags"),
            CatalogueItem("POV", "/tag/pov/page/%d/", "Tags"),
            CatalogueItem("Pussy Licking", "/tag/pussy-licking/page/%d/", "Tags"),
            CatalogueItem("Reverse Cowgirl", "/tag/reverse-cowgirl/page/%d/", "Tags"),
            CatalogueItem("Shaved", "/tag/shaved/page/%d/", "Tags"),
            CatalogueItem("Small Tits", "/tag/small-tits/page/%d/", "Tags"),
            CatalogueItem("Tattoo", "/tag/tattoo/page/%d/", "Tags"),
            CatalogueItem("Teen", "/tag/teen/page/%d/", "Tags"),
            CatalogueItem("Threesome", "/tag/threesome/page/%d/", "Tags"),
            CatalogueItem("Tits", "/tag/tits/page/%d/", "Tags"),
            CatalogueItem("Transsexual", "/tag/transsexual/page/%d/", "Tags"),
            CatalogueItem("Trimmed", "/tag/trimmed/page/%d/", "Tags"),
            CatalogueItem("Wife", "/tag/wife/page/%d/", "Tags"),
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

    private fun getCachedPage(key: String): CachedPage? {
        val cached = pageCache[key] ?: return null
        if (System.currentTimeMillis() - cached.timestamp > PAGE_CACHE_TTL_MS) {
            pageCache.remove(key)
            return null
        }
        return cached
    }

    private fun cachePage(key: String, page: CachedPage) {
        if (pageCache.size >= 32) pageCache.clear()
        pageCache[key] = page
    }

    /**
     * WordPress answers "/path/page/1/" (and "/page/1/" for the home listing)
     * with a 301 to the base path, so every first page used to cost two round
     * trips. The same "/page/1/" prefix combined with a query string is also
     * what trips Cloudflare's challenge on the ordered catalogues, e.g.
     * "/studio/page/1/?orderby=view" is a 403 while "/studio/?orderby=view"
     * is a plain 200.
     */
    private fun normalizePageUrl(url: String): String = url.replace("/page/1/", "/")

    private suspend fun fetchPage(url: String, timeout: Long = 30L): CachedPage {
        getCachedPage(url)?.let { return it }
        val response = app.get(url, interceptor = cfInterceptor, timeout = timeout)
        return CachedPage(response.document, response.url, System.currentTimeMillis())
            .also { cachePage(url, it) }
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

    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest
    ): HomePageResponse {
        val url = normalizePageUrl(request.data.format(page))
        val document = fetchPage(url).document
        val home = document.select("div.row div div.post").mapNotNull {
            it.toSearchResult()
        }

        return newHomePageResponse(
            list = HomePageList(
                name = request.name, list = home, isHorizontalImages = true
            ), hasNext = home.isNotEmpty()
        )
    }

    private fun Element.toRecommendationResult(): SearchResponse? {
        val posterUrl = fixUrlNull(this.select("dt a img").attr("src"))
        val title = this.select("dd a").text().takeIf { it.isNotBlank() } ?: return null
        val href = fixUrlNull(this.select("dt a").attr("href")) ?: return null

        return newMovieSearchResponse(title, href, TvType.NSFW) {
            this.posterUrl = posterUrl
        }

    }

    private fun Element.toSearchResult(): SearchResponse? {
        val posterUrl = fixUrlNull(this.select("div.item-thumbnail img").attr("src"))
        val title = this.select("div.item-head a").text().takeIf { it.isNotBlank() } ?: return null
        val href = fixUrlNull(this.select("div.item-head a").attr("href")) ?: return null

        return newMovieSearchResponse(title, href, TvType.NSFW) {
            this.posterUrl = posterUrl
        }

    }

    override suspend fun search(query: String, page: Int): SearchResponseList? {
        // Page 1 lives at the base path, and "/page/1/?s=...&orderby=date" is a
        // Cloudflare challenge, so it is built without either.
        val url = if (query.contains(" ")) {
            val terms = query.replace(" ", "+")
            if (page <= 1) "$mainUrl/?s=$terms" else "$mainUrl/page/$page/?s=$terms"
        } else {
            if (page <= 1) "$mainUrl/tag/$query/" else "$mainUrl/tag/$query/page/$page/"
        }

        val results = fetchPage(url).document
            .select("div.row div div.post").mapNotNull {
                it.toSearchResult()
        }.distinctBy { it.url }

        val hasNext = results.isNotEmpty()
        return newSearchResponseList(results, hasNext)
    }

    override suspend fun load(url: String): LoadResponse {
        val document = fetchPage(url).document

        val poster = document.select("div#featured-img-id img").attr("src")
        val title = document.select("div.title-info h1.light-title.entry-title").text()
        val pTags = document.select("div.item-content p")
        val description = StringBuilder().apply {
            pTags.forEach {
                append(it.text())
            }
        }.toString()

        val tags = document.select("div.item-tax-list div a").map { it.text() }

        val recommendations =
            document.select("div.related-gallery dl.gallery-item").mapNotNull {
                it.toRecommendationResult()
            }

        return newMovieLoadResponse(title, url, TvType.NSFW, url) {
            this.posterUrl = poster
            this.plot = description
            this.tags = tags
            this.recommendations = recommendations
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        // Reuses the document already downloaded by load(), so opening a video
        // and resolving its links no longer downloads the post page twice.
        val page = fetchPage(data)
        val pageUrl = page.finalUrl
        val document = page.document

        val iframes = document.select("div#player-embed iframe, iframe")
            .mapNotNull { el ->
                val rawSrc = el.attr("src")
                    .ifBlank { el.attr("data-src") }
                    .ifBlank { el.attr("data-lazy-src") }
                    .trim()
                rawSrc.takeIf {
                    it.isNotEmpty() &&
                        !it.startsWith("about:", ignoreCase = true) &&
                        !it.contains("discord.com/widget", ignoreCase = true)
                }
            }
            .distinct()

        // Callbacks are invoked from parallel coroutines, so links are collected
        // first and delivered once the player iframes have all been resolved.
        val foundLinks = Collections.synchronizedList(mutableListOf<ExtractorLink>())
        val foundSubtitles = Collections.synchronizedList(mutableListOf<SubtitleFile>())
        val linkCallback: (ExtractorLink) -> Unit = { foundLinks.add(it) }
        val subtitle: (SubtitleFile) -> Unit = { foundSubtitles.add(it) }

        coroutineScope {
            iframes.map { iframeUrl ->
                async {
                    // One broken embed must not discard links found by the others.
                    runCatching {
                        val cleanUrl = fixUrl(iframeUrl)
                        if (cleanUrl.contains("xtremestream") || cleanUrl.contains("player/index.php")) {
                            Xtremestream().getUrl(cleanUrl, pageUrl, subtitle, linkCallback)
                        } else {
                            loadExtractor(cleanUrl, pageUrl, subtitle, linkCallback)
                        }
                    }
                }
            }.awaitAll()
        }

        foundSubtitles.forEach(subtitleCallback)
        foundLinks.sortedByDescending { it.quality }.forEach(callback)
        return foundLinks.isNotEmpty()
    }
}
