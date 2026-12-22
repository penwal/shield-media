import icons from 'virtual:icons';

/**
 * Makes an element. Tag may carry classes ("div.row.grow"; the tag itself can be left out).
 * [props]: class, style (text), on* handlers, `f` (makes it focusable, see focus.js), anything
 * else as an attribute. Kids: elements, text, arrays; null and false are skipped.
 */
export function h(tag, props, ...kids) {
  const [name, ...cls] = tag.split('.');
  const el = document.createElement(name || 'div');
  if (cls.length) el.className = cls.join(' ');
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue;
    if (k === 'class') el.className = `${el.className} ${v}`.trim();
    else if (k === 'style') el.style.cssText = v;
    else if (k === 'f') {
      el._f = v;
      el.classList.add('f');
    } else if (k.startsWith('on')) el.addEventListener(k.slice(2).toLowerCase(), v);
    else el.setAttribute(k, v === true ? '' : v);
  }
  return add(el, kids);
}

export function add(el, ...kids) {
  for (const k of kids.flat(Infinity)) {
    if (k == null || k === false || k === true) continue;
    el.append(k.nodeType ? k : String(k));
  }
  return el;
}

export function clear(el, ...kids) {
  el.textContent = '';
  return add(el, kids);
}

// The few icons the Kotlin app takes from Material's set, in the same line style as the rest.
const EXTRA = {
  x: '<path d="M18 6 6 18"/><path d="m6 6 12 12"/>',
  expand_more: '<path d="m6 9 6 6 6-6"/>',
  thumbs_down: '<path d="M17 14V2"/><path d="M9 18.12 10 14H4.17a2 2 0 0 1-1.92-2.56l2.33-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.76a2 2 0 0 0-1.79 1.11L12 22a3.13 3.13 0 0 1-3-3.88Z"/>',
  undo: '<path d="M9 14 4 9l5-5"/><path d="M4 9h10.5a5.5 5.5 0 0 1 0 11H11"/>',
};

export function icon(name, cls = '') {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  s.setAttribute('viewBox', '0 0 24 24');
  s.setAttribute('class', `icon ${cls}`.trim());
  s.innerHTML = icons[name] || EXTRA[name] || '';
  return s;
}

/** An image that fades in once it has loaded, and goes away if it can't be. */
export function img(url, cls = '') {
  if (!url) return null;
  const el = h('img', { class: cls, alt: '' });
  el.onload = () => el.classList.add('on');
  el.onerror = () => el.remove();
  el.src = url;
  return el;
}

/** The app's triangle. */
export function mark(w = 44, hgt = 48) {
  const d = document.createElement('div');
  d.innerHTML = `<svg width="${w}" height="${hgt}" viewBox="0 0 22 24"><path d="M2.64 1.92v20.16L21.56 12z" fill="#F0B429"/></svg>`;
  return d.firstChild;
}

export const sleep = (ms) => new Promise((r) => { setTimeout(r, ms); });
export const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));
export const pad = (n) => String(n).padStart(2, '0');
