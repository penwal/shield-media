export default async ({ part, ok, signedIn, withTv }) => {
  /** Live TV opens on the Live tab; the guide is the next one. */
  const openGuide = async (t) => {
    await t.menu('Live TV');
    await t.sees('Watch live');
    await t.key('up', 'right');
    await t.focusIs('Guide');
    await t.key('ok');
    await t.sees('OK');
  };
  const rectOf = (t) => t.page.evaluate(() => document.querySelector('.slot').getBoundingClientRect().toJSON());

  await part('tv-add', { saved: signedIn }, async (t) => {
    await t.home();
    await t.menu('Live TV');
    await t.sees('Add your Live TV');
    await t.shot('none');
    await t.key('ok');
    await t.sees('Easier on your phone');
    await t.shot('form');
    const type = async (text) => {
      await t.key('ok');
      await t.page.keyboard.type(text);
      await t.page.keyboard.press('Enter');
      await t.wait(100);
    };
    await t.key('down*2');
    await t.focusIs('');
    await type(t.server.url.slice(7)); // without http://
    await t.key('down');
    await type('a');
    await t.key('down');
    await type('wrong');
    await t.key('down*2');
    await t.focusIs('Add source');
    await t.key('ok');
    await t.sees('Wrong username or password');
    await t.shot('wrong');
    await t.key('up*2', 'ok');
    for (let i = 0; i < 5; i += 1) await t.page.keyboard.press('Backspace');
    await t.page.keyboard.type('fake');
    await t.page.keyboard.press('Enter');
    await t.key('down*2', 'ok');
    await t.sees('Watch live');
    await t.key('back');
    await t.menu('Settings');
    await t.key('down', 'right', 'ok');
    await t.sees('300 channels');
    await t.shot('sources');
    await t.key('down*2', 'ok');
    await t.sees('updated');
    await t.key('right', 'ok');
    await t.wait(400);
    ok('source removed', !(await t.text()).includes('300 channels'));
  });

  await part('tv-live', { saved: withTv }, async (t) => {
    await t.home();
    await t.menu('Live TV');
    await t.sees('On now');
    await t.sees('Starting soon');
    await t.focusIs('Watch live');
    await t.wait(3500);
    let v = await t.video();
    ok('the channel at the top plays by itself', v && v.time > 0 && v.rect.width > 700 && v.rect.width < 800 && v.rect.y > 90, JSON.stringify(v));
    ok('through a hole', await t.page.evaluate(() => !!document.querySelector('.bg.hole.square') && document.querySelector('.lh-stage').classList.contains('tv')));
    ok('cards have pictures', await t.page.evaluate(() => [...[...document.querySelectorAll('.crow')].find((r) => r.innerText.startsWith('On now')).querySelectorAll('.card img')].filter((i) => i.src.includes('/art/wide/')).length) >= 2);
    ok('each show once', await t.page.evaluate(() => { const n = [...[...document.querySelectorAll('.crow')].find((r) => r.innerText.startsWith('On now')).querySelectorAll('.card .title-s')].map((e) => e.textContent); return new Set(n).size === n.length; }));
    await t.sees('Movies on now');
    await t.sees('News');
    ok('a film has the picture from its own network', await t.page.evaluate(() => [...[...document.querySelectorAll('.crow')].find((r) => r.innerText.startsWith('Movies on now')).querySelectorAll('.art img')].some((i) => i.src.endsWith('/Cinema.Nine.1.us'))));
    ok('logos beside channel names', await t.page.evaluate(() => document.querySelectorAll('.card .logoline img.on').length) > 5);
    ok('no white box behind a logo', await t.page.evaluate(async () => {
      const pic = [...document.querySelectorAll('.logoline img')].find((i) => i.src.startsWith('blob:'));
      if (!pic) return false;
      const c = document.createElement('canvas');
      c.width = pic.naturalWidth;
      c.height = pic.naturalHeight;
      const g = c.getContext('2d');
      g.drawImage(pic, 0, 0);
      const at = (x, y) => [...g.getImageData(x, y, 1, 1).data];
      // Cropped to the letters, which are white now; the orange stays, and between them is see-through.
      return c.width < 110 && c.height < 70 && at(6, 30).join() === '255,255,255,255' && at(c.width - 10, 30).join() === '240,120,20,255' && at(24, 8)[3] === 0;
    }));
    await t.shot('top');
    const first = v.src;
    await t.key('down', 'right*2');
    await t.shot('picture');
    ok('moving on shows the picture first', await t.page.evaluate(() => !document.querySelector('.lh-stage').classList.contains('tv')));
    await t.wait(2500);
    v = await t.video();
    ok('then plays that one', v.src !== first && v.time > 0, JSON.stringify(v));
    await t.shot('playing');
    const { src } = v;
    await t.key('ok');
    await t.wait(600);
    v = await t.video();
    ok('OK goes full screen without loading again', v.src === src && v.rect.width === 1920, JSON.stringify(v));
    await t.wait(8500);
    await t.key('back');
    await t.wait(500);
    v = await t.video();
    ok('back to the top of the page, still playing', v.src === src && v.rect.width < 1300, JSON.stringify(v));
    ok('no row for channels watched before', !(await t.text()).includes('Continue watching live'));
    const onRow = (title) => t.page.evaluate((x) => { const r = document.querySelector('.focus').closest('.crow'); return !!r && r.innerText.startsWith(x); }, title);
    const toRow = async (title) => {
      for (let i = 0; i < 9 && !(await onRow(title)); i += 1) await t.key('down');
      ok(`reached ${title}`, await onRow(title), await t.focused());
    };
    ok('still on the card it was on', await onRow('On now'));
    await t.key('up');
    await t.focusIs('Watch live');
    await t.key('right', 'ok');
    await t.sees('Favorite channels');
    await t.shot('rows');
    await toRow('Movies on now');
    await t.shot('movies');
    await toRow('Starting soon');
    await t.shot('soon');
    await t.sees('Starts at');
    await t.key('ok');
    await t.sees('Reminder set');
    await t.key('down');
    await t.shot('more');
    await toRow('24/7 channels');
    await t.sees('Harbor Street');
    await t.shot('bottom');
    await t.key('up*11');
    await t.focusIs('Live');
    await t.key('right*2', 'ok');
    await t.wait(500);
    await t.shot('favorites');
    ok('the favorite is in its tab', await t.page.evaluate(() => document.querySelectorAll('.g-row').length) === 1);
    await t.key('back');
    await t.menu('Home');
    await t.wait(300);
    ok('leaving stops it', !(await t.video()).src);
    ok('no hole left', await t.page.evaluate(() => !document.querySelector('.bg.hole')));
  });

  await part('guide', { saved: withTv }, async (t) => {
    await t.home();
    await openGuide(t);
    await t.sees('Atlas Sports 1');
    await t.sees('OK to watch Atlas Sports 1');
    await t.wait(800);
    await t.shot('start');
    await t.key('down*3');
    await t.sees('OK to watch Pocket Kids 1');
    await t.key('right*2');
    await t.shot('later');
    await t.key('left*2');
    await t.key('up*3', 'up');
    await t.focusIs('All channels');
    await t.key('ok');
    await t.sees('Channel groups');
    await t.shot('groups');
    await t.key('down*2', 'ok');
    await t.wait(400);
    const kids = await t.text();
    ok('group picked', kids.includes('Pocket Kids 2') && !kids.includes('Atlas Sports'), kids.slice(0, 200));

    // Watching.
    await t.key('ok');
    await t.wait(1500);
    let v = await t.video();
    ok('full screen', v.rect.width === 1920 && v.time > 0 && !v.paused, JSON.stringify(v));
    await t.sees('LIVE');
    await t.shot('full');
    const first = v.src;
    await t.key('down');
    await t.wait(900);
    v = await t.video();
    ok('down changes channel', v.src !== first);
    await t.key('ok');
    await t.sees('Kids');
    await t.shot('mini');
    await t.key('down*2', 'ok');
    await t.wait(900);
    const third = (await t.video()).src;
    await t.hold();
    await t.sees('Audio & subtitles');
    await t.shot('options');
    await t.key('back');

    // Back: the same stream goes on in the window.
    const before = (await t.video()).time;
    await t.key('back');
    await t.wait(700);
    v = await t.video();
    const slot = await rectOf(t);
    ok('carries on in the window', v.src === third && v.time > before, JSON.stringify(v));
    ok('the picture is in the window', Math.abs(v.rect.x - slot.x) < 2 && Math.abs(v.rect.width - slot.width) < 2 && Math.abs(v.rect.y - slot.y) < 2, `${JSON.stringify(v.rect)} ${JSON.stringify(slot)}`);
    const below = await t.page.evaluate(() => [document.querySelector('.tv-bar').getBoundingClientRect().bottom, document.querySelector('.slot').nextSibling.getBoundingClientRect().top]);
    ok('nothing overlaps the window', below[0] <= slot.y && below[1] >= slot.bottom && slot.height > 300, JSON.stringify([below, slot]));
    await t.sees('OK for full screen');
    await t.shot('window');
    await t.key('down');
    await t.sees('Now playing');
    await t.key('ok');
    await t.wait(900);
    v = await t.video();
    ok('another channel plays in the window', v.src !== third && v.rect.width < 1000);
    await t.key('ok');
    await t.wait(400);
    ok('OK again goes full screen', (await t.video()).rect.width === 1920);

    // Back, menu, and away: it ends and no hole is left.
    await t.key('back', 'back');
    await t.menu('Home');
    await t.wait(300);
    ok('leaving stops it', !(await t.video()).src);
    ok('no hole left', await t.page.evaluate(() => !document.querySelector('.bg.hole')));
    await t.shot('left');
  });

  await part('tv-numbers', { saved: withTv }, async (t) => {
    await t.home();
    await openGuide(t);
    await t.sees('Atlas Sports 1');
    await t.key('ok');
    await t.wait(800);
    await t.key('1', '2', '7');
    await t.shot('typing');
    await t.wait(2200);
    await t.sees('Beacon News 26');
    ok('the right stream', (await t.video()).src.includes('/226.'), (await t.video()).src);
    await t.key('chup');
    await t.wait(400);
    ok('channel up', (await t.video()).src.includes('/227.'));
  });

  await part('tv-fallback', { saved: withTv, setup: (s) => { s.badHls = true; } }, async (t) => {
    await t.home();
    await openGuide(t);
    await t.sees('Atlas Sports 1');
    await t.key('ok');
    await t.wait(2500);
    let v = await t.video();
    ok('falls back to .ts', v.src.endsWith('.ts') && v.time > 0, JSON.stringify(v));
    const tried = t.server.state.log.length;
    await t.key('down');
    await t.wait(1200);
    ok('remembers what works', !t.server.state.log.slice(tried).some((l) => l.endsWith('.m3u8')) && (await t.video()).time > 0);
  });

  await part('tv-menu', { saved: withTv }, async (t) => {
    await t.home();
    await openGuide(t);
    await t.sees('Atlas Sports 1');
    await t.wait(700);
    // Favorites.
    await t.hold();
    await t.sees('Add to favorites');
    await t.shot('menu');
    await t.key('down*3', 'ok');
    await t.wait(300);
    ok('heart shown', await t.page.evaluate(() => !!document.querySelector('.g-row svg')));
    // A reminder for what's on next.
    await t.key('right');
    await t.hold();
    await t.sees('Remind me');
    await t.key('back');
    await t.focusIs('');
    // Catch-up: channel 1 has an archive.
    await t.key('left*3');
    await t.sees('CATCH-UP');
    await t.shot('catchup');
    await t.key('ok');
    await t.wait(1500);
    const v = await t.video();
    ok('the archive plays', v.src.includes('/timeshift/') && v.time > 0, JSON.stringify(v));
    await t.shot('archive');
    await t.key('back', 'back');
    await t.wait(300);
    await t.sees('Atlas Sports 1');
    // Search.
    await t.key('search');
    await t.page.keyboard.type('beacon news 3');
    await t.sees('Beacon News 3 HD');
    await t.shot('search');
    await t.page.keyboard.press('ArrowDown');
    await t.wait(300);
    await t.key('ok');
    await t.wait(900);
    ok('search plays it', ((await t.video()) || {}).src && (await t.video()).rect.width === 1920);
  });

  await part('tv-lock', { saved: withTv }, async (t) => {
    await t.home();
    await openGuide(t);
    await t.sees('Atlas Sports 1');
    await t.key('up', 'ok');
    await t.key('down*5');
    await t.hold();
    await t.sees('Choose a 4-digit');
    await t.shot('pin');
    await t.key('4', '3', '2', '1');
    await t.sees('Locked');
    await t.key('back');
    ok('locked channels are hidden', !(await t.text()).includes('Atlas Sports'), (await t.text()).slice(0, 300));
    await t.key('up', 'ok', 'down*5', 'ok');
    await t.sees('PIN for');
    await t.key('4', '3', '2', '1');
    await t.wait(600);
    await t.shot('opened');
  });

  await part('tv-groups', { saved: withTv }, async (t) => {
    await t.home();
    await t.menu('Settings');
    const downTo = async (label) => {
      for (let i = 0; i < 40 && !(await t.focused()).includes(label); i += 1) await t.key('down');
      await t.focusIs(label);
    };
    // The 24/7 switch, then one group turned off by hand.
    await downTo('Channels');
    await t.key('right');
    await downTo('Show 24/7 channels');
    await t.key('ok');
    await t.sees('4 of 5 on');
    ok('24/7 groups leave the list', !(await t.text()).includes('24/7 Shows'));
    await downTo('News');
    await t.key('ok');
    await t.sees('3 of 5 on');
    await t.shot('settings');
    await openGuide(t);
    await t.sees('Atlas Sports 1');
    const text = await t.text();
    ok('turned-off groups are out of the guide', !text.includes('Beacon News') && !text.includes('Harbor Street'), text.slice(0, 300));
    await t.key('up', 'ok');
    await t.sees('Channel groups');
    const groups = await t.text();
    ok('and out of the group list', !groups.includes('24/7 Shows') && groups.includes('Kids'), groups.slice(-300));
    await t.shot('guide');
  });

  await part('tv-m3u', { saved: (u) => ({ ...signedIn, sources: [{ id: 2, name: 'List', type: 'm3u', url: `${u}/list.m3u`, count: 0, lastSync: 0 }], source: 2 }) }, async (t) => {
    await t.home();
    await openGuide(t);
    await t.sees('Atlas Sports 1');
    await t.sees('& More');
    await t.shot('guide');
    await t.key('search');
    await t.page.keyboard.type('late crossing');
    await t.sees('In the TV guide');
    await t.shot('search');
  });

  // A programme starting now has a reminder: the card comes up over Home.
  await part('tv-reminder', { saved: (u) => ({ ...withTv(u), reminders: [{ source: 1, key: '101', channel: 'Beacon News 1', title: 'Weather Watch', start: Date.now() + 20000 }] }) }, async (t) => {
    await t.home();
    await t.sees('STARTING AT', 12000);
    await t.focusIs('Watch now');
    await t.shot('card');
    await t.key('ok');
    await t.wait(1500);
    const v = await t.video();
    ok('watch now plays it', v && v.src && v.src.includes('/101.') && v.rect.width === 1920, JSON.stringify(v));
    await t.key('back');
    await t.sees('OK for full screen');
  });
};
