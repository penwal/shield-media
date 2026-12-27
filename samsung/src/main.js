// Plex Reforged for Samsung TVs. The installed part (shell/boot.js) downloads this and runs it.
import { iptv } from './iptv/repository.js';
import { live } from './iptv/live.js';
import { Plex } from './plex/library.js';
import { session } from './plex/session.js';
import { ProfilesPage, SettingsPage } from './screens/account.js';
import { GuidePage } from './screens/guide.js';
import { LiveHomePage } from './screens/livehome.js';
import { LivePage } from './screens/live.js';
import { ForYouPage, HomePage, LibraryPage, SearchPage, homeReady } from './screens/plex.js';
import { VaultPage } from './screens/vault.js';
import { isPremium } from './plex/library.js';
import { startSetup } from './setup.js';
import { settings } from './store.js';
import { h, mark, sleep } from './ui/dom.js';
import { focus, listen } from './ui/focus.js';
import { makeMenu } from './ui/menu.js';
import { nav } from './ui/nav.js';
import { button, rail, setSize } from './ui/parts.js';

const shell = window.SHELL || { ready() {}, update: async () => null };
const MIN_WELCOME_MS = 1800;
const MAX_WELCOME_MS = 25000;

setSize(settings.get('uiSize'));
const root = h('div', { id: 'app' });
document.body.append(h('div', { id: 'video' }), root);

// ---- sections ----

const menu = makeMenu((id, library) => {
  if (id === 'profile') {
    nav.push(new ProfilesPage());
    return;
  }
  // The Blu-Ray room opens over the app; leaving it lands on Home.
  const room = library && library.type === 'movie' && isPremium(library.title);
  menu.current = room ? 'home' : id;
  const page = room || id === 'home' ? new HomePage() : id === 'search' ? new SearchPage() : id === 'foryou' ? new ForYouPage()
    : id === 'live' ? new LiveHomePage() : id === 'settings' ? new SettingsPage() : new LibraryPage(library);
  nav.section(page);
  if (room) nav.push(new VaultPage(library));
}, (library) => {
  // Long press on a library: the server scans it for new files.
  const s = session.state.value;
  return s && s.is === 'ready' ? new Plex(s.server).scanSection(library.key) : Promise.resolve('Not connected');
});
nav.init(root, menu);
nav.onExit = () => {
  live.stop();
  try {
    window.tizen.application.getCurrentApplication().exit();
  } catch (e) { /* not on a TV */ }
};

/** The menu's libraries and profile. The last good ones stay while Plex reconnects. */
let menuFor = null;
session.state.on(async (s) => {
  if (s.is === 'signedOut') {
    menuFor = null;
    menu.libraries = [];
    menu.profile = null;
  }
  if (s.is !== 'ready') return;
  const plex = new Plex(s.server);
  if (menuFor === plex.key) return;
  menuFor = plex.key;
  session.user().then(async (account) => {
    const name = session.profileName || (account && (account.title || account.username));
    if (!name) return;
    menu.profile = { name, image: account && account.thumb };
    const me = (await session.homeUsers()).find((u) => u.title === name);
    if (me && me.thumb) menu.profile = { name, image: me.thumb };
  });
  for (let wait = 2000; menuFor === plex.key; wait = Math.min(wait * 2, 32000)) {
    try {
      const libraries = (await plex.sections()).filter((x) => x.type === 'movie' || x.type === 'show');
      if (menuFor !== plex.key) return;
      menu.libraries = libraries;
      // Genres and collections load now, so each library's filter bar is ready when it opens.
      libraries.forEach((x) => {
        plex.genres(x.key).catch(() => {});
        plex.collections(x.key).catch(() => {});
      });
      return;
    } catch (e) {
      await sleep(wait);
    }
  }
});

// ---- the welcome screen ----

let locked = true; // keys wait until it's gone, so nothing moves behind it

const greeting = () => {
  const hour = new Date().getHours();
  return hour >= 5 && hour < 12 ? 'Good morning' : hour >= 12 && hour < 17 ? 'Good afternoon' : 'Good evening';
};

