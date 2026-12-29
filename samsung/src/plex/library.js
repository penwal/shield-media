import { signal, uuid } from '../store.js';
import { sleep } from '../ui/dom.js';
import { SIMILAR_SEEDS, becauseSeeds, buildTaste, distinctBy, forYouRows, watchedOnes } from './foryou.js';
import { getJson, host, identity, request, session, withQuery } from './session.js';

// Read access to a Plex server's library: shared/plex/PlexLibrary.kt. Items are Plex's own JSON.

export const UPCOMING = 'upcoming:';
export const STREAM = { VIDEO: 1, AUDIO: 2, SUBTITLE: 3 };

const HALF_HOUR = 30 * 60000;
/** One answer per key for [ttl], shared by everyone who asks meanwhile; failures aren't kept. */
const kept = new Map();
function keep(key, ttl, make) {
  const hit = kept.get(key);
  if (hit && Date.now() - hit.at < ttl) return hit.value;
  const value = make();
  kept.set(key, { at: Date.now(), value });
  value.catch(() => kept.delete(key));
  return value;
}

const chunks = (list, n) => Array.from({ length: Math.ceil(list.length / n) }, (_, i) => list.slice(i * n, i * n + n));
const orEmpty = (p) => p.catch(() => []);
const isRt = (image) => (image || '').startsWith('rottentomatoes://');

/** Guids hidden with "Not interested" since the app started, so For You drops them at once. */
export const hiddenNow = signal(new Set());
/** New each time the app starts: For You is shuffled differently each run but stays put within one. */
const runSeed = Math.floor(Math.random() * 2 ** 31);
const hash = (s) => [...s].reduce((h, c) => (Math.imul(h, 31) + c.charCodeAt(0)) | 0, 0);

/** "App Configurations": a library whose video has live TV and TMDB details in its description (setup.js). */
const isSetupLibrary = (title) => /^app\s*config(uration)?s?$/i.test((title || '').trim());
const withoutSetup = (hub) => ({ ...hub, Metadata: (hub.Metadata || []).filter((m) => !isSetupLibrary(m.librarySectionTitle)) });

/** Everything a Plex screen needs, for one server and one profile. */
export class Plex {
  constructor(server) {
    this.server = server;
    this.key = `${server.id}|${hash(server.token + server.baseUrl)}`;
  }

  url(path, query) { return withQuery(this.server.baseUrl + path, query); }
  async get(path, query) { return (await getJson(this.url(path, query), { token: this.server.token })).MediaContainer || {}; }
  send(path, query, method = 'GET') { return request(this.url(path, query), { method, token: this.server.token }); }

  // ---- rows, libraries, titles ----

  /** The server's libraries, without the one that only holds this app's setup. */
  async sections() { return ((await this.get('/library/sections')).Directory || []).filter((s) => !isSetupLibrary(s.title)); }
  /** The descriptions in the setup library; null when this account can't see one. */
  async setupTexts() {
    const found = ((await this.get('/library/sections')).Directory || []).filter((s) => isSetupLibrary(s.title));
    if (!found.length) return null;
    const items = await Promise.all(found.map((s) => this.sectionItems(s.key, 0, 20)));
    return items.flatMap((x) => x.items).map((m) => [m.summary, m.tagline].filter(Boolean).join('\n')).filter((t) => t.trim());
  }
  async continueWatching() { return ((await this.get('/hubs/continueWatching', { count: 20 })).Hub || []).map(withoutSetup)[0] || null; }
  async sectionHubs(key) { return (await this.get(`/hubs/sections/${key}`, { count: 20 })).Hub || []; }

  async sectionItems(key, start, size, sort = 'titleSort', { genre = null, unwatched = false } = {}) {
    const c = await this.get(`/library/sections/${key}/all`, {
      sort, genre, unwatched: unwatched ? 1 : null, 'X-Plex-Container-Start': start, 'X-Plex-Container-Size': size,
    });
    return { items: c.Metadata || [], total: c.totalSize };
  }

