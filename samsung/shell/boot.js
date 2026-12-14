/*
 * Plex Reforged for Samsung TVs: the part that's installed on the TV.
 *
 * On every start it asks GitHub Pages for the newest app, downloads it if it changed, and runs it
 * in this page (so it can use Samsung's player, which a page opened from the web can't). That's
 * what makes updates arrive by themselves, with nothing to install again.
 *
 * The last version that worked is kept on the TV. It runs when there's no internet, and also if a
 * new version doesn't start properly. The package has a copy too, for a first start offline.
 */
(function () {
  'use strict';
  var HOME = window.SHELL_HOME || 'https://penwal.github.io/shield-media/samsung/';
  var SHELL = 1;                  // raise when the app needs something new from this file
  var CHECK_MS = 4000;            // how long to wait for "what's the newest version?"
  var DOWNLOAD_MS = 20000;        // and for the download itself, before using the saved version
  var status = document.getElementById('boot-status');

  function say(text) { if (status) status.textContent = text; }

  function get(url, timeout) {
    return new Promise(function (resolve, reject) {
      var x = new XMLHttpRequest();
      x.open('GET', url, true);
      x.timeout = timeout;
      // A file in the package answers with status 0.
      x.onload = function () { (x.status === 200 || (x.status === 0 && x.responseText)) ? resolve(x.responseText) : reject(new Error('HTTP ' + x.status)); };
      x.onerror = function () { reject(new Error('network')); };
      x.ontimeout = function () { reject(new Error('timeout')); };
      x.send();
    });
  }

  function sha256(text) {
    if (!(window.crypto && crypto.subtle && window.TextEncoder)) return Promise.resolve(null);
    return crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)).then(function (d) {
      return Array.prototype.map.call(new Uint8Array(d), function (b) { return ('0' + b.toString(16)).slice(-2); }).join('');
    });
  }

  // ---- the saved copies: "good" (known to start) and "new" (downloaded, not proven yet) ----
  function db() {
    return new Promise(function (resolve, reject) {
      var r = indexedDB.open('shell', 1);
      r.onupgradeneeded = function () { r.result.createObjectStore('app'); };
      r.onsuccess = function () { resolve(r.result); };
      r.onerror = function () { reject(r.error); };
    });
  }
  function load(slot) {
    return db().then(function (d) {
      return new Promise(function (resolve) {
        var q = d.transaction('app').objectStore('app').get(slot);
        q.onsuccess = function () { resolve(q.result || null); };
        q.onerror = function () { resolve(null); };
      });
    }).catch(function () { return null; });
  }
  function save(slot, value) {
    return db().then(function (d) {
      return new Promise(function (resolve) {
        var t = d.transaction('app', 'readwrite');
        if (value) t.objectStore('app').put(value, slot); else t.objectStore('app').delete(slot);
        t.oncomplete = t.onerror = t.onabort = function () { resolve(); };
      });
    }).catch(function () {});
  }

  function download(info) {
    say('Getting the latest version');
    return Promise.all([get(HOME + info.js, DOWNLOAD_MS), get(HOME + info.css, DOWNLOAD_MS)]).then(function (f) {
      return Promise.all([sha256(f[0]), sha256(f[1])]).then(function (h) {
        if ((h[0] && h[0] !== info.jsSha256) || (h[1] && h[1] !== info.cssSha256)) throw new Error('The download was damaged');
        return { build: info.build, version: info.version, js: f[0], css: f[1] };
      });
    });
  }

  function packaged() {
    return get('app/version.json', 3000).then(function (t) {
      var info = JSON.parse(t);
      return Promise.all([get('app/' + info.js, 5000), get('app/' + info.css, 5000)]).then(function (f) {
        return { build: info.build, version: info.version, js: f[0], css: f[1] };
      });
    });
  }

  function newest() {
    return get(HOME + 'version.json?t=' + Date.now(), CHECK_MS).then(JSON.parse);
  }

  var started = false;
  function run(app, proven) {
    if (started) return;
    started = true;
    say('Starting up');
    var flag = 'shell-starting';
    // If the app never reports that it's up, the next start skips this build.
    try { localStorage.setItem(flag, app.build); } catch (e) {}
    window.SHELL = {
      version: SHELL,
      build: app.build,
      appVersion: app.version,
      /** The app calls this once it's on screen: this build works, so keep it. */
      ready: function () {
        try { localStorage.removeItem(flag); localStorage.removeItem('shell-bad'); } catch (e) {}
        var boot = document.getElementById('boot');
        if (boot) boot.parentNode.removeChild(boot);
        if (!proven) save('good', app).then(function () { save('new', null); });
      },
      /** A newer build's version, or null. The app asks now and then, and restarts itself when idle. */
      update: function () {
        return newest().then(function (i) { return i.shell <= SHELL && i.build !== app.build ? i.version : null; }).catch(function () { return null; });
      },
    };
    var style = document.createElement('style');
    style.textContent = app.css;
    document.head.appendChild(style);
    var script = document.createElement('script');
    script.textContent = app.js + '\n//# sourceURL=app-' + app.build + '.js';
    document.body.appendChild(script);
  }

  function start() {
    var crashed = null, bad = null;
    try {
      crashed = localStorage.getItem('shell-starting');
      bad = localStorage.getItem('shell-bad');
      if (crashed) { bad = crashed; localStorage.setItem('shell-bad', crashed); localStorage.removeItem('shell-starting'); }
    } catch (e) {}

    load('good').then(function (good) {
      function fallback() {
        if (good) return run(good, true);
        return packaged().then(function (p) { run(p, false); }).catch(function () {
          say('Connect the TV to the internet, then open the app again');
        });
      }
      newest().then(function (info) {
        // Already have it, can't run it (it needs a newer package), or it failed to start last time.
        if (good && good.build === info.build) return run(good, true);
        if (info.shell > SHELL || (info.build === bad && good)) return fallback();
        return download(info).then(function (app) { run(app, false); });
      }).catch(fallback);
    });
  }

  start();
})();
