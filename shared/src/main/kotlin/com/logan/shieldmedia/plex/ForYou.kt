package com.logan.shieldmedia.plex

import kotlin.math.pow
import kotlin.random.Random

/**
 * One row of the For You page. [reason] says why the row is there; [itemReasons] can say it
 * per title instead ("From the director of Dune: Part Two"), by ratingKey.
 */
data class ForYouRow(
    val id: String,
    val title: String,
    val items: List<PlexItem>,
    val reason: String,
    val itemReasons: Map<String, String> = emptyMap(),
) {
    fun reasonFor(item: PlexItem): String = itemReasons[item.ratingKey] ?: reason
}

/**
 * What one profile watches, worked out once (see [PlexLibrary.forYou]) and shared by every row.
 * [score] says how well each unwatched movie fits: Plex's similar lists for recent watches,
 * the genres watched most, and directors and stars in common, with recent watches counting most.
 */
internal class Taste private constructor(
    /** Watched movies, most recent first, one per film. */
    val recent: List<PlexItem>,
    /** Movies watched more than once, most watched first. */
    val mostWatched: List<PlexItem>,
    /** Unwatched, not started movies that can be suggested, one per film. */
    val candidates: List<PlexItem>,
    /** ratingKeys of watched movies that can be played again from a regular library. */
    val replayable: Set<String>,
    val score: Map<String, Double>,
    val genres: Map<String, Double>,
    /** Director -> the watched films they made, most recent first. */
    val directorFilms: Map<String, List<PlexItem>>,
    /** Star (top three billed) -> the watched films they're in, most recent first. */
    val castFilms: Map<String, List<PlexItem>>,
    /** Candidate guid -> the recent watch whose similar list counted most for it. */
    val similarFrom: Map<String, PlexItem>,
) {
    companion object {
        /** At least three watched movies, or null (nothing to go on yet). */
        fun build(
            history: List<PlexItem>,
            replayableKeys: Set<String>,
            unwatched: List<PlexItem>,
            similarOf: Map<String, List<PlexItem>>,
        ): Taste? {
            // The same film can sit in two libraries (a Blu-Ray copy): one entry, its latest watch.
            val watched = history.filter { it.lastViewedAt != null && (it.viewCount ?: 0) > 0 }
                .sortedByDescending { it.lastViewedAt }
                .distinctBy { it.guid ?: it.ratingKey }
            if (watched.size < 3) return null
            val seen = watched.mapNotNull { it.guid }.toSet()
            val seeds = weightedSeeds(watched)
            val total = seeds.sumOf { it.second }
            val genres = HashMap<String, Double>()
            val directors = HashMap<String, Double>()
            val cast = HashMap<String, Double>()
            for ((seed, w) in seeds) {
                seed.genres.forEach { genres.merge(it.tag, w / total, Double::plus) }
                seed.directors.forEach { directors.merge(it.tag, w, Double::plus) }
                seed.roles.take(3).forEach { cast.merge(it.tag, w, Double::plus) }
            }
            // Plex's own similar lists for the latest watches. They can be way off (a 1989
            // martial-arts film listed Toy Story 5), so a match only counts fully when it shares a
            // genre with the film that listed it.
            val similar = HashMap<String, Double>()
            val similarFrom = HashMap<String, Pair<PlexItem, Double>>()
            for ((seed, w) in seeds.take(SIMILAR_SEEDS)) {
                val seedGenres = seed.genres.map { it.tag }.toSet()
                similarOf[seed.ratingKey].orEmpty().forEach { item ->
                    val guid = item.guid ?: return@forEach
                    val v = if (item.genres.any { it.tag in seedGenres }) w else w * 0.2
                    similar.merge(guid, v, Double::plus)
                    if (v > (similarFrom[guid]?.second ?: 0.0)) similarFrom[guid] = seed to v
                }
            }
            val candidates = unwatched
                .filter { (it.viewOffset ?: 0) <= 0 && it.guid !in seen }
                .distinctBy { it.guid ?: it.ratingKey }
            val score = candidates.associate { movie ->
                val genreFit = if (movie.genres.isEmpty()) 0.0 else movie.genres.sumOf { genres[it.tag] ?: 0.0 } / movie.genres.size
                val directorFit = movie.directors.sumOf { directors[it.tag] ?: 0.0 }.coerceAtMost(1.0)
                val castFit = movie.roles.take(3).sumOf { cast[it.tag] ?: 0.0 }.coerceAtMost(2.0)
                // Weighed so the profile's own taste leads and Plex's similar lists only help: the next
                // Hunger Games (same director, cast and genres) should beat a stray similar match.
                movie.ratingKey to 2.0 * (similar[movie.guid] ?: 0.0).coerceAtMost(1.5) + 5.0 * genreFit +
                    1.5 * directorFit + 0.8 * castFit + 0.5 * quality(movie)
            }
            fun filmsBy(tags: (PlexItem) -> List<String>) =
                watched.flatMap { film -> tags(film).map { it to film } }.groupBy({ it.first }, { it.second })
            return Taste(
                recent = watched,
                mostWatched = watched.filter { (it.viewCount ?: 0) >= 2 }
                    .sortedWith(compareByDescending<PlexItem> { it.viewCount ?: 0 }.thenByDescending { it.lastViewedAt }),
                candidates = candidates,
                replayable = replayableKeys,
                score = score,
                genres = genres,
                directorFilms = filmsBy { f -> f.directors.map { it.tag } },
                castFilms = filmsBy { f -> f.roles.take(3).map { it.tag } },
                similarFrom = similarFrom.mapValues { it.value.first },
            )
        }

        /** The 30 latest watches, weighted: recent ones count more, and so does watching one again. */
        private fun weightedSeeds(watched: List<PlexItem>) = watched.take(30).mapIndexed { i, seed ->
            seed to (1.0 / (1 + i * 0.12)) * (1 + ((seed.viewCount ?: 1) - 1).coerceAtMost(3) * 0.1)
        }

        /** How many of the latest watches have their Plex similar list asked for. */
        const val SIMILAR_SEEDS = 10
    }
}

