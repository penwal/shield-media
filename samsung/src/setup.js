import { iptv } from './iptv/repository.js';
import { IptvError, Xtream } from './iptv/sources.js';
import { Plex, checkTmdbKey } from './plex/library.js';
import { session } from './plex/session.js';
import { identity, parseSetup } from './setuptext.js';
import { signal, store } from './store.js';
import { sleep } from './ui/dom.js';

// Sets the app up from Plex: a library named "App Configurations" whose video has the live TV login
// and TMDB key in its description. The same as shared/setup/AppSetup.kt.

/** Remembers a detail without keeping a second copy of it. */
function mark(...parts) {
  let a = 0x811c9dc5;
  let b = 0x9e3779b9;
  for (const c of parts.join('\n')) {
    a = Math.imul(a ^ c.charCodeAt(0), 0x01000193);
    b = Math.imul(b ^ c.charCodeAt(0), 0x85ebca6b) ^ (b >>> 13);
  }
  return (a >>> 0).toString(16) + (b >>> 0).toString(16);
}
const isDone = (m) => store.get('setupDone', []).includes(m);
const setDone = (m) => store.set('setupDone', [...store.get('setupDone', []).filter((x) => x !== m), m]);

/**
 * What came from the setup library, for Settings: {is: 'checking' | 'none' | 'unreadable' | 'found',
 * sources: [{source, removed, problem, notUpdated}], tmdb}.
 */
export const setupStatus = signal({ is: 'checking' });

/** What Settings says about the TMDB key: [value, detail]. */
const KEY = {
  checking: ['Checking…', 'Asking TMDB about the key'],
  inUse: ['Working', 'Used for release dates and pictures'],
  ownKept: ['Not used', 'The key typed in on this device is used instead'],
  removed: ['Removed', 'Removed on this device. Check again to add it back'],
  notWorking: ['Not working', "TMDB didn't accept the key, or this internet connection is blocking it"],
};
export const keyLine = (tmdb) => KEY[tmdb];

/** How a source from Plex is doing right now, in words: {title, detail, value}. Never includes the password. */
export function sourceLine({ source, removed, problem, notUpdated }) {
  const now = iptv.sources.value.find((s) => identity(s) === identity(source));
  const sync = iptv.sync.value;
  const login = [source.url.replace(/^.*?:\/\//, '').split('/')[0].split('@').pop(), source.username].filter(Boolean).join('  ·  ');
  const [value, more] = !now ? (removed ? ['Removed', 'Removed on this device. Check again to add it back'] : ['Adding…'])
    : now.count > 0 ? (notUpdated ? ['Not updated', `The new password didn't work: ${problem}`] : ['Working', `${now.count.toLocaleString('en-US')} channels`])
      : sync.is === 'running' && sync.name === now.name ? ['Loading…'] : problem ? ['Not loading', problem] : ['Loading…'];
  return { title: source.name === 'Live TV' ? source.name : `Live TV: ${source.name}`, detail: [login, more].filter(Boolean).join('\n'), value };
}

async function applyKey(key) {
  const m = mark('tmdb', key);
  const current = session.tmdbKey;
  if (current !== key && isDone(m)) return current ? 'ownKept' : 'removed';
  const works = await checkTmdbKey(key);
  // A key typed in here stays, unless it has stopped working.
  const own = current && current !== key;
  if (own && !works) return 'notWorking';
  const keepOwn = own && await checkTmdbKey(current);
  if (!keepOwn) session.tmdbKey = key;
  setDone(m);
  return keepOwn ? 'ownKept' : works ? 'inUse' : 'notWorking';
}

async function applySource(source) {
  const m = mark(identity(source), source.password || '');
  const done = isDone(m);
  // The app may be loading its channels already.
  await iptv.sync.until((s) => s.is !== 'running');
  const same = iptv.sources.value.find((s) => identity(s) === identity(source));
  if (!same && done) return { source, removed: true };
  const changed = !!same && !done && same.password !== source.password;
  let error = null;
  if (!same) {
    const before = iptv.source;
    const id = iptv.save(source);
    setDone(m);
    error = await iptv.refresh(id);
    // The source in use stays in use, unless it has no channels and this one does.
    if (!error && before && !before.count) iptv.setActive(id);
  } else if (changed) {
    try {
      // Without channels there's nothing working to protect.
      if (same.count) await new Xtream({ ...same, password: source.password }).login();
      iptv.update({ ...same, password: source.password });
      error = await iptv.refresh(same.id); // the channels' addresses contain it
    } catch (e) {
      error = e;
    }
  } else if (!same.count) error = await iptv.refresh(same.id);
  if (!error) setDone(m);
  const problem = error && (error instanceof IptvError ? error.message : "Couldn't load its channels");
  return { source, problem, notUpdated: changed && !!problem };
}

/** False if something didn't work and is worth another try. [current]: whether this is still wanted. */
async function apply(server, current) {
  const texts = await new Plex(server).setupTexts();
  if (!current()) return true;
  if (!texts) {
    setupStatus.value = { is: 'none' };
    return true;
  }
  const found = texts.map(parseSetup);
  const key = found.map((f) => f.tmdbKey).find(Boolean);
  // Settings shows each one as it's dealt with. Anything known about a source stays up while it's retried.
  const earlier = setupStatus.value.sources || [];
  const sources = found.flatMap((f) => f.sources).filter((s, i, all) => all.findIndex((o) => identity(o) === identity(s)) === i)
    .map((source) => earlier.find((e) => JSON.stringify(e.source) === JSON.stringify(source)) || { source });
  let tmdb = key ? 'checking' : null;
  const show = () => { if (current()) setupStatus.value = { is: 'found', sources: [...sources], tmdb }; };
  show();
  if (key) {
    tmdb = await applyKey(key);
    show();
  }
  for (let i = 0; i < sources.length && current(); i += 1) {
    sources[i] = await applySource(sources[i].source);
    show();
  }
  return tmdb !== 'notWorking' && sources.every((s) => !s.problem);
}

let turn = 0;
async function run(state) {
  turn += 1;
  const mine = turn;
  const current = () => mine === turn && session.state.value === state;
  if (state.is !== 'ready') return;
  setupStatus.value = { is: 'checking' };
  for (const wait of [0, 15000, 60000]) {
    await sleep(wait);
    if (!current()) return;
    try {
      if (await apply(state.server, current)) return;
    } catch (e) {
      if (current() && setupStatus.value.is !== 'found') setupStatus.value = { is: 'unreadable' };
    }
  }
}

/** From Settings: reads the library again, and brings back anything removed on this device. */
export function checkAgain() {
  store.set('setupDone', null);
  run(session.state.value);
}

/** Checked every time the app connects to a server, so a change in Plex reaches every device. */
export function startSetup() { session.state.on(run); }
