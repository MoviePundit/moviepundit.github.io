'use strict';

/**
 * MoviePundit Stremio Addon Core (Zero external npm dependencies)
 * Mixes:
 *  - Option 3 (Direct streams): Best-effort server-side extraction of playable HLS/MP4 URLs
 *    plus optional custom extractor endpoint (STREAM_EXTRACTOR_URL).
 *  - Option 2 (Fallback links): Guaranteed externalUrl entries opening MoviePundit Web Player
 *    and individual embed servers so playback never comes up empty.
 */

const DEFAULT_TMDB_KEY = '6bfb8e2d2933cc9cc5586ad5d076f34d';
const DEFAULT_WEB_BASE = 'https://moviepundit.netlify.app';
const USER_AGENT =
  'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36';

const TMDB_BASES = [
  'https://api.themoviedb.org/3',
  'https://api.tmdb.org/3',
  'https://moviepundit.netlify.app/api/tmdb',
];

const PROVIDERS = [
  {
    id: 'vidlink',
    name: 'VidLink',
    tag: 'HD',
    movie: (id) => `https://vidlink.pro/movie/${id}?primaryColor=e50914&autoplay=true`,
    series: (id, s, e) => `https://vidlink.pro/tv/${id}/${s}/${e}?primaryColor=e50914&autoplay=true&nextbutton=true`,
  },
  {
    id: 'vidsrc_sh',
    name: 'VidSrc SH',
    tag: 'HD',
    movie: (id) => `https://vidsrc.sh/embed/movie?tmdb=${id}`,
    series: (id, s, e) => `https://vidsrc.sh/embed/tv?tmdb=${id}&season=${s}&episode=${e}`,
  },
  {
    id: 'vidsrc_to',
    name: 'VidSrc TO',
    tag: 'HD',
    movie: (id) => `https://vidsrc.to/embed/movie/${id}`,
    series: (id, s, e) => `https://vidsrc.to/embed/tv/${id}/${s}/${e}`,
  },
  {
    id: 'autoembed',
    name: 'AutoEmbed',
    tag: 'Auto',
    movie: (id) => `https://autoembed.me/movie/tmdb/${id}`,
    series: (id, s, e) => `https://autoembed.me/tv/tmdb/${id}-${s}-${e}`,
  },
  {
    id: 'vidfast',
    name: 'VidFast',
    tag: 'Fast',
    movie: (id) => `https://vidfast.vc/movie/${id}`,
    series: (id, s, e) => `https://vidfast.vc/tv/${id}/${s}/${e}`,
  },
  {
    id: '2embed',
    name: '2Embed',
    tag: 'Alt',
    movie: (id) => `https://www.2embed.cc/embed/${id}`,
    series: (id, s, e) => `https://www.2embed.cc/embedtv/${id}&s=${s}&e=${e}`,
  },
];

const manifest = {
  id: 'com.moviepundit.stremio',
  version: '1.0.0',
  name: 'MoviePundit',
  description:
    'Best-effort direct HLS/MP4 stream resolution + MoviePundit multi-server fallback links (VidLink, VidSrc, AutoEmbed, VidFast, 2Embed).',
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

/**
 * Option 2 guaranteed fallback streams: open MoviePundit Web Player or each embed server directly.
 */
function buildFallbackStreams(type, tmdbId, season, episode, webBase) {
  const cleanWeb = (webBase || DEFAULT_WEB_BASE).replace(/\/+$/, '');
  const isSeries = type === 'series' && season != null && episode != null;
  const webUrl = isSeries
    ? `${cleanWeb}/#/watch/tv/${tmdbId}/${season}/${episode}`
    : `${cleanWeb}/#/watch/movie/${tmdbId}`;

  const streams = [
    {
      name: 'MoviePundit\nWeb Player',
      title: 'Open in MoviePundit (All Servers + Controls)',
      externalUrl: webUrl,
    },
  ];

  for (const p of PROVIDERS) {
    const embedUrl = isSeries ? p.series(tmdbId, season, episode) : p.movie(tmdbId);
    streams.push({
      name: `MoviePundit\n${p.name}`,
      title: `${p.name} · ${p.tag} (Open in Browser)`,
      externalUrl: embedUrl,
    });
  }

  return streams;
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
  const fallback = buildFallbackStreams(type, tmdbId, parsed.season, parsed.episode, env.WEB_PLAYER_URL);
  return { streams: [...direct, ...fallback] };
}

module.exports = {
  manifest,
  parseStremioId,
  resolveTmdbId,
  extractDirectStreams,
  buildFallbackStreams,
  handleStreamRequest,
};
