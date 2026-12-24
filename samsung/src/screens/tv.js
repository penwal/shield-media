// What the Live, Guide and Favorites tabs share: the bar at the top, a channel's menu, the PIN pad,
// search and catch-up. iptv/ui/LiveSearch.kt and parts of GuideScreen.kt.
import { ALL, guide, iptv } from '../iptv/repository.js';
import { live } from '../iptv/live.js';
import { PlayerPage } from '../player/screen.js';
import { clear, h, icon, img } from '../ui/dom.js';
import { focus, vscroll } from '../ui/focus.js';
import { Page, nav } from '../ui/nav.js';
import { chip, dp, listItem, message, panel, pinPad, textBox } from '../ui/parts.js';
import { LivePage } from './live.js';

const DAY = 86400000;
export const time = (t) => new Date(t).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });
export const logo = (c, cls = 'lg') => h(`div.${cls}`, null, c.logo && img(c.logo));
export const airing = (p, now = Date.now()) => !!p && now >= p.start && now < p.stop;

/** The tabs' screens, set by the files they're in: name -> () => page. */
export const TABS = {};
const NAMES = [['live', 'Live'], ['guide', 'Guide'], ['favorites', 'Favorites']];

export class TvPage extends Page {
  /** The bar at the top, with [tab] as the open one. */
  bar(tab) {
    this.clock = h('div.title-l', null, time(Date.now()));
    return h('div.tv-bar', { 'data-row': true }, NAMES.map(([id, label]) => h('div.tab.title-m', { class: id === tab ? 'sel' : '', f: { ok: () => (id === tab ? focus.move('down') : this.openTab(id)) } }, label)),
      h('div.grow'), chip('Search', () => this.openSearch(), { icon: 'search' }), this.clock);
  }

  /** What's playing carries on into the other tab. */
  openTab(id) {
    this.keep = true;
    nav.section(TABS[id]());
  }

  key(k) {
    if (k !== 'search' && k !== 'guide') return false;
    if (focus.scopes.length) return true;
    if (k === 'search' && iptv.all && iptv.all.length) this.openSearch();
    if (k === 'guide' && this.tab === 'live') this.openTab('guide');
    return true;
  }

  close() {
    nav.hole(null);
    if (!this.keep) live.stop();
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

  /** What can be done with a channel, or with one of its programmes. */
  openMenu(c = this.channel, p = this.program) {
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
    this.over = { box, done, back: focus.current };
    this.el.append(box);
    focus.push(box);
  }

  closeLayer(ok = false) {
    const { box, done, back } = this.over;
    this.over = null;
    focus.pop(box);
    box.remove();
    if (back && this.el.contains(back)) focus.set(back);
    else focus.first(this.el);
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