  genres(key) { return keep(`${this.key}/genres/${key}`, HALF_HOUR, async () => (await this.get(`/library/sections/${key}/genre`)).Directory || []); }
  collections(key) { return keep(`${this.key}/collections/${key}`, HALF_HOUR, async () => (await this.get(`/library/sections/${key}/collections`)).Metadata || []); }
  async collectionItems(key) { return (await this.get(`/library/collections/${key}/children`)).Metadata || []; }

  async item(ratingKey) {
    const found = ((await this.get(`/library/metadata/${ratingKey}`, { includeImages: 1, includeMarkers: 1, includeGuids: 1 })).Metadata || [])[0];
    if (!found) throw new Error('This item is no longer on the server.');
    return found.type === 'show' || found.type === 'season' ? (await this.withShowScores([found]))[0] : found;
  }

  async children(ratingKey) { return (await this.get(`/library/metadata/${ratingKey}/children`, { includeImages: 1 })).Metadata || []; }
  async search(query) { return ((await this.get('/hubs/search', { query, limit: 20 })).Hub || []).map(withoutSetup).filter((h) => h.Metadata.length); }

  // ---- pictures, resized by the server ----

  image(path, width, height) {
    return path ? this.url('/photo/:/transcode', { width, height, minSize: 1, upscale: 1, url: path, 'X-Plex-Token': this.server.token }) : null;
  }
  poster(m) { return this.image(m.type === 'episode' ? m.grandparentThumb || m.parentThumb || m.thumb : m.thumb || m.parentThumb, 300, 450); }
  posterLarge(m) { return this.image(m.thumb, 800, 1200); }
  landscape(m) { return this.image(m.type === 'episode' ? m.thumb || m.grandparentArt : m.art || m.thumb, 520, 293); }
  backdrop(m) { return m ? this.image(m.type === 'episode' || m.type === 'season' ? m.grandparentArt || m.art : m.art, 1920, 1080) : null; }
  logo(m) {
    const logo = (m.Image || []).find((i) => i.type === 'clearLogo');
    return logo ? this.image(logo.url, 900, 360) : null;
  }

  // ---- Plex's online catalogue ----

  /** [guids]' entries in Plex's online metadata, by guid, 20 a request, kept while the app runs. */
  async online(guids) {
    const token = session.accountToken;
    const out = new Map();
    if (!token) return out;
    const wanted = [...new Set(guids.filter((g) => (g || '').startsWith('plex://')))];
    await Promise.all(chunks(wanted.filter((g) => !onlineCache.has(g)), 20).map(async (chunk) => {
      try {
        const found = await catalogue(`${host('metadata')}/library/metadata/${chunk.map((g) => g.split('/').pop()).join(',')}`, token);
        chunk.forEach((g) => onlineCache.set(g, found.find((m) => m.guid === g) || null));
      } catch (e) { /* offline: nothing known about these */ }
    }));
    wanted.forEach((g) => onlineCache.has(g) && out.set(g, onlineCache.get(g)));
    return out;
  }

  /** [items] that are major releases: a big budget or box office, or many IMDb votes. Unknown ones are kept. */
  async major(items) {
    const known = await this.online(items.map((m) => m.guid));
    return items.filter((m) => {
      if (!known.has(m.guid)) return true;
      const e = known.get(m.guid);
      return !!e && (e.revenue >= 50e6 || e.budget >= 40e6 || e.imdbRatingCount >= 50000);
    });
  }

