// Full-screen live TV: iptv/ui/LivePlayerScreen.kt.
import { guide, iptv } from '../iptv/repository.js';
import { live } from '../iptv/live.js';
import { player } from '../player/engine.js';
import { settings } from '../store.js';
import { clamp, clear, h, icon, img } from '../ui/dom.js';
import { focus } from '../ui/focus.js';
import { Page } from '../ui/nav.js';
import { dp, panel } from '../ui/parts.js';

const BANNER_MS = 4000;
const NUMBER_MS = 1500;
const time = (t) => new Date(t).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });

/** Shows the channel [live] is playing, with its controls. */
export class LivePage extends Page {
  constructor() { super('live', { full: true }); }

  start() {
    live.place(null);
    this.subs = h('div.subs', { style: `font-size:${1080 * 0.0533 * 1.15}px` });
    this.mid = h('div.player', null, h('div.mid'));
    this.bannerBox = h('div');
    this.entry = h('div.entry', { style: 'display:none' });
    this.el.append(this.subs, this.mid, this.bannerBox, this.entry);
    live.subtitle = (text, ms) => {
      clearTimeout(this.subTimer);
      this.subs.textContent = text;
      this.subTimer = setTimeout(() => { this.subs.textContent = ''; }, ms);
    };
    this.on(live.channel, () => {
      this.seen();
      if (live.on) this.banner();
    });
    this.seen();
    this.on(live.state, () => this.status());
    this.on(guide.changed, () => {
      if (this.bannerBox.firstChild) this.drawBanner();
      if (this.mini) this.mini.draw();
    });
    this.every(15000, () => this.bannerBox.firstChild && this.drawBanner());
    this.status();
    this.banner();
  }

  /** Watched for a while: it goes in Continue watching live. */
  seen() {
    clearTimeout(this.seenTimer);
    const c = live.channel.value;
    if (c) this.seenTimer = setTimeout(() => iptv.watched(c), 8000);
  }

  status() {
    const { buffering, failed } = live.state.value;
    const c = live.channel.value;
    clear(this.mid.firstChild, failed ? h('div.title-m.muted', { style: 'background:var(--surface);border-radius:.75rem;padding:1.5rem' }, "This channel isn't available right now.")
      : buffering && c && [c.logo && h('div.chlogo', null, img(c.logo)), h('div.spinner')]);
  }

  // ---- what's on ----

  banner() {
    guide.want([live.channel.value]);
    this.drawBanner();
    clearTimeout(this.bannerTimer);
    this.bannerTimer = setTimeout(() => clear(this.bannerBox), BANNER_MS);
  }

  drawBanner() {
    const c = live.channel.value;
    if (!c || this.panel || this.mini) {
      clear(this.bannerBox);
      return;
    }
    const now = Date.now();
    const list = guide.of(c) || [];
    const on = guide.at(c, now);
    const next = list.find((p) => p.start >= (on ? on.stop : now));
    const had = !!this.bannerBox.firstChild;
    clear(this.bannerBox, h('div.banner', { style: had ? 'animation:none' : null }, h('div.pic', null, c.logo && img(c.logo)),
      h('div.grow.col', { style: 'gap:.375rem' },
        h('div.row', { style: 'gap:.75rem' }, h('div.title-l.accent', null, c.number), h('div.title-l.one', null, c.name), iptv.favorites.has(c.key) && h('div.accent', null, icon('heart'))),
        on && on.title ? [h('div.headline-s.one', null, on.title),
          h('div.row', { style: 'gap:.75rem' }, h('div.label-l.muted', null, time(on.start)), h('div.line', null, h('i', { style: `width:${((now - on.start) / (on.stop - on.start)) * 100}%` })), h('div.label-l.muted', null, time(on.stop)))]
          : h('div.title-m.muted', null, 'No guide information'),
        next && next.title && h('div.body-m.muted.one', null, `Next  ${time(next.start)}  ${next.title}`),
        h('div.row', { style: 'gap:.5rem' }, h('div.dot'), h('div.label-l', null, 'LIVE')))));
  }

  // ---- channel list over the picture ----

