'use strict';

/**
 * MoviePundit Stremio Addon Core (Zero external npm dependencies)
 * Native-play only: extracts directly playable HLS/MP4/DASH stream URLs
 * (plus optional custom extractor endpoint via STREAM_EXTRACTOR_URL).
 * Waits for slow extractors/probes to settle and emits detailed diagnostic logs
 * whenever no native streams are found.
 */

const DEFAULT_TMDB_KEY = '6bfb8e2d2933cc9cc5586ad5d076f34d';
const USER_AGENT =
  'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36';

const TMDB_BASES = [
  'https://api.themoviedb.org/3',
  'https://api.tmdb.org/3',
  'https://moviepundit.netlify.app/api/tmdb',
];

const EXTRACTOR_TIMEOUT_MS = 12_000;
const PROBE_TIMEOUT_MS = 9_000;

const manifest = {
  id: 'com.moviepundit.stremio',
  version: '1.2.0',
  name: 'MoviePundit',
  description:
    'Native Stremio playback only — waits for direct HLS/MP4/DASH extraction (with diagnostic logging and optional STREAM_EXTRACTOR_URL).',
  resources: ['stream'],
  types: ['movie', 'series'],
  idPrefixes: ['tt', 'tmdb:'],
  catalogs: [],
  behaviorHints: {
    adult: false,
    p2p: false,
  },
};

