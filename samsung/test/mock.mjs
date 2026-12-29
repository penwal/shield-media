// A pretend plex.tv, Plex server, Xtream panel, M3U host and GitHub Pages, all on one port, so the
// app can be tried on a PC without anybody's accounts. Titles are made up and art is drawn here.
import { createReadStream, readFileSync, statSync } from 'node:fs';
import { createServer } from 'node:http';
import { extname, join } from 'node:path';
import { crc32, deflateSync, gzipSync } from 'node:zlib';

const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json', '.woff2': 'font/woff2', '.png': 'image/png', '.mp4': 'video/mp4', '.webm': 'video/webm' };
const day = (n) => new Date(Date.now() + n * 86400000).toISOString().slice(0, 10);
const hue = (s) => [...s].reduce((h, c) => (h * 31 + c.charCodeAt(0)) % 360, 7);

const MOVIES = ['The Long Meridian', 'Paper Lanterns', 'Night Ferry', 'Saltwater Kings', 'Glass Harbor', 'The Ninth Signal', 'Copper Sky', 'Marrow & Pine', 'Low Orbit', 'A Quiet Engine',
  'The Cartographer', 'Red Mesa', 'Winterline', 'Half Past Forever', 'The Understudy', 'Small Hours', 'Iron Orchard', 'Vesper', 'Last Train to Odessa', 'The Beekeeper’s Son', 'Tidewater', 'Echo Park West', 'Monument', 'Sable'];
const SHOWS = ['Harbor Street', 'The Archivists', 'Northbound', 'Cold Frame', 'Dead Reckoning', 'The Good Neighbors', 'Signal Hill', 'Overcast'];
const stream = (id, streamType, codec, more = {}) => ({ id, streamType, codec, index: id, ...more });

/** A logo the way many come: black letters (an "H" and an orange bar) on a solid white box, as a PNG. */
function boxedLogo() {
  const [w, ht] = [200, 120];
  const rows = Buffer.alloc((w * 3 + 1) * ht, 255);
  for (let y = 0; y < ht; y += 1) {
    rows[y * (w * 3 + 1)] = 0;
    for (let x = 0; x < w; x += 1) {
      const at = y * (w * 3 + 1) + 1 + x * 3;
      const tall = y > 30 && y < 90;
      if (tall && ((x > 50 && x < 64) || (x > 86 && x < 100) || (x > 50 && x < 100 && y > 54 && y < 66))) rows.fill(0, at, at + 3);
      if (tall && x > 120 && x < 150) rows.set([240, 120, 20], at);
    }
  }
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type), data]);
    const out = Buffer.alloc(body.length + 8);
    out.writeUInt32BE(data.length, 0);
    body.copy(out, 4);
    out.writeUInt32BE(crc32(body), body.length + 4);
    return out;
  };
  const head = Buffer.alloc(13);
  head.writeUInt32BE(w, 0);
  head.writeUInt32BE(ht, 4);
  head.set([8, 2, 0, 0, 0], 8);
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', head), chunk('IDAT', deflateSync(rows)), chunk('IEND', Buffer.alloc(0))]);
}

