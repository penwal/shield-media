// Plays video: Samsung's AVPlay on a TV, the browser's own player elsewhere (for testing on a PC).
// There's one video layer, under the whole page. Both players do the same things:
//   open(url, {startMs, live, bufferMs, userAgent, paused}), play(), pause(), seek(ms), stop(),
//   position, duration (0 = live), audio(), texts(), pickAudio(i), pickText(i | null),
//   rect({x, y, w, h}), fill(bool), facts()
// and report through `on`: ready, playing(bool), buffering(bool), time(ms), ended, error(message),
// subtitle(text, ms).

const FULL = { x: 0, y: 0, w: 1920, h: 1080 };
const layer = () => document.getElementById('video');

class AvPlayer {
  constructor() {
    this.av = window.webapis.avplay;
    this.on = {};
    this.run = 0;
    this.area = FULL;
    const el = document.createElement('object');
    el.type = 'application/avplayer';
    el.style.cssText = 'left:0;top:0;width:1920px;height:1080px';
    layer().append(el);
    document.addEventListener('visibilitychange', () => {
      // Another app is in front: AVPlay has to let go of the screen, and can pick up again after.
      if (document.hidden && this.state() !== 'NONE') {
        this.suspended = this.run;
        this.quiet(() => this.av.suspend());
      } else if (!document.hidden && this.suspended) {
        if (this.suspended === this.run) this.quiet(() => this.av.restore());
        this.suspended = 0;
      }
    });
  }

  quiet(f) {
    try {
      return f();
    } catch (e) {
      return undefined;
    }
  }
  state() { return this.quiet(() => this.av.getState()) || 'NONE'; }
  emit(name, ...args) { if (this.on[name]) this.on[name](...args); }

  open(url, { startMs = 0, live = false, bufferMs = 0, userAgent, paused = false } = {}) {
    this.stop();
    this.run += 1;
    const { run } = this;
    const mine = (f) => (...args) => run === this.run && f(...args);
    const { av } = this;
    this.live = live;
    this.textOn = false;
    try {
      av.open(url);
      av.setListener({
        onbufferingstart: mine(() => this.emit('buffering', true)),
        onbufferingcomplete: mine(() => this.emit('buffering', false)),
        oncurrentplaytime: mine((ms) => this.emit('time', ms)),
        onstreamcompleted: mine(() => this.emit('ended')),
        onerror: mine((type) => this.emit('error', String(type))),
        onsubtitlechange: mine((ms, text) => this.textOn && this.emit('subtitle', plain(text), Number(ms) || 4000)),
      });
      this.place();
      if (userAgent) this.quiet(() => av.setStreamingProperty('USER_AGENT', userAgent));
      // Converted films and live channels come as HLS; without this it may settle for less than 4K.
      if (/\.m3u8/.test(url)) this.quiet(() => av.setStreamingProperty('ADAPTIVE_INFO', 'FIXED_MAX_RESOLUTION=3840X2160'));
      if (bufferMs) {
        const s = Math.max(4, Math.round(bufferMs / 1000)); // 4 is the least it takes
        this.quiet(() => av.setBufferingParam('PLAYER_BUFFER_FOR_PLAY', 'PLAYER_BUFFER_SIZE_IN_SECOND', s));
        this.quiet(() => av.setBufferingParam('PLAYER_BUFFER_FOR_RESUME', 'PLAYER_BUFFER_SIZE_IN_SECOND', s));
      }
      this.emit('buffering', true);
      av.prepareAsync(mine(() => {
        const go = mine(() => {
          if (!paused) this.play();
          // Tracks and subtitles can only be touched once it's playing.
          this.quiet(() => av.setSilentSubtitle(true));
          this.emit('buffering', false);
          this.emit('ready');
        });
        if (startMs > 0) {
          try {
            av.seekTo(Math.round(startMs), go, go);
          } catch (e) {
            go();
          }
        } else go();
      }), mine((e) => this.emit('error', (e && (e.name || e.message)) || 'PREPARE_FAILED')));
    } catch (e) {
      this.emit('error', e.name || e.message);
    }
  }

  play() {
    this.quiet(() => this.av.play());
    this.emit('playing', this.state() === 'PLAYING');
  }
  pause() {
    this.quiet(() => this.av.pause());
    this.emit('playing', this.state() === 'PLAYING');
  }
  stop() {
    this.run += 1;
    if (this.state() === 'NONE') return;
    this.quiet(() => this.av.stop());
    this.quiet(() => this.av.close());
  }
  /** [done](ok) once it has landed. */
  seek(ms, done = () => {}) {
    try {
      this.av.seekTo(Math.max(0, Math.round(ms)), () => done(true), () => done(false));
    } catch (e) {
      done(false);
    }
  }

  get position() { return this.quiet(() => this.av.getCurrentTime()) || 0; }
  get duration() { return (!this.live && this.quiet(() => this.av.getDuration())) || 0; }
  get paused() { return this.state() !== 'PLAYING'; }

