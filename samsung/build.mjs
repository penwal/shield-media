// Builds the Samsung app:
//   docs/samsung/            the app itself, which TVs download on every start (GitHub Pages)
//   samsung/dist/shell/      the part that's installed on the TV, with a copy of the app inside
//   samsung/dist/PlexReforged-Samsung.wgt   that folder zipped (unsigned; installing signs it)
// With --dev it only writes samsung/dist/dev/, readable and unminified, for the tests.
import { build } from 'esbuild';
import { createHash } from 'node:crypto';
import { cpSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { deflateRawSync, crc32 } from 'node:zlib';
import { join } from 'node:path';

const root = import.meta.dirname;
const repo = join(root, '..');
const dev = process.argv.includes('--dev');
const version = /versionName = "([^"]+)"/.exec(readFileSync(join(repo, 'app/build.gradle.kts'), 'utf8'))[1];
const sha = (s) => createHash('sha256').update(s).digest('hex');

// The TV app's own icons (Android vector drawables) as SVG, so both apps draw the same ones.
function icons() {
  const dir = join(repo, 'core/designsystem/src/main/res/drawable');
  const out = {};
  for (const f of readdirSync(dir).filter((n) => /^ic_.*\.xml$/.test(n))) {
    const paths = [...readFileSync(join(dir, f), 'utf8').matchAll(/<path\b[^>]*?android:pathData="([^"]+)"[^>]*>/gs)].map((m) => m[1]);
    out[f.slice(3, -4)] = paths.map((d) => `<path d="${d}"/>`).join('');
  }
  return `export default ${JSON.stringify(out)};`;
}

// Sizes are written in dp, as in the Kotlin app. 16dp = 1rem, and the app sets the page's font size
// (32px, 1920 wide = 960dp) times the interface size, so everything scales together.
const dp = (css) => css.replace(/(-?\d*\.?\d+)dp\b/g, (_, n) => `${+(n / 16).toFixed(5)}rem`);

const js = (await build({
  entryPoints: [join(root, 'src/main.js')],
  bundle: true, write: false, format: 'iife', target: ['chrome85'], minify: !dev, charset: 'utf8',
  define: { APP_VERSION: JSON.stringify(version) },
  plugins: [{
    name: 'icons',
    setup(b) {
      b.onResolve({ filter: /^virtual:icons$/ }, () => ({ path: 'icons', namespace: 'icons' }));
      b.onLoad({ filter: /.*/, namespace: 'icons' }, () => ({ contents: icons(), loader: 'js' }));
    },
  }],
})).outputFiles[0].text;
const css = (await build({
  stdin: { contents: dp(readFileSync(join(root, 'src/styles.css'), 'utf8')), loader: 'css' },
  write: false, minify: !dev, target: ['chrome85'],
})).outputFiles[0].text;

const buildId = sha(js + css).slice(0, 12);
const info = {
  version, build: buildId,
  shell: 1, // the oldest installed shell (boot.js) this app runs on
  js: `app-${buildId}.js`, jsSha256: sha(js), css: `app-${buildId}.css`, cssSha256: sha(css),
};

function writeApp(dir) {
  mkdirSync(dir, { recursive: true });
  for (const f of readdirSync(dir).filter((n) => /^app-.*\.(js|css)$/.test(n))) rmSync(join(dir, f));
  writeFileSync(join(dir, info.js), js);
  writeFileSync(join(dir, info.css), css);
  writeFileSync(join(dir, 'version.json'), JSON.stringify(info, null, 2) + '\n');
}

/** A plain zip file, which is all a .wgt is. */
function zip(dir) {
  const files = readdirSync(dir, { recursive: true, withFileTypes: true }).filter((e) => e.isFile())
    .map((e) => join(e.parentPath, e.name)).sort();
  const parts = [], central = [];
  let offset = 0;
  for (const f of files) {
    const name = Buffer.from(f.slice(dir.length + 1).replaceAll('\\', '/'));
    const data = readFileSync(f), packed = deflateRawSync(data), head = Buffer.alloc(30);
    head.writeUInt32LE(0x04034b50, 0); head.writeUInt16LE(20, 4); head.writeUInt16LE(8, 8); head.writeUInt16LE(0x5a21, 12);
    head.writeUInt32LE(crc32(data), 14); head.writeUInt32LE(packed.length, 18); head.writeUInt32LE(data.length, 22); head.writeUInt16LE(name.length, 26);
    const c = Buffer.alloc(46);
    c.writeUInt32LE(0x02014b50, 0); c.writeUInt16LE(20, 4); head.copy(c, 6, 4, 30); c.writeUInt32LE(offset, 42);
    parts.push(head, name, packed); central.push(c, name);
    offset += 30 + name.length + packed.length;
  }
  const cd = Buffer.concat(central), end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(files.length, 8); end.writeUInt16LE(files.length, 10);
  end.writeUInt32LE(cd.length, 12); end.writeUInt32LE(offset, 16);
  return Buffer.concat([...parts, cd, end]);
}

const shell = join(root, dev ? 'dist/dev' : 'dist/shell');
rmSync(shell, { recursive: true, force: true });
cpSync(join(root, 'shell'), shell, { recursive: true });
writeApp(join(shell, 'app'));
if (!dev) {
  writeApp(join(repo, 'docs/samsung'));
  writeFileSync(join(root, 'dist/PlexReforged-Samsung.wgt'), zip(shell));
}
console.log(`Samsung app ${version}, build ${buildId}: ${(js.length / 1024).toFixed(0)} KB js, ${(css.length / 1024).toFixed(0)} KB css${dev ? ' (dev)' : ''}`);
