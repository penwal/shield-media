import { signal, store } from '../store.js';
import { IptvError, Xtream, fetchFrom, parseM3u } from './sources.js';
import { xmltvWorker } from './xmltv.js';

// Live TV sources, channels and the guide: shared/iptv/IptvRepository.kt. One source is in use at a
// time; its channels are kept in memory. A source: {id, name, type: 'xtream' | 'm3u', url, username,
// password, epgUrl, count, lastSync}.

const REFRESH_MS = 12 * 3600000;
const GUIDE_KEEP_MS = 3600000;
const DAY = 86400000;
const USER_AGENT = 'ShieldMedia/0.1 (Android TV)';

export const ALL = { key: 'all', label: 'All channels' };
export const FAVORITES = { key: 'fav', label: 'Favorites' };
export const groupFilter = (name) => ({ key: `g:${name}`, label: name, group: name });

// ---- channel lists, saved in IndexedDB (they can be far bigger than localStorage holds) ----

function db() {
  return new Promise((resolve, reject) => {
    const r = indexedDB.open('iptv', 1);
    r.onupgradeneeded = () => r.result.createObjectStore('channels');
    r.onsuccess = () => resolve(r.result);
    r.onerror = () => reject(r.error);
  });
}
export async function saved(mode, f) {
  const d = await db();
  return new Promise((resolve, reject) => {
    const t = d.transaction('channels', mode);
    const q = f(t.objectStore('channels'));
    t.oncomplete = () => resolve(q.result);
    t.onerror = () => reject(t.error);
  });
}

