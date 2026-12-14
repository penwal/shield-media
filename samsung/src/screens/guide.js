// The live TV guide, its search, and catch-up: iptv/ui/GuideScreen.kt and LiveSearch.kt.
import { ALL, FAVORITES, groupFilter, guide, iptv } from '../iptv/repository.js';
import { live } from '../iptv/live.js';
import { PlayerPage } from '../player/screen.js';
import { clamp, clear, h, icon, img } from '../ui/dom.js';
import { focus, vscroll } from '../ui/focus.js';
import { Page, nav } from '../ui/nav.js';
import { button, chip, dp, listItem, message, panel, pinPad, skeleton, textBox } from '../ui/parts.js';
import { LivePage } from './live.js';
import { AddSourcePage } from './sources.js';

const SLOT = 30 * 60000;
const SLOTS = 2;
const WINDOW = SLOT * SLOTS;
const DAY = 86400000;
const snap = (t) => t - (t % SLOT);
export const time = (t) => new Date(t).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });
export const logo = (c, cls = 'lg') => h(`div.${cls}`, null, c.logo && img(c.logo));
const airing = (p, now = Date.now()) => !!p && now >= p.start && now < p.stop;

export class GuidePage extends Page {
  constructor() {
    super('guide');
    this.filter = ALL;
    this.row = 0;
    this.at = Date.now();
    this.from = snap(Date.now());
  }

  start() {
    this.on(iptv.changed, () => this.reload());
    this.on(guide.changed, () => this.active && this.grid && this.draw());
    this.on(live.channel, () => this.grid && this.drawPanel());
    this.on(live.state, () => this.grid && this.drawSlot());
    this.every(30000, () => this.active && this.grid && this.draw());
    this.reload();
  }

  reload() {
    const keep = this.channels && this.channels[this.row] && this.channels[this.row].key;
    const list = iptv.channels(this.filter);
    this.channels = list;
    const prompt = (title, body, label, ok) => {
      this.grid = null;
      nav.hole(null);
      clear(this.el, message(title, body, button(label, ok, { primary: true })));
      focus.clear();
      this.claim();
    };
    if (!list) {
      this.grid = null;
      clear(this.el, h('div', { style: 'padding-top:12.5rem' }, skeleton(true)));
    } else if (!iptv.source) {
      prompt('Add your Live TV', 'Sign in with an Xtream Codes account or add an M3U playlist to see channels and the TV guide here.', 'Add a source', () => nav.push(new AddSourcePage()));
    } else if (!list.length) {
      const fav = this.filter.key === 'fav';
      const failed = !iptv.all.length && iptv.sync.value.is === 'failed';
      if (failed) prompt("Couldn't load your channels", iptv.sync.value.step, 'Try again', () => iptv.refresh(iptv.activeId));
      else prompt(fav ? 'No favorites yet' : 'No channels', fav ? 'Hold OK on a channel in the guide to add it here.' : `This source has no channels in "${this.filter.label}".`, 'Show all channels', () => this.show(ALL));
    } else {
      const same = list.findIndex((c) => c.key === keep);
      this.row = same >= 0 ? same : clamp(this.row, 0, list.length - 1);
      this.past = list.some((c) => c.catchupDays > 0) ? DAY : 2 * 3600000;
      if (!this.grid) this.build();
      this.rows.forEach((r) => r.el.remove());
      this.rows.clear();
      this.chipText.textContent = this.filter.label;
      this.draw();
    }
  }

  show(filter) {
    this.filter = filter;
    this.row = 0;
    this.channels = null;
    this.reload();
  }

  build() {
    this.rows = new Map();
    this.chipText = h('span');
    this.chip = h('div.chip.label-l.g-chip', { f: { ok: () => this.openGroups() } }, this.chipText);
    this.ruler = h('div.ruler.label-l');
    this.grid = h('div.g-rows', { f: { first: true, ok: () => this.choose(), long: () => this.openMenu(), key: (k) => this.gridKey(k), focus: () => this.draw(), blur: () => setTimeout(() => this.grid && this.active && this.draw(), 0) } });
    this.line = h('div.nowline');
    this.clock = h('div.title-l');
    this.slot = h('div.slot');
    this.details = h('div.col', { style: 'min-height:0;padding-bottom:1.5rem' });
    clear(this.el, h('div.guide', null, this.chip, this.ruler, this.grid, this.line,
      h('div.g-panel', null, h('div.head', null, chip('Search', () => this.openSearch(), { icon: 'search' }), this.clock), this.slot, this.details)));
    focus.clear();
    this.claim();
  }

