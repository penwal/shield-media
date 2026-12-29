// Sign-in, "Who's watching?" and Settings.
import { session } from '../plex/session.js';
import { Plex, checkTmdbKey } from '../plex/library.js';
import { AUDIO_LANGUAGES, LIVE_BUFFERS, settings } from '../store.js';
import { clear, h, icon, sleep } from '../ui/dom.js';
import { focus, vscroll } from '../ui/focus.js';
import { Page, nav } from '../ui/nav.js';
import { SIZES, dp, field, listItem, pinPad, screenTitle, setSize, skeleton } from '../ui/parts.js';
import { iptv } from '../iptv/repository.js';
import { SourcesPage } from './sources.js';
import { checkAgain, keyLine, setupStatus, sourceLine } from '../setup.js';

/** "Go to plex.tv/link and enter this code": no typing passwords with a remote. */
export class SignInPage extends Page {
  constructor() { super('', { full: true }); }

  start() {
    const step = (n, words, strong) => h('div.step', null, h('div.n.title-s', null, n), h('div.title-l.muted', null, words), strong && h('div.title-l.accent', null, strong));
    this.tiles = h('div.tiles');
    this.line = h('div.body-l', null, 'Getting a code…');
    this.el.append(h('div.signin', null, h('div.display-s', null, 'Sign in to Plex'), step(1, 'On your phone or computer, go to', 'plex.tv/link'),
      step(2, 'Enter this code'), this.tiles, h('div.waiting', null, h('i'), this.line)));
    this.show('    ');
    this.run();
  }

  show(code) { clear(this.tiles, [...code].map((c) => h('b', null, c))); }

  async run() {
    const here = () => nav.pages.includes(this);
    while (here()) {
      let pin;
      try {
        pin = await session.createPin();
      } catch (e) {
        this.line.textContent = "Couldn't reach plex.tv. Check the internet connection.";
        await sleep(5000);
        continue;
      }
      this.show(pin.code);
      this.line.textContent = 'Waiting for you to sign in…';
      // A code is good for a while; then a new one.
      for (const began = Date.now(); here() && Date.now() - began < 10 * 60000;) {
        await sleep(2000);
        if (here() && await session.checkPin(pin).catch(() => false)) {
          nav.closePage(this);
          return;
        }
      }
    }
  }
}

/** "Who's watching?": the account's Plex Home profiles, with a PIN pad for protected ones. */
export class ProfilesPage extends Page {
  constructor(done = () => {}) {
    super('', { full: true });
    this.done = done;
  }

  async start() {
    this.el.style.background = 'var(--bg)';
    this.el.append(h('div', { style: 'padding-top:12rem' }, skeleton()));
    this.users = await session.homeUsers();
    if (nav.pages.includes(this)) this.list();
  }

  list(error) {
    this.pin = false;
    const current = session.profileName;
    const one = (u) => {
      const now = u.title === current;
      return h('div.profile', { f: { ok: () => this.pick(u), first: now } },
        h('div.art.display-s', null, u.title.slice(0, 1).toUpperCase(), u.thumb && h('img', { src: u.thumb, alt: '' })),
        h('div.title-m.one', null, u.title), h('div.label-m', { class: now ? 'accent' : 'faint' }, now ? 'Current' : u.protected ? 'PIN' : ' '));
    };
    clear(this.el, h('div.center', { style: 'background:none' }, h('div.display-s', null, "Who's watching?"),
      h('div.profiles', null, this.users.map(one)), h('div.body-l.accent', { style: 'margin-top:3rem' }, error || ' ')));
    focus.clear();
    this.claim();
  }

  async pick(u) {
    if (u.title === session.profileName) {
      this.finish();
      return;
    }
    if (u.protected) {
      this.pin = true;
      clear(this.el, h('div.center', { style: 'background:none' }, pinPad(`Enter PIN for ${u.title}`, async (pin) => {
        const ok = await session.switchProfile(u, pin).catch(() => false);
        if (ok) this.finish();
        return ok ? null : 'Wrong PIN';
      })));
      focus.clear();
      this.claim();
      return;
    }
    if (await session.switchProfile(u, null).catch(() => false)) this.finish();
    else this.list("Couldn't switch profile");
  }

  finish() {
    nav.closePage(this);
    this.done();
  }

