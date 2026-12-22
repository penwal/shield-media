// Home, For You, libraries, a title's page and search: the screens in plex/ui.
import { session } from '../plex/session.js';
import { Plex, hiddenNow, isPremium, isoDay } from '../plex/library.js';
import {
  cardText, clock, credits, day, digitalLabel, duration, episodeLabel, facts, isFuture, isUpcoming, isWatched, list, progress, releaseLabel, ribbon, scores, specBadges, unwatchedCount,
} from '../plex/format.js';
import { playPlex } from '../plex/playback.js';
import { settings } from '../store.js';
import { clear, h, icon, sleep } from '../ui/dom.js';
import { focus, vscroll } from '../ui/focus.js';
import { Page, nav } from '../ui/nav.js';
import { backdrop, badge, button, card, chip, cycling, dp, listItem, message, panel, rail, row, rows, screenTitle, skeleton, text, textBox } from '../ui/parts.js';
import { SignInPage } from './account.js';

/**
 * A screen that needs Plex: shows the sign-in prompt, server choice or what went wrong until it's
 * connected, then build(). It starts over when the server or profile changes.
 */
export class PlexPage extends Page {
  start() {
    this.on(session.state, () => this.gate());
    this.gate();
  }

  gate() {
    const s = session.state.value;
    if (s.is === 'ready') {
      const plex = new Plex(s.server);
      if (this.plex && this.plex.key === plex.key) return;
      this.plex = plex;
      this.focused = null;
      clear(this.el);
      this.build();
      return;
    }
    this.plex = null;
    const show = (title, body, label, ok) => {
      clear(this.el, message(title, body, button(label, ok, { primary: true })));
      this.claim();
    };
    if (s.is === 'loading') clear(this.el, h('div', { style: 'padding-top:10rem' }, skeleton(true), skeleton()));
    else if (s.is === 'signedOut') show('Connect your Plex server', 'Sign in once and your movies and shows will appear here.', 'Sign in with Plex', () => nav.push(new SignInPage()));
    else if (s.is === 'error') show("Can't connect to Plex", s.message, 'Try again', () => session.discover());
    else {
      clear(this.el, screenTitle('Choose a server', 'Your account can see more than one Plex Media Server.'),
        h('div.list', null, s.servers.map((r) => listItem(r.name, { sub: r.owned ? 'Your server' : 'Shared with you', ok: () => session.connect(r) }))));
      this.claim();
    }
  }

  /** Runs [load], then [show] if this page is still about the same server. */
  async load(load, show, fail) {
    const { plex } = this;
    try {
      const value = await load(plex);
      if (this.plex === plex && nav.pages.includes(this)) show(value);
    } catch (e) {
      if (this.plex === plex && nav.pages.includes(this) && fail) fail(e.message || 'Unknown error');
    }
  }

  open(item) { nav.push(new DetailsPage(item.ratingKey)); }
}

function titleOrLogo(plex, m, style = 'display-s') {
  const part = m.type === 'episode' || m.type === 'season';
  const title = part ? m.grandparentTitle || m.parentTitle || m.title : m.title;
  const words = h(`div.${style}.l2`, null, title);
  const url = part ? null : plex.logo(m);
  if (!url) return words;
  const pic = h('img', { class: 'logo', alt: '', src: url });
  pic.onerror = () => pic.replaceWith(words);
  return pic;
}

const factsRow = (m) => h('div.facts', null, h('div.label-l', null, facts(m)), specBadges(m).map(badge));

/** Title (or logo), facts and summary of whatever card has focus; [why] is For You's reason. */
export function hero(plex) {
  const el = h('div.hero');
  let shown = null;
  el.show = (m, why) => {
    const key = m && `${m.ratingKey}|${why}`;
    if (key === shown) return;
    shown = key;
    clear(el, m && h('div', null, why && h('div.title-s.accent.one', { style: 'max-width:100%' }, why), titleOrLogo(plex, m),
      m.type === 'episode' && h('div.title-m', null, list(episodeLabel(m), m.title).join('  ·  ')),
      factsRow(m), m.summary && h('div.body-m.muted.l2', null, m.summary)));
  };
  return el;
}

const poster = (plex, m, f) => {
  const [title, sub] = cardText(m);
  return card({ title, sub, image: plex.poster(m), progress: progress(m), badge: unwatchedCount(m), ribbon: ribbon(m), lazy: true, ...f });
};

/**
 * A page of rows with the focused title shown above them (Home, For You). Filling it again keeps
 * focus on the same title, or at the same place if that title has gone.
 */
