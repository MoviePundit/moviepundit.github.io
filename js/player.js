/* ==========================================================================
   MoviePundit — Multi-Server Embed Player & TV Episode Controller
   ========================================================================== */

(function () {
  'use strict';

  const state = {
    type: 'movie',
    id: null,
    season: 1,
    episode: 1,
    providerId: null,
    details: null,
    seasonData: null,
    currentUrl: '',
    loaderTimer: null,
  };

  function el(id) {
    return document.getElementById(id);
  }

  function getEnabledProviders() {
    const settings = window.MPConfig.getSettings();
    const enabled = settings.providers.filter((p) => p.enabled);
    return enabled.length ? enabled : window.MPConfig.DEFAULT_PROVIDERS;
  }

  function getActiveProvider() {
    const providers = getEnabledProviders();
    const found = providers.find((p) => p.id === state.providerId);
    if (found) return found;
    let picked = '';
    try {
      picked = sessionStorage.getItem('mp_selected_provider') || '';
      if (picked) sessionStorage.removeItem('mp_selected_provider');
    } catch {}
    if (picked) {
      const pickedProvider = providers.find((p) => p.id === picked);
      if (pickedProvider) return pickedProvider;
    }
    const settings = window.MPConfig.getSettings();
    return providers.find((p) => p.id === settings.defaultProviderId) || providers[0];
  }

  function getSavedStartAt(type, id, season, episode) {
    const history = window.MPConfig.getHistory();
    const item = history.find((h) => String(h.id) === String(id) && h.media_type === type);
    if (!item) return 0;
    if (type === 'tv' && (Number(item.season) !== Number(season) || Number(item.episode) !== Number(episode))) {
      return 0;
    }
    return item.progressSeconds && item.durationSeconds && item.progressSeconds / item.durationSeconds < 0.94
      ? item.progressSeconds
      : 0;
  }

  function renderServerChips() {
    const wrap = el('serverChips');
    const providers = getEnabledProviders();
    const active = getActiveProvider();
    state.providerId = active.id;

    wrap.innerHTML = providers
      .map(
        (p) => `
        <button
          type="button"
          class="server-chip ${p.id === active.id ? 'active' : ''}"
          data-provider-id="${p.id}"
          role="tab"
          aria-selected="${p.id === active.id}"
          title="${window.MPApi.escapeHtml(p.description)}"
        >
          <span>${window.MPApi.escapeHtml(p.name)}</span>
          ${p.tag ? `<span class="server-chip-tag">${window.MPApi.escapeHtml(p.tag)}</span>` : ''}
        </button>`
      )
      .join('');

    el('serverCurrentNote').textContent = `· ${active.name} (${active.baseUrl.replace(/^https?:\/\//, '')})`;

    wrap.querySelectorAll('.server-chip').forEach((btn) => {
      btn.addEventListener('click', () => {
        const nextId = btn.dataset.providerId;
        if (nextId === state.providerId) return;
        state.providerId = nextId;
        state.triedProviders = new Set();
        renderServerChips();
        loadEmbed();
      });
    });
  }

  const AD_SHIELD_SANDBOX = 'allow-scripts allow-same-origin allow-forms allow-presentation allow-encrypted-media';

  function syncAdShieldBtn() {
    const btn = el('adShieldToggleBtn');
    if (!btn) return;
    const enabled = window.MPConfig.getSettings().adShieldEnabled;
    btn.textContent = enabled ? '🛡 Ad-Shield: ON' : '🛡 Ad-Shield: OFF';
    btn.style.color = enabled ? 'var(--green)' : 'var(--ink-secondary)';
    btn.setAttribute('aria-pressed', String(enabled));
  }

  function applyAdShield(iframe) {
    const enabled = window.MPConfig.getSettings().adShieldEnabled;
    if (enabled) {
      iframe.setAttribute('sandbox', AD_SHIELD_SANDBOX);
    } else {
      iframe.removeAttribute('sandbox');
    }
    syncAdShieldBtn();
  }

  function loadEmbed() {
    const provider = getActiveProvider();
    const startAt = getSavedStartAt(state.type, state.id, state.season, state.episode);
    const url = window.MPConfig.buildEmbedUrl(provider, {
      type: state.type,
      id: state.id,
      season: state.season,
      episode: state.episode,
      startAt,
    });
    state.currentUrl = url;

    const loader = el('playerLoader');
    const loaderText = el('playerLoaderText');
    const iframe = el('playerIframe');

    // Apply sandbox before navigation so browser enforces popup/redirect blocking immediately
    applyAdShield(iframe);

    if (!state.triedProviders) state.triedProviders = new Set();
    state.triedProviders.add(provider.id);

    loaderText.textContent = `Connecting to ${provider.name}…`;
    loader.classList.remove('hidden');

    clearTimeout(state.loaderTimer);
    iframe.onload = () => {
      loader.classList.add('hidden');
      clearTimeout(state.loaderTimer);
    };
    iframe.onerror = () => {
      loader.classList.add('hidden');
      clearTimeout(state.loaderTimer);
      autoNextServer(`${provider.name} failed to load`);
    };
    // Safety fallback so cross-origin embeds never stay hidden behind spinner
    state.loaderTimer = setTimeout(() => {
      loader.classList.add('hidden');
    }, 5500);

    iframe.src = url;
    recordHistoryEntry();
  }

  function autoNextServer(reason) {
    const providers = getEnabledProviders();
    if (!state.triedProviders) state.triedProviders = new Set();
    state.triedProviders.add(state.providerId);
    const next = providers.find((p) => !state.triedProviders.has(p.id));
    if (next) {
      window.MPApp.toast(`${reason} — trying ${next.name}…`);
      state.providerId = next.id;
      renderServerChips();
      loadEmbed();
    } else {
      window.MPApp.toast('All servers failed — try Reload or another title');
    }
  }

  function recordHistoryEntry(extra = {}) {
    if (!state.details) return;
    window.MPConfig.upsertHistory({
      id: state.details.id,
      media_type: state.type,
      title: window.MPApi.getTitle(state.details),
      poster_path: state.details.poster_path || '',
      backdrop_path: state.details.backdrop_path || '',
      release_date: state.details.release_date || state.details.first_air_date || '',
      vote_average: state.details.vote_average || 0,
      season: state.type === 'tv' ? Number(state.season) : undefined,
      episode: state.type === 'tv' ? Number(state.episode) : undefined,
      ...extra,
    });
  }

  function updateWatchHeader() {
    const d = state.details;
    const title = d ? window.MPApi.getTitle(d) : 'Loading…';
    el('watchTitle').textContent = title;

    if (state.type === 'tv') {
      const ep = state.seasonData?.episodes?.find((e) => Number(e.episode_number) === Number(state.episode));
      const epLabel = ep?.name ? ` — ${ep.name}` : '';
      el('watchSubtitle').textContent = `Season ${state.season} · Episode ${state.episode}${epLabel}`;
    } else if (d) {
      const parts = [
        window.MPApi.getYear(d),
        window.MPApi.formatRuntime(d.runtime),
        d.vote_average ? `★ ${d.vote_average.toFixed(1)}` : '',
      ].filter(Boolean);
      el('watchSubtitle').textContent = parts.join(' · ');
    }

    syncWatchlistBtn();
  }

  function syncWatchlistBtn() {
    const btn = el('watchWatchlistBtn');
    const saved = window.MPConfig.isInWatchlist(state.id, state.type);
    btn.classList.toggle('btn-saved', saved);
    btn.querySelector('span').textContent = saved ? 'Saved' : 'Save';
    const svg = btn.querySelector('svg');
    if (svg) svg.setAttribute('fill', saved ? 'currentColor' : 'none');
  }

  function renderWatchMeta() {
    const d = state.details;
    if (!d) return;
    const poster = window.MPApi.imageUrl(d.poster_path, 'w342');
    const year = window.MPApi.getYear(d);
    const genres = (d.genres || [])
      .map((g) => `<span class="genre-tag">${window.MPApi.escapeHtml(g.name)}</span>`)
      .join('');
    const similar = (d.similar?.results || []).slice(0, 12);

    el('watchMetaSection').innerHTML = `
      <div class="watch-info-card">
        ${
          poster
            ? `<img src="${poster}" alt="${window.MPApi.escapeHtml(window.MPApi.getTitle(d))}" class="watch-info-poster">`
            : `<div class="watch-info-poster card-no-poster">${window.MPApi.escapeHtml(window.MPApi.getTitle(d))}</div>`
        }
        <div class="watch-info-content">
          <h2>${window.MPApi.escapeHtml(window.MPApi.getTitle(d))}</h2>
          <div class="watch-info-meta">
            ${d.vote_average ? `<span class="hero-rating">★ ${d.vote_average.toFixed(1)}</span>` : ''}
            ${year ? `<span>${year}</span>` : ''}
            ${state.type === 'movie' && d.runtime ? `<span>${window.MPApi.formatRuntime(d.runtime)}</span>` : ''}
            ${state.type === 'tv' && d.number_of_seasons ? `<span>${d.number_of_seasons} Seasons</span>` : ''}
            ${genres}
          </div>
          <p class="watch-info-overview">${window.MPApi.escapeHtml(d.overview || 'No synopsis available.')}</p>
          <button class="btn btn-secondary btn-sm" id="watchMoreDetailsBtn" type="button">Cast &amp; Trailer</button>
        </div>
      </div>
      ${
        similar.length
          ? `
        <div class="shelf">
          <div class="shelf-header"><h2 class="shelf-title">More Like This</h2></div>
          <div class="carousel-wrap">
            <div class="carousel-track" id="watchSimilarTrack"></div>
          </div>
        </div>`
          : ''
      }
    `;

    el('watchMoreDetailsBtn')?.addEventListener('click', () => {
      window.MPApp.openDetailModal(state.type, state.id);
    });

    if (similar.length && window.MPApp?.renderCardInto) {
      const track = el('watchSimilarTrack');
      similar.forEach((item) => {
        track.appendChild(window.MPApp.createMediaCard({ ...item, media_type: state.type }));
      });
    }
  }

  async function loadSeason(seasonNumber) {
    state.season = Number(seasonNumber);
    const panel = el('tvEpisodesPanel');
    const grid = el('watchEpisodesGrid');
    grid.innerHTML = `<div style="color:var(--ink-muted);padding:12px;">Loading episodes…</div>`;

    try {
      const data = await window.MPApi.getSeason(state.id, state.season);
      state.seasonData = data;
      const episodes = data.episodes || [];
      el('episodeCountLabel').textContent = `${episodes.length} episodes`;

      grid.innerHTML = episodes
        .map((ep) => {
          const thumb = window.MPApi.imageUrl(ep.still_path, 'w300');
          const active = Number(ep.episode_number) === Number(state.episode);
          return `
            <button type="button" class="episode-card ${active ? 'active' : ''}" data-ep="${ep.episode_number}">
              <div class="episode-thumb-wrap">
                ${
                  thumb
                    ? `<img src="${thumb}" alt="" class="episode-thumb" loading="lazy">`
                    : `<div class="card-no-poster">Episode ${ep.episode_number}</div>`
                }
                <span class="episode-badge">E${ep.episode_number}${ep.runtime ? ` · ${ep.runtime}m` : ''}</span>
              </div>
              <div class="episode-body">
                <p class="episode-name">${window.MPApi.escapeHtml(ep.name || `Episode ${ep.episode_number}`)}</p>
                <p class="episode-overview">${window.MPApi.escapeHtml(ep.overview || 'No episode description available.')}</p>
              </div>
            </button>`;
        })
        .join('');

      grid.querySelectorAll('.episode-card').forEach((card) => {
        card.addEventListener('click', () => {
          const epNum = Number(card.dataset.ep);
          window.location.hash = `#/watch/tv/${state.id}/${state.season}/${epNum}`;
        });
      });

      panel.hidden = false;
      updateWatchHeader();
      updateEpisodeNavButtons();
    } catch {
      grid.innerHTML = `<div style="color:var(--ink-muted);padding:12px;">Could not load episodes for Season ${state.season}.</div>`;
    }
  }

  function updateEpisodeNavButtons() {
    const episodes = state.seasonData?.episodes || [];
    const maxEp = episodes.length ? Math.max(...episodes.map((e) => e.episode_number)) : 1;
    el('prevEpisodeBtn').disabled = state.episode <= 1;
    el('nextEpisodeBtn').disabled = state.episode >= maxEp;
  }

  async function open({ type, id, season = 1, episode = 1 }) {
    const sameMedia = state.type === type && String(state.id) === String(id);
    const sameSeason = sameMedia && Number(state.season) === Number(season);

    state.type = type;
    state.id = id;
    state.season = Number(season) || 1;
    state.episode = Number(episode) || 1;

    if (!sameMedia) {
      state.providerId = window.MPConfig.getSettings().defaultProviderId;
      state.details = null;
      state.seasonData = null;
      el('tvEpisodesPanel').hidden = true;
      el('watchMetaSection').innerHTML = '';
    }

    renderServerChips();
    loadEmbed();

    if (!sameMedia) {
      el('watchTitle').textContent = 'Loading…';
      el('watchSubtitle').textContent = '';
      try {
        state.details = await window.MPApi.getDetails(type, id);
        document.title = `${window.MPApi.getTitle(state.details)} — MoviePundit`;
        recordHistoryEntry();
        updateWatchHeader();
        renderWatchMeta();

        if (type === 'tv') {
          const seasons = (state.details.seasons || []).filter((s) => s.season_number > 0);
          const select = el('watchSeasonSelect');
          select.innerHTML = seasons
            .map((s) => `<option value="${s.season_number}" ${Number(s.season_number) === state.season ? 'selected' : ''}>${window.MPApi.escapeHtml(s.name || `Season ${s.season_number}`)}</option>`)
            .join('');
          await loadSeason(state.season);
        }
      } catch {
        el('watchTitle').textContent = 'Unable to load title details';
        el('watchSubtitle').textContent = 'Player is still ready — try switching servers if needed.';
      }
    } else if (type === 'tv') {
      el('watchSeasonSelect').value = String(state.season);
      if (!sameSeason) {
        await loadSeason(state.season);
      } else {
        el('watchEpisodesGrid')
          .querySelectorAll('.episode-card')
          .forEach((c) => c.classList.toggle('active', Number(c.dataset.ep) === state.episode));
        updateWatchHeader();
        updateEpisodeNavButtons();
      }
    }
  }

  function close() {
    clearTimeout(state.loaderTimer);
    el('playerIframe').src = 'about:blank';
    document.body.classList.remove('lights-off');
    el('lightsOverlay').hidden = true;
  }

  function nextServer() {
    const providers = getEnabledProviders();
    const idx = providers.findIndex((p) => p.id === state.providerId);
    const next = providers[(idx + 1) % providers.length];
    state.providerId = next.id;
    renderServerChips();
    loadEmbed();
    window.MPApp.toast(`Switched to ${next.name}`);
  }

  function bindEvents() {
    el('watchBackBtn').addEventListener('click', () => {
      if (window.history.length > 1) {
        window.history.back();
      } else {
        window.location.hash = '#/';
      }
    });

    syncAdShieldBtn();
    el('adShieldToggleBtn')?.addEventListener('click', () => {
      const next = !window.MPConfig.getSettings().adShieldEnabled;
      window.MPConfig.saveSettings({ adShieldEnabled: next });
      syncAdShieldBtn();
      loadEmbed();
      window.MPApp.toast(
        next
          ? 'Ad-Shield ON — popups & redirects blocked'
          : 'Ad-Shield OFF — sandbox disabled for this player'
      );
    });

    el('reloadPlayerBtn').addEventListener('click', () => {
      loadEmbed();
      window.MPApp.toast('Reloading stream…');
    });

    el('nextServerBtn').addEventListener('click', nextServer);

    el('copyEmbedBtn').addEventListener('click', async () => {
      if (!state.currentUrl) return;
      try {
        await navigator.clipboard.writeText(state.currentUrl);
        window.MPApp.toast('Embed URL copied');
      } catch {
        window.MPApp.toast('Copy failed — use Popout instead');
      }
    });

    el('openExternalBtn').addEventListener('click', () => {
      if (state.currentUrl) window.open(state.currentUrl, '_blank', 'noopener,noreferrer');
    });

    el('lightsToggleBtn').addEventListener('click', () => {
      const active = document.body.classList.toggle('lights-off');
      el('lightsOverlay').hidden = !active;
    });

    el('lightsOverlay').addEventListener('click', () => {
      document.body.classList.remove('lights-off');
      el('lightsOverlay').hidden = true;
    });

    el('watchWatchlistBtn').addEventListener('click', () => {
      if (!state.details) return;
      const saved = window.MPConfig.toggleWatchlist({ ...state.details, media_type: state.type });
      syncWatchlistBtn();
      window.MPApp.updateWatchlistBadge();
      window.MPApp.toast(saved ? 'Added to Watchlist' : 'Removed from Watchlist');
    });

    el('fullscreenPlayerBtn')?.addEventListener('click', async () => {
      const stage = el('playerStage');
      if (!stage) return;
      try {
        const fsEl = document.fullscreenElement || document.webkitFullscreenElement;
        if (fsEl) {
          if (document.exitFullscreen) await document.exitFullscreen();
          else if (document.webkitExitFullscreen) document.webkitExitFullscreen();
          try { screen.orientation?.unlock?.(); } catch {}
        } else {
          if (stage.requestFullscreen) await stage.requestFullscreen();
          else if (stage.webkitRequestFullscreen) stage.webkitRequestFullscreen();
          try { await screen.orientation?.lock?.('landscape'); } catch {}
        }
      } catch {
        // Fallback: iOS Safari ignores programmatic fullscreen/lock on containers
        window.MPApp.toast('Rotate your phone sideways for full landscape video');
      }
    });

    el('watchSeasonSelect').addEventListener('change', (e) => {
      const nextSeason = Number(e.target.value);
      window.location.hash = `#/watch/tv/${state.id}/${nextSeason}/1`;
    });

    el('prevEpisodeBtn').addEventListener('click', () => {
      if (state.episode > 1) {
        window.location.hash = `#/watch/tv/${state.id}/${state.season}/${state.episode - 1}`;
      }
    });

    el('nextEpisodeBtn').addEventListener('click', () => {
      window.location.hash = `#/watch/tv/${state.id}/${state.season}/${state.episode + 1}`;
    });

    // VidLink postMessage Continue Watching & progress sync
    window.addEventListener('message', (event) => {
      const vidlinkBase = window.MPConfig.getSettings().providers.find((p) => p.id === 'vidlink')?.baseUrl || 'https://vidlink.pro';
      if (!event.origin || (!event.origin.includes('vidlink.pro') && event.origin !== vidlinkBase)) {
        return;
      }
      const payload = event.data;
      if (!payload) return;

      if (payload.type === 'MEDIA_DATA' && payload.data) {
        localStorage.setItem(window.MPConfig.STORAGE_KEYS.vidlinkProgress, JSON.stringify(payload.data));
        const item = payload.data[String(state.id)];
        if (item && state.details) {
          recordHistoryEntry({
            progressSeconds: item.progress?.watched || 0,
            durationSeconds: item.progress?.duration || 0,
            season: item.last_season_watched ? Number(item.last_season_watched) : state.season,
            episode: item.last_episode_watched ? Number(item.last_episode_watched) : state.episode,
          });
        }
      }

      if (payload.type === 'PLAYER_EVENT' && payload.data && state.details) {
        const { currentTime, duration } = payload.data;
        if (duration > 0) {
          recordHistoryEntry({
            progressSeconds: currentTime || 0,
            durationSeconds: duration,
          });
        }
      }
    });
  }

  window.MPPlayer = {
    open,
    close,
    bindEvents,
    refreshProviders: () => {
      if (state.id) renderServerChips();
    },
  };
})();
