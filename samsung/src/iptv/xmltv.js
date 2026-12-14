/**
 * Reads an XMLTV guide in a worker, so the app never stutters, and answers questions about it.
 * The file is never held whole: guides can be hundreds of megabytes. Runs on its own (its source is
 * turned into a worker), so it can't use anything outside this function.
 *
 * In:  {start: {ids, names, from, to}}, {chunk: ArrayBuffer}, {end: true}, {ask, ids}, {find, query}
 * Out: {ready, count, matched}, {failed}, {answer, programs}, {found, programs}
 */
export function xmltvWorker(scope) {
  let want;
  let byName;
  let matched;
  let from;
  let to;
  let programs = new Map();
  let count;
  let text;
  let buffer;
  let sink;
  let chain = Promise.resolve();

  const ENTITIES = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" };
  const clean = (s) => s.replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1')
    .replace(/&(#x?[0-9a-f]+|\w+);/gi, (all, e) => {
      if (e[0] !== '#') return ENTITIES[e] || all;
      return String.fromCodePoint(e[1] === 'x' || e[1] === 'X' ? parseInt(e.slice(2), 16) : Number(e.slice(1)));
    }).trim();
  const attr = (tag, name) => {
    const m = new RegExp(`\\b${name}\\s*=\\s*(?:"([^"]*)"|'([^']*)')`).exec(tag);
    return m ? clean(m[1] === undefined ? m[2] : m[1]) : '';
  };
  const inner = (xml, name) => {
    const m = new RegExp(`<${name}\\b[^>]*>([\\s\\S]*?)</${name}>`).exec(xml);
    return m ? clean(m[1]) : '';
  };
  /** "20251025120000 +0100"; the offset is optional. */
  const time = (v) => {
    const m = /^(\d{4})(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)?\s*(?:([+-])(\d\d)(\d\d))?/.exec(v);
    if (!m) return 0;
    const offset = m[7] ? (m[7] === '-' ? -1 : 1) * (m[8] * 60 + Number(m[9])) * 60000 : 0;
    return Date.UTC(m[1], m[2] - 1, m[3], m[4], m[5], m[6] || 0) - offset;
  };
  const plainName = (s) => s.toLowerCase().replace(/\b(hd|fhd|uhd|4k|sd)\b/g, '').replace(/[^a-z0-9]/g, '');

  const channels = (xml) => {
    for (const part of xml.split('</channel>')) {
      const at = part.indexOf('<channel');
      if (at < 0) continue;
      const id = attr(part.slice(at, part.indexOf('>', at)), 'id');
      for (const m of part.matchAll(/<display-name\b[^>]*>([\s\S]*?)<\/display-name>/g)) {
        const name = plainName(clean(m[1]));
        const keys = name && byName.get(name);
        if (keys) {
          keys.filter((k) => !matched.has(k)).forEach((k) => matched.set(k, id));
          want.add(id);
        }
      }
    }
  };

  const programme = (xml) => {
    const at = xml.lastIndexOf('<programme');
    if (at < 0) return;
    if (xml.lastIndexOf('<channel', at) >= 0) channels(xml.slice(0, at));
    const tag = xml.slice(at, xml.indexOf('>', at));
    const id = attr(tag, 'channel');
    if (!want.has(id)) return;
    const start = time(attr(tag, 'start'));
    const stop = time(attr(tag, 'stop'));
    if (!start || stop <= start || stop <= from || start >= to) return;
    let list = programs.get(id);
    if (!list) programs.set(id, (list = []));
    list.push({ start, stop, title: inner(xml, 'title'), desc: inner(xml, 'desc').slice(0, 600) });
    count += 1;
  };

  const take = (bytes) => {
    buffer += text.decode(bytes, { stream: true });
    let pos = 0;
    for (let end = buffer.indexOf('</programme>'); end >= 0; end = buffer.indexOf('</programme>', pos)) {
      programme(buffer.slice(pos, end));
      pos = end + 12;
    }
    buffer = buffer.slice(pos);
  };

  const finish = () => {
    if (buffer.includes('<channel')) channels(buffer);
    buffer = '';
    for (const list of programs.values()) list.sort((a, b) => a.start - b.start);
    scope.postMessage({ ready: true, count, matched: [...matched] });
  };

  const first = async (chunk) => {
    const b = new Uint8Array(chunk);
    if (b[0] !== 0x1f || b[1] !== 0x8b) return { write: take, close: () => {} };
    const gz = new scope.DecompressionStream('gzip');
    const writer = gz.writable.getWriter();
    const reader = gz.readable.getReader();
    const done = (async () => {
      for (;;) {
        const r = await reader.read();
        if (r.done) return;
        take(r.value);
      }
    })().catch((e) => { if (!count) throw e; }); // cut off early: keep what there is
    return { write: (c) => writer.write(new Uint8Array(c)), close: async () => { writer.close().catch(() => {}); await done; } };
  };

  scope.onmessage = ({ data }) => {
    chain = chain.then(async () => {
      if (data.start) {
        want = new Set(data.start.ids);
        byName = new Map();
        data.start.names.forEach(([key, name]) => {
          const n = plainName(name);
          byName.set(n, [...(byName.get(n) || []), key]);
        });
        ({ from, to } = data.start);
        matched = new Map();
        programs = new Map();
        count = 0;
        buffer = '';
        text = new TextDecoder();
        sink = null;
      } else if (data.chunk) {
        sink = sink || await first(data.chunk);
        await sink.write(data.chunk);
      } else if (data.end) {
        if (sink) await sink.close();
        finish();
      } else if (data.ask) {
        scope.postMessage({ answer: data.ask, programs: data.ids.map((id) => [id, programs.get(id) || []]) });
      } else if (data.find) {
        const q = data.query.toLowerCase();
        const now = Date.now();
        const out = [];
        for (const [id, list] of programs) for (const p of list) if (p.stop > now - 86400000 && p.title.toLowerCase().includes(q)) out.push([id, p]);
        scope.postMessage({ found: data.find, programs: out.sort((a, b) => a[1].start - b[1].start).slice(0, 200) });
      }
    }).catch((e) => scope.postMessage({ failed: String((e && e.message) || e) }));
  };
}