class RowsPage extends PlexPage {
  frame() {
    this.art = backdrop();
    this.hero = hero(this.plex);
    this.body = h('div', null, h('div', { style: 'padding-top:18.75rem' }, skeleton(true), skeleton()));
    this.el.append(this.art, this.hero, this.body);
  }

  look(m, why) {
    this.art.show(this.plex.backdrop(m));
    this.hero.show(m, why);
  }

  /** [list]: {id, title, items, card(item, f)}. */
  fill(sections) {
    const cur = this.active && !nav.menuOpen && focus.alive() ? focus.current : this.focused;
    const at = cur && cur._key && [cur._key, cur._row, cur._col];
    const made = sections.map((s, r) => row(s.title, s.items.map((m, c) => {
      const el = s.card(m, { ok: () => this.open(m), focus: () => this.look(m, s.reasonFor && s.reasonFor(m)) });
      Object.assign(el, { _key: `${s.id}|${m.ratingKey}`, _row: r, _col: c });
      return el;
    })));
    clear(this.body, rows(made));
    const cards = [...this.body.querySelectorAll('.card')];
    const same = at && (cards.find((c) => c._key === at[0]) || cards.filter((c) => c._row === at[1]).slice(0, at[2] + 1).pop());
    if (!same && sections[0]) this.look(sections[0].items[0], sections[0].reasonFor && sections[0].reasonFor(sections[0].items[0]));
    if (this.active && nav.menuOpen) nav.beforeMenu = same || cards[0];
    else if (this.active) focus.set(same || cards[0], { instant: true });
    else this.focused = same || cards[0];
  }

  trouble(title, why) {
    clear(this.body, message(title, why, button('Try again', () => this.refresh())));
    this.claim();
  }
}

// ---- home ----

/** The last rows by server and profile, shown at once while they're fetched again. */
const lastHome = new Map();
/** Set once Home has loaded (or failed) since the app started or the profile changed; the welcome screen waits for it. */
export const homeReady = { resolve: null, reset() { this.done = new Promise((r) => { this.resolve = r; }); } };
homeReady.reset();

export class HomePage extends RowsPage {
  build() {
    this.frame();
    const last = lastHome.get(this.plex.key);
    if (last) this.show(last);
    this.refresh();
  }

  resume() { if (this.plex) this.refresh(); }

  refresh() {
    this.load(homeRows, (sections) => {
      lastHome.set(this.plex.key, sections);
      this.show(sections);
      this.plex.prefetchForYou();
      homeReady.resolve();
    }, (why) => {
      if (!lastHome.has(this.plex.key)) this.trouble("Couldn't load your library", why);
      homeReady.resolve();
    });
  }

  show(sections) {
    if (!sections.length) {
      clear(this.body, message('Nothing here yet', "Add some movies or shows to your Plex server and they'll show up here."));
      return;
    }
    const { plex } = this;
    const wide = (m, f) => {
      const [title, sub] = cardText(m);
      return card({ title, sub, image: plex.landscape(m), progress: progress(m), wide: true, lazy: true, ...f });
    };
    this.fill(sections.map((s) => ({ ...s, card: s.wide ? wide : (m, f) => poster(plex, m, f) })));
  }
}

const within = (ms, promise, other) => Promise.race([promise.catch(() => other), sleep(ms).then(() => other)]);

/**
 * Home's lineup, chosen here rather than following Plex's Home settings: Continue Watching, then
 * movies (released, added), New & Coming Soon, shows (released, added), and Plex's seasonal row if
 * one is on. Blu-Ray libraries keep to their own room.
 */
