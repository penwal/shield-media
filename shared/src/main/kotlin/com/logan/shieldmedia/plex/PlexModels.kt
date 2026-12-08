package com.logan.shieldmedia.plex

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---- plex.tv (account) ----

@Serializable
data class PlexPin(
    val id: Long,
    val code: String,
    val authToken: String? = null,
    val expiresIn: Int? = null,
)

@Serializable
data class PlexUser(
    val id: Long = 0,
    val uuid: String? = null,
    val username: String? = null,
    val title: String? = null,
    val thumb: String? = null,
)

@Serializable
data class PlexResource(
    val name: String,
    val product: String? = null,
    val provides: String = "",
    val clientIdentifier: String,
    val accessToken: String? = null,
    val owned: Boolean = false,
    val presence: Boolean = false,
    val connections: List<PlexConnection> = emptyList(),
) {
    val isServer: Boolean get() = provides.split(',').contains("server")
}

@Serializable
data class PlexConnection(
    val protocol: String = "",
    val address: String = "",
    val port: Int = 0,
    val uri: String,
    val local: Boolean = false,
    val relay: Boolean = false,
    @SerialName("IPv6") val ipv6: Boolean = false,
)

/** A Plex Home profile. [protected] profiles need their PIN to switch to. */
@Serializable
data class PlexHomeUser(
    val id: Long = 0,
    val uuid: String = "",
    val title: String = "",
    val thumb: String? = null,
    val admin: Boolean = false,
    val protected: Boolean = false,
    val restricted: Boolean = false,
)

@Serializable
data class PlexHomeUsers(val users: List<PlexHomeUser> = emptyList())

@Serializable
internal data class PlexSwitchResult(val authToken: String? = null, val title: String? = null)

// ---- Plex Media Server ----

@Serializable
data class MediaContainerResponse(
    @SerialName("MediaContainer") val container: MediaContainer,
)

@Serializable
data class MediaContainer(
    val size: Int = 0,
    val totalSize: Int? = null,
    val offset: Int? = null,
    @SerialName("Directory") val directories: List<LibrarySection> = emptyList(),
    @SerialName("Metadata") val metadata: List<PlexItem> = emptyList(),
    @SerialName("Hub") val hubs: List<PlexHub> = emptyList(),
)

@Serializable
data class LibrarySection(
    val key: String,
    val title: String,
    val type: String = "",
)

@Serializable
data class PlexHub(
    val hubIdentifier: String = "",
    /** What kind of row this is, e.g. "hub.movie.recentlyadded" (stable, unlike the title). */
    val context: String = "",
    val title: String = "",
    val type: String = "",
    val size: Int = 0,
    val more: Boolean = false,
    val key: String? = null,
    @SerialName("Metadata") val items: List<PlexItem> = emptyList(),
)

