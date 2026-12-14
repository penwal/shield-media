// Full-screen playback with the Shield app's controls: core/player/PlayerScreen.kt.
import { settings } from '../store.js';
import { clamp, clear, h, icon, img } from '../ui/dom.js';
import { focus } from '../ui/focus.js';
import { Page, nav } from '../ui/nav.js';
import { badge, panel } from '../ui/parts.js';
import { clock } from '../plex/format.js';
import { keepAwake, player } from './engine.js';

const OSD_MS = 5000;
const REPORT_MS = 10000;
const BACK_MS = 10000;
const FORWARD_MS = 30000;
const SEEK_COMMIT_MS = 650;
const UP_NEXT_S = 10;
const MAX_RETRIES = 6;
const SIZES = { Small: 0.85, Normal: 1.15, Large: 1.45 };

const ibtn = (name, ok, f = {}) => h('div.ibtn', { f: { ok, ...f } }, icon(name));

/**
 * [source] is what's played (see plex/playback.js, and the catch-up one in screens/guide.js):
 *   title, label, durationMs (0: ask the player), markers [{label, start, end, credits}]
 *   open(atMs) -> {url, offsetMs, startMs, label, userAgent}: offsetMs is where a converted
 *     stream's own timeline starts in the film
 *   fallback() -> true if there's another way to play it (open() then uses it)
 *   seekable(ms): whether the player can go there itself, rather than opening it again there
 *   ready(player), audio(), subtitles() -> panel options; cues(ms) -> text of its own subtitles
 *   report(state, ms, duration), next() -> {title, subtitle, image, play()} or null, close()
 * [theater]: start with nothing on screen, like a cinema.
 */
export class PlayerPage extends Page {
  constructor(source, { startMs = 0, theater = false } = {}) {
    super('player', { full: true });
    this.source = source;
    this.startMs = startMs;
    this.theater = theater;
    this.offset = 0;
    this.pending = null;
    this.retries = 0;
    this.nextState = 'none'; // none, loading, ready, dismissed
  }

  start() {
    this.p = player();
    const s = this.source;
    this.cover = h('div.cover');
    this.subs = h('div.subs');
    this.mid = h('div.mid');
    this.playBtn = ibtn('pause', () => this.toggle(), { first: true });
    this.bar = h('i.play');
    this.knob = h('div.knob');
    this.seekEl = h('div.seek', { f: { ok: () => this.toggle(), key: (k) => this.seekKey(k) } }, h('div.bar', null, this.bar), this.knob);
    this.now = h('div.label-l');
    this.left = h('div.label-l.muted');
    this.labelBox = h('div');
    const audio = ibtn('audio_lines', () => this.tracks('Audio', s.audio));
    const subtitles = ibtn('captions', () => this.tracks('Subtitles', s.subtitles));
    const tune = ibtn('sliders_horizontal', () => this.tune());
    this.osd = h('div.osd', null,
      h('div.top', null, h('div.headline-m.one', { style: 'max-width:100%' }, s.title), this.labelBox),
      h('div.bottom', null, this.seekEl, h('div.times', null, this.now, this.left),
        h('div.ctl', { 'data-row': true }, ibtn('rotate_ccw', () => this.nudge(-BACK_MS)), this.playBtn, ibtn('rotate_cw', () => this.nudge(FORWARD_MS)),
          h('div.grow'), audio, subtitles, tune, ibtn('info', () => this.showStats(!this.stats)))));
    this.promptBox = h('div.prompt');
    this.el.append(this.cover, this.subs, this.mid, this.osd, this.promptBox);
    this.setSize(settings.get('subtitleSize'));
    if (settings.get('stats')) this.showStats(true);

    keepAwake(true);
    this.p.fill(false);
    this.p.rect(null);
    this.p.on = {
      ready: () => {
        this.cover.style.opacity = 0;
        this.isReady = true;
        s.ready(this.p);
      },
      playing: (on) => {
        this.playing = on;
        if (on) this.retries = 0;
        clear(this.playBtn, icon(on ? 'pause' : 'play'));
        if (on) this.begun = true;
        this.report(on ? 'playing' : 'paused');
        this.wake();
      },
      buffering: (on) => this.busy(on),
      time: () => {},
      ended: () => this.ended(),
      error: (message) => this.failed(message),
      subtitle: (text, ms) => this.cue(text, ms),
    };
    this.openAt(this.startMs);
    this.showOsd(!this.theater);
    this.every(250, () => this.tick());
    this.lastReport = Date.now();
  }