async function homeRows(plex) {
  const upcoming = within(8000, plex.comingSoon(), []);
  const sections = await plex.sections();
  const hubsOf = async (type) => (await Promise.all(sections.filter((s) => s.type === type && !(type === 'movie' && isPremium(s.title)))
    .map((s) => plex.sectionHubs(s.key).catch(() => [])))).flat();
  const [movies, shows, watching] = await Promise.all([hubsOf('movie'), hubsOf('show'), plex.continueWatching().catch(() => null)]);
  const premium = new Set(sections.filter((s) => isPremium(s.title)).map((s) => String(s.key)));
  const wide = (type) => type === 'episode' || type === 'clip';
  const pick = (hubs, context, title) => {
    const hub = hubs.find((x) => x.context === context && (x.Metadata || []).length);
    return hub && { id: context, title: title || hub.title, items: hub.Metadata, wide: wide(hub.type) };
  };
  let released = pick(movies, 'hub.movie.recentlyreleased', 'Recently Released Movies');
  let added = pick(movies, 'hub.movie.recentlyadded', 'Recently Added Movies');
  let seasonal = pick(movies, 'hub.movie.curated');
  if (settings.get('majorOnly')) {
    // A deeper look at each movie library, so the row is still full once the small films drop out.
    const deeper = async (r, sort) => {
      if (!r) return r;
      const by = sort.split(':')[0];
      const today = isoDay(new Date());
      const all = (await Promise.all(sections.filter((s) => s.type === 'movie' && !isPremium(s.title))
        .map((s) => plex.sectionItems(s.key, 0, 150, sort).then((p) => p.items, () => [])))).flat()
        .filter((m) => by === 'addedAt' || (m.originallyAvailableAt || '') <= today).sort((a, b) => ((a[by] || '') < (b[by] || '') ? 1 : -1));
      return { ...r, items: (await plex.major(all)).slice(0, 20) };
    };
    [released, added] = await Promise.all([deeper(released, 'originallyAvailableAt:desc'), deeper(added, 'addedAt:desc')]);
    if (seasonal) seasonal = { ...seasonal, items: await plex.major(seasonal.items) };
  }
  const soon = await upcoming;
  const lineup = [
    watching && { id: 'continue', title: watching.title || 'Continue Watching', wide: true,
      items: (watching.Metadata || []).filter((m) => !isPremium(m.librarySectionTitle) && !premium.has(String(m.librarySectionID))) },
    released, added,
    { id: 'soon', title: 'New & Coming Soon', items: soon },
    pick(shows, 'hub.tv.recentlyaired', 'Recently Released Episodes'),
    pick(shows, 'hub.tv.recentlyadded', 'Recently Added TV'),
    seasonal,
  ].filter((s) => s && s.items.length);
  // Never holds Home up for long: without them the TV rows keep their usual rating.
  return within(5000, Promise.all(lineup.map(async (s) => ({ ...s, items: await plex.withShowScores(s.items) }))), lineup);
}

// ---- for you ----

const FOR_YOU_STEPS = ['Raiding your watch history', 'Counting how many times you rewatched that one movie', "Asking Plex what's similar",
  'Judging your taste (lovingly)', "Skipping everything you've already seen", 'Lining up the sequels', 'Making the popcorn', 'Finding your next favorite'];
const lastForYou = new Map();

export class ForYouPage extends RowsPage {
  constructor() { super('foryou'); }

  build() {
    this.frame();
    clear(this.body);
    if (lastForYou.has(this.plex.key)) this.show(lastForYou.get(this.plex.key));
    this.refresh();
  }

  resume() {
    if (!this.plex) return;
    // "Not interested" on a movie's page: gone from here as soon as you're back.
    if (this.sections) this.show(this.sections);
    this.refresh();
  }

  async refresh() {
    const first = !this.sections;
    const began = Date.now();
    if (first) {
      // Picks already worked out arrive within a moment: the loading page doesn't flash up for those.
      setTimeout(() => {
        if (this.sections || !this.plex || !nav.pages.includes(this)) return;
        clear(this.body, h('div.center', null, h('div.in', null, h('div.sparkle', null, icon('sparkles')),
          h('div.display-s', { style: 'font-weight:600' }, 'Picking movies for you'), cycling(FOR_YOU_STEPS), rail())));
      }, 300);
    }
    this.load(async (plex) => {
      const found = await plex.forYou();
      const took = Date.now() - began;
      if (first && took > 400) await sleep(Math.max(0, 2400 - took));
      return found;
    }, (found) => {
      lastForYou.set(this.plex.key, found);
      this.show(found);
    }, (why) => first && this.trouble("Couldn't load your picks", why));
  }

  show(found) {
    this.sections = found;
    const left = found.map((r) => ({ ...r, items: r.items.filter((m) => !hiddenNow.value.has(m.guid)) })).filter((r) => r.items.length);
    if (!left.length) {
      clear(this.body, message('Nothing to go on yet', 'Watch a few movies and this page fills up with picks chosen for you, from what you watch.'));
      return;
    }
    this.fill(left.map((r) => ({ ...r, card: (m, f) => poster(this.plex, m, f) })));
  }
}

// ---- a title's page ----

export class DetailsPage extends PlexPage {
  /** [play](plex, key, {fromStart}): the Blu-ray room plays films its own way. */
  constructor(ratingKey, { play = playPlex, full = false } = {}) {
    super('details', { full });
    this.ratingKey = ratingKey;
    this.playWith = play;
    if (full) this.el.style.background = 'var(--bg)';
  }