function movie(i, lib = 1) {
  const title = MOVIES[i % MOVIES.length];
  const id = String(lib * 1000 + i);
  const uhd = lib === 2 || i % 4 === 0;
  return {
    ratingKey: id, key: `/library/metadata/${id}`, guid: `plex://movie/m${id}`, type: 'movie', title, titleSort: title.replace(/^The /, ''), year: 2026 - (i % 9),
    librarySectionID: lib, librarySectionTitle: lib === 2 ? 'Blu-Ray Remux' : 'Movies', studio: 'Meridian Pictures', tagline: 'Every map ends somewhere.',
    summary: 'A retired harbour pilot is pulled back for one last crossing when a ship nobody has registered answers on a frequency that was switched off thirty years ago.',
    contentRating: 'PG-13', duration: 120000, originallyAvailableAt: day(-20 * (i + 1)), addedAt: Math.floor(Date.now() / 1000) - i * 90000,
    rating: 9.1 - (i % 5), ratingImage: 'rottentomatoes://image.rating.ripe', audienceRating: 8.4, audienceRatingImage: 'rottentomatoes://image.rating.upright',
    viewOffset: i === 2 ? 42000 : undefined, viewCount: i % 5 === 1 ? 2 : undefined, lastViewedAt: i % 5 === 1 ? Math.floor(Date.now() / 1000) - i * 5000 : undefined,
    thumb: `/art/poster/${encodeURIComponent(title)}`, art: `/art/wide/${encodeURIComponent(title)}`,
    Genre: [{ tag: 'Drama' }, { tag: 'Mystery' }], Director: [{ tag: 'Ines Varga' }], Writer: [{ tag: 'Tom Ashdown' }],
    Role: ['Mara Quill', 'Dev Anand Rao', 'Jonas Pike', 'Lena Osei', 'Ruth Calloway', 'Omar Salt'].map((tag, n) => ({ id: n + 1, tag, role: ['The Pilot', 'Radio Operator', 'Harbourmaster', 'Dr. Osei', 'The Widow', 'Stowaway'][n], thumb: n % 2 ? `/art/poster/${encodeURIComponent(tag)}` : undefined })),
    Marker: [{ type: 'intro', startTimeOffset: 4000, endTimeOffset: 20000 }, { type: 'credits', startTimeOffset: 100000, endTimeOffset: 119000, final: true }],
    Media: [{ id: 1, videoResolution: uhd ? '4k' : '1080', videoCodec: 'hevc', audioCodec: i === 3 ? 'dca' : 'eac3', audioChannels: 6, container: 'mkv', bitrate: lib === 2 ? 68000 : 12000,
      Part: [{ id: Number(id), key: `/library/parts/${id}/file.mkv`, container: 'mkv', duration: 120000, size: 8e8, file: '/x.mkv', Stream: [
        stream(1, 1, 'hevc', { width: 3840, height: 2160, bitDepth: 10, colorTrc: uhd ? 'smpte2084' : 'bt709', DOVIPresent: lib === 2, DOVIProfile: lib === 2 ? 7 : undefined, DOVIBLCompatID: 1 }),
        stream(2, 2, i === 3 ? 'dca' : 'eac3', { selected: true, default: true, languageCode: 'eng', language: 'English', channels: 6, displayTitle: 'English (EAC3 5.1)', extendedDisplayTitle: 'English (EAC3 5.1)' }),
        stream(3, 2, 'ac3', { languageCode: 'spa', language: 'Spanish', channels: 6, displayTitle: 'Español (AC3 5.1)' }),
        stream(4, 3, 'srt', { key: '/library/streams/4', languageCode: 'eng', language: 'English', displayTitle: 'English (SRT External)' }),
        stream(5, 3, 'pgs', { languageCode: 'spa', language: 'Spanish', displayTitle: 'Spanish (PGS)' }),
      ] }] }],
  };
}

function show(i) {
  const title = SHOWS[i % SHOWS.length];
  const id = String(5000 + i * 100);
  return { ratingKey: id, guid: `plex://show/s${id}`, type: 'show', title, titleSort: title, year: 2020 + (i % 6), librarySectionID: 3, librarySectionTitle: 'TV Shows', contentRating: 'TV-MA',
    summary: 'Three generations run the last hardware store on a street the sea is slowly taking back.', leafCount: 12, viewedLeafCount: i % 3 ? 5 : 12, childCount: 2, originallyAvailableAt: day(-900 + i), duration: 2700000,
    thumb: `/art/poster/${encodeURIComponent(title)}`, art: `/art/wide/${encodeURIComponent(title)}`, Genre: [{ tag: 'Drama' }], Role: movie(0).Role };
}
function season(sh, n) {
  return { ratingKey: String(Number(sh.ratingKey) + n), guid: `plex://season/${sh.ratingKey}-${n}`, type: 'season', title: `Season ${n}`, index: n, parentRatingKey: sh.ratingKey, parentTitle: sh.title, parentGuid: sh.guid,
    thumb: sh.thumb, art: sh.art, leafCount: 6, viewedLeafCount: n === 1 ? 5 : 0 };
}
function episode(sh, s, n) {
  return { ...movie(n), ratingKey: String(Number(sh.ratingKey) + s * 10 + n), guid: `plex://episode/${sh.ratingKey}-${s}-${n}`, type: 'episode', title: ['Pilot', 'High Water', 'Inventory', 'The Auction', 'Second Coat', 'Closing Time'][n - 1], index: n, parentIndex: s,
    parentRatingKey: String(Number(sh.ratingKey) + s), grandparentRatingKey: sh.ratingKey, grandparentTitle: sh.title, parentTitle: `Season ${s}`, grandparentThumb: sh.thumb, grandparentArt: sh.art, grandparentGuid: sh.guid,
    librarySectionID: 3, librarySectionTitle: 'TV Shows', thumb: `/art/wide/${encodeURIComponent(sh.title + n)}`, viewCount: s === 1 && n < 3 ? 1 : undefined, viewOffset: s === 1 && n === 3 ? 30000 : undefined, year: undefined, tagline: undefined };
}