  tracks(type) {
    return (this.quiet(() => this.av.getTotalTrackInfo()) || []).filter((t) => t.type === type).map((t) => {
      const x = this.quiet(() => JSON.parse(t.extra_info)) || {};
      return { index: t.index, language: (x.language || x.track_lang || '').trim(), channels: Number(x.channels) || 0, codec: x.fourCC || x.subtitle_type || '' };
    });
  }
  audio() { return this.tracks('AUDIO'); }
  texts() { return this.tracks('TEXT'); }
  /** The index of the track playing now. */
  current(type) {
    const t = (this.quiet(() => this.av.getCurrentStreamInfo()) || []).find((x) => x.type === type);
    return t ? t.index : null;
  }
  pickAudio(index) {
    if (this.state() === 'PAUSED') this.play(); // it can't change sound while paused
    this.quiet(() => this.av.setSelectTrack('AUDIO', index));
  }
  pickText(index) {
    this.textOn = index !== null;
    if (index === null) {
      this.quiet(() => this.av.setSilentSubtitle(true));
      this.emit('subtitle', '', 0);
      return;
    }
    this.quiet(() => this.av.setSelectTrack('TEXT', index));
    this.quiet(() => this.av.setSilentSubtitle(false));
  }

  rect(r) {
    this.area = r || FULL;
    if (this.state() !== 'NONE') this.place();
  }
  fill(on) {
    this.filled = on;
    if (this.state() !== 'NONE') this.place();
  }
  place() {
    const { x, y, w, h } = this.area;
    this.quiet(() => this.av.setDisplayRect(Math.round(x), Math.round(y), Math.round(w), Math.round(h)));
    // Both keep the picture's shape: bars around it, or cropped to fill the screen.
    this.quiet(() => this.av.setDisplayMethod(this.filled ? 'PLAYER_DISPLAY_MODE_AUTO_ASPECT_RATIO' : 'PLAYER_DISPLAY_MODE_LETTER_BOX'));
  }

  facts() {
    const v = (this.quiet(() => this.av.getCurrentStreamInfo()) || []).find((t) => t.type === 'VIDEO');
    const x = (v && this.quiet(() => JSON.parse(v.extra_info))) || {};
    const bps = Number(x.Bit_rate || x.bit_rate) || 0;
    return [['Video', [x.fourCC, (x.Width || x.width) && `${x.Width || x.width}x${x.Height || x.height}`].filter(Boolean).join(' ')], ['Bitrate', bps ? `${(bps / 1e6).toFixed(1)} Mbps` : '']];
  }
}

class WebPlayer {
  constructor() {
    this.on = {};
    this.el = document.createElement('video');
    layer().style.background = '#000';
    const v = this.el;
    layer().append(v);
    const say = (name, f = () => []) => () => v.getAttribute('src') && this.on[name] && this.on[name](...f());
    v.addEventListener('waiting', say('buffering', () => [true]));
    v.addEventListener('playing', say('buffering', () => [false]));
    v.addEventListener('playing', say('playing', () => [true]));
    v.addEventListener('pause', say('playing', () => [false]));
    v.addEventListener('timeupdate', say('time', () => [v.currentTime * 1000]));
    v.addEventListener('ended', say('ended'));
    v.addEventListener('error', say('error', () => [(v.error && v.error.message) || 'error']));
    v.addEventListener('loadedmetadata', say('ready'));
  }
  open(url, { startMs = 0, paused = false } = {}) {
    this.url = url;
    this.el.src = url;
    if (startMs) this.el.currentTime = startMs / 1000;
    if (this.on.buffering) this.on.buffering(true);
    if (!paused) this.play();
  }
  play() { this.el.play().catch(() => {}); }
  pause() { this.el.pause(); }
  stop() {
    if (!this.el.getAttribute('src')) return;
    this.el.removeAttribute('src');
    this.el.load();
  }
  seek(ms, done = () => {}) {
    this.el.addEventListener('seeked', () => done(true), { once: true });
    this.el.currentTime = ms / 1000;
  }
  get position() { return this.el.currentTime * 1000; }
  get duration() { return Number.isFinite(this.el.duration) ? this.el.duration * 1000 : 0; }
  get paused() { return this.el.paused; }
  audio() { return []; }
  texts() { return []; }
  current() { return null; }
  pickAudio() {}
  pickText() { if (this.on.subtitle) this.on.subtitle('', 0); }
  rect(r) {
    const { x, y, w, h } = r || FULL;
    this.el.style.cssText = `left:${x}px;top:${y}px;width:${w}px;height:${h}px;object-fit:${this.filled ? 'cover' : 'contain'}`;
  }
  fill(on) {
    this.filled = on;
    this.el.style.objectFit = on ? 'cover' : 'contain';
  }
  facts() { return [['Video', `${this.el.videoWidth}x${this.el.videoHeight}`]]; }
}

/** Subtitle text without its markup; line breaks stay. */
export function plain(text) {
  const box = document.createElement('textarea'); // turns &amp; and the like back into characters
  box.innerHTML = String(text || '').replace(/<br\s*\/?>|\\N/gi, '\n').replace(/<[^>]*>|\{\\[^}]*\}/g, '');
  return box.value.trim();
}

let one = null;
/** The player; made on first use. Whoever opens something sets `on` first. */
export function player() {
  if (!one) one = window.webapis && window.webapis.avplay ? new AvPlayer() : new WebPlayer();
  return one;
}

/** Keeps the screensaver away while something plays. */
export function keepAwake(on) {
  try {
    const c = window.webapis.appcommon;
    c.setScreenSaver(on ? c.AppCommonScreenSaverState.SCREEN_SAVER_OFF : c.AppCommonScreenSaverState.SCREEN_SAVER_ON);
  } catch (e) { /* not on a TV */ }
}