const imdbCache = new Map();
const IMDB_CACHE_TTL_MS = 60 * 60 * 1000;

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function fetchWithTimeout(url, options = {}, timeoutMs = 9000) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    return await fetch(url, { ...options, signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
}

async function fetchWithRetry(url, options = {}, timeoutMs = 9000, retries = 1) {
  let lastErr = null;
  for (let attempt = 0; attempt <= retries; attempt++) {
    try {
      return await fetchWithTimeout(url, options, timeoutMs);
    } catch (err) {
      lastErr = err;
      if (attempt < retries) {
        await sleep(350);
      }
    }
  }
  throw lastErr;
}

/**
 * Parses a Stremio stream ID into { imdbId, tmdbId, season, episode }.
 * Supports:
 *  - Movie:  "tt0137523" or "tmdb:550"
 *  - Series: "tt0903747:1:1" or "tmdb:1396:1:1"
 */
function parseStremioId(rawId) {
  const decoded = decodeURIComponent(String(rawId || ''));
  const parts = decoded.split(':');
  if (parts[0] === 'tmdb') {
    return {
      imdbId: null,
      tmdbId: parts[1] ? String(parts[1]) : null,
      season: parts[2] ? Number(parts[2]) : null,
      episode: parts[3] ? Number(parts[3]) : null,
    };
  }
  return {
    imdbId: parts[0] || null,
    tmdbId: null,
    season: parts[1] ? Number(parts[1]) : null,
    episode: parts[2] ? Number(parts[2]) : null,
  };
}

async function resolveTmdbId(type, parsed, tmdbKey, logs) {
  if (parsed.tmdbId) {
    logs.push({ step: 'tmdb', status: 'direct', tmdbId: parsed.tmdbId });
    return parsed.tmdbId;
  }
  if (!parsed.imdbId || !parsed.imdbId.startsWith('tt')) {
    logs.push({ step: 'tmdb', status: 'invalid_id', rawId: parsed.imdbId });
    return null;
  }

  const cacheKey = `${type}:${parsed.imdbId}`;
  const hit = imdbCache.get(cacheKey);
  if (hit && Date.now() - hit.ts < IMDB_CACHE_TTL_MS) {
    logs.push({ step: 'tmdb', status: 'cache_hit', imdbId: parsed.imdbId, tmdbId: hit.tmdbId });
    return hit.tmdbId;
  }

  const key = tmdbKey || DEFAULT_TMDB_KEY;
  for (const base of TMDB_BASES) {
    const t0 = Date.now();
    try {
      const url = `${base}/find/${encodeURIComponent(parsed.imdbId)}?api_key=${encodeURIComponent(key)}&external_source=imdb_id`;
      const res = await fetchWithTimeout(url, {}, 6000);
      const ms = Date.now() - t0;
      if (!res.ok) {
        logs.push({ step: 'tmdb', base, httpStatus: res.status, ms, status: 'http_error' });
        continue;
      }
      const ct = res.headers.get('content-type') || '';
      if (!ct.includes('application/json')) {
        logs.push({ step: 'tmdb', base, contentType: ct, ms, status: 'non_json' });
        continue;
      }
      const data = await res.json();
      const list = type === 'series' ? data.tv_results : data.movie_results;
      const match = (list && list[0]) || data.movie_results?.[0] || data.tv_results?.[0];
      if (match && match.id) {
        const tmdbId = String(match.id);
        imdbCache.set(cacheKey, { tmdbId, ts: Date.now() });
        logs.push({ step: 'tmdb', base, imdbId: parsed.imdbId, tmdbId, ms, status: 'ok' });
        return tmdbId;
      }
      logs.push({ step: 'tmdb', base, imdbId: parsed.imdbId, ms, status: 'no_match' });
    } catch (err) {
      logs.push({
        step: 'tmdb',
        base,
        ms: Date.now() - t0,
        status: 'error',
        error: err?.name === 'AbortError' ? 'timeout' : (err?.message || String(err)),
      });
    }
  }
  return null;
}

function isUsableDirectUrl(urlStr) {
  if (!urlStr || typeof urlStr !== 'string') return false;
  const trimmed = urlStr.trim();
  if (!/^https?:\/\//i.test(trimmed)) return false;
  if (/\s/.test(trimmed)) return false;
  const lower = trimmed.toLowerCase();
  if (lower.includes('.htm') || lower.includes('.html')) return false;
  return /\.(m3u8|mp4|mpd|mkv|webm)(\?|&|#|$)/i.test(lower);
}

function normalizeDirectStream(entry, sourceName) {
  if (!entry || !isUsableDirectUrl(entry.url)) return null;
  const headers = entry.headers && typeof entry.headers === 'object' ? entry.headers : {};
  const requestHeaders = {
    'User-Agent': headers['User-Agent'] || USER_AGENT,
    ...(headers.Referer ? { Referer: headers.Referer } : {}),
    ...(headers.Origin ? { Origin: headers.Origin } : {}),
  };
  return {
    name: `MoviePundit\n${entry.quality || 'HD'}`,
    title: `${sourceName}${entry.quality ? ` · ${entry.quality}` : ''} (Direct)`,
    url: entry.url.trim(),
    behaviorHints: {
      notWebReady: true,
      bingeGroup: `moviepundit-${sourceName.toLowerCase().replace(/\s+/g, '-')}`,
      proxyHeaders: { request: requestHeaders },
    },
  };
}

/**
 * Waits for all extraction tasks (custom STREAM_EXTRACTOR_URL + direct endpoint probes)
 * to finish before returning, recording detailed per-source diagnostics into `logs`.
 */
async function extractDirectStreams(type, tmdbId, season, episode, env = {}, logs = []) {
  const results = [];
  const tasks = [];

  if (env.STREAM_EXTRACTOR_URL) {
    tasks.push(
      (async () => {
        const t0 = Date.now();
        const base = env.STREAM_EXTRACTOR_URL.replace(/\/+$/, '');
        try {
          const qs = new URLSearchParams({
            type: type === 'series' ? 'tv' : 'movie',
            tmdbId,
            ...(season != null ? { season: String(season) } : {}),
            ...(episode != null ? { episode: String(episode) } : {}),
          });
          const res = await fetchWithRetry(`${base}?${qs.toString()}`, {}, EXTRACTOR_TIMEOUT_MS, 1);
          const ms = Date.now() - t0;
          if (!res.ok) {
            logs.push({ source: 'STREAM_EXTRACTOR_URL', httpStatus: res.status, ms, found: 0, status: 'http_error' });
            return;
          }
          const data = await res.json();
          const list = Array.isArray(data?.streams) ? data.streams : [];
          let added = 0;
          for (const item of list) {
            const norm = normalizeDirectStream(item, item.source || 'Extractor');
            if (norm) {
              results.push(norm);
              added++;
            }
          }
          logs.push({ source: 'STREAM_EXTRACTOR_URL', httpStatus: res.status, ms, found: added, status: added > 0 ? 'ok' : 'empty' });
        } catch (err) {
          logs.push({
            source: 'STREAM_EXTRACTOR_URL',
            ms: Date.now() - t0,
            found: 0,
            status: 'error',
            error: err?.name === 'AbortError' ? `timeout (${EXTRACTOR_TIMEOUT_MS}ms)` : (err?.message || String(err)),
          });
        }
      })()
    );
  } else {
    logs.push({ source: 'STREAM_EXTRACTOR_URL', status: 'not_configured', found: 0 });
  }

  const probeTargets = [
    {
      name: 'VidSrc SH',
      url:
        type === 'series'
          ? `https://vidsrc.sh/vs_src.php?type=tv&id=${tmdbId}&season=${season}&episode=${episode}`
          : `https://vidsrc.sh/vs_src.php?type=movie&id=${tmdbId}`,
      referer: 'https://vidsrc.sh/',
    },
    {
      name: 'AutoEmbed',
      url:
        type === 'series'
          ? `https://player.autoembed.me/embed/va_src.php?path=%2Fembed%2Ftv%2F${tmdbId}%2F${season}%2F${episode}`
          : `https://player.autoembed.me/embed/va_src.php?path=%2Fembed%2Fmovie%2F${tmdbId}`,
      referer: 'https://player.autoembed.me/',
    },
  ];

  for (const target of probeTargets) {
    tasks.push(
      (async () => {
        const t0 = Date.now();
        try {
          const res = await fetchWithRetry(
            target.url,
            {
              headers: {
                'User-Agent': USER_AGENT,
                Referer: target.referer,
                Origin: target.referer.replace(/\/$/, ''),
              },
            },
            PROBE_TIMEOUT_MS,
            1
          );
          const ms = Date.now() - t0;
          const text = await res.text();
          if (!res.ok) {
            logs.push({
              source: target.name,
              httpStatus: res.status,
              ms,
              bytes: text.length,
              found: 0,
              status: 'http_error',
              snippet: text.replace(/\s+/g, ' ').slice(0, 140),
            });
            return;
          }
          if (!text || text.length > 262144) {
            logs.push({ source: target.name, httpStatus: res.status, ms, bytes: text.length, found: 0, status: 'empty_or_too_large' });
            return;
          }
          const matches = text.match(/https?:\/\/[^"'\\\s<>]+?\.(?:m3u8|mp4|mpd)(?:\?[^"'\\\s<>]*)?/gi) || [];
          const seen = new Set();
          let added = 0;
          for (const rawUrl of matches) {
            if (seen.has(rawUrl) || !isUsableDirectUrl(rawUrl)) continue;
            seen.add(rawUrl);
            const qMatch = rawUrl.match(/\b(2160|1080|720|480|360)p?\b/i);
            const norm = normalizeDirectStream(
              {
                url: rawUrl,
                quality: qMatch ? `${qMatch[1]}p` : /\.m3u8/i.test(rawUrl) ? 'HLS' : 'MP4',
                headers: { Referer: target.referer, Origin: target.referer.replace(/\/$/, '') },
              },
              target.name
            );
            if (norm) {
              results.push(norm);
              added++;
            }
          }
          logs.push({
            source: target.name,
            httpStatus: res.status,
            ms,
            bytes: text.length,
            rawMatches: matches.length,
            found: added,
            status: added > 0 ? 'ok' : 'no_direct_url',
            ...(added === 0 ? { snippet: text.replace(/\s+/g, ' ').slice(0, 140) } : {}),
          });
        } catch (err) {
          logs.push({
            source: target.name,
            ms: Date.now() - t0,
            found: 0,
            status: 'error',
            error: err?.name === 'AbortError' ? `timeout (${PROBE_TIMEOUT_MS}ms)` : (err?.message || String(err)),
          });
        }
      })()
    );
  }

  // Wait for every extractor & probe to finish before responding
  await Promise.allSettled(tasks);

  // Deduplicate by URL
  const unique = [];
  const urls = new Set();
  for (const s of results) {
    if (!urls.has(s.url)) {
      urls.add(s.url);
      unique.push(s);
    }
  }
  return unique;
}

async function handleStreamRequest(type, rawId, env = {}, options = {}) {
  const startedAt = Date.now();
  const logs = [];

  if (type !== 'movie' && type !== 'series') {
    logs.push({ step: 'validate', status: 'unsupported_type', type });
    console.warn('[MoviePundit Stremio] Unsupported stream type:', JSON.stringify({ type, rawId, logs }));
    return options.debug ? { streams: [], tmdbId: null, durationMs: Date.now() - startedAt, logs } : { streams: [] };
  }

  const parsed = parseStremioId(rawId);
  const tmdbId = await resolveTmdbId(type, parsed, env.TMDB_API_KEY, logs);
  if (!tmdbId) {
    console.warn('[MoviePundit Stremio] Could not resolve TMDB ID:', JSON.stringify({ type, rawId, durationMs: Date.now() - startedAt, logs }));
    return options.debug ? { streams: [], tmdbId: null, durationMs: Date.now() - startedAt, logs } : { streams: [] };
  }

  const direct = await extractDirectStreams(type, tmdbId, parsed.season, parsed.episode, env, logs);
  const durationMs = Date.now() - startedAt;

  if (direct.length === 0) {
    console.warn(
      '[MoviePundit Stremio] No native streams found:',
      JSON.stringify({ type, rawId, tmdbId, durationMs, logs })
    );
  } else if (env.DEBUG === '1' || options.debug) {
    console.log(
      '[MoviePundit Stremio] Extracted native streams:',
      JSON.stringify({ type, rawId, tmdbId, count: direct.length, durationMs, logs })
    );
  }

  if (options.debug) {
    return { streams: direct, tmdbId, durationMs, logs };
  }
  return { streams: direct };
}

module.exports = {
  manifest,
  parseStremioId,
  resolveTmdbId,
  extractDirectStreams,
  handleStreamRequest,
};