/** Films the page's "Because you watched" rows are built on: the latest watch, then the most watched. */
internal fun Taste.becauseSeeds(): List<PlexItem> {
    val picks = mutableListOf<PlexItem>()
    recent.firstOrNull()?.let(picks::add)
    (mostWatched + recent.drop(1)).forEach { film ->
        if (picks.size < 4 && picks.none { it.guid == film.guid }) picks += film
    }
    return picks
}

private fun quality(movie: PlexItem) = ((movie.audienceRating ?: movie.rating ?: 6.0) / 10).coerceIn(0.0, 1.0)

/**
 * The For You page: Top Picks, "Because you watched" rows for the latest and most watched
 * films, the next films in series being watched, favourite genres, directors and stars, and so
 * on. [rng] decides which picks and themes show and in what order, so each run of the app
 * looks different while the best matches still come up most. A title shows in two rows at most,
 * and later rows put titles already shown at their end. Titles in [notInterested] (guids) never show.
 */
internal fun Taste.forYouRows(similarOf: Map<String, List<PlexItem>>, rng: Random, notInterested: Set<String> = emptySet()): List<ForYouRow> {
    val candidatesByGuid = candidates.filter { it.guid != null }.associateBy { it.guid!! }
    fun scoreOf(item: PlexItem) = score[item.ratingKey] ?: 0.0

    /** Picks [n] of [pool] at random, better [weight]s more often, best first. */
    fun <T> sample(pool: List<T>, n: Int, weight: (T) -> Double): List<T> = pool
        .map { it to weight(it).coerceAtLeast(0.01) }
        .map { (item, w) -> item to rng.nextDouble().pow(1.0 / w) }
        .sortedByDescending { it.second }
        .take(n)
        .map { it.first }
        .sortedByDescending(weight)

    /** Why a title suits this profile, from the strongest thing it has in common with what they watch. */
    fun explain(item: PlexItem): String {
        item.directors.firstNotNullOfOrNull { d -> directorFilms[d.tag]?.firstOrNull() }?.let { return "From the director of ${it.title}" }
        item.guid?.let(similarFrom::get)?.let { return "Because you watched ${it.title}" }
        item.roles.take(3).firstNotNullOfOrNull { r -> castFilms[r.tag]?.firstOrNull()?.let { r.tag to it } }
            ?.let { (star, film) -> return "With $star from ${film.title}" }
        val liked = item.genres.map { it.tag }.filter { (genres[it] ?: 0.0) > 0.05 }
        if (liked.isNotEmpty()) return "Because you like ${liked.take(2).joinToString(" and ")}"
        return "A top pick for you"
    }

    fun explained(id: String, title: String, items: List<PlexItem>, reason: String) =
        ForYouRow(id, title, items, reason, items.associate { it.ratingKey to explain(it) })

    // ---- the rows ----

    val topPicks = sample(candidates.filter { scoreOf(it) > 2.5 }.sortedByDescending(::scoreOf).take(60), 20) { scoreOf(it).pow(2) }
        .let { explained("top", "Top Picks for You", it, "A top pick for you") }

    fun because(seed: PlexItem): ForYouRow {
        val seedGenres = seed.genres.map { it.tag }.toSet()
        val seedDirectors = seed.directors.map { it.tag }.toSet()
        val seedCast = seed.roles.take(3).map { it.tag }.toSet()
        val rank = similarOf[seed.ratingKey].orEmpty().mapNotNull { it.guid }.withIndex().associate { (i, g) -> g to i }
        val items = candidates.mapNotNull { c ->
            val g = c.genres.map { it.tag }
            val shared = g.count { it in seedGenres }
            val listed = c.guid?.let(rank::get)
            if (listed == null && shared == 0) return@mapNotNull null
            val genreSim = if (g.isEmpty() || seedGenres.isEmpty()) 0.0 else shared.toDouble() / maxOf(g.size, seedGenres.size)
            val s = (listed?.let { 3.0 * (1 - it / 40.0) * (if (shared > 0) 1.0 else 0.3) } ?: 0.0) +
                2.0 * genreSim +
                (if (c.directors.any { it.tag in seedDirectors }) 2.0 else 0.0) +
                0.7 * c.roles.take(3).count { it.tag in seedCast } +
                0.3 * quality(c) + 0.15 * scoreOf(c)
            (c to s).takeIf { s >= 2.4 }
        }.sortedByDescending { it.second }.take(60).map { it.first }
        return ForYouRow("because-${seed.ratingKey}", "Because you watched ${seed.title}", items, "Because you watched ${seed.title}")
    }

    val becauseRows = becauseSeeds().map(::because)

    // Films in a series this profile has been watching: Mockingjay after Catching Fire. For each
    // series (latest watched first), the films after the one watched, in order, then any before
    // it; four a series, so one big series doesn't fill the row.
    fun released(item: PlexItem) = item.originallyAvailableAt ?: item.year?.toString() ?: ""
    val franchises = LinkedHashMap<String, PlexItem>()
    recent.forEach { film -> franchiseOf(film.title)?.let { franchises.putIfAbsent(it, film) } }
    val inSeries = candidates.groupBy { franchiseOf(it.title) }
    val seriesReasons = HashMap<String, String>()
    val nextInSeries = franchises.flatMap { (key, watchedFilm) ->
        val (after, before) = inSeries[key].orEmpty().sortedBy(::released).partition { released(it) > released(watchedFilm) }
        after.forEach { seriesReasons[it.ratingKey] = "Comes after ${watchedFilm.title}" }
        before.forEach { seriesReasons[it.ratingKey] = "Comes before ${watchedFilm.title}" }
        (after + before).take(4)
    }
    val keepGoing = ForYouRow("series", "Keep the Story Going", nextInSeries, "Next in a series you've been watching", seriesReasons)

    // Themes: favourite genres, a director and a star, critics' favourites, new arrivals.
    val topGenres = genres.entries.sortedByDescending { it.value }.take(5)
    val genreRows = sample(topGenres.map { it.key }, 2) { genre -> genres[genre] ?: 0.0 }
        .map { genre ->
            val pool = candidates.filter { c -> c.genres.any { it.tag == genre } }.sortedByDescending(::scoreOf).take(80)
            explained("genre-$genre", "$genre Picks for You", sample(pool, 40) { scoreOf(it).pow(2) }, "Because you watch a lot of $genre")
        }
    fun person(films: Map<String, List<PlexItem>>, credit: (PlexItem) -> List<String>): Pair<String, List<PlexItem>>? = films
        .filter { it.value.size >= 2 }
        .mapNotNull { (name, seen) ->
            val theirs = candidates.filter { name in credit(it) }
            if (theirs.size >= 3) Triple(name, seen.size, theirs) else null
        }
        .sortedByDescending { it.second }
        .take(3)
        .let { top -> if (top.isEmpty()) null else top[rng.nextInt(top.size)] }
        ?.let { (name, _, theirs) -> name to theirs.sortedByDescending(::scoreOf) }
    val directorRow = person(directorFilms) { c -> c.directors.map { it.tag } }?.let { (name, items) ->
        val seen = directorFilms.getValue(name)
        ForYouRow("director", "More from $name", items, "You've watched ${seen.size} of their films, like ${seen.first().title}")
    }
    val starRow = person(castFilms) { c -> c.roles.take(3).map { it.tag } }?.let { (name, items) ->
        val seen = castFilms.getValue(name)
        ForYouRow("star", "Starring $name", items, "You've watched ${seen.size} of their films, like ${seen.first().title}")
    }
    val acclaimed = candidates
        .filter { c -> ((c.rating ?: 0.0) >= 8.5 || (c.audienceRating ?: 0.0) >= 8.8) && c.genres.any { (genres[it.tag] ?: 0.0) > 0.05 } }
        .let { pool -> sample(pool, 40, ::scoreOf) }
        .let { explained("acclaimed", "Critically Acclaimed Picks", it, "Loved by critics, and your kind of movie") }
    val since = System.currentTimeMillis() / 1000 - 60L * 24 * 3600
    val justAdded = candidates
        .filter { (it.addedAt ?: 0) >= since && scoreOf(it) > 1.0 }
        .sortedByDescending { it.addedAt }
        .take(30)
        .let { explained("added", "Just Added for You", it, "New on your server, and your kind of movie") }
    val watchAgain = (mostWatched + recent.take(12))
        .filter { it.ratingKey in replayable }
        .distinctBy { it.guid ?: it.ratingKey }
        .let { favourites -> sample(favourites, 20) { (it.viewCount ?: 1).toDouble() } }
        .let { films ->
            ForYouRow("again", "Watch It Again", films, "One of your favorites",
                films.associate { f -> f.ratingKey to if ((f.viewCount ?: 0) >= 2) "You've watched it ${f.viewCount} times" else "You watched it recently" })
        }

    // ---- order: picks and the latest watch first, then "because" rows between shuffled themes ----
    val themes = listOfNotNull(directorRow, starRow, acclaimed, justAdded).plus(genreRows).shuffled(rng)
    val becauseLater = becauseRows.drop(1)
    val ordered = mutableListOf<ForYouRow>()
    ordered += topPicks
    becauseRows.firstOrNull()?.let(ordered::add)
    ordered += keepGoing
    var t = 0
    becauseLater.forEach { row ->
        ordered += row
        repeat(2) { themes.getOrNull(t++)?.let(ordered::add) }
    }
    while (t < themes.size) ordered += themes[t++]
    ordered += watchAgain

    // A title shows in two rows at most; later rows put the ones already seen last.
    val shown = HashMap<String, Int>()
    return ordered.mapNotNull { row ->
        val items = row.items
            .filter { (shown[it.ratingKey] ?: 0) < 2 && it.guid !in notInterested }
            .sortedBy { if ((shown[it.ratingKey] ?: 0) > 0) 1 else 0 }
            .take(20)
        val minimum = when (row.id) {
            "series", "again" -> 2
            "director", "star", "added" -> 3
            else -> 4
        }
        if (items.size < minimum) return@mapNotNull null
        items.forEach { shown.merge(it.ratingKey, 1, Int::plus) }
        row.copy(items = items)
    }
}

/**
 * The series a film belongs to, from its title: "Dune: Part Two" and "Dune" are both "dune";
 * "Harry Potter and the Goblet of Fire" is "harry potter"; "Toy Story 3" is "toy story".
 */
internal fun franchiseOf(title: String): String? {
    val t = title.lowercase().removePrefix("the ").trim()
    val numbered = Regex(""" (part |chapter )?(\d+|ii|iii|iv|v|vi)$""")
    val base = when {
        ':' in t -> t.substringBefore(':')
        numbered.containsMatchIn(t) -> t.replace(numbered, "")
        " and the " in t -> t.substringBefore(" and the ")
        else -> t
    }.trim()
    return base.takeIf { it.length >= 3 }
}
