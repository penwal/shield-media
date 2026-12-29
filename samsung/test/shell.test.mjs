// The installed part: getting the newest app, checking it, and what it does when that goes wrong.
import { createHash } from 'node:crypto';
import { cpSync, existsSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const root = join(import.meta.dirname, '..');
let pages; // this run's own folder, from run.mjs
const app = join(root, process.env.BUILD || 'dist/dev', 'app');
const sha = (s) => createHash('sha256').update(s).digest('hex');

/** Puts a new version on the pretend GitHub Pages, with its code changed by [edit]. */
function publish(build, edit, damage = '') {
  const info = JSON.parse(readFileSync(join(app, 'version.json'), 'utf8'));
  const js = edit(readFileSync(join(app, info.js), 'utf8'));
  writeFileSync(join(pages, `app-${build}.js`), js + damage);
  writeFileSync(join(pages, 'version.json'), JSON.stringify({ ...info, version: `9.${build}`, build, js: `app-${build}.js`, jsSha256: sha(js) }));
}
const reset = () => {
  rmSync(pages, { recursive: true, force: true });
  cpSync(app, pages, { recursive: true });
};

export default async ({ part, ok, signedIn, pages: folder }) => {
  pages = folder;
  const running = (t) => t.page.evaluate(() => window.SHELL && window.SHELL.build);
  const open = async (t) => {
    await t.page.reload();
    await t.home();
  };
  const first = JSON.parse(readFileSync(join(app, 'version.json'), 'utf8')).build;

  await part('shell-updates', { saved: signedIn }, async (t) => {
    await t.home();
    ok('runs the published version', await running(t) === first);
    publish('two', (js) => `window.TWO = 1;${js}`);
    await open(t);
    ok('a new version is there on the next start', await running(t) === 'two' && await t.page.evaluate(() => window.TWO === 1), await running(t));
    ok('and still signed in', (await t.text()).includes('Continue Watching'));
    const before = t.server.state.log.filter((l) => l.includes('app-two.js')).length;
    await open(t);
    ok('downloaded only once', t.server.state.log.filter((l) => l.includes('app-two.js')).length === before);

    // Damaged on the way: the last good one runs.
    publish('three', (js) => js, '//x');
    await open(t);
    ok('a damaged download is refused', await running(t) === 'two', await running(t));

    // A version that breaks at once: next start goes back to the good one by itself.
    publish('four', () => "throw new Error('broken on purpose')");
    await t.page.reload();
    await t.wait(1500);
    ok('the broken one was tried', await running(t) === 'four');
    t.errors.length = 0;
    await open(t);
    ok('back to the one that worked', await running(t) === 'two', await running(t));
    // And its fix is picked up.
    publish('five', (js) => js);
    await open(t);
    ok('the fixed version is picked up', await running(t) === 'five', await running(t));

    // GitHub is down.
    renameSync(pages, `${pages}-off`);
    await open(t);
    ok('works when GitHub is down', await running(t) === 'five', await running(t));
    if (existsSync(`${pages}-off`)) renameSync(`${pages}-off`, pages);

    // Left open for hours: starts over when someone comes back to it.
    publish('six', (js) => js);
    await t.page.evaluate(() => {
      const now = Date.now;
      Date.now = () => now() + 2 * 3600000;
      document.dispatchEvent(new Event('visibilitychange'));
    });
    await t.wait(1500);
    await t.home();
    ok('updates when you come back to it', await running(t) === 'six', await running(t));
    reset();
  });

  await part('shell-offline', { setup: (s, server) => { void server; renameSync(pages, `${pages}-off`); } }, async (t) => {
    await t.home();
    ok('the packaged copy runs on a first start offline', await running(t) === first, await running(t));
    renameSync(`${pages}-off`, pages);
  });
};