  back() {
    if (this.pin) this.list();
    else this.finish();
    return true;
  }
}

/** Typical bitrates: 1080p 8-20 Mbps, 4K streaming copies 25-40, 4K remuxes 60-80 and up. */
const verdict = (mbps) => (mbps >= 100 ? 'Plays everything, including 4K remuxes'
  : mbps >= 60 ? 'Plays almost everything; the biggest 4K remuxes (80+ Mbps) may buffer'
    : mbps >= 25 ? 'Fine for 1080p and most 4K; 4K remuxes (60-80 Mbps) may buffer'
      : mbps >= 10 ? 'Fine for 1080p; 4K files may buffer' : 'HD files may buffer at this speed');

/** The pages of Settings, listed down its left side. */
const PAGES = [['account', 'Plex account', 'users'], ['live', 'Live TV', 'radio'], ['channels', 'Channels', 'list_video'], ['playback', 'Playback', 'play'], ['display', 'Display', 'sliders_horizontal'], ['about', 'About', 'info']];

export class SettingsPage extends Page {
  start() {
    this.page = 'account';
    // Moving down the list shows each page; Right goes into it, and Left comes back to its name.
    this.list = h('div.s-list', null, PAGES.map(([id, label, ic]) => Object.assign(listItem(label, { lead: icon(ic), focus: () => this.open(id) }), { _id: id })));
    this.list._nav = (dir, cur) => {
      if (dir === 'left') return false;
      if (dir === 'right') return this.body.querySelector('.f') || true;
      return (dir === 'down' ? cur.nextElementSibling : cur.previousElementSibling) || true;
    };
    this.body = vscroll(h('div.vtrack'), dp(180), { onlyWhenHidden: true });
    this.body._nav = (dir, cur) => {
      if (dir === 'left') return this.tab();
      const all = [...this.body.querySelectorAll('.f')];
      return (dir !== 'right' && all[all.indexOf(cur) + (dir === 'down' ? 1 : -1)]) || true;
    };
    this.el.append(screenTitle('Settings'), this.list, h('div.vscroll.fade.s-body', null, this.body));
    this.on(session.state, () => this.draw());
    // Channel groups appear once the live TV source has loaded, and redraw as they're switched.
    this.on(iptv.changed, () => this.draw());
    // Typing a key isn't interrupted: only the page showing these is redrawn, and only when they change.
    let shown = '';
    const redraw = () => {
      const now = JSON.stringify(this.setupRows().map((r) => r.textContent));
      if (now !== shown && this.page === 'account') this.draw();
      shown = now;
    };
    [setupStatus, iptv.sync, iptv.sources].forEach((s) => this.on(s, redraw));
    this.open(this.page);
    this.claim(this.tab());
    this.findName();
  }

  /** The open page's name in the list. */
  tab() { return [...this.list.children].find((e) => e._id === this.page); }

  open(id) {
    if (id === this.page && this.body.firstChild) return;
    this.page = id;
    [...this.list.children].forEach((e) => e.classList.toggle('sel', e._id === id));
    this.body._sy = 0;
    this.body.style.transform = '';
    this.draw();
  }

  async findName() {
    const user = session.profileName ? null : await session.user();
    this.name = session.profileName || (user && (user.title || user.username));
    if (nav.pages.includes(this)) this.draw();
  }

  resume() { this.findName(); }

  draw() {
    // Where the remote is, was before the menu, or will be when this screen is back on top.
    const at = !this.active ? this.focused : nav.menuOpen ? nav.beforeMenu : focus.current;
    const inside = at && this.body.contains(at);
    clear(this.body, this[this.page]());
    if (!inside) return;
    const all = [...this.body.querySelectorAll('.f')];
    const same = all.find((e) => e._name === at._name) || all[0] || this.tab();
    if (!this.active) this.focused = same;
    else if (nav.menuOpen) nav.beforeMenu = same;
    else if (!focus.scopes.length) focus.set(same, { instant: true });
  }

  // ---- the pieces pages are made of ----

  /** A titled card of settings. */
  card(title, ...rows) { return [h('h3.title-s', null, title), h('div.scard', null, rows)]; }

  /** A setting that does something, or steps to its next [value], when chosen. */
  action(name, title, sub, ok, value) { return Object.assign(listItem(title, { sub, ok, trail: value }), { _name: name }); }

