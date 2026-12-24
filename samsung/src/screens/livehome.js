// Live TV's front page: the channel that's highlighted plays at the top, over rows of what's on.
// iptv/ui/LiveHomeScreen.kt.
import { ALL, FAVORITES, guide, iptv } from '../iptv/repository.js';
import { art, network, niceName, showName, titleKey } from '../iptv/art.js';
import { live } from '../iptv/live.js';
import { settings } from '../store.js';
import { clear, h, icon, img } from '../ui/dom.js';
import { focus, hscroll, vscroll } from '../ui/focus.js';
import { nav } from '../ui/nav.js';
import { button, dp, logoLine, message, skeleton } from '../ui/parts.js';
import { AddSourcePage } from './sources.js';
import { TABS, TvPage, airing, logo, time } from './tv.js';

/** Moving along a row passes over cards: the top follows once the remote has slowed down. */
const FOCUS_REST_MS = 200;
/** How long its artwork shows before the channel plays in its place. */
const SETTLE_MS = 2300;
/** Shorter than this isn't a film, whatever shares its name. */
const FILM_MS = 65 * 60000;
const SOON_MS = 3 * 3600000;
const POOL = 120;
const SPORTS = /\b(sports?|nfl|nba|mlb|nhl|wnba|mls|ncaa\w*|ufc|soccer|football|boxing|ppv)\b/i;
/** News channels, which lead the News row. */
const NEWS = ['foxnews', 'cnn', 'msnbc', 'msnow', 'cnbc', 'foxbusiness', 'newsmax', 'newsnation', 'bloomberg', 'bbcnews', 'bbcworldnews', 'abcnewslive', 'nbcnewsnow', 'cbsnews', 'weather'];
/** Networks worth asking about first when there are thousands of channels. */
const NETWORKS = ['espn', 'espn2', 'tnt', 'tbs', 'usa', 'fx', 'amc', 'foxnews', 'cnn', 'msnbc', 'hgtv', 'food', 'discovery', 'history', 'bravo', 'comedycentral', 'paramount', 'syfy', 'ae', 'tlc', 'freeform', 'fxx', 'fxm', 'tcm', 'hbo', 'hbo2',
  'showtime', 'starz', 'cinemax', 'mgm', 'foxsports1', 'fs1', 'foxsports2', 'fs2', 'nfl', 'nba', 'mlb', 'nhl', 'golf', 'tennis', 'cbssports', 'espnu', 'espnews', 'sec', 'acc', 'bigten', 'abc', 'cbs', 'nbc', 'fox', 'cw', 'pbs', 'disney', 'nickelodeon',
  'nick', 'cartoon', 'disneyjr', 'disneyxd', 'nickjr', 'nationalgeographic', 'natgeo', 'natgeowild', 'animalplanet', 'travel', 'science', 'investigationdiscovery', 'id', 'oxygen', 'lifetime', 'hallmark', 'hallmarkmovies', 'own', 'bet', 'mtv', 'vh1', 'cmt',
  'tvland', 'trutv', 'we', 'e', 'ifc', 'sundance', 'gsn', 'cnbc', 'foxbusiness', 'hln', 'weather', 'motortrend', 'vice', 'reelz', 'fyi', 'ion', 'metv'];

/** A row whose cards come and go as the guide loads, without moving the one that's highlighted. */
class Shelf {
  constructor(title) {
    this.cards = new Map();
    this.track = hscroll(h('div.htrack'), dp(56), { clientWidth: 1920 - dp(80) });
    this.el = h('div.crow', { 'data-row': true, style: 'display:none' }, h('div.title-l', null, title), this.track);
  }

  /** [items]: {key, make}. */
  set(items) {
    const held = this.track.contains(focus.current);
    const wanted = new Map(items.map((i) => [i.key, i]));
    const order = held ? [...[...this.cards.keys()], ...[...wanted.keys()].filter((k) => !this.cards.has(k))] : [...wanted.keys()];
    const now = [...this.cards.keys()];
    if (order.length === now.length && order.every((k, i) => k === now[i])) return;
    const next = new Map(order.map((k) => [k, this.cards.get(k) || wanted.get(k).make()]));
    for (const [k, el] of this.cards) if (!next.has(k)) el.remove();
    [...next.values()].forEach((el, i) => { if (this.track.children[i] !== el) this.track.insertBefore(el, this.track.children[i] || null); });
    this.cards = next;
    this.el.style.display = next.size ? '' : 'none';
  }
}

export class LiveHomePage extends TvPage {
  constructor() {
    super('livehome');
    this.tab = 'live';
  }