  // ---- where it is, on the film's timeline ----

  get position() {
    if (this.finished) return this.duration;
    return this.isReady ? this.p.position + this.offset : this.target || 0;
  }
  get duration() { return this.source.durationMs || (this.p.duration ? this.p.duration + this.offset : 0); }

  async openAt(ms) {
    this.isReady = false;
    this.target = ms;
    this.busy(true);
    this.cue('', 0);
    const run = (this.run = (this.run || 0) + 1);
    let o;
    try {
      o = await this.source.open(ms);
    } catch (e) {
      if (run === this.run) this.failed(e.message);
      return;
    }
    if (run !== this.run || !nav.pages.includes(this)) return;
    this.offset = o.offsetMs || 0;
    clear(this.labelBox, o.label && badge(o.label));
    this.label = o.label;
    this.p.open(o.url, { startMs: o.startMs, userAgent: o.userAgent });
  }

  seek(ms) {
    const to = clamp(ms, 0, Math.max(0, (this.duration || Infinity) - 1000));
    if (!this.source.seekable(to)) {
      this.openAt(to);
      return;
    }
    this.target = to;
    this.busy(true);
    this.p.seek(to - this.offset, (ok) => {
      this.busy(false);
      if (!ok) this.openAt(to);
    });
  }

  /** Skips add up into a target shown on the bar; it seeks once the presses stop. */
  nudge(by) {
    if (!this.duration) return;
    this.pending = clamp((this.pending === null ? this.position : this.pending) + by, 0, this.duration);
    this.draw();
    clearTimeout(this.seekTimer);
    this.seekTimer = setTimeout(() => {
      const to = this.pending;
      this.pending = null;
      this.seek(to);
    }, SEEK_COMMIT_MS);
    this.wake();
  }

  seekKey(k) {
    if (k === 'left' || k === 'right') this.nudge(k === 'left' ? -BACK_MS : FORWARD_MS);
    if (k === 'down') focus.set(this.playBtn);
    return ['left', 'right', 'down'].includes(k);
  }

  toggle() {
    if (this.playing) this.p.pause();
    else this.p.play();
  }

  failed(message) {
    if (this.error) return;
    const at = this.position;
    const dropped = /CONNECTION|NETWORK|timeout|fetch/i.test(message);
    if (dropped && this.retries < MAX_RETRIES) {
      // A dropped connection picks up where it left off after a short wait.
      this.retries += 1;
      this.busy(true);
      setTimeout(() => nav.pages.includes(this) && this.openAt(at), 1500 * this.retries);
      return;
    }
    if (this.source.fallback(message)) {
      this.openAt(at);
      return;
    }
    this.error = message;
    this.p.stop();
    this.showOsd(false);
    this.busy(false);
    clear(this.mid, h('div.errbox', null, h('div.headline-s', null, "Can't play this"), h('div.title-s.accent', null, message),
      h('div.body-m.muted', null, this.source.errorHelp || ''), h('div.label-l.muted', null, 'Press Back to exit')));
  }

  ended() {
    this.finished = true;
    if (this.nextState === 'ready') this.playNext();
    else nav.closePage(this);
  }

  report(state) {
    if (this.duration > 0 && this.begun) this.source.report(state, this.position, this.duration);
    this.lastReport = Date.now();
  }

  // ---- on screen ----