  build() {
    this.art = backdrop();
    this.top = h('div');
    // The season being watched, right under Play; its name opens the list of seasons.
    this.episodesBox = h('div.eps', { style: 'padding-top:.5rem' });
    this.castBox = h('div');
    this.track = vscroll(h('div.vtrack', { style: 'padding-bottom:5rem' }, this.top, this.episodesBox, this.castBox), dp(44), { onlyWhenHidden: true });
    this.el.append(this.art, h('div.vscroll', null, this.track));
    this.refresh();
  }

  resume() { if (this.plex) this.refresh(); }

  refresh() {
    this.load(async (plex) => {
      if (this.ratingKey.startsWith('upcoming:')) return { item: await plex.upcomingItem(this.ratingKey) };
      const [item, watching] = await Promise.all([plex.item(this.ratingKey), plex.continueWatching().catch(() => null)]);
      const keys = new Set(((watching && watching.Metadata) || []).map((m) => m.ratingKey));
      // A season opens as its show, with that season selected.
      if (item.type === 'season' && item.parentRatingKey) {
        this.ratingKey = item.parentRatingKey;
        return { item: await plex.item(item.parentRatingKey), season: item.ratingKey, keys };
      }
      return { item, keys };
    }, ({ item, season, keys }) => {
      this.item = item;
      this.watching = keys || new Set();
      this.hidden = session.notInterested().has(item.guid);
      this.next = item.type === 'show' ? this.next : item;
      this.art.show(this.plex.backdrop(item));
      this.drawTop();
      this.drawCast();
      if (item.type === 'show') this.loadSeasons(season || (this.season && this.season.ratingKey));
      // An episode's page lists the rest of its season, and its show's other seasons.
      if (item.type === 'episode') this.loadSeasonOf(item);
    }, (why) => {
      clear(this.el, message("Couldn't open this", why, button('Try again', () => {
        clear(this.el);
        this.build();
      })));
      this.claim();
    });
  }

  /** Redraws the top of the page with focus kept on the same button. */
  drawTop() {
    const m = this.item;
    const had = this.active && focus.current && this.top.contains(focus.current) ? focus.current._name : null;
    const speed = session.speed.value;
    const needs = ((m.Media || [])[0] || {}).bitrate / 1000;
    clear(this.top, h('div.d-hero', null,
      titleOrLogo(this.plex, m),
      m.type === 'episode' && this.episodeLine(m),
      factsRow(m),
      speed && needs > speed * 0.9 && h('div.body-m.accent', null, `May buffer: this file needs about ${needs.toFixed(0)} Mbps and your connection to the server tested at ${speed.toFixed(0)} Mbps.`),
      m.tagline && h('div.title-m', { style: 'opacity:.9' }, m.tagline),
      m.summary && h('div.body-l.muted.l4.sum', null, m.summary),
      isUpcoming(m) ? this.soon(m) : this.buttons(m),
      credits(m) && h('div.body-s.faint', null, credits(m))));
    const all = [...this.top.querySelectorAll('.f')];
    if (had || !focus.alive()) this.claimAgain(all.find((b) => b._name === had) || all.find((b) => b._name !== 'hero-season') || all[0]);
  }

  /** "S1 · E7 · Title" under an episode's title; "S1" opens the show's seasons. */
  episodeLine(m) {
    if (!this.seasons || !this.seasons.length || m.parentIndex == null) return h('div.title-l', null, list(episodeLabel(m), m.title).join('  ·  '));
    const el = h('div.chip.sel.season', { f: { ok: () => this.pickSeason() } }, h('span.title-l', null, `S${m.parentIndex}`), icon('expand_more'));
    el._name = 'hero-season';
    return h('div.eline', null, el, h('div.title-l', null, list(m.index != null && `E${m.index}`, m.title).join('  ·  ')));
  }

  claimAgain(el) {
    if (this.active && !nav.menuOpen && !focus.scopes.length) focus.set(el, { instant: true });
    else if (this.active && nav.menuOpen) nav.beforeMenu = el;
    else if (!this.active) this.focused = el;
  }

  soon(m) {
    const label = releaseLabel(m);
    const out = !!label && label.startsWith('Out ');
    const line = list(label && (out ? `In theaters since ${label.slice(4)}` : `In theaters ${label}`), digitalLabel(m, true),
      m.physical && (isFuture(m.physical) ? `Blu-ray ${day(m.physical)}` : 'On Blu-ray now')).join('  ·  ');
    return h('div', { style: 'padding-top:.5rem', f: { top: true } }, h('div.display-s.accent', null, 'Coming Soon'),
      h('div.title-m.muted', null, line || 'Not on your server yet'), out && h('div.body-m.faint', null, 'Not on your server yet'));
  }