  // ---- drawing ----

  /** Its programmes, or half-hour blocks so a row without any can still be moved along. */
  blocks(c) {
    const real = guide.of(c);
    if (real && real.length) return real;
    return Array.from({ length: 12 }, (_, i) => ({ start: this.from + (i - 4) * SLOT, stop: this.from + (i - 3) * SLOT, title: '', loading: !real }));
  }
  get channel() { return this.channels && this.channels[this.row]; }
  /** What's under the highlight, real or not. */
  get block() { return this.channel && this.blocks(this.channel).find((p) => this.at >= p.start && this.at < p.stop); }
  get program() {
    const b = this.block;
    return b && b.title ? b : null;
  }

  draw() {
    const now = Date.now();
    const rowH = dp(60);
    const height = this.grid.clientHeight || 900;
    const first = clamp(this.row - 2, 0, Math.max(0, this.channels.length - Math.floor(height / rowH)));
    const last = Math.min(this.channels.length, first + Math.ceil(height / rowH) + 1);
    const on = focus.current === this.grid;
    const strip = this.grid.clientWidth - dp(28 + 200 - 28 + 16 + 28);
    const perMs = strip / WINDOW;
    const seen = new Set();
    for (let i = first; i < last; i += 1) {
      const c = this.channels[i];
      let r = this.rows.get(c.key);
      if (!r) {
        r = { strip: h('div.g-strip') };
        r.el = h('div.g-row', null, h('div.g-ch', null, h('div.num.label-m.faint', null, c.number), logo(c),
          h('div.label-l.l2.grow', null, c.name), iptv.favorites.has(c.key) && icon('heart')), r.strip);
        this.rows.set(c.key, r);
        this.grid.append(r.el);
      }
      seen.add(c.key);
      r.el.style.transform = `translateY(${(i - first) * rowH}px)`;
      const here = on && i === this.row;
      r.el.classList.toggle('on', here);
      const cells = this.blocks(c).filter((p) => p.stop > this.from && p.start < this.from + WINDOW).map((p) => {
        const x = (Math.max(p.start, this.from) - this.from) * perMs;
        const w = (Math.min(p.stop, this.from + WINDOW) - Math.max(p.start, this.from)) * perMs - dp(4);
        if (w <= 0) return null;
        const hot = here && this.at >= p.start && this.at < p.stop;
        return h('div.g-p.title-s', { class: `${hot ? 'focus' : airing(p, now) && p.title ? 'live' : ''} ${p.title ? '' : 'none'}`, style: `left:${x}px;width:${w}px` },
          iptv.hasCatchup(c, p, now) && icon('rotate_ccw'), h('span.one', null, p.title || (p.loading ? '' : 'No information')));
      });
      clear(r.strip, cells);
    }
    for (const [key, r] of this.rows) {
      if (seen.has(key)) continue;
      r.el.remove();
      this.rows.delete(key);
    }
    clear(this.ruler, Array.from({ length: SLOTS }, (_, i) => h('span', { style: `left:${i * SLOT * perMs}px` }, time(this.from + i * SLOT))));
    const there = now >= this.from && now < this.from + WINDOW;
    this.line.style.display = there ? '' : 'none';
    this.line.style.left = `${dp(228) + (now - this.from) * perMs}px`;
    this.clock.textContent = time(now);
    this.drawPanel();
    // The rows on screen first, then a few either way.
    guide.want([...this.channels.slice(this.row, last), ...this.channels.slice(first, this.row), ...this.channels.slice(last, last + 6)]);
  }

