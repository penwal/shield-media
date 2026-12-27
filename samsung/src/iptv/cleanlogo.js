// Takes the white (or fake "transparent" checkerboard) box out from behind a channel's logo, and
// turns black lettering white so it still shows on the app's dark background. The same steps as
// shared/…/iptv/LogoCleaner.kt: change both together.

/** Logos are cleaned at most this big. */
export const LOGO_SIZE = 320;

const LIGHT = 236;

// The "no picture" pictures some services send in place of a logo, as 8 x 8 greys.
const NO_PICTURE = [
  // A crossed-out camera
  [255, 254, 253, 247, 247, 253, 254, 255, 254, 248, 245, 253, 253, 245, 248, 254, 253, 245, 250, 238, 238, 241, 244, 253, 247, 251, 222, 227, 229, 218, 252, 247, 247, 251, 216, 232, 230, 216, 252, 247, 253, 244, 231, 237, 237, 235, 245, 253, 254, 248, 244, 253, 253, 245, 248, 254, 255, 254, 253, 247, 247, 253, 254, 255],
  // Imgur's "The image you are requesting does not exist"
  [49, 41, 43, 39, 41, 40, 34, 34, 54, 64, 87, 69, 66, 67, 34, 34, 63, 91, 83, 82, 84, 72, 81, 70, 43, 49, 48, 56, 49, 51, 52, 39, 51, 56, 62, 70, 68, 68, 67, 48, 34, 34, 34, 34, 34, 34, 34, 34, 54, 64, 63, 34, 34, 34, 34, 34, 38, 50, 42, 34, 34, 34, 34, 34],
];

/**
 * [px]: RGBA bytes. Returns {px, w, h}, cropped to the logo; or null to show the picture as it is:
 * already see-through, a coloured or photo background, or one this can't do well.
 */
