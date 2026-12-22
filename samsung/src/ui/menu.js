// The side menu: app/navigation/SideMenu.kt.
import { isPremium } from '../plex/library.js';
import { clear, h, icon, mark } from './dom.js';
import { focus, vscroll } from './focus.js';
import { dp } from './parts.js';

const BEFORE = [['search', 'Search', 'search'], ['home', 'Home', 'house'], ['foryou', 'For You', 'sparkles']];

/**
 * [select](id, library) when something is chosen; `profile` for who's watching. [scan](library)
 * on a long press on a library: the server scans it, and the line it returns shows for a moment.
 */
export function makeMenu(select, scan) {
  const status = new Map();
  let current = 'home';
  let libraries = [];
  let profile = null;
  const scroll = vscroll(h('div.vtrack'), dp(120), { onlyWhenHidden: true });
  const account = h('div');
  const el = h('div.menu', null,
    h('div.brand', null, mark(), h('div.words', null, h('div.title-m', { style: 'font-weight:700' }, 'Plex Reforged'), h('div.label-s.faint', null, 'PLEX · LIVE TV'))),
    h('div.m-scroll', null, scroll), account);

  const section = (t) => h('div.section.label-s', null, h('span', null, t));
  const item = (id, label, ic, library) => {
    const long = library && scan ? () => scanning(id, library) : undefined;
    const row = h('div.m-item.title-m', { class: id === current ? 'sel' : '', f: { ok: () => select(id, library), long } },
      typeof ic === 'string' ? icon(ic) : ic, h('span.m-label', null, status.get(id) || label));
    row._id = id;
    return row;
  };
  const draw = () => {
    const had = focus.current && el.contains(focus.current) ? focus.current._id : null;
    clear(scroll, BEFORE.map((i) => item(...i)),
      libraries.length > 0 && section('Library'),
      libraries.map((s) => item(`library/${s.key}`, s.title, s.type === 'show' ? 'tv_minimal' : isPremium(s.title) ? 'disc_3' : 'film', s)),
      section('Live TV'), item('live', 'Live TV', 'radio'));
    clear(account, section('Account'),
      profile && item('profile', profile.name, h('div.avatar.label-l', null, profile.name.slice(0, 1).toUpperCase(), profile.image && h('img', { src: profile.image, alt: '' }))),
      item('settings', 'Settings', 'settings'));
    if (had) focus.set(find(had) || find(current));
  };
  const find = (id) => [...el.querySelectorAll('.m-item')].find((r) => r._id === id);
  const show = (id, line) => {
    if (line) status.set(id, line);
    else status.delete(id);
    draw();
  };
  const scanning = async (id, library) => {
    if (status.has(id)) return;
    show(id, 'Starting a scan…');
    show(id, await scan(library));
    setTimeout(() => show(id, null), 3500);
  };
  draw();

  return {
    el,
    /** Opening the menu always lands on the current section. */
    focus: () => focus.set(find(current) || find('home'), { instant: true }),
    atHome: () => current === 'home',
    goHome: () => select('home'),
    set current(id) {
      current = id;
      draw();
    },
    get current() { return current; },
    set libraries(l) {
      // Regular movie libraries, then Blu-Ray, then TV.
      const rank = (s) => (s.type === 'show' ? 2 : isPremium(s.title) ? 1 : 0);
      libraries = l.map((s, i) => [s, i]).sort((a, b) => rank(a[0]) - rank(b[0]) || a[1] - b[1]).map((x) => x[0]);
      draw();
    },
    set profile(p) {
      profile = p;
      draw();
    },
  };
}