  drawPanel() {
    const c = this.channel;
    const p = this.program;
    const now = Date.now();
    const playing = live.channel.value;
    const note = playing && c && playing.key === c.key && focus.current === this.grid ? 'OK for full screen' : playing ? `Now playing  ${playing.number}  ${playing.name}` : c ? `OK to watch ${c.name}` : '';
    clear(this.details, h('div.label-m.muted.one', { style: 'padding-top:.375rem;flex:none' }, note),
      h('div.title-l.l2', { style: 'margin-top:.875rem;flex:none' }, p ? p.title : c ? c.name : ''),
      p && h('div.row', { style: 'gap:.625rem;padding-top:.375rem;flex:none' }, !airing(p, now) && iptv.hasCatchup(c, p, now) && h('div.tag.cu.label-s', null, 'CATCH-UP'),
        airing(p, now) && h('div.tag.label-s', null, 'LIVE'), h('div.label-l.muted.one', null, `${time(p.start)} – ${time(p.stop)}  ·  ${Math.round((p.stop - p.start) / 60000)} min`)),
      p && h('div.label-l.faint.one', { style: 'padding-top:.25rem;flex:none' }, c.name),
      p && p.desc && h('div.body-m.muted.l8', { style: 'margin-top:.625rem' }, p.desc),
      c && !p && guide.of(c) && h('div.body-m.faint', { style: 'padding-top:.375rem' }, 'No guide information'));
    this.drawSlot();
  }

  /** The window: the live picture (which is under the page, seen through a hole), or the channel's logo. */
  drawSlot() {
    const c = this.channel;
    const { buffering, failed } = live.state.value;
    const key = live.on ? `live${buffering}${failed}` : c && c.key;
    if (key !== this.slotKey || !this.slot.firstChild) {
      this.slotKey = key;
      this.slot.classList.toggle('tv', live.on);
      clear(this.slot, live.on ? (failed ? h('div.label-m.muted', null, 'Not available') : buffering && h('div.spinner')) : c && c.logo && img(c.logo));
    }
    if (!this.active) return;
    if (!live.on) {
      nav.hole(null);
      return;
    }
    const r = this.slot.getBoundingClientRect();
    const area = { x: r.left, y: r.top, w: r.width, h: r.height };
    nav.hole(area);
    if (!live.area || live.area.x !== area.x || live.area.w !== area.w) live.place(area);
  }

  // ---- the remote ----

  gridKey(k) {
    if (k === 'down') this.move(1);
    else if (k === 'up') {
      if (this.row === 0) focus.set(this.chip);
      else this.move(-1);
    } else if (k === 'chup') this.move(-6);
    else if (k === 'chdown') this.move(6);
    else if (k === 'right') {
      // On the timeline's far side: over to Search.
      this.go((this.block || { stop: snap(this.at) + SLOT }).stop);
    } else if (k === 'left') return this.go((this.block || { start: snap(this.at) }).start - 1);
    else return false;
    return true;
  }

  move(by) {
    this.row = clamp(this.row + by, 0, this.channels.length - 1);
    this.draw();
  }

  /** Moves the highlight to [t], scrolling the timeline in half hours. False at its start: Left opens the menu. */
  go(t) {
    if (t < snap(Date.now()) - this.past) return false;
    this.at = t;
    while (this.at >= this.from + WINDOW - SLOT / 2) this.from += SLOT;
    while (this.at < this.from) this.from -= SLOT;
    this.draw();
    return true;
  }

  key(k) {
    if (k !== 'search' && k !== 'guide') return false;
    if (k === 'search' && this.grid && !focus.scopes.length) this.openSearch();
    return true;
  }

  choose() {
    const c = this.channel;
    const p = this.program;
    const archive = p && iptv.catchupUrl(c, p);
    if (archive) this.archive(c, p, archive);
    else this.watch(c);
  }

  /** With live TV in the window, OK on another channel plays it there; OK on the same one goes full screen. */
  watch(c, { full = false, filter = this.filter } = {}) {
    const there = live.on && !full && live.channel.value.key !== c.key;
    live.open(c, filter);
    if (!there) nav.push(new LivePage());
  }

  archive(c, p, url) {
    live.stop();
    nav.push(new PlayerPage(archiveSource(c, p, url)));
  }