  buttons(m) {
    const what = m.type === 'show' ? this.next : m;
    const at = what && what.viewOffset > 0 ? what.viewOffset : 0;
    const label = [at ? 'Resume' : 'Play', m.type === 'show' ? what && episodeLabel(what) : at && clock(at)].filter(Boolean).join('  ');
    const named = (name, el) => Object.assign(el, { _name: name });
    return h('div.btns', { style: 'padding-top:.5rem', 'data-row': true },
      named('play', button(label, () => what && this.play(what), { primary: true, icon: 'play', solid: true, top: true })),
      at > 0 && named('restart', button('From the start', () => this.play(what, true), { icon: 'rotate_ccw', top: true })),
      what && (at > 0 || this.watching.has(what.ratingKey)) && named('remove', button('Remove from Continue Watching', () => this.unwatch(what), { icon: 'x', top: true })),
      m.type === 'movie' && named('hide', button(this.hidden ? 'Hidden from For You' : 'Not interested', () => {
        this.hidden = !this.hidden;
        this.plex.setNotInterested(m, this.hidden);
        this.drawTop();
      }, { icon: this.hidden ? 'undo' : 'thumbs_down', top: true })));
  }

  play(m, fromStart = false) { this.playWith(this.plex, m.ratingKey, { fromStart }); }

  /** The page changes at once; the server is told in the background. */
  async unwatch(m) {
    this.watching.delete(m.ratingKey);
    const { viewOffset } = m;
    if (this.next === m || this.item === m) m.viewOffset = 0;
    focus.set(this.top.querySelector('.f'));
    this.drawTop();
    await this.plex.removeFromContinueWatching({ ...m, viewOffset }).catch(() => {});
    if (nav.pages.includes(this) && this.plex) this.refresh();
  }

  loadSeasons(preferred) {
    const inSeason = (plex, s) => plex.children(s.ratingKey).catch(() => []);
    this.load(async (plex) => {
      const seasons = await plex.children(this.item.ratingKey);
      const unfinished = seasons.find((s) => !isWatched(s)) || seasons[0];
      if (!unfinished) return { seasons };
      const eps = await inSeason(plex, unfinished);
      const season = seasons.find((s) => s.ratingKey === preferred) || unfinished;
      return { seasons, season, next: eps.find((e) => e.viewOffset > 0) || eps.find((e) => !isWatched(e)) || eps[0], episodes: season === unfinished ? eps : await inSeason(plex, season) };
    }, ({ seasons, season, next, episodes }) => {
      if (!season) return;
      this.next = next;
      this.season = season;
      this.seasons = seasons;
      this.drawTop();
      this.drawEpisodes(episodes);
    });
  }

  loadSeasonOf(ep) {
    if (!ep.grandparentRatingKey) return;
    const want = (this.season && this.season.ratingKey) || ep.parentRatingKey;
    this.load(async (plex) => {
      const seasons = await plex.children(ep.grandparentRatingKey);
      const season = seasons.find((s) => s.ratingKey === want) || seasons.find((s) => s.index === ep.parentIndex);
      return { seasons, season, episodes: season ? await plex.children(season.ratingKey).catch(() => []) : [] };
    }, ({ seasons, season, episodes }) => {
      if (!season) return;
      this.season = season;
      this.seasons = seasons;
      this.drawTop();
      this.drawEpisodes(episodes);
    });
  }

  /** Rebuilds a row in [box], with focus and scrolling where they were. */
  redraw(box, el) {
    const key = this.active && focus.current && box.contains(focus.current) ? focus.current._key : this.focused && box.contains(this.focused) && this.focused._key;
    clear(box, el);
    if (el._load) el._load();
    const same = key && [...box.querySelectorAll('.f')].find((c) => c._key === key);
    if (same) this.claimAgain(same);
  }

  /** The season's name, as a chip that opens the list of seasons. */
  seasonHeader() {
    const title = this.season.title;
    if (!this.seasons || !this.seasons.length) return h('div.title-l', null, title);
    const n = this.seasons.length;
    const el = h('div.chip.sel.season', { f: { ok: () => this.pickSeason() } },
      h('span.title-m', null, title), h('span.label-l.faint', null, n === 1 ? '1 season' : `${n} seasons`), icon('expand_more'));
    el._key = 'season';
    return h('div.shead', null, el);
  }

