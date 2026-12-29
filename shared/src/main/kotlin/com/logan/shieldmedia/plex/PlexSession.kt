package com.logan.shieldmedia.plex

import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed interface PlexState {
    data object Loading : PlexState
    data object SignedOut : PlexState
    data class ChooseServer(val servers: List<PlexResource>) : PlexState
    data class Ready(val server: ActiveServer) : PlexState
    data class Error(val message: String) : PlexState
}

/**
 * Owns the Plex sign-in and which server we talk to. Everything else asks this for the
 * [ActiveServer]; nothing else stores tokens.
 */
/**
 * Plex sign-in, profiles and the chosen server. Each app makes it with its own [store] (where
 * the sign-in is kept), [device] (how it shows up in Plex) and [logWarning]; see the TV app's
 * and the Windows app's PlexSession(...) functions.
 */
class PlexSession(
    private val store: DataStore<Preferences>,
    okHttp: OkHttpClient,
    private val device: PlexDevice,
    private val logWarning: (tag: String, message: String, error: Throwable) -> Unit = { _, _, _ -> },
) {

    internal val http = PlexHttp(okHttp)
    private val probeClient = okHttp.newBuilder()
        .callTimeout(4, TimeUnit.SECONDS)
        .connectTimeout(3, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<PlexState>(PlexState.Loading)
    val state: StateFlow<PlexState> = _state.asStateFlow()

    lateinit var clientInfo: PlexClientInfo
        private set

    private val _speedMbps = MutableStateFlow<Double?>(null)
    /** The last speed test to the connected server, in Mbps; null if it was never tested. */
    val speedMbps: StateFlow<Double?> = _speedMbps.asStateFlow()

    /** The signed-in account's token, for Plex's online services (not a server's). */
    internal suspend fun accountToken(): String? = store.data.first()[Keys.AuthToken]

    internal suspend fun rememberSpeed(serverId: String, mbps: Double) {
        store.edit { it[floatPreferencesKey("speed_$serverId")] = mbps.toFloat() }
        _speedMbps.value = mbps
    }

    private suspend fun loadSpeed(serverId: String) {
        _speedMbps.value = store.data.first()[floatPreferencesKey("speed_$serverId")]?.toDouble()
    }

    private object Keys {
        val ClientId = stringPreferencesKey("client_id")
        val AuthToken = stringPreferencesKey("auth_token")
        /** The token from signing in; profile switches are requested with it. */
        val AccountToken = stringPreferencesKey("account_token")
        val ProfileName = stringPreferencesKey("profile_name")
        val ServerId = stringPreferencesKey("server_id")
        val ServerName = stringPreferencesKey("server_name")
        val ServerUri = stringPreferencesKey("server_uri")
        val ServerToken = stringPreferencesKey("server_token")
        val ServerOwned = booleanPreferencesKey("server_owned")
        /** The user's own TMDB key (Settings), for New & Coming Soon's streaming and Blu-ray dates. Kept on sign-out. */
        val TmdbKey = stringPreferencesKey("tmdb_key")
        /** Which details from the setup library were already used here (AppSetup), as hashes. */
        val SetupDone = androidx.datastore.preferences.core.stringSetPreferencesKey("setup_done")
    }

    /** Each profile's "Not interested" movies (Plex guids), kept on this device; for For You. */
    private fun notInterestedKey(profile: String?) = androidx.datastore.preferences.core.stringSetPreferencesKey("not_interested:${profile.orEmpty()}")

    suspend fun notInterested(): Set<String> = store.data.first().let { it[notInterestedKey(it[Keys.ProfileName])].orEmpty() }

    suspend fun setNotInterested(guid: String, hidden: Boolean) {
        store.edit { prefs ->
            val key = notInterestedKey(prefs[Keys.ProfileName])
            val now = prefs[key].orEmpty()
            prefs[key] = if (hidden) now + guid else now - guid
        }
    }

    suspend fun tmdbKey(): String? = store.data.first()[Keys.TmdbKey]?.trim()?.takeIf { it.isNotEmpty() }

    suspend fun setTmdbKey(key: String) {
        store.edit { if (key.isBlank()) it.remove(Keys.TmdbKey) else it[Keys.TmdbKey] = key.trim() }
    }

    internal suspend fun setupDone(): Set<String> = store.data.first()[Keys.SetupDone].orEmpty()

    internal suspend fun addSetupDone(mark: String) {
        store.edit { it[Keys.SetupDone] = it[Keys.SetupDone].orEmpty() + mark }
    }

    /** The next setup counts as the first one here. */
    internal suspend fun clearSetupDone() {
        store.edit { it.remove(Keys.SetupDone) }
    }

    suspend fun start() {
        val prefs = store.data.first()
        val clientId = prefs[Keys.ClientId] ?: UUID.randomUUID().toString().also { id ->
            store.edit { it[Keys.ClientId] = id }
        }
        clientInfo = PlexClientInfo(clientId, device)

        if (prefs[Keys.AuthToken] == null) {
            _state.value = PlexState.SignedOut
            return
        }
        val saved = prefs.savedServer()
        // A saved internet address is re-checked against the server's list, so a LAN address
        // (e.g. a custom server URL added later) takes over: remuxes need the full LAN speed.
        if (saved != null && isLanAddress(saved.baseUrl) &&
            http.ping("${saved.baseUrl}/identity".toHttpUrl(), clientInfo, saved.token, probeClient)
        ) {
            loadSpeed(saved.id)
            _state.value = PlexState.Ready(saved)
            return
        }
        // Saved address stopped working (new IP, away from home...): rediscover, preferring the same server.
        discoverServers(preferredId = saved?.id)
    }

    // ---- Sign in with a plex.tv/link code ----

    suspend fun createPin(): PlexPin =
        http.post("https://plex.tv/api/v2/pins?strong=false".toHttpUrl(), clientInfo, null, PlexPin.serializer())

    /** Returns true once the user has entered the code at plex.tv/link. */
    suspend fun checkPin(pin: PlexPin): Boolean {
        val result = http.get("https://plex.tv/api/v2/pins/${pin.id}".toHttpUrl(), clientInfo, null, PlexPin.serializer())
        val token = result.authToken ?: return false
        store.edit {
            it[Keys.AuthToken] = token
            it[Keys.AccountToken] = token
        }
        discoverServers(preferredId = null)
        return true
    }

    // ---- Plex Home profiles ----

    suspend fun homeUsers(): List<PlexHomeUser> {
        val prefs = store.data.first()
        val token = prefs[Keys.AccountToken] ?: prefs[Keys.AuthToken] ?: return emptyList()
        return runCatching {
            http.get("https://clients.plex.tv/api/v2/home/users".toHttpUrl(), clientInfo, token, PlexHomeUsers.serializer()).users
        }.getOrDefault(emptyList())
    }

    suspend fun currentProfileName(): String? = store.data.first()[Keys.ProfileName]

    /**
     * Switches to another Home profile. Returns false for a wrong PIN. The server list is
     * rediscovered because each profile gets its own access token for shared servers.
     */
    suspend fun switchProfile(user: PlexHomeUser, pin: String?): Boolean {
        val prefs = store.data.first()
        val accountToken = prefs[Keys.AccountToken] ?: prefs[Keys.AuthToken] ?: return false
        val url = "https://clients.plex.tv/api/v2/home/users/${user.uuid}/switch".toHttpUrl().newBuilder()
            .apply { if (!pin.isNullOrEmpty()) addQueryParameter("pin", pin) }
            .build()
        val result = try {
            http.post(url, clientInfo, accountToken, PlexSwitchResult.serializer())
        } catch (e: PlexException) {
            if (e.code == 401 || e.code == 403 || e.code == 400) return false
            throw e
        }
        val token = result.authToken ?: return false
        store.edit {
            if (it[Keys.AccountToken] == null) it[Keys.AccountToken] = accountToken
            it[Keys.AuthToken] = token
            it[Keys.ProfileName] = user.title
        }
        discoverServers(preferredId = prefs[Keys.ServerId])
        return true
    }

    /** The account's Plex friends. Empty when signed out or plex.tv can't be reached. */
    suspend fun friends(): List<PlexFriend> {
        val prefs = store.data.first()
        val token = prefs[Keys.AccountToken] ?: prefs[Keys.AuthToken] ?: return emptyList()
        // plex.tv's own friends page asks this service; the old /api/v2/friends is gone (HTTP 410).
        val query = """{"query":"query GetAllFriends { allFriendsV2 { user { id username displayName avatar } } }","operationName":"GetAllFriends"}"""
        return runCatching {
            http.postJson("https://community.plex.tv/api".toHttpUrl(), clientInfo, token, query, FriendsResponse.serializer())
                .data?.allFriendsV2.orEmpty()
                .mapNotNull { it.user }
                .filter { it.id.isNotBlank() }
                .map { PlexFriend(uuid = it.id, title = it.displayName?.takeIf(String::isNotBlank), username = it.username?.takeIf(String::isNotBlank), thumb = it.avatar) }
        }.onFailure { logWarning("PlexSession", "Couldn't load Plex friends", it) }
            .getOrDefault(emptyList())
    }

    suspend fun user(): PlexUser? {
        val token = store.data.first()[Keys.AuthToken] ?: return null
        return runCatching {
            http.get("https://plex.tv/api/v2/user".toHttpUrl(), clientInfo, token, PlexUser.serializer())
        }.getOrNull()
    }

    // ---- Servers ----

    /**
     * Called when connecting has taken too long: shows the "can't connect" state (with its Try
     * again button) instead of loading forever. A connection that finishes later still takes over.
     */
    fun giveUpWaiting() {
        _state.compareAndSet(PlexState.Loading, PlexState.Error("Couldn't connect to your Plex server. Is it running and on the same network?"))
    }

    suspend fun discoverServers(preferredId: String? = null) {
        val token = store.data.first()[Keys.AuthToken] ?: run {
            _state.value = PlexState.SignedOut
            return
        }
        _state.value = PlexState.Loading
        val servers = try {
            http.get(
                "https://clients.plex.tv/api/v2/resources?includeHttps=1&includeRelay=1".toHttpUrl(),
                clientInfo,
                token,
                ListSerializer(PlexResource.serializer()),
            ).filter { it.isServer }
        } catch (e: PlexException) {
            if (e.isUnauthorized) signOut() else _state.value = PlexState.Error("Couldn't reach plex.tv (${e.message})")
            return
        } catch (e: Exception) {
            _state.value = PlexState.Error("Couldn't reach plex.tv. Check ${device.possessive} internet connection.")
            return
        }

        val preferred = servers.firstOrNull { it.clientIdentifier == preferredId }
        when {
            preferred != null -> connect(preferred)
            servers.size == 1 -> connect(servers.single())
            servers.isEmpty() -> _state.value = PlexState.Error("No Plex Media Servers found on this account.")
            else -> _state.value = PlexState.ChooseServer(servers.sortedByDescending { it.owned })
        }
    }

    suspend fun connect(resource: PlexResource) {
        _state.value = PlexState.Loading
        val token = resource.accessToken ?: store.data.first()[Keys.AuthToken].orEmpty()
        val uri = bestConnection(resource, token)
        if (uri == null) {
            _state.value = PlexState.Error("Can't reach \"${resource.name}\". Is the server running and on the same network?")
            return
        }
        val server = ActiveServer(resource.clientIdentifier, resource.name, uri, token, resource.owned)
        store.edit {
            it[Keys.ServerId] = server.id
            it[Keys.ServerName] = server.name
            it[Keys.ServerUri] = server.baseUrl
            it[Keys.ServerToken] = server.token
            it[Keys.ServerOwned] = server.owned
        }
        loadSpeed(server.id)
        _state.value = PlexState.Ready(server)
    }

    /**
     * Tries every advertised address at once and takes the best one that answers:
     * local first (fastest, no bandwidth limits), then remote, and the Plex relay last.
     * "Local" also covers LAN addresses Plex doesn't flag as local, like custom server URLs.
     */
    private suspend fun bestConnection(resource: PlexResource, token: String): String? = coroutineScope {
        val ordered = resource.connections.sortedBy {
            when {
                (it.local || isLanAddress(it.uri)) && !it.relay -> 0
                !it.relay -> 1
                else -> 2
            }
        }
        val probes = ordered.map { c ->
            c.uri to async { http.ping("${c.uri}/identity".toHttpUrl(), clientInfo, token, probeClient) }
        }
        val winner = probes.firstOrNull { (_, ok) -> ok.await() }?.first
        probes.forEach { (_, job) -> job.cancel() }
        winner
    }

    suspend fun signOut() {
        store.edit { prefs ->
            listOf(
                Keys.AuthToken, Keys.AccountToken, Keys.ProfileName,
                Keys.ServerId, Keys.ServerName, Keys.ServerUri, Keys.ServerToken,
            ).forEach { prefs.remove(it) }
            prefs.remove(Keys.ServerOwned)
            prefs.remove(Keys.SetupDone)
        }
        _state.value = PlexState.SignedOut
    }

    /** A private-network address, written plainly or as a plex.direct name (192-168-1-5.<hash>.plex.direct). */
    private fun isLanAddress(uri: String): Boolean {
        val host = runCatching { uri.toHttpUrl().host }.getOrNull() ?: return false
        val ip = if (host.endsWith(".plex.direct")) host.substringBefore('.').replace('-', '.') else host
        val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        return parts[0] == 10 ||
            (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 172 && parts[1] in 16..31)
    }

    private fun Preferences.savedServer(): ActiveServer? {
        val id = this[Keys.ServerId] ?: return null
        return ActiveServer(
            id = id,
            name = this[Keys.ServerName].orEmpty(),
            baseUrl = this[Keys.ServerUri] ?: return null,
            token = this[Keys.ServerToken] ?: return null,
            owned = this[Keys.ServerOwned] ?: false,
        )
    }
}
