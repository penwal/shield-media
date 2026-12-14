// The parts only a real TV runs, against a stand-in for Samsung's AVPlay that is strict about which
// calls are allowed when (from Samsung's AVPlay API reference) and notes every wrong one.
/* eslint-disable no-undef */
function fakeTv() {
  const AV = window.AV = { state: 'NONE', url: '', now: 0, rect: [0, 0, 0, 0], wrong: [], calls: [], picked: {}, silent: false, fail: null, props: {} };
  const need = (name, ...states) => {
    AV.calls.push(name);
    if (states.includes(AV.state)) return;
    AV.wrong.push(`${name} in ${AV.state}`);
    throw Object.assign(new Error(name), { name: 'InvalidStateError' });
  };
  const all = ['NONE', 'IDLE', 'READY', 'PLAYING', 'PAUSED'];
  const tracks = () => [
    { index: 0, type: 'VIDEO', extra_info: '{"fourCC":"HEVC","Width":"3840","Height":"2160","Bit_rate":"60000000"}' },
    { index: 1, type: 'AUDIO', extra_info: '{"language":"eng","channels":"6","fourCC":"EAC3"}' },
    { index: 2, type: 'AUDIO', extra_info: '{"language":"spa","channels":"6","fourCC":"AC3"}' },
    { index: 3, type: 'TEXT', extra_info: '{"track_num":"3","track_lang":"spa","subtitle_type":"-1"}' },
  ];
  setInterval(() => {
    if (AV.state !== 'PLAYING') return;
    AV.now += 100;
    if (AV.on.oncurrentplaytime) AV.on.oncurrentplaytime(AV.now);
  }, 100);
  window.webapis = {
    productinfo: { getModel: () => 'QN65S90F' },
    appcommon: { setScreenSaver(v) { AV.awake = v === 0; }, AppCommonScreenSaverState: { SCREEN_SAVER_OFF: 0, SCREEN_SAVER_ON: 1 } },
    avplay: {
      getState: () => AV.state,
      open(url) { need('open', 'NONE', 'IDLE'); AV.state = 'IDLE'; AV.url = url; AV.now = 0; },
      close() { AV.calls.push('close'); AV.state = 'NONE'; AV.url = ''; },
      stop() { AV.calls.push('stop'); if (AV.state !== 'NONE') AV.state = 'IDLE'; },
      setListener(l) { AV.on = l; },
      setDisplayRect(...r) {
        need('setDisplayRect', 'IDLE', 'READY', 'PLAYING', 'PAUSED');
        if (r.some((n) => !Number.isInteger(n) || n < 0)) AV.wrong.push(`setDisplayRect(${r})`);
        AV.rect = r;
      },
      setDisplayMethod(m) { need('setDisplayMethod', 'IDLE', 'READY', 'PLAYING', 'PAUSED'); AV.method = m; },
      setStreamingProperty(k, v) { need('setStreamingProperty', 'IDLE'); AV.props[k] = v; },
      setBufferingParam(a, b, n) { need('setBufferingParam', 'IDLE'); if (n < 4) AV.wrong.push(`buffer of ${n} s`); },
      prepareAsync(ok, bad) {
        need('prepareAsync', 'IDLE');
        const { url } = AV;
        setTimeout(() => {
          if (AV.url !== url || AV.state !== 'IDLE') return;
          if (AV.fail && AV.fail(url)) {
            bad({ name: 'PLAYER_ERROR_NOT_SUPPORTED_FORMAT' });
            return;
          }
          AV.state = 'READY';
          ok();
        }, 150);
      },
      play() { need('play', 'READY', 'PLAYING', 'PAUSED'); AV.state = 'PLAYING'; },
      pause() { need('pause', 'PLAYING', 'PAUSED'); AV.state = 'PAUSED'; },
      seekTo(ms, ok) { need('seekTo', 'IDLE', 'READY', 'PLAYING', 'PAUSED'); setTimeout(() => { AV.now = ms; ok(); }, 80); },
      getCurrentTime: () => AV.now,
      getDuration: () => (/live\//.test(AV.url) ? 0 : 120000),
      getTotalTrackInfo() { need('getTotalTrackInfo', 'PLAYING', 'PAUSED'); return tracks(); },
      getCurrentStreamInfo() { need('getCurrentStreamInfo', 'READY', 'PLAYING', 'PAUSED'); return [tracks()[0], tracks()[AV.picked.AUDIO || 1]]; },
      setSelectTrack(type, i) { need(`setSelectTrack ${type}`, ...(type === 'TEXT' ? ['PLAYING', 'PAUSED'] : ['PLAYING'])); AV.picked[type] = i; },
      setSilentSubtitle(on) { need('setSilentSubtitle', 'IDLE', 'PLAYING', 'PAUSED'); AV.silent = on; },
      suspend() { need('suspend', 'READY', 'PLAYING', 'PAUSED'); AV.was = AV.state; AV.state = 'PAUSED'; AV.calls.push('suspended'); },
      restore() { need('restore', 'NONE', 'PLAYING', 'PAUSED'); AV.state = AV.was || AV.state; },
    },
  };
  window.hide = (on) => {
    Object.defineProperty(document, 'hidden', { configurable: true, get: () => on });
    document.dispatchEvent(new Event('visibilitychange'));
  };
  void all;
}

export default async ({ part, ok, signedIn, withTv }) => {
  const av = (t) => t.page.evaluate(() => JSON.parse(JSON.stringify({ ...AV, on: null })));
  const clean = async (t) => ok('AVPlay is only called when it may be', !(await av(t)).wrong.length, (await av(t)).wrong.join(', '));

  await part('avplay-movie', { saved: signedIn, inject: fakeTv }, async (t) => {
    await t.home();
    await t.key('ok');
    await t.sees('Resume');
    await t.key('ok');
    await t.wait(1200);
    let a = await av(t);
    ok('plays from where it was', a.state === 'PLAYING' && a.now > 41000 && a.url.includes('/library/parts/'), JSON.stringify(a));
    ok('the screensaver is off', a.awake);
    ok('full screen', a.rect.join() === '0,0,1920,1080', a.rect.join());
    // Other sound, and the external subtitles.
    await t.key('right*2'); // the controls are up already, with Pause focused
    await t.key('ok');
    await t.sees('Español');
    await t.shot('audio');
    await t.key('down', 'ok');
    ok('sound changed on the spot', (await av(t)).picked.AUDIO === 2, JSON.stringify((await av(t)).picked));
    await t.key('right', 'ok');
    await t.sees('SRT External');
    await t.key('down', 'ok');
    await t.sees('This is not on the chart');
    await t.shot('subtitles');
    // Image subtitles: Plex draws them in.
    await t.key('ok');
    await t.sees('PGS');
    await t.key('down', 'ok');
    await t.wait(1200);
    a = await av(t);
    ok('image subtitles are burned in', a.url.includes('/transcode/universal/start.m3u8') && a.url.includes('subtitles=burn'), a.url.split('?')[0]);
    ok('4K allowed', a.props.ADAPTIVE_INFO === 'FIXED_MAX_RESOLUTION=3840X2160');
    await t.sees('converted by Plex');
    // Another app comes to the front and goes again.
    await t.page.evaluate(() => hide(true));
    await t.wait(100);
    ok('lets go of the screen', (await av(t)).calls.includes('suspended'));
    await t.page.evaluate(() => hide(false));
    await t.wait(200);
    ok('picks up again', (await av(t)).state === 'PLAYING');
    await t.key('back', 'back', 'back');
    await t.wait(400);
    a = await av(t);
    ok('closed at the end', a.state === 'NONE' && !a.awake, a.state);
    await clean(t);
  });

  await part('avplay-convert', { saved: signedIn, inject: fakeTv }, async (t) => {
    await t.home();
    await t.key('right', 'ok'); // the episode has DTS sound
    await t.sees('DTS');
    await t.key('ok');
    await t.wait(1200);
    let a = await av(t);
    ok('DTS is converted', a.url.includes('/transcode/') && a.url.includes('offset=30'), a.url.split('?')[0]);
    await t.key('up');
    await t.sees('sound converted by Plex');
    await t.sees('0:3');
    await t.key('back', 'back');
    await t.wait(300);
    // The TV refuses the original file: it falls back by itself.
    await t.key('back');
    await t.page.evaluate(() => { AV.fail = (u) => u.includes('/library/parts/'); });
    await t.key('left', 'ok');
    await t.sees('Resume');
    await t.key('ok');
    await t.wait(1600);
    a = await av(t);
    ok('falls back to Plex converting', a.state === 'PLAYING' && a.url.includes('/transcode/'), JSON.stringify([a.state, a.url.split('?')[0]]));
    await clean(t);
  });

  await part('avplay-live', { saved: withTv, inject: fakeTv }, async (t) => {
    await t.home();
    await t.menu('Live TV');
    await t.sees('Atlas Sports 1');
    await t.key('ok');
    await t.wait(700);
    let a = await av(t);
    ok('a channel plays', a.state === 'PLAYING' && a.url.endsWith('.m3u8') && a.rect[2] === 1920, JSON.stringify(a));
    ok('sends the app’s user agent', a.props.USER_AGENT === 'ShieldMedia/0.1 (Android TV)');
    const opens = a.calls.filter((c) => c === 'open').length;
    await t.key('back');
    await t.wait(500);
    a = await av(t);
    ok('moves to the window without opening again', a.rect[2] < 1000 && a.rect[2] > 300 && a.calls.filter((c) => c === 'open').length === opens, JSON.stringify(a.rect));
    await t.page.evaluate(() => hide(true));
    await t.wait(200);
    ok('lets go when hidden', (await av(t)).state === 'NONE');
    await t.page.evaluate(() => hide(false));
    await t.wait(600);
    a = await av(t);
    ok('tunes in again', a.state === 'PLAYING' && a.rect[2] < 1000);
    // This TV won't play its HLS: the plain stream instead.
    await t.page.evaluate(() => { AV.fail = (u) => u.endsWith('.m3u8'); });
    await t.key('down', 'ok');
    await t.wait(900);
    a = await av(t);
    ok('falls back to .ts', a.state === 'PLAYING' && a.url.endsWith('.ts'), a.url.slice(-8));
    // The provider hangs up: it connects again.
    const before = a.calls.filter((c) => c === 'open').length;
    await t.page.evaluate(() => AV.on.onerror('PLAYER_ERROR_CONNECTION_FAILED'));
    await t.wait(1800);
    a = await av(t);
    ok('connects again by itself', a.state === 'PLAYING' && a.calls.filter((c) => c === 'open').length > before);
    await clean(t);
  });
};
