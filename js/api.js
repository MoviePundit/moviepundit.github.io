/* ==========================================================================
   MoviePundit — TMDB API Client with Auto-Fallback & Proxy Support
   Tries: Custom Proxy -> Same-Origin Netlify Proxy -> api.themoviedb.org -> api.tmdb.org
   ========================================================================== */

(function () {
  'use strict';

  const cache = new Map();
  const CACHE_TTL_MS = 5 * 60 * 1000;
  let preferredBase = '';

  function getCandidateBases() {
    const { customTmdbBaseUrl } = window.MPConfig.getSettings();
    const list = [];

    if (preferredBase) list.push(preferredBase);
    if (customTmdbBaseUrl) list.push(customTmdbBaseUrl);

    // Same-origin Netlify edge proxy (bypasses ISP blocks in India)
    if (window.location.protocol === 'http:' || window.location.protocol === 'https:') {
      const host = window.location.hostname || '';
      const isLocal = host === 'localhost' || host === '127.0.0.1' || host.endsWith('.github.io');
      if (!isLocal) {
        list.push(`${window.location.origin}/api/tmdb`);
      }
    }

    list.push('https://api.themoviedb.org/3');
    list.push('https://api.tmdb.org/3');

    return [...new Set(list.map((b) => b.replace(/\/+$/, '')))];
  }

  async function fetchWithTimeout(urlStr, timeoutMs = 6500) {
    const ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    const timer = ctrl ? setTimeout(() => ctrl.abort(), timeoutMs) : null;
    try {
      return await fetch(urlStr, ctrl ? { signal: ctrl.signal } : undefined);
    } finally {
      if (timer) clearTimeout(timer);
    }
  }

  async function request(endpoint, params = {}) {
    const { tmdbApiKey } = window.MPConfig.getSettings();
    const cacheKey = `${tmdbApiKey}|${endpoint}|${JSON.stringify(params)}`;
    const cached = cache.get(cacheKey);
    if (cached && Date.now() - cached.time < CACHE_TTL_MS) {
      return cached.data;
    }

    const candidates = getCandidateBases();
    const errors = [];

    for (const base of candidates) {
      try {
        const url = new URL(`${base}${endpoint}`);
        url.searchParams.set('api_key', tmdbApiKey);
        url.searchParams.set('language', 'en-US');

        Object.entries(params).forEach(([key, value]) => {
          if (value !== undefined && value !== null && value !== '') {
            url.searchParams.set(key, String(value));
          }
        });

        const res = await fetchWithTimeout(url.toString(), 6500);
        const contentType = res.headers.get('content-type') || '';

        if (res.status === 401) {
          throw new Error('Invalid TMDB API key (HTTP 401). Please verify your v3 key in Settings.');
        }

        if (!res.ok) {
          errors.push(`${base} -> HTTP ${res.status}`);
          continue;
        }

        // Guard against SPA fallback returning index.html with 200 on non-Netlify hosts
        if (!contentType.includes('application/json')) {
          errors.push(`${base} -> non-JSON response`);
          continue;
        }

        const data = await res.json();
        preferredBase = base;
        cache.set(cacheKey, { time: Date.now(), data });
        return data;
      } catch (err) {
        if (err && String(err.message).includes('HTTP 401')) {
          throw err;
        }
        errors.push(`${base} -> ${err?.name === 'AbortError' ? 'timeout' : (err?.message || 'blocked')}`);
      }
    }

    throw new Error(
      `Could not reach TMDB (${errors.join(' | ')}). In India, ISPs like Jio/Airtel often block api.themoviedb.org — deploy via Netlify (built-in /api/tmdb proxy) or set a TMDB Proxy URL in Settings.`
    );
  }

  function clearCache() {
    cache.clear();
    preferredBase = '';
  }

  function imageUrl(path, size = 'w500') {
    if (!path) return '';
    return `${window.MPConfig.TMDB_IMG_BASE}/${size}${path}`;
  }

  function getTitle(item) {
    return item?.title || item?.name || 'Untitled';
  }

  function getYear(item) {
    const raw = item?.release_date || item?.first_air_date || '';
    return raw ? raw.slice(0, 4) : '';
  }

  function getMediaType(item, fallback = 'movie') {
    if (item?.media_type === 'movie' || item?.media_type === 'tv') {
      return item.media_type;
    }
    if (item?.first_air_date && !item?.release_date) return 'tv';
    if (item?.name && !item?.title) return 'tv';
    return fallback;
  }

  function formatRuntime(minutes) {
    if (!minutes || minutes <= 0) return '';
    const h = Math.floor(minutes / 60);
    const m = minutes % 60;
    return h > 0 ? `${h}h ${m}m` : `${m}m`;
  }

  function escapeHtml(value) {
    return String(value ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  window.MPApi = {
    clearCache,
    imageUrl,
    getTitle,
    getYear,
    getMediaType,
    formatRuntime,
    escapeHtml,
    trendingAll: (windowName = 'day') => request(`/trending/all/${windowName}`),
    trendingMovies: () => request('/trending/movie/week'),
    trendingTv: () => request('/trending/tv/week'),
    popularMovies: (page = 1) => request('/movie/popular', { page }),
    topRatedMovies: (page = 1) => request('/movie/top_rated', { page }),
    nowPlayingMovies: (page = 1) => request('/movie/now_playing', { page }),
    popularTv: (page = 1) => request('/tv/popular', { page }),
    topRatedTv: (page = 1) => request('/tv/top_rated', { page }),
    discoverMovies: ({
      page = 1,
      genre = '',
      sort = 'popularity.desc',
      language = '',
      originCountry = '',
      year = '',
      yearGte = '',
      yearLte = '',
      minRating = '',
      includeAdult = false,
    } = {}) => {
      const hasNarrowFilter = Boolean(language || originCountry || year || yearGte || yearLte || includeAdult);
      const minVotes =
        sort === 'vote_average.desc' ? (hasNarrowFilter ? 25 : 200) : (minRating ? 20 : undefined);
      return request('/discover/movie', {
        page,
        with_genres: genre,
        sort_by: sort,
        with_original_language: language,
        with_origin_country: originCountry,
        primary_release_year: year,
        'primary_release_date.gte': yearGte ? `${yearGte}-01-01` : '',
        'primary_release_date.lte': yearLte ? `${yearLte}-12-31` : '',
        'vote_average.gte': minRating,
        'vote_count.gte': minVotes,
        include_adult: includeAdult ? 'true' : 'false',
      });
    },
    discoverTv: ({
      page = 1,
      genre = '',
      sort = 'popularity.desc',
      language = '',
      originCountry = '',
      year = '',
      yearGte = '',
      yearLte = '',
      minRating = '',
      includeAdult = false,
    } = {}) => {
      const hasNarrowFilter = Boolean(language || originCountry || year || yearGte || yearLte || includeAdult);
      const minVotes =
        sort === 'vote_average.desc' ? (hasNarrowFilter ? 20 : 120) : (minRating ? 15 : undefined);
      return request('/discover/tv', {
        page,
        with_genres: genre,
        sort_by: sort,
        with_original_language: language,
        with_origin_country: originCountry,
        first_air_date_year: year,
        'first_air_date.gte': yearGte ? `${yearGte}-01-01` : '',
        'first_air_date.lte': yearLte ? `${yearLte}-12-31` : '',
        'vote_average.gte': minRating,
        'vote_count.gte': minVotes,
        include_adult: includeAdult ? 'true' : 'false',
      });
    },
    movieGenres: () => request('/genre/movie/list'),
    tvGenres: () => request('/genre/tv/list'),
    searchMulti: (query, page = 1, includeAdult = false) =>
      request('/search/multi', { query, page, include_adult: includeAdult ? 'true' : 'false' }),
    getDetails: (type, id) =>
      request(`/${type}/${id}`, {
        append_to_response: 'credits,videos,similar,external_ids',
      }),
    getSeason: (tvId, seasonNumber) =>
      request(`/tv/${tvId}/season/${seasonNumber}`),
  };
})();