  /** One that goes to the next of [values] each time it's pressed; [show]: what it's called. */
  cycle(name, key, values, title, sub, show) {
    return this.action(name, title, sub, () => {
      settings.set(key, values[(values.indexOf(settings.get(key)) + 1) % values.length]);
      if (key === 'uiSize') setSize(settings.get(key));
      this.draw();
    }, show);
  }

  toggle(name, title, sub, on, set) {
    return this.action(name, title, sub, () => {
      set(!on);
      this.draw();
    }, h('div.switch', { class: on ? 'on' : '' }));
  }
  /** A switch for one of the app's settings. */
  setting(key, title, sub) { return this.toggle(key, title, sub, settings.get(key), (v) => settings.set(key, v)); }

  /** Something to read, with nothing to choose. */
  info(title, sub, value) {
    return h('div.li', null, h('div.grow', null, h('div.label-l', null, title), sub && h('div.sup.body-s', null, sub)), value && h('div.trail.label-m.muted', null, value));
  }

  // ---- the pages ----

  account() {
    const s = session.state.value;
    if (s.is !== 'ready') {
      return this.card('Profile', s.is === 'signedOut' ? this.action('signin', 'Sign in with Plex', 'Link this TV to your Plex account', () => nav.push(new SignInPage()))
        : this.action('reconnect', 'Reconnect to Plex', null, () => session.discover()));
    }
    return [
      this.card('Profile',
        this.action('profile', 'Switch profile', this.name ? `Watching as ${this.name}` : 'Plex Home users', () => nav.push(new ProfilesPage())),
        this.action('signout', 'Sign out of Plex', null, () => session.signOut())),
      this.card('Server',
        this.action('server', 'Plex server', 'Select to look for your servers again', () => session.discover(), s.server.name),
        this.speedRow(s.server)),
      this.card('From App Configurations', this.setupRows(), this.action('setup', 'Check again', 'Reads it from Plex again and adds back anything removed here', checkAgain)),
      this.card('Release dates', this.tmdbRow()),
    ];
  }

  /** What came from the App Configurations library in Plex, and whether it's working. */
  setupRows() {
    const s = setupStatus.value;
    if (s.is === 'checking') return [this.info('Looking for your App Configurations library…')];
    if (s.is === 'none') return [this.info('No App Configurations library', "This Plex account can't see one on this server")];
    if (s.is === 'unreadable') return [this.info("Couldn't read App Configurations", "Plex didn't answer. Check again in a moment")];
    if (!s.sources.length && !s.tmdb) return [this.info('Nothing to add', "The library is there, but its video's description has no live TV login or TMDB key")];
    const rows = s.sources.map(sourceLine).map((l) => this.info(l.title, l.detail, l.value));
    if (s.tmdb) rows.push(this.info('TMDB key', keyLine(s.tmdb)[1], keyLine(s.tmdb)[0]));
    return rows;
  }

  live() {
    const [buffer, , about] = LIVE_BUFFERS[settings.get('liveBuffer')];
    return [
      this.card('Your service', this.action('sources', 'Live TV sources', 'Xtream Codes accounts and M3U playlists', () => nav.push(new SourcesPage()))),
      this.card('Watching',
        this.setting('livePreview', 'Play the channel you stop on', 'On the Live page, a moment after its picture'),
        this.setting('upIsNext', 'Up button goes to the next channel', 'Off: the Up button goes to the previous channel'),
        this.cycle('buffer', 'liveBuffer', [0, 1, 2], 'Buffer', about, buffer)),
      this.card('Parental lock', this.action('lock', iptv.hasPin ? 'Remove parental PIN' : 'No PIN set',
        iptv.hasPin ? 'Turns the lock off and unlocks every group' : 'In the guide, open Channel groups and hold OK on a group to lock it', () => iptv.hasPin && this.askPin())),
    ];
  }

