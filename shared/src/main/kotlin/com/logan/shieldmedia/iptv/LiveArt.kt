package com.logan.shieldmedia.iptv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.Reader
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

private const val ART_URL = "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz"
private const val FRESH_MS = 24 * 60 * 60_000L
private const val RETRY_MS = 60 * 60_000L
private const val KEEP = 40_000

/**
 * Pictures for what's on live TV. IPTV guides have none, so they come from a free public guide,
 * fetched once a day and matched by title; the channel's own guide still says what's on and when.
 * 24/7 channels are matched by the show in their name, then looked up on TMDB ([lookup]) if
 * there's a key in Settings.
 */
class LiveArt internal constructor(
    private val http: IptvHttp,
    /** Where the pictures are remembered: "key TAB kinds TAB address" lines. */
    private val file: File?,
) {
    /** [kind]: letters for what the guide calls it: s(port), m(ovie), n(ews). */
    private class Entry(val url: String, val kind: String)

    @Volatile private var map: Map<String, Entry> = emptyMap()
    private var loaded = false
    private var triedAt = 0L
    private val lock = Mutex()
    private val lookedUp = ConcurrentHashMap<String, String>()

    /** Finds a wide picture for a show's name; each app gives it TMDB. Null when there's no key or match. */
    var lookup: (suspend (String) -> String?)? = null

    private val _version = MutableStateFlow(0)
    /** Bumped when there are more pictures. */
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Reads the saved pictures, then fetches today's if they're old. Cheap to call again. */
    suspend fun load() = lock.withLock {
        withContext(Dispatchers.IO) {
            if (!loaded) {
                loaded = true
                runCatching { if (file?.exists() == true) map = file.useLines { read(it) } }
                if (map.isNotEmpty()) _version.value++
            }
            val now = System.currentTimeMillis()
            // Pictures saved before movies and news were marked are fetched again.
            val marked = map.values.any { 'm' in it.kind }
            if (marked && now - (file?.lastModified() ?: 0) < FRESH_MS || now - triedAt < RETRY_MS) return@withContext
            triedAt = now
            runCatching {
                val fresh = http.open(ART_URL, null).use { parse(GZIPInputStream(it, 1 shl 16).reader()) }
                if (fresh.isEmpty()) return@runCatching
                // Today's go last, so the oldest are the ones dropped.
                val all = LinkedHashMap(map)
                fresh.forEach { (k, v) -> all.remove(k); all[k] = v }
                map = if (all.size > KEEP) all.entries.drop(all.size - KEEP).associate { it.key to it.value } else all
                file?.let { f ->
                    val part = File(f.path + ".part")
                    part.bufferedWriter().use { w -> map.forEach { (k, e) -> w.write("$k\t${e.kind}\t${e.url}\n") } }
                    f.delete()
                    part.renameTo(f)
                }
                _version.value++
            }.onFailure { http.logWarning("LiveArt", "No pictures for live TV today", it) }
        }
    }

    private fun read(lines: Sequence<String>): Map<String, Entry> = lines.map { it.split('\t') }.filter { it.size == 3 }
        .associateTo(LinkedHashMap()) { (key, kind, url) -> key to Entry(url, kind) }

    /** Reads the guide a programme at a time: it's far too big to hold. One cut off early keeps what came. */
    private fun parse(reader: Reader): Map<String, Entry> {
        val found = LinkedHashMap<String, Entry>()
        val buffer = StringBuilder()
        val chunk = CharArray(1 shl 16)
        runCatching {
            while (true) {
                val n = reader.read(chunk)
                if (n < 0) break
                buffer.append(chunk, 0, n)
                var pos = 0
                while (true) {
                    val end = buffer.indexOf("</programme>", pos)
                    if (end < 0) break
                    val xml = buffer.substring(pos, end)
                    pos = end + 12
                    val url = ICON.find(xml)?.groupValues?.get(1) ?: continue
                    val key = titleKey(unescape(TITLE.find(xml)?.groupValues?.get(1) ?: continue))
                    if (key in GENERIC) continue
                    // Different shows share names ("Jack Frost"), so one with another picture is
                    // also kept under its network's name.
                    val first = found[key]
                    val network = if (first == null || first.url != unescape(url)) CHANNEL.find(xml)?.let { network(it.groupValues[1].substringBeforeLast('.').replace('.', ' ').replace(BRACKETS, " ")) } else null
                    val own = "$key@$network"
                    if (first != null && (network.isNullOrEmpty() || own in found)) continue
                    val entry = Entry(unescape(url), kinds(CATEGORY.findAll(xml).map { it.value.substringAfter('>').lowercase() }.toList()))
                    if (first == null) found[key] = entry
                    if (!network.isNullOrEmpty()) found[own] = entry
                }
                buffer.delete(0, pos)
            }
        }
        return found
    }

    /** A picture for a programme's title, or null; the one shown on [channel]'s network if several shows have that title. */
    fun of(title: String?, channel: Channel? = null): String? = entry(title, channel)?.url

    private fun entry(title: String?, channel: Channel?): Entry? {
        val key = titleKey(title ?: return null)
        return channel?.let { map["$key@${network(it.name)}"] } ?: map[key]
    }

    fun isSport(title: String, channel: Channel? = null): Boolean = entry(title, channel)?.let { 's' in it.kind } == true
    fun isMovie(title: String, channel: Channel? = null): Boolean = entry(title, channel)?.let { 'm' in it.kind } == true
    fun isNews(title: String, channel: Channel? = null): Boolean = entry(title, channel)?.let { 'n' in it.kind } == true

    /** A picture for a 24/7 channel's show, without looking anything up. */
    fun ofShow(channel: Channel): String? {
        val name = showName(channel.name)
        return of(name) ?: of(seriesName(name)) ?: lookedUp[name]?.takeIf { it.isNotEmpty() }
    }

    /** Looks up the shows that have no picture yet; [version] changes if any turn up. */
    suspend fun find(channels: List<Channel>) {
        val ask = lookup ?: return
        var any = false
        channels.filter { ofShow(it) == null }.map { showName(it.name) }.distinct().forEach { name ->
            if (lookedUp.containsKey(name)) return@forEach
            val url = runCatching { ask(seriesName(name)) }.getOrNull()
            lookedUp[name] = url.orEmpty()
            if (url != null) any = true
        }
        if (any) _version.value++
    }

    companion object {
        private val ICON = Regex("""<icon\b[^>]*\bsrc="(http[^"]+)"""")
        private val CHANNEL = Regex("""<programme\b[^>]*\bchannel="([^"]+)"""")
        private val TITLE = Regex("""<title\b[^>]*>([^<]*)<""")
        private val CATEGORY = Regex("""<category\b[^>]*>[^<]*""")
        private val ADULT = setOf("adults only", "erotic")
        private fun kinds(categories: List<String>) = buildString {
            if (categories.any { "sport" in it }) append('s')
            if ("movie" in categories && categories.none { it in ADULT }) append('m')
            if ("news" in categories) append('n')
        }
        private val NUMERIC = Regex("&#(\\d+);")
        private fun unescape(s: String) = if ('&' !in s) s else s.replace(NUMERIC) { String(Character.toChars(it.groupValues[1].toInt())) }
            .replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

        /** Titles that say nothing about the show. */
        private val GENERIC = setOf("", "news", "movie", "movies", "show", "sports", "tba", "tobeannounced", "paidprogramming", "paidprogram", "infomercial", "signoff", "offair",
            "localprogramming", "localprograms", "programming", "regularprogramming", "noinformation", "noinformationavailable", "noprogram", "specialprogramming", "music",
            "variousprograms", "shopping", "teleshopping")

        private val SMALL_LETTERS = Regex("[\u1D2C-\u1D7F\u02B0-\u02FF\u2071\u207F]+")
        private val ACCENTS = Regex("\\p{Mn}+")
        private val LEAD = Regex("""^\s*(live|new|premiere)\s*[:!-]\s*""")
        private val TAIL = Regex("""\s*[(\[](live|new|repeat|r|hd|\d{4})[)\]]\s*$""")
        private val THE = Regex("""^\s*the\s+""")
        private val PLAIN = Regex("[^\\p{L}\\p{N}]")

        /** Two guides rarely write a title the same way: "Live: The Herd" and "The Herd ᴺᵉʷ". */
        fun titleKey(title: String): String = Normalizer.normalize(title.replace(SMALL_LETTERS, " "), Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()
            .replace(LEAD, "").replace(TAIL, "").replace("&", "and").replace(THE, "").replace(PLAIN, "")

        private val COUNTRY = Regex("""^\s*(usa|us)\b\s*[:|\-–]*\s*""", RegexOption.IGNORE_CASE)
        private val QUALITY = Regex("""\b(u?hd|fhd|lhd|sd|4k|hevc|h265|raw|1080p|720p)\b""", RegexOption.IGNORE_CASE)
        private val EDGES = Regex("""^[\s:|*\-–]+|[\s:|*\-–]+$""")
        private val SPACES = Regex("""\s+""")

        /** "USA: ESPN FHD" -> "ESPN". */
        fun niceName(name: String): String =
            name.replace(COUNTRY, "").replace(QUALITY, " ").replace(EDGES, "").replace(SPACES, " ").trim().ifEmpty { name }

        private val FILLER = Regex("""\b(east|west|channel|network|tv|the)\b(?!$)|\b(east|west|channel|network|tv)$""")
        private val LETTERS = Regex("[^a-z0-9]")

        /** A channel's network, for matching: "USA: TNT East HD" and "TNT HD (Pacific)" are both "tnt". */
        fun network(name: String): String = niceName(name).lowercase().replace("&", "").replace(FILLER, "").replace(LETTERS, "")

        private val ALL_DAY = Regex("""\b24\s*[/x-]?\s*7\b""", RegexOption.IGNORE_CASE)
        private val BRACKETS = Regex("""[(\[][^)\]]*[)\]]""")
        private val SEASON = Regex("""\b(s\d+|season \d+|channel \d+)\b.*$""", RegexOption.IGNORE_CASE)

        /** The show a 24/7 channel plays, from its name: "USA 24/7: Harbor Street HD" -> "Harbor Street". */
        fun showName(name: String): String = niceName(name.replace(ALL_DAY, " ").replace(BRACKETS, " ").replace(SEASON, " "))

        /** "Harbor Street 4" is the fourth channel of Harbor Street. */
        fun seriesName(show: String): String = show.replace(Regex("""\s+\d{1,2}$"""), "")
    }
}