  start() {
    let due = 0;
    const soon = (ms) => () => {
      if (due) return;
      due = setTimeout(() => {
        due = 0;
        if (this.shelves && nav.pages.includes(this)) this.fill();
      }, ms);
    };
    this.cleanup.push(() => clearTimeout(due), () => clearTimeout(this.timer), () => clearTimeout(this.resting));
    this.on(iptv.changed, () => this.reload());
    this.on(guide.changed, soon(500));
    this.on(art.changed, () => {
      if (this.shelves) this.choose();
      soon(100)();
    });
    this.on(live.state, () => this.stage());
    this.on(live.channel, () => this.stage());
    this.every(30000, () => this.active && this.shelves && this.fill());
    this.reload();
    art.load();
  }

  reload() {
    const list = iptv.channels(ALL);
    const prompt = (title, body, label, ok) => {
      this.shelves = null;
      nav.hole(null);
      clear(this.el, message(title, body, button(label, ok, { primary: true })));
      focus.clear();
      this.claim();
    };
    if (!list) {
      this.shelves = null;
      clear(this.el, h('div', { style: 'padding-top:12.5rem' }, skeleton(true)));
    } else if (!iptv.source) {
      prompt('Add your Live TV', 'Sign in with an Xtream Codes account or add an M3U playlist to see channels and the TV guide here.', 'Add a source', () => nav.push(new AddSourcePage()));
    } else if (!list.length) {
      if (!iptv.all.length && iptv.sync.value.is === 'failed') prompt("Couldn't load your channels", iptv.sync.value.step, 'Try again', () => iptv.refresh(iptv.activeId));
      else prompt('No channels', 'Every channel group is turned off or locked.', 'Open the guide', () => this.openTab('guide'));
    } else {
      this.list = list;
      this.byKey = new Map(list.map((c) => [c.key, c]));
      this.choose();
      if (!this.shelves) this.build();
      this.fill();
    }
  }

  /** The channels these rows are made from: asking about thousands would take a panel minutes. */
  choose() {
    const pick = new Map();
    const seen = new Set();
    const add = (c) => {
      const id = c && (c.epgId || c.key);
      if (!c || pick.size >= POOL || seen.has(id)) return;
      seen.add(id);
      pick.set(c.key, c);
    };
    const favorites = iptv.favorites;
    const regular = this.list.filter((c) => !iptv.is247(c.group));
    const guided = regular.some((c) => c.epgId) ? regular.filter((c) => c.epgId) : regular;
    this.recent = iptv.recent.map((k) => this.byKey.get(k)).filter(Boolean);
    this.liked = this.list.filter((c) => favorites.has(c.key));
    this.recent.slice(0, 10).forEach(add);
    this.liked.slice(0, 20).forEach(add);
    const known = new Map();
    guided.forEach((c) => {
      const n = network(c.name);
      if (n && !known.has(n)) known.set(n, c);
    });
    [...NETWORKS.slice(0, 70), ...NEWS].forEach((n) => add(known.get(n)));
    guided.filter((c) => SPORTS.test(c.group)).slice(0, 25).forEach(add);
    guided.forEach(add);
    this.pool = [...pick.values()];
    // A different handful of 24/7 channels every day.
    const day = Math.floor(Date.now() / 86400000);
    const loops = this.list.filter((c) => iptv.is247(c.group));
    const step = Math.max(1, Math.floor(loops.length / 24));
    const turned = Array.from({ length: step }, (_, k) => loops.filter((c, i) => i % step === (k + day) % step)).flat();
    const shows = new Set();
    this.loops = [...turned.filter((c) => art.known(c)), ...turned].filter((c) => {
      const k = titleKey(showName(c.name).replace(/\s+\d{1,2}$/, '')) || c.key;
      return !shows.has(k) && shows.add(k);
    }).slice(0, 24);
  }

  build() {
    this.shelves = {
      liked: new Shelf('Favorite channels'), recent: new Shelf('Continue watching live'), now: new Shelf('On now'), sports: new Shelf('Live sports'),
      movies: new Shelf('Movies on now'), news: new Shelf('News'), soon: new Shelf('Starting soon'), loops: new Shelf('24/7 channels'),
    };
    this.picture = h('div.lh-stage');
    this.hero = h('div.lh-hero');
    this.air = h('div.on-air.label-m');
    this.words = h('div');
    this.watchBtn = button('Watch live', () => this.act(), { primary: true, icon: 'play', solid: true, first: true, long: () => this.menu(this.now.c, this.now.p) });
    this.heart = h('div.btn.round', { f: { ok: () => iptv.toggleFavorite(this.now.c) } }, icon('heart'));
    this.line = h('div.lh-line');
    this.hero.append(this.air, this.words, h('div.btns', { 'data-row': true }, this.watchBtn, this.heart), this.line);
    const track = vscroll(h('div.vtrack', null, Object.values(this.shelves).map((s) => s.el)), dp(50));
    clear(this.el, this.picture, this.bar('live'), this.hero, h('div.lh-rows', null, track));
    // Up and down always land on the main button and the open tab, wherever the highlight was.
    const bar = this.el.querySelector('.tv-bar');
    bar._nav = (dir) => dir === 'down' && this.watchBtn;
    this.hero._nav = (dir) => dir === 'up' && bar.querySelector('.sel');
    track._nav = (dir, cur) => dir === 'up' && Object.values(this.shelves).find((s) => s.cards.size).track.contains(cur) && this.watchBtn;
    this.shown = null;
    const playing = live.channel.value;
    this.show(playing || this.recent[0] || this.pool[0] || this.list[0]);
    focus.clear();
    this.claim();
  }