const library = { 1: MOVIES.map((_, i) => movie(i, 1)), 2: MOVIES.slice(0, 9).map((_, i) => movie(i, 2)), 3: SHOWS.map((_, i) => show(i)) };
const everything = new Map();
for (const list of Object.values(library)) for (const m of list) everything.set(m.ratingKey, m);
const kids = new Map();
for (const sh of library[3]) {
  kids.set(sh.ratingKey, [1, 2].map((n) => season(sh, n)));
  for (const s of kids.get(sh.ratingKey)) {
    everything.set(s.ratingKey, s);
    kids.set(s.ratingKey, [1, 2, 3, 4, 5, 6].map((n) => episode(sh, s.index, n)));
    kids.get(s.ratingKey).forEach((e) => everything.set(e.ratingKey, e));
  }
}

const GROUPS = ['Sports', 'News', 'Movies', 'Kids', '24/7 Shows'];
const CHANNELS = Array.from({ length: 300 }, (_, i) => ({ num: i + 1, stream_id: 100 + i, name: `${['Atlas Sports', 'Beacon News', 'Cinema Nine', 'Pocket Kids', 'Harbor Street 24/7'][i % 5]} ${Math.floor(i / 5) + 1} HD`, category_id: String((i % 5) + 1),
  stream_icon: i % 7 === 6 ? '' : `LOGO/art/${i % 7 === 3 ? 'box' : 'logo'}/${i}`, epg_channel_id: `ch${i}`, tv_archive: i % 2 ? 0 : 1, tv_archive_duration: i % 2 ? 0 : 3 }));
const PROGRAMS = ['Morning Desk', 'The Late Crossing', 'Championship Replay', 'Weather Watch', 'Sketch Hour', 'Field Notes', 'Grand Prix Qualifying', 'Kitchen Table'];
function listings(i) {
  const out = [];
  // Cinema Nine 1 shows one long film after another.
  if (i === 2) {
    for (let t = Math.floor((Date.now() - 5 * 3600000) / 7200000) * 7200000; t < Date.now() + 12 * 3600000; t += 7200000) out.push({ start: t, stop: t + 7200000, title: 'Quiet Water' });
    return out;
  }
  const step = [30, 60, 90, 45][i % 4] * 60000;
  for (let t = Math.floor((Date.now() - 5 * 3600000) / 1800000) * 1800000; t < Date.now() + 12 * 3600000; t += step) out.push({ start: t, stop: t + step, title: PROGRAMS[Math.floor(t / step + i) % PROGRAMS.length] });
  return out;
}

