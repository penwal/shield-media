// Goes through the whole app with the remote's keys in headless Chrome, against test/mock.mjs, and
// saves a picture of every screen in dist/shots. `node test/run.mjs [only]` runs matching
// parts ("tv,guide": several); runs of different parts can go at the same time.
import { execFileSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, rmSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { mock } from './mock.mjs';

const root = join(import.meta.dirname, '..');
const dev = join(root, process.env.BUILD || 'dist/dev'); // BUILD=dist/shell tests the real build
// To test an old TV's browser: CHROME=<Chromium 85's chrome.exe> PUPPETEER=<folder of puppeteer-core 5.2.1>.
// Plain Chromium builds have no H.264, so they get a WebM.
const old = process.env.PUPPETEER;
const puppeteer = (await import(old ? pathToFileURL(join(old, 'cjs-entry-core.js')) : 'puppeteer-core')).default;
const video = join(root, old ? 'dist/test.webm' : 'dist/test.mp4');
const shots = join(root, 'dist/shots');
const only = process.argv[2];
const pages = join(root, `dist/pages${only ? `-${only.replace(/\W/g, '_')}` : ''}`);
const CHROME = process.env.CHROME || 'C:/Program Files/Google/Chrome/Application/chrome.exe';

if (!existsSync(video)) {
  execFileSync('ffmpeg', ['-v', 'error', '-f', 'lavfi', '-i', 'testsrc2=size=1280x720:rate=24:duration=120', '-f', 'lavfi', '-i', 'sine=frequency=300:duration=120', ...(old ? ['-c:v', 'libvpx', '-deadline', 'realtime', '-cpu-used', '8', '-b:v', '800k', '-c:a', 'libopus'] : ['-c:v', 'libx264', '-preset', 'veryfast', '-b:v', '600k', '-pix_fmt', 'yuv420p', '-c:a', 'aac', '-movflags', '+faststart']), video]);
}
if (!only) rmSync(shots, { recursive: true, force: true });
mkdirSync(shots, { recursive: true });
rmSync(pages, { recursive: true, force: true });
cpSync(join(dev, 'app'), pages, { recursive: true });

const browser = await puppeteer.launch({ executablePath: CHROME, headless: true, args: ['--autoplay-policy=no-user-gesture-required', '--mute-audio', '--force-device-scale-factor=1'], defaultViewport: { width: 1920, height: 1080 } });
console.log(await browser.version());
let failed = 0;
let parts = 0;
const ok = (what, pass, more = '') => {
  if (pass) return;
  failed += 1;
  console.log(`  FAILED: ${what} ${more}`);
};

const KEY = { left: 37, up: 38, right: 39, down: 40, ok: 13, back: 10009, play: 10252, chup: 427, chdown: 428, info: 457, search: 10225, ...Object.fromEntries([...'0123456789'].map((d) => [d, 48 + Number(d)])) };

/** One run of the app in its own fresh profile. [saved]: what's in localStorage already. */
async function part(name, { saved = {}, setup = () => {}, inject = null } = {}, body) {
  if (only && !only.split(',').some((o) => name.startsWith(o))) return;
  parts += 1;
  console.log(name);
  const server = await mock({ app: dev, pages, video });
  setup(server.state, server);
  const context = await (old ? browser.createIncognitoBrowserContext() : browser.createBrowserContext());
  const page = await context.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.stack || e.message));
  page.on('console', (m) => m.type() === 'error' && !/Failed to load resource|ERR_|CORS/.test(m.text()) && errors.push(m.text()));
  await page.evaluateOnNewDocument((u, s) => {
    window.SHELL_HOME = `${u}/pages/`;
    window.TEST_HOSTS = { tv: u, clients: u, metadata: u, discover: u, tmdb: u };
    window.TEST_RELAY = `${u}/relay`;
    if (!localStorage.length) Object.entries(s).forEach(([k, v]) => localStorage.setItem(`pr:${k}`, JSON.stringify(v)));
  }, server.url, typeof saved === 'function' ? saved(server.url) : saved);
  if (inject) await page.evaluateOnNewDocument(inject);
  const t = {
    page, server, errors,
    wait: (ms) => new Promise((r) => { setTimeout(r, ms); }),
    async key(...names) {
      for (const n of names) {
        const [k, times = 1] = String(n).split('*');
        for (let i = 0; i < Number(times); i += 1) {
          await page.evaluate((code) => {
            const at = document.activeElement || document.body;
            for (const type of ['keydown', 'keyup']) at.dispatchEvent(new KeyboardEvent(type, { keyCode: code, bubbles: true, cancelable: true }));
          }, KEY[k]);
          await t.wait(60);
        }
      }
      await t.wait(250);
    },
    async hold() {
      await page.evaluate(() => document.body.dispatchEvent(new KeyboardEvent('keydown', { keyCode: 13, bubbles: true })));
      await t.wait(700);
      await page.evaluate(() => document.body.dispatchEvent(new KeyboardEvent('keyup', { keyCode: 13, bubbles: true })));
      await t.wait(250);
    },
    shot: async (file) => {
      await t.wait(500);
      await page.screenshot({ path: join(shots, `${name}-${file}.png`) });
    },
    /** What's on screen, as text. */
    text: () => page.evaluate(() => [...document.querySelectorAll('#app')].map((e) => e.innerText).join('\n')),
    focused: () => page.evaluate(() => [...document.querySelectorAll('.focus')].map((e) => e.innerText.replace(/\s+/g, ' ').trim()).join(' | ')),
    async sees(what, ms = 8000) {
      for (const end = Date.now() + ms; Date.now() < end; await t.wait(100)) if ((await t.text()).toLowerCase().includes(what.toLowerCase())) return true;
      ok(`"${what}" on screen`, false, `— saw: ${(await t.text()).replace(/\s+/g, ' ').slice(0, 300)}`);
      return false;
    },
    async focusIs(what) {
      const f = await t.focused();
      ok(`focus on "${what}"`, f.toLowerCase().includes(what.toLowerCase()), `— it's on "${f}"`);
    },
    /** Waits for the welcome screen to go. */
    async home() {
      for (let i = 0; i < 150 && (await page.evaluate(() => !document.querySelector('.frame') || !!document.querySelector('#app > .layer .steps'))); i += 1) await t.wait(100);
      await t.wait(500);
    },
    /** Opens the menu from wherever we are and picks [label]. */
    async menu(label) {
      for (let i = 0; i < 12 && !(await page.evaluate(() => document.querySelector('.frame').classList.contains('menu-open'))); i += 1) await t.key('left');
      const go = await page.evaluate((l) => {
        const rows = [...document.querySelectorAll('.m-item')];
        return rows.findIndex((r) => r.innerText.trim().endsWith(l)) - rows.findIndex((r) => r.classList.contains('focus'));
      }, label);
      await t.key(`${go < 0 ? 'up' : 'down'}*${Math.abs(go)}`);
      await t.focusIs(label);
      await t.key('ok');
    },
    video: () => page.evaluate(() => {
      const v = document.querySelector('#video video');
      if (window.AV) return { src: AV.url, state: AV.state, time: AV.now / 1000, paused: AV.state !== 'PLAYING', rect: { x: AV.rect[0], y: AV.rect[1], width: AV.rect[2], height: AV.rect[3] }, wrong: AV.wrong };
      return v && { src: v.getAttribute('src'), time: v.currentTime, paused: v.paused, rect: v.getBoundingClientRect().toJSON() };
    }),
  };
  try {
    await page.goto(`${server.url}/tv/index.html`);
    await body(t);
  } catch (e) {
    ok(`no crash in the test itself`, false, e.stack);
    await page.screenshot({ path: join(shots, `${name}-crash.png`) }).catch(() => {});
  }
  ok('no errors in the app', !errors.length, `\n    ${errors.join('\n    ')}`);
  await context.close();
  server.close();
}

const signedIn = { authToken: 'fake-token', accountToken: 'fake-token' };
const withTv = (u) => ({ ...signedIn, sources: [{ id: 1, name: 'Test panel', type: 'xtream', url: u, username: 'a', password: 'fake', count: 0, lastSync: 0, formats: ['m3u8', 'ts'], timezone: 'America/Los_Angeles' }], source: 1 });
const api = { part, ok, signedIn, withTv, pages };

for (const f of ['setup', 'plex', 'live', 'shell', 'avplay']) {
  if (existsSync(join(import.meta.dirname, `${f}.test.mjs`))) await (await import(`./${f}.test.mjs`)).default(api);
}
await browser.close();
console.log(failed ? `${failed} failed` : `All ${parts} parts passed`);
process.exit(failed ? 1 : 0);
