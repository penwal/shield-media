import { tmdb } from '../plex/library.js';
import { session } from '../plex/session.js';
import { signal } from '../store.js';
import { fetchFrom } from './sources.js';
import { saved } from './repository.js';

// Pictures for what's on. IPTV guides have none, so they come from a free public guide, matched by
// title; the channel's own guide still says what's on and when. 24/7 channels are matched by the
// show in their name, and looked up on TMDB if there's a key in Settings.

const URL = 'https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz';
const FRESH_MS = 24 * 3600000;
const RETRY_MS = 3600000;
const KEEP = 40000;

/** Runs on its own as a worker: nothing outside it can be used. In: {chunk}, {end}. Out: {found: [[title, url, kinds, channel]]}. */
function artWorker(scope) {
  const text = new TextDecoder();
  const found = new Map();
  let buffer = '';
  let sink;
  let chain = Promise.resolve();
  const plain = (s) => s.replace(/&#(\d+);/g, (a, n) => String.fromCodePoint(Number(n))).replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&');
  const take = (bytes) => {
    buffer += text.decode(bytes, { stream: true });
    let pos = 0;
    for (let end = buffer.indexOf('</programme>'); end >= 0; end = buffer.indexOf('</programme>', pos)) {
      const xml = buffer.slice(pos, end);
      pos = end + 12;
      const title = /<title\b[^>]*>([^<]*)</.exec(xml);
      const icon = /<icon\b[^>]*\bsrc="(http[^"]+)"/.exec(xml);
      if (!title || !icon) continue;
      // Different shows share names, so one with another picture is also kept for its own channel.
      const first = found.get(title[1]);
      if (first && first[1] === icon[1]) continue;
      const channel = (/<programme\b[^>]*\bchannel="([^"]+)"/.exec(xml) || [])[1] || '';
      const key = first ? `${title[1]}\n${channel}` : title[1];
      if (found.has(key)) continue;
      const kinds = (xml.match(/<category\b[^>]*>[^<]*/g) || []).map((c) => c.slice(c.indexOf('>') + 1).toLowerCase());
      const adult = kinds.includes('adults only') || kinds.includes('erotic');
      found.set(key, [title[1], icon[1], (kinds.some((k) => k.includes('sport')) ? 's' : '') + (kinds.includes('movie') && !adult ? 'm' : '') + (kinds.includes('news') ? 'n' : ''), channel]);
    }
    buffer = buffer.slice(pos);
  };
  const first = (chunk) => {
    const b = new Uint8Array(chunk);
    if (b[0] !== 0x1f || b[1] !== 0x8b) return { write: (c) => take(new Uint8Array(c)), close: () => {} };
    const gz = new scope.DecompressionStream('gzip');
    const writer = gz.writable.getWriter();
    const reader = gz.readable.getReader();
    const done = (async () => {
      for (;;) {
        const r = await reader.read();
        if (r.done) return;
        take(r.value);
      }
    })().catch(() => {}); // cut off early: keep what there is
    return { write: (c) => writer.write(new Uint8Array(c)), close: async () => { writer.close().catch(() => {}); await done; } };
  };
  scope.onmessage = ({ data }) => {
    chain = chain.then(async () => {
      if (data.chunk) {
        sink = sink || first(data.chunk);
        await sink.write(data.chunk);
        scope.postMessage({ ok: true });
      } else if (data.end) {
        if (sink) await sink.close();
        scope.postMessage({ found: [...found.values()].map(([t, u, k, c]) => [plain(t), plain(u), k, c]) });
      }
    }).catch(() => scope.postMessage({ ok: true }));
  };
}

/** Titles that say nothing about the show. */
const GENERIC = new Set(['', 'news', 'movie', 'movies', 'show', 'sports', 'tba', 'tobeannounced', 'paidprogramming', 'paidprogram', 'paidprogrammin', 'infomercial', 'signoff', 'offair', 'localprogramming',
  'localprograms', 'programming', 'regularprogramming', 'noinformation', 'noinformationavailable', 'noprogram', 'specialprogramming', 'music', 'variousprograms', 'shopping', 'teleshopping']);

/** Two guides rarely write a title the same way: "Live: The Herd" and "The Herd ᴺᵉʷ". */
export const titleKey = (title) => String(title || '').replace(/[ᴬ-ᵿʰ-˿ⁱⁿ]+/g, ' ').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()
  .replace(/^\s*(live|new|premiere)\s*[:!-]\s*/, '').replace(/\s*[([](live|new|repeat|r|hd|\d{4})[)\]]\s*$/, '').replace(/&/g, 'and').replace(/^\s*the\s+/, '').replace(/[^\p{L}\p{N}]/gu, '');

/** The show a 24/7 channel plays, from its name: "USA 24/7: Harbor Street HD" -> "Harbor Street". */
export const showName = (name) => niceName(name.replace(/\b24\s*[/x-]?\s*7\b/gi, ' ').replace(/[([][^)\]]*[)\]]/g, ' ').replace(/\b(s\d+|season \d+|channel \d+)\b.*$/i, ' '));