  tick() {
    if (this.error) return;
    this.draw();
    if (this.playing && Date.now() - this.lastReport >= REPORT_MS) this.report('playing');
    const pos = this.position;
    const dur = this.duration;
    if (this.source.cues) this.drawCue(this.source.cues(pos));
    if (this.osdOn && this.playing && !focus.scopes.length && Date.now() - this.awakeAt > OSD_MS) this.showOsd(false);

    const credits = this.source.markers.find((m) => m.credits);
    const nearEnd = dur > 0 && this.isReady && (credits ? pos >= credits.start : dur - pos <= 30000);
    if (this.nextState === 'none' && dur > 0 && this.isReady && dur - pos < 4 * 60000) {
      this.nextState = 'loading';
      this.source.next().then((n) => {
        this.upNext = n;
        this.nextState = n ? 'ready' : 'dismissed';
      }, () => { this.nextState = 'dismissed'; });
    }
    const marker = this.isReady && this.source.markers.find((m) => pos >= m.start && pos < m.end);
    const offer = this.nextState === 'ready' && nearEnd;
    if (offer && this.playing && !focus.scopes.length) {
      this.countdown = (this.countdown === undefined ? UP_NEXT_S : this.countdown) - 0.25;
      if (this.countdown <= 0) {
        this.playNext();
        return;
      }
    } else if (!offer) this.countdown = undefined;
    this.prompt(focus.scopes.length ? null : offer ? 'next' : marker || null);
  }

  draw() {
    const pos = this.pending === null ? this.position : this.pending;
    const dur = this.duration;
    const part = dur > 0 ? clamp(pos / dur, 0, 1) * 100 : 0;
    this.bar.style.width = `${part}%`;
    this.knob.style.left = `${part}%`;
    const now = clock(pos);
    if (this.now.textContent !== now) this.now.textContent = now;
    const left = dur > 0 ? `-${clock(dur - pos)}` : '';
    if (this.left.textContent !== left) this.left.textContent = left;
  }

  /** Skip Intro / Skip Credits, or what's up next; bottom right, above the controls. */
  prompt(what) {
    this.offered = what;
    const secs = what === 'next' ? Math.ceil(this.countdown === undefined ? UP_NEXT_S : this.countdown) : 0;
    const key = !what ? '' : what === 'next' ? `next${secs}${this.osdOn}` : what.label + this.osdOn;
    this.promptBox.classList.toggle('up', !!this.osdOn);
    if (key === this.promptKey) return;
    const same = what === 'next' && (this.promptKey || '').startsWith('next');
    this.promptKey = key;
    if (!what) {
      clear(this.promptBox);
    } else if (what === 'next') {
      const hint = this.osdOn ? 'Back to keep watching' : 'OK to play now · Back to keep watching';
      if (same) {
        this.secs.textContent = `UP NEXT  ·  ${secs}s`;
        this.hint.textContent = hint;
        return;
      }
      const n = this.upNext;
      this.secs = h('div.label-s.accent', null, `UP NEXT  ·  ${secs}s`);
      this.hint = h('div.label-s.faint', null, hint);
      clear(this.promptBox, h('div.upnext', null, h('div.pic', null, img(n.image)),
        h('div.grow.col', { style: 'gap:.25rem' }, this.secs, h('div.title-m.one', null, n.title), n.subtitle && h('div.body-s.muted.one', null, n.subtitle), this.hint)));
    } else {
      clear(this.promptBox, h('div.skip', null, h('span.title-s', null, what.label), !this.osdOn && h('span.label-s.faint', null, 'OK')));
    }
  }

  playNext() {
    if (this.nextState === 'playing') return;
    this.nextState = 'playing';
    this.report('stopped');
    this.begun = false; // reported already
    this.upNext.play();
  }

  busy(on) {
    if (this.error) return;
    if (on === this.isBusy) return;
    this.isBusy = on;
    // Cinema style: no spinner until the film has begun.
    clear(this.mid, on && !(this.theater && !this.begun) && h('div.spinner'));
  }

  showOsd(on) {
    const was = this.osdOn;
    this.osdOn = on;
    this.osd.classList.toggle('off', !on);
    this.subs.classList.toggle('up', on);
    this.awakeAt = Date.now();
    if (!on) focus.clear();
    else if (!was) focus.set(this.playBtn);
  }

  wake() { this.awakeAt = Date.now(); }

