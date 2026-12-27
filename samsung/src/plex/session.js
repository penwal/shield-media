import { signal, store, uuid } from '../store.js';

// Plex sign-in, profiles and which server we talk to: shared/plex/PlexHttp.kt and PlexSession.kt.

export class PlexError extends Error {
  constructor(code, message) {
    super(message);
    this.code = code;
  }
}

/** Where plex.tv's services are; the tests point these at a stand-in. */
const HOSTS = { tv: 'https://plex.tv', clients: 'https://clients.plex.tv', metadata: 'https://metadata.provider.plex.tv', discover: 'https://discover.provider.plex.tv', tmdb: 'https://api.themoviedb.org' };
export const host = (name) => (window.TEST_HOSTS && window.TEST_HOSTS[name]) || HOSTS[name];

let clientId = null;

/** Who we are, on every request: how this TV shows up under "Authorized Devices" and "Now Playing". */
export function identity() {
  if (!clientId) {
    clientId = store.get('clientId') || uuid();
    store.set('clientId', clientId);
  }
  let model = 'Samsung TV';
  let version = '';
  try {
    model = window.webapis.productinfo.getModel();
  } catch (e) { /* not on a TV */ }
  try {
    version = window.tizen.systeminfo.getCapability('http://tizen.org/feature/platform.version');
  } catch (e) { /* same */ }
  return {
    'X-Plex-Client-Identifier': clientId,
    'X-Plex-Product': 'Plex Reforged',
    'X-Plex-Version': APP_VERSION,
    'X-Plex-Platform': 'Tizen',
    'X-Plex-Platform-Version': version || '0',
    'X-Plex-Device': 'Samsung TV',
    'X-Plex-Device-Name': 'Samsung TV',
    'X-Plex-Model': model,
  };
}

