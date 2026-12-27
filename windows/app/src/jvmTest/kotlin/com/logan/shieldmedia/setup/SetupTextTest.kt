package com.logan.shieldmedia.setup

import com.logan.shieldmedia.iptv.PlaylistType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The ways someone might type their details into a video's description. All made up. samsung/test/setup.test.mjs has the same ones. */
class SetupTextTest {
    private val key = "0123456789abcdef0123456789abcdef"

    private fun check(text: String, url: String = "http://tv.example.com:8080", user: String = "bob1", pass: String = "Pa55-w.rd", tmdb: String? = key) {
        val d = SetupText.parse(text)
        val s = d.sources.singleOrNull() ?: error("${d.sources.size} sources in: $text")
        assertEquals(listOf(PlaylistType.XTREAM, url, user, pass), listOf(s.type, s.url, s.username, s.password), text)
        assertEquals(tmdb, d.tmdbKey, text)
    }

    @Test fun layouts() {
        check("Xtreme Codes\nServer: http://tv.example.com:8080\nUsername: bob1\nPassword: Pa55-w.rd\n\nTMDB API Key: $key")
        check("server url = http://tv.example.com:8080/\r\nuser = bob1\r\npass = Pa55-w.rd\r\ntmdb = $key")
        check("Xtreme codes: url: http://tv.example.com:8080 username: bob1 password: Pa55-w.rd TMDB api key: $key")
        check("Host: http://tv.example.com:8080, Username: bob1, Password: Pa55-w.rd, API Key: $key")
        check("XTREAM URL\nhttp://tv.example.com:8080\nXTREAM USERNAME\nbob1\nXTREAM PASSWORD\nPa55-w.rd\nTMDB API KEY\n$key")
        check("Username bob1\nPassword Pa55-w.rd\nURL http://tv.example.com:8080\nTMDB $key")
        check("http://tv.example.com:8080\nbob1\nPa55-w.rd\n$key")
        check("xtreme codes\nhttp://tv.example.com:8080\nbob1\nPa55-w.rd\n\ntmdb\n$key")
        check("""{"xtream_url": "http:\/\/tv.example.com:8080", "xtream_username": "bob1", "xtream_password": "Pa55-w.rd", "tmdb_api_key": "$key"}""")
        check("""{"tmdb":"$key","iptv":{"server":"http://tv.example.com:8080","username":"bob1","password":"Pa55-w.rd"}}""")
        check("M3U: http://tv.example.com:8080/get.php?username=bob1&password=Pa55-w.rd&type=m3u_plus&output=ts\nTMDB key: $key")
        check("http://tv.example.com:8080/get.php?username=bob1&amp;password=Pa55-w.rd&amp;type=m3u_plus $key")
        check("Server: tv.example.com\nPort: 8080\nUser: bob1\nPassword: Pa55-w.rd\nTMDB API key - $key")
        check("\u2022 Portal: http://tv.example.com:8080\n\u2022 Login: \u201cbob1\u201d\n\u2022 Password: \u201cPa55-w.rd\u201d\n\u2022 The Movie DB API key: $key")
    }

    /** Details kept as JSON, in sections that can be turned off. */
    @Test fun integrations() {
        val body = """
          "version": 1,
          "integrations": {
            "iptv": {
              "enabled": true,
              "type": "xtream",
              "server": "http://tv.example.com",
              "username": "BOB1",
              "password": "secret"
            },
            "tmdb": {
              "enabled": true,
              "url": "https://api.themoviedb.org/3",
              "apiKey": "KEY"
            }
          }
        }""".replace("KEY", key)
        val whole = "{$body"
        for (text in listOf(whole, body, whole.replace(Regex("\\s+"), " "), whole.replace(Regex("\\s+"), ""), whole.replace("\n", "\r\n"), body.dropLast(1), "{$whole")) {
            check(text, "http://tv.example.com", "BOB1", "secret")
        }
        fun off(section: String) = SetupText.parse(whole.replace(Regex("(\"$section\": \\{\\s+\"enabled\": )true"), "$1false"))
        assertEquals(0 to key, off("iptv").let { it.sources.size to it.tmdbKey })
        assertEquals(1 to null, off("tmdb").let { it.sources.size to it.tmdbKey })
    }

    @Test fun keys() {
        val token = "eyJhbGciOiJIUzI1NiJ9.eyJhdWQiOiJ4In0.abc-DEF_123"
        assertEquals(token, SetupText.parse("API Read Access Token: $token").tmdbKey)
        check("Server: http://tv.example.com:8080\nUsername: $key\nPassword: Pa55-w.rd", user = key, tmdb = null)
        check("Server: http://tv.example.com:8080\nUsername: bob1\nPassword: Pa55-w.rd", tmdb = null)
    }

    @Test fun severalSources() {
        val d = SetupText.parse("Name: Main TV\nServer: http://a.example.com\nUsername: u1\nPassword: p1\nGuide: http://g.example.com/x.xml\n\nName: Backup\nServer: http://b.example.com\nUsername: u2\nPassword: p2\n\nPlaylist: http://c.example.com/list.m3u")
        assertEquals(listOf("Main TV", "Backup", "Live TV"), d.sources.map { it.name })
        assertEquals(listOf("u1", "u2", null), d.sources.map { it.username })
        assertEquals("http://g.example.com/x.xml", d.sources[0].epgUrl)
        assertEquals(PlaylistType.M3U, d.sources[2].type)
    }

    @Test fun nothingThere() {
        for (t in listOf("", "Just a video of my holiday", "Get a key at https://www.themoviedb.org/settings/api", "Server: http://tv.example.com:8080")) {
            val d = SetupText.parse(t)
            assertEquals(0, d.sources.size, t)
            assertNull(d.tmdbKey, t)
        }
    }
}
