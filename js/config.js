/* ==========================================================================
   MoviePundit — Configuration, Provider Registry & Local Storage State
   ========================================================================== */

(function () {
  'use strict';

  const STORAGE_KEYS = {
    settings: 'mp_settings_v1',
    watchlist: 'mp_watchlist_v1',
    history: 'mp_history_v1',
    vidlinkProgress: 'vidLinkProgress',
  };

  // Default TMDB v3 key (can be overridden in Settings)
  const DEFAULT_TMDB_API_KEY = '6bfb8e2d2933cc9cc5586ad5d076f34d';
  const TMDB_BASE_URL = 'https://api.themoviedb.org/3';
  const TMDB_ALT_BASE_URL = 'https://api.tmdb.org/3';
  const TMDB_IMG_BASE = 'https://image.tmdb.org/t/p';

  /**
   * Multi-provider embed registry.
   * Each template supports: {id}, {season}, {episode}, {startAt}
   * Providers can be toggled, reordered, or given custom base URLs in Settings.
   */
  const DEFAULT_PROVIDERS = [
    {
      id: 'vidlink',
      name: 'VidLink',
      tag: 'HD',
      description: 'Fast player with custom theme & progress tracking',
      enabled: true,
      baseUrl: 'https://vidlink.pro',
      movieUrl: '{base}/movie/{id}?primaryColor=e50914&secondaryColor=1a1a22&iconColor=f4f4f6&icons=vid&title=true&poster=true&autoplay=false',
      tvUrl: '{base}/tv/{id}/{season}/{episode}?primaryColor=e50914&secondaryColor=1a1a22&iconColor=f4f4f6&icons=vid&title=true&poster=true&autoplay=false&nextbutton=true',
    },
    {
      id: 'vidsrc_cc',
      name: 'VidSrc CC',
      tag: 'v2',
      description: 'Next-generation VidSrc v2 streaming player',
      enabled: true,
      baseUrl: 'https://vidsrc.cc',
      movieUrl: '{base}/v2/embed/movie/{id}?autoPlay=false',
      tvUrl: '{base}/v2/embed/tv/{id}/{season}/{episode}?autoPlay=false',
    },
    {
      id: 'vidsrc_to',
      name: 'VidSrc TO',
      tag: 'HD',
      description: 'Next-generation VidSrc.to multi-source player',
      enabled: true,
      baseUrl: 'https://vidsrc.to',
      movieUrl: '{base}/embed/movie/{id}',
      tvUrl: '{base}/embed/tv/{id}/{season}/{episode}',
    },
    {
      id: 'vidsrc_me',
      name: 'VidSrc ME',
      tag: 'Classic',
      description: 'VidSrc.me movie & TV streaming API',
      enabled: true,
      baseUrl: 'https://vidsrc.me',
      movieUrl: '{base}/embed/movie?tmdb={id}',
      tvUrl: '{base}/embed/tv?tmdb={id}&season={season}&episode={episode}',
    },
    {
      id: 'vidsrc_xyz',
      name: 'VidSrc XYZ',
      tag: 'Mirror',
      description: 'Alternate VidSrc mirror (editable in Settings)',
      enabled: true,
      baseUrl: 'https://vidsrc.xyz',
      movieUrl: '{base}/embed/movie/{id}',
      tvUrl: '{base}/embed/tv/{id}/{season}/{episode}',
    },
    {
      id: 'autoembed',
      name: 'AutoEmbed',
      tag: 'Auto',
      description: 'AutoEmbed next-generation streaming API',
      enabled: true,
      baseUrl: 'https://player.autoembed.cc',
      movieUrl: '{base}/embed/movie/{id}',
      tvUrl: '{base}/embed/tv/{id}/{season}/{episode}',
    },
    {
      id: 'embed_su',
      name: 'Embed.su',
      tag: 'Multi',
      description: 'Multi-host embed player with subtitles',
      enabled: true,
      baseUrl: 'https://embed.su',
      movieUrl: '{base}/embed/movie/{id}',
      tvUrl: '{base}/embed/tv/{id}/{season}/{episode}',
    },
    {
      id: '2embed',
      name: '2Embed',
      tag: 'Alt',
      description: 'Wide-catalog 2Embed movie & TV API',
      enabled: true,
      baseUrl: 'https://www.2embed.cc',
      movieUrl: '{base}/embed/{id}',
      tvUrl: '{base}/embedtv/{id}&s={season}&e={episode}',
    },
    {
      id: 'multiembed',
      name: 'MultiEmbed',
      tag: 'Backup',
      description: 'SuperEmbed / MultiEmbed aggregator fallback',
      enabled: true,
      baseUrl: 'https://multiembed.mov',
      movieUrl: '{base}/?video_id={id}&tmdb=1',
      tvUrl: '{base}/?video_id={id}&tmdb=1&s={season}&e={episode}',
    },
  ];

  function safeJsonParse(raw, fallback) {
    try {
      return raw ? JSON.parse(raw) : fallback;
    } catch {
      return fallback;
    }
  }

  function getSettings() {
    const saved = safeJsonParse(localStorage.getItem(STORAGE_KEYS.settings), {});
    const overrides = saved.providerOverrides || {};

    const providers = DEFAULT_PROVIDERS.map((p) => {
      const custom = overrides[p.id] || {};
      return {
        ...p,
        enabled: typeof custom.enabled === 'boolean' ? custom.enabled : p.enabled,
        baseUrl: (custom.baseUrl || p.baseUrl).replace(/\/+$/, ''),
      };
    });

    const enabledProviders = providers.filter((p) => p.enabled);
    const defaultProviderId =
      enabledProviders.some((p) => p.id === saved.defaultProviderId)
        ? saved.defaultProviderId
        : (enabledProviders[0]?.id || DEFAULT_PROVIDERS[0].id);

    return {
      tmdbApiKey: (saved.tmdbApiKey || '').trim() || DEFAULT_TMDB_API_KEY,
      customTmdbApiKey: (saved.tmdbApiKey || '').trim(),
      customTmdbBaseUrl: (saved.tmdbBaseUrl || '').trim().replace(/\/+$/, ''),
      defaultProviderId,
      providers,
    };
  }

  function saveSettings(partial) {
    const current = safeJsonParse(localStorage.getItem(STORAGE_KEYS.settings), {});
    const next = { ...current, ...partial };
    localStorage.setItem(STORAGE_KEYS.settings, JSON.stringify(next));
  }

  function resetSettings() {
    localStorage.removeItem(STORAGE_KEYS.settings);
  }

  function buildEmbedUrl(provider, { type, id, season = 1, episode = 1, startAt = 0 }) {
    const template = type === 'tv' ? provider.tvUrl : provider.movieUrl;
    let url = template
      .replace('{base}', provider.baseUrl.replace(/\/+$/, ''))
      .replace('{id}', encodeURIComponent(id))
      .replace('{season}', encodeURIComponent(season))
      .replace('{episode}', encodeURIComponent(episode));

    if (provider.id === 'vidlink' && startAt && startAt > 15) {
      url += `${url.includes('?') ? '&' : '?'}startAt=${Math.floor(startAt)}`;
    }
    return url;
  }

  // Watchlist helpers
  function getWatchlist() {
    return safeJsonParse(localStorage.getItem(STORAGE_KEYS.watchlist), []);
  }

  function isInWatchlist(id, type) {
    return getWatchlist().some((item) => String(item.id) === String(id) && item.media_type === type);
  }

  function toggleWatchlist(item) {
    const list = getWatchlist();
    const keyType = item.media_type || (item.first_air_date ? 'tv' : 'movie');
    const idx = list.findIndex(
      (entry) => String(entry.id) === String(item.id) && entry.media_type === keyType
    );

    if (idx >= 0) {
      list.splice(idx, 1);
      localStorage.setItem(STORAGE_KEYS.watchlist, JSON.stringify(list));
      return false;
    }

    list.unshift({
      id: item.id,
      media_type: keyType,
      title: item.title || item.name || 'Untitled',
      poster_path: item.poster_path || '',
      backdrop_path: item.backdrop_path || '',
      release_date: item.release_date || item.first_air_date || '',
      vote_average: item.vote_average || 0,
      addedAt: Date.now(),
    });

    localStorage.setItem(STORAGE_KEYS.watchlist, JSON.stringify(list.slice(0, 120)));
    return true;
  }

  function clearWatchlist() {
    localStorage.removeItem(STORAGE_KEYS.watchlist);
  }

  // Continue watching / history helpers
  function getHistory() {
    return safeJsonParse(localStorage.getItem(STORAGE_KEYS.history), []);
  }

  function upsertHistory(entry) {
    const list = getHistory();
    const idx = list.findIndex(
      (item) => String(item.id) === String(entry.id) && item.media_type === entry.media_type
    );
    const existing = idx >= 0 ? list[idx] : {};
    const merged = {
      ...existing,
      ...entry,
      updatedAt: Date.now(),
    };
    if (idx >= 0) list.splice(idx, 1);
    list.unshift(merged);
    localStorage.setItem(STORAGE_KEYS.history, JSON.stringify(list.slice(0, 40)));
    return merged;
  }

  function removeHistoryItem(id, type) {
    const next = getHistory().filter(
      (item) => !(String(item.id) === String(id) && item.media_type === type)
    );
    localStorage.setItem(STORAGE_KEYS.history, JSON.stringify(next));
  }

  function clearHistory() {
    localStorage.removeItem(STORAGE_KEYS.history);
    localStorage.removeItem(STORAGE_KEYS.vidlinkProgress);
  }

  window.MPConfig = {
    STORAGE_KEYS,
    TMDB_BASE_URL,
    TMDB_IMG_BASE,
    DEFAULT_TMDB_API_KEY,
    DEFAULT_PROVIDERS,
    getSettings,
    saveSettings,
    resetSettings,
    buildEmbedUrl,
    getWatchlist,
    isInWatchlist,
    toggleWatchlist,
    clearWatchlist,
    getHistory,
    upsertHistory,
    removeHistoryItem,
    clearHistory,
  };
})();