  /** One of each show, however many channels have it. */
  distinct(list) {
    const seen = new Set();
    return list.filter(({ p }) => {
      const k = titleKey(p.title);
      return !seen.has(k) && seen.add(k);
    });
  }

  fill() {
    const t = Date.now();
    guide.want([this.now.c, ...this.liked.slice(0, 20), ...this.pool]);
    const on = this.pool.map((c) => ({ c, p: guide.at(c, t) })).filter(({ p }) => p && p.title);
    const pictured = (list) => [...list.filter(({ c, p }) => art.of(p.title, c)), ...list.filter(({ c, p }) => !art.of(p.title, c))];
    const next = this.pool.flatMap((c) => (guide.of(c) || []).filter((p) => p.title && p.start > t && p.start < t + SOON_MS && p.title !== (guide.at(c, t) || {}).title).slice(0, 1).map((p) => ({ c, p }))).sort((a, b) => a.p.start - b.p.start);
    const cards = (list, filter = ALL) => list.map(({ c, p }) => ({ key: `${c.key} ${p ? p.start : ''} ${this.art(c, p) ? 1 : 0}`, make: () => this.tile(c, p, filter) }));
    const s = this.shelves;
    const now = this.distinct(pictured(on)).slice(0, 24);
    s.now.set(now.length ? [...cards(now), { key: 'all', make: () => this.allTile() }] : []);
    s.soon.set(this.distinct(pictured(next).slice(0, 14).sort((a, b) => a.p.start - b.p.start)).map(({ c, p }) => ({ key: `${c.key} ${p.start}`, make: () => this.soonTile(c, p) })));
    const with_ = (c) => ({ c, p: guide.at(c, t) });
    s.liked.set(cards(this.liked.slice(0, 40).map(with_), FAVORITES));
    s.sports.set(cards(this.distinct(pictured(on.filter(({ c, p }) => art.isSport(p.title, c) || SPORTS.test(c.group)))).slice(0, 24)));
    s.movies.set(cards(this.distinct(on.filter(({ c, p }) => art.isMovie(p.title, c) && p.stop - p.start >= FILM_MS)).slice(0, 24)));
    const newsy = ({ c }) => NEWS.includes(network(c.name));
    const news = pictured(on.filter((x) => newsy(x) || (art.isNews(x.p.title, x.c) && !art.isSport(x.p.title, x.c))));
    s.news.set(cards(this.distinct([...news.filter(newsy), ...news.filter((x) => !newsy(x))]).slice(0, 24)));
    s.recent.set(cards(this.recent.slice(0, 15).map(with_)));
    s.loops.set(cards(this.loops.map((c) => ({ c, p: null }))));
    // The programme at the top has loaded, or a new one has begun.
    if (!this.now.p || (this.now.live && !airing(this.now.p, t))) this.now.p = guide.at(this.now.c, t);
    this.draw();
  }

  art(c, p) { return (p && art.of(p.title, c)) || (iptv.is247(c.group) ? art.ofShow(c) : null); }
  name(c) { return iptv.is247(c.group) ? showName(c.name) : niceName(c.name); }

  tile(c, p, filter) {
    const picture = this.art(c, p);
    const title = p && p.title ? p.title : this.name(c);
    const watch = () => this.watch(c, { full: true, filter });
    return h('div.card.wide.tile', { f: { ok: watch, long: () => this.menu(c, p), focus: () => this.rest(c, p) } },
      h('div.art', null, h('div.name.title-m', null, h('span.l3', null, title)), picture ? img(picture) : this.mark(c),
        p && h('div.prog', null, h('i', { style: `width:${Math.min(100, ((Date.now() - p.start) / (p.stop - p.start)) * 100)}%` }))),
      h('div.cap', null, h('div.title-s.one', null, title), logoLine(p ? `${this.name(c)}  ·  until ${time(p.stop)}` : iptv.is247(c.group) ? 'On all day' : 'Live', c.logo)));
  }

