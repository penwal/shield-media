package com.logan.shieldmedia.iptv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One card on Live TV's front page: a channel, and what's on it ([program] is null without a guide). */
data class LiveCard(val channel: Channel, val program: Program?, val picture: String?, /** A 24/7 channel. */ val loops: Boolean) {
    val key: String get() = "${channel.id}/${program?.start ?: 0}"
    /** The channel as people say it, or the show a 24/7 channel plays. */
    val channelName: String get() = if (loops) LiveArt.showName(channel.name) else LiveArt.niceName(channel.name)
    val title: String get() = program?.title ?: channelName
    fun isLive(now: Long): Boolean = program == null || program.isAiring(now)
}

/** The rows of Live TV's front page, each show once per row. */
data class LiveRows(
    val now: List<LiveCard>,
    val soon: List<LiveCard>,
    val favorites: List<LiveCard>,
    val sports: List<LiveCard>,
    val movies: List<LiveCard>,
    val news: List<LiveCard>,
    /** Watched lately, latest first: not a row, but the page opens on the first. */
    val recent: List<LiveCard>,
    val loops: List<LiveCard>,
    val channelCount: Int,
) {
    val all: List<LiveCard> get() = now + recent + favorites + sports + movies + news + loops + soon
    val first: LiveCard? get() = recent.firstOrNull() ?: now.firstOrNull() ?: favorites.firstOrNull() ?: loops.firstOrNull()
}

private const val POOL = 600
/** Shorter than this isn't a film, whatever shares its name. */
private const val FILM_MS = 65 * 60_000L
private const val SOON_MS = 3 * 60 * 60_000L
private val SPORTS = Regex("""\b(sports?|nfl|nba|mlb|nhl|wnba|mls|ncaa\w*|ufc|soccer|football|boxing|ppv)\b""", RegexOption.IGNORE_CASE)

/** News channels, which lead the News row. */
private val NEWS_NETWORKS = setOf("foxnews", "cnn", "msnbc", "msnow", "cnbc", "foxbusiness", "newsmax", "newsnation", "bloomberg", "bbcnews", "bbcworldnews", "abcnewslive", "nbcnewsnow", "cbsnews", "weather")

/** Networks that lead the rows, whatever order the provider lists its thousands of channels in. */
private val NETWORKS = listOf("espn", "espn2", "tnt", "tbs", "usa", "fx", "amc", "foxnews", "cnn", "msnbc", "hgtv", "food", "discovery", "history", "bravo", "comedycentral", "paramount", "syfy", "ae",
    "tlc", "freeform", "fxx", "fxm", "tcm", "hbo", "hbo2", "showtime", "starz", "cinemax", "mgm", "foxsports1", "fs1", "foxsports2", "fs2", "nfl", "nba", "mlb", "nhl", "golf", "tennis", "cbssports",
    "espnu", "espnews", "sec", "acc", "bigten", "abc", "cbs", "nbc", "fox", "cw", "pbs", "disney", "nickelodeon", "nick", "cartoon", "disneyjr", "disneyxd", "nickjr", "nationalgeographic", "natgeo",
    "natgeowild", "animalplanet", "travel", "science", "investigationdiscovery", "id", "oxygen", "lifetime", "hallmark", "hallmarkmovies", "own", "bet", "mtv", "vh1", "cmt", "tvland", "trutv", "we",
    "e", "ifc", "sundance", "gsn", "cnbc", "foxbusiness", "hln", "weather", "motortrend", "vice", "reelz", "fyi", "ion", "metv").withIndex().associate { it.value to it.index }

/** What Live TV's front page shows right now. */
suspend fun IptvRepository.liveRows(playlistId: Long, now: Long = System.currentTimeMillis()): LiveRows {
    val all = channels(playlistId, ChannelFilter.All)
    return withContext(Dispatchers.Default) {
        val byKey = all.associateBy { it.key }
        val recent = recentChannels(playlistId).mapNotNull(byKey::get)
        val liked = all.filter { it.favorite }
        val (loops, regular) = all.partition { is247(it.group) }
        val guided = regular.filter { it.epgId != null }
        // Watched and liked channels first, then the big networks, sports, and everything else.
        val networks = guided.mapNotNull { c -> NETWORKS[LiveArt.network(c.name)]?.let { it to c } }.sortedBy { it.first }.map { it.second }.distinctBy { LiveArt.network(it.name) }
        val pool = (recent.take(10) + liked + networks + guided.filter { SPORTS.containsMatchIn(it.group) } + guided)
            .filter { it.epgId != null }.distinctBy { it.epgId }.take(POOL)
        val wanted = (pool + liked + recent).mapNotNull { it.epgId }.distinct()
        val guide = programs(playlistId, wanted, now, now + SOON_MS)

        fun card(c: Channel, p: Program?): LiveCard {
            val loop = is247(c.group)
            return LiveCard(c, p?.takeIf { it.title.isNotEmpty() }, art.of(p?.title, c) ?: if (loop) art.ofShow(c) else null, loop)
        }
        fun onNow(c: Channel) = guide[c.epgId]?.firstOrNull { it.isAiring(now) }
        fun List<LiveCard>.once() = distinctBy { LiveArt.titleKey(it.title) }

        val airing = pool.mapNotNull { c -> onNow(c)?.takeIf { it.title.isNotEmpty() }?.let { card(c, it) } }
        val next = pool.mapNotNull { c ->
            guide[c.epgId]?.firstOrNull { it.start > now }?.takeIf { it.title.isNotEmpty() && it.title != onNow(c)?.title }?.let { card(c, it) }
        }
        // A different handful of 24/7 shows every day, the ones with a picture first.
        val day = (now / 86_400_000L).toInt()
        val shows = loops.distinctBy { LiveArt.titleKey(LiveArt.seriesName(LiveArt.showName(it.name))) }.shuffled(kotlin.random.Random(day)).map { card(it, null) }
        LiveRows(
            now = airing.sortedBy { it.picture == null }.once().take(30),
            soon = next.filter { it.picture != null }.once().take(18).sortedBy { it.program!!.start },
            favorites = liked.take(40).map { card(it, onNow(it)) },
            sports = airing.filter { art.isSport(it.title, it.channel) || SPORTS.containsMatchIn(it.channel.group) }.sortedBy { it.picture == null }.once().take(24),
            movies = airing.filter { art.isMovie(it.title, it.channel) && it.program!!.stop - it.program.start >= FILM_MS }.once().take(24),
            news = airing.filter { LiveArt.network(it.channel.name) in NEWS_NETWORKS || art.isNews(it.title, it.channel) && !art.isSport(it.title, it.channel) }
                .sortedWith(compareBy({ LiveArt.network(it.channel.name) !in NEWS_NETWORKS }, { it.picture == null })).once().take(24),
            recent = recent.take(15).map { card(it, onNow(it)) },
            loops = shows.sortedBy { it.picture == null }.take(30),
            channelCount = all.size,
        )
    }
}