  /** A subtitle from the player itself, on screen for [ms]. */
  cue(text, ms) {
    clearTimeout(this.cueTimer);
    this.drawCue(text);
    if (text) this.cueTimer = setTimeout(() => this.drawCue(''), ms);
  }
  drawCue(text) {
    if (text === this.cueText) return;
    this.cueText = text;
    this.subs.textContent = text;
  }
  setSize(name) {
    settings.set('subtitleSize', name);
    this.subs.style.fontSize = `${1080 * 0.0533 * SIZES[name]}px`;
  }

  showStats(on) {
    if (this.stats) this.stats.remove();
    clearInterval(this.statsTimer);
    this.stats = null;
    if (!on) return;
    this.stats = h('div.stats');
    this.el.append(this.stats);
    const fill = () => clear(this.stats, [['Source', this.label], ...(this.source.facts ? this.source.facts() : []), ...this.p.facts(), ['Buffering', this.isBusy ? 'yes' : 'no']]
      .filter(([, v]) => v).map(([k, v]) => h('div', null, h('span', null, k), v)));
    fill();
    this.statsTimer = setInterval(fill, 1000);
  }

  // ---- panels ----

  open(title, list, empty) {
    this.panel = panel(this.el, title, list, { empty, onClose: () => { this.panel = null; this.wake(); } });
  }

  tracks(title, options) {
    const list = options.call(this.source).map((o) => ({
      ...o,
      ok: () => {
        this.panel.close();
        const at = this.position;
        // Some choices need the film opened again (a converted stream with other sound).
        if (o.ok(this.p) === 'reopen') this.openAt(at);
        else if (title === 'Subtitles') this.cue('', 0);
      },
    }));
    this.open(title, list, 'No tracks available');
  }

  tune() {
    const again = (f) => () => {
      f();
      this.panel.close();
    };
    this.open('Playback', [
      { header: 'Quality' }, { title: this.source.converting ? 'Converted by Plex' : 'Original', sub: this.label, selected: true, ok: () => this.panel.close() },
      { header: 'Zoom' },
      ...[['Fit', false], ['Fill screen', true]].map(([title, on]) => ({ title, selected: !!this.filled === on, ok: again(() => { this.filled = on; this.p.fill(on); }) })),
      { header: 'Subtitle size' },
      ...Object.keys(SIZES).map((title) => ({ title, selected: settings.get('subtitleSize') === title, ok: again(() => this.setSize(title)) })),
    ]);
  }

  // ---- keys ----

  key(k) {
    if (this.error) {
      if (k === 'ok') nav.closePage(this);
      return k !== 'back';
    }
    this.wake();
    const show = (el) => {
      this.showOsd(true);
      focus.set(el);
    };
    switch (k) {
      case 'playpause': this.toggle(); show(this.playBtn); return true;
      case 'play': this.p.play(); show(this.playBtn); return true;
      case 'pause': this.p.pause(); show(this.playBtn); return true;
      case 'stop': nav.closePage(this); return true;
      case 'forward': case 'rewind':
        this.nudge(k === 'forward' ? FORWARD_MS : -BACK_MS);
        if (!this.panel) show(this.seekEl);
        return true;
      default:
    }
    if (this.osdOn || this.panel) return false;
    switch (k) {
      case 'ok': case 'long':
        if (this.offered === 'next') this.playNext();
        else if (this.offered) this.seek(this.offered.end);
        else {
          this.toggle();
          show(this.playBtn);
        }
        return true;
      case 'left': case 'right':
        this.nudge(k === 'left' ? -BACK_MS : FORWARD_MS);
        show(this.seekEl);
        return true;
      case 'up': case 'down': case 'info': show(this.playBtn); return true;
      default: return false;
    }
  }

  back() {
    if (this.error) return false;
    if (this.panel) this.panel.close();
    else if (this.offered === 'next') this.nextState = 'dismissed';
    else if (this.osdOn) this.showOsd(false);
    else return false;
    return true;
  }

  close() {
    this.report('stopped');
    this.run += 1;
    clearTimeout(this.seekTimer);
    clearTimeout(this.cueTimer);
    clearInterval(this.statsTimer);
    this.p.on = {};
    this.p.stop();
    this.source.close();
    keepAwake(false);
  }
}
