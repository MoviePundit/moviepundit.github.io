'use strict';

/**
 * MoviePundit Stremio Addon Core (Zero external npm dependencies)
 * Native-play only: extracts directly playable HLS/MP4/DASH stream URLs
 * (plus optional custom extractor endpoint via STREAM_EXTRACTOR_URL).
 * Never emits externalUrl browser links.
 */

const DEFAULT_TMDB_KEY = '6bfb8e2d2933cc9cc5586ad5d076f34d';
const USER_AGENT =
  'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36';

const TMDB_BASES = [
  'https://api.themoviedb.org/3',
  'https://api.tmdb.org/3',
  'https://moviepundit.netlify.app/api/tmdb',
];

const manifest = {
  id: 'com.moviepundit.stremio',
  version: '1.1.0',
  name: 'MoviePundit',
  description:
    'Native Stremio playback only — extracts direct HLS/MP4/DASH streams (with optional STREAM_EXTRACTOR_URL support).',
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

async function fetchWithTimeout(url, options = {}, timeoutMs = 4500) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    return await fetch(url, { ...options, signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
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

async function resolveTmdbId(type, parsed, tmdbKey) {
  if (parsed.tmdbId) return parsed.tmdbId;
  if (!parsed.imdbId || !parsed.imdbId.startsWith('tt')) return null;

  const cacheKey = `${type}:${parsed.imdbId}`;
  const hit = imdbCache.get(cacheKey);
  if (hit && Date.now() - hit.ts < IMDB_CACHE_TTL_MS) {
    return hit.tmdbId;
  }

  const key = tmdbKey || DEFAULT_TMDB_KEY;
  for (const base of TMDB_BASES) {
    try {
      const url = `${base}/find/${encodeURIComponent(parsed.imdbId)}?api_key=${encodeURIComponent(key)}&external_source=imdb_id`;
      const res = await fetchWithTimeout(url, {}, 4500);
      if (!res.ok) continue;
      const ct = res.headers.get('content-type') || '';
      if (!ct.includes('application/json')) continue;
      const data = await res.json();
      const list = type === 'series' ? data.tv_results : data.movie_results;
      const match = (list && list[0]) || data.movie_results?.[0] || data.tv_results?.[0];
      if (match && match.id) {
        const tmdbId = String(match.id);
        imdbCache.set(cacheKey, { tmdbId, ts: Date.now() });
        return tmdbId;
      }
    } catch {
      // try next TMDB base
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
 * Best-effort Option 3 extraction:
 * 1) Optional custom extractor endpoint via env.STREAM_EXTRACTOR_URL
 *    (e.g. self-hosted residential/MediaFlow extractor returning { streams: [{ url, quality, source, headers }] })
 * 2) Lightweight HTML/JSON regex scan of public embed endpoints for exposed .m3u8/.mp4 links.
 */
async function extractDirectStreams(type, tmdbId, season, episode, env = {}) {
  const results = [];
  const tasks = [];

  if (env.STREAM_EXTRACTOR_URL) {
    tasks.push(
      (async () => {
        try {
          const base = env.STREAM_EXTRACTOR_URL.replace(/\/+$/, '');
          const qs = new URLSearchParams({
            type: type === 'series' ? 'tv' : 'movie',
            tmdbId,
            ...(season != null ? { season: String(season) } : {}),
            ...(episode != null ? { episode: String(episode) } : {}),
          });
          const res = await fetchWithTimeout(`${base}?${qs.toString()}`, {}, 6000);
          if (!res.ok) return;
          const data = await res.json();
          const list = Array.isArray(data?.streams) ? data.streams : [];
          for (const item of list) {
            const norm = normalizeDirectStream(item, item.source || 'Extractor');
            if (norm) results.push(norm);
          }
        } catch {
          // ignore extractor errors; fallback links remain
        }
      })()
    );
  }

  // Lightweight direct .m3u8/.mp4 probe on fast embed responses (skips obfuscated/decoy URLs)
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
        try {
          const res = await fetchWithTimeout(
            target.url,
            {
              headers: {
                'User-Agent': USER_AGENT,
                Referer: target.referer,
                Origin: target.referer.replace(/\/$/, ''),
              },
            },
            3800
          );
          if (!res.ok) return;
          const text = await res.text();
          if (!text || text.length > 262144) return;
          const matches = text.match(/https?:\/\/[^"'\\\s<>]+?\.(?:m3u8|mp4|mpd)(?:\?[^"'\\\s<>]*)?/gi) || [];
          const seen = new Set();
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
            if (norm) results.push(norm);
          }
        } catch {
          // silently skip blocked/unreachable targets
        }
      })()
    );
  }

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

async function handleStreamRequest(type, rawId, env = {}) {
  if (type !== 'movie' && type !== 'series') {
    return { streams: [] };
  }
  const parsed = parseStremioId(rawId);
  const tmdbId = await resolveTmdbId(type, parsed, env.TMDB_API_KEY);
  if (!tmdbId) {
    return { streams: [] };
  }

  const direct = await extractDirectStreams(type, tmdbId, parsed.season, parsed.episode, env);
  return { streams: direct };
}

module.exports = {
  manifest,
  parseStremioId,
  resolveTmdbId,
  extractDirectStreams,
  handleStreamRequest,
};
