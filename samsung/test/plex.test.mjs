export default async ({ part, ok, signedIn }) => {
  await part('signin', {}, async (t) => {
    await t.wait(700);
    await t.shot('welcome');
    await t.home();
    await t.sees('Connect your Plex server');
    await t.shot('signed-out');
    await t.key('ok');
    await t.sees('Waiting for you');
    await t.shot('code');
    t.server.state.pinReady = true;
    await t.sees('Continue Watching', 15000);
    await t.shot('home');
  });

  await part('home', { saved: signedIn }, async (t) => {
    await t.wait(900);
    await t.shot('welcome');
    await t.home();
    await t.sees('Continue Watching');
    await t.sees('New & Coming Soon');
    await t.focusIs('Night Ferry');
    await t.shot('top');
    await t.key('right');
    await t.focusIs('Harbor Street');
    await t.key('down*2');
    await t.shot('rows');
    await t.key('left*8');
    await t.shot('menu');
    await t.focusIs('Home');
    await t.key('right');
    await t.menu('For You');
    await t.wait(400);
    await t.shot('foryou-loading');
    await t.sees('because', 12000);
    await t.shot('foryou');
    await t.menu('Movies');
    await t.sees('Copper Sky');
    await t.shot('library');
    await t.key('down*3');
    await t.shot('library-down');
    await t.menu('Search');
    await t.key('ok');
    await t.page.keyboard.type('night');
    await t.sees('Night Ferry');
    await t.shot('search');
  });

  await part('details', { saved: signedIn }, async (t) => {
    await t.home();
    await t.key('ok');
    await t.sees('Remove from Continue Watching');
    await t.focusIs('Resume');
    await t.shot('movie');
    await t.key('down');
    await t.shot('movie-cast');
    await t.key('back');
    await t.focusIs('Night Ferry');
    await t.key('right', 'ok');
    await t.sees('Harbor Street');
    // An episode's page: "S1" opens the seasons, and its season's episodes sit below.
    await t.sees('2 seasons');
    ok('episode row under an episode', await t.page.evaluate(() => !!document.querySelector('.eps .htrack .card') && !!document.querySelector('.eline .season')));
    await t.shot('episode');
    await t.key('up');
    await t.focusIs('S1');
    await t.key('ok');
    await t.sees('6 unwatched');
    await t.shot('episode-seasons');
    await t.key('back');
    ok('Back closes the seasons on an episode', !(await t.page.evaluate(() => !!document.querySelector('.panel'))));
    await t.focusIs('S1');
    await t.key('back');
    // A long press on a library in the menu has the server scan it.
    for (let i = 0; i < 12 && !(await t.page.evaluate(() => document.querySelector('.frame').classList.contains('menu-open'))); i += 1) await t.key('left');
    const go = await t.page.evaluate(() => {
      const rows = [...document.querySelectorAll('.m-item')];
      return rows.findIndex((r) => r.innerText.trim().endsWith('TV Shows')) - rows.findIndex((r) => r.classList.contains('focus'));
    });
    await t.key(`${go < 0 ? 'up' : 'down'}*${Math.abs(go)}`);
    await t.hold();
    await t.sees('Scanning for new files');
    ok('the server was asked to scan TV Shows', t.server.state.scans.join() === '3', t.server.state.scans.join());
    await t.shot('scan');
    await t.wait(3800);
    ok('the name comes back', (await t.focused()).includes('TV Shows'), await t.focused());
    await t.key('ok');
    await t.sees('Cold Frame');
    await t.key('down', 'ok');
    // The season being watched sits right under Play, its row opened at the episode that's up next.
    await t.sees('2 seasons');
    await t.sees('Inventory');
    ok('no separate Seasons row', !/\bSeasons\b/.test(await t.text()));
    ok('row starts at the up-next episode', await t.page.evaluate(() => {
      const tr = document.querySelector('.layer:last-child .eps .htrack') || document.querySelector('.eps .htrack');
      return !!tr && tr._sx > 0;
    }));
    await t.shot('show');
    await t.key('down');
    await t.focusIs('Season 1');
    await t.key('ok');
    await t.sees('6 unwatched');
    await t.focusIs('Season 1');
    await t.shot('show-seasons');
    await t.key('down', 'ok');
    await t.focusIs('Season 2');
    await t.sees('Pilot');
    ok('panel closed', !(await t.page.evaluate(() => !!document.querySelector('.panel'))));
    await t.key('ok', 'back');
    ok('Back closes the panel', !(await t.page.evaluate(() => !!document.querySelector('.panel'))));
    await t.sees('2 seasons');
    await t.focusIs('Season 2');
    await t.key('down');
    await t.focusIs('Pilot');
    await t.shot('show-episodes');
  });

  await part('player', { saved: signedIn }, async (t) => {
    await t.home();
    await t.key('ok');
    await t.sees('Resume');
    await t.key('ok');
    await t.wait(2500);
    let v = await t.video();
    ok('resumes where it was', v && v.time > 41 && !v.paused, JSON.stringify(v));
    ok('the file itself is played', /library\/parts/.test(v.src));
    await t.key('up');
    await t.shot('controls');
    await t.key('ok');
    await t.wait(300);
    await t.shot('paused');
    await t.key('down');
    await t.shot('buttons');
    await t.key('back', 'back');
    await t.wait(500);
    if (await t.video() && (await t.video()).src) await t.key('back');
    await t.focusIs('Resume');
    ok('the server was told', t.server.state.timeline.some((x) => x.startsWith('playing')) && t.server.state.timeline.some((x) => x.startsWith('stopped')), t.server.state.timeline.join());
    await t.key('right', 'ok');
    await t.wait(5000);
    await t.sees('Skip Intro');
    await t.shot('skip');
    await t.key('ok');
    await t.wait(800);
    v = await t.video();
    ok('intro skipped', v.time >= 19, JSON.stringify(v));
  });

  await part('settings', { saved: signedIn }, async (t) => {
    await t.home();
    await t.menu('Settings');
    await t.sees('Switch profile');
    await t.shot('account');
    await t.key('right', 'left');
    await t.focusIs('Plex account');
    for (const [page, has] of [['live', 'Parental lock'], ['channels', 'Show 24/7 channels'], ['playback', 'Preferred audio language'], ['display', 'Interface size'], ['about', 'Updates by itself']]) {
      await t.key('down');
      await t.sees(has);
      await t.shot(page);
    }
    await t.key('up', 'right', 'ok');
    await t.focusIs('Compact');
    await t.key('left');
    await t.focusIs('Display');
  });

  await part('profiles', { saved: signedIn, setup: (s) => { s.profiles = 3; } }, async (t) => {
    await t.home();
    await t.sees("Who's watching");
    await t.shot('picker');
    await t.key('right*2', 'ok');
    await t.sees('PIN');
    await t.shot('pin');
    await t.key('1', '1', '1', '1');
    await t.sees('Wrong PIN');
    await t.key('1', '2', '3', '4');
    await t.sees('Alex');
    await t.home();
    await t.shot('switched');
    await t.sees('Continue Watching');
  });

  await part('vault', { saved: signedIn }, async (t) => {
    await t.home();
    await t.menu('Blu-Ray Remux');
    await t.wait(900);
    await t.shot('intro');
    await t.sees('BROWSE', 9000);
    await t.wait(900);
    await t.shot('showcase');
    await t.key('right');
    await t.wait(500);
    await t.shot('next');
    await t.key('ok');
    await t.sees('Play');
    await t.shot('details');
    await t.key('back', 'back');
    await t.wait(500);
    await t.sees('Continue Watching');
  });
};
