import { clamp } from './dom.js';

/**
 * Moving around with the remote. Focusable elements have class "f" and `_f`:
 *   ok()     OK pressed          long()   OK held
 *   focus()  took focus          key(k)   a key while focused; true = handled
 * Positions come from the page's layout (offsetLeft/Top) and each scroller's target position, not
 * from what's on screen, so they're right in the middle of an animation too.
 *
 * Scopes: while something is open on top (a panel), focus can't leave it.
 */
export const focus = {
  current: null,
  scopes: [],
  /** Called when there's nowhere to go that way; the frame opens the menu on Left. */
  edge: null,

  /** The page on screen; the menu and pages underneath are outside it. */
  base: document.body,

  get scope() { return this.scopes[this.scopes.length - 1] || this.base; },
  push(el) { this.scopes.push(el); },
  pop(el) { this.scopes = this.scopes.filter((s) => s !== el); },

  set(el, { instant = false } = {}) {
    if (!el) return false;
    const old = this.current;
    if (old !== el) {
      if (old) {
        old.classList.remove('focus');
        if (old._f.blur) old._f.blur();
      }
      this.current = el;
      el.classList.add('focus');
    }
    reveal(el, instant);
    if (old !== el && el._f.focus) el._f.focus();
    return true;
  },

  clear() {
    const old = this.current;
    this.current = null;
    if (!old) return;
    old.classList.remove('focus');
    if (old._f.blur) old._f.blur();
  },

  /** Focuses the first thing inside [el] (or the one marked `_f.first`). */
  first(el = this.scope, opts) {
    const all = focusables(el);
    return this.set(all.find((e) => e._f.first) || all[0], opts);
  },

  /** Whether what had focus is still there (a screen may have redrawn itself). */
  alive() { return !!this.current && this.scope.contains(this.current); },

  move(dir) {
    if (!this.alive()) return this.first() || (this.edge ? this.edge(dir) : false);
    const cur = this.current;
    // Something around the focused element may do its own moving (the library grid).
    for (let p = cur.parentElement; p; p = p.parentElement) {
      if (p._nav) {
        const r = p._nav(dir, cur);
        if (r) return r === true ? true : this.set(r);
      }
      if (p === this.scope) break;
    }
    const next = nearest(cur, dir, this.scope);
    if (next) return this.set(next);
    return this.edge ? this.edge(dir) : false;
  },
};

const focusables = (el) => [...el.querySelectorAll('.f')].filter((e) => e.offsetParent !== null);

function rect(el) {
  let x = 0;
  let y = 0;
  for (let e = el; e && e !== document.body; e = e.offsetParent) {
    x += e.offsetLeft - (e._sx || 0);
    y += e.offsetTop - (e._sy || 0);
  }
  return { x, y, w: el.offsetWidth, h: el.offsetHeight, r: x + el.offsetWidth, b: y + el.offsetHeight };
}

function nearest(cur, dir, scope) {
  const a = rect(cur);
  const row = cur.closest('[data-row]');
  const sideways = dir === 'left' || dir === 'right';
  let best = null;
  let score = Infinity;
  for (const el of focusables(scope)) {
    if (el === cur) continue;
    // Sideways stays in the row; up and down leaves it.
    if (row && row.contains(el) !== sideways) continue;
    const b = rect(el);
    let main;
    let cross;
    if (sideways) {
      const past = (b.x + b.w / 2) - (a.x + a.w / 2);
      if (dir === 'right' ? past <= 0 : past >= 0) continue;
      if (Math.max(b.y - a.b, a.y - b.b) > 0) continue; // only things level with this one
      main = dir === 'right' ? b.x - a.r : a.x - b.r;
      cross = Math.abs(b.y + b.h / 2 - a.y - a.h / 2);
    } else {
      const mid = b.y + b.h / 2;
      if (dir === 'down' ? mid <= a.b - 2 : mid >= a.y + 2) continue;
      main = dir === 'down' ? b.y - a.b : a.y - b.b;
      // From something wide (a text box) down to a row of buttons: the first of them.
      cross = Math.max(0, b.x - a.r, a.x - b.r) * 3 + (a.w > b.w * 3 ? Math.abs(b.x - a.x) : Math.abs(b.x + b.w / 2 - a.x - a.w / 2));
    }
    const s = Math.max(0, main) * 10 + cross;
    if (s < score) {
      score = s;
      best = el;
    }
  }
  return best;
}