  pickSeason() {
    const p = panel(this.el, 'Seasons', this.seasons.map((s) => ({
      title: s.title,
      sub: seasonDetail(s),
      selected: s.ratingKey === this.season.ratingKey,
      ok: () => {
        p.close();
        this.showSeason(s, 0);
      },
    })), { empty: 'No seasons', onClose: () => { this.panel = null; } });
    this.panel = p;
  }

  /** Shows a season's episodes, with the season chip in place while they load. */
  showSeason(s, wait) {
    clearTimeout(this.seasonTimer);
    if (s.ratingKey === this.season.ratingKey) return;
    this.seasonTimer = setTimeout(() => {
      this.season = s;
      const had = focus.current && focus.current._key === 'season';
      clear(this.episodesBox, h('div.crow', null, this.seasonHeader()), skeleton(true));
      if (had) this.claimAgain(this.episodesBox.querySelector('.season'));
      this.load((plex) => plex.children(s.ratingKey).catch(() => []), (eps) => this.season === s && this.drawEpisodes(eps));
    }, wait);
  }

  drawEpisodes(eps) {
    const cards = eps.map((e) => {
      const el = card({
        title: list(e.index != null && `${e.index}.`, e.title).join(' '), sub: list(e.duration && duration(e.duration), isWatched(e) && 'Watched').join(' · '),
        image: this.plex.landscape(e), progress: progress(e), wide: true, lazy: true, ok: () => this.play(e), long: () => this.open(e),
      });
      el._key = e.ratingKey;
      return el;
    });
    const r = row(null, cards);
    r.insertBefore(this.seasonHeader(), r.firstChild);
    this.redraw(this.episodesBox, r);
    // Opens at the episode that's up next, so the season starts where you are in it.
    const upNext = cards.find((c) => this.next && c._key === this.next.ratingKey);
    const track = r.querySelector('.htrack');
    if (upNext && !track.contains(focus.current)) track._reveal(upNext, true);
  }

  drawCast() {
    const people = (this.item.Role || []).slice(0, 20);
    if (!people.length || this.castBox.firstChild) return;
    this.castBox.append(row('Cast', people.map((p) => h('div.person', { f: {} },
      h('div.art.title-l', null, p.tag.split(' ').map((w) => w[0]).slice(0, 2).join('').toUpperCase(), p.thumb && h('img', { src: this.plex.image(p.thumb, 200, 200), alt: '' })),
      h('div.title-s.one', null, p.tag), text('body-s', p.role, 'muted one')))));
  }

  back() {
    if (!this.panel) return false;
    this.panel.close();
    return true;
  }

  close() {
    clearTimeout(this.seasonTimer);
    if (this.panel) this.panel.close(false);
  }
}

/** "8 episodes · 3 unwatched", or "Watched". */
function seasonDetail(s) {
  if (s.leafCount == null) return null;
  if (isWatched(s)) return `${s.leafCount} episodes  ·  Watched`;
  const left = unwatchedCount(s);
  return list(`${s.leafCount} episodes`, left && `${left} unwatched`).join('  ·  ');
}

// ---- a library ----

const SORTS = [['Title', 'titleSort'], ['Date added', 'addedAt:desc'], ['Release date', 'originallyAvailableAt:desc'], ['Rating', 'audienceRating:desc'], ['Recently watched', 'lastViewedAt:desc']];
const PAGE = 120;
const count = (n, one) => (n == null ? null : n === 1 ? `1 ${one}` : `${n} ${one}s`);

/**
 * Posters in rows, with only the ones near the screen on the page: a library can have thousands.
 * [card](item, f) makes one; [near](index) is told where focus is, to load more.
 */