  resume() {
    const c = live.channel.value;
    const i = c && this.channels ? this.channels.findIndex((x) => x.key === c.key) : -1;
    if (i >= 0) this.row = i;
    if (Date.now() > this.from + WINDOW) {
      this.at = Date.now();
      this.from = snap(this.at);
    }
    live.area = null;
    if (this.grid) this.draw();
  }

  openGroups() {
    const { locked } = iptv;
    const options = [ALL, FAVORITES, ...iptv.groups().map(groupFilter)].map((f) => ({
      title: f.label, sub: locked.has(f.group) ? 'Locked' : null, selected: f.key === this.filter.key,
      // Hold OK on a group to lock or unlock it (the first time, that sets up a PIN).
      long: f.group && (() => {
        this.panel.close(false);
        if (!iptv.hasPin) {
          this.pin('Choose a 4-digit parental PIN', (pin) => {
            iptv.setPin(pin);
            iptv.setLocked(f.group, true);
            return true;
          }, () => this.openGroups());
        } else {
          this.pin(`PIN to ${locked.has(f.group) ? 'unlock' : 'lock'} ${f.group}`, (pin) => iptv.unlock(pin) && (iptv.setLocked(f.group, !locked.has(f.group)), true), () => this.openGroups());
        }
      }),
      ok: () => {
        this.panel.close(false);
        if (locked.has(f.group) && iptv.hasPin && !iptv.unlocked) {
          this.pin(`PIN for ${f.label}`, (pin) => iptv.unlock(pin), (ok) => (ok ? this.show(f) : this.openGroups()));
        } else {
          focus.set(this.grid);
          this.show(f);
        }
      },
    }));
    this.panel = panel(this.el, 'Channel groups', options, { empty: 'No groups', onClose: () => { this.panel = null; } });
  }

  openMenu() {
    const c = this.channel;
    const p = this.program;
    const archive = p && iptv.catchupUrl(c, p);
    const set = p && iptv.reminder(c, p);
    const option = (title, sub, f, selected) => ({ title, sub, selected, ok: () => { this.panel.close(); f(); } });
    const fav = iptv.favorites.has(c.key);
    this.panel = panel(this.el, p ? p.title : c.name, [
      option(`Watch ${c.name}`, 'Live', () => this.watch(c, { full: true })),
      archive && option('Watch from the start', p.title, () => this.archive(c, p, archive)),
      p && p.start > Date.now() && option(set ? 'Cancel reminder' : 'Remind me', p.title, () => iptv.toggleReminder(c, p), !!set),
      option(fav ? 'Remove from favorites' : 'Add to favorites', c.name, () => iptv.toggleFavorite(c), fav),
    ].filter(Boolean), { onClose: () => { this.panel = null; } });
  }

  /** The PIN pad over everything. [check](pin) -> right or not; then [done](true), or (false) if it was cancelled. */
  pin(title, check, done) {
    const box = h('div.layer', { style: 'background:rgba(10,11,15,.97)' }, h('div.center', { style: 'background:none' }, pinPad(title, async (pin) => {
      if (!check(pin)) return 'Wrong PIN';
      this.closeLayer(true);
      return null;
    })));
    this.layer(box, done);
    focus.first(box);
  }

  layer(box, done = () => {}) {
    this.over = { box, done };
    this.el.append(box);
    focus.push(box);
  }

  closeLayer(ok = false) {
    const { box, done } = this.over;
    this.over = null;
    focus.pop(box);
    box.remove();
    if (this.grid) focus.set(this.grid);
    done(ok);
  }

  back() {
    if (this.over) this.closeLayer();
    else if (this.panel) this.panel.close();
    else return false;
    return true;
  }

  // ---- search: channels, and shows in the guide ----

  openSearch() {
    const results = h('div', { style: 'position:absolute;left:0;right:0;bottom:0;top:6rem;overflow:hidden' });
    const box = h('div.layer', { style: 'background:var(--bg)' });
    const intro = () => clear(results, message('Search Live TV', 'Find a channel by name or number, or a show in the TV guide.'));
    let timer = 0;
    let asked = '';
    const field = textBox({ search: true, placeholder: 'Search channels and the TV guide', first: true, onInput: (q) => {
      clearTimeout(timer);
      asked = q.trim();
      if (!asked) {
        intro();
        return;
      }
      timer = setTimeout(async () => {
        const mine = asked;
        const found = await iptv.search(mine);
        if (mine === asked && this.over && this.over.box === box) this.drawResults(results, found, mine);
      }, 350);
    } });
    box.append(field, results);
    intro();
    this.layer(box);
    focus.set(field);
    field.input.focus();
  }

