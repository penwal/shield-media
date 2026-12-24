import { h } from './dom.js';
import { focus } from './focus.js';

/**
 * One screen. [full] screens (player, sign-in, Blu-ray room) cover the menu; others sit beside it.
 * Subclasses fill `el` in start(), which runs once it's on the page.
 */
export class Page {
  constructor(cls = '', { full = false } = {}) {
    this.el = h(full ? 'div.layer' : 'div.screen', { class: cls });
    this.full = full;
    this.cleanup = [];
  }

  get active() { return nav.top === this; }

  start() {}
  /** Back on top after what was opened over it closed. */
  resume() {}
  /** Something opened over it. */
  pause() {}
  /** A key before anything else sees it; true = handled. */
  key() { return false; }
  /** Back pressed; true = handled, else the screen closes. */
  back() { return false; }
  close() {}

  on(signal, f) { this.cleanup.push(signal.on(f)); }
  every(ms, f) {
    const t = setInterval(f, ms);
    this.cleanup.push(() => clearInterval(t));
  }

  /** Takes focus once there's something to focus, unless the viewer is in the menu or elsewhere. */
  claim(el, opts) {
    if (!this.active) {
      this.focused = el || null;
      return;
    }
    if (focus.scopes.length || (focus.alive() && !el)) return;
    if (el) focus.set(el, opts);
    else focus.first(this.el, opts);
  }
}

export const nav = {
  pages: [],
  menuOpen: false,
  /** Asked when Back is pressed in the menu on Home; leaves the app. */
  onExit: () => {},

  get top() { return this.pages[this.pages.length - 1]; },

  /** [menu]: {el, focus()} from ui/menu.js. */
  init(root, menu) {
    this.root = root;
    this.menu = menu;
    this.bg = h('div.bg');
    this.content = h('div.content');
    this.frame = h('div.frame', null, this.bg, this.content, h('div.scrim'), menu.el);
    root.append(this.frame);
    focus.edge = (dir) => dir === 'left' && !focus.scopes.length && !this.top.full && this.openMenu();
  },

  attach(page) {
    this.pages.push(page);
    (page.full ? this.root : this.content).append(page.el);
    this.show();
    page.start();
  },

  /** Pages under the top one are kept, but take no part in anything. */
  show() {
    const { top } = this;
    this.pages.forEach((p) => { p.el.style.display = p === top ? '' : 'none'; });
    this.frame.style.display = top.full ? 'none' : '';
    focus.scopes = [];
    focus.base = top.el;
  },

  /** Replaces everything with a section's own screen; sections start fresh each time. */
  section(page) {
    while (this.pages.length) this.drop();
    this.closeMenu(false);
    focus.clear();
    this.attach(page);
  },

  /** Opens [page] on top, in place of the [replacing] ones if given. */
  push(page, replacing = []) {
    const { top } = this;
    if (top && !replacing.includes(top)) {
      top.focused = this.menuOpen ? null : focus.current;
      top.pause();
    }
    this.closeMenu(false);
    focus.clear();
    replacing.forEach((p) => this.drop(p));
    this.attach(page);
  },

  drop(page = this.top) {
    if (!this.pages.includes(page)) return;
    this.pages = this.pages.filter((p) => p !== page);
    page.close();
    page.cleanup.forEach((f) => f());
    page.el.remove();
  },

  pop() {
    if (this.pages.length < 2) return;
    focus.clear();
    this.drop();
    this.show();
    const { top } = this;
    if (top.focused && top.el.contains(top.focused)) focus.set(top.focused, { instant: true });
    else focus.first(top.el, { instant: true });
    top.resume();
  },

  /** Closes [page] and anything over it; does nothing if it's gone already. */
  closePage(page) {
    if (!this.pages.includes(page)) return;
    while (this.top !== page) this.drop();
    this.pop();
  },

  openMenu() {
    if (this.menuOpen) return false;
    this.menuOpen = true;
    this.beforeMenu = focus.current;
    this.frame.classList.add('menu-open');
    focus.push(this.menu.el);
    this.menu.focus();
    return true;
  },

  closeMenu(refocus = true) {
    if (!this.menuOpen) return;
    this.menuOpen = false;
    this.frame.classList.remove('menu-open');
    focus.pop(this.menu.el);
    if (!refocus) return;
    if (this.beforeMenu && this.top.el.contains(this.beforeMenu)) focus.set(this.beforeMenu);
    else if (!focus.first(this.top.el)) focus.clear();
  },

  /** Cuts a hole in the app's background for the video underneath; {x, y, w, h, square}, or null for none. */
  hole(r) {
    this.bg.className = r ? `bg hole${r.square ? ' square' : ''}` : 'bg';
    this.bg.style.cssText = r ? `left:${r.x}px;top:${r.y}px;width:${r.w}px;height:${r.h}px` : '';
  },

  back() {
    if (this.menuOpen) {
      if (this.menu.atHome()) this.onExit();
      else this.menu.goHome();
      return;
    }
    if (this.top.back()) return;
    if (this.pages.length > 1) this.pop();
    else this.openMenu();
  },

  key(name, repeat) {
    const { top } = this;
    if (this.menuOpen) {
      if (name === 'right') {
        this.closeMenu();
        return;
      }
    } else if (top.key(name, repeat)) return;
    const cur = focus.alive() ? focus.current : null;
    if (cur && cur._f.key && cur._f.key(name, repeat)) return;
    if (['left', 'right', 'up', 'down'].includes(name)) focus.move(name);
    else if (name === 'back') this.back();
    else if (cur && name === 'long') (cur._f.long || cur._f.ok || (() => {}))();
    else if (cur && name === 'ok' && cur._f.ok) cur._f.ok();
  },
};