  /** [items] with Rotten Tomatoes scores for TV: servers only have them for movies. */
  async withShowScores(items) {
    const showGuid = (m) => ({ show: m.guid, season: m.parentGuid, episode: m.grandparentGuid }[m.type]);
    const lacking = (m) => !isRt(m.ratingImage) && !isRt(m.audienceRatingImage);
    const known = await this.online(items.filter(lacking).map(showGuid));
    return items.map((m) => {
      const show = lacking(m) && known.get(showGuid(m));
      if (!show) return m;
      const critics = isRt(show.ratingImage) ? show.rating : null;
      const audience = isRt(show.audienceRatingImage) ? show.audienceRating : null;
      if (!critics && !audience) return m;
      return { ...m, rating: critics, ratingImage: critics && show.ratingImage, audienceRating: audience, audienceRatingImage: audience && show.audienceRatingImage };
    });
  }

  // ---- for you ----

  similar(ratingKey) {
    return keep(`${this.key}/similar/${ratingKey}`, HALF_HOUR,
      async () => (await this.get(`/library/metadata/${ratingKey}/similar`, { count: 40 })).Metadata || []).catch(() => []);
  }

  async similarOf(films) {
    return new Map(await Promise.all(films.map(async (m) => [m.ratingKey, await this.similar(m.ratingKey)])));
  }

  taste(movieKeys, suggestKeys) {
    return keep(`${this.key}/taste`, HALF_HOUR, async () => {
      // The latest watches, and the most watched (an old favourite may not be recent).
      const [history, unwatched] = await Promise.all([
        Promise.all(movieKeys.flatMap((key) => [['lastViewedAt:desc', 60], ['viewCount:desc', 30]]
          .map(([sort, n]) => orEmpty(this.sectionItems(key, 0, n, sort).then((p) => p.items.map((m) => [key, m])))))),
        Promise.all(suggestKeys.map((key) => orEmpty(this.sectionItems(key, 0, 5000, 'addedAt:desc', { unwatched: true }).then((p) => p.items)))),
      ]);
      const watched = history.flat();
      const films = watched.map((p) => p[1]);
      const replayable = new Set(watched.filter((p) => suggestKeys.includes(p[0])).map((p) => p[1].ratingKey));
      return buildTaste(films, replayable, unwatched.flat(), await this.similarOf(watchedOnes(films).slice(0, SIMILAR_SEEDS)));
    });
  }

  /** The For You rows for this profile; none until it has watched a few movies. */
  async forYou() {
    const movies = (await this.sections()).filter((s) => s.type === 'movie');
    const taste = await this.taste(movies.map((s) => s.key), movies.filter((s) => !isPremium(s.title)).map((s) => s.key));
    if (!taste) return [];
    return forYouRows(taste, await this.similarOf(becauseSeeds(taste)), runSeed ^ hash(this.server.id), session.notInterested());
  }

  /** Works For You out a few seconds after Home has loaded, so it's usually ready when it's opened. */
  prefetchForYou() {
    sleep(3000).then(() => this.forYou()).catch(() => {});
  }

  setNotInterested(item, hidden) {
    if (!item.guid) return;
    const now = new Set(hiddenNow.value);
    if (hidden) now.add(item.guid);
    else now.delete(item.guid);
    hiddenNow.value = now;
    session.setNotInterested(item.guid, hidden);
  }

  // ---- New & Coming Soon ----

  /**
   * Major-studio movies out in the last six weeks that the server doesn't have, and those coming
   * in the next month: the 15 nearest today, in date order.
   */
  async comingSoon() {
    const today = isoDay(new Date());
    const films = await keep('coming-soon', 6 * 3600000, majorFilmsAroundNow);
    const missing = (await Promise.all(films.map(async (m) => {
      if (m.originallyAvailableAt > today) return m;
      const has = await keep(`${this.key}/has/${m.guid}`, HALF_HOUR, async () => ((await this.get('/library/all', { type: 1, guid: m.guid })).size || 0) > 0).catch(() => false);
      return has ? null : m;
    }))).filter(Boolean);
    const away = (m) => Math.abs(Date.parse(m.originallyAvailableAt) - Date.parse(today));
    const nearest = missing.sort((a, b) => away(a) - away(b)).slice(0, 15);
    return (await withReleaseDates(nearest)).sort((a, b) => (a.originallyAvailableAt < b.originallyAvailableAt ? -1 : 1));
  }