/** Over the app while it loads underneath, until Home has its rows (or there's nothing to wait for). */
async function welcome() {
  locked = true;
  const hello = h('div.display-s', { style: 'font-weight:600;margin-top:2.75rem' }, 'Welcome');
  const status = h('div.steps.label-l', null, 'Starting up');
  const box = h('div.layer', { style: 'transition:opacity .7s' }, h('div.center', null, h('div.in', null,
    h('div.row', { style: 'gap:1rem' }, mark(51, 56), h('div.headline-m', { style: 'font-weight:700' }, 'Plex Reforged')), hello, status, h('div', { style: 'height:1rem' }), rail())));
  root.append(box);
  const began = Date.now();
  const say = () => {
    const s = session.state.value.is;
    const slow = Date.now() - began > 8000;
    status.textContent = s === 'loading' ? (slow ? 'Still trying to reach your Plex server' : 'Connecting to your Plex server')
      : s === 'ready' ? 'Loading your movies and shows' : iptv.sync.value.is === 'running' ? 'Updating the TV guide' : 'Starting up';
  };
  const ticking = setInterval(say, 500);
  say();
  const connected = session.state.until((s) => s.is !== 'loading');
  connected.then(async (s) => {
    if (s.is !== 'ready') return;
    const user = session.profileName ? null : await session.user();
    const name = session.profileName || (user && (user.title || user.username));
    if (name) hello.textContent = `${greeting()}, ${name.split(' ')[0]}`;
  });
  shell.ready(); // it's on screen: this version works
  await Promise.race([connected.then((s) => (s.is === 'ready' ? homeReady.done.then(() => sleep(400)) : null)), sleep(MAX_WELCOME_MS)]);
  session.giveUpWaiting(); // only if it's still connecting
  await sleep(Math.max(0, MIN_WELCOME_MS - (Date.now() - began)));
  clearInterval(ticking);
  box.style.opacity = 0;
  locked = false;
  setTimeout(() => box.remove(), 700);
}

// ---- "it's starting": reminders for live TV programmes ----

let card = null;
setInterval(() => {
  const now = Date.now();
  if (iptv.reminders.value.some((r) => r.start < now - 600000)) iptv.saveReminders(iptv.reminders.value.filter((r) => r.start >= now - 600000));
  const due = !card && !locked && iptv.reminders.value.find((r) => Math.abs(r.start - now) < 60000);
  if (due) remind(due);
}, 5000);

function remind(r) {
  const at = new Date(r.start).toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' });
  const box = h('div.remind', null, h('div.label-s.accent', null, `${r.start > Date.now() ? 'STARTING' : 'STARTED'} AT ${at}`), h('div.title-l.l2', null, r.title), h('div.body-m.muted', null, r.channel),
    h('div.btns', { style: 'padding-top:.625rem', 'data-row': true }, button('Watch now', () => {
      close();
      watchReminder(r);
    }, { primary: true }), button('Dismiss', () => close())));
  const before = focus.current;
  root.append(box);
  focus.push(box);
  focus.first(box);
  const timer = setTimeout(() => close(), 25000);
  const close = () => {
    clearTimeout(timer);
    card = null;
    iptv.dropReminder(r);
    focus.pop(box);
    box.remove();
    if (before && document.contains(before)) focus.set(before);
    else focus.clear();
  };
  card = { close };
}

async function watchReminder(r) {
  if (r.source !== iptv.activeId) {
    iptv.setActive(r.source);
    for (let i = 0; i < 100 && !iptv.all; i += 1) await sleep(100);
  }
  const channel = (iptv.all || []).find((c) => c.key === r.key);
  if (!channel) return;
  menu.current = 'live';
  nav.section(new GuidePage());
  live.open(channel);
  nav.push(new LivePage());
}

// ---- updates ----

// A newer version is downloaded by the shell when the app starts. The TV often keeps the app in
// memory for days, so it's checked for on coming back to the app too, and starts over if there is one.
let lastCheck = Date.now();
document.addEventListener('visibilitychange', async () => {
  if (document.hidden || Date.now() - lastCheck < 3600000) return;
  lastCheck = Date.now();
  if (await shell.update() && nav.pages.length === 1 && !live.on) location.reload();
});

// ---- go ----

listen((name, repeat) => {
  if (locked) return;
  if (card && name === 'back') card.close();
  else nav.key(name, repeat);
});

const loading = welcome();
iptv.load();
startSetup(); // live TV and the TMDB key, from the "App Configurations" library in Plex
session.start().then(async () => {
  if (session.state.value.is !== 'ready') return;
  // An account with more than one Home profile asks who's watching, every time the app starts.
  if ((await session.homeUsers()).length < 2) return;
  homeReady.resolve();
  await loading;
  nav.push(new ProfilesPage(() => {
    homeReady.reset();
    if (session.state.value.is === 'ready') nav.section(new HomePage());
    welcome();
  }));
});
nav.section(new HomePage());

