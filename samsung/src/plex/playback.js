import { settings } from '../store.js';
import { Page, nav } from '../ui/nav.js';
import { button, message } from '../ui/parts.js';
import { PlayerPage } from '../player/screen.js';
import { plain } from '../player/engine.js';
import { audioName, episodeLabel, list, playerTitle } from './format.js';
import { STREAM, mediaOf, newSessionId, partOf, streamsOf } from './library.js';

// What a Samsung TV plays by itself (Samsung's 2024 and 2025 video specifications). Anything else
// is converted by the Plex server: DTS, TrueHD and FLAC sound, VC-1, and Dolby Vision that has no
// HDR10 picture inside (profile 5), since Samsung TVs don't do Dolby Vision.
const CONTAINERS = ['mkv', 'mp4', 'mov', 'm4v', 'mpegts', 'ts', 'avi', 'webm'];
const VIDEO = ['h264', 'hevc', 'av1', 'vp9', 'mpeg2video', 'mpeg4'];
const AUDIO = ['aac', 'ac3', 'eac3', 'mp3', 'mp2', 'opus', 'pcm', 'pcm_s16le'];
const IMAGE_SUBTITLES = ['pgs', 'vobsub', 'dvd_subtitle', 'dvb_subtitle'];

const codec = (s) => (s.codec || '').toLowerCase();
const canHear = (a) => AUDIO.includes(codec(a));
const isCommentary = (a) => /comment/i.test(a.title || a.displayTitle || '');

/** A Plex title as something the player screen can play. */
class PlexSource {
  constructor(plex, item, onNext) {
    this.plex = plex;
    this.item = item;
    this.onNext = onNext;
    this.title = playerTitle(item);
    this.part = partOf(item);
    this.durationMs = item.duration || this.part.duration || 0;
    this.sessionId = newSessionId();
    this.markers = (item.Marker || []).filter((m) => m.type === 'intro' || m.type === 'credits').map((m) => ({
      label: m.type === 'intro' ? 'Skip Intro' : 'Skip Credits', start: m.startTimeOffset, end: m.endTimeOffset, credits: m.type === 'credits',
    })).sort((a, b) => a.start - b.start);

    const [video] = streamsOf(item, STREAM.VIDEO);
    this.audios = streamsOf(item, STREAM.AUDIO);
    this.subs = streamsOf(item, STREAM.SUBTITLE);
    this.track = this.firstAudio();
    const container = (this.part.container || mediaOf(item).container || '').toLowerCase();
    const hdrless = video && video.DOVIPresent && video.DOVIProfile === 5;
    /** 0: the original file. 1: same picture, converted sound. 2: everything converted. */
    this.level = 0;
    if (!CONTAINERS.includes(container) || (this.track && !canHear(this.track))) this.level = 1;
    if (hdrless || (video && !VIDEO.includes(codec(video)))) this.level = 2;
    this.needs = this.level;
    // Subtitles start off, except the forced ones for the language being heard (signs, aliens).
    const lang = this.track && this.track.languageCode;
    this.sub = this.subs.find((s) => s.forced && s.languageCode === lang && !IMAGE_SUBTITLES.includes(codec(s))) || null;
  }

  get converting() { return this.level > 0; }

  /** The preferred language's track, one the TV can play if there is one; else the file's own choice. */
  firstAudio() {
    const codes = settings.audioCodes;
    const main = this.audios.filter((a) => !isCommentary(a));
    const liked = main.filter((a) => codes.includes((a.languageCode || '').toLowerCase()));
    const pool = liked.length ? liked : [main.find((a) => a.selected) || main.find((a) => a.default) || main[0] || this.audios[0]].filter(Boolean);
    const own = pool.find((a) => a.selected) || pool.find((a) => a.default) || pool[0];
    if (!own || canHear(own)) return own || null;
    const same = main.filter((a) => a.languageCode === own.languageCode && canHear(a));
    return same.sort((a, b) => (b.channels || 0) - (a.channels || 0))[0] || own;
  }

  async open(ms) {
    if (!this.converting) {
      this.loadSubtitle();
      return { url: this.plex.directUrl(this.part), startMs: ms, offsetMs: 0, label: 'Direct Play · Original' };
    }
    const burn = !!this.sub && !this.sub.key;
    // A converted stream has one audio track, the one the server has selected for this account.
    await this.plex.selectStreams(this.part, { audioStreamID: this.track ? this.track.id : null, subtitleStreamID: burn ? this.sub.id : 0 }).catch(() => {});
    await this.plex.stopTranscode(this.sessionId);
    this.sessionId = newSessionId();
    if (!burn) this.loadSubtitle();
    const full = this.level === 2 || burn;
    return {
      url: this.plex.transcodeUrl(this.item, ms, { sessionId: this.sessionId, fullConvert: full, burn }),
      startMs: 0,
      offsetMs: Math.floor(ms / 1000) * 1000,
      label: full ? 'Transcoding · converted by Plex' : 'Original picture · sound converted by Plex',
    };
  }

  /** The TV couldn't play it: have Plex convert the sound, then everything. */
  fallback() {
    if (this.level >= 2) return false;
    this.level += 1;
    return true;
  }

  seekable() { return !this.converting; }

  ready(p) {
    this.p = p;
    if (this.converting) return;
    if (this.track && this.audios.length > 1) this.pickAudio(this.track);
    if (this.sub && !this.sub.key) this.pickText(this.sub);
  }

  /** The player's own track for a Plex one: by place when both list the same number, else by language. */
  match(stream, streams, tracks) {
    if (tracks.length === streams.length) return tracks[streams.indexOf(stream)];
    return tracks.find((t) => t.language && [stream.languageCode, stream.languageTag].includes(t.language));
  }