  async upcomingItem(ratingKey) {
    const films = await keep('coming-soon', 6 * 3600000, majorFilmsAroundNow).catch(() => []);
    let film = films.find((m) => m.ratingKey === ratingKey);
    if (!film) {
      [film] = await catalogue(`${host('metadata')}/library/metadata/${ratingKey.slice(UPCOMING.length)}`, session.accountToken);
      if (!film) throw new Error('Plex has no details for this movie right now.');
      film = { ...film, ratingKey, studio: majorStudio(film) || film.studio };
    }
    return (await withReleaseDates([film]))[0];
  }

  // ---- playing ----

  /** Tells the server where playback is: Continue Watching, Now Playing, and watched at the end. */
  timeline(item, state, time, duration) {
    return this.send('/:/timeline', {
      ratingKey: item.ratingKey, key: `/library/metadata/${item.ratingKey}`, state, time: Math.round(Math.max(0, Math.min(time, duration))), duration: Math.round(duration), identifier: 'com.plexapp.plugins.library',
    }).catch(() => {});
  }

  /** Drops a title from Continue Watching and forgets where it was stopped, without changing whether it's watched. */
  /**
   * Asks the server to look for new and changed files in a library, like Plex's "Scan Library
   * Files". Returns a short line for the menu. Only the server's owner (and its admins) may scan.
   */
  async scanSection(key) {
    try {
      await this.send(`/library/sections/${key}/refresh`);
      return 'Scanning for new files';
    } catch (e) {
      if (e.code === 401 || e.code === 403) return 'Only the owner can scan';
      return e.code ? "Couldn't start a scan" : "Couldn't reach the server";
    }
  }

  async removeFromContinueWatching(item) {
    await this.send('/actions/removeFromContinueWatching', { ratingKey: item.ratingKey }, 'PUT').catch(() => {});
    if (!(item.viewOffset > 0)) return;
    await this.send(item.viewCount > 0 ? '/:/scrobble' : '/:/unscrobble', { key: item.ratingKey, identifier: 'com.plexapp.plugins.library' });
  }

  /** Next in its season, else the first of the following season. */
  async nextEpisode(ep) {
    const by = (list) => list.sort((a, b) => (a.index || 0) - (b.index || 0));
    if (!ep.parentRatingKey) return null;
    const next = by(await this.children(ep.parentRatingKey)).find((e) => e.index > (ep.index || 0));
    if (next || !ep.grandparentRatingKey) return next || null;
    const season = by(await this.children(ep.grandparentRatingKey)).find((s) => s.index > (ep.parentIndex || 0));
    return season ? by(await this.children(season.ratingKey))[0] || null : null;
  }

  directUrl(part) { return this.url(part.key, { 'X-Plex-Token': this.server.token }); }

  selectStreams(part, query) { return this.send(`/library/parts/${part.id}`, { ...query, allParts: 1 }, 'PUT'); }

  /**
   * Asks Plex to convert the item to HLS from [offsetMs]: for what this TV can't play (DTS and
   * TrueHD sound, Dolby Vision without an HDR10 layer, VC-1). The picture is copied as it is when
   * the TV can play it, unless [fullConvert]. [burn]: draw the chosen subtitles into the picture.
   */
  transcodeUrl(item, offsetMs, { sessionId, fullConvert = false, burn = false }) {
    const video = fullConvert ? 'h264' : 'h264,hevc';
    return this.url('/video/:/transcode/universal/start.m3u8', {
      path: `/library/metadata/${item.ratingKey}`,
      mediaIndex: 0, partIndex: 0, protocol: 'hls', offset: Math.floor(offsetMs / 1000), fastSeek: 1,
      directPlay: 0, directStream: fullConvert ? 0 : 1, directStreamAudio: 1,
      videoQuality: 100, maxVideoBitrate: fullConvert ? 20000 : 200000, videoResolution: fullConvert ? '1920x1080' : '3840x2160',
      subtitles: burn ? 'burn' : 'none', subtitleSize: 100,
      session: sessionId, 'X-Plex-Session-Identifier': sessionId, 'X-Plex-Token': this.server.token,
      'X-Plex-Client-Profile-Extra': `add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts&videoCodec=${video}&audioCodec=ac3,eac3,aac,mp3&replace=true)`
        + '+add-limitation(scope=videoAudioCodec&scopeName=*&type=upperBound&name=audio.channels&value=6)',
      ...identity(),
    });
  }