export function cleanLogo(px, w, h) {
  const n = w * h;
  // The part that isn't see-through already.
  let x0 = w, y0 = h, x1 = -1, y1 = -1;
  for (let i = 0; i < n; i++) {
    if (px[i * 4 + 3] < 128) continue;
    const x = i % w, y = (i - x) / w;
    if (x < x0) x0 = x;
    if (x > x1) x1 = x;
    if (y < y0) y0 = y;
    if (y > y1) y1 = y;
  }
  if (x1 - x0 < 11 || y1 - y0 < 11) return null;

  const min = new Uint8Array(n), max = new Uint8Array(n);
  for (let i = 0; i < n; i++) {
    const r = px[i * 4], g = px[i * 4 + 1], b = px[i * 4 + 2];
    min[i] = Math.min(r, g, b);
    max[i] = Math.max(r, g, b);
  }
  const edge = [];
  for (let x = x0; x <= x1; x++) edge.push(y0 * w + x, y1 * w + x);
  for (let y = y0 + 1; y < y1; y++) edge.push(y * w + x0, y * w + x1);

  // White all round, or the two greys of a checkerboard.
  let grey = LIGHT;
  const white = (i) => px[i * 4 + 3] >= 250 && max[i] - min[i] <= 12 && min[i] >= LIGHT;
  if (edge.filter(white).length < edge.length * 0.95) {
    const counts = new Int32Array(256);
    for (const i of edge) if (!white(i) && max[i] - min[i] <= 8 && px[i * 4 + 3] >= 250) counts[min[i]]++;
    let best = 0;
    for (let v = 185; v < LIGHT; v++) if (counts[v] > counts[best]) best = v;
    grey = best;
    if (best < 185) return null;
    const greys = edge.filter((i) => !white(i) && max[i] - min[i] <= 12 && Math.abs(min[i] - grey) <= 8).length;
    const whites = edge.filter(white).length;
    if (greys < edge.length * 0.25 || whites < edge.length * 0.25 || greys + whites < edge.length * 0.85) return null;
  }
  const floor = grey < LIGHT ? grey - 8 : LIGHT;
  const light = new Uint8Array(n);
  for (let i = 0; i < n; i++) light[i] = px[i * 4 + 3] < 128 || (max[i] - min[i] <= 12 && min[i] >= floor) ? 1 : 0;

  // Areas of touching pixels: light ones by their sides, the ink also by its corners.
  const area = new Int32Array(n).fill(-1);
  const queue = new Int32Array(n);
  const sizes = [];
  const starts = [];
  const fill = (from) => {
    const id = sizes.length, kind = light[from];
    let head = 0, tail = 0;
    queue[tail++] = from;
    area[from] = id;
    while (head < tail) {
      const i = queue[head++], x = i % w, y = (i - x) / w;
      for (let dy = -1; dy <= 1; dy++) for (let dx = -1; dx <= 1; dx++) {
        if ((!dx && !dy) || (kind && dx && dy) || x + dx < 0 || x + dx >= w || y + dy < 0 || y + dy >= h) continue;
        const j = i + dy * w + dx;
        if (area[j] < 0 && light[j] === kind) {
          area[j] = id;
          queue[tail++] = j;
        }
      }
    }
    sizes.push(tail);
    starts.push(from);
  };
  for (let i = 0; i < n; i++) if (area[i] < 0) fill(i);
  const count = sizes.length;
  // Specks a compressed picture leaves on its white.
  const speck = new Uint8Array(count).fill(1);
  // Each area's left, top, right and bottom.
  const box = Array.from({ length: count }, () => [w, h, -1, -1]);
  for (let i = 0; i < n; i++) {
    const a = area[i], x = i % w, y = (i - x) / w, b = box[a];
    if (light[i] || min[i] < 190 || sizes[a] > 40) speck[a] = 0;
    if (x < b[0]) b[0] = x;
    if (y < b[1]) b[1] = y;
    if (x > b[2]) b[2] = x;
    if (y > b[3]) b[3] = y;
  }
  const clear = new Uint8Array(count);
  for (const i of edge) if (light[i]) clear[area[i]] = 1;
  for (let i = 0; i < n; i++) if (px[i * 4 + 3] < 128) clear[area[i]] = 1;

  // How far each ink pixel is from the nearest light one (roughly, in pixels).
  const depth = distance(light, w, h);

  // The holes in each piece of ink: the insides of letters, or white lettering on a coloured block.
  const holes = Array.from({ length: count }, () => []);
  for (let a = 0; a < count; a++) {
    if (!light[starts[a]] || clear[a] || sizes[a] < 3) continue;
    // An area is found by its first pixel in reading order, so the ink around it is just above.
    const above = starts[a] - w;
    if (above >= 0 && !light[above]) holes[area[above]].push(a);
  }

  // What each piece of ink is like.
  const deep = new Int32Array(count), deepDark = new Int32Array(count), dark = new Int32Array(count), plain = new Int32Array(count);
  const tones = new Map();
  for (let i = 0; i < n; i++) {
    if (light[i]) continue;
    const a = area[i];
    if (max[i] - min[i] <= (max[i] <= 110 ? 60 : 45)) plain[a]++;
    if (max[i] <= 125) dark[a]++;
    if (depth[i] >= 3) {
      deep[a]++;
      if (max[i] <= 115) deepDark[a]++;
    }
    let t = tones.get(a);
    if (!t) tones.set(a, t = new Int32Array(256));
    t[min[i]]++;
  }
  // Lettering is open, with small gaps in it; a solid block with white words on it isn't, and those stay white.
  const letters = (a) => holes[a].length <= 2 || (holes[a].reduce((sum, hole) => sum + sizes[hole], 0) < sizes[a] * 0.16
    && sizes[a] < (box[a][2] - box[a][0] + 1) * (box[a][3] - box[a][1] + 1) * 0.72);
  const black = new Uint8Array(count), ink = new Uint8Array(count), lift = new Uint8Array(count);
  let inkTotal = 0;
  for (const [a, t] of tones) {
    inkTotal += sizes[a];
    ink[a] = Math.min(130, percentile(t, sizes[a], 0.12));
    const solid = deep[a] >= sizes[a] * 0.1 && deep[a] >= 20;
    black[a] = plain[a] >= sizes[a] * 0.82 && (solid ? deepDark[a] >= deep[a] * 0.85 : dark[a] >= sizes[a] * 0.3) ? 1 : 0;
    if (black[a] || letters(a)) for (const hole of holes[a]) clear[hole] = 1;
    lift[a] = !black[a] && letters(a) && plain[a] < sizes[a] * 0.6 ? 1 : 0;
  }
  if (inkTotal < n * 0.004) return null;

  const gone = new Uint8Array(n);
  for (let i = 0; i < n; i++) gone[i] = (light[i] && clear[area[i]]) || speck[area[i]] ? 1 : 0;
  const rim = distance(gone, w, h);
  const out = new Uint8ClampedArray(px);
  let hidden = 0, shown = 0, kept = 0;
  for (let i = 0; i < n; i++) {
    const o = i * 4;
    if (gone[i]) {
      out[o + 3] = 0;
      continue;
    }
    if (light[i]) {
      kept++;
      continue;
    }
    const a = area[i];
    if (black[a]) {
      out[o] = out[o + 1] = out[o + 2] = 255;
      out[o + 3] = Math.min(255, (255 * (255 - min[i])) / (255 - ink[a]) | 0);
      continue;
    }
    if (rim[i] < 3) {
      // Partly the white behind it: find the ink's own colour further in, and how much of it this is.
      const x = i % w, y = (i - x) / w;
      let from = i, best = rim[i] * 1000 - lum(px, i);
      for (let dy = -2; dy <= 2; dy++) for (let dx = -2; dx <= 2; dx++) {
        if (x + dx < 0 || x + dx >= w || y + dy < 0 || y + dy >= h) continue;
        const j = i + dy * w + dx;
        if (area[j] !== a) continue;
        const score = Math.min(3, rim[j]) * 1000 - lum(px, j);
        if (score > best) {
          best = score;
          from = j;
        }
      }
      let mix = 0, all = 0;
      for (let c = 0; c < 3; c++) {
        const d = 255 - px[from * 4 + c];
        mix += d * (255 - px[o + c]);
        all += d * d;
      }
      if (all > 1200 && mix < all) {
        out[o + 3] = Math.max(0, (255 * mix) / all | 0);
        for (let c = 0; c < 3; c++) out[o + c] = px[from * 4 + c];
      }
    }
    if (lift[a]) {
      // Navy and the like hardly show on the app's background.
      const l = lum(out, i), top = Math.max(out[o], out[o + 1], out[o + 2]);
      const by = Math.max(0, 85 - l) / 85 * 0.6 * Math.min(1, Math.max(0, (180 - top) / 60));
      for (let c = 0; c < 3; c++) out[o + c] += (255 - out[o + c]) * by | 0;
    }
    if (rim[i] < 4 && out[o + 3] > 128) {
      shown++;
      if (lum(out, i) < 50) hidden++;
    }
  }

  // Cropped to what's left, so a small logo in a big white box isn't tiny.
  x0 = w; y0 = h; x1 = -1; y1 = -1;
  for (let i = 0; i < n; i++) {
    if (out[i * 4 + 3] < 40) continue;
    const x = i % w, y = (i - x) / w;
    if (x < x0) x0 = x;
    if (x > x1) x1 = x;
    if (y < y0) y0 = y;
    if (y > y1) y1 = y;
  }
  const cw = x1 - x0 + 1, ch = y1 - y0 + 1;
  if (cw < 8 || ch < 6) return null;
  // White lettering on a checkerboard goes with it: when most of the picture went, leave it be.
  if (grey < 250 && isChecker(edge, min) && cw * ch < n * 0.15) return null;
  // Dark edges that would be lost on the app's background.
  if (hidden > shown * 0.6 && hidden > 40 && kept < cw * ch * 0.1) return null;
  const crop = new Uint8ClampedArray(cw * ch * 4);
  for (let y = 0; y < ch; y++) crop.set(out.subarray(((y0 + y) * w + x0) * 4, ((y0 + y) * w + x0 + cw) * 4), y * cw * 4);
  return { px: crop, w: cw, h: ch };
}