export const iptv = {
  sources: signal(store.get('sources', [])),
  /** {is: 'idle' | 'running' | 'failed', name, step}. */
  sync: signal({ is: 'idle' }),
  /** Changes whenever the channels, favorites or locks do. */
  changed: signal(0),
  all: null,

  get activeId() { return store.get('source', 0); },
  get source() { return this.sources.value.find((s) => s.id === this.activeId) || null; },
  userAgent: USER_AGENT,

  bump() { this.changed.value += 1; },
  update(source) {
    this.sources.value = this.sources.value.map((s) => (s.id === source.id ? source : s));
    store.set('sources', this.sources.value);
  },

  /** Loads the active source's channels from the TV, then refreshes them if they're old. */
  async load() {
    if (!this.source && this.sources.value.length) store.set('source', this.sources.value[0].id);
    const { source } = this;
    if (!source) {
      this.all = [];
      this.bump();
      return;
    }
    const list = await saved('readonly', (s) => s.get(source.id)).catch(() => null);
    if (this.source !== source) return;
    this.all = list || null;
    guide.reset(source);
    if (list) this.bump();
    if (!list || Date.now() - source.lastSync > REFRESH_MS) await this.refresh(source.id);
  },

  setActive(id) {
    if (id === this.activeId) return;
    store.set('source', id);
    this.all = null;
    this.load();
  },

  /** Checks it and loads its channels; throws, keeping nothing, if that doesn't work. */
  async add(source) {
    const id = Date.now();
    const full = { id, lastSync: 0, count: 0, ...source };
    const channels = await this.fetch(full);
    this.sources.value = [...this.sources.value, full];
    store.set('sources', this.sources.value);
    store.set('source', id);
    await this.keep(full, channels);
  },

  /** Saves a source without checking it first, for one that may be blocked on this network. */
  save(source) {
    const full = { id: Date.now(), lastSync: 0, count: 0, ...source };
    this.sources.value = [...this.sources.value, full];
    store.set('sources', this.sources.value);
    if (!this.source) {
      store.set('source', full.id);
      this.all = null;
      this.bump();
    }
    return full.id;
  },

  async fetch(source) {
    this.sync.value = { is: 'running', name: source.name, step: 'Loading channels' };
    try {
      let channels;
      if (source.type === 'xtream') {
        const client = new Xtream(source);
        Object.assign(source, await client.login());
        channels = await client.channels();
      } else {
        const m3u = parseM3u(await (await fetchFrom(source.url)).text());
        channels = m3u.channels;
        source.ownGuide = m3u.guideUrl;
      }
      if (!channels.length) throw new IptvError('The playlist has no channels.');
      channels.forEach((c, i) => { c.number = c.number || i + 1; });
      this.sync.value = { is: 'idle' };
      return channels;
    } catch (e) {
      this.sync.value = { is: 'failed', name: source.name, step: e instanceof IptvError ? e.message : "Couldn't load this source." };
      throw e;
    }
  },

  async keep(source, channels) {
    this.update({ ...source, count: channels.length, lastSync: Date.now() });
    await saved('readwrite', (s) => s.put(channels, source.id)).catch(() => {});
    if (this.activeId !== source.id) return;
    this.all = channels;
    guide.reset(this.source);
    this.bump();
  },

  /** Resolves with what went wrong, or null. */
  async refresh(id) {
    const source = this.sources.value.find((s) => s.id === id);
    if (!source) return null;
    try {
      const fresh = { ...source };
      const channels = await this.fetch(fresh); // also notes the source's timezone, formats and guide
      await this.keep(fresh, channels);
      return null;
    } catch (e) {
      if (id === this.activeId && !this.all) {
        this.all = [];
        this.bump();
      }
      return e;
    }
  },

  async remove(id) {
    this.sources.value = this.sources.value.filter((s) => s.id !== id);
    store.set('sources', this.sources.value);
    store.set(`fav:${id}`, null);
    store.set(`locked:${id}`, null);
    store.set(`hidden:${id}`, null);
    store.set(`recent:${id}`, null);
    await saved('readwrite', (s) => s.delete(id)).catch(() => {});
    if (id === this.activeId) {
      store.set('source', 0);
      await this.load();
    }
  },

  // ---- what screens show ----

  /**
   * Null while loading. Groups turned off in Settings never show; locked groups stay hidden
   * until the parental PIN has been entered.
   */
  channels(filter = ALL) {
    if (!this.all) return null;
    const locked = this.hasPin && !this.unlocked ? this.locked : null;
    const favorites = filter === FAVORITES || filter.key === 'fav' ? this.favorites : null;
    const shown = this.shownTest();
    return this.all.filter((c) => shown(c.group) && (!locked || !locked.has(c.group)) && (!favorites || favorites.has(c.key)) && (!filter.group || c.group === filter.group));
  },

  /** Every group, for Settings: A to Z, with the 24/7 loop channels after the rest. */
  allGroups() {
    const loops = (g) => (this.is247(g) ? 1 : 0);
    return [...new Set((this.all || []).map((c) => c.group))].sort((a, b) => loops(a) - loops(b) || a.trim().localeCompare(b.trim(), 'en', { sensitivity: 'base' }));
  },
  /** The groups the guide offers: every group but the ones turned off in Settings. */
  groups() { return this.allGroups().filter(this.shownTest()); },

  // ---- groups turned off in Settings ----

  /** A "24/7 ..." group: channels that loop one show or movie series nonstop. */
  is247: (group) => /\b24\s*[/x-]\s*7\b/i.test(group || ''),
  /** Off: every 24/7 group stays out of the guide, search and channel flipping. */
  get show247() { return store.get('show247', true) !== false; },
  setShow247(on) {
    store.set('show247', on);
    this.bump();
  },
  /** Groups turned off one by one. */
  get hidden() { return new Set(store.get(`hidden:${this.activeId}`, [])); },
  setHidden(group, off) {
    const now = this.hidden;
    if (off) now.add(group);
    else now.delete(group);
    store.set(`hidden:${this.activeId}`, [...now]);
    this.bump();
  },
  shownTest() {
    const hidden = this.hidden;
    const no247 = !this.show247;
    return (g) => !hidden.has(g) && !(no247 && this.is247(g));
  },

  get favorites() { return new Set(store.get(`fav:${this.activeId}`, [])); },
  toggleFavorite(channel) {
    const now = this.favorites;
    if (!now.delete(channel.key)) now.add(channel.key);
    store.set(`fav:${this.activeId}`, [...now]);
    this.bump();
  },

  /** Keys of the channels watched full screen, the latest first. */
  get recent() { return store.get(`recent:${this.activeId}`, []); },
  watched(channel) { store.set(`recent:${this.activeId}`, [channel.key, ...this.recent.filter((k) => k !== channel.key)].slice(0, 20)); },

  /** Addresses to try for a channel, the one that worked last first. */
  streams(channel) {
    const { source } = this;
    if (channel.url) return [{ url: channel.url }];
    const x = new Xtream(source);
    // HLS first: it's what Samsung documents for live streams. Plain .ts if that doesn't play.
    const formats = ['m3u8', 'ts'].filter((f) => !(source.formats || []).length || source.formats.includes(f));
    const liked = store.get(`format:${source.id}`);
    return (formats.length ? formats : ['ts']).sort((a, b) => (b === liked) - (a === liked)).map((format) => ({ url: x.streamUrl(channel.key, format), format }));
  },
  worked(stream) { if (stream.format) store.set(`format:${this.activeId}`, stream.format); },

  /** Where to watch a past programme from its start, or null. */
  catchupUrl(channel, program, now = Date.now()) {
    if (!this.hasCatchup(channel, program, now) || this.source.type !== 'xtream') return null;
    return new Xtream(this.source).archiveUrl(channel.key, program, this.source.timezone);
  },
  hasCatchup: (channel, program, now = Date.now()) => channel.catchupDays > 0 && !!program.title && program.stop <= now && program.start >= now - channel.catchupDays * DAY,

  /** {channels, programs: [[channel, program]]} matching [query]. */
  async search(query) {
    const q = query.trim().toLowerCase();
    const list = this.channels() || [];
    const channels = list.filter((c) => c.name.toLowerCase().includes(q) || String(c.number) === q)
      .sort((a, b) => (String(b.number) === q) - (String(a.number) === q) || b.name.toLowerCase().startsWith(q) - a.name.toLowerCase().startsWith(q)).slice(0, 40);
    const now = Date.now();
    const programs = (await guide.find(q, list)).filter(([c, p]) => p.stop > now || this.catchupUrl(c, p, now)).sort((a, b) => a[1].start - b[1].start).slice(0, 80);
    return { channels, programs };
  },

  // ---- parental lock ----

  /** True once the PIN has been entered, until the app is closed. */
  unlocked: false,
  get hasPin() { return store.get('pin') !== null; },
  setPin(pin) {
    store.set('pin', pin);
    if (pin === null) this.sources.value.forEach((s) => store.set(`locked:${s.id}`, null));
    this.unlocked = false;
    this.bump();
  },
  unlock(pin) {
    if (pin !== store.get('pin')) return false;
    this.unlocked = true;
    this.bump();
    return true;
  },
  get locked() { return new Set(store.get(`locked:${this.activeId}`, [])); },
  setLocked(group, on) {
    const now = this.locked;
    if (on) now.add(group);
    else now.delete(group);
    store.set(`locked:${this.activeId}`, [...now]);
    this.bump();
  },

  // ---- reminders: {source, key, channel, title, start} ----

  reminders: signal(store.get('reminders', [])),
  saveReminders(list) {
    store.set('reminders', list);
    this.reminders.value = list;
  },
  reminder(channel, program) { return this.reminders.value.find((r) => r.key === channel.key && r.start === program.start); },
  toggleReminder(channel, program) {
    const set = this.reminder(channel, program);
    this.saveReminders(set ? this.reminders.value.filter((r) => r !== set)
      : [...this.reminders.value, { source: this.activeId, key: channel.key, channel: channel.name, title: program.title, start: program.start }]);
  },
  dropReminder(r) { this.saveReminders(this.reminders.value.filter((x) => x !== r)); },
};

