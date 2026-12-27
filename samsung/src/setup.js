import { iptv } from './iptv/repository.js';
import { Xtream } from './iptv/sources.js';
import { Plex, checkTmdbKey } from './plex/library.js';
import { session } from './plex/session.js';
import { identity, parseSetup } from './setuptext.js';
import { store } from './store.js';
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

async function applyKey(key) {
  const m = mark('tmdb', key);
  const current = session.tmdbKey;
  if (current === key || isDone(m)) return true;
  if (!await checkTmdbKey(key)) return false;
  // A key typed in here stays, unless it has stopped working.
  if (!current || !await checkTmdbKey(current)) session.tmdbKey = key;
  setDone(m);
  return true;
}

async function applySource(source) {
  const m = mark(identity(source), source.password || '');
  if (isDone(m)) return true;
  const same = iptv.sources.value.find((s) => identity(s) === identity(source));
  try {
    if (!same) {
      const before = iptv.source;
      await iptv.add(source);
      if (before) iptv.setActive(before.id);
    } else if (same.password !== source.password) {
      await new Xtream({ ...same, password: source.password }).login();
      iptv.update({ ...same, password: source.password });
      await iptv.refresh(same.id); // the channels' addresses contain it
    }
  } catch (e) {
    return false;
  }
  setDone(m);
  return true;
}

/** False if something didn't work and is worth another try. */
async function apply(server) {
  const texts = await new Plex(server).setupTexts();
  const found = texts.map(parseSetup);
  const key = found.map((f) => f.tmdbKey).find(Boolean);
  let ok = !key || await applyKey(key);
  for (const source of found.flatMap((f) => f.sources)) ok = await applySource(source) && ok;
  return ok;
}

/** Checked every time the app connects to a server, so a change in Plex reaches every device. */
export function startSetup() {
  session.state.on(async (state) => {
    if (state.is !== 'ready') return;
    for (const wait of [0, 15000, 60000]) {
      await sleep(wait);
      if (session.state.value !== state) return;
      if (await apply(state.server).catch(() => false)) return;
    }
  });
}
