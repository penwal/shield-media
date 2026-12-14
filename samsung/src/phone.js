import qrcode from 'qrcode-generator';
import { h } from './ui/dom.js';

/*
 * Typing on a phone instead of with the remote: shared/phone/PhoneTyping.kt. The QR code opens a
 * page on the app's website; the phone encrypts what's typed there and posts it to a one-off topic
 * on ntfy.sh, which passes it on here. The key is in the link's #fragment, which browsers never
 * send anywhere, so neither GitHub nor ntfy.sh can read it.
 */
const PAGE = 'https://penwal.github.io/shield-media/type/';
const RELAY = 'https://ntfy.sh';
const LETTERS = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789';

const random = (n) => crypto.getRandomValues(new Uint8Array(n));

/**
 * A new code: {qr, stop()}. [receive](fields) gets each form the phone sends, decrypted. Null if
 * this TV can't do the encryption.
 */
export function phoneTyping(receive) {
  if (!window.crypto || !crypto.subtle) return null;
  let topic = 'pr-';
  while (topic.length < 25) topic += LETTERS[random(1)[0] % LETTERS.length] || '';
  const key = random(32);
  const base64 = btoa(String.fromCharCode(...key)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  const link = `${PAGE}#t=${topic}&k=${base64}`;

  let on = true;
  let since = 'all';
  let timer = 0;
  const open = async (message) => {
    const bytes = Uint8Array.from(atob(message.trim()), (c) => c.charCodeAt(0));
    const k = await crypto.subtle.importKey('raw', key, 'AES-GCM', false, ['decrypt']);
    const text = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: bytes.slice(0, 12) }, k, bytes.slice(12));
    return JSON.parse(new TextDecoder().decode(text));
  };
  // Asks every few seconds (the relay allows one request every 5 s) for anything new.
  const poll = async () => {
    try {
      const body = await (await fetch(`${window.TEST_RELAY || RELAY}/${topic}/json?poll=1&since=${since}`)).text();
      for (const line of body.split('\n').filter(Boolean)) {
        const event = JSON.parse(line);
        if (event.event !== 'message' || !on) continue;
        since = event.id;
        await open(event.message).then((fields) => on && receive(fields), () => {});
      }
    } catch (e) { /* tries again */ }
    if (on) timer = setTimeout(poll, 5000);
  };
  timer = setTimeout(poll, 5000);

  const code = qrcode(0, 'M');
  code.addData(link);
  code.make();
  const n = code.getModuleCount();
  let d = '';
  for (let y = 0; y < n; y += 1) for (let x = 0; x < n; x += 1) if (code.isDark(y, x)) d += `M${x} ${y}h1v1h-1z`;
  const qr = h('div.qr');
  qr.innerHTML = `<svg viewBox="0 0 ${n} ${n}" shape-rendering="crispEdges"><path d="${d}" fill="#000"/></svg>`;
  return {
    link,
    qr,
    stop() {
      on = false;
      clearTimeout(timer);
    },
  };
}
