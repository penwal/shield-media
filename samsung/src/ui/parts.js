// The pieces screens are built from; the Kotlin app's Components.kt, ListAndChips.kt and panels.
import { LOGO_SIZE, cleanLogo, isNoPicture } from '../iptv/cleanlogo.js';
import { add, clear, h, icon, img, sleep } from './dom.js';
import { focus, hscroll, vscroll } from './focus.js';

/** A size in dp as pixels on the page, at the chosen interface size (the page's font size is 16dp). */
export const dp = (n) => n * parseFloat(document.documentElement.style.fontSize || 27.2) / 16;

/** "Interface size" in Settings; the Shield app's three sizes. */
export const SIZES = { Standard: 0.85, Compact: 0.75, Large: 1 };
export const setSize = (name) => { document.documentElement.style.fontSize = `${32 * (SIZES[name] || SIZES.Standard)}px`; };

export const text = (style, value, cls = '') => (value == null || value === '' ? null : h(`div.${style}`, { class: cls }, value));

export const button = (label, ok, { primary = false, icon: ic, solid, ...f } = {}) =>
  h('div.btn.title-s', { class: primary ? 'primary' : '', f: { ok, ...f } }, ic && icon(ic, solid ? 'solid' : ''), h('span', null, label));

export const chip = (label, ok, { selected = false, icon: ic, ...f } = {}) =>
  h('div.chip.label-l', { class: selected ? 'sel' : '', f: { ok, ...f } }, ic && icon(ic), h('span', null, label));

/** One row of a list: settings, sources, panels, search results. */
export const listItem = (title, { sub, lead, trail, selected, ok, long, ...f } = {}) =>
  h('div.li', { class: selected ? 'sel' : '', f: { ok, long, ...f } },
    lead,
    h('div.grow', null, h('div.label-l.one', null, title), sub && h('div.sup.body-s.one', null, sub)),
    trail && h('div.trail.label-m', null, trail));

/** A poster ([wide]: a 16:9 picture) with its caption. The picture loads when [load] is called, or at once. */
export function card({ title, sub, image, progress, badge, ribbon, wide = false, lazy = false, ...f }) {
  const art = h('div.art', null,
    h('div.name.label-l', null, h('span.l3', null, title)),
    !lazy && img(image),
    progress > 0 && h('div.prog', null, h('i', { style: `width:${Math.min(100, progress * 100)}%` })),
    badge && h('div.badge.label-m', null, badge),
    ribbon && h('div.ribbon.label-m', { class: ribbon.hot ? 'hot' : '' }, ribbon.text));
  const el = h('div.card', { class: wide ? 'wide' : '', f }, art,
    h('div.cap', null, h('div.title-s.one', null, title), sub && h('div.body-s.one.muted', null, sub)));
  if (lazy) {
    el._load = () => {
      el._load = null;
      const pic = img(image);
      if (pic) art.insertBefore(pic, art.children[1] || null);
    };
  }
  return el;
}

/**
 * A titled row of cards that scrolls sideways. Pictures load as the row nears the screen: the
 * first few at once, the rest when the row has been reached.
 */
export function row(title, cards, cls = '') {
  const track = h('div.htrack', null, cards);
  const box = h('div.crow', { class: cls, 'data-row': true }, title && h('div.title-l', null, title), track);
  hscroll(track, dp(56));
  const load = (upTo) => cards.slice(0, upTo).forEach((c) => c._load && c._load());
  track._scrolled = (x) => load(Math.ceil((x + 2400) / (cards[0] ? cards[0].offsetWidth + 36 : 300)));
  box._load = () => load(9);
  return box;
}

/** A page of rows that scrolls up and down, the focused row's heading always in view. */
export function rows(list, { pivot = dp(44), onlyWhenHidden = false, cls = 'rows' } = {}) {
  const track = vscroll(h('div.vtrack', null, list), pivot, { onlyWhenHidden });
  const loadNear = (y) => {
    for (const r of list) if (r._load && r.offsetTop < y + 1900) r._load();
  };
  track._scrolled = loadNear;
  requestAnimationFrame(() => loadNear(0));
  return h('div.vscroll', { class: cls }, track);
}