  pickAudio(stream) {
    const t = this.match(stream, this.audios, this.p.audio());
    if (t && this.p.current('AUDIO') !== t.index) this.p.pickAudio(t.index);
    return !!t;
  }

  pickText(stream) {
    const t = this.match(stream, this.subs.filter((s) => !s.key), this.p.texts());
    if (t) this.p.pickText(t.index);
    return !!t;
  }

  audio() {
    return this.audios.map((a) => ({
      title: a.displayTitle || a.language || 'Unknown',
      sub: list(audioName(a), a.title, !canHear(a) && 'sound converted by Plex').join('  ·  '),
      selected: a === this.track,
      ok: () => {
        if (a === this.track) return null;
        const was = this.level;
        this.track = a;
        this.level = Math.max(canHear(a) ? 0 : 1, this.needs === 2 ? 2 : 0);
        if (was === 0 && this.level === 0 && this.pickAudio(a)) return null;
        if (this.level === 0 && was === 0) this.level = 1;
        return 'reopen';
      },
    }));
  }

  subtitles() {
    const burned = (s) => !s.key && (IMAGE_SUBTITLES.includes(codec(s)) || this.converting);
    return [{
      title: 'Off', selected: !this.sub, ok: (p) => this.choose(null, p),
    }, ...this.subs.map((s) => ({
      title: s.displayTitle || s.language || 'Unknown',
      sub: list(s.title, s.forced && 'Forced', burned(s) && 'the picture is converted by Plex for these').join('  ·  '),
      selected: s === this.sub,
      ok: (p) => this.choose(s, p),
    }))];
  }

  choose(sub, p) {
    const was = this.sub;
    if (was === sub) return null;
    const burning = this.converting && was && !was.key;
    this.sub = sub;
    this.lines = null;
    if (this.level === 1 && this.needs === 0 && this.forSubs) { // only converted for the last subtitles
      this.level = 0;
      this.forSubs = false;
      return 'reopen';
    }
    if (!sub || sub.key) {
      if (burning) return 'reopen';
      p.pickText(null);
      this.loadSubtitle();
      return null;
    }
    if (!this.converting && !IMAGE_SUBTITLES.includes(codec(sub)) && this.pickText(sub)) return null;
    if (!this.converting) {
      this.level = 1;
      this.forSubs = true;
    }
    return 'reopen';
  }

  /** Subtitles kept beside the film are fetched as text and drawn by the app. */
  async loadSubtitle() {
    const { sub } = this;
    if (!sub || !sub.key || this.lines) return;
    this.lines = [];
    try {
      const lines = parseSrt(await this.plex.subtitle(sub));
      if (this.sub === sub) this.lines = lines;
    } catch (e) { /* none then */ }
  }

  /** Text for [ms] from [loadSubtitle]; undefined when the player draws its own. */
  get cues() {
    if (!this.lines) return null;
    return (ms) => {
      const l = this.lines.find((x) => ms >= x.start && ms < x.end);
      return l ? l.text : '';
    };
  }

  facts() {
    const m = mediaOf(this.item);
    return [['File', list(m.container, m.width && `${m.width}x${m.height}`, m.videoCodec, m.bitrate && `${(m.bitrate / 1000).toFixed(1)} Mbps`).join('  ')],
      ['Audio', this.track ? list(this.track.language, audioName(this.track)).join('  ') : '']];
  }

  report(state, ms, dur) { this.plex.timeline(this.item, state, ms, dur); }

  async next() {
    if (this.item.type !== 'episode') return null;
    const e = await this.plex.nextEpisode(this.item);
    return e && { title: list(episodeLabel(e), e.title).join('  ·  '), subtitle: e.grandparentTitle, image: this.plex.landscape(e), play: () => this.onNext(e) };
  }

  close() { if (this.converting) this.plex.stopTranscode(this.sessionId); }
}

export function parseSrt(text) {
  const ms = (t) => {
    const [h, m, s] = t.replace(',', '.').split(':').map(Number);
    return (h * 3600 + m * 60 + s) * 1000;
  };
  return text.replace(/\r/g, '').split(/\n\n+/).map((block) => {
    const at = /(\d+:\d+:\d+[,.]\d+)\s*-->\s*(\d+:\d+:\d+[,.]\d+).*\n([\s\S]*)/.exec(block);
    return at && { start: ms(at[1]), end: ms(at[2]), text: plain(at[3]) };
  }).filter((l) => l && l.text);
}

/** Opens a Plex movie or episode full screen. */
export async function playPlex(plex, ratingKey, { fromStart = false, theater = false, replace = null } = {}) {
  const wait = new Page('player', { full: true });
  wait.el.style.background = '#000';
  nav.push(wait);
  const shut = () => nav.pages.includes(wait) && nav.closePage(wait);
  try {
    const item = await plex.item(ratingKey);
    if (!nav.pages.includes(wait)) return;
    if (!partOf(item)) throw new Error('Plex has no playable file for this item.');
    const source = new PlexSource(plex, item, (next) => {
      // The next episode takes this one's place.
      playPlex(plex, next.ratingKey, { fromStart: !(next.viewOffset > 0), replace: page });
    });
    const page = new PlayerPage(source, { startMs: fromStart ? 0 : item.viewOffset || 0, theater });
    nav.push(page, [replace, wait]);
  } catch (e) {
    if (!nav.pages.includes(wait)) return;
    wait.el.append(message("Can't play this", e.message, button('Back', shut)));
    wait.claim();
  }
}