/** Movies, shows, seasons, episodes, people in search results: Plex returns one shape for all. */
@Serializable
data class PlexItem(
    val ratingKey: String = "",
    /** Plex's own id for the title across servers, e.g. "plex://movie/5d77..." (its online metadata). */
    val guid: String? = null,
    val key: String = "",
    val type: String = "",
    val subtype: String? = null,
    val title: String = "",
    val originalTitle: String? = null,
    val summary: String? = null,
    val tagline: String? = null,
    val year: Int? = null,
    val thumb: String? = null,
    val art: String? = null,
    val parentThumb: String? = null,
    val grandparentThumb: String? = null,
    val grandparentArt: String? = null,
    val parentTitle: String? = null,
    val grandparentTitle: String? = null,
    /** The show's Plex guid (episodes), e.g. "plex://show/5d9c...". */
    val grandparentGuid: String? = null,
    /** The show's Plex guid (seasons). */
    val parentGuid: String? = null,
    val parentRatingKey: String? = null,
    val grandparentRatingKey: String? = null,
    val index: Int? = null,
    val parentIndex: Int? = null,
    val duration: Long? = null,
    val viewOffset: Long? = null,
    val viewCount: Int? = null,
    val lastViewedAt: Long? = null,
    val leafCount: Int? = null,
    val viewedLeafCount: Int? = null,
    val childCount: Int? = null,
    val contentRating: String? = null,
    val audienceRating: Double? = null,
    /** Where [audienceRating] comes from, e.g. "rottentomatoes://image.rating.upright" or "imdb://image.rating". */
    val audienceRatingImage: String? = null,
    /** The critics' score (0-10), with its source in [ratingImage] (Rotten Tomatoes: ripe/rotten). */
    val rating: Double? = null,
    val ratingImage: String? = null,
    val studio: String? = null,
    val originallyAvailableAt: String? = null,
    /** A trailer (clip) in Plex's online catalogue: the film it's for, "plex://movie/<id>". */
    val primaryGuid: String? = null,
    /** When it was added to the library (epoch seconds). */
    val addedAt: Long? = null,
    /** Which library it's from (hubs that mix libraries, like Continue Watching, include it). */
    val librarySectionTitle: String? = null,
    /** A number in Plex's JSON; kept loose so a string form can't break parsing. */
    val librarySectionID: kotlinx.serialization.json.JsonPrimitive? = null,
    @SerialName("Genre") val genres: List<PlexTag> = emptyList(),
    @SerialName("Director") val directors: List<PlexTag> = emptyList(),
    @SerialName("Role") val roles: List<PlexRole> = emptyList(),
    @SerialName("Media") val media: List<PlexMedia> = emptyList(),
    @SerialName("Image") val images: List<PlexImage> = emptyList(),
    /** Every studio behind a title (Plex's online catalogue lists them all; [studio] is the main one). */
    @SerialName("Studio") val studios: List<PlexTag> = emptyList(),
    @SerialName("Marker") val markers: List<PlexMarker> = emptyList(),
    /** Every score the server has (IMDb, TMDB, Rotten Tomatoes...), on single-item requests. */
    @SerialName("Rating") val ratings: List<PlexRating> = emptyList(),
    /** Catalogue ids (imdb://tt..., tmdb://..., tvdb://...), on single-item requests. */
    @SerialName("Guid") val externalIds: List<PlexGuid> = emptyList(),
    /** New & Coming Soon, with a TMDB key: the US digital (rent, buy or stream) date, null until announced. */
    @kotlinx.serialization.Transient val digitalRelease: String? = null,
    /** New & Coming Soon, with a TMDB key: the US Blu-ray/DVD date, null until announced. */
    @kotlinx.serialization.Transient val physicalRelease: String? = null,
    /** TMDB was asked for the dates above, so a null one means "not announced yet". */
    @kotlinx.serialization.Transient val releaseDatesKnown: Boolean = false,
) {
    val isWatched: Boolean
        get() = if (leafCount != null) (viewedLeafCount ?: 0) >= leafCount else (viewCount ?: 0) > 0

    val unwatchedCount: Int?
        get() = leafCount?.let { it - (viewedLeafCount ?: 0) }?.takeIf { it > 0 }

    val progress: Float?
        get() {
            val offset = viewOffset ?: return null
            val total = duration ?: return null
            return if (total > 0) offset.toFloat() / total else null
        }

    val clearLogo: String?
        get() = images.firstOrNull { it.type == "clearLogo" }?.url

    /** Episode label like "S2 · E5" (just "E5" when Plex leaves out the season number). */
    val episodeLabel: String?
        get() {
            if (type != "episode" || index == null) return null
            return listOfNotNull(parentIndex?.let { "S$it" }, "E$index").joinToString(" · ")
        }
}

@Serializable
data class PlexTag(val tag: String)

@Serializable
data class PlexGuid(val id: String = "")

/** One of the backgrounds Plex keeps for a title (/library/metadata/{key}/arts). */
@Serializable
data class PlexArt(val key: String = "", val thumb: String? = null, val selected: Boolean? = null)