  openMini() {
    const { list } = live;
    const rowH = dp(62);
    const track = h('div.vtrack', { style: `height:${list.length * rowH}px` });
    const view = h('div.vscroll.fade', null, track);
    const box = h('div.mini', null, h('div.title-l', null, live.filter.label), view);
    const rows = new Map();
    let at = Math.max(0, live.index);
    const current = at;
    const draw = () => {
      const height = view.clientHeight;
      const y = clamp((at - 3) * rowH, 0, Math.max(0, list.length * rowH - height));
      track.style.transform = `translateY(${-y}px)`;
      const first = Math.max(0, Math.floor(y / rowH) - 1);
      const last = Math.min(list.length, Math.ceil((y + height) / rowH) + 1);
      for (const [i, r] of rows) {
        if (i >= first && i < last) continue;
        r.el.remove();
        rows.delete(i);
      }
      for (let i = first; i < last; i += 1) {
        const c = list[i];
        let r = rows.get(i);
        if (!r) {
          r = { on: h('div.sup.body-s.one') };
          r.el = h('div.li', { class: i === current ? 'sel' : '', style: `top:${i * rowH}px` }, h('div.num.label-l', null, c.number), h('div.lg', null, c.logo && img(c.logo)),
            h('div.grow', null, h('div.label-l.one', null, c.name), r.on));
          rows.set(i, r);
          track.append(r.el);
        }
        const p = guide.at(c);
        r.on.textContent = (p && p.title) || 'No guide information';
        r.el.classList.toggle('focus', i === at);
      }
      guide.want([...list.slice(at, last), ...list.slice(first, at)]);
    };
    this.mini = {
      box,
      draw,
      key: (k) => {
        if (k === 'down' || k === 'up') at = clamp(at + (k === 'down' ? 1 : -1), 0, list.length - 1);
        else if (k === 'chdown' || k === 'chup') at = clamp(at + (k === 'chdown' ? 8 : -8), 0, list.length - 1);
        else if (k === 'ok' || k === 'long') {
          this.closeMini();
          if (list[at].key === live.channel.value.key) this.banner();
          else live.tune(list[at]);
          return;
        } else return;
        draw();
      },
    };
    clear(this.bannerBox);
    this.el.append(box);
    draw();
    track.classList.add('instant');
    track.getBoundingClientRect();
  }

  closeMini() {
    this.mini.box.remove();
    this.mini = null;
  }

  /** Audio tracks, subtitles and favorites (holding OK). */
  openOptions() {
    const p = player();
    const c = live.channel.value;
    const done = (f) => () => {
      f();
      if (this.panel) this.panel.close();
    };
    const playing = p.current('AUDIO');
    const audio = p.audio();
    const texts = p.texts();
    const name = (t, i) => t.language || `Track ${i + 1}`;
    const fav = iptv.favorites.has(c.key);
    clear(this.bannerBox);
    this.panel = panel(this.el, 'Audio & subtitles', [
      { header: 'Audio' },
      ...audio.map((t, i) => ({ title: name(t, i), sub: t.codec, selected: t.index === playing, ok: done(() => p.pickAudio(t.index)) })),
      { header: 'Subtitles' },
      { title: 'Off', selected: live.text == null, ok: done(() => p.pickText(live.text = null)) },
      ...texts.map((t, i) => ({ title: name(t, i), sub: t.codec, selected: t.index === live.text, ok: done(() => p.pickText(live.text = t.index)) })),
      { header: 'Channel' },
      { title: fav ? 'Remove from favorites' : 'Add to favorites', sub: c.name, ok: done(() => iptv.toggleFavorite(c)) },
    ], { onClose: () => { this.panel = null; focus.clear(); } });
  }

  // ---- the remote ----

  key(k) {
    if (this.panel) return false;
    if (k === 'back') return false;
    if (this.mini) {
      this.mini.key(k);
      return true;
    }
    const up = settings.get('upIsNext') ? 1 : -1;
    if (/^\d$/.test(k)) this.digit(k);
    else if (k === 'up') live.step(up);
    else if (k === 'down') live.step(-up);
    else if (k === 'chup') live.step(1);
    else if (k === 'chdown') live.step(-1);
    else if (k === 'lastch') {
      if (live.last) live.tune(live.last);
    } else if (k === 'ok') this.openMini();
    else if (k === 'long') this.openOptions();
    else this.banner();
    return true;
  }

  digit(d) {
    this.typed = ((this.typed || '') + d).slice(0, 5);
    this.entry.textContent = this.typed;
    this.entry.style.display = '';
    clearTimeout(this.entryTimer);
    this.entryTimer = setTimeout(() => {
      const n = Number(this.typed);
      this.typed = '';
      this.entry.style.display = 'none';
      const c = live.list.find((x) => x.number === n);
      if (c) live.tune(c);
    }, NUMBER_MS);
  }

  back() {
    if (this.panel) this.panel.close();
    else if (this.mini) this.closeMini();
    else return false;
    return true;
  }

  close() {
    clearTimeout(this.seenTimer);
    clearTimeout(this.bannerTimer);
    clearTimeout(this.entryTimer);
    clearTimeout(this.subTimer);
    live.subtitle = null;
  }
}