  stopTranscode(sessionId) { return this.send('/video/:/transcode/universal/stop', { session: sessionId }).catch(() => {}); }

  /** A subtitle track kept beside the file, as SRT text. */
  subtitle(stream) { return request(this.url(stream.key, { format: 'srt', encoding: 'utf-8' }), { token: this.server.token }); }

  /**
   * How fast media comes from the server, in Mbps: reads a real movie file for up to 8 seconds,
   * leaving out the first megabyte.
   */
  async speedTest() {
    const movies = (await this.sections()).filter((s) => s.type === 'movie');
    let part = null;
    for (const s of movies) {
      const { items } = await this.sectionItems(s.key, 0, 20, 'addedAt:desc');
      part = part || items.map(partOf).find((p) => p && p.size > 300e6);
    }
    if (!part) throw new Error("There's no large movie file on this server to test with.");
    const stop = new AbortController();
    try {
      const r = await fetch(this.directUrl(part), { signal: stop.signal });
      if (!r.ok) throw new Error(`HTTP ${r.status}`);
      const reader = r.body.getReader();
      let warm = 0;
      let start = 0;
      let total = 0;
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        if (!start) {
          warm += value.length;
          if (warm >= 1e6) start = performance.now();
          continue;
        }
        total += value.length;
        if (total >= 600e6 || performance.now() - start >= 8000) break;
      }
      if (!total) throw new Error('The test file was too small to measure.');
      const mbps = (total * 8) / 1e6 / ((performance.now() - start) / 1000);
      session.rememberSpeed(this.server, mbps);
      return mbps;
    } finally {
      stop.abort();
    }
  }
}

const onlineCache = new Map();

export const mediaOf = (item) => (item.Media || [])[0] || null;
export const partOf = (item) => ((mediaOf(item) || {}).Part || [])[0] || null;
export const streamsOf = (item, type) => ((partOf(item) || {}).Stream || []).filter((s) => s.streamType === type);

/** Blu-Ray and remux libraries have their own room, and stay out of Home. */
export const isPremium = (title) => /blu-?\s?ray|remux/i.test(title || '');

/** Entries from Plex's online catalogue. */
async function catalogue(url, token) {
  return ((await getJson(url, { token })).MediaContainer || {}).Metadata || [];
}

export const isoDay = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;

const MAJOR = ['walt disney', 'disney animation', 'marvel studios', 'lucasfilm', 'pixar', '20th century', 'searchlight pictures',
  'warner bros', 'new line cinema', 'dc studios', 'legendary pictures', 'universal pictures', 'illumination', 'dreamworks animation',
  'focus features', 'amblin', 'blumhouse', 'columbia pictures', 'sony pictures', 'tristar', 'screen gems', 'paramount pictures',
  'paramount animation', 'nickelodeon movies', 'lionsgate', 'summit entertainment', 'metro-goldwyn-mayer', 'amazon mgm', 'united artists'];
const NOT_THEATRICAL = ['warner bros. animation', 'home entertainment', 'television'];
const majorStudio = (m) => [...(m.Studio || []).map((s) => s.tag), m.studio].filter(Boolean).find((name) => {
  const n = name.toLowerCase();
  return MAJOR.some((x) => n.includes(x)) && !NOT_THEATRICAL.some((x) => n.includes(x));
});

