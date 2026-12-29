import { parseSetup } from '../src/setuptext.js';

const KEY = '0123456789abcdef0123456789abcdef';
/** The same made-up descriptions as SetupTextTest.kt: all of them mean the same thing. */
const LAYOUTS = [
  `Xtreme Codes\nServer: http://tv.example.com:8080\nUsername: bob1\nPassword: Pa55-w.rd\n\nTMDB API Key: ${KEY}`,
  `server url = http://tv.example.com:8080/\r\nuser = bob1\r\npass = Pa55-w.rd\r\ntmdb = ${KEY}`,
  `Xtreme codes: url: http://tv.example.com:8080 username: bob1 password: Pa55-w.rd TMDB api key: ${KEY}`,
  `Host: http://tv.example.com:8080, Username: bob1, Password: Pa55-w.rd, API Key: ${KEY}`,
  `XTREAM URL\nhttp://tv.example.com:8080\nXTREAM USERNAME\nbob1\nXTREAM PASSWORD\nPa55-w.rd\nTMDB API KEY\n${KEY}`,
  `Username bob1\nPassword Pa55-w.rd\nURL http://tv.example.com:8080\nTMDB ${KEY}`,
  `http://tv.example.com:8080\nbob1\nPa55-w.rd\n${KEY}`,
  `xtreme codes\nhttp://tv.example.com:8080\nbob1\nPa55-w.rd\n\ntmdb\n${KEY}`,
  `{"xtream_url": "http:\\/\\/tv.example.com:8080", "xtream_username": "bob1", "xtream_password": "Pa55-w.rd", "tmdb_api_key": "${KEY}"}`,
  `{"tmdb":"${KEY}","iptv":{"server":"http://tv.example.com:8080","username":"bob1","password":"Pa55-w.rd"}}`,
  `M3U: http://tv.example.com:8080/get.php?username=bob1&password=Pa55-w.rd&type=m3u_plus&output=ts\nTMDB key: ${KEY}`,
  `http://tv.example.com:8080/get.php?username=bob1&amp;password=Pa55-w.rd&amp;type=m3u_plus ${KEY}`,
  `Server: tv.example.com\nPort: 8080\nUser: bob1\nPassword: Pa55-w.rd\nTMDB API key - ${KEY}`,
  `\u2022 Portal: http://tv.example.com:8080\n\u2022 Login: \u201cbob1\u201d\n\u2022 Password: \u201cPa55-w.rd\u201d\n\u2022 The Movie DB API key: ${KEY}`,
];