  channels() {
    const all = iptv.allGroups();
    const { hidden } = iptv;
    const listed = all.filter((g) => iptv.show247 || !iptv.is247(g));
    return [
      this.card('24/7 channels', this.toggle('247', 'Show 24/7 channels', 'They play one show or movie series nonstop', iptv.show247, (v) => iptv.setShow247(v))),
      listed.length ? this.card(`Channel groups  ·  ${listed.filter((g) => !hidden.has(g)).length} of ${all.length} on`,
        listed.map((g) => this.toggle(`group/${g}`, g, null, !hidden.has(g), (v) => iptv.setHidden(g, !v))))
        : this.card('Channel groups', this.info('No groups to show', iptv.sources.value.length ? 'They appear once your live TV source has loaded' : 'Add a live TV source to choose its channel groups here')),
    ];
  }

  playback() {
    return [
      this.card('Picture',
        this.info('Plex quality', 'Plays the original file whenever this TV can. Plex converts the rest (DTS and TrueHD sound, Dolby Vision without HDR10).', 'Original'),
        this.setting('stats', 'Playback stats', 'Shows technical details over the video')),
      this.card('Sound', this.cycle('language', 'audioLanguage', AUDIO_LANGUAGES.map((l, i) => i), 'Preferred audio language', 'Movies and shows start in this language when they have it', AUDIO_LANGUAGES[settings.get('audioLanguage')][0])),
    ];
  }

  display() {
    return [
      this.card('Interface', this.cycle('size', 'uiSize', Object.keys(SIZES), 'Interface size', 'Makes text, posters and menus smaller or larger', settings.get('uiSize'))),
      this.card('Home', this.setting('majorOnly', 'Major titles only', 'Home shows big releases. Movies still lists everything.')),
    ];
  }

  about() { return this.card('App', this.info('Plex Reforged for Samsung TVs', 'Updates by itself when a new version comes out', APP_VERSION)); }

  speedRow(server) {
    const last = session.speed.value;
    const title = this.testing ? `Testing connection to ${server.name}…` : last ? `Connection to ${server.name}: ${last.toFixed(0)} Mbps` : `Test connection speed to ${server.name}`;
    const sub = this.testing ? 'Downloading part of a movie for a few seconds' : this.problem ? `Couldn't test: ${this.problem}`
      : last ? `${verdict(last)}. Select to test again.` : 'Shows which movies will play smoothly from your server';
    return this.action('speed', title, sub, async () => {
      if (this.testing) return;
      this.testing = true;
      this.problem = null;
      this.draw();
      await new Plex(server).speedTest().catch((e) => { this.problem = e.message || "The test didn't finish."; });
      this.testing = false;
      if (nav.pages.includes(this)) this.draw();
    });
  }

  tmdbRow() {
    const note = h('div.body-s.muted', { style: 'padding:.375rem 0' }, 'Adds when New & Coming Soon movies come to streaming and Blu-ray.');
    const box = field('TMDB API key (optional)', {
      value: session.tmdbKey || '', placeholder: 'From themoviedb.org: Settings, then API', password: true,
      onInput: (v) => {
        clearTimeout(this.keyTimer);
        this.keyTimer = setTimeout(async () => {
          session.tmdbKey = v;
          if (!v.trim()) return;
          const ok = await checkTmdbKey(v);
          note.textContent = ok ? 'Key works: New & Coming Soon shows streaming and Blu-ray dates.' : "TMDB didn't accept this key. Check it was copied in full.";
          note.className = `body-s ${ok ? 'muted' : 'accent'}`;
        }, 700);
      },
    });
    box.querySelector('.f')._name = 'tmdb';
    return h('div', { style: 'padding:.5rem 1rem' }, box, note);
  }

  /** Turning the lock off needs the PIN, or it wouldn't be much of a lock. */
  askPin() {
    const box = h('div.layer', { style: 'background:var(--bg)' }, h('div.center', { style: 'background:none' }, pinPad('Enter the parental PIN to remove it', async (pin) => {
      if (!iptv.unlock(pin)) return 'Wrong PIN';
      iptv.setPin(null);
      this.closePin();
      this.draw();
      return null;
    })));
    this.pinBox = box;
    this.el.append(box);
    focus.push(box);
    focus.first(box);
  }

  closePin() {
    focus.pop(this.pinBox);
    this.pinBox.remove();
    this.pinBox = null;
    focus.set([...this.body.querySelectorAll('.f')].find((e) => e._name === 'lock') || this.tab());
  }

  back() {
    if (!this.pinBox) return false;
    this.closePin();
    return true;
  }
}

