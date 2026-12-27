package com.logan.shieldmedia.setup

import com.logan.shieldmedia.iptv.Playlist
import com.logan.shieldmedia.iptv.PlaylistType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder

/** What an "App Configurations" library holds: live TV sources and a TMDB key. */
data class SetupDetails(val sources: List<Playlist>, val tmdbKey: String?)

/**
 * Reads the details out of a video's description, which someone typed by hand. Takes labels in most
 * wordings ("Server: ...", "username = ...", "TMDB API key: ..."), on one line or several, with the
 * value beside or below its label; JSON; a whole get.php link; or just the address, username and
 * password in that order. samsung/src/setup.js is the same thing for the Samsung app.
 */
object SetupText {
    private const val SEP = """[\s_\-]*"""
    private const val PREFIX = """(?:(?:xtreme?|xtream|iptv|live${SEP}tv|codes?|my)$SEP)*"""

    /** Order matters: the first kind that matches a label wins. */
    private val KINDS = listOf(
        "tmdb" to """(?:(?:the$SEP)?(?:tmdb|movie$SEP(?:db|database))$SEP(?:v[34]$SEP)?(?:api$SEP)?(?:read${SEP}access${SEP}token|access${SEP}token|token|key)?|api$SEP(?:read${SEP}access${SEP}token|token|key))""",
        "epg" to """(?:(?:epg|xmltv|(?:tv$SEP)?guide)$SEP(?:url|link)?)""",
        "m3u" to """(?:m3u8?$SEP(?:playlist$SEP)?(?:url|link)?|playlist$SEP(?:url|link)?)""",
        "user" to """(?:user${SEP}name|user|login)""",
        "pass" to """(?:pass${SEP}word|pass|pw)""",
        "port" to """port""",
        "url" to """(?:(?:server|portal|host|panel)$SEP(?:url|address|name|link)?|url|dns|link|address|domain)""",
        "name" to """(?:(?:source|provider|playlist)?${SEP}name|provider)""",
    )

