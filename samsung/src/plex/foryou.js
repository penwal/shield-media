// The For You page: shared/plex/ForYou.kt. What one profile watches decides which unwatched movies it shows.

const tags = (list) => (list || []).map((t) => t.tag);
const stars = (m) => tags(m.Role).slice(0, 3);
const addTo = (map, key, v) => map.set(key, (map.get(key) || 0) + v);
const sum = (list, f) => list.reduce((t, x) => t + f(x), 0);
const quality = (m) => Math.max(0, Math.min(1, (m.audienceRating || m.rating || 6) / 10));
const idOf = (m) => m.guid || m.ratingKey;
export const distinctBy = (list, f) => {
  const seen = new Set();
  return list.filter((x) => !seen.has(f(x)) && seen.add(f(x)));
};

/** How many of the latest watches have their Plex similar list asked for. */
export const SIMILAR_SEEDS = 10;

/** The same random numbers for the same seed, so the page stays put while the app runs. */
function seeded(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

export const watchedOnes = (history) => distinctBy(
  history.filter((m) => m.lastViewedAt && m.viewCount > 0).sort((a, b) => b.lastViewedAt - a.lastViewedAt), idOf,
);

/** What the profile likes, or null before it has watched three movies. [similarOf]: ratingKey -> Plex's similar list. */
export function buildTaste(history, replayable, unwatched, similarOf) {
  // The same film can be in two libraries (a Blu-Ray copy): one entry, its latest watch.
  const recent = watchedOnes(history);
  if (recent.length < 3) return null;
  const seen = new Set(recent.map((m) => m.guid).filter(Boolean));
  // The 30 latest watches: recent ones count more, and so does watching one again.
  const seeds = recent.slice(0, 30).map((m, i) => [m, (1 / (1 + i * 0.12)) * (1 + Math.min((m.viewCount || 1) - 1, 3) * 0.1)]);
  const total = sum(seeds, (s) => s[1]);
  const genres = new Map();
  const directors = new Map();
  const cast = new Map();
  for (const [m, w] of seeds) {
    tags(m.Genre).forEach((g) => addTo(genres, g, w / total));
    tags(m.Director).forEach((d) => addTo(directors, d, w));
    stars(m).forEach((s) => addTo(cast, s, w));
  }
  // Plex's similar lists can be way off, so a match only counts fully when it shares a genre.
  const similar = new Map();
  const best = new Map();
  for (const [m, w] of seeds.slice(0, SIMILAR_SEEDS)) {
    const own = new Set(tags(m.Genre));
    for (const item of similarOf.get(m.ratingKey) || []) {
      if (!item.guid) continue;
      const v = tags(item.Genre).some((g) => own.has(g)) ? w : w * 0.2;
      addTo(similar, item.guid, v);
      if (v > (best.has(item.guid) ? best.get(item.guid)[1] : 0)) best.set(item.guid, [m, v]);
    }
  }
  const candidates = distinctBy(unwatched.filter((m) => !(m.viewOffset > 0) && !seen.has(m.guid)), idOf);
  const score = new Map(candidates.map((m) => {
    const g = tags(m.Genre);
    const genreFit = g.length ? sum(g, (t) => genres.get(t) || 0) / g.length : 0;
    const directorFit = Math.min(1, sum(tags(m.Director), (d) => directors.get(d) || 0));
    const castFit = Math.min(2, sum(stars(m), (s) => cast.get(s) || 0));
    // The profile's own taste leads; Plex's similar lists only help.
    return [m.ratingKey, 2 * Math.min(1.5, similar.get(m.guid) || 0) + 5 * genreFit + 1.5 * directorFit + 0.8 * castFit + 0.5 * quality(m)];
  }));
  const filmsBy = (who) => {
    const out = new Map();
    recent.forEach((m) => who(m).forEach((n) => (out.has(n) ? out.get(n).push(m) : out.set(n, [m]))));
    return out;
  };
  return {
    recent,
    mostWatched: recent.filter((m) => m.viewCount >= 2).sort((a, b) => b.viewCount - a.viewCount || b.lastViewedAt - a.lastViewedAt),
    candidates,
    replayable,
    score,
    genres,
    directorFilms: filmsBy((m) => tags(m.Director)),
    castFilms: filmsBy(stars),
    similarFrom: new Map([...best].map(([g, [m]]) => [g, m])),
  };
}

/** Films the "Because you watched" rows are built on: the latest watch, then the most watched. */
export function becauseSeeds(taste) {
  const picks = taste.recent.slice(0, 1);
  for (const m of [...taste.mostWatched, ...taste.recent.slice(1)]) {
    if (picks.length < 4 && !picks.some((p) => p.guid === m.guid)) picks.push(m);
  }
  return picks;
}

/** "Dune: Part Two" and "Dune" are both "dune"; "Toy Story 3" is "toy story". */
export function franchiseOf(title) {
  const t = title.toLowerCase().replace(/^the /, '').trim();
  const numbered = / (part |chapter )?(\d+|ii|iii|iv|v|vi)$/;
  let base = t;
  if (t.includes(':')) base = t.split(':')[0];
  else if (numbered.test(t)) base = t.replace(numbered, '');
  else if (t.includes(' and the ')) base = t.split(' and the ')[0];
  base = base.trim();
  return base.length >= 3 ? base : null;
}

/**
 * The page's rows: {id, title, items, reasonFor(item)}. [seed] decides which picks and themes show
 * and in what order. A title shows in two rows at most, and later rows put ones already shown last.
 */
export function forYouRows(taste, similarOf, seed, hidden) {
  const { recent, mostWatched, candidates, replayable, score, genres, directorFilms, castFilms, similarFrom } = taste;
  const rng = seeded(seed);
  const scoreOf = (m) => score.get(m.ratingKey) || 0;
  const byScore = (a, b) => scoreOf(b) - scoreOf(a);

  /** [n] of [pool] at random, better [weight]s more often, best first. */
  const sample = (pool, n, weight) => pool.map((m) => [m, Math.pow(rng(), 1 / Math.max(0.01, weight(m)))])
    .sort((a, b) => b[1] - a[1]).slice(0, n).map((p) => p[0]).sort((a, b) => weight(b) - weight(a));

  const explain = (m) => {
    for (const d of tags(m.Director)) if (directorFilms.has(d)) return `From the director of ${directorFilms.get(d)[0].title}`;
    if (similarFrom.has(m.guid)) return `Because you watched ${similarFrom.get(m.guid).title}`;
    for (const s of stars(m)) if (castFilms.has(s)) return `With ${s} from ${castFilms.get(s)[0].title}`;
    const liked = tags(m.Genre).filter((g) => (genres.get(g) || 0) > 0.05);
    return liked.length ? `Because you like ${liked.slice(0, 2).join(' and ')}` : 'A top pick for you';
  };
  const row = (id, title, items, reason) => ({ id, title, items, reasonFor: typeof reason === 'function' ? reason : () => reason });

  const top = row('top', 'Top Picks for You', sample(candidates.filter((m) => scoreOf(m) > 2.5).sort(byScore).slice(0, 60), 20, (m) => scoreOf(m) ** 2), explain);

  const because = becauseSeeds(taste).map((film) => {
    const g0 = new Set(tags(film.Genre));
    const d0 = new Set(tags(film.Director));
    const s0 = new Set(stars(film));
    const rank = new Map((similarOf.get(film.ratingKey) || []).map((m, i) => [m.guid, i]));
    const items = candidates.map((m) => {
      const g = tags(m.Genre);
      const shared = g.filter((t) => g0.has(t)).length;
      const listed = rank.get(m.guid);
      if (listed === undefined && !shared) return null;
      const s = (listed === undefined ? 0 : 3 * (1 - listed / 40) * (shared ? 1 : 0.3))
        + 2 * (g.length && g0.size ? shared / Math.max(g.length, g0.size) : 0)
        + (tags(m.Director).some((d) => d0.has(d)) ? 2 : 0)
        + 0.7 * stars(m).filter((x) => s0.has(x)).length + 0.3 * quality(m) + 0.15 * scoreOf(m);
      return s >= 2.4 ? [m, s] : null;
    }).filter(Boolean).sort((a, b) => b[1] - a[1]).slice(0, 60).map((p) => p[0]);
    return row(`because-${film.ratingKey}`, `Because you watched ${film.title}`, items, `Because you watched ${film.title}`);
  });

  // The next films in series being watched, in order, then any before; four a series.
  const released = (m) => m.originallyAvailableAt || String(m.year || '');
  const series = new Map();
  recent.forEach((m) => {
    const f = franchiseOf(m.title);
    if (f && !series.has(f)) series.set(f, m);
  });
  const why = new Map();
  const next = [];
  for (const [f, seen] of series) {
    const rest = candidates.filter((m) => franchiseOf(m.title) === f).sort((a, b) => (released(a) < released(b) ? -1 : 1));
    const after = rest.filter((m) => released(m) > released(seen));
    const before = rest.filter((m) => released(m) <= released(seen));
    after.forEach((m) => why.set(m.ratingKey, `Comes after ${seen.title}`));
    before.forEach((m) => why.set(m.ratingKey, `Comes before ${seen.title}`));
    next.push(...[...after, ...before].slice(0, 4));
  }
  const keepGoing = row('series', 'Keep the Story Going', next, (m) => why.get(m.ratingKey));

  // Themes: favourite genres, a director and a star, critics' favourites, new arrivals.
  const likes = (m) => tags(m.Genre).some((g) => (genres.get(g) || 0) > 0.05);
  const topGenres = [...genres].sort((a, b) => b[1] - a[1]).slice(0, 5).map((g) => g[0]);
  const genreRows = sample(topGenres, 2, (g) => genres.get(g)).map((g) => row(`genre-${g}`, `${g} Picks for You`,
    sample(candidates.filter((m) => tags(m.Genre).includes(g)).sort(byScore).slice(0, 80), 40, (m) => scoreOf(m) ** 2), explain));
  const person = (films, credit, id, title) => {
    const top3 = [...films].filter(([, seen]) => seen.length >= 2)
      .map(([name, seen]) => [name, seen, candidates.filter((m) => credit(m).includes(name))])
      .filter((p) => p[2].length >= 3).sort((a, b) => b[1].length - a[1].length).slice(0, 3);
    if (!top3.length) return null;
    const [name, seen, theirs] = top3[Math.floor(rng() * top3.length)];
    return row(id, title(name), theirs.sort(byScore), `You've watched ${seen.length} of their films, like ${seen[0].title}`);
  };
  const since = Date.now() / 1000 - 60 * 24 * 3600;
  const themes = [
    person(directorFilms, (m) => tags(m.Director), 'director', (n) => `More from ${n}`),
    person(castFilms, stars, 'star', (n) => `Starring ${n}`),
    row('acclaimed', 'Critically Acclaimed Picks', sample(candidates.filter((m) => (m.rating >= 8.5 || m.audienceRating >= 8.8) && likes(m)), 40, scoreOf), explain),
    row('added', 'Just Added for You', candidates.filter((m) => m.addedAt >= since && scoreOf(m) > 1).sort((a, b) => b.addedAt - a.addedAt).slice(0, 30), explain),
    ...genreRows,
  ].filter(Boolean).map((r) => [rng(), r]).sort((a, b) => a[0] - b[0]).map((p) => p[1]);
  const again = row('again', 'Watch It Again',
    sample(distinctBy([...mostWatched, ...recent.slice(0, 12)].filter((m) => replayable.has(m.ratingKey)), idOf), 20, (m) => m.viewCount || 1),
    (m) => (m.viewCount >= 2 ? `You've watched it ${m.viewCount} times` : 'You watched it recently'));

  // Picks and the latest watch first, then "because" rows with two themes after each.
  const order = [top, because[0], keepGoing];
  because.slice(1).forEach((r) => order.push(r, ...themes.splice(0, 2)));
  order.push(...themes, again);

  const shown = new Map();
  const least = { series: 2, again: 2, director: 3, star: 3, added: 3 };
  return order.filter(Boolean).map((r) => {
    const items = r.items.filter((m) => (shown.get(m.ratingKey) || 0) < 2 && !hidden.has(m.guid));
    const ordered = [...items.filter((m) => !shown.has(m.ratingKey)), ...items.filter((m) => shown.has(m.ratingKey))].slice(0, 20);
    if (ordered.length < (least[r.id] || 4)) return null;
    ordered.forEach((m) => addTo(shown, m.ratingKey, 1));
    return { ...r, items: ordered };
  }).filter(Boolean);
}