/** Scrolls whatever is around [el] so it sits at each scroller's pivot. */
function reveal(el, instant) {
  for (let p = el.parentElement; p; p = p.parentElement) if (p._reveal) p._reveal(el, instant);
}

function offsetIn(el, box, side) {
  let v = 0;
  for (let e = el; e && e !== box; e = e.offsetParent) v += e[side];
  return v;
}

/** Makes [track] (inside a clipping box) scroll sideways, with the focused item held at [pivot]. */
export function hscroll(track, pivot, box) {
  track._sx = 0;
  track._reveal = (el, instant) => {
    const max = Math.max(0, track.offsetWidth - (box || track.parentElement).clientWidth);
    slide(track, '_sx', 'X', clamp(offsetIn(el, track, 'offsetLeft') - pivot, 0, max), instant);
  };
  return track;
}

/**
 * The same, up and down. [onlyWhenHidden] leaves the list alone while the focused item is fully
 * in view already. Things marked `_f.top` scroll it all the way up.
 */
export function vscroll(track, pivot, { onlyWhenHidden = false } = {}) {
  track._sy = 0;
  track._reveal = (el, instant) => {
    const view = track.parentElement.clientHeight;
    const max = Math.max(0, track.offsetHeight - view);
    const top = offsetIn(el, track, 'offsetTop');
    if (!el._f.top && onlyWhenHidden && top >= track._sy && top + el.offsetHeight <= track._sy + view) return;
    slide(track, '_sy', 'Y', el._f.top ? 0 : clamp(top - pivot, 0, max), instant);
  };
  return track;
}

function slide(track, key, axis, to, instant) {
  if (track[key] === to) return;
  track[key] = to;
  track.classList.toggle('instant', !!instant);
  track.style.transform = `translate${axis}(${-to}px)`;
  if (track._scrolled) track._scrolled(to);
}

// ---- keys ----

const KEYS = {
  37: 'left', 38: 'up', 39: 'right', 40: 'down', 13: 'ok', 10009: 'back', 27: 'back', 8: 'back',
  415: 'play', 19: 'pause', 10252: 'playpause', 413: 'stop', 417: 'forward', 412: 'rewind', 10233: 'forward', 10232: 'rewind', 32: 'playpause',
  427: 'chup', 428: 'chdown', 33: 'chup', 34: 'chdown', 10190: 'lastch', 457: 'info', 458: 'guide', 10225: 'search',
};
const WANTED = ['MediaPlayPause', 'MediaPlay', 'MediaPause', 'MediaStop', 'MediaFastForward', 'MediaRewind',
  'MediaTrackNext', 'MediaTrackPrevious', 'ChannelUp', 'ChannelDown', 'PreviousChannel', 'Info', 'Guide', 'Search',
  '0', '1', '2', '3', '4', '5', '6', '7', '8', '9'];
const LONG_MS = 550;
/** Done and Cancel on Samsung's on-screen keyboard. */
const IME_DONE = 65376;
const IME_CANCEL = 65385;

/**
 * Sends the remote's keys to [handle](name, repeat): the names above, "0".."9", and "ok" or
 * "long" for OK pressed or held. While typing, letters go to the text box.
 */
export function listen(handle) {
  WANTED.forEach((k) => {
    try {
      window.tizen.tvinputdevice.registerKey(k);
    } catch (e) { /* not on a TV, or this remote has no such key */ }
  });

  let timer = 0;
  let held = false;
  let down = false;
  document.addEventListener('keydown', (e) => {
    const box = document.activeElement;
    if (box && box.tagName === 'INPUT') {
      if (![13, 10009, 27, IME_DONE, IME_CANCEL, 38, 40].includes(e.keyCode)) return;
      box.blur();
      e.preventDefault();
      if (e.keyCode === 38 || e.keyCode === 40) handle(KEYS[e.keyCode], false);
      return;
    }
    const name = e.keyCode >= 48 && e.keyCode <= 57 ? String(e.keyCode - 48) : KEYS[e.keyCode];
    if (!name) return;
    e.preventDefault();
    if (name !== 'ok') {
      handle(name, e.repeat);
      return;
    }
    if (down) return;
    down = true;
    held = false;
    timer = setTimeout(() => {
      held = true;
      handle('long', false);
    }, LONG_MS);
  });
  document.addEventListener('keyup', (e) => {
    if (e.keyCode !== 13 || !down) return;
    down = false;
    clearTimeout(timer);
    if (!held) handle('ok', false);
  });
}
