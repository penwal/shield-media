// Reading channels from a source: shared/iptv/XtreamClient.kt and Parsers.kt. A channel:
//   {key, name, number, group, logo, epgId, catchupDays, url}; key stays the same when it's refreshed.

export class IptvError extends Error {}

const MAYBE_BLOCKED = 'This internet connection may be blocking it.';

export async function fetchFrom(url, timeout = 60000) {
  const go = async () => {
    const stop = new AbortController();
    const timer = setTimeout(() => stop.abort(), timeout);
    try {
      return await fetch(url, { signal: stop.signal });
    } finally {
      clearTimeout(timer);
    }
  };
  // Panels drop connections often; one quick retry hides most of it.
  const r = await go().catch(() => new Promise((ok) => { setTimeout(ok, 500); }).then(go)).catch(() => {
    throw new IptvError(`Couldn't reach ${hostOf(url)}. ${MAYBE_BLOCKED}`);
  });
  if (!r.ok) throw new IptvError(`HTTP ${r.status} from ${hostOf(url)}${[403, 407, 451, 511].includes(r.status) ? `. ${MAYBE_BLOCKED}` : ''}`);
  return r;
}

const hostOf = (url) => {
  try {
    return new URL(url).host;
  } catch (e) {
    throw new IptvError("That address isn't right. It should look like http://example.com:8080");
  }
};

/** Xtream Codes "player_api". Panels disagree on types (numbers arrive as text, numbers or null). */
export class Xtream {
  constructor(playlist) {
    this.base = playlist.url.replace(/\/+$/, '');
    this.user = playlist.username || '';
    this.pass = playlist.password || '';
  }

  async api(query = {}) {
    const q = { username: this.user, password: this.pass, ...query };
    const url = `${this.base}/player_api.php?${Object.entries(q).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&')}`;
    return lenientJson(await (await fetchFrom(url)).text());
  }

  /** Logs in: {timezone, formats}. */
  async login() {
    const info = await this.api();
    const u = info && info.user_info;
    if (!u) throw new IptvError("This doesn't look like an Xtream Codes server.");
    if (String(u.auth) !== '1') throw new IptvError('Wrong username or password.');
    if (u.status && String(u.status).toLowerCase() !== 'active') throw new IptvError(`Account status: ${u.status}`);
    return { timezone: info.server_info && info.server_info.timezone, formats: (u.allowed_output_formats || []).map(String) };
  }

  async channels() {
    const groups = new Map(list(await this.api({ action: 'get_live_categories' })).map((c) => [String(c.category_id), c.category_name || 'Uncategorized']));
    return list(await this.api({ action: 'get_live_streams' })).filter((s) => s && s.stream_id != null).map((s) => ({
      key: String(s.stream_id),
      name: String(s.name || '').trim() || `Channel ${s.stream_id}`,
      number: parseInt(s.num, 10) || null,
      group: groups.get(String(s.category_id)) || 'Uncategorized',
      logo: s.stream_icon || null,
      epgId: s.epg_channel_id || null,
      catchupDays: String(s.tv_archive) === '1' ? parseInt(s.tv_archive_duration, 10) || 0 : 0,
    }));
  }

  /** One channel's guide. */
  async programs(key) {
    const read = (data) => list((data && data.epg_listings) || []).map((p) => ({
      start: Number(p.start_timestamp) * 1000, stop: Number(p.stop_timestamp || p.end_timestamp) * 1000, title: fromBase64(p.title), desc: fromBase64(p.description),
    })).filter((p) => p.start && p.stop > p.start);
    const all = read(await this.api({ action: 'get_simple_data_table', stream_id: key }));
    const found = all.length ? all : read(await this.api({ action: 'get_short_epg', stream_id: key, limit: 40 }));
    return found.sort((a, b) => a.start - b.start).filter((p, i, l) => !i || p.start >= l[i - 1].stop - 60000);
  }

  streamUrl(key, ext) { return `${this.base}/live/${this.user}/${this.pass}/${key}.${ext}`; }
  guideUrl() { return `${this.base}/xmltv.php?username=${encodeURIComponent(this.user)}&password=${encodeURIComponent(this.pass)}`; }

  /** A past programme from the provider's archive; its times are in the server's own zone. */
  archiveUrl(key, program, timezone) {
    let at;
    try {
      at = new Date(program.start).toLocaleString('sv-SE', { timeZone: timezone || 'UTC' });
    } catch (e) {
      at = new Date(program.start).toLocaleString('sv-SE', { timeZone: 'UTC' });
    }
    const minutes = Math.max(1, Math.ceil((program.stop - program.start) / 60000));
    return `${this.base}/timeshift/${this.user}/${this.pass}/${minutes}/${at.slice(0, 10)}:${at.slice(11, 16).replace(':', '-')}/${key}.ts`;
  }
}

const list = (x) => (Array.isArray(x) ? x : x && typeof x === 'object' ? Object.values(x) : []);

function fromBase64(s) {
  if (!s) return '';
  try {
    return new TextDecoder().decode(Uint8Array.from(atob(s), (c) => c.charCodeAt(0))).trim();
  } catch (e) {
    return String(s);
  }
}

/** Some panels close the connection before the end of a list arrives: keep every complete entry. */
export function lenientJson(body) {
  try {
    return JSON.parse(body);
  } catch (e) {
    const t = body.trim();
    const end = t.lastIndexOf('}');
    if (t[0] === '[') {
      try {
        return JSON.parse(end < 0 ? '[]' : `${t.slice(0, end + 1)}]`);
      } catch (e2) { /* fall through */ }
    }
    throw new IptvError('The server sent an unexpected response.');
  }
}

/** {channels, guideUrl} from an M3U playlist. */
export function parseM3u(body) {
  const channels = [];
  let guideUrl = null;
  let info = null;
  let name = '';
  let group = null;
  const attrs = (line) => Object.fromEntries([...line.matchAll(/([\w-]+)="([^"]*)"/g)].map((m) => [m[1].toLowerCase(), m[2]]));
  for (const raw of body.split('\n')) {
    const line = raw.trim();
    if (!line) continue;
    if (line.startsWith('#EXTM3U')) {
      const a = attrs(line);
      guideUrl = ((a['url-tvg'] || a['x-tvg-url'] || '').split(',')[0] || '').trim() || null;
    } else if (line.startsWith('#EXTINF')) {
      info = attrs(line);
      // The name follows the first comma that isn't inside a quoted value.
      const bare = line.replace(/"[^"]*"/g, (q) => '_'.repeat(q.length));
      name = bare.includes(',') ? line.slice(bare.indexOf(',') + 1).trim() : '';
      group = null;
    } else if (line.startsWith('#EXTGRP:')) group = line.slice(8).trim();
    else if (!line.startsWith('#') && info) {
      channels.push({
        key: line,
        url: line,
        name: name || info['tvg-name'] || `Channel ${channels.length + 1}`,
        number: parseInt(info['tvg-chno'], 10) || null,
        group: ((info['group-title'] || group || '').split(';')[0] || '').trim() || 'Uncategorized',
        logo: info['tvg-logo'] || null,
        epgId: info['tvg-id'] || null,
        catchupDays: parseInt(info['catchup-days'] || info['tvg-rec'], 10) || 0,
      });
      info = null;
    }
  }
  return { channels, guideUrl };
}