function grid(makeCard, near) {
  const track = h('div.vtrack');
  track._sy = 0;
  const box = h('div.vscroll.grid', null, track);
  const left = dp(56);
  const gap = dp(18);
  let items = [];
  let cols = 1;
  let w = 0;
  let step = 0;
  const live = new Map();
  const place = () => {
    const width = box.clientWidth - left * 2;
    cols = Math.max(1, Math.floor((width + gap) / (dp(118) + gap)));
    w = (width - gap * (cols - 1)) / cols;
    step = w * 1.5 + dp(48 + 20);
    track.style.height = `${dp(16) + Math.ceil(items.length / cols) * step + dp(80)}px`;
  };
  const draw = () => {
    const from = Math.max(0, Math.floor(track._sy / step) - 2) * cols;
    const to = Math.min(items.length, (Math.ceil((track._sy + box.clientHeight) / step) + 2) * cols);
    for (const [i, el] of live) {
      if ((i < from || i >= to) && el !== focus.current && el !== nav.beforeMenu) {
        el.remove();
        live.delete(i);
      }
    }
    for (let i = from; i < to; i += 1) {
      if (live.has(i)) continue;
      const el = makeCard(items[i], { focus: () => near(i) });
      el._i = i;
      el.style.cssText = `width:${w}px;left:${left + (i % cols) * (w + gap)}px;top:${dp(16) + Math.floor(i / cols) * step}px`;
      live.set(i, el);
      track.append(el);
    }
  };
  // Rows line up at the top, under the filter bar.
  track._reveal = (el, instant) => {
    const max = Math.max(0, track.offsetHeight - box.clientHeight);
    track._sy = Math.min(max, Math.floor(el._i / cols) * step);
    track.classList.toggle('instant', !!instant);
    track.style.transform = `translateY(${-track._sy}px)`;
    draw();
  };
  box._nav = (dir, cur) => {
    const i = cur._i;
    const go = (n) => live.get(n) || null;
    if (dir === 'right') return i % cols < cols - 1 && i + 1 < items.length ? go(i + 1) : true;
    if (dir === 'left') return i % cols ? go(i - 1) : null;
    if (dir === 'down') return Math.floor(i / cols) < Math.floor((items.length - 1) / cols) ? go(Math.min(items.length - 1, i + cols)) : true;
    return i >= cols ? go(i - cols) : null;
  };
  box.more = (all) => {
    items = all;
    place();
    draw();
  };
  box.at = (i) => {
    if (!live.has(i)) {
      track._sy = Math.floor(i / cols) * step;
      draw();
    }
    return live.get(i);
  };
  return box;
}

export class LibraryPage extends PlexPage {
  constructor(section) {
    super('library');
    this.section = section;
    [this.sort] = SORTS.filter((s) => s[0] === (section.type === 'movie' ? 'Release date' : 'Title'));
    this.defaultSort = this.sort;
  }

  build() {
    const { plex } = this;
    this.count = h('div.body-l.muted', { style: 'padding-bottom:.375rem' });
    this.bar = h('div.filters', { 'data-row': true });
    this.body = h('div');
    this.el.append(h('div.row', { style: 'align-items:flex-end;gap:1rem;padding:2rem 3.5rem 0' }, h('div.headline-l', null, this.section.title), this.count), this.bar, this.body);
    this.genres = [];
    this.collections = null;
    this.drawBar();
    this.reload();
    plex.genres(this.section.key).then((g) => { this.genres = g; }, () => {});
    plex.collections(this.section.key).then((c) => {
      this.collections = c;
      this.drawBar();
    }, () => {});
  }

  drawBar() {
    const had = focus.current && this.bar.contains(focus.current) ? focus.current._name : null;
    const named = (name, el) => Object.assign(el, { _name: name });
    clear(this.bar,
      named('sort', chip(`Sort: ${this.sort[0]}`, () => this.pick('Sort by', SORTS.map((s) => ({ title: s[0], selected: s === this.sort, set: () => { this.sort = s; } }))), { selected: this.sort !== this.defaultSort })),
      named('genre', chip(this.genre ? this.genre.title : 'All genres', () => this.pick('Genre', [
        { title: 'All genres', selected: !this.genre, set: () => { this.genre = null; } },
        ...this.genres.map((g) => ({ title: g.title, selected: !!this.genre && g.key === this.genre.key, set: () => { this.genre = g; } })),
      ]), { selected: !!this.genre })),
      named('unwatched', chip('Unwatched', () => {
        this.unwatched = this.inCollections ? true : !this.unwatched;
        this.reload();
      }, { selected: !!this.unwatched && !this.inCollections })),
      (!this.collections || this.collections.length > 0 || this.inCollections) && named('collections', chip('Collections', () => {
        if (this.inCollections) this.reload();
        else this.showCollections();
      }, { selected: !!this.inCollections })));
    if (had) focus.set([...this.bar.children].find((c) => c._name === had) || this.bar.children[0]);
  }

  pick(title, options) {
    const p = panel(this.el, title, options.map((o) => ({
      ...o,
      ok: () => {
        p.close();
        o.set();
        if (!o.selected || this.inCollections) this.reload();
      },
    })), { onClose: () => { this.panel = null; } });
    this.panel = p;
  }

  reload() {
    this.inCollections = false;
    this.collection = null;
    this.drawBar();
    this.items = null;
    this.total = null;
    this.grid = null;
    this.run = (this.run || 0) + 1;
    this.loading = false;
    clear(this.count);
    clear(this.body, h('div', { style: 'position:absolute;top:8.75rem;left:0;right:0' }, skeleton()));
    this.more();
  }