export default async ({ part, ok, signedIn }) => {
  for (const text of LAYOUTS) {
    const { sources: [s = {}, ...more], tmdbKey } = parseSetup(text);
    const got = [more.length, s.type, s.url, s.username, s.password, tmdbKey].join(' ');
    ok('description read', got === `0 xtream http://tv.example.com:8080 bob1 Pa55-w.rd ${KEY}`, `— ${got}\n${text}`);
  }
  // Details kept as JSON, in sections that can be turned off.
  const body = `
  "version": 1,
  "integrations": {
    "iptv": {
      "enabled": true,
      "type": "xtream",
      "server": "http://tv.example.com",
      "username": "BOB1",
      "password": "secret"
    },
    "tmdb": {
      "enabled": true,
      "url": "https://api.themoviedb.org/3",
      "apiKey": "${KEY}"
    }
  }
}`;
  const whole = `{${body}`;
  for (const text of [whole, body, whole.replace(/\s+/g, ' '), whole.replace(/\s+/g, ''), whole.replace(/\n/g, '\r\n'), body.slice(0, -1), `{${whole}`]) {
    const { sources: [s = {}, ...more], tmdbKey } = parseSetup(text);
    const got = [more.length, s.type, s.url, s.username, s.password, tmdbKey].join(' ');
    ok('JSON read', got === `0 xtream http://tv.example.com BOB1 secret ${KEY}`, `— ${got}\n${text}`);
  }
  const off = (section) => parseSetup(whole.replace(new RegExp(`("${section}": \\{\\s+"enabled": )true`), '$1false'));
  ok('iptv turned off', !off('iptv').sources.length && off('iptv').tmdbKey === KEY);
  ok('tmdb turned off', off('tmdb').sources.length === 1 && !off('tmdb').tmdbKey);

  const several = parseSetup('Name: Main TV\nServer: http://a.example.com\nUsername: u1\nPassword: p1\n\nName: Backup\nServer: http://b.example.com\nUsername: u2\nPassword: p2\n\nPlaylist: http://c.example.com/list.m3u').sources;
  ok('several sources', several.map((s) => `${s.name} ${s.type}`).join() === 'Main TV xtream,Backup xtream,Live TV m3u', JSON.stringify(several));
  for (const text of ['', 'Just a video of my holiday', 'Get a key at https://www.themoviedb.org/settings/api']) ok('nothing found', !parseSetup(text).sources.length && !parseSetup(text).tmdbKey, text);

  const setup = (state) => { state.setup = `Server: SERVER\nUsername: a\nPassword: fake\nTMDB API key: ${'ab'.repeat(16)}`; };
  const kept = (t) => t.page.evaluate(() => ({ sources: JSON.parse(localStorage.getItem('pr:sources') || '[]').map((s) => s.count > 0), key: JSON.parse(localStorage.getItem('pr:tmdbKey')) }));
  await part('setup-from-plex', { saved: signedIn, setup }, async (t) => {
    await t.home();
    for (let i = 0; i < 80 && !(await kept(t)).sources[0]; i += 1) await t.wait(100);
    let now = await kept(t);
    ok('source and key added', now.sources.join() === 'true' && now.key === 'ab'.repeat(16), JSON.stringify(now));
    await t.menu('Live TV');
    await t.sees('Watch live');
    ok('setup library hidden', !(await t.text()).includes('App Configurations'));
    // Opening the app again doesn't add it twice, and what's removed here stays removed.
    await t.page.reload();
    await t.home();
    await t.wait(1000);
    ok('added once', (await kept(t)).sources.length === 1);
    await t.page.evaluate(() => { localStorage.setItem('pr:sources', '[]'); localStorage.removeItem('pr:tmdbKey'); });
    await t.page.reload();
    await t.home();
    await t.wait(1500);
    now = await kept(t);
    ok('removed stays removed', !now.sources.length && !now.key, JSON.stringify(now));
    // Settings says so, and brings both back.
    await t.menu('Settings');
    await t.sees('Removed on this device');
    await t.key('right');
    for (let i = 0; i < 10 && !(await t.focused()).includes('Check again'); i += 1) await t.key('down');
    await t.focusIs('Check again');
    await t.key('ok');
    for (let i = 0; i < 80 && !(await kept(t)).sources[0]; i += 1) await t.wait(100);
    now = await kept(t);
    ok('back again', now.sources.join() === 'true' && now.key === 'ab'.repeat(16), JSON.stringify(now));
    await t.shot('settings');
  });

  // Live TV blocked on this network: the login is kept, explained, and loads once it can.
  await part('setup-blocked', { saved: signedIn, setup: (state) => { setup(state); state.blocked = true; } }, async (t) => {
    await t.home();
    await t.menu('Settings');
    await t.sees('may be blocking it');
    await t.sees('Not loading');
    const text = await t.text();
    ok('no password shown', !text.includes('fake'));
    ok('source kept', (await kept(t)).sources.join() === 'false');
    await t.shot('settings');
    await t.menu('Live TV');
    await t.sees("Couldn't load your channels");
    ok('not asked to add one', !(await t.text()).includes('Add a source'));
    await t.shot('live');
    t.server.state.blocked = false;
    await t.focusIs('Try again');
    await t.key('ok');
    await t.sees('Watch live');
    ok('loaded', (await kept(t)).sources.join() === 'true');
  });
};