@Serializable
internal data class ArtsResponse(@SerialName("MediaContainer") val container: ArtsContainer)

@Serializable
internal data class ArtsContainer(@SerialName("Metadata") val metadata: List<PlexArt> = emptyList())

/** Someone on the account's Plex friends list. [uuid] is their Plex account id (as in /api/v2/user). */
data class PlexFriend(
    val uuid: String,
    val title: String?,
    val username: String?,
    val thumb: String?,
)

/** plex.tv's friends service (community.plex.tv GraphQL): allFriendsV2. */
@Serializable
internal data class FriendsResponse(val data: FriendsData? = null)

@Serializable
internal data class FriendsData(val allFriendsV2: List<FriendEntry> = emptyList())

@Serializable
internal data class FriendEntry(val user: FriendUser? = null)

@Serializable
internal data class FriendUser(
    val id: String = "",
    val username: String? = null,
    val displayName: String? = null,
    val avatar: String? = null,
)

/**
 * A title in Plex's online metadata (metadata.provider.plex.tv): what spots a major release, and
 * its scores (Rotten Tomatoes for TV shows too, which servers don't keep).
 */
@Serializable
data class ProviderTitle(
    val guid: String? = null,
    val budget: Long? = null,
    val revenue: Long? = null,
    val imdbRatingCount: Long? = null,
    val rating: Double? = null,
    val ratingImage: String? = null,
    val audienceRating: Double? = null,
    val audienceRatingImage: String? = null,
)

@Serializable
data class ProviderResponse(@SerialName("MediaContainer") val container: ProviderContainer)

@Serializable
data class ProviderContainer(@SerialName("Metadata") val metadata: List<ProviderTitle> = emptyList())

/** One score: [image] names the source ("imdb://image.rating"), [value] is out of 10. */
@Serializable
data class PlexRating(val image: String = "", val value: Double = 0.0, val type: String? = null)

@Serializable
data class PlexRole(val tag: String, val role: String? = null, val thumb: String? = null)

/** Intro/credits ranges Plex detects (requires the server's marker analysis). */
@Serializable
data class PlexMarker(
    val type: String = "",
    val startTimeOffset: Long = 0,
    val endTimeOffset: Long = 0,
    val final: Boolean? = null,
)

@Serializable
data class PlexImage(val type: String = "", val url: String = "")

@Serializable
data class PlexMedia(
    val id: Long = 0,
    val duration: Long? = null,
    val bitrate: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val audioChannels: Int? = null,
    val audioCodec: String? = null,
    val videoCodec: String? = null,
    val videoResolution: String? = null,
    val container: String? = null,
    val videoFrameRate: String? = null,
    @SerialName("Part") val parts: List<PlexPart> = emptyList(),
)

@Serializable
data class PlexPart(
    val id: Long = 0,
    val key: String = "",
    val duration: Long? = null,
    val file: String? = null,
    val size: Long? = null,
    val container: String? = null,
    @SerialName("Stream") val streams: List<PlexStream> = emptyList(),
)

@Serializable
data class PlexStream(
    val id: Long = 0,
    val streamType: Int = 0,
    val codec: String? = null,
    val displayTitle: String? = null,
    val extendedDisplayTitle: String? = null,
    val language: String? = null,
    /** ISO 639-2, e.g. "eng", "ita". */
    val languageCode: String? = null,
    val title: String? = null,
    val channels: Int? = null,
    val bitDepth: Int? = null,
    val colorTrc: String? = null,
    @SerialName("DOVIPresent") val doviPresent: Boolean? = null,
    @SerialName("DOVIProfile") val doviProfile: Int? = null,
    val selected: Boolean? = null,
    @SerialName("default") val isDefault: Boolean? = null,
) {
    companion object {
        const val VIDEO = 1
        const val AUDIO = 2
        const val SUBTITLE = 3
    }
}

data class ActiveServer(
    val id: String,
    val name: String,
    val baseUrl: String,
    val token: String,
    val owned: Boolean,
)
