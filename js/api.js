/* ==========================================================================
   MoviePundit — TMDB API Client with In-Memory Cache
   ========================================================================== */

(function () {
  'use strict';

  const cache = new Map();
  const CACHE_TTL_MS = 5 * 60 * 1000;

  async function request(endpoint, params = {}) {
    const { tmdbApiKey } = window.MPConfig.getSettings();
    const url = new URL(`${window.MPConfig.TMDB_BASE_URL}${endpoint}`);
    url.searchParams.set('api_key', tmdbApiKey);
    url.searchParams.set('language', 'en-US');

    Object.entries(params).forEach(([key, value]) => {
      if (value !== undefined && value !== null && value !== '') {
        url.searchParams.set(key, String(value));
      }
    });

    const cacheKey = url.toString();
    const cached = cache.get(cacheKey);
    if (cached && Date.now() - cached.time < CACHE_TTL_MS) {
      return cached.data;
    }

    const res = await fetch(cacheKey);
    if (!res.ok) {
      throw new Error(`TMDB request failed (${res.status})`);
    }
    const data = await res.json();
    cache.set(cacheKey, { time: Date.now(), data });
    return data;
  }

  function clearCache() {
    cache.clear();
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
    discoverMovies: ({ page = 1, genre = '', sort = 'popularity.desc', language = '' } = {}) =>
      request('/discover/movie', {
        page,
        with_genres: genre,
        sort_by: sort,
        with_original_language: language,
        'vote_count.gte': sort === 'vote_average.desc' ? 250 : undefined,
      }),
    discoverTv: ({ page = 1, genre = '', sort = 'popularity.desc' } = {}) =>
      request('/discover/tv', {
        page,
        with_genres: genre,
        sort_by: sort,
        'vote_count.gte': sort === 'vote_average.desc' ? 150 : undefined,
      }),
    movieGenres: () => request('/genre/movie/list'),
    tvGenres: () => request('/genre/tv/list'),
    searchMulti: (query, page = 1) =>
      request('/search/multi', { query, page, include_adult: false }),
    getDetails: (type, id) =>
      request(`/${type}/${id}`, {
        append_to_response: 'credits,videos,similar,external_ids',
      }),
    getSeason: (tvId, seasonNumber) =>
      request(`/tv/${tvId}/season/${seasonNumber}`),
  };
})();