/** [files]: {app (built --dev folder), pages (what GitHub Pages serves), video}. */
export function mock({ app, pages, video }) {
  const state = { log: [], pinReady: false, profiles: 1, badHls: false, timeline: [], requests: 0, scans: [] };
  const server = createServer((req, res) => {
    const url = new URL(req.url, `http://${req.headers.host}`);
    const path = decodeURIComponent(url.pathname);
    const q = url.searchParams;
    const self = `http://${req.headers.host}`;
    state.log.push(`${req.method} ${path}`);
    const head = { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Headers': '*', 'Access-Control-Allow-Methods': '*' };
    const send = (body, type = 'application/json', code = 200) => {
      res.writeHead(code, { ...head, 'Content-Type': type });
      res.end(typeof body === 'string' || Buffer.isBuffer(body) ? body : JSON.stringify(body));
    };
    const box = (o) => send({ MediaContainer: { size: (o.Metadata || []).length, ...o } });
    const file = (f) => {
      let size;
      try {
        size = statSync(f).size;
      } catch (e) {
        send('not found', 'text/plain', 404);
        return;
      }
      const type = TYPES[extname(f)] || 'application/octet-stream';
      const range = /bytes=(\d+)-(\d*)/.exec(req.headers.range || '');
      const from = range ? Number(range[1]) : 0;
      const to = range && range[2] ? Number(range[2]) : size - 1;
      res.writeHead(range ? 206 : 200, { ...head, 'Content-Type': type, 'Accept-Ranges': 'bytes', 'Content-Length': to - from + 1, ...(range ? { 'Content-Range': `bytes ${from}-${to}/${size}` } : {}) });
      createReadStream(f, { start: from, end: to }).on('error', () => res.end()).pipe(res);
    };
    if (req.method === 'OPTIONS') return send('');

    // The installed app, and GitHub Pages.
    if (path.startsWith('/tv/')) return file(join(app, path.slice(4) || 'index.html'));
    if (path.startsWith('/pages/')) return file(join(pages, path.slice(7)));

    // Pictures.
    if (path.startsWith('/art/box/')) return send(boxedLogo(), 'image/png');
    if (path === '/photo/:/transcode' || path.startsWith('/art/')) {
      const [, , kind, name = ''] = (path.startsWith('/art/') ? path : decodeURIComponent(q.get('url'))).split('/');
      const label = decodeURIComponent(name);
      const a = hue(label);
      const [w, ht] = kind === 'poster' ? [300, 450] : kind === 'logo' ? [200, 120] : [1280, 720];
      return send(`<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${w} ${ht}" preserveAspectRatio="xMidYMid slice"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop stop-color="hsl(${a},45%,38%)"/><stop offset="1" stop-color="hsl(${(a + 60) % 360},50%,12%)"/></linearGradient></defs>
        ${kind === 'logo' ? `<text x="100" y="78" text-anchor="middle" font-family="Arial" font-weight="900" font-size="60" fill="hsl(${a},80%,65%)">C${label}</text>` : `<rect width="${w}" height="${ht}" fill="url(#g)"/><circle cx="${w * 0.7}" cy="${ht * 0.35}" r="${ht * 0.16}" fill="hsl(${a},60%,70%)" opacity=".5"/>
        <path d="M0 ${ht * 0.8} L${w * 0.3} ${ht * 0.5} L${w * 0.55} ${ht * 0.75} L${w * 0.8} ${ht * 0.55} L${w} ${ht * 0.8} V${ht} H0Z" fill="#000" opacity=".35"/>`}</svg>`, 'image/svg+xml');
    }

    // plex.tv.
    if (path === '/api/v2/pins') return send({ id: 9, code: 'K7QX' });
    if (path === '/api/v2/pins/9') return send({ id: 9, code: 'K7QX', authToken: state.pinReady ? 'fake-token' : null });
    if (path === '/api/v2/user') return send({ id: 1, title: 'Sam Rivers', username: 'sam', thumb: `${self}/art/poster/Sam` });
    if (path === '/api/v2/home/users') return send({ users: [{ id: 1, uuid: 'u1', title: 'Sam Rivers', thumb: `${self}/art/poster/Sam` }, { id: 2, uuid: 'u2', title: 'Kids', thumb: `${self}/art/poster/Kids` }, { id: 3, uuid: 'u3', title: 'Alex', protected: true, thumb: '' }].slice(0, state.profiles) });
    if (/^\/api\/v2\/home\/users\/.*\/switch$/.test(path)) return q.get('pin') === '1234' || !path.includes('u3') ? send({ authToken: `fake-${path.split('/')[5]}` }) : send({}, undefined, 401);
    if (path === '/api/v2/resources') return send([{ name: 'Den Server', clientIdentifier: 'srv1', provides: 'server', owned: true, accessToken: 'fake-server-token', connections: [{ uri: self, local: true, relay: false }] }]);

    // Plex's online catalogue.
    if (path.startsWith('/hubs/sections/home/')) {
      return box({ Metadata: path.endsWith('coming-soon') ? [3, 12, 20].map((d, i) => ({ type: 'movie', ratingKey: `up${i}`, title: ['Parallax', 'The Salt Road', 'Nine Winters'][i] })) : [] });
    }
    if (path.startsWith('/library/metadata/up')) {
      return box({ Metadata: path.split('/').pop().split(',').map((k) => {
        const i = Number(k.slice(2));
        const title = ['Parallax', 'The Salt Road', 'Nine Winters'][i];
        return { ...movie(i), ratingKey: k, guid: `plex://movie/${k}`, title, originallyAvailableAt: day([-9, 6, 15][i]), Studio: [{ tag: 'Universal Pictures' }], Media: undefined, viewOffset: undefined, viewCount: undefined, thumb: `${self}/art/poster/${encodeURIComponent(title)}`, art: `${self}/art/wide/${encodeURIComponent(title)}`, Marker: undefined };
      }) });
    }
    if (/^\/library\/metadata\/[ms]\d+/.test(path)) {
      return box({ Metadata: path.split('/').pop().split(',').map((k) => ({ guid: `plex://${k[0] === 'm' ? 'movie' : 'show'}/${k}`, type: k[0] === 'm' ? 'movie' : 'show', revenue: 9e7, imdbRatingCount: 90000, rating: 9.2, ratingImage: 'rottentomatoes://image.rating.ripe', audienceRating: 8.8, audienceRatingImage: 'rottentomatoes://image.rating.upright' })) });
    }

    // The Plex server.
    if (path === '/identity') return box({ machineIdentifier: 'srv1' });
    const scan = /^\/library\/sections\/(\d+)\/refresh$/.exec(path);
    if (scan) {
      state.scans.push(scan[1]);
      return box({});
    }
    if (path === '/library/sections') return box({ Directory: [{ key: '1', type: 'movie', title: 'Movies' }, { key: '2', type: 'movie', title: 'Blu-Ray Remux' }, { key: '3', type: 'show', title: 'TV Shows' }, ...(state.setup ? [{ key: '9', type: 'movie', title: 'App Configurations' }] : [])] });
    if (path === '/library/sections/9/all') return box({ Metadata: [{ ratingKey: '90', type: 'movie', title: 'My setup', summary: state.setup.replace('SERVER', self) }] });
    if (path === '/hubs/continueWatching') return box({ Hub: [{ title: 'Continue Watching', Metadata: [library[1][2], kids.get('5001')[2], library[2][1]] }] });
    let m = /^\/hubs\/sections\/(\d)$/.exec(path);
    if (m) {
      return box({ Hub: m[1] === '3' ? [{ context: 'hub.tv.recentlyaired', type: 'episode', title: 'Recently Aired', Metadata: library[3].map((s) => kids.get(String(Number(s.ratingKey) + 2))[1]) }, { context: 'hub.tv.recentlyadded', type: 'mixed', title: 'Recently Added TV', Metadata: library[3] }]
        : [{ context: 'hub.movie.recentlyreleased', type: 'movie', title: 'x', Metadata: library[m[1]].slice(0, 12) }, { context: 'hub.movie.recentlyadded', type: 'movie', title: 'x', Metadata: library[m[1]].slice(4, 16) }] });
    }
    m = /^\/library\/sections\/(\d)\/(all|genre|collections)$/.exec(path);
    if (m) {
      if (m[2] === 'genre') return box({ Directory: ['Action', 'Comedy', 'Drama', 'Horror', 'Mystery', 'Sci-Fi'].map((title, i) => ({ key: String(i + 1), title })) });
      if (m[2] === 'collections') return box({ Metadata: [{ ratingKey: '9001', type: 'collection', title: 'Meridian Saga', childCount: 4, thumb: '/art/poster/Saga' }] });
      const start = Number(q.get('X-Plex-Container-Start') || 0);
      const all = m[1] === '2' ? library[2] : Array.from({ length: 5 }, () => library[m[1]]).flat().map((x, i) => (i < library[m[1]].length ? x : { ...x, ratingKey: `${x.ratingKey}` }));
      return box({ totalSize: all.length, Metadata: all.slice(start, start + Number(q.get('X-Plex-Container-Size') || 50)) });
    }
    if (path === '/library/collections/9001/children') return box({ Metadata: library[1].slice(0, 4) });
    if (path === '/library/all') return box({ Metadata: [] });
    m = /^\/library\/metadata\/(\d+)(\/\w+)?$/.exec(path);
    if (m) {
      if (m[2] === '/children') return box({ Metadata: kids.get(m[1]) || [] });
      if (m[2] === '/similar') return box({ Metadata: library[1].slice(6, 22) });
      return everything.has(m[1]) ? box({ Metadata: [everything.get(m[1])] }) : send({}, undefined, 404);
    }
    if (path === '/hubs/search') {
      const t = q.get('query').toLowerCase();
      return box({ Hub: [{ type: 'movie', title: 'Movies', Metadata: library[1].filter((x) => x.title.toLowerCase().includes(t)) }, { type: 'show', title: 'Shows', Metadata: library[3].filter((x) => x.title.toLowerCase().includes(t)) }] });
    }
    if (path === '/:/timeline') {
      state.timeline.push(`${q.get('state')} ${q.get('time')}`);
      return box({});
    }
    if (path.startsWith('/library/parts/')) return req.method === 'PUT' ? box({}) : file(video);
    if (path.startsWith('/library/streams/')) return send('1\n00:00:01,000 --> 00:01:50,000\nThis is <i>not</i> on the chart.\n\n', 'text/plain');
    if (path.startsWith('/video/:/transcode/universal/start')) return file(video);
    if (path.startsWith('/video/:/') || path.startsWith('/:/') || path.startsWith('/actions/')) return box({});

    // Live TV.
    if (path === '/player_api.php') {
      if (state.blocked) return req.socket.destroy();
      if (q.get('password') !== 'fake') return send({ user_info: { auth: 0 } });
      const action = q.get('action');
      if (!action) return send({ user_info: { auth: 1, status: 'Active', allowed_output_formats: ['m3u8', 'ts'] }, server_info: { timezone: 'America/Los_Angeles' } });
      if (action === 'get_live_categories') return send(GROUPS.map((category_name, i) => ({ category_id: String(i + 1), category_name })));
      if (action === 'get_live_streams') return send(CHANNELS.map((c) => ({ ...c, stream_icon: c.stream_icon.replace('LOGO', self) })));
      const b64 = (s) => Buffer.from(s).toString('base64');
      const i = Number(q.get('stream_id')) - 100;
      return send({ epg_listings: i % 9 === 8 ? [] : listings(i).map((p) => ({ title: b64(p.title), description: b64('Live coverage, interviews and the day’s best moments, with a look ahead at what comes next.'), start_timestamp: String(p.start / 1000), stop_timestamp: String(p.stop / 1000) })) });
    }
    // The free guide pictures come from (titles written its own way), and TMDB's search.
    if (path === '/art.xml.gz') return send(gzipSync(`<tv>${PROGRAMS.slice(0, 7).map((t) => `<programme channel="x"><title lang="en">Live: ${t}</title><category lang="en">${/Champ|Prix/.test(t) ? 'Sports' : /Desk|Weather/.test(t) ? 'News' : 'Series'}</category><icon src="${self}/art/wide/${encodeURIComponent(t)}?w=960&amp;h=540" /></programme>`).join('')}${['Other.Films.us', 'Cinema.Nine.1.us'].map((c) => `<programme channel="${c}"><title>Quiet Water</title><category>Movie</category><icon src="${self}/art/wide/${c}" /></programme>`).join('')}</tv>`), 'application/gzip');
    if (path === '/3/configuration') return q.get('api_key') === 'ab'.repeat(16) ? send({}) : send({}, undefined, 401);
    if (path === '/3/search/multi') return send({ results: [{ backdrop_path: null }, { backdrop_path: `/${q.get('query')}` }] });
    if (path === '/list.m3u') return send(`#EXTM3U url-tvg="${self}/guide.xml"\n${CHANNELS.slice(0, 40).map((c, i) => `#EXTINF:-1 tvg-id="${i % 2 ? `ch${i}` : ''}" tvg-logo="${self}/art/logo/${i}" group-title="${GROUPS[i % 5]}",${c.name}\n${self}/live/a/b/${c.stream_id}.ts`).join('\n')}\n`, 'text/plain');
    if (path === '/guide.xml') {
      const at = (t) => `${new Date(t).toISOString().replace(/[-:T]/g, '').slice(0, 14)} +0000`;
      return send(`<?xml version="1.0"?><tv>${CHANNELS.slice(0, 40).map((c, i) => `<channel id="ch${i}"><display-name>${c.name.replace(' HD', '')}</display-name></channel>`).join('')}${CHANNELS.slice(0, 40).map((c, i) => listings(i).map((p) => `<programme start="${at(p.start)}" stop="${at(p.stop)}" channel="ch${i}"><title>${p.title} &amp; More</title><desc>From the file.</desc></programme>`).join('')).join('')}</tv>`, 'text/xml');
    }
    if (path.startsWith('/live/') || path.startsWith('/timeshift/')) return state.badHls && path.endsWith('.m3u8') ? send('no', 'text/plain', 404) : file(video);
    return send('not found', 'text/plain', 404);
  });
  return new Promise((ready) => { server.listen(0, '127.0.0.1', () => ready({ url: `http://127.0.0.1:${server.address().port}`, state, close: () => { server.closeAllConnections(); server.close(); } })); });
}
export const pageIndex = (dir) => JSON.parse(readFileSync(join(dir, 'version.json'), 'utf8'));