/** From Plex's Coming Soon, anticipated and most-watchlisted lists, this year's best, and its trailers. */
async function majorFilmsAroundNow() {
  const token = session.accountToken;
  if (!token) return [];
  const now = new Date();
  const from = isoDay(new Date(now.getTime() - 42 * 86400000));
  const until = isoDay(new Date(now.getFullYear(), now.getMonth() + 1, now.getDate()));
  const hubs = [['coming-soon', 100], ['highly-anticipated-movies', 60], ['top_watchlisted', 100], [`best-movies-of-${now.getFullYear()}`, 100],
    ['recently-released-family', 100], ['trending-plex', 100], ['blockbuster-trailers', 60], ['trending-trailers', 60], ['recently-released-trailers', 100]];
  const listed = (await Promise.all(hubs.map(([name, size]) => orEmpty(
    catalogue(withQuery(`${host('discover')}/hubs/sections/home/${name}`, { 'X-Plex-Container-Start': 0, 'X-Plex-Container-Size': size }), token),
  )))).flat();
  // A trailer stands for its film (primaryGuid plex://movie/<its ratingKey>).
  const keys = [...new Set(listed.map((m) => (m.type === 'movie' ? m.ratingKey
    : m.type === 'clip' && /^plex:\/\/movie\//.test(m.primaryGuid || '') ? m.primaryGuid.split('/').pop() : null)).filter(Boolean))];
  // The lists only name a film's main production company; the full entries name them all.
  const full = (await Promise.all(chunks(keys, 20).map((c) => orEmpty(catalogue(`${host('metadata')}/library/metadata/${c.join(',')}`, token))))).flat();
  const films = distinctBy(full.filter((m) => m.type === 'movie' && m.originallyAvailableAt >= from && m.originallyAvailableAt < until), (m) => m.ratingKey)
    .map((m) => ({ ...m, ratingKey: UPCOMING + m.ratingKey, studio: majorStudio(m) })).filter((m) => m.studio);
  if (!films.length) throw new Error('nothing found'); // so it's asked again next time
  return films.sort((a, b) => (a.originallyAvailableAt < b.originallyAvailableAt ? -1 : 1));
}

/** A TMDB call, with either kind of key: the short API key, or the long read access token. */
export function tmdb(path, key, query = {}) {
  const token = key.startsWith('eyJ');
  return getJson(withQuery(`${host('tmdb')}/3/${path}`, { api_key: token ? null : key, ...query }), { plex: false, headers: token ? { Authorization: `Bearer ${key}` } : {} });
}

export const checkTmdbKey = (key) => tmdb('configuration', key.trim()).then(() => true, () => false);

/** TMDB's US theatrical, digital and Blu-ray dates, once a key is set in Settings. */
async function withReleaseDates(items) {
  const key = session.tmdbKey;
  if (!key) return items;
  return Promise.all(items.map(async (m) => {
    const id = ((m.Guid || []).find((g) => g.id.startsWith('tmdb://')) || { id: '' }).id.slice(7);
    if (!id) return m;
    try {
      const found = await keep(`tmdb/${id}`, 12 * 3600000, () => tmdb(`movie/${id}/release_dates`, key));
      const us = ((found.results || []).find((r) => r.iso_3166_1 === 'US') || {}).release_dates || [];
      // 2 limited theatrical, 3 theatrical, 4 digital, 5 physical.
      const first = (type) => us.filter((d) => d.type === type).map((d) => d.release_date.slice(0, 10)).sort()[0] || null;
      return { ...m, originallyAvailableAt: first(3) || first(2) || m.originallyAvailableAt, digital: first(4), physical: first(5), datesKnown: true };
    } catch (e) {
      return m;
    }
  }));
}

export const newSessionId = uuid;
