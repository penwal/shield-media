// What the app remembers on the TV. Small things in localStorage; the channel lists, which can be
// tens of megabytes, in IndexedDB (see iptv/store.js).

export const store = {
  get(key, fallback = null) {
    try {
      const v = localStorage.getItem(`pr:${key}`);
      return v === null ? fallback : JSON.parse(v);
    } catch (e) {
      return fallback;
    }
  },
  set(key, value) {
    try {
      if (value === null || value === undefined) localStorage.removeItem(`pr:${key}`);
      else localStorage.setItem(`pr:${key}`, JSON.stringify(value));
    } catch (e) { /* full: it still works, it just isn't remembered */ }
  },
};

/** ISO 639-1 and 639-2 codes, as files and Plex tag them. None: the file's own default. */
export const AUDIO_LANGUAGES = [
  ['English', ['en', 'eng']], ["The file's default", []], ['Spanish', ['es', 'spa']], ['French', ['fr', 'fra', 'fre']],
  ['Italian', ['it', 'ita']], ['German', ['de', 'deu', 'ger']], ['Japanese', ['ja', 'jpn']], ['Portuguese', ['pt', 'por']],
];

export const LIVE_BUFFERS = [
  ['Fast', 1000, 'Quickest channel changes; may stutter on weaker streams'],
  ['Balanced', 3000, 'Good for most providers'],
  ['Stable', 6000, 'Slower channel changes; rides out unreliable streams'],
];

const DEFAULTS = { uiSize: 'Standard', audioLanguage: 0, liveBuffer: 1, livePreview: true, majorOnly: false, stats: false, upIsNext: false, subtitleSize: 'Normal' };

export const settings = {
  get: (name) => store.get(`set:${name}`, DEFAULTS[name]),
  set: (name, value) => store.set(`set:${name}`, value),
  get audioCodes() { return AUDIO_LANGUAGES[this.get('audioLanguage')][1]; },
};

/** Something screens can listen to. */
export function signal(value) {
  const subs = new Set();
  return {
    get value() { return value; },
    set value(v) {
      value = v;
      [...subs].forEach((f) => f(v));
    },
    /** Calls [f] on every change until the returned function is called. */
    on(f) {
      subs.add(f);
      return () => subs.delete(f);
    },
    /** Resolves with the first value that passes [test] (now, if it already does). */
    until(test) {
      return new Promise((resolve) => {
        if (test(value)) {
          resolve(value);
          return;
        }
        const off = this.on((v) => {
          if (!test(v)) return;
          off();
          resolve(v);
        });
      });
    },
  };
}

/** Random id in the usual 8-4-4-4-12 form. */
export function uuid() {
  const b = crypto.getRandomValues(new Uint8Array(16));
  b[6] = (b[6] & 15) | 64;
  b[8] = (b[8] & 63) | 128;
  const x = [...b].map((n) => n.toString(16).padStart(2, '0')).join('');
  return `${x.slice(0, 8)}-${x.slice(8, 12)}-${x.slice(12, 16)}-${x.slice(16, 20)}-${x.slice(20)}`;
}
