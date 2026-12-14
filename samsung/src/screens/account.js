// Sign-in, "Who's watching?" and Settings.
import { session } from '../plex/session.js';
import { Plex, checkTmdbKey } from '../plex/library.js';
import { AUDIO_LANGUAGES, LIVE_BUFFERS, settings } from '../store.js';
import { clear, h, sleep } from '../ui/dom.js';
import { focus, vscroll } from '../ui/focus.js';
import { Page, nav } from '../ui/nav.js';
import { SIZES, dp, field, listItem, pinPad, screenTitle, setSize, skeleton } from '../ui/parts.js';
import { iptv } from '../iptv/repository.js';
import { SourcesPage } from './sources.js';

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

export class SettingsPage extends Page {
  start() {
    this.track = vscroll(h('div.list.vtrack'), dp(180), { onlyWhenHidden: true });
    this.el.append(screenTitle('Settings'), h('div.vscroll.fade', { style: 'top:6rem' }, this.track));
    this.on(session.state, () => this.draw());
    this.draw();
    this.findName();
  }

  async findName() {
    const user = session.profileName ? null : await session.user();
    this.name = session.profileName || (user && (user.title || user.username));
    if (nav.pages.includes(this)) this.draw();
  }

  resume() { this.findName(); }

  draw() {
    const had = focus.current && this.track.contains(focus.current) ? focus.current._name : this.focused && this.focused._name;
    const s = session.state.value;
    const label = (t) => h('div.seclabel.label-s', null, t);
    const item = (name, title, sub, ok, extra) => Object.assign(listItem(title, { sub, ok, ...extra }), { _name: name });
    /** A row that goes to the next of [values] each time it's pressed. */
    const cycle = (name, key, values, title, sub) => item(name, title, sub, () => {
      settings.set(key, values[(values.indexOf(settings.get(key)) + 1) % values.length]);
      if (key === 'uiSize') setSize(settings.get(key));
      this.draw();
    });
    const toggle = (name, title, get, set) => item(name, title, null, () => {
      set(!get());
      this.draw();
    }, { trail: h('div.switch', { class: get() ? 'on' : '' }) });

    const plex = s.is === 'ready' ? [
      item('server', `Server: ${s.server.name}`, [this.name, 'Select to switch servers'].filter(Boolean).join('  ·  '), () => session.discover()),
      this.speedRow(s.server, item),
      this.tmdbRow(),
      item('profile', 'Switch profile', this.name ? `Watching as ${this.name}` : 'Plex Home users', () => nav.push(new ProfilesPage())),
      item('signout', 'Sign out of Plex', null, () => session.signOut()),
    ] : s.is === 'signedOut' ? [item('signin', 'Sign in with Plex', 'Link this TV to your Plex account', () => nav.push(new SignInPage()))]
      : [item('reconnect', 'Reconnect to Plex', null, () => session.discover())];
    const [bufferName, , bufferText] = LIVE_BUFFERS[settings.get('liveBuffer')];

    clear(this.track, label('Plex'), plex, label('Live TV'),
      item('sources', 'Live TV sources', 'Xtream Codes accounts and M3U playlists', () => nav.push(new SourcesPage())),
      cycle('buffer', 'liveBuffer', [0, 1, 2], `Live TV buffer: ${bufferName}`, bufferText),
      toggle('up', 'Up button goes to the next channel', () => settings.get('upIsNext'), (v) => settings.set('upIsNext', v)),
      item('lock', iptv.hasPin ? 'Remove parental PIN' : 'Parental lock', iptv.hasPin ? 'Turns the lock off and unlocks every group.' : 'In the guide, open Channel groups and hold OK on a group to lock it.', () => iptv.hasPin && this.askPin()),
      label('Display'),
      cycle('size', 'uiSize', Object.keys(SIZES), `Interface size: ${settings.get('uiSize')}`, 'Makes text, posters and menus smaller or larger'),
      toggle('major', 'Home shows major titles only (big releases; Movies still lists everything)', () => settings.get('majorOnly'), (v) => settings.set('majorOnly', v)),
      label('Playback'),
      item('quality', 'Plex quality: Original', 'Plays the original file whenever this TV can. Plex converts the rest (DTS and TrueHD sound, Dolby Vision without HDR10).', () => {}),
      cycle('language', 'audioLanguage', AUDIO_LANGUAGES.map((l, i) => i), `Preferred audio language: ${AUDIO_LANGUAGES[settings.get('audioLanguage')][0]}`, 'Movies and shows start in this language when they have it'),
      toggle('stats', 'Show playback stats overlay', () => settings.get('stats'), (v) => settings.set('stats', v)),
      label('About'),
      item('about', `Plex Reforged ${APP_VERSION} for Samsung TVs`, 'Updates by itself when a new version comes out.', () => {}));
    const all = [...this.track.querySelectorAll('.f')];
    const same = all.find((e) => e._name === had) || all[0];
    if (!this.active) this.focused = same;
    else if (nav.menuOpen) nav.beforeMenu = same;
    else if (!focus.scopes.length) focus.set(same, { instant: true });
  }

  speedRow(server, item) {
    const last = session.speed.value;
    const title = this.testing ? `Testing connection to ${server.name}…` : last ? `Connection to ${server.name}: ${last.toFixed(0)} Mbps` : `Test connection speed to ${server.name}`;
    const sub = this.testing ? 'Downloading part of a movie for a few seconds' : this.problem ? `Couldn't test: ${this.problem}`
      : last ? `${verdict(last)}. Select to test again.` : 'Shows which movies will play smoothly from your server';
    return item('speed', title, sub, async () => {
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
    focus.set([...this.track.querySelectorAll('.f')].find((e) => e._name === 'lock'));
  }

  back() {
    if (!this.pinBox) return false;
    this.closePin();
    return true;
  }
}