/** Adds [query] to [url]; values that are null are left out. */
export function withQuery(url, query) {
  const q = Object.entries(query || {}).filter(([, v]) => v !== null && v !== undefined)
    .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(v)}`).join('&');
  return q ? url + (url.includes('?') ? '&' : '?') + q : url;
}

export async function request(url, { method = 'GET', token, timeout = 20000, plex = true, headers = {} } = {}) {
  const stop = new AbortController();
  const timer = setTimeout(() => stop.abort(), timeout);
  try {
    const r = await fetch(url, {
      method,
      signal: stop.signal,
      headers: { Accept: 'application/json', ...(plex ? identity() : {}), ...(token ? { 'X-Plex-Token': token } : {}), ...headers },
    });
    const body = await r.text();
    if (!r.ok) throw new PlexError(r.status, `HTTP ${r.status}`);
    return body;
  } finally {
    clearTimeout(timer);
  }
}

export const getJson = async (url, opts) => JSON.parse(await request(url, opts));

const ACCOUNT = ['authToken', 'accountToken', 'profileName', 'server', 'setupDone'];

/**
 * What [PlexSession.state] holds: {is: 'loading' | 'signedOut' | 'choose' | 'ready' | 'error'},
 * with `servers`, `server` or `message`.
 */
export const session = {
  state: signal({ is: 'loading' }),
  /** The last speed test to the connected server in Mbps, or null. */
  speed: signal(null),

  get accountToken() { return store.get('authToken'); },
  get profileName() { return store.get('profileName'); },
  get tmdbKey() { return store.get('tmdbKey'); },
  set tmdbKey(key) { store.set('tmdbKey', key.trim() || null); },

  rememberSpeed(server, mbps) {
    store.set(`speed:${server.id}`, mbps);
    this.speed.value = mbps;
  },

  ready(server) {
    this.speed.value = store.get(`speed:${server.id}`);
    this.state.value = { is: 'ready', server };
  },

  async start() {
    if (!store.get('authToken')) {
      this.state.value = { is: 'signedOut' };
      return;
    }
    const saved = store.get('server');
    // A saved internet address is checked against the server's list again, so a home-network
    // address takes over: big files need the full speed.
    if (saved && isLan(saved.baseUrl) && await ping(saved.baseUrl, saved.token)) {
      this.ready(saved);
      return;
    }
    await this.discover(saved && saved.id);
  },

  // ---- sign in with a plex.tv/link code ----

  createPin: () => getJson(`${host('tv')}/api/v2/pins?strong=false`, { method: 'POST' }),

  /** True once the code has been entered at plex.tv/link. */
  async checkPin(pin) {
    const { authToken } = await getJson(`${host('tv')}/api/v2/pins/${pin.id}`);
    if (!authToken) return false;
    store.set('authToken', authToken);
    store.set('accountToken', authToken);
    await this.discover();
    return true;
  },

  // ---- Plex Home profiles ----

  async homeUsers() {
    const token = store.get('accountToken') || store.get('authToken');
    if (!token) return [];
    try {
      return (await getJson(`${host('clients')}/api/v2/home/users`, { token })).users || [];
    } catch (e) {
      return [];
    }
  },

  async user() {
    const token = store.get('authToken');
    if (!token) return null;
    try {
      return await getJson(`${host('tv')}/api/v2/user`, { token });
    } catch (e) {
      return null;
    }
  },

  /** Switches profile; false for a wrong PIN. Each profile has its own server token, so servers are looked up again. */
  async switchProfile(user, pin) {
    const token = store.get('accountToken') || store.get('authToken');
    if (!token) return false;
    let result;
    try {
      result = await getJson(withQuery(`${host('clients')}/api/v2/home/users/${user.uuid}/switch`, { pin: pin || null }), { method: 'POST', token });
    } catch (e) {
      if ([400, 401, 403].includes(e.code)) return false;
      throw e;
    }
    if (!result.authToken) return false;
    store.set('accountToken', token);
    store.set('authToken', result.authToken);
    store.set('profileName', user.title);
    await this.discover(store.get('server') && store.get('server').id);
    return true;
  },

  // ---- servers ----

  /** Connecting has taken too long: say so, with a Try again button, instead of loading forever. */
  giveUpWaiting() {
    if (this.state.value.is === 'loading') {
      this.state.value = { is: 'error', message: "Couldn't connect to your Plex server. Is it running and on the same network?" };
    }
  },

  async discover(preferredId) {
    const token = store.get('authToken');
    if (!token) {
      this.state.value = { is: 'signedOut' };
      return;
    }
    this.state.value = { is: 'loading' };
    let servers;
    try {
      servers = (await getJson(`${host('clients')}/api/v2/resources?includeHttps=1&includeRelay=1`, { token }))
        .filter((r) => (r.provides || '').split(',').includes('server'));
    } catch (e) {
      if (e.code === 401) this.signOut();
      else this.state.value = { is: 'error', message: e.code ? `Couldn't reach plex.tv (${e.message})` : "Couldn't reach plex.tv. Check the TV's internet connection." };
      return;
    }
    const preferred = servers.find((s) => s.clientIdentifier === preferredId);
    if (preferred || servers.length === 1) await this.connect(preferred || servers[0]);
    else if (!servers.length) this.state.value = { is: 'error', message: 'No Plex Media Servers found on this account.' };
    else this.state.value = { is: 'choose', servers: servers.sort((a, b) => !!b.owned - !!a.owned) };
  },

  async connect(resource) {
    this.state.value = { is: 'loading' };
    const token = resource.accessToken || store.get('authToken');
    const baseUrl = await bestConnection(resource, token);
    if (!baseUrl) {
      this.state.value = { is: 'error', message: `Can't reach "${resource.name}". Is the server running and on the same network?` };
      return;
    }
    const server = { id: resource.clientIdentifier, name: resource.name, baseUrl, token, owned: !!resource.owned };
    store.set('server', server);
    this.ready(server);
  },

  signOut() {
    ACCOUNT.forEach((k) => store.set(k, null));
    this.state.value = { is: 'signedOut' };
  },

  // ---- "Not interested" movies (Plex guids), per profile ----

  notInterested() { return new Set(store.get(`hidden:${this.profileName || ''}`, [])); },
  setNotInterested(guid, hidden) {
    const now = this.notInterested();
    if (hidden) now.add(guid);
    else now.delete(guid);
    store.set(`hidden:${this.profileName || ''}`, [...now]);
  },
};

const ping = (baseUrl, token) => request(`${baseUrl}/identity`, { token, timeout: 4000 }).then(() => true, () => false);

/** A private-network address, written plainly or as a plex.direct name (192-168-1-5.<hash>.plex.direct). */
function isLan(uri) {
  let name;
  try {
    name = new URL(uri).hostname;
  } catch (e) {
    return false;
  }
  const ip = name.endsWith('.plex.direct') ? name.split('.')[0].replace(/-/g, '.') : name;
  const p = ip.split('.').map(Number);
  if (p.length !== 4 || p.some(Number.isNaN)) return false;
  return p[0] === 10 || (p[0] === 192 && p[1] === 168) || (p[0] === 172 && p[1] >= 16 && p[1] <= 31);
}

/** Tries every address at once and takes the best that answers: home network, then internet, then Plex's relay. */
async function bestConnection(resource, token) {
  const rank = (c) => (c.relay ? 2 : (c.local || isLan(c.uri) ? 0 : 1));
  const tries = [...(resource.connections || [])].sort((a, b) => rank(a) - rank(b)).map((c) => [c.uri, ping(c.uri, token)]);
  for (const [uri, ok] of tries) if (await ok) return uri;
  return null;
}