/**
 * What's on. An Xtream source is asked about each channel as it comes into view, which is quick and
 * light on the TV. An M3U source (or a panel that doesn't answer that) has its whole XMLTV file read
 * once, in a worker.
 */
export const guide = {
  /** Changes when more has been loaded. */
  changed: signal(0),
  programs: new Map(),
  waiting: [],
  running: 0,

  reset(source) {
    this.run = (this.run || 0) + 1;
    this.programs = new Map();
    this.waiting = [];
    this.running = 0;
    this.empty = 0;
    this.answers = 0;
    this.source = source;
    if (this.worker) this.worker.terminate();
    this.worker = null;
    this.ready = false;
    this.client = source && source.type === 'xtream' && !source.epgUrl ? new Xtream(source) : null;
    if (source && !this.client && iptv.all) this.readFile(source.epgUrl || source.ownGuide);
  },

  /** A channel's programmes, or undefined if they aren't loaded (see [want]). */
  of(channel) {
    const e = this.programs.get(channel.key);
    return e && e.list;
  },
  at(channel, time = Date.now()) { return (this.of(channel) || []).find((p) => time >= p.start && time < p.stop) || null; },

  /** Loads [channels]' programmes, most wanted first; cheap to call on every move. */
  want(channels) {
    const now = Date.now();
    const missing = channels.filter((c) => {
      const e = this.programs.get(c.key);
      return !e || (e.at && now - e.at > GUIDE_KEEP_MS);
    });
    if (this.client) {
      this.waiting = missing; // only what's in view now: rows scrolled past aren't worth asking for
      this.pump();
    } else if (this.ready) this.askWorker(missing);
  },

  pump() {
    while (this.client && this.running < 4 && this.waiting.length) {
      const channel = this.waiting.shift();
      const { run } = this;
      this.running += 1;
      this.programs.set(channel.key, { list: this.of(channel), at: Date.now() });
      this.client.programs(channel.key).catch(() => null).then((list) => {
        if (run !== this.run) return;
        this.running -= 1;
        // A failed request is asked again a few minutes later.
        this.put(channel, list || [], list ? Date.now() : Date.now() - GUIDE_KEEP_MS + 180000);
        if (channel.epgId) {
          this.answers += 1;
          if (!list || !list.length) this.empty += 1;
        }
        // This panel doesn't do it channel by channel: read its whole file instead.
        if (this.answers === 12 && this.empty === 12) {
          const url = this.client.guideUrl();
          this.client = null;
          this.programs = new Map();
          this.readFile(url);
        } else this.pump();
      });
    }
  },

  put(channel, list, at) {
    if (this.programs.size > 800) this.programs.delete(this.programs.keys().next().value);
    this.programs.set(channel.key, { list, at });
    clearTimeout(this.tell);
    this.tell = setTimeout(() => { this.changed.value += 1; }, 60);
  },

  async readFile(url) {
    if (!url) return;
    const { run } = this;
    const channels = iptv.all || [];
    const worker = new Worker(URL.createObjectURL(new Blob([`(${xmltvWorker.toString()})(self)`], { type: 'text/javascript' })));
    this.worker = worker;
    this.epgIds = new Map(channels.filter((c) => c.epgId).map((c) => [c.key, c.epgId]));
    this.asks = new Map();
    worker.onmessage = ({ data }) => {
      if (run !== this.run) return;
      if (data.ready) {
        data.matched.forEach(([key, id]) => this.epgIds.set(key, id));
        this.ready = true;
        this.changed.value += 1;
      } else if (data.answer || data.found) {
        this.asks.get(data.answer || data.found)(data.programs);
        this.asks.delete(data.answer || data.found);
      }
    };
    worker.postMessage({ start: { ids: [...this.epgIds.values()], names: channels.filter((c) => !c.epgId).map((c) => [c.key, c.name]), from: Date.now() - DAY, to: Date.now() + 3 * DAY } });
    try {
      const reader = (await fetchFrom(url)).body.getReader();
      for (let n = 1; ; n += 1) {
        const { done, value } = await reader.read();
        if (done || run !== this.run) break;
        // Lets the worker catch up, so a big file doesn't pile up in memory.
        if (n % 32 === 0) await this.ask((ask) => ({ ask, ids: [] }));
        const copy = value.slice().buffer;
        worker.postMessage({ chunk: copy }, [copy]);
      }
    } catch (e) { /* whatever arrived is still used */ }
    if (run === this.run) worker.postMessage({ end: true });
  },

  ask(message) {
    return new Promise((resolve) => {
      const id = (this.asked = (this.asked || 0) + 1);
      this.asks.set(id, resolve);
      this.worker.postMessage(message(id));
    });
  },

  async askWorker(channels) {
    if (!channels.length) return;
    const { run } = this;
    channels.forEach((c) => this.programs.set(c.key, { list: undefined }));
    const found = new Map(await this.ask((ask) => ({ ask, ids: channels.map((c) => this.epgIds.get(c.key)).filter(Boolean) })));
    if (run === this.run) channels.forEach((c) => this.put(c, found.get(this.epgIds.get(c.key)) || [], 0));
  },

  /** [[channel, program]] with [q] in the title: the whole file's, or what's been loaded so far. */
  async find(q, channels) {
    if (this.ready) {
      const byId = new Map();
      channels.forEach((c) => {
        const id = this.epgIds.get(c.key);
        if (id && !byId.has(id)) byId.set(id, c);
      });
      return (await this.ask((find) => ({ find, query: q }))).filter(([id]) => byId.has(id)).map(([id, p]) => [byId.get(id), p]);
    }
    return channels.flatMap((c) => (this.of(c) || []).filter((p) => p.title.toLowerCase().includes(q)).map((p) => [c, p]));
  },
};