    // A label starts a line or follows a space or punctuation, so "http://host:80" isn't one. It's
    // followed by : or =, or it starts its line and the value comes after a space or on the next line.
    private val LABEL = KINDS.joinToString("|") { (_, p) -> "($p)" }.let { any ->
        Regex("""(?:(?<=^|[\s,;|\{(\["'])$PREFIX(?:$any)["']?[ \t]*[:=]|^[ \t]*[\-*•]?[ \t]*$PREFIX(?:$any)(?=[ \t]+\S+[ \t]*$|[ \t]*$))""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    }
    private val LINK = Regex("""https?://[^\s"'<>,;|]+""", RegexOption.IGNORE_CASE)
    private val TMDB_KEY = Regex("""(?<![\w./=\-])(?:[0-9a-f]{32}|eyJ[\w\-]+\.[\w\-]+\.[\w\-]+)(?![\w./\-])""", RegexOption.IGNORE_CASE)

    private class Draft {
        val at = HashMap<String, String>()
        operator fun get(kind: String) = at[kind]
    }

    fun parse(raw: String): SetupDetails {
        val typed = raw.replace("\r", "\n").replace("&amp;", "&").replace("\\/", "/").replace('\u00a0', ' ')
            .replace(Regex("[\u201c\u201d]"), "\"").replace(Regex("[\u2018\u2019]"), "'")
        val text = jsonLines(typed) ?: typed
        val labels = LABEL.findAll(text).toList()
        val drafts = mutableListOf(Draft())
        var tmdb: String? = null
        labels.forEachIndexed { i, m ->
            val group = (1..KINDS.size * 2).first { m.groups[it] != null }
            val kind = KINDS[(group - 1) % KINDS.size].first
            val rest = text.substring(m.range.last + 1, labels.getOrNull(i + 1)?.range?.first ?: text.length)
            val value = (if (kind == "name") rest.trim().lineSequence().first().trim() else rest.trim().split(Regex("\\s+")).first()).clean()
                .replace(Regex("""["'][}\]]+$"""), "") // the end of broken JSON
            if (value.isEmpty()) return@forEachIndexed
            if (kind == "tmdb") {
                tmdb = tmdb ?: value.takeIf { TMDB_KEY.matches(it) }
                return@forEachIndexed
            }
            // "Playlist: My TV" isn't an address.
            if ((kind == "url" || kind == "m3u") && (('.' !in value && "localhost" !in value) || "themoviedb" in value)) return@forEachIndexed
            // The same detail again means the next source has started.
            val address = kind == "url" || kind == "m3u"
            if (drafts.last()[kind] != null || (address && (drafts.last()["url"] ?: drafts.last()["m3u"]) != null)) drafts += Draft()
            drafts.last().at[kind] = value
        }
        // No label on the address: the first link that isn't TMDB's or the guide's.
        if (drafts.none { it["url"] != null || it["m3u"] != null }) {
            val link = LINK.findAll(text).firstOrNull { "themoviedb" !in it.value && drafts.none { d -> d["epg"] == it.value.clean() } }
            if (link != null) {
                val draft = drafts.first()
                draft.at["url"] = link.value.clean()
                if (draft["user"] == null && draft["pass"] == null) {
                    val after = text.substring(link.range.last + 1).split(Regex("[\\s,;|]+")).map { it.clean() }.filter { it.isNotEmpty() }
                    if (after.size >= 2) {
                        draft.at["user"] = after[0]
                        draft.at["pass"] = after[1]
                    }
                }
            }
        }
        val sources = drafts.mapNotNull(::source).distinctBy { Triple(it.type, it.url.lowercase(), it.username) }
        val taken = drafts.flatMap { listOfNotNull(it["user"], it["pass"]) }
        return SetupDetails(sources, tmdb ?: TMDB_KEY.findAll(text).map { it.value }.firstOrNull { it !in taken })
    }

    /**
     * JSON as "section name: value" lines, without the sections marked "enabled": false. Null when
     * it isn't JSON. A missing first brace, easily lost in copying, is put back.
     */
    private fun jsonLines(text: String): String? {
        val t = text.trim()
        if (t.firstOrNull() !in listOf('{', '[', '"')) return null
        val root = listOf(t, "{$t").firstNotNullOfOrNull { runCatching { Json.parseToJsonElement(it) }.getOrNull()?.takeIf { e -> e !is JsonPrimitive } } ?: return null
        val lines = mutableListOf<String>()
        fun walk(e: JsonElement, section: String, name: String) {
            when (e) {
                is JsonPrimitive -> lines += "$section $name: ${e.content}"
                is JsonArray -> e.forEach { walk(it, section, name) }
                is JsonObject -> if ((e["enabled"] as? JsonPrimitive)?.content != "false") e.forEach { (k, v) -> walk(v, name, k) }
            }
        }
        walk(root, "", "")
        return lines.joinToString("\n")
    }

    private fun source(d: Draft): Playlist? {
        val given = (d["url"] ?: d["m3u"])?.let { if (it.startsWith("http", ignoreCase = true)) it else "http://$it" } ?: return null
        val query = given.substringAfter('?', "").split('&').mapNotNull { p ->
            p.split('=', limit = 2).takeIf { it.size == 2 }?.let { (k, v) -> k.lowercase() to runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v) }
        }.toMap()
        val user = d["user"] ?: query["username"]
        val pass = d["pass"] ?: query["password"]
        val name = d["name"] ?: "Live TV"
        if (user != null && pass != null) {
            var base = given.substringBefore('?').replace(Regex("""/(?:get|player_api|xmltv|panel_api)\.php$""", RegexOption.IGNORE_CASE), "").trimEnd('/')
            val port = d["port"]?.takeIf { p -> p.all(Char::isDigit) }
            if (port != null && !Regex(""":\d+$""").containsMatchIn(base)) base += ":$port"
            return Playlist(name = name, type = PlaylistType.XTREAM, url = base, username = user, password = pass, epgUrl = d["epg"]?.takeIf { LINK.matches(it) })
        }
        // An address alone is only a source if it's a playlist.
        if (d["m3u"] == null && !Regex("""\.m3u8?(?:$|\?)""", RegexOption.IGNORE_CASE).containsMatchIn(given)) return null
        return Playlist(name = name, type = PlaylistType.M3U, url = given, epgUrl = d["epg"]?.takeIf { LINK.matches(it) })
    }

    /** Without the quotes and list punctuation around it. */
    private fun String.clean() = trim().trimEnd(',', ';', '|').trim('"', '\'', '<', '>', '`').trimEnd(',', ';')
}
