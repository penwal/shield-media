// The Blu-Ray room: plex/ui/VaultScreen.kt and ShowcaseScreen.kt, simplified. One title fills the
// screen at a time; Left and Right go through the collection.
import { cardText, duration, list, scores, specBadges } from '../plex/format.js';
import { playPlex } from '../plex/playback.js';
import { clear, h, img, sleep } from '../ui/dom.js';
import { nav } from '../ui/nav.js';
import { backdrop, message } from '../ui/parts.js';
import { DetailsPage, PlexPage } from './plex.js';

const STATUS = ['MOUNTING ARCHIVE', 'READING DISC INDEX', 'VERIFYING 4K MASTERS', 'CALIBRATING HDR', 'READY'];

export class VaultPage extends PlexPage {
  constructor(section) {
    super('vault', { full: true });
    this.section = section;
    this.index = 0;
    this.more = new Map();
  }

  build() {
    this.art = backdrop();
    this.el.append(this.art, h('div.shade'));
    this.intro();
    this.load((plex) => plex.sectionItems(this.section.key, 0, 500), ({ items }) => {
      this.items = items;
      if (this.introDone) this.enter();
    }, (why) => clear(this.el, message("Couldn't load this library", why)));
  }

  /** The disc spinning up while the library loads; OK skips it. */
  async intro() {
    const line = h('span', null, STATUS[0]);
    const part = h('span', null, '000%');
    const bar = h('i', { style: 'position:absolute;left:0;top:0;bottom:0;width:0;background:linear-gradient(90deg,rgba(95,168,255,.5),var(--ice))' });
    const box = h('div.v-intro', null, h('div.v-disc', null, h('i'), h('b')), h('div.v-title', null, this.section.title),
      h('div.label-m.accent', { style: 'letter-spacing:.5em' }, 'REFERENCE COLLECTION'),
      h('div', { style: 'position:relative;width:28.75rem;height:2px;margin-top:2.5rem;background:rgba(216,236,255,.14)' }, bar),
      h('div.v-status', null, h('span', null, '▸ ', line), part));
    this.introBox = box;
    this.el.append(box);
    for (let p = 0; p <= 100 && !this.introDone; p += 2) {
      if (p === 92) while (!this.items && !this.introDone && nav.pages.includes(this)) await sleep(60); // the library really is loading
      bar.style.width = `${p}%`;
      part.textContent = `${String(p).padStart(3, '0')}%`;
      line.textContent = STATUS[Math.min(STATUS.length - 1, Math.floor((p / 100) * (STATUS.length - 1)))];
      await sleep(50);
    }
    this.introDone = true;
    if (this.items) this.enter();
  }

  enter() {
    if (this.entered || !nav.pages.includes(this)) return;
    this.entered = true;
    this.introBox.remove();
    const flash = h('div.layer', { style: 'background:var(--ice);transition:opacity .9s var(--out)' });
    if (!this.items.length) {
      this.el.append(message('Nothing here yet', 'Movies you add to this library show up here.'));
      return;
    }
    this.info = h('div');
    this.case = h('div');
    this.head = h('div.label-l.muted', null);
    this.ticks = h('div.v.v-ticks');
    this.el.append(h('div.v.v-head', null, h('div', null, h('div.name.title-m', null, this.section.title), h('div.rail', null, h('i'))), this.head),
      this.info, this.case, h('div.v.v-hints.label-s', null, ...[['◀ ▶', 'BROWSE'], ['OK', 'OPEN'], ['BACK', 'LEAVE']].map(([k, t]) => h('span', null, h('b', null, k), t))), this.ticks, flash);
    this.draw(1);
    requestAnimationFrame(() => { flash.style.opacity = 0; });
    setTimeout(() => flash.remove(), 1000);
  }

  draw(dir) {
    const m = this.more.get(this.items[this.index].ratingKey) || this.items[this.index];
    const n = this.items.length;
    const same = this.shown === m.ratingKey;
    this.shown = m.ratingKey;
    this.art.show(this.plex.backdrop(m), 0);
    this.head.textContent = `${this.index + 1} / ${n}`;
    const url = this.plex.logo(m);
    const still = same ? 'animation:none' : null;
    clear(this.info, h('div.v.v-feat', { class: dir < 0 ? 'back' : '', style: still }, url ? h('img', { class: 'logo', src: url, alt: '' }) : h('div.display-m.l2', null, m.title),
      h('div.row', { style: 'gap:.5rem' }, specBadges(m).slice(1).map((t) => h('div.glow.label-s', null, t))),
      h('div.label-l', null, list(cardText({ ...m, viewOffset: 0 })[1], m.duration && duration(m.duration), m.contentRating, scores(m)).join('  ·  ')),
      m.summary && h('div.body-m.muted.l3', null, m.summary)));
    if (!same) clear(this.case, h('div.v.v-case', { class: dir < 0 ? 'back' : '' }, img(this.plex.posterLarge(m))));
    // A tick per title, up to what fits.
    const shown = Math.min(n, 40);
    const at = n <= 40 ? this.index : Math.round((this.index / (n - 1)) * 39);
    if (this.ticks.children.length !== shown) clear(this.ticks, Array.from({ length: shown }, () => h('i')));
    [...this.ticks.children].forEach((t, i) => t.classList.toggle('on', i === at));

    // The full entry has the logo and the disc's specs; the neighbours' are fetched ahead.
    clearTimeout(this.ahead);
    this.ahead = setTimeout(() => [0, 1, -1].forEach((d) => {
      const x = this.items[(this.index + d + n) % n];
      if (this.more.has(x.ratingKey)) return;
      this.load((plex) => plex.item(x.ratingKey), (full) => {
        this.more.set(x.ratingKey, full);
        new Image().src = this.plex.backdrop(full);
        if (this.items[this.index] === x && this.active) this.draw(dir);
      });
    }), 150);
  }

  key(k) {
    if (!this.plex || k === 'back') return false;
    if (!this.entered) {
      if (k === 'ok') this.introDone = true;
      return true;
    }
    if (!this.items.length) return true;
    const n = this.items.length;
    if (k === 'left' || k === 'right') {
      const d = k === 'left' ? -1 : 1;
      this.index = (this.index + d + n) % n;
      this.draw(d);
    } else if (k === 'ok') {
      // Films from here start like at the cinema: nothing on screen but the film.
      nav.push(new DetailsPage(this.items[this.index].ratingKey, { full: true, play: (plex, key, o) => playPlex(plex, key, { ...o, theater: true }) }));
    } else if (k === 'play' || k === 'playpause') playPlex(this.plex, this.items[this.index].ratingKey, { theater: true });
    return true;
  }

  close() {
    clearTimeout(this.ahead);
    this.introDone = true;
  }
}