/** "USA: ESPN FHD" -> "ESPN". */
export const niceName = (name) => name.replace(/^\s*(usa|us)\b\s*[:|\-–]*\s*/i, '').replace(/\b(u?hd|fhd|lhd|sd|4k|hevc|h265|raw|1080p|720p)\b/gi, ' ').replace(/^[\s:|*\-–]+|[\s:|*\-–]+$/g, '').replace(/\s+/g, ' ').trim() || name;

/** A channel's network, for matching: "USA: TNT East HD" is "tnt". */
export const network = (name) => niceName(name).toLowerCase().replace(/&/g, '').replace(/\b(east|west|channel|network|tv|the)\b(?!$)|\b(east|west|channel|network|tv)$/g, '').replace(/[^a-z0-9]/g, '');
/** The same from the picture guide's channel id: "TNT.East.us2". */
const networkOf = (id) => network(id.replace(/\.[^.]*$/, '').replace(/\./g, ' ').replace(/[([][^)\]]*[)\]]/g, ' '));

export const art = {
  /** Changes when there are more pictures. */
  changed: signal(0),
  map: new Map(),
  asked: new Map(),

  /** Reads the saved pictures, then fetches today's in the background. Cheap to call again. */
  async load() {
    if (this.loading) return;
    this.loading = true;
    try {
      if (!this.at) {
        const had = await saved('readonly', (s) => s.get('art')).catch(() => null);
        if (had) this.map = new Map(had.list);
        this.at = (had && had.at) || 0;
        if (had) this.changed.value += 1;
      }
      // Pictures saved before movies and news were marked are fetched again.
      const marked = [...this.map.values()].some((e) => e[1].includes('m'));
      if ((marked && Date.now() - this.at < FRESH_MS) || Date.now() - (this.tried || 0) < RETRY_MS) return;
      this.tried = Date.now();
      const found = await this.fetch();
      if (!found.length) return;
      // Today's go last, so the oldest are the ones dropped.
      const fresh = new Map();
      for (const [title, url, kind, channel] of found) {
        const key = titleKey(title);
        if (GENERIC.has(key)) continue;
        const first = fresh.get(key);
        if (!first) fresh.set(key, [url, kind]);
        const net = (!first || first[0] !== url) && networkOf(channel);
        if (net && !fresh.has(`${key}@${net}`)) fresh.set(`${key}@${net}`, [url, kind]);
      }
      for (const [key, entry] of fresh) {
        this.map.delete(key);
        this.map.set(key, entry);
      }
      const list = [...this.map].slice(-KEEP);
      this.map = new Map(list);
      this.at = Date.now();
      await saved('readwrite', (s) => s.put({ at: this.at, list }, 'art')).catch(() => {});
      this.changed.value += 1;
    } catch (e) { /* no pictures today; logos do */ } finally {
      this.loading = false;
    }
  },

  async fetch() {
    const worker = new Worker(window.URL.createObjectURL(new Blob([`(${artWorker})(self)`], { type: 'text/javascript' })));
    const answer = () => new Promise((resolve) => { worker.onmessage = ({ data }) => resolve(data); });
    try {
      const reader = (await fetchFrom((window.TEST_HOSTS && `${window.TEST_HOSTS.tv}/art.xml.gz`) || URL)).body.getReader();
      for (;;) {
        const { done, value } = await reader.read().catch(() => ({ done: true }));
        if (done) break;
        const copy = value.slice().buffer;
        const next = answer();
        worker.postMessage({ chunk: copy }, [copy]);
        await next; // one piece at a time, so it doesn't pile up in memory
      }
      const last = answer();
      worker.postMessage({ end: true });
      return (await last).found || [];
    } finally {
      worker.terminate();
    }
  },

  entry(title, channel) {
    if (!title) return null;
    const key = titleKey(title);
    return (channel && this.map.get(`${key}@${network(channel.name)}`)) || this.map.get(key) || null;
  },
  /** A picture for a programme's title, or null; the one shown on [channel]'s network if several shows have that title. */
  of(title, channel) {
    const e = this.entry(title, channel);
    return e ? e[0] : null;
  },
  is(kind, title, channel) {
    const e = this.entry(title, channel);
    return !!e && e[1].includes(kind);
  },
  isSport(title, channel) { return this.is('s', title, channel); },
  isMovie(title, channel) { return this.is('m', title, channel); },
  isNews(title, channel) { return this.is('n', title, channel); },

  /** The same without looking anything up; "Harbor Street 4" is the fourth channel of Harbor Street. */
  known(channel) {
    const name = showName(channel.name);
    return this.of(name) || this.of(name.replace(/\s+\d{1,2}$/, ''));
  },

  /** A picture for a 24/7 channel's show, or null; one that has to be looked up arrives with [changed]. */
  ofShow(channel) {
    const name = showName(channel.name);
    const had = this.known(channel) || this.asked.get(name);
    if (had || !session.tmdbKey || this.asked.has(name)) return had || null;
    this.asked.set(name, null);
    this.queue = (this.queue || Promise.resolve()).then(async () => {
      const r = await tmdb('search/multi', session.tmdbKey, { query: name }).catch(() => null);
      const hit = r && (r.results || []).find((x) => x.backdrop_path);
      if (!hit) return;
      this.asked.set(name, `https://image.tmdb.org/t/p/w780${hit.backdrop_path}`);
      this.changed.value += 1;
    });
    return null;
  },
};
