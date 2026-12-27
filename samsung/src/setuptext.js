// Reads live TV logins and a TMDB key out of text someone typed by hand: shared/setup/SetupText.kt,
// which explains the wordings it takes. Nothing here needs a browser, so test/setup.test.mjs can run it.

const SEP = '[\\s_\\-]*';
const PREFIX = `(?:(?:xtreme?|xtream|iptv|live${SEP}tv|codes?|my)${SEP})*`;
/** Order matters: the first kind that matches a label wins. */
const KINDS = [
  ['tmdb', `(?:(?:the${SEP})?(?:tmdb|movie${SEP}(?:db|database))${SEP}(?:v[34]${SEP})?(?:api${SEP})?(?:read${SEP}access${SEP}token|access${SEP}token|token|key)?|api${SEP}(?:read${SEP}access${SEP}token|token|key))`],
  ['epg', `(?:(?:epg|xmltv|(?:tv${SEP})?guide)${SEP}(?:url|link)?)`],
  ['m3u', `(?:m3u8?${SEP}(?:playlist${SEP})?(?:url|link)?|playlist${SEP}(?:url|link)?)`],
  ['user', `(?:user${SEP}name|user|login)`],
  ['pass', `(?:pass${SEP}word|pass|pw)`],
  ['port', 'port'],
  ['url', `(?:(?:server|portal|host|panel)${SEP}(?:url|address|name|link)?|url|dns|link|address|domain)`],
  ['name', `(?:(?:source|provider|playlist)?${SEP}name|provider)`],
];
const ANY = KINDS.map(([, p]) => `(${p})`).join('|');
// A label starts a line or follows a space or punctuation, so "http://host:80" isn't one. It's
// followed by : or =, or it starts its line and the value comes after a space or on the next line.
const LABEL = `(?:(?<=^|[\\s,;|{(\\["'])${PREFIX}(?:${ANY})["']?[ \\t]*[:=]|^[ \\t]*[-*•]?[ \\t]*${PREFIX}(?:${ANY})(?=[ \\t]+\\S+[ \\t]*$|[ \\t]*$))`;
const LINK = 'https?://[^\\s"\'<>,;|]+';
const TMDB_KEY = '(?<![\\w./=-])(?:[0-9a-f]{32}|eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+)(?![\\w./-])';
const all = (pattern, text, flags = 'gi') => [...text.matchAll(new RegExp(pattern, flags))];
const whole = (pattern, text) => new RegExp(`^(?:${pattern})$`, 'i').test(text);
/** Without the quotes and list punctuation around it. */
const clean = (s) => s.trim().replace(/[,;|]+$/, '').replace(/^["'<>`]+|["'<>`]+$/g, '').replace(/[,;]+$/, '');

/** {sources, tmdbKey} from text someone typed by hand. */
export function parseSetup(raw) {
  const typed = raw.replace(/\r/g, '\n').replace(/&amp;/g, '&').replace(/\\\//g, '/').replace(/\u00a0/g, ' ').replace(/[\u201c\u201d]/g, '"').replace(/[\u2018\u2019]/g, "'");
  const text = jsonLines(typed) || typed;
  const labels = all(LABEL, text, 'gim');
  const drafts = [{}];
  let tmdbKey = null;
  labels.forEach((m, i) => {
    const kind = KINDS[(m.slice(1).findIndex((g) => g !== undefined)) % KINDS.length][0];
    const rest = text.slice(m.index + m[0].length, labels[i + 1] ? labels[i + 1].index : text.length).trim();
    const value = clean(rest.split(kind === 'name' ? '\n' : /\s+/)[0]).replace(/["'][}\]]+$/, ''); // that's the end of broken JSON
    if (!value) return;
    if (kind === 'tmdb') {
      if (!tmdbKey && whole(TMDB_KEY, value)) tmdbKey = value;
      return;
    }
    // "Playlist: My TV" isn't an address.
    if ((kind === 'url' || kind === 'm3u') && ((!value.includes('.') && !value.includes('localhost')) || value.includes('themoviedb'))) return;
    // The same detail again means the next source has started.
    const last = drafts[drafts.length - 1];
    if (last[kind] || ((kind === 'url' || kind === 'm3u') && (last.url || last.m3u))) drafts.push({});
    drafts[drafts.length - 1][kind] = value;
  });
  // No label on the address: the first link that isn't TMDB's or the guide's.
  if (!drafts.some((d) => d.url || d.m3u)) {
    const link = all(LINK, text).find((m) => !m[0].includes('themoviedb') && !drafts.some((d) => d.epg === clean(m[0])));
    if (link) {
      const [d] = drafts;
      d.url = clean(link[0]);
      if (!d.user && !d.pass) {
        const after = text.slice(link.index + link[0].length).split(/[\s,;|]+/).map(clean).filter(Boolean);
        if (after.length >= 2) [d.user, d.pass] = after;
      }
    }
  }
  const sources = drafts.map(toSource).filter(Boolean).filter((s, i, list) => list.findIndex((o) => identity(o) === identity(s)) === i);
  const taken = drafts.flatMap((d) => [d.user, d.pass]);
  return { sources, tmdbKey: tmdbKey || all(TMDB_KEY, text).map((m) => m[0]).find((k) => !taken.includes(k)) || null };
}

/**
 * JSON as "section name: value" lines, without the sections marked "enabled": false. Null when it
 * isn't JSON. A missing first brace, easily lost in copying, is put back.
 */
function jsonLines(text) {
  const t = text.trim();
  if (!/^[{["]/.test(t)) return null;
  let root = null;
  for (const s of [t, `{${t}`]) {
    try {
      root = root || JSON.parse(s);
    } catch (e) { /* not this way */ }
  }
  if (!root || typeof root !== 'object') return null;
  const lines = [];
  const walk = (e, section, name) => {
    if (Array.isArray(e)) e.forEach((x) => walk(x, section, name));
    else if (e && typeof e === 'object') {
      if (String(e.enabled) !== 'false') Object.entries(e).forEach(([k, v]) => walk(v, name, k));
    } else lines.push(`${section} ${name}: ${e}`);
  };
  walk(root, '', '');
  return lines.join('\n');
}

function toSource(d) {
  let given = d.url || d.m3u;
  if (!given) return null;
  if (!/^http/i.test(given)) given = `http://${given}`;
  const query = new URLSearchParams(given.split('?').slice(1).join('?'));
  const username = d.user || query.get('username');
  const password = d.pass || query.get('password');
  const name = d.name || 'Live TV';
  const epgUrl = d.epg && whole(LINK, d.epg) ? d.epg : null;
  if (username && password) {
    let url = given.split('?')[0].replace(/\/(?:get|player_api|xmltv|panel_api)\.php$/i, '').replace(/\/+$/, '');
    if (/^\d+$/.test(d.port || '') && !/:\d+$/.test(url)) url += `:${d.port}`;
    return { name, type: 'xtream', url, username, password, epgUrl };
  }
  // An address alone is only a source if it's a playlist.
  return d.m3u || /\.m3u8?(?:$|\?)/i.test(given) ? { name, type: 'm3u', url: given, epgUrl } : null;
}

export const identity = (s) => `${s.type}|${s.url.replace(/\/+$/, '').toLowerCase()}|${s.type === 'xtream' ? s.username : ''}`;