/** Artwork behind a screen: changes once focus has rested, and only when the new picture has loaded. */
export function backdrop() {
  const el = h('div.backdrop');
  let shown = null;
  let timer = 0;
  el.show = (url, settle = 280) => {
    clearTimeout(timer);
    timer = setTimeout(() => {
      if (url === shown) return;
      shown = url;
      const old = [...el.children];
      const gone = () => old.forEach((o) => {
        o.classList.remove('on');
        setTimeout(() => o.remove(), 600);
      });
      if (!url) {
        gone();
        return;
      }
      const pic = h('img', { alt: '' });
      pic.onload = () => {
        if (shown !== url) return;
        el.append(pic);
        pic.getBoundingClientRect(); // so it fades in rather than appearing
        pic.classList.add('on');
        gone();
      };
      pic.src = url;
    }, shown ? settle : 0);
  };
  return el;
}

/** Logo address -> the address of its cleaned copy (or its own, if it's fine as it is); null for a "no picture" picture. */
const cleaned = new Map();
const KEEP = 500;
let cleaning = Promise.resolve();
function clean(url) {
  if (!cleaned.has(url)) {
    // Read as a file: a page can't look into another site's picture. One at a time, to keep the remote quick.
    const bitmap = fetch(url).then((r) => r.blob()).then((b) => createImageBitmap(b));
    const done = Promise.all([bitmap, cleaning]).then(async ([pic]) => {
      const scale = Math.min(1, LOGO_SIZE / Math.max(pic.width, pic.height));
      const c = document.createElement('canvas');
      c.width = Math.max(1, Math.round(pic.width * scale));
      c.height = Math.max(1, Math.round(pic.height * scale));
      const g = c.getContext('2d');
      g.imageSmoothingQuality = 'high';
      g.drawImage(pic, 0, 0, c.width, c.height);
      const { data } = g.getImageData(0, 0, c.width, c.height);
      if (isNoPicture(data, c.width, c.height)) return null;
      const out = cleanLogo(data, c.width, c.height);
      if (!out) return url;
      c.width = out.w;
      c.height = out.h;
      g.putImageData(new ImageData(out.px, out.w, out.h), 0, 0);
      return URL.createObjectURL(await new Promise((r) => { c.toBlob(r); }));
    }).catch(() => url);
    cleaning = done;
    cleaned.set(url, done);
    if (cleaned.size > KEEP) {
      const [oldest, was] = cleaned.entries().next().value;
      cleaned.delete(oldest);
      was.then((u) => u && u !== oldest && URL.revokeObjectURL(u));
    }
  }
  return cleaned.get(url);
}

/** A channel's logo, without the white box many come in. Goes away if there's none to show. */
export function logoImg(url) {
  if (!url) return null;
  const el = h('img', { alt: '' });
  el.onload = () => el.classList.add('on');
  el.onerror = () => el.remove();
  clean(url).then((u) => { if (u) el.src = u; else el.onerror(); });
  return el;
}

/** Logo address -> whether it's too dark to see on the app's background. */
const darkLogos = new Map();
function isDark(url) {
  if (!darkLogos.has(url)) {
    // Read as a file: a page can't look into another site's picture.
    darkLogos.set(url, fetch(url).then((r) => r.blob()).then((b) => createImageBitmap(b)).then((pic) => {
      const c = document.createElement('canvas');
      c.width = 40;
      c.height = 24;
      const g = c.getContext('2d');
      g.drawImage(pic, 0, 0, 40, 24);
      const d = g.getImageData(0, 0, 40, 24).data;
      let seen = 0;
      let bright = 0;
      for (let i = 0; i < d.length; i += 4) {
        if (d[i + 3] < 128) continue;
        seen += 1;
        if (0.299 * d[i] + 0.587 * d[i + 1] + 0.114 * d[i + 2] > 75) bright += 1;
      }
      return seen > 0 && bright < seen * 0.2;
    }).catch(() => false));
  }
  return darkLogos.get(url);
}

/** A channel's small logo, then its name. No gap is left when there's no logo to show. */
export function logoLine(words, url) {
  const pic = logoImg(url);
  if (pic) {
    pic.addEventListener('load', async () => pic.classList.toggle('dark', await isDark(pic.src)));
  }
  return h('div.logoline.body-s.muted', null, pic, h('span.one', null, words));
}

export const message = (title, body, action) =>
  h('div.message', null, h('div.headline-s', null, title), body && h('div.body-l', null, body), action);