  drawResults(el, { channels, programs }, q) {
    if (!channels.length && !programs.length) {
      clear(el, message('No results', `No channel or show in the guide matches “${q}”.`));
      return;
    }
    const now = Date.now();
    const go = (f) => () => {
      this.closeLayer();
      f();
    };
    const label = (t) => h('div.seclabel.label-s', null, t);
    const favorites = iptv.favorites;
    const list = vscroll(h('div.vtrack', { style: 'padding:0 3.5rem 5rem' },
      channels.length > 0 && label('Channels'),
      channels.map((c) => {
        const p = guide.at(c, now);
        return listItem(`${c.number}   ${c.name}`, { lead: logo(c), sub: p && p.title ? `Now: ${p.title}` : c.group, ok: go(() => this.watch(c, { full: true, filter: ALL })), trail: favorites.has(c.key) && icon('heart', 'heart') });
      }),
      programs.length > 0 && label('In the TV guide'),
      programs.map(([c, p]) => {
        const archive = iptv.catchupUrl(c, p, now);
        const trail = h('span');
        const status = () => clear(trail, airing(p, now) ? h('div.tag.label-s', null, 'LIVE') : archive ? 'Watch from the start' : iptv.reminder(c, p) ? 'Reminder set' : 'Remind me');
        status();
        const watch = go(() => this.watch(c, { full: true, filter: ALL }));
        return listItem(p.title, {
          lead: logo(c), sub: `${c.name}  ·  ${when(p, now)}`, trail, long: watch,
          ok: p.start > now ? () => { iptv.toggleReminder(c, p); status(); } : archive ? go(() => this.archive(c, p, archive)) : watch,
        });
      })), dp(120), { onlyWhenHidden: true });
    clear(el, h('div.vscroll', null, list));
  }

  close() {
    nav.hole(null);
    live.stop();
  }
}

/** "On now, until 11:00 PM", "Today 9:30 PM – 11:00 PM", "Tomorrow …", "Friday …". */
function when(p, now) {
  if (airing(p, now)) return `On now, until ${time(p.stop)}`;
  const d = new Date(p.start);
  const midnight = (t) => new Date(t).setHours(0, 0, 0, 0);
  const days = Math.round((midnight(p.start) - midnight(now)) / DAY);
  const name = { 0: 'Today', 1: 'Tomorrow', [-1]: 'Yesterday' }[days] || d.toLocaleDateString('en-US', { weekday: 'long' });
  return `${name} ${time(p.start)} – ${time(p.stop)}`;
}

/** A past programme from the provider's archive, for the player screen. */
function archiveSource(c, p, url) {
  const track = (kind) => function options() {
    const pl = this.p;
    const on = pl.current(kind);
    const all = kind === 'AUDIO' ? pl.audio() : pl.texts();
    const list = all.map((t) => ({ title: t.language || `Track ${all.indexOf(t) + 1}`, sub: t.codec, selected: kind === 'AUDIO' ? t.index === on : t.index === this.text, ok: () => {
      if (kind === 'AUDIO') pl.pickAudio(t.index);
      else pl.pickText(this.text = t.index);
    } }));
    return kind === 'AUDIO' ? list : [{ title: 'Off', selected: this.text == null, ok: () => pl.pickText(this.text = null) }, ...list];
  };
  return {
    title: `${c.name}  ·  ${p.title}`,
    durationMs: 0,
    markers: [],
    text: null,
    errorHelp: "Your provider's archive may not have this one.",
    open: async (ms) => ({ url, startMs: ms, label: 'Catch-up', userAgent: iptv.userAgent }),
    fallback: () => false,
    seekable: () => true,
    ready(pl) { this.p = pl; },
    audio: track('AUDIO'),
    subtitles: track('TEXT'),
    report() {},
    next: async () => null,
    close() {},
  };
}
