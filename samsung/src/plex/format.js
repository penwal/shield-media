// How titles are described: the bottom half of plex/ui/PlexEnv.kt.
import { STREAM, UPCOMING, isoDay, mediaOf, streamsOf } from './library.js';

const DOT = '  ·  ';
const list = (...x) => x.flat().filter((v) => v !== null && v !== undefined && v !== '' && v !== false);

export const isUpcoming = (m) => (m.ratingKey || '').startsWith(UPCOMING);
export const isWatched = (m) => (m.leafCount != null ? (m.viewedLeafCount || 0) >= m.leafCount : m.viewCount > 0);
export const unwatchedCount = (m) => (m.leafCount != null ? Math.max(0, m.leafCount - (m.viewedLeafCount || 0)) : 0) || null;
export const progress = (m) => (m.viewOffset && m.duration ? m.viewOffset / m.duration : 0);
/** "S2 · E5", or just "E5" when Plex leaves out the season. */
export const episodeLabel = (m) => (m.type !== 'episode' || m.index == null ? null : list(m.parentIndex != null && `S${m.parentIndex}`, `E${m.index}`).join(' · '));

export function duration(ms) {
  const min = Math.floor(ms / 60000);
  return min >= 60 ? `${Math.floor(min / 60)}h ${min % 60}m` : `${min}m`;
}

export function clock(ms) {
  const t = Math.max(0, Math.floor(ms / 1000));
  const two = (n) => String(n).padStart(2, '0');
  const h = Math.floor(t / 3600);
  return h ? `${h}:${two(Math.floor((t % 3600) / 60))}:${two(t % 60)}` : `${Math.floor(t / 60)}:${two(t % 60)}`;
}

export const isFuture = (iso) => !!iso && iso.slice(0, 10) > isoDay(new Date());
/** "Dec 16", or "Mar 11, 2027" outside this year. */
export function day(iso, always = false) {
  if (!iso) return null;
  const [y, m, d] = iso.slice(0, 10).split('-').map(Number);
  const year = always || y !== new Date().getFullYear();
  return new Date(y, m - 1, d).toLocaleDateString('en-US', { month: 'short', day: 'numeric', ...(year ? { year: 'numeric' } : {}) });
}

/** "Dec 16", or "Out Nov 25" once it is. */
export const releaseLabel = (m) => {
  const d = day(m.originallyAvailableAt);
  return d && (isFuture(m.originallyAvailableAt) ? d : `Out ${d}`);
};
export const digitalLabel = (m, announced = false) => {
  if (m.digital) return isFuture(m.digital) ? `Digital ${day(m.digital)}` : 'On digital now';
  return announced && m.datesKnown ? 'Digital date not announced' : null;
};

/** The strip across an upcoming poster: {text, hot}. */
export function ribbon(m) {
  const label = isUpcoming(m) && releaseLabel(m);
  if (!label) return null;
  if (m.digital && !isFuture(m.digital)) return { text: 'ON DIGITAL', hot: true };
  if (label.startsWith('Out ')) return { text: m.datesKnown ? 'IN THEATERS' : 'OUT NOW', hot: true };
  return { text: label.split(',')[0].toUpperCase(), hot: false };
}

/** A card's [title, line under it]. Episodes lead with the show. */
export function cardText(m) {
  if (isUpcoming(m)) return [m.title, m.studio || releaseLabel(m)];
  if (m.type === 'episode') return [m.grandparentTitle || m.title, list(episodeLabel(m), m.title).join(' · ')];
  if (m.type === 'season') return [m.parentTitle || m.title, m.title];
  if (m.type === 'movie' && m.viewOffset > 0 && m.duration) return [m.title, `${duration(m.duration - m.viewOffset)} left`];
  return [m.title, m.year && String(m.year)];
}

/** Rotten Tomatoes first (🍅 critics, 🍿 audience), else the IMDb rating, else whatever there is. */
export function scores(m) {
  const rt = (image) => (image || '').startsWith('rottentomatoes://');
  const pct = (v) => `${Math.floor(v * 10 + 1e-6)}%`;
  const critics = rt(m.ratingImage) && m.rating;
  const audience = rt(m.audienceRatingImage) && m.audienceRating;
  if (critics || audience) return list(critics && `🍅 ${pct(critics)}`, audience && `🍿 ${pct(audience)}`);
  const imdb = (m.Rating || []).find((r) => (r.image || '').startsWith('imdb://'));
  const one = (imdb && imdb.value) || m.audienceRating || (typeof m.rating === 'number' ? m.rating : null);
  return one ? [`★ ${one.toFixed(1)}`] : [];
}

/** "2019 · 2h 14m · 🍅 92% · 🍿 85%" */
export function facts(m) {
  if (isUpcoming(m)) {
    const r = releaseLabel(m);
    return list(r && (r.startsWith('Out ') ? r : `Coming ${r}`), digitalLabel(m), m.studio, m.contentRating).join(DOT);
  }
  return list(
    m.type === 'episode' ? list(episodeLabel(m), (m.originallyAvailableAt || '').slice(0, 4)).join(' · ') : m.year && String(m.year),
    m.duration && m.type !== 'show' && duration(m.duration),
    m.type === 'show' && m.childCount && (m.childCount === 1 ? '1 season' : `${m.childCount} seasons`),
    scores(m),
  ).join(DOT);
}

export const playerTitle = (m) => (m.type === 'episode' ? list(m.grandparentTitle, episodeLabel(m), m.title) : list(m.title, m.year && String(m.year))).join(DOT);

const AUDIO = { truehd: 'TrueHD', eac3: 'DD+', ac3: 'Dolby Digital', flac: 'FLAC', aac: 'AAC', opus: 'Opus' };
export function audioName(a, channels) {
  const title = a.extendedDisplayTitle || a.displayTitle || '';
  if (/atmos/i.test(title)) return 'Atmos';
  const c = (a.codec || '').toLowerCase();
  const codec = c === 'dca' || c === 'dts' ? (/dts-hd/i.test(title) ? 'DTS-HD' : 'DTS') : AUDIO[c] || c.toUpperCase();
  return list(codec, { 8: '7.1', 6: '5.1', 2: 'Stereo' }[a.channels || channels]).join(' ');
}

/** 4K, DOLBY VISION / HDR10, ATMOS / TRUEHD 7.1, CC: from the file itself. */
export function specBadges(m) {
  const media = mediaOf(m);
  if (!media) return list(m.contentRating);
  const [video] = streamsOf(m, STREAM.VIDEO);
  const audios = streamsOf(m, STREAM.AUDIO);
  const audio = audios.find((a) => a.selected) || audios.find((a) => a.default) || audios[0];
  const res = (media.videoResolution || '').toLowerCase();
  const trc = video && video.colorTrc;
  return list(
    m.contentRating,
    res && ({ '4k': '4K', 1080: '1080p', 720: '720p' }[res] || 'SD'),
    video && video.DOVIPresent ? 'Dolby Vision' : { smpte2084: 'HDR10', 'arib-std-b67': 'HLG' }[trc],
    audio && audioName(audio, media.audioChannels),
    streamsOf(m, STREAM.SUBTITLE).length && 'CC',
  );
}

export const credits = (m) => list(
  (m.Genre || []).slice(0, 3).map((g) => g.tag).join(', '),
  (m.Director || [])[0] && `Directed by ${m.Director[0].tag}`,
).join('   ·   ');
export { list };