  /** The channel's logo over its name, which is what's left if the logo doesn't load. */
  mark(c) {
    const el = c.logo && logo(c);
    if (el) el.firstChild.onerror = () => el.remove();
    return el;
  }

  allTile() {
    return h('div.card.wide.tile.all', { f: { ok: () => this.openTab('guide') } }, h('div.art', null, h('div.name.title-m', null, 'All channels')),
      h('div.cap', null, h('div.title-s.one', null, 'All channels'), h('div.body-s.one.muted', null, `${this.list.length.toLocaleString('en-US')} in the guide`)));
  }

  soonTile(c, p) {
    const picture = this.art(c, p);
    const at = h('div.label-m.accent.one');
    const say = () => { at.textContent = `${time(p.start)}${iptv.reminder(c, p) ? '  ·  Reminder set' : ''}`; };
    say();
    return h('div.soon', { f: { ok: () => { iptv.toggleReminder(c, p); say(); this.draw(); }, long: () => this.menu(c, p), focus: () => this.rest(c, p) } },
      h('div.art', null, picture ? img(picture) : logo(c)), h('div.cap', null, h('div.title-s.l2', null, p.title), at, logoLine(this.name(c), c.logo)));
  }

  menu(c, p) { this.openMenu(c, p); }

  // ---- the top ----

  /** The remote is on [c]'s card. */
  rest(c, p) {
    clearTimeout(this.resting);
    this.resting = setTimeout(() => this.active && this.show(c, p), FOCUS_REST_MS);
  }

  /** Puts [c] at the top, and plays it once the highlight has rested there. */
  show(c, p = guide.at(c)) {
    const isLive = !p || airing(p);
    if (this.now && this.now.c.key === c.key && this.now.live === isLive && (this.now.p || {}).start === (p || {}).start) return;
    this.now = { c, p, live: isLive };
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.preview(), SETTLE_MS);
    this.draw();
  }

  preview() {
    if (!this.active || this.over || this.panel || document.hidden) return;
    const { c } = this.now;
    if (!this.now.live || !settings.get('livePreview')) {
      if (live.on && live.channel.value.key !== c.key) live.stop();
    } else {
      live.area = this.area();
      live.open(c, ALL);
    }
    this.stage();
  }

  act() {
    const { c, p } = this.now;
    if (this.now.live) this.watch(c, { full: true });
    else {
      iptv.toggleReminder(c, p);
      this.draw();
    }
  }

  draw() {
    const { c, p } = this.now;
    const t = Date.now();
    this.clock.textContent = time(t);
    clear(this.air, this.now.live ? [h('div.dot'), 'Live'] : `Starts at ${time(p.start)}`, h('span.faint', null, '•'), h('span.one', null, this.name(c)));
    clear(this.words, h(`div.headline-m.${p && p.desc ? 'one' : 'l2'}`, { style: 'margin-top:.25rem;font-weight:700' }, p && p.title ? p.title : this.name(c)),
      p && p.desc && h('div.body-m.muted.l2', { style: 'margin-top:.25rem' }, p.desc));
    this.watchBtn.querySelector('span').textContent = this.now.live ? 'Watch live' : iptv.reminder(c, p) ? 'Cancel reminder' : 'Remind me';
    this.watchBtn.firstChild.style.display = this.now.live ? '' : 'none';
    this.heart.classList.toggle('on', iptv.favorites.has(c.key));
    const left = p && Math.max(1, Math.ceil((p.stop - t) / 60000));
    clear(this.line, this.now.live && p && [h('div.label-m.muted', null, time(p.start)), h('div.line', null, h('i', { style: `width:${((t - p.start) / (p.stop - p.start)) * 100}%` })), h('div.label-m.muted', null, `${left} min left`)]);
    const url = this.art(c, p);
    const key = url || c.key;
    if (key !== this.shown) {
      this.shown = key;
      clear(this.picture, url ? img(url) : logo(c));
    }
    this.stage();
  }

  area() {
    const r = this.picture.getBoundingClientRect();
    return { x: Math.round(r.left), y: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height), square: true };
  }

  /** The picture gives way to the channel once it's really playing. */
  stage() {
    if (!this.shelves || !this.active) return;
    const { buffering, failed } = live.state.value;
    const playing = live.on && live.channel.value.key === this.now.c.key && this.now.live && !buffering && !failed;
    this.picture.classList.toggle('tv', playing);
    nav.hole(playing ? this.area() : null);
  }

  pause() {
    clearTimeout(this.timer);
    clearTimeout(this.resting);
  }

  resume() {
    if (!this.shelves) return;
    this.choose();
    const c = live.channel.value;
    if (c) {
      if (c.key !== this.now.c.key) this.show(c);
      live.place(this.area());
    }
    this.fill();
  }
}

TABS.live = () => new LiveHomePage();