  more() {
    if (this.loading || (this.total != null && this.items.length >= this.total)) return;
    this.loading = true;
    const { run } = this;
    const have = this.items || [];
    this.load((plex) => plex.sectionItems(this.section.key, have.length, PAGE, this.sort[1], { genre: this.genre && this.genre.key, unwatched: this.unwatched }), ({ items, total }) => {
      if (run !== this.run) return;
      this.loading = false;
      this.items = [...have, ...items];
      this.total = total == null ? this.items.length : total;
      clear(this.count, count(this.total, 'title'));
      if (!this.items.length) clear(this.body, message('Nothing matches', 'Try another genre or turn off Unwatched.'));
      else if (this.grid) this.grid.more(this.items);
      else {
        this.grid = this.showGrid(this.items, (m) => this.caption(m), (m) => this.open(m), (i) => i > this.items.length - 40 && this.more());
      }
    }, (why) => {
      if (run !== this.run) return;
      this.loading = false;
      if (!this.items) clear(this.body, message("Couldn't load this library", why));
    });
  }

  /** The caption reflects the sort, so the order makes sense. */
  caption(m) {
    if (this.sort[0] === 'Rating') return scores(m).join('  ') || m.year;
    if (this.sort[0] === 'Release date') return day(m.originallyAvailableAt, true) || m.year;
    return m.year;
  }

  showGrid(items, caption, ok, near = () => {}, at = 0) {
    const box = grid((m, f) => card({ title: m.title, sub: caption(m), image: this.plex.poster(m), progress: progress(m), badge: unwatchedCount(m), ok: () => ok(m), ...f }), near);
    clear(this.body, box);
    box.more(items);
    this.claim(this.active && focus.alive() ? undefined : box.at(Math.max(0, at)), { instant: true });
    return box;
  }

  showCollections(at = 0) {
    this.run = (this.run || 0) + 1;
    this.inCollections = true;
    this.collection = null;
    this.drawBar();
    const all = this.collections || [];
    clear(this.count, count(all.length, 'collection'));
    if (!all.length) clear(this.body, message('No collections', "This library doesn't have any collections yet."));
    else this.showGrid(all, (c) => count(c.childCount, 'title'), (c) => this.openCollection(c), undefined, at);
  }

  /** The collections stay up until its titles arrive, so focus always has somewhere to be. */
  openCollection(c) {
    this.load((plex) => plex.collectionItems(c.ratingKey).catch(() => []), (items) => {
      if (!this.inCollections) return;
      this.collection = c;
      clear(this.count, list(c.title, count(items.length, 'title')).join('  ·  '));
      focus.clear();
      if (!items.length) clear(this.body, message('This collection is empty'));
      else this.showGrid(items, (m) => m.year, (m) => this.open(m));
    });
  }

  back() {
    if (this.panel) this.panel.close();
    else if (this.collection) {
      focus.clear();
      this.showCollections(this.collections.indexOf(this.collection));
    } else return false;
    return true;
  }
}

// ---- search ----

export class SearchPage extends PlexPage {
  build() {
    this.box = textBox({ search: true, placeholder: 'Search movies and shows', onInput: (q) => this.type(q) });
    this.body = h('div', { style: 'position:absolute;left:0;right:0;bottom:0;top:6rem;overflow:hidden' });
    this.el.append(this.box, this.body);
    this.type('');
    this.claim(this.box);
  }

  type(q) {
    clearTimeout(this.timer);
    this.query = q.trim();
    const { name } = this.plex.server;
    if (!this.query) {
      clear(this.body, message('Search your library', `Movies, shows and episodes on ${name}.`));
      return;
    }
    // Waits for typing to pause.
    this.timer = setTimeout(() => {
      const asked = this.query;
      this.load((plex) => plex.search(asked).catch(() => []), (hubs) => {
        if (asked !== this.query) return;
        const found = hubs.filter((x) => ['movie', 'show', 'episode', 'season'].includes(x.type));
        if (!found.length) {
          clear(this.body, message('No results', `Nothing on ${name} matches “${asked}”.`));
          return;
        }
        clear(this.body, rows(found.map((x) => row(x.title, x.Metadata.map((m) => {
          const [title, sub] = cardText(m);
          const wide = x.type === 'episode';
          return card({ title, sub, wide, image: wide ? this.plex.landscape(m) : this.plex.poster(m), lazy: true, ok: () => this.open(m) });
        }))), { pivot: 0, cls: '' }));
      });
    }, 350);
  }

  close() { clearTimeout(this.timer); }
}