export const skeleton = (wide = false) =>
  h('div.skel', { class: wide ? 'wide' : '' }, h('i'), h('div', null, Array.from({ length: 7 }, () => h('b'))));

export const screenTitle = (title, sub) => h('div.stitle', null, h('div.headline-l', null, title), sub && h('div.body-l.muted', null, sub));

export const badge = (t) => h('div.spec.label-s', null, t);

/** A text box: OK opens the TV's keyboard, Up and Down move on. */
export function textBox({ value = '', placeholder = '', password = false, search = false, onInput, ...f }) {
  const input = h('input', { type: password ? 'password' : 'text', placeholder, tabindex: -1, spellcheck: 'false', autocomplete: 'off' });
  input.value = value;
  input.addEventListener('input', () => onInput && onInput(input.value));
  const box = h('div.box', { class: search ? 'searchbox' : '', f: { ok: () => input.focus(), blur: () => input.blur(), ...f } }, search && icon('search'), input);
  box.input = input;
  return box;
}

export const field = (label, opts) => {
  const box = textBox(opts);
  const el = h('div.field', null, h('div.lab.label-m', null, label), box);
  el.input = box.input;
  return el;
};

/**
 * A panel of options sliding in from the right. [list]: {header} or {title, sub, selected, ok,
 * long}. Focus stays in it until it's closed. Returns {close}.
 */
export function panel(host, title, list, { empty = '', onClose } = {}) {
  const options = list.filter((o) => !o.header);
  const start = options.find((o) => o.selected) || options[0];
  const track = vscroll(h('div.vtrack', null, list.map((o) => (o.header
    ? h('div.seclabel.label-s', null, o.header)
    : listItem(o.title, { sub: o.sub, selected: o.selected, ok: o.ok, long: o.long, first: o === start, trail: o.selected && icon('check') })))), dp(180), { onlyWhenHidden: true });
  const el = h('div.panel', null, h('h2.headline-s', null, title), h('div.vscroll.fade', null, track), !options.length && h('div.li.muted', null, empty));
  host.append(el);
  const back = focus.current;
  focus.push(el);
  focus.first(el, { instant: true });
  return {
    el,
    /** [refocus]: puts focus back where it was before the panel opened. */
    close(refocus = true) {
      focus.pop(el);
      el.remove();
      if (refocus && back && document.contains(back)) focus.set(back);
      if (onClose) onClose();
    },
  };
}

/** Four-digit PIN: number keys on the remote, or the on-screen pad. [check] returns an error text, or nothing. */
export function pinPad(title, check) {
  let pin = '';
  let busy = false;
  const dots = h('div.dots', null, [0, 1, 2, 3].map(() => h('i')));
  const note = h('div.body-m.muted', null, ' ');
  const draw = () => [...dots.children].forEach((d, i) => d.classList.toggle('on', i < pin.length));
  const type = async (d) => {
    if (busy || pin.length >= 4) return;
    pin += d;
    draw();
    if (pin.length < 4) return;
    busy = true;
    note.className = 'body-m muted';
    clear(note, 'Checking…');
    const error = await check(pin);
    busy = false;
    if (!error) return;
    pin = '';
    draw();
    note.className = 'body-m accent';
    clear(note, error);
  };
  const erase = () => {
    pin = pin.slice(0, -1);
    draw();
  };
  const key = (k) => h('div.key.headline-s', { f: { ok: () => (k === '⌫' ? erase() : type(k)), first: k === '1', key: (n) => /^\d$/.test(n) && (type(n), true) } }, k);
  return h('div.pin', null, h('div.headline-m', null, title), dots, note,
    h('div.keys', null, ['1', '2', '3', '4', '5', '6', '7', '8', '9', '⌫', '0'].map(key)));
}

/** A line that keeps changing, for loading pages. */
export function cycling(lines, ms = 1900) {
  const el = h('div.steps.label-l', null, lines[0]);
  let i = 0;
  (async () => {
    for (;;) {
      await sleep(ms);
      if (!el.isConnected) return;
      i = (i + 1) % lines.length;
      const next = h('span', { style: 'animation:enter .4s;display:inline-block' }, lines[i]);
      clear(el, next);
    }
  })();
  return el;
}

export const rail = () => h('div.rail', null, h('i'));

export { add, clear, h, icon, img };
