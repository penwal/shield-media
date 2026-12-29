package com.logan.shieldmedia.setup

import com.logan.shieldmedia.iptv.IptvRepository
import com.logan.shieldmedia.plex.PlexConnection
import com.logan.shieldmedia.plex.PlexLibrary
import com.logan.shieldmedia.plex.PlexResource
import com.logan.shieldmedia.plex.PlexSession
import com.logan.shieldmedia.plex.PlexState
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The whole way from a made-up Plex server and live TV panel to the app's own database. */
class AppSetupTest {
    private var library = "App Configurations"
    /** Drops the connection to the live TV service, as some networks do. */
    private var blocked = false
    private var password = "pw1"
    private var description = ""
    private val key = "0123456789abcdef0123456789abcdef"
    private val validKeys = mutableSetOf(key)

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val q = x.requestURI.rawQuery.orEmpty()
            if (blocked && x.requestURI.path.endsWith(".php")) return@createContext x.close()
            val body = when (x.requestURI.path) {
                "/identity" -> "{}"
                "/library/sections" -> """{"MediaContainer":{"Directory":[{"key":"1","title":"Movies","type":"movie"},{"key":"9","title":"$library","type":"movie"}]}}"""
                "/library/sections/9/all" -> """{"MediaContainer":{"Metadata":[{"ratingKey":"90","title":"setup","summary":${kotlinx.serialization.json.JsonPrimitive(description)}}]}}"""
                "/hubs/search" -> """{"MediaContainer":{"Hub":[{"Metadata":[{"title":"setup","librarySectionTitle":"$library"}]}]}}"""
                "/player_api.php" -> when {
                    "password=$password" !in q -> """{"user_info":{"auth":0}}"""
                    "get_live_categories" in q -> """[{"category_id":"1","category_name":"News"}]"""
                    "get_live_streams" in q -> """[{"stream_id":7,"name":"One","category_id":"1","num":1}]"""
                    else -> """{"user_info":{"auth":1,"status":"Active","allowed_output_formats":["ts"]},"server_info":{"timezone":"UTC"}}"""
                }
                "/xmltv.php" -> "<tv></tv>"
                else -> null
            }
            val bytes = (body ?: "{}").toByteArray()
            x.sendResponseHeaders(if (body == null) 404 else 200, bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        start()
    }
    private val url = "http://127.0.0.1:${server.address.port}"

    @Test fun fromPlexToTheApp() = runBlocking {
        val http = OkHttpClient()
        val session = PlexSession(http)
        val plex = PlexLibrary(session)
        val iptv = IptvRepository(http)
        val setup = AppSetup(session, plex, iptv) { it in validKeys }
        val resource = PlexResource("Test", provides = "server", clientIdentifier = "s1", accessToken = "t", connections = listOf(PlexConnection(uri = url)))
        fun describe(pass: String, tmdb: String = key) { description = "Server: $url\nUsername: bob\nPassword: $pass\nTMDB API key: $tmdb" }
        suspend fun ready() = (session.state.first { it is PlexState.Ready } as PlexState.Ready).server
        session.start()
        describe("pw1")

        // Connecting is all it takes.
        val running = launch { setup.run() }
        session.connect(resource)
        withTimeout(20_000) { while (iptv.playlists.value.singleOrNull()?.channelCount != 1 || session.tmdbKey() == null) delay(50) }
        running.cancel()
        assertEquals(key, session.tmdbKey())
        val added = iptv.playlists.value.single()
        assertEquals("bob", added.username)

        // Again: nothing doubles up, and the library itself is out of sight.
        assertEquals(true, setup.apply(ready()))
        assertEquals(1, iptv.playlists.value.size)
        assertEquals(listOf("Movies"), plex.sections(ready()).map { it.title })
        assertEquals(0, plex.search(ready(), "setup").size)

        // A new password in Plex reaches the same source; one that's wrong changes nothing.
        describe("nope")
        assertEquals(false, setup.apply(ready()))
        assertEquals("pw1", iptv.playlists.value.single().password)
        password = "pw2"
        describe("pw2")
        assertEquals(true, setup.apply(ready()))
        assertEquals(added.id to "pw2", iptv.playlists.value.single().let { it.id to it.password })

        // A key typed on this device stays while it works, and is replaced once it doesn't.
        val mine = "f".repeat(32)
        val fresh = "a".repeat(32)
        validKeys += listOf(mine, fresh)
        session.setTmdbKey(mine)
        describe("pw2", fresh)
        setup.apply(ready())
        assertEquals(mine, session.tmdbKey())
        validKeys -= mine
        val fresher = "b".repeat(32).also { validKeys += it }
        describe("pw2", fresher)
        setup.apply(ready())
        assertEquals(fresher, session.tmdbKey())

        // Removed here: stays removed, until signing in again.
        iptv.deletePlaylist(added.id)
        session.setTmdbKey("")
        setup.apply(ready())
        assertEquals(0, iptv.playlists.value.size)
        assertNull(session.tmdbKey())
        session.signOut()
        session.connect(resource)
        setup.apply(ready())
        assertEquals(1, iptv.playlists.value.size)
        assertEquals(fresher, session.tmdbKey())

        // Live TV blocked on this network: the details are kept and explained, and load once it isn't.
        fun shown() = (setup.status.value as SetupStatus.Found).sources.single().line(iptv.playlists.value, iptv.syncState.value)
        iptv.deletePlaylist(iptv.playlists.value.single().id)
        session.signOut()
        session.setTmdbKey("")
        validKeys -= fresher
        blocked = true
        session.connect(resource)
        assertEquals(false, setup.apply(ready()))
        assertEquals(listOf(0), iptv.playlists.value.map { it.channelCount })
        assertEquals(iptv.playlists.value.single().id, iptv.activePlaylistId.value)
        assertEquals(fresher, session.tmdbKey())
        assertEquals(SetupKey.NotWorking, (setup.status.value as SetupStatus.Found).tmdb)
        assertEquals("Not loading", shown().value)
        assertEquals(true, "may be blocking it" in shown().detail && "bob" in shown().detail && "pw2" !in shown().detail, shown().detail)
        blocked = false
        validKeys += fresher
        assertEquals(true, setup.apply(ready()))
        assertEquals(listOf(1), iptv.playlists.value.map { it.channelCount })
        assertEquals("Working", shown().value)
        assertEquals(SetupKey.InUse, (setup.status.value as SetupStatus.Found).tmdb)

        // Removed here, then brought back with "Check again".
        iptv.deletePlaylist(iptv.playlists.value.single().id)
        setup.apply(ready())
        assertEquals("Removed", shown().value)
        val again = launch { setup.run() }
        setup.checkAgain()
        withTimeout(20_000) { while (iptv.playlists.value.singleOrNull()?.channelCount != 1) delay(50) }
        again.cancel()

        // An ordinary library's descriptions are never read.
        iptv.deletePlaylist(iptv.playlists.value.single().id)
        session.signOut()
        library = "Home Videos"
        session.connect(resource)
        assertEquals(true, setup.apply(ready()))
        assertEquals(0, iptv.playlists.value.size)
    }
}
