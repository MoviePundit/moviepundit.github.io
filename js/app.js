/* ==========================================================================
   MoviePundit — Main Application Controller
   Hash Routing · Hero Spotlight · Carousels · Catalog · Search · Settings
   ========================================================================== */

(function () {
  'use strict';

  const state = {
    heroItems: [],
    heroIndex: 0,
    heroTimer: null,
    homeLoaded: false,
    movies: {
      page: 1,
      genre: '',
      language: '',
      originCountry: '',
      year: '',
      minRating: '',
      includeAdult: false,
      preset: 'all',
      sort: 'popularity.desc',
      loaded: false,
    },
    tv: {
      page: 1,
      genre: '',
      language: '',
      originCountry: '',
      year: '',
      minRating: '',
      includeAdult: false,
      preset: 'all',
      sort: 'popularity.desc',
      loaded: false,
    },
    searchTimer: null,
    currentRoute: 'home',
  };

  const $ = (id) => document.getElementById(id);

  function toast(message) {
    const container = $('toastContainer');
    const node = document.createElement('div');
    node.className = 'toast';
    node.textContent = message;
    container.appendChild(node);
    setTimeout(() => {
      node.style.opacity = '0';
      node.style.transition = 'opacity 200ms ease';
      setTimeout(() => node.remove(), 220);
    }, 2600);
  }

  function updateWatchlistBadge() {
    const count = window.MPConfig.getWatchlist().length;
    const badge = $('watchlistCount');
    badge.textContent = String(count);
    badge.hidden = count === 0;
  }

  function getWatchHref(type, id, season = 1, episode = 1) {
    return type === 'tv'
      ? `#/watch/tv/${id}/${season}/${episode}`
      : `#/watch/movie/${id}`;
  }

  function createMediaCard(rawItem) {
    const type = window.MPApi.getMediaType(rawItem);
    const title = window.MPApi.getTitle(rawItem);
    const year = window.MPApi.getYear(rawItem);
    const poster = window.MPApi.imageUrl(rawItem.poster_path, 'w342');
    const rating = rawItem.vote_average ? rawItem.vote_average.toFixed(1) : '';
    const saved = window.MPConfig.isInWatchlist(rawItem.id, type);

    const card = document.createElement('article');
    card.className = 'media-card';
    card.tabIndex = 0;
    card.setAttribute('aria-label', `${title}${year ? ` (${year})` : ''}`);

    card.innerHTML = `
      <div class="card-poster-wrap">
        ${
          poster
            ? `<img src="${poster}" alt="${window.MPApi.escapeHtml(title)}" class="card-poster" loading="lazy">`
            : `<div class="card-no-poster">${window.MPApi.escapeHtml(title)}</div>`
        }
        ${rating && rating !== '0.0' ? `<span class="card-rating">★ ${rating}</span>` : ''}
        <button class="card-save-btn ${saved ? 'saved' : ''}" type="button" aria-label="${saved ? 'Remove from watchlist' : 'Add to watchlist'}" title="${saved ? 'Remove from Watchlist' : 'Add to Watchlist'}">
          <svg viewBox="0 0 24 24" width="14" height="14" fill="${saved ? 'currentColor' : 'none'}" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M19 21l-7-5-7 5V5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2z"></path>
          </svg>
        </button>
        <div class="card-overlay">
          <button class="card-play-btn" type="button" aria-label="Play ${window.MPApi.escapeHtml(title)}">
            <svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><polygon points="6 4 20 12 6 20 6 4"></polygon></svg>
          </button>
        </div>
      </div>
      <div class="card-info">
        <h3 class="card-title">${window.MPApi.escapeHtml(title)}</h3>
        <div class="card-meta">
          <span>${year || '—'}</span>
          <span>·</span>
          <span>${type === 'tv' ? 'Series' : 'Movie'}</span>
        </div>
      </div>
    `;

    const playBtn = card.querySelector('.card-play-btn');
    const saveBtn = card.querySelector('.card-save-btn');

    playBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      window.location.hash = getWatchHref(type, rawItem.id);
    });

    saveBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      const nowSaved = window.MPConfig.toggleWatchlist({ ...rawItem, media_type: type });
      saveBtn.classList.toggle('saved', nowSaved);
      saveBtn.querySelector('svg').setAttribute('fill', nowSaved ? 'currentColor' : 'none');
      updateWatchlistBadge();
      toast(nowSaved ? `Saved "${title}"` : `Removed "${title}"`);
      if (state.currentRoute === 'watchlist') renderWatchlistView();
    });

    card.addEventListener('click', () => openDetailModal(type, rawItem.id));
    card.addEventListener('keydown', (e) => {
      if (e.key === 'Enter' || e.key === ' ') {
        e.preventDefault();
        openDetailModal(type, rawItem.id);
      }
    });

    return card;
  }

  function createContinueCard(entry) {
    const thumb = window.MPApi.imageUrl(entry.backdrop_path || entry.poster_path, 'w500');
    const pct =
      entry.progressSeconds && entry.durationSeconds
        ? Math.min(100, Math.max(4, Math.round((entry.progressSeconds / entry.durationSeconds) * 100)))
        : 0;
    const sub =
      entry.media_type === 'tv'
        ? `S${entry.season || 1} · E${entry.episode || 1}`
        : entry.release_date?.slice(0, 4) || 'Movie';

    const card = document.createElement('article');
    card.className = 'continue-card';
    card.tabIndex = 0;

    card.innerHTML = `
      <div class="continue-thumb-wrap">
        ${
          thumb
            ? `<img src="${thumb}" alt="${window.MPApi.escapeHtml(entry.title)}" class="continue-thumb" loading="lazy">`
            : `<div class="card-no-poster">${window.MPApi.escapeHtml(entry.title)}</div>`
        }
        <div class="card-overlay">
          <div class="card-play-btn">
            <svg viewBox="0 0 24 24" width="18" height="18" fill="currentColor"><polygon points="6 4 20 12 6 20 6 4"></polygon></svg>
          </div>
        </div>
        <button class="continue-remove-btn" type="button" title="Remove from Continue Watching" aria-label="Remove">
          <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><line x1="18" y1="6" x2="6" y2="18"></line><line x1="6" y1="6" x2="18" y2="18"></line></svg>
        </button>
        ${pct > 0 ? `<div class="continue-progress-track"><div class="continue-progress-bar" style="width:${pct}%"></div></div>` : ''}
      </div>
      <div class="card-info">
        <h3 class="card-title">${window.MPApi.escapeHtml(entry.title)}</h3>
        <div class="card-meta">
          <span>${sub}</span>
          ${pct > 0 ? `<span>·</span><span>${pct}% watched</span>` : ''}
        </div>
      </div>
    `;

    card.querySelector('.continue-remove-btn').addEventListener('click', (e) => {
      e.stopPropagation();
      window.MPConfig.removeHistoryItem(entry.id, entry.media_type);
      renderContinueShelf();
    });

    card.addEventListener('click', () => {
      window.location.hash = getWatchHref(
        entry.media_type,
        entry.id,
        entry.season || 1,
        entry.episode || 1
      );
    });

    return card;
  }

  function createShelf(title, items, { viewAllHref = '', isContinue = false } = {}) {
    const section = document.createElement('section');
    section.className = 'shelf';
    section.innerHTML = `
      <div class="shelf-header">
        <h2 class="shelf-title">${window.MPApi.escapeHtml(title)}</h2>
        ${viewAllHref ? `<a href="${viewAllHref}" class="shelf-link">View all →</a>` : ''}
      </div>
      <div class="carousel-wrap">
        <button class="carousel-arrow prev" type="button" aria-label="Scroll left">
          <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="15 18 9 12 15 6"></polyline></svg>
        </button>
        <div class="carousel-track"></div>
        <button class="carousel-arrow next" type="button" aria-label="Scroll right">
          <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="9 18 15 12 9 6"></polyline></svg>
        </button>
      </div>
    `;

    const track = section.querySelector('.carousel-track');
    items.forEach((item) => {
      track.appendChild(isContinue ? createContinueCard(item) : createMediaCard(item));
    });

    section.querySelector('.carousel-arrow.prev').addEventListener('click', () => {
      track.scrollBy({ left: -Math.round(track.clientWidth * 0.8), behavior: 'smooth' });
    });
    section.querySelector('.carousel-arrow.next').addEventListener('click', () => {
      track.scrollBy({ left: Math.round(track.clientWidth * 0.8), behavior: 'smooth' });
    });

    return section;
  }

  function renderContinueShelf() {
    const existing = $('continueShelfWrap');
    const history = window.MPConfig.getHistory().slice(0, 12);
    if (!history.length) {
      if (existing) existing.remove();
      return;
    }
    const shelf = createShelf('Continue Watching', history, { isContinue: true });
    shelf.id = 'continueShelfWrap';
    const container = $('homeShelves');
    if (existing) {
      existing.replaceWith(shelf);
    } else {
      container.prepend(shelf);
    }
  }

  function renderHeroSlide(index) {
    if (!state.heroItems.length) return;
    state.heroIndex = index % state.heroItems.length;
    const item = state.heroItems[state.heroIndex];
    const type = window.MPApi.getMediaType(item);
    const title = window.MPApi.getTitle(item);
    const year = window.MPApi.getYear(item);
    const rating = item.vote_average ? item.vote_average.toFixed(1) : '';
    const backdrop = window.MPApi.imageUrl(item.backdrop_path, 'w1280');
    const saved = window.MPConfig.isInWatchlist(item.id, type);

    const backdropEl = $('heroBackdrop');
    backdropEl.style.backgroundImage = backdrop ? `url("${backdrop}")` : 'none';

    $('heroContent').innerHTML = `
      <div class="hero-inner">
        <div class="hero-eyebrow">
          <span class="hero-type">${type === 'tv' ? 'Series' : 'Movie'}</span>
          ${rating ? `<span class="hero-rating">★ ${rating}</span>` : ''}
          ${year ? `<span>${year}</span>` : ''}
        </div>
        <h1 class="hero-title">${window.MPApi.escapeHtml(title)}</h1>
        <p class="hero-overview">${window.MPApi.escapeHtml(item.overview || '')}</p>
        <div class="hero-actions">
          <a href="${getWatchHref(type, item.id)}" class="btn btn-primary">
            <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><polygon points="6 4 20 12 6 20 6 4"></polygon></svg>
            Watch Now
          </a>
          <button class="btn btn-secondary" type="button" id="heroDetailsBtn">More Info</button>
          <button class="btn btn-ghost ${saved ? 'btn-saved' : ''}" type="button" id="heroWatchlistBtn">
            ${saved ? '✓ In Watchlist' : '+ Watchlist'}
          </button>
        </div>
        <div class="hero-dots" role="tablist" aria-label="Featured titles">
          ${state.heroItems
            .map(
              (_, i) =>
                `<button type="button" class="hero-dot ${i === state.heroIndex ? 'active' : ''}" data-slide="${i}" aria-label="Featured title ${i + 1}"></button>`
            )
            .join('')}
        </div>
      </div>
    `;

    $('heroDetailsBtn').addEventListener('click', () => openDetailModal(type, item.id));
    $('heroWatchlistBtn').addEventListener('click', () => {
      const nowSaved = window.MPConfig.toggleWatchlist({ ...item, media_type: type });
      const btn = $('heroWatchlistBtn');
      btn.classList.toggle('btn-saved', nowSaved);
      btn.textContent = nowSaved ? '✓ In Watchlist' : '+ Watchlist';
      updateWatchlistBadge();
      toast(nowSaved ? `Saved "${title}"` : `Removed "${title}"`);
    });

    $('heroContent').querySelectorAll('.hero-dot').forEach((dot) => {
      dot.addEventListener('click', () => {
        renderHeroSlide(Number(dot.dataset.slide));
        startHeroRotation();
      });
    });
  }

  function startHeroRotation() {
    clearInterval(state.heroTimer);
    if (state.heroItems.length <= 1) return;
    state.heroTimer = setInterval(() => {
      if (state.currentRoute === 'home' && document.visibilityState === 'visible') {
        renderHeroSlide(state.heroIndex + 1);
      }
    }, 8000);
  }

  async function loadHome() {
    if (state.homeLoaded) {
      renderContinueShelf();
      return;
    }

    const shelvesEl = $('homeShelves');
    shelvesEl.innerHTML = `<div class="media-grid" style="margin-top:24px;">${'<div class="skeleton skeleton-card"></div>'.repeat(8)}</div>`;

    try {
      const [trending, moviesPopular, tvPopular, moviesTop, tvTop, indianMovies] = await Promise.all([
        window.MPApi.trendingAll('day'),
        window.MPApi.popularMovies(1),
        window.MPApi.popularTv(1),
        window.MPApi.topRatedMovies(1),
        window.MPApi.topRatedTv(1),
        window.MPApi.discoverMovies({ language: 'hi', sort: 'popularity.desc' }),
      ]);

      state.heroItems = (trending.results || [])
        .filter((item) => item.backdrop_path && (item.media_type === 'movie' || item.media_type === 'tv'))
        .slice(0, 6);

      renderHeroSlide(0);
      startHeroRotation();

      shelvesEl.innerHTML = '';
      renderContinueShelf();

      const rows = [
        ['Trending Now', (trending.results || []).filter((i) => i.media_type !== 'person'), ''],
        ['Popular Movies', moviesPopular.results || [], '#/movies'],
        ['Popular TV Series', tvPopular.results || [], '#/tv'],
        ['Top Rated Films', moviesTop.results || [], '#/movies'],
        ['Critically Acclaimed Series', tvTop.results || [], '#/tv'],
        ['Popular Indian Cinema', indianMovies.results || [], '#/movies'],
      ];

      rows.forEach(([title, list, link]) => {
        if (list.length) shelvesEl.appendChild(createShelf(title, list, { viewAllHref: link }));
      });

      state.homeLoaded = true;
    } catch (err) {
      shelvesEl.innerHTML = `
        <div class="empty-state">
          <h2>Couldn't load catalog</h2>
          <p>${window.MPApi.escapeHtml(err.message)}. Check your connection or update your TMDB API key in Settings.</p>
          <button class="btn btn-primary" id="retryHomeBtn" type="button">Retry</button>
        </div>`;
      $('retryHomeBtn')?.addEventListener('click', () => {
        state.homeLoaded = false;
        loadHome();
      });
    }
  }

  async function initMoviesView() {
    if (!state.movies.loaded) {
      try {
        const { genres } = await window.MPApi.movieGenres();
        const select = $('movieGenreFilter');
        genres.forEach((g) => {
          const opt = document.createElement('option');
          opt.value = String(g.id);
          opt.textContent = g.name;
          select.appendChild(opt);
        });
      } catch {
        // non-fatal
      }
      state.movies.loaded = true;
      await fetchMovies(true);
    }
  }

  function parseYearFilter(raw) {
    if (!raw) return { year: '', yearGte: '', yearLte: '' };
    if (raw.includes('-')) {
      const [gte, lte] = raw.split('-');
      return { year: '', yearGte: gte || '', yearLte: lte || '' };
    }
    return { year: raw, yearGte: '', yearLte: '' };
  }

  function updateFilterBadge(kind) {
    const f = state[kind];
    const badge = $(kind === 'movies' ? 'movieFilterBadge' : 'tvFilterBadge');
    if (!badge) return;
    const parts = [];
    if (f.preset && f.preset !== 'all') parts.push(f.preset.toUpperCase());
    if (f.genre) parts.push('Genre');
    if (f.language) parts.push(f.language.toUpperCase());
    if (f.year) parts.push(f.year);
    if (f.minRating) parts.push(`★${f.minRating}+`);
    if (f.includeAdult) parts.push('18+');
    if (f.sort && f.sort !== 'popularity.desc') parts.push('Sorted');
    if (parts.length === 0) {
      badge.hidden = true;
      badge.textContent = '';
    } else {
      badge.hidden = false;
      badge.textContent = `${parts.length} active: ${parts.join(' · ')}`;
    }
  }

  function syncFilterUI(kind) {
    const f = state[kind];
    const prefix = kind === 'movies' ? 'movie' : 'tv';
    const genreEl = $(`${prefix}GenreFilter`);
    const langEl = $(`${prefix}LanguageFilter`);
    const yearEl = $(`${prefix}YearFilter`);
    const ratingEl = $(`${prefix}RatingFilter`);
    const sortEl = $(`${prefix}SortFilter`);
    if (genreEl) genreEl.value = f.genre;
    if (langEl) langEl.value = f.language;
    if (yearEl) yearEl.value = f.year;
    if (ratingEl) ratingEl.value = f.minRating;
    if (sortEl) sortEl.value = f.sort;

    const presetsWrap = $(`${prefix}Presets`);
    if (presetsWrap) {
      presetsWrap.querySelectorAll('.filter-pill').forEach((btn) => {
        const p = btn.dataset.preset;
        const active = p === 'adult' ? f.includeAdult : p === f.preset;
        btn.classList.toggle('is-active', active);
      });
    }
    updateFilterBadge(kind);
  }

  function applyPreset(kind, preset) {
    const f = state[kind];
    if (preset === 'adult') {
      f.includeAdult = !f.includeAdult;
      syncFilterUI(kind);
      if (kind === 'movies') fetchMovies(true);
      else fetchTv(true);
      return;
    }
    f.preset = preset;
    // Reset industry-specific fields while keeping user's year, rating, sort, and 18+ toggle
    f.language = '';
    f.originCountry = '';
    if (preset !== 'anime' && f.genre === '16') f.genre = '';
    switch (preset) {
      case 'bollywood':
        f.language = 'hi';
        f.originCountry = 'IN';
        break;
      case 'hollywood':
        f.language = 'en';
        f.originCountry = 'US';
        break;
      case 'indian':
        f.originCountry = 'IN';
        break;
      case 'korean':
        f.language = 'ko';
        break;
      case 'anime':
        f.language = 'ja';
        f.genre = '16';
        break;
      default:
        break;
    }
    syncFilterUI(kind);
    if (kind === 'movies') fetchMovies(true);
    else fetchTv(true);
  }

  function resetCatalogFilters(kind) {
    const f = state[kind];
    f.genre = '';
    f.language = '';
    f.originCountry = '';
    f.year = '';
    f.minRating = '';
    f.includeAdult = false;
    f.preset = 'all';
    f.sort = 'popularity.desc';
    syncFilterUI(kind);
    if (kind === 'movies') fetchMovies(true);
    else fetchTv(true);
  }

  async function fetchMovies(reset = false) {
    if (reset) {
      state.movies.page = 1;
      $('moviesGrid').innerHTML = '<div class="skeleton skeleton-card"></div>'.repeat(12);
    }
    updateFilterBadge('movies');
    try {
      const y = parseYearFilter(state.movies.year);
      const data = await window.MPApi.discoverMovies({
        page: state.movies.page,
        genre: state.movies.genre,
        language: state.movies.language,
        originCountry: state.movies.originCountry,
        year: y.year,
        yearGte: y.yearGte,
        yearLte: y.yearLte,
        minRating: state.movies.minRating,
        includeAdult: state.movies.includeAdult,
        sort: state.movies.sort,
      });
      const grid = $('moviesGrid');
      if (reset) grid.innerHTML = '';
      const results = data.results || [];
      if (reset && results.length === 0) {
        grid.innerHTML = '<div class="empty-state" style="grid-column:1/-1"><h2>No matching movies</h2><p>Try widening your year, rating, or language filter.</p></div>';
      } else {
        results.forEach((m) => grid.appendChild(createMediaCard({ ...m, media_type: 'movie' })));
      }
      $('moviesLoadMore').hidden = data.page >= Math.min(data.total_pages || 1, 20) || results.length === 0;
    } catch {
      toast('Failed to load movies');
    }
  }

  async function initTvView() {
    if (!state.tv.loaded) {
      try {
        const { genres } = await window.MPApi.tvGenres();
        const select = $('tvGenreFilter');
        genres.forEach((g) => {
          const opt = document.createElement('option');
          opt.value = String(g.id);
          opt.textContent = g.name;
          select.appendChild(opt);
        });
      } catch {
        // non-fatal
      }
      state.tv.loaded = true;
      await fetchTv(true);
    }
  }

  async function fetchTv(reset = false) {
    if (reset) {
      state.tv.page = 1;
      $('tvGrid').innerHTML = '<div class="skeleton skeleton-card"></div>'.repeat(12);
    }
    updateFilterBadge('tv');
    try {
      const y = parseYearFilter(state.tv.year);
      const data = await window.MPApi.discoverTv({
        page: state.tv.page,
        genre: state.tv.genre,
        language: state.tv.language,
        originCountry: state.tv.originCountry,
        year: y.year,
        yearGte: y.yearGte,
        yearLte: y.yearLte,
        minRating: state.tv.minRating,
        includeAdult: state.tv.includeAdult,
        sort: state.tv.sort,
      });
      const grid = $('tvGrid');
      if (reset) grid.innerHTML = '';
      const results = data.results || [];
      if (reset && results.length === 0) {
        grid.innerHTML = '<div class="empty-state" style="grid-column:1/-1"><h2>No matching TV shows</h2><p>Try widening your year, rating, or language filter.</p></div>';
      } else {
        results.forEach((s) => grid.appendChild(createMediaCard({ ...s, media_type: 'tv' })));
      }
      $('tvLoadMore').hidden = data.page >= Math.min(data.total_pages || 1, 20) || results.length === 0;
    } catch {
      toast('Failed to load TV shows');
    }
  }

  function renderWatchlistView() {
    const items = window.MPConfig.getWatchlist();
    const grid = $('watchlistGrid');
    const empty = $('watchlistEmpty');
    const clearBtn = $('clearWatchlistBtn');
    grid.innerHTML = '';
    clearBtn.hidden = items.length === 0;
    empty.hidden = items.length > 0;
    items.forEach((item) => grid.appendChild(createMediaCard(item)));
  }

  // Detail Page
  let activeDetailKey = '';

  function getDetailHref(type, id) {
    return `#/title/${type}/${id}`;
  }

  function openDetailModal(type, id) {
    window.location.hash = getDetailHref(type, id);
  }

  async function loadDetailPage(type, id) {
    const body = $('detailPageBody');
    if (!body) return;
    const reqKey = `${type}:${id}`;
    activeDetailKey = reqKey;

    body.innerHTML = `<div class="detail-page-loading"><div class="spinner"></div></div>`;

    try {
      const d = await window.MPApi.getDetails(type, id);
      if (activeDetailKey !== reqKey) return;

      const title = window.MPApi.getTitle(d);
      const year = window.MPApi.getYear(d);
      const backdrop = window.MPApi.imageUrl(d.backdrop_path, 'w1280');
      const saved = window.MPConfig.isInWatchlist(d.id, type);
      const trailer = (d.videos?.results || []).find(
        (v) => v.site === 'YouTube' && (v.type === 'Trailer' || v.type === 'Teaser')
      );
      const cast = (d.credits?.cast || []).slice(0, 12);
      const genres = (d.genres || [])
        .map((g) => `<span class="genre-tag">${window.MPApi.escapeHtml(g.name)}</span>`)
        .join('');
      const enabledProviders = window.MPConfig.getSettings().providers.filter((p) => p.enabled);

      document.title = `${title} — MoviePundit`;

      body.innerHTML = `
        <div class="detail-hero detail-page-hero" style="${backdrop ? `background-image:url('${backdrop}')` : ''}">
          <button class="btn btn-ghost btn-sm detail-back-btn" id="detailBackBtn" type="button">
            <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <line x1="19" y1="12" x2="5" y2="12"></line>
              <polyline points="12 19 5 12 12 5"></polyline>
            </svg>
            Back
          </button>
          <div class="detail-hero-inner">
            <h2>${window.MPApi.escapeHtml(title)}</h2>
            ${d.tagline ? `<p class="detail-tagline">"${window.MPApi.escapeHtml(d.tagline)}"</p>` : ''}
            <div class="hero-actions">
              <a href="${getWatchHref(type, d.id)}" class="btn btn-primary" id="detailPlayBtn">
                <svg viewBox="0 0 24 24" width="16" height="16" fill="currentColor"><polygon points="6 4 20 12 6 20 6 4"></polygon></svg>
                Watch Now
              </a>
              ${trailer ? `<button class="btn btn-secondary" type="button" id="detailTrailerBtn">Trailer</button>` : ''}
              <button class="btn btn-ghost ${saved ? 'btn-saved' : ''}" type="button" id="detailSaveBtn">
                ${saved ? '✓ In Watchlist' : '+ Watchlist'}
              </button>
            </div>
          </div>
        </div>
        <div class="detail-body detail-page-body">
          <div class="detail-main">
            <div class="detail-meta-row">
              ${d.vote_average ? `<span class="hero-rating">★ ${d.vote_average.toFixed(1)}</span>` : ''}
              ${year ? `<span>${year}</span>` : ''}
              ${type === 'movie' && d.runtime ? `<span>${window.MPApi.formatRuntime(d.runtime)}</span>` : ''}
              ${type === 'tv' && d.number_of_seasons ? `<span>${d.number_of_seasons} Seasons</span>` : ''}
              ${genres}
            </div>
            <p class="detail-overview">${window.MPApi.escapeHtml(d.overview || 'No synopsis available.')}</p>
            ${
              cast.length
                ? `
              <h3 class="detail-section-title">Top Cast</h3>
              <div class="cast-strip">
                ${cast
                  .map((c) => {
                    const avatar = window.MPApi.imageUrl(c.profile_path, 'w185');
                    return `
                      <div class="cast-item">
                        ${
                          avatar
                            ? `<img src="${avatar}" alt="" class="cast-avatar" loading="lazy">`
                            : `<div class="cast-avatar" style="display:flex;align-items:center;justify-content:center;color:var(--ink-muted);font-weight:700;">${window.MPApi.escapeHtml(c.name.slice(0, 1))}</div>`
                        }
                        <p class="cast-name">${window.MPApi.escapeHtml(c.name)}</p>
                        <p class="cast-role">${window.MPApi.escapeHtml(c.character || '')}</p>
                      </div>`;
                  })
                  .join('')}
              </div>`
                : ''
            }
          </div>

          <aside class="stremio-streams-panel" aria-label="Available Streams">
            <div class="stremio-streams-header">
              <span>Streams</span>
              <span>${enabledProviders.length} servers</span>
            </div>
            ${enabledProviders
              .map(
                (p) => `
              <a href="${getWatchHref(type, d.id)}" class="stremio-stream-item" data-provider-id="${p.id}">
                <div>
                  <div class="stremio-stream-name">MoviePundit · ${window.MPApi.escapeHtml(p.name)}</div>
                  <div class="stremio-stream-sub">${window.MPApi.escapeHtml(p.description || 'Tap to stream')}</div>
                </div>
                <span class="stremio-stream-tag">${window.MPApi.escapeHtml(p.tag || 'HD')}</span>
              </a>`
              )
              .join('')}
          </aside>
        </div>
      `;

      $('detailBackBtn')?.addEventListener('click', () => {
        if (window.history.length > 1) window.history.back();
        else window.location.hash = '#/';
      });

      body.querySelectorAll('.stremio-stream-item').forEach((link) => {
        link.addEventListener('click', () => {
          try {
            sessionStorage.setItem('mp_selected_provider', link.dataset.providerId || '');
          } catch {}
        });
      });

      $('detailSaveBtn')?.addEventListener('click', () => {
        const nowSaved = window.MPConfig.toggleWatchlist({ ...d, media_type: type });
        const btn = $('detailSaveBtn');
        btn.classList.toggle('btn-saved', nowSaved);
        btn.textContent = nowSaved ? '✓ In Watchlist' : '+ Watchlist';
        updateWatchlistBadge();
        toast(nowSaved ? `Saved "${title}"` : `Removed "${title}"`);
      });

      if (trailer) {
        $('detailTrailerBtn')?.addEventListener('click', () => openTrailerModal(title, trailer.key));
      }
    } catch {
      if (activeDetailKey !== reqKey) return;
      body.innerHTML = `<div class="empty-state" style="padding:120px 24px;"><h2>Could not load details</h2><p>Please try again in a moment.</p><a href="#/" class="btn btn-primary" style="margin-top:16px;">Back to Home</a></div>`;
    }
  }

  function openTrailerModal(title, youtubeKey) {
    $('trailerModalTitle').textContent = `${title} — Trailer`;
    $('trailerFrameWrap').innerHTML = `
      <iframe
        src="https://www.youtube.com/embed/${encodeURIComponent(youtubeKey)}?autoplay=1&rel=0"
        title="${window.MPApi.escapeHtml(title)} Trailer"
        allow="autoplay; fullscreen; encrypted-media; picture-in-picture"
        allowfullscreen
      ></iframe>`;
    $('trailerModal').hidden = false;
  }

  function closeTrailerModal() {
    $('trailerModal').hidden = true;
    $('trailerFrameWrap').innerHTML = '';
  }

  // Search Overlay
  function openSearchModal() {
    $('searchModal').hidden = false;
    document.body.style.overflow = 'hidden';
    setTimeout(() => $('searchInput').focus(), 40);
  }

  function closeSearchModal() {
    $('searchModal').hidden = true;
    document.body.style.overflow = '';
  }

  let lastSearchItems = [];
  let lastSearchQuery = '';
  let lastSearchSort = 'weighted';

  function computeMeanVote(items) {
    const rated = items.filter((i) => (i.vote_count || 0) > 0 && (i.vote_average || 0) > 0);
    if (rated.length < 5) return 6.7;
    const sum = rated.reduce((acc, i) => acc + i.vote_average, 0);
    return sum / rated.length;
  }

  // IMDb / Bayesian Weighted Rating: (v / (v + m)) * R + (m / (v + m)) * C
  function computeWeightedRating(item, meanC = 6.7, minVotesM = 250) {
    const v = Number(item?.vote_count) || 0;
    const R = Number(item?.vote_average) || 0;
    if (v <= 0) return meanC * 0.5;
    return (v / (v + minVotesM)) * R + (minVotesM / (v + minVotesM)) * meanC;
  }

  function formatVoteCount(count) {
    const n = Number(count) || 0;
    if (n >= 1000) return `${(n / 1000).toFixed(n >= 10000 ? 0 : 1)}k`;
    return String(n);
  }

  function sortSearchItems(items, mode) {
    const copy = items.slice();
    const meanC = computeMeanVote(copy);
    switch (mode) {
      case 'weighted':
        return copy.sort((a, b) => computeWeightedRating(b, meanC) - computeWeightedRating(a, meanC));
      case 'popularity':
        return copy.sort((a, b) => (b.popularity || 0) - (a.popularity || 0));
      case 'year_desc':
        return copy.sort((a, b) => (window.MPApi.getYear(b) || '0000').localeCompare(window.MPApi.getYear(a) || '0000'));
      case 'year_asc':
        return copy.sort((a, b) => (window.MPApi.getYear(a) || '9999').localeCompare(window.MPApi.getYear(b) || '9999'));
      case 'rating':
        return copy.sort((a, b) => (b.vote_average || 0) - (a.vote_average || 0));
      case 'relevance':
      default:
        return copy;
    }
  }

  function renderSearchResults() {
    const resultsEl = $('searchResults');
    const countEl = $('searchCountLabel');
    if (!lastSearchItems.length) {
      if (countEl) countEl.textContent = '';
      resultsEl.innerHTML = lastSearchQuery.length >= 2
        ? `<div class="search-placeholder">No results for "${window.MPApi.escapeHtml(lastSearchQuery)}".</div>`
        : `<div class="search-placeholder">Type at least 2 characters to search TMDB's catalog.</div>`;
      return;
    }

    const meanC = computeMeanVote(lastSearchItems);
    const sorted = sortSearchItems(lastSearchItems, lastSearchSort);
    if (countEl) {
      countEl.textContent = `${sorted.length} results` + (lastSearchSort === 'weighted' ? ` · Bayesian C=${meanC.toFixed(1)}, m=250` : '');
    }

    resultsEl.innerHTML = sorted
      .map((item) => {
        const poster = window.MPApi.imageUrl(item.poster_path, 'w154');
        const year = window.MPApi.getYear(item);
        const type = item.media_type;
        const title = window.MPApi.getTitle(item);
        const wr = computeWeightedRating(item, meanC);
        const votes = item.vote_count || 0;
        const ratingHtml = item.vote_average
          ? `<span class="hero-rating">· ★ ${item.vote_average.toFixed(1)}</span>`
          : '';
        const extraHtml =
          lastSearchSort === 'weighted' && votes > 0
            ? `<span title="Weighted Score: ${wr.toFixed(2)} (${votes} votes)">· WR ${wr.toFixed(1)} (${formatVoteCount(votes)})</span>`
            : votes > 0
              ? `<span>· ${formatVoteCount(votes)} votes</span>`
              : '';
        return `
          <button type="button" class="search-result-item" data-id="${item.id}" data-type="${type}">
            ${
              poster
                ? `<img src="${poster}" alt="" class="search-result-poster">`
                : `<div class="search-result-poster card-no-poster" style="font-size:0.65rem;padding:4px;">N/A</div>`
            }
            <div class="search-result-info">
              <p class="search-result-title">${window.MPApi.escapeHtml(title)}</p>
              <div class="search-result-meta">
                <span>${type === 'tv' ? 'TV Series' : 'Movie'}</span>
                ${year ? `<span>· ${year}</span>` : ''}
                ${ratingHtml}
                ${extraHtml}
              </div>
            </div>
          </button>`;
      })
      .join('');

    resultsEl.querySelectorAll('.search-result-item').forEach((btn) => {
      btn.addEventListener('click', () => {
        closeSearchModal();
        openDetailModal(btn.dataset.type, btn.dataset.id);
      });
    });
  }

  async function runSearch(query) {
    const resultsEl = $('searchResults');
    const trimmed = query.trim();
    lastSearchQuery = trimmed;
    if (trimmed.length < 2) {
      lastSearchItems = [];
      if ($('searchCountLabel')) $('searchCountLabel').textContent = '';
      resultsEl.innerHTML = `<div class="search-placeholder">Type at least 2 characters to search TMDB's catalog.</div>`;
      return;
    }

    resultsEl.innerHTML = `<div class="search-placeholder">Searching…</div>`;
    try {
      const data = await window.MPApi.searchMulti(trimmed);
      lastSearchItems = (data.results || []).filter((i) => i.media_type === 'movie' || i.media_type === 'tv');
      renderSearchResults();
    } catch {
      lastSearchItems = [];
      resultsEl.innerHTML = `<div class="search-placeholder">Search failed — check your API key or connection.</div>`;
    }
  }

  // Settings Modal
  function openSettingsModal() {
    const s = window.MPConfig.getSettings();
    const body = $('settingsBody');

    body.innerHTML = `
      <div class="settings-group">
        <h3>Interface Layout</h3>
        <p>Switch anytime between Classic cinema layout and Stremio-style board + stream list.</p>
        <select class="select-control" id="settingUiMode" style="width:100%;">
          <option value="classic" ${s.uiMode !== 'stremio' ? 'selected' : ''}>Classic UI (Cinema Red)</option>
          <option value="stremio" ${s.uiMode === 'stremio' ? 'selected' : ''}>Stremio-Style UI (Violet Sidebar + Stream List)</option>
        </select>
      </div>

      <div class="settings-group">
        <h3>Default Streaming Server</h3>
        <p>Used first when you open any movie or TV episode.</p>
        <select class="select-control" id="settingDefaultProvider" style="width:100%;">
          ${s.providers
            .map(
              (p) =>
                `<option value="${p.id}" ${p.id === s.defaultProviderId ? 'selected' : ''}>${window.MPApi.escapeHtml(p.name)} — ${window.MPApi.escapeHtml(p.baseUrl)}</option>`
            )
            .join('')}
        </select>
      </div>

      <div class="settings-group">
        <h3>Streaming Providers</h3>
        <p>Toggle servers on/off or update a provider's base domain if it ever migrates.</p>
        <div class="provider-settings-list">
          ${s.providers
            .map(
              (p) => `
              <div class="provider-setting-row" data-pid="${p.id}">
                <input type="checkbox" class="provider-enable" ${p.enabled ? 'checked' : ''} aria-label="Enable ${window.MPApi.escapeHtml(p.name)}">
                <span class="provider-setting-name">${window.MPApi.escapeHtml(p.name)}</span>
                <input type="url" class="text-input provider-url" value="${window.MPApi.escapeHtml(p.baseUrl)}" aria-label="${window.MPApi.escapeHtml(p.name)} base URL">
              </div>`
            )
            .join('')}
        </div>
      </div>

      <div class="settings-group">
        <h3>Custom TMDB API Key (Optional)</h3>
        <p>Leave blank to use the built-in MoviePundit TMDB v3 key.</p>
        <input type="text" class="text-input" id="settingTmdbKey" value="${window.MPApi.escapeHtml(s.customTmdbApiKey)}" placeholder="Enter your TMDB v3 API key…">
      </div>

      <div class="settings-group">
        <h3>TMDB API Proxy / Mirror URL (Optional)</h3>
        <p>On Netlify, <code>/api/tmdb</code> is auto-used to bypass ISP blocks (e.g. Jio/Airtel in India). Override only if you host your own proxy (e.g. <code>https://your-site.netlify.app/api/tmdb</code>).</p>
        <input type="url" class="text-input" id="settingTmdbBaseUrl" value="${window.MPApi.escapeHtml(s.customTmdbBaseUrl)}" placeholder="Auto (recommended)">
      </div>

      <div class="settings-footer">
        <div style="display:flex;gap:8px;flex-wrap:wrap;">
          <button class="btn btn-ghost btn-sm" id="resetSettingsBtn" type="button">Reset Defaults</button>
          <button class="btn btn-ghost btn-sm" id="clearHistoryBtn" type="button">Clear History</button>
        </div>
        <button class="btn btn-primary btn-sm" id="saveSettingsBtn" type="button">Save Changes</button>
      </div>
    `;

    $('settingsModal').hidden = false;
    document.body.style.overflow = 'hidden';

    $('saveSettingsBtn').addEventListener('click', () => {
      const overrides = {};
      body.querySelectorAll('.provider-setting-row').forEach((row) => {
        const pid = row.dataset.pid;
        overrides[pid] = {
          enabled: row.querySelector('.provider-enable').checked,
          baseUrl: row.querySelector('.provider-url').value.trim(),
        };
      });
      const anyEnabled = Object.values(overrides).some((v) => v.enabled);
      if (!anyEnabled) {
        toast('Keep at least one streaming server enabled.');
        return;
      }

      const selectedUiMode = $('settingUiMode')?.value === 'stremio' ? 'stremio' : 'classic';
      window.MPConfig.saveSettings({
        uiMode: selectedUiMode,
        defaultProviderId: $('settingDefaultProvider').value,
        tmdbApiKey: $('settingTmdbKey').value.trim(),
        tmdbBaseUrl: $('settingTmdbBaseUrl').value.trim(),
        providerOverrides: overrides,
      });
      if (window.__mpApplyUiMode) window.__mpApplyUiMode(selectedUiMode, false);
      window.MPApi.clearCache();
      window.MPPlayer.refreshProviders();
      state.homeLoaded = false;
      state.movies.loaded = false;
      state.tv.loaded = false;
      closeSettingsModal();
      handleRoute();
      toast('Settings saved — refreshing catalog…');
    });

    $('resetSettingsBtn').addEventListener('click', () => {
      window.MPConfig.resetSettings();
      if (window.__mpApplyUiMode) window.__mpApplyUiMode('classic', false);
      window.MPApi.clearCache();
      window.MPPlayer.refreshProviders();
      state.homeLoaded = false;
      state.movies.loaded = false;
      state.tv.loaded = false;
      closeSettingsModal();
      handleRoute();
      toast('Defaults restored');
    });

    $('clearHistoryBtn').addEventListener('click', () => {
      window.MPConfig.clearHistory();
      renderContinueShelf();
      toast('Watch history cleared');
    });
  }

  function closeSettingsModal() {
    $('settingsModal').hidden = true;
    document.body.style.overflow = '';
  }

  // Router
  function showView(name) {
    document.querySelectorAll('.view').forEach((v) => {
      v.hidden = v.dataset.view !== name;
    });
    document.querySelectorAll('[data-nav]').forEach((link) => {
      link.classList.toggle('active', link.dataset.nav === name);
    });
    $('siteHeader').classList.toggle('solid', name !== 'home');
    $('mobileNav').hidden = true;
    $('mobileMenuBtn').setAttribute('aria-expanded', 'false');
    state.currentRoute = name;
  }

  function handleRoute() {
    const hash = window.location.hash || '#/';
    const watchMatch = hash.match(/^#\/watch\/(movie|tv)\/(\d+)(?:\/(\d+)\/(\d+))?/);
    const detailMatch = hash.match(/^#\/title\/(movie|tv)\/(\d+)/);

    if (watchMatch) {
      const [, type, id, season, episode] = watchMatch;
      showView('watch');
      window.scrollTo({ top: 0, behavior: 'instant' });
      window.MPPlayer.open({ type, id, season: season || 1, episode: episode || 1 });
      return;
    }

    window.MPPlayer.close();

    if (detailMatch) {
      const [, type, id] = detailMatch;
      showView('detail');
      window.scrollTo({ top: 0, behavior: 'instant' });
      loadDetailPage(type, id);
      return;
    }

    if (hash.startsWith('#/movies')) {
      document.title = 'Movies — MoviePundit';
      showView('movies');
      window.scrollTo({ top: 0, behavior: 'instant' });
      initMoviesView();
    } else if (hash.startsWith('#/tv')) {
      document.title = 'TV Shows — MoviePundit';
      showView('tv');
      window.scrollTo({ top: 0, behavior: 'instant' });
      initTvView();
    } else if (hash.startsWith('#/watchlist')) {
      document.title = 'Watchlist — MoviePundit';
      showView('watchlist');
      window.scrollTo({ top: 0, behavior: 'instant' });
      renderWatchlistView();
    } else {
      document.title = 'MoviePundit — Watch Movies & TV Shows';
      showView('home');
      loadHome();
    }
  }

  function init() {
    updateWatchlistBadge();
    window.MPPlayer.bindEvents();

    // Header scroll elevation
    window.addEventListener('scroll', () => {
      $('siteHeader').classList.toggle('scrolled', window.scrollY > 36);
    }, { passive: true });

    // Mobile nav toggle
    $('mobileMenuBtn').addEventListener('click', () => {
      const nav = $('mobileNav');
      const next = !nav.hidden;
      nav.hidden = next;
      $('mobileMenuBtn').setAttribute('aria-expanded', String(!next));
    });

    // Search
    $('openSearchBtn').addEventListener('click', openSearchModal);
    $('closeSearchBtn').addEventListener('click', closeSearchModal);
    $('searchModal').addEventListener('click', (e) => {
      if (e.target === $('searchModal')) closeSearchModal();
    });
    $('searchInput').addEventListener('input', (e) => {
      clearTimeout(state.searchTimer);
      state.searchTimer = setTimeout(() => runSearch(e.target.value), 260);
    });
    $('searchSortSelect')?.addEventListener('change', (e) => {
      lastSearchSort = e.target.value;
      if (lastSearchItems.length) renderSearchResults();
    });

    // Trailer Modal
    $('closeTrailerBtn').addEventListener('click', closeTrailerModal);
    $('trailerModal').addEventListener('click', (e) => {
      if (e.target === $('trailerModal')) closeTrailerModal();
    });

    // Settings Modal
    $('openSettingsBtn').addEventListener('click', openSettingsModal);
    $('footerSettingsBtn').addEventListener('click', openSettingsModal);
    $('closeSettingsBtn').addEventListener('click', closeSettingsModal);
    $('settingsModal').addEventListener('click', (e) => {
      if (e.target === $('settingsModal')) closeSettingsModal();
    });

    // Catalog filters (Movies)
    $('moviePresets')?.addEventListener('click', (e) => {
      const btn = e.target.closest('.filter-pill');
      if (btn?.dataset?.preset) applyPreset('movies', btn.dataset.preset);
    });
    $('movieGenreFilter').addEventListener('change', (e) => {
      state.movies.genre = e.target.value;
      fetchMovies(true);
    });
    $('movieLanguageFilter').addEventListener('change', (e) => {
      state.movies.language = e.target.value;
      state.movies.originCountry = '';
      state.movies.preset = 'all';
      syncFilterUI('movies');
      fetchMovies(true);
    });
    $('movieYearFilter').addEventListener('change', (e) => {
      state.movies.year = e.target.value;
      fetchMovies(true);
    });
    $('movieRatingFilter').addEventListener('change', (e) => {
      state.movies.minRating = e.target.value;
      fetchMovies(true);
    });
    $('movieSortFilter').addEventListener('change', (e) => {
      state.movies.sort = e.target.value;
      fetchMovies(true);
    });
    $('movieResetFilters').addEventListener('click', () => resetCatalogFilters('movies'));
    $('moviesLoadMore').addEventListener('click', () => {
      state.movies.page += 1;
      fetchMovies(false);
    });

    // Catalog filters (TV)
    $('tvPresets')?.addEventListener('click', (e) => {
      const btn = e.target.closest('.filter-pill');
      if (btn?.dataset?.preset) applyPreset('tv', btn.dataset.preset);
    });
    $('tvGenreFilter').addEventListener('change', (e) => {
      state.tv.genre = e.target.value;
      fetchTv(true);
    });
    $('tvLanguageFilter').addEventListener('change', (e) => {
      state.tv.language = e.target.value;
      state.tv.originCountry = '';
      state.tv.preset = 'all';
      syncFilterUI('tv');
      fetchTv(true);
    });
    $('tvYearFilter').addEventListener('change', (e) => {
      state.tv.year = e.target.value;
      fetchTv(true);
    });
    $('tvRatingFilter').addEventListener('change', (e) => {
      state.tv.minRating = e.target.value;
      fetchTv(true);
    });
    $('tvSortFilter').addEventListener('change', (e) => {
      state.tv.sort = e.target.value;
      fetchTv(true);
    });
    $('tvResetFilters').addEventListener('click', () => resetCatalogFilters('tv'));
    $('tvLoadMore').addEventListener('click', () => {
      state.tv.page += 1;
      fetchTv(false);
    });

    $('clearWatchlistBtn').addEventListener('click', () => {
      window.MPConfig.clearWatchlist();
      updateWatchlistBadge();
      renderWatchlistView();
      toast('Watchlist cleared');
    });

    // Global keyboard shortcuts
    window.addEventListener('keydown', (e) => {
      if (e.key === 'Escape') {
        if (!$('trailerModal').hidden) closeTrailerModal();
        else if (!$('searchModal').hidden) closeSearchModal();
        else if (!$('settingsModal').hidden) closeSettingsModal();
      } else if (
        (e.key === '/' || ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k')) &&
        !['INPUT', 'TEXTAREA', 'SELECT'].includes(document.activeElement?.tagName)
      ) {
        e.preventDefault();
        openSearchModal();
      }
    });

    function applyUiMode(mode, showToast = false) {
      const isStremio = mode === 'stremio';
      document.body.classList.toggle('ui-stremio', isStremio);
      const btn = $('uiModeToggleBtn');
      const label = $('uiModeLabel');
      if (btn) btn.setAttribute('aria-pressed', String(isStremio));
      if (label) label.textContent = isStremio ? 'Classic UI' : 'Stremio UI';
      if (showToast) {
        toast(isStremio ? 'Switched to Stremio-style UI' : 'Switched to Classic UI');
      }
    }

    window.__mpApplyUiMode = applyUiMode;
    applyUiMode(window.MPConfig.getSettings().uiMode, false);

    $('uiModeToggleBtn')?.addEventListener('click', () => {
      const next = document.body.classList.contains('ui-stremio') ? 'classic' : 'stremio';
      window.MPConfig.saveSettings({ uiMode: next });
      applyUiMode(next, true);
    });
    $('railSearchBtn')?.addEventListener('click', openSearchModal);
    $('railSettingsBtn')?.addEventListener('click', openSettingsModal);

    initApkInstallBanner();
    if ('serviceWorker' in navigator && (location.protocol === 'https:' || location.hostname === 'localhost' || location.hostname === '127.0.0.1')) {
      navigator.serviceWorker.register('./sw.js').catch(() => {});
    }
    window.addEventListener('hashchange', handleRoute);
    handleRoute();
  }

  function detectAndroidDevice() {
    const ua = navigator.userAgent || '';
    const isTv =
      /Android\s*TV|GoogleTV|AFT[A-Z0-9]+|BRAVIA|MiBox|MiTV|SHIELD|SMART-TV|SmartTV|Tizen|Web0S|WebOS|HbbTV|NetCast|Roku|CrKey|Chromecast|\bTV\b/i.test(ua);
    if (isTv) return 'tv';

    const isAndroid = /Android/i.test(ua);
    const isMobile = /Mobile|Tablet|Phone/i.test(ua);
    if (isAndroid || (isMobile && /Linux/i.test(ua))) return 'phone';

    return null;
  }

  function initApkInstallBanner() {
    const banner = $('apkBanner');
    if (!banner) return;

    const DISMISS_KEY = 'mp_apk_banner_dismissed';
    try {
      if (localStorage.getItem(DISMISS_KEY) === '1') return;
    } catch {
      // ignore storage restrictions
    }

    const device = detectAndroidDevice();
    if (!device) return;

    const baseRelease = 'https://github.com/MoviePundit/moviepundit.github.io/releases/download/latest';
    const titleEl = $('apkBannerTitle');
    const subEl = $('apkBannerSubtitle');
    const ctaEl = $('apkBannerDownload');

    if (device === 'tv') {
      titleEl.textContent = 'Install MoviePundit TV App';
      subEl.textContent = 'Remote-friendly · Built-in ad & popup blocker';
      ctaEl.href = `${baseRelease}/MoviePundit-TV.apk`;
      ctaEl.textContent = 'Get TV APK';
    } else {
      titleEl.textContent = 'Install MoviePundit App';
      subEl.textContent = 'Faster playback · Built-in ad & popup blocker';
      ctaEl.href = `${baseRelease}/MoviePundit-Phone.apk`;
      ctaEl.textContent = 'Get APK';
    }

    banner.hidden = false;

    $('apkBannerClose')?.addEventListener('click', () => {
      banner.hidden = true;
      try {
        localStorage.setItem(DISMISS_KEY, '1');
      } catch {
        // ignore storage restrictions
      }
    });
  }

  window.MPApp = {
    toast,
    updateWatchlistBadge,
    openDetailModal,
    createMediaCard,
    renderCardInto: true,
  };

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