const lum = (px, i) => (px[i * 4] * 299 + px[i * 4 + 1] * 587 + px[i * 4 + 2] * 114) / 1000 | 0;

/** Two clearly different tones along the edge, each a good part of it. */
function isChecker(edge, min) {
  const high = edge.filter((i) => min[i] >= 251).length;
  return high > edge.length * 0.25 && high < edge.length * 0.75;
}

function percentile(counts, total, share) {
  let left = total * share;
  for (let v = 0; v < 256; v++) {
    left -= counts[v];
    if (left < 0) return v;
  }
  return 255;
}

/** Steps from each pixel to the nearest marked one; 0 on those. */
function distance(marked, w, h) {
  const d = new Uint16Array(w * h);
  for (let i = 0; i < d.length; i++) {
    if (marked[i]) continue;
    const x = i % w;
    let v = 9999;
    if (x > 0) v = Math.min(v, d[i - 1]);
    if (i >= w) v = Math.min(v, d[i - w], x > 0 ? d[i - w - 1] : 9999, x < w - 1 ? d[i - w + 1] : 9999);
    d[i] = v + 1;
  }
  for (let i = d.length - 1; i >= 0; i--) {
    if (marked[i]) continue;
    const x = i % w;
    let v = d[i] - 1;
    if (x < w - 1) v = Math.min(v, d[i + 1]);
    if (i < w * (h - 1)) v = Math.min(v, d[i + w], x > 0 ? d[i + w - 1] : 9999, x < w - 1 ? d[i + w + 1] : 9999);
    d[i] = v + 1;
  }
  return d;
}

/** Whether this is a "no picture" picture, so the channel has no logo really. */
export function isNoPicture(px, w, h) {
  const s = small(px, w, h);
  return NO_PICTURE.some((p) => p.reduce((sum, v, i) => sum + Math.abs(v - s[i]), 0) < 64 * 3);
}

/** The picture as 8 x 8 greys. */
export function small(px, w, h) {
  return Array.from({ length: 64 }, (_, k) => {
    const cx = k % 8, cy = (k - cx) / 8;
    let sum = 0, seen = 0;
    for (let y = cy * h / 8 | 0; y < ((cy + 1) * h / 8 | 0); y++) for (let x = cx * w / 8 | 0; x < ((cx + 1) * w / 8 | 0); x++) {
      sum += px[(y * w + x) * 4 + 3] < 128 ? 0 : lum(px, y * w + x);
      seen++;
    }
    return seen ? sum / seen | 0 : 0;
  });
}
