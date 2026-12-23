async function waitForTauri() {
  for (let i = 0; i < 40; i++) {
    if (window.__TAURI__ && window.__TAURI__.core && window.__TAURI__.event) {
      return window.__TAURI__;
    }
    await new Promise((r) => setTimeout(r, 50));
  }
  throw new Error("Tauri runtime bridge (window.__TAURI__) failed to initialize.");
}

function showUiError(msg) {
  const alertEl = el("streamAlert");
  if (alertEl) {
    alertEl.style.display = "block";
    alertEl.textContent = msg;
  }
  const grid = el("stationGrid");
  if (grid && grid.children.length === 0) {
    grid.innerHTML = `<div class="empty-state">${escapeHtml(msg)}</div>`;
  }
}

let tauriInvoke = null;
let tauriListen = null;
const invoke = (cmd, args) => tauriInvoke(cmd, args);
const listen = (ev, cb) => tauriListen(ev, cb);

const PIN_SVG = `<svg class="pin-ico" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true"><path d="M8 1.5a4.5 4.5 0 0 0-4.5 4.5c0 3.25 4.5 8.5 4.5 8.5s4.5-5.25 4.5-8.5A4.5 4.5 0 0 0 8 1.5Zm0 6.2a1.7 1.7 0 1 1 0-3.4 1.7 1.7 0 0 1 0 3.4Z"/></svg>`;

const state = {
  appVersion: "",
  stations: [],
  exploreStations: [],
  favorites: new Set(),
  player: null,
  scope: "fav",
  query: "",
  sort: "default",
  updateInfo: null,
  updateInstalling: false,
};

const el = (id) => document.getElementById(id);

function locBadgeHtml(location) {
  return `${PIN_SVG}<span>${escapeHtml(location)}</span>`;
}

const ASIA_COUNTRIES = new Set(["SG", "MY", "CN", "HK", "TW", "JP", "KR"]);

function isTop40Station(s) {
  return Boolean(s.top40) || /\btop\s*40\b|\bchr\b/i.test(s.genre || "");
}

function scopedStations() {
  if (state.scope === "explore") return state.exploreStations;
  if (state.scope === "top40") return state.stations.filter(isTop40Station);
  if (state.scope === "sg") return state.stations.filter((s) => s.country === "SG");
  if (state.scope === "my") return state.stations.filter((s) => s.country === "MY");
  if (state.scope === "cn") {
    return state.stations.filter((s) => s.country === "CN" || s.country === "HK" || s.country === "TW");
  }
  if (state.scope === "jpkr") {
    return state.stations.filter((s) => s.country === "JP" || s.country === "KR");
  }
  if (state.scope === "west") {
    return state.stations.filter((s) => !ASIA_COUNTRIES.has(s.country));
  }
  if (state.scope === "fav") return state.stations.filter((s) => state.favorites.has(s.id));
  return state.stations;
}

function fmtBadgeHtml(formatStr, extraClass = "tag tag-fmt") {
  const m = window.AetherQuality.getFormatMeta(formatStr);
  return `<span class="${extraClass} tier-${m.tier}" title="${escapeHtml(m.tooltip)}"><span>${escapeHtml(m.label)} · ${escapeHtml(m.raw)}</span></span>`;
}

function escapeHtml(str) {
  return String(str || "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function renderNowPlaying() {
  const p = state.player;
  if (!p) return;

  const deck = el("nowDeck");
  const alertEl = el("streamAlert");
  if (p.error) {
    alertEl.style.display = "block";
    alertEl.textContent = p.error;
  } else {
    alertEl.style.display = "none";
  }

  if (window.AetherAudio) {
    window.AetherAudio.syncMediaSession(p);
  }

  const isPlaying = p.status === "playing" || p.status === "buffering";
  deck.classList.toggle("is-playing", isPlaying);

  const playBtn = el("playPauseBtn");
  playBtn.innerHTML = isPlaying ? "&#10074;&#10074;" : "&#9654;";

  const muteBtn = el("muteBtn");
  muteBtn.innerHTML = p.muted || p.volume === 0 ? "&#128263;" : "&#128266;";
  el("volumeSlider").value = p.volume;

  const statusBadge = el("nowStatus");
  const tagsEl = el("nowTags");
  const trackEl = el("nowTrack");
  const artBox = el("nowArtBox");
  const artImg = el("nowArtImg");

  const nextArt = p.artwork_url || p.station?.logo || "";
  const isStationLogo = !p.artwork_url && Boolean(p.station?.logo);
  if (artBox && artImg) {
    const loadDeckArt = (targetUrl, asLogo, fallbackLogoUrl) => {
      artImg.dataset.src = targetUrl;
      artImg.dataset.isLogo = String(asLogo);
      artImg.dataset.loaded = "false";
      artImg.onload = () => {
        if (artImg.dataset.src !== targetUrl) return;
        const nw = artImg.naturalWidth || 0;
        const nh = artImg.naturalHeight || 0;
        if (asLogo && (nw < 48 || nh < 48)) {
          artImg.style.display = "none";
          artBox.classList.remove("has-art", "is-logo");
          return;
        }
        const ratio = nw > 0 && nh > 0 ? Math.max(nw / nh, nh / nw) : 1;
        const nonSquareLogo = asLogo && ratio > 1.15;
        artImg.dataset.loaded = "true";
        artImg.style.display = "block";
        artBox.classList.add("has-art");
        artBox.classList.toggle("is-logo", nonSquareLogo);
      };
      artImg.onerror = () => {
        if (artImg.dataset.src !== targetUrl) return;
        if (!asLogo && fallbackLogoUrl && fallbackLogoUrl !== targetUrl) {
          loadDeckArt(fallbackLogoUrl, true, "");
          return;
        }
        artImg.dataset.src = "";
        artImg.dataset.loaded = "false";
        artImg.style.display = "none";
        artBox.classList.remove("has-art", "is-logo");
      };
      artImg.src = targetUrl;
      // Handle already-cached images where onload may already have fired synchronously
      if (artImg.complete && artImg.naturalWidth > 0) {
        artImg.onload();
      }
    };

    if (nextArt) {
      const sameTarget =
        artImg.dataset.src === nextArt && artImg.dataset.isLogo === String(isStationLogo);
      const shouldRetry = !sameTarget || (p.status === "playing" && artImg.dataset.loaded !== "true" && !artImg.src);
      if (shouldRetry) {
        loadDeckArt(nextArt, isStationLogo, p.station?.logo || "");
      }
    } else {
      artImg.dataset.src = "";
      artImg.dataset.isLogo = "";
      artImg.dataset.loaded = "false";
      artImg.removeAttribute("src");
      artImg.style.display = "none";
      artBox.classList.remove("has-art", "is-logo");
    }
  }

  if (!p.station) {
    el("nowStation").textContent = "Pick a station to tune in";
    statusBadge.style.display = "none";
    tagsEl.innerHTML = "";
    trackEl.textContent =
      "Live track title appears automatically for stations that broadcast metadata";
    trackEl.classList.add("muted");
    return;
  }

  const st = p.station;
  el("nowStation").textContent = st.name;
  el("nowStation").title = st.name;

  statusBadge.style.display = "inline-flex";
  statusBadge.classList.remove("buffering");
  if (p.status === "buffering") {
    statusBadge.textContent = "CONNECTING";
    statusBadge.classList.add("buffering");
  } else if (p.status === "playing") {
    statusBadge.textContent = "LIVE";
  } else if (p.status === "paused") {
    statusBadge.textContent = "PAUSED";
  } else {
    statusBadge.textContent = "STOPPED";
  }

  const tel = window.AetherQuality.formatTelemetry(p, false);
  const speedHtml = tel
    ? `<span class="tag tag-speed" title="${escapeHtml(tel.tooltip)}"><span class="speed-dot"></span><span>${escapeHtml(tel.text)}</span></span>`
    : "";
  const lvl =
    p.status === "playing" || p.status === "buffering"
      ? window.AetherQuality.formatLevelerDb(p.leveler_db)
      : null;
  const levelerHtml = lvl
    ? `<span class="tag tag-leveler lvl-${lvl.cls}" title="${escapeHtml(lvl.tooltip)}"><span>${escapeHtml(lvl.text)}</span></span>`
    : "";

  tagsEl.innerHTML = `
    <span class="tag tag-loc" title="${escapeHtml(st.location)}">${locBadgeHtml(st.location)}</span>
    <span class="tag tag-lang" title="${escapeHtml(st.language)}"><span>${escapeHtml(st.language)}</span></span>
    ${fmtBadgeHtml(st.format)}
    ${speedHtml}
    ${levelerHtml}
  `;

  if (p.now_playing) {
    trackEl.textContent = `♪ ${p.now_playing}`;
    trackEl.title = p.now_playing;
    trackEl.classList.remove("muted");
  } else if (p.status === "buffering") {
    trackEl.textContent = "Connecting to stream...";
    trackEl.title = "";
    trackEl.classList.add("muted");
  } else if (p.status === "playing") {
    trackEl.textContent = `Live broadcast • ${st.genre}`;
    trackEl.title = st.genre;
    trackEl.classList.add("muted");
  } else {
    trackEl.textContent = st.genre;
    trackEl.title = st.genre;
    trackEl.classList.add("muted");
  }
}

function filteredStations() {
  let list = scopedStations();

  if (state.scope !== "explore") {
    const q = state.query.trim().toLowerCase();
    if (q) {
      list = list.filter((s) =>
        [s.name, s.location, s.language, s.genre, s.country, s.format]
          .join(" ")
          .toLowerCase()
          .includes(q)
      );
    }
  }

  if (state.sort === "quality-desc") {
    list = [...list].sort(
      (a, b) =>
        window.AetherQuality.getFormatMeta(b.format).score -
        window.AetherQuality.getFormatMeta(a.format).score
    );
  } else if (state.sort === "quality-asc") {
    list = [...list].sort(
      (a, b) =>
        window.AetherQuality.getFormatMeta(a.format).score -
        window.AetherQuality.getFormatMeta(b.format).score
    );
  }

  return list;
}

function renderStations() {
  const grid = el("stationGrid");
  const list = filteredStations();
  const activeId = state.player?.station?.id;
  const isExplore = state.scope === "explore";

  // Keep backend Prev/Next queue (Mini Widget, System Tray, Media Keys) synced with active tab
  if (!isExplore && tauriInvoke) {
    invoke("set_active_queue", { stationIds: list.map((s) => s.id) }).catch(() => {});
  }

  if (isExplore) {
    el("stationCountLabel").textContent = `${list.length} global results • ${state.stations.length} saved stations`;
  } else if (list.length !== state.stations.length) {
    el("stationCountLabel").textContent = `Showing ${list.length} of ${state.stations.length} stations • Singapore & World`;
  } else {
    el("stationCountLabel").textContent = `${state.stations.length} curated stations • Singapore & World`;
  }

  if (list.length === 0) {
    grid.innerHTML = `<div class="empty-state">${
      isExplore
        ? 'Search above or pick a country to discover thousands of live global stations.'
        : "No stations match the current filters."
    }</div>`;
    return;
  }

  const savedById = isExplore ? new Map(state.stations.map((x) => [x.id, x])) : null;
  const savedByUrl = isExplore
    ? new Map(
        state.stations
          .map((x) => [window.AetherQuality.normalizeStreamUrl(x.url), x])
          .filter(([k]) => Boolean(k))
      )
    : null;

  grid.innerHTML = list
    .map((st) => {
      const matchedLibrary = isExplore
        ? savedById.get(st.id) || savedByUrl.get(window.AetherQuality.normalizeStreamUrl(st.url)) || null
        : null;
      const effectiveId = matchedLibrary ? matchedLibrary.id : st.id;
      const isActive =
        (activeId === st.id || activeId === effectiveId) && state.player?.status !== "stopped";
      const isFav = state.favorites.has(effectiveId);
      const isSaved = isExplore && Boolean(matchedLibrary);

      const srcMeta = window.AetherQuality.getSourceMeta(st.url, st.homepage);
      const libHintHtml =
        matchedLibrary && matchedLibrary.name.toLowerCase() !== st.name.toLowerCase()
          ? `<span class="src-pill src-saved" title="Already in your library as ${escapeHtml(matchedLibrary.name)}">In Library · ${escapeHtml(matchedLibrary.name)}</span>`
          : matchedLibrary
            ? `<span class="src-pill src-saved" title="Already in your library">In Library</span>`
            : "";
      const srcHtml = `<div class="card-source" title="${escapeHtml(srcMeta.tooltip)}">
            ${libHintHtml}
            ${srcMeta.label ? `<span class="src-pill src-${srcMeta.kind}">${escapeHtml(srcMeta.label)}</span>` : ""}
            <span class="src-host">${escapeHtml(srcMeta.host)}</span>
          </div>`;

      return `
      <div class="card ${isActive ? "active" : ""}" data-id="${escapeHtml(st.id)}"${
        matchedLibrary ? ` data-lib-id="${escapeHtml(matchedLibrary.id)}"` : ""
      }>
        <div class="card-head">
          <div class="card-title-wrap">
            <div class="card-name" title="${escapeHtml(st.name)}">${escapeHtml(st.name)}</div>
            <div class="card-genre" title="${escapeHtml(st.genre)}">${escapeHtml(st.genre)}</div>
          </div>
          <div class="card-actions">
            ${
              isExplore
                ? `<button class="mini-action save-btn ${isSaved ? "saved-on" : ""}" data-save="${escapeHtml(st.id)}" title="${
                    isSaved
                      ? `Already in library${matchedLibrary ? ` as ${escapeHtml(matchedLibrary.name)}` : ""}`
                      : "Save & Add to Favorites"
                  }" ${isSaved ? "disabled" : ""}>${isSaved ? "✓" : "+"}</button>`
                : `<button class="mini-action fav-btn ${isFav ? "fav-on" : ""}" data-fav="${escapeHtml(st.id)}" title="${
                    isFav ? "Remove Favorite" : "Add Favorite"
                  }">${isFav ? "★" : "☆"}</button>`
            }
            ${
              st.custom
                ? `<button class="mini-action del-btn" data-del="${escapeHtml(st.id)}" title="Remove Custom Station">✕</button>`
                : ""
            }
          </div>
        </div>
        <div class="card-loc" title="${escapeHtml(st.location)}">
          ${locBadgeHtml(st.location)}
        </div>
        ${srcHtml}
        <div class="card-footer">
          <span class="tag tag-lang" title="${escapeHtml(st.language)}"><span>${escapeHtml(st.language)}</span></span>
          ${fmtBadgeHtml(st.format)}
        </div>
      </div>`;
    })
    .join("");

  grid.querySelectorAll(".card").forEach((card) => {
    card.addEventListener("click", async (e) => {
      if (e.target.closest(".mini-action")) return;
      const id = card.dataset.id;
      const libId = card.dataset.libId;
      try {
        if (isExplore && !libId) {
          const st = state.exploreStations.find((x) => x.id === id);
          if (st) await invoke("play_external_station", { station: st });
        } else {
          await invoke("play_station", { stationId: libId || id });
        }
      } catch (err) {
        showUiError(String(err));
      }
    });
  });

  grid.querySelectorAll(".fav-btn").forEach((btn) => {
    btn.addEventListener("click", async (e) => {
      e.stopPropagation();
      const favs = await invoke("toggle_favorite", { stationId: btn.dataset.fav });
      state.favorites = new Set(favs);
      renderStations();
    });
  });

  grid.querySelectorAll(".save-btn").forEach((btn) => {
    btn.addEventListener("click", async (e) => {
      e.stopPropagation();
      if (btn.disabled) return;
      const st = state.exploreStations.find((x) => x.id === btn.dataset.save);
      if (!st) return;
      state.stations = await invoke("add_custom_station", { station: st });
      renderStations();
    });
  });

  grid.querySelectorAll(".del-btn").forEach((btn) => {
    btn.addEventListener("click", async (e) => {
      e.stopPropagation();
      state.stations = await invoke("remove_custom_station", {
        stationId: btn.dataset.del,
      });
      renderStations();
    });
  });
}

async function runExploreSearch() {
  const country = el("discoverCountry").value;
  const query = el("discoverInput").value;
  el("discoverStatus").textContent = "Searching...";
  try {
    const rows = await invoke("search_world_stations", {
      query: query || null,
      country: country || null,
    });
    state.exploreStations = rows;
    el("discoverStatus").textContent = `${rows.length} live stations`;
    renderStations();
  } catch (err) {
    el("discoverStatus").textContent = `Error: ${err}`;
  }
}

async function init() {
  window.addEventListener("error", (e) => showUiError(`UI Error: ${e.message}`));
  window.addEventListener("unhandledrejection", (e) => showUiError(`Error: ${e.reason}`));
  try {
    const tauri = await waitForTauri();
    tauriInvoke = tauri.core.invoke;
    tauriListen = tauri.event.listen;

    if (window.AetherAudio) {
      await window.AetherAudio.init(invoke, listen);
    }

    const boot = await invoke("get_bootstrap");
    state.appVersion = boot?.app_version || "";
    if (state.appVersion && el("versionLabel")) {
      el("versionLabel").textContent = `v${state.appVersion}`;
    }
    state.stations = Array.isArray(boot?.stations) ? boot.stations : [];
    state.favorites = new Set(Array.isArray(boot?.favorites) ? boot.favorites : []);
    state.player = boot.player;
    el("widgetOnMinToggle").checked = Boolean(boot?.settings?.widget_on_minimize);
    if (el("autoLevelToggle")) {
      el("autoLevelToggle").checked = boot?.settings?.auto_level !== false;
    }

    renderNowPlaying();
    renderStations();

  await listen("player-state", (event) => {
    const prevId = state.player?.station?.id;
    const prevStopped = state.player?.status === "stopped";
    state.player = event.payload;
    renderNowPlaying();
    const nextId = state.player?.station?.id;
    const nextStopped = state.player?.status === "stopped";
    if (prevId !== nextId || prevStopped !== nextStopped) {
      renderStations();
    }
  });

  await listen("favorites-updated", (event) => {
    state.favorites = new Set(event.payload);
    renderStations();
  });

  await listen("stations-updated", (event) => {
    state.stations = event.payload;
    renderStations();
  });

  el("scopeTabs").querySelectorAll(".tab-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      el("scopeTabs")
        .querySelectorAll(".tab-btn")
        .forEach((b) => {
          b.classList.remove("active");
          b.setAttribute("aria-selected", "false");
        });
      btn.classList.add("active");
      btn.setAttribute("aria-selected", "true");
      state.scope = btn.dataset.scope;
      const isExplore = state.scope === "explore";
      el("curatedControls").style.display = isExplore ? "none" : "flex";
      el("discoverBar").style.display = isExplore ? "flex" : "none";
      if (isExplore && state.exploreStations.length === 0) {
        runExploreSearch();
      } else {
        renderStations();
      }
    });
  });

  el("searchInput").addEventListener("input", (e) => {
    state.query = e.target.value;
    renderStations();
  });

  const syncSort = (val) => {
    state.sort = val;
    el("sortSelect").value = val;
    el("discoverSortSelect").value = val;
    renderStations();
  };
  el("sortSelect").addEventListener("change", (e) => syncSort(e.target.value));
  el("discoverSortSelect").addEventListener("change", (e) => syncSort(e.target.value));

  el("discoverInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter") runExploreSearch();
  });
  el("discoverCountry").addEventListener("change", runExploreSearch);
  el("discoverSearchBtn").addEventListener("click", runExploreSearch);

  const stepInActiveTab = async (direction) => {
    const list = filteredStations();
    if (!list.length) {
      await invoke("step_station", { direction });
      return;
    }
    const curId = state.player?.station?.id;
    const idx = list.findIndex((s) => s.id === curId);
    const target =
      direction >= 0
        ? idx < 0
          ? list[0]
          : list[(idx + 1) % list.length]
        : idx <= 0
          ? list[list.length - 1]
          : list[idx - 1];
    if (!target) return;
    if (state.scope === "explore") {
      await invoke("play_external_station", { station: target });
    } else {
      await invoke("play_station", { stationId: target.id });
    }
  };

  el("playPauseBtn").addEventListener("click", () => invoke("toggle_play_pause"));
  el("stopBtn").addEventListener("click", () => invoke("stop_playback"));
  el("prevBtn").addEventListener("click", () => stepInActiveTab(-1).catch((e) => showUiError(String(e))));
  el("nextBtn").addEventListener("click", () => stepInActiveTab(1).catch((e) => showUiError(String(e))));

  el("volumeSlider").addEventListener("input", (e) => {
    invoke("set_volume", { volume: Number(e.target.value) });
  });

  el("muteBtn").addEventListener("click", () => {
    const muted = !(state.player?.muted ?? false);
    invoke("set_mute", { muted });
  });

  el("popWidgetBtn").addEventListener("click", () => invoke("show_widget"));

  el("widgetOnMinToggle").addEventListener("change", (e) => {
    invoke("update_settings", { widgetOnMinimize: e.target.checked });
  });

  el("autoLevelToggle")?.addEventListener("change", (e) => {
    invoke("update_settings", { autoLevel: e.target.checked });
  });

  // Add Station Modal
  const modal = el("addModal");
  const closeModal = () => modal.classList.remove("open");
  el("addStationBtn").addEventListener("click", () => {
    modal.classList.add("open");
    el("fName")?.focus();
  });
  el("cancelModalBtn").addEventListener("click", closeModal);
  modal.addEventListener("click", (e) => {
    if (e.target === modal) closeModal();
  });
  window.addEventListener("keydown", (e) => {
    if (e.key === "Escape" && modal.classList.contains("open")) {
      closeModal();
    }
  });

  el("addStationForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const name = el("fName").value.trim();
    const location = el("fLocation").value.trim();
    const country = el("fCountry").value.trim().toUpperCase();
    const language = el("fLanguage").value.trim();
    const genre = el("fGenre").value.trim() || "Custom Radio";
    const url = el("fUrl").value.trim();
    const station = {
      id: `custom-${Date.now()}`,
      name,
      location,
      country,
      language,
      genre,
      format: "Stream",
      url,
      custom: true,
      top40: /\btop\s*40\b|\bchr\b/i.test(genre),
    };
    state.stations = await invoke("add_custom_station", { station });
    el("addStationForm").reset();
    modal.classList.remove("open");
    renderStations();
  });

  // In-App Updater (GitHub Releases + SHA-256 verification)
  const updateDialog = el("updateDialog");
  const updateProgressWrap = el("updateProgressWrap");
  const updateProgress = el("updateProgress");
  const updateStatusText = el("updateStatusText");
  const updateActionBtn = el("updateActionBtn");
  const updateCloseBtn = el("updateCloseBtn");

  if (updateDialog && !("closedBy" in HTMLDialogElement.prototype)) {
    const isOutside = (e) => {
      const r = updateDialog.getBoundingClientRect();
      return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
    };
    let pressedOutside = false;
    updateDialog.addEventListener("pointerdown", (e) => {
      pressedOutside = !state.updateInstalling && isOutside(e);
    });
    updateDialog.addEventListener("pointerup", (e) => {
      if (pressedOutside && !state.updateInstalling && isOutside(e)) {
        updateDialog.close();
      }
      pressedOutside = false;
    });
  }

  updateDialog?.addEventListener("cancel", (e) => {
    if (state.updateInstalling) e.preventDefault();
  });

  function setUpdateStatus(text, tone = "") {
    if (!updateStatusText) return;
    updateStatusText.textContent = text;
    updateStatusText.classList.remove("ok", "err");
    if (tone) updateStatusText.classList.add(tone);
  }

  function renderUpdateDialog(info) {
    if (!updateDialog) return;
    const tagEl = el("updateVersionTag");
    const notesEl = el("updateNotes");
    if (!info) {
      el("updateDialogTitle").textContent = "Checking for Updates";
      tagEl.textContent = state.appVersion ? `v${state.appVersion}` : "";
      notesEl.textContent = "Contacting GitHub Releases...";
      updateProgressWrap.hidden = false;
      updateProgress.removeAttribute("value");
      updateActionBtn.hidden = true;
      updateActionBtn.disabled = true;
      setUpdateStatus("");
      return;
    }

    updateProgressWrap.hidden = true;
    if (info.has_update) {
      el("updateDialogTitle").textContent = `Pureband v${info.latest_version} Available`;
      tagEl.textContent = `v${info.current_version} → v${info.latest_version}`;
      const sizeMb = info.asset_size ? ` (${(info.asset_size / 1048576).toFixed(1)} MB)` : "";
      notesEl.textContent =
        info.notes || `New release v${info.latest_version}${sizeMb} is ready to download.`;
      if (info.download_url && info.asset_name) {
        updateActionBtn.hidden = false;
        updateActionBtn.disabled = false;
        updateActionBtn.textContent =
          info.platform === "macos"
            ? `Download DMG${sizeMb}`
            : `Update & Restart${sizeMb}`;
      } else {
        updateActionBtn.hidden = true;
        updateActionBtn.disabled = true;
      }
      setUpdateStatus("SHA-256 verified directly against GitHub Releases.");
    } else {
      el("updateDialogTitle").textContent = "You're Up to Date";
      tagEl.textContent = `v${info.current_version}`;
      notesEl.textContent = `Pureband v${info.current_version} is the latest available release.`;
      updateActionBtn.hidden = true;
      updateActionBtn.disabled = true;
      if (el("updateDot")) el("updateDot").hidden = true;
      if (el("updateBanner")) el("updateBanner").hidden = true;
      setUpdateStatus("No updates needed.", "ok");
    }
  }

  function openUpdateDialog() {
    if (updateDialog && !updateDialog.open) {
      updateDialog.showModal();
    }
  }

  async function runUpdateCheck({ interactive = false } = {}) {
    if (interactive) {
      renderUpdateDialog(null);
      openUpdateDialog();
    }
    try {
      const info = await invoke("check_app_update");
      state.updateInfo = info;
      if (info.has_update) {
        if (el("updateDot")) el("updateDot").hidden = false;
        const banner = el("updateBanner");
        if (banner && !interactive) {
          el("updateBannerMsg").textContent = `Pureband v${info.latest_version} is available (you have v${info.current_version}).`;
          banner.hidden = false;
        }
      }
      if (interactive) {
        renderUpdateDialog(info);
      }
    } catch (err) {
      if (interactive) {
        updateProgressWrap.hidden = true;
        el("updateDialogTitle").textContent = "Update Check Failed";
        el("updateNotes").textContent = "Unable to check GitHub Releases right now.";
        updateActionBtn.hidden = true;
        setUpdateStatus(String(err), "err");
      }
    }
  }

  async function startUpdateInstall() {
    const info = state.updateInfo;
    if (!info || !info.has_update || !info.download_url || !info.asset_name || state.updateInstalling) return;
    state.updateInstalling = true;
    updateActionBtn.disabled = true;
    updateCloseBtn.disabled = true;
    updateProgressWrap.hidden = false;
    updateProgress.removeAttribute("value");
    setUpdateStatus("Starting download...");
    openUpdateDialog();

    try {
      const outcome = await invoke("install_app_update", {
        downloadUrl: info.download_url,
        assetName: info.asset_name,
        sha256Url: info.sha256_url || null,
      });
      updateProgress.value = 100;
      setUpdateStatus(outcome.message || "Update complete!", "ok");
      if (!outcome.restarted) {
        state.updateInstalling = false;
        updateCloseBtn.disabled = false;
        updateActionBtn.hidden = true;
        if (el("updateBanner")) el("updateBanner").hidden = true;
      }
    } catch (err) {
      state.updateInstalling = false;
      updateActionBtn.disabled = false;
      updateCloseBtn.disabled = false;
      updateProgressWrap.hidden = true;
      setUpdateStatus(String(err), "err");
    }
  }

  await listen("update-progress", (event) => {
    const p = event.payload;
    if (!p) return;
    updateProgressWrap.hidden = false;
    if (p.total > 0) {
      updateProgress.value = Math.min(100, Math.max(0, p.percent || 0));
    } else {
      updateProgress.removeAttribute("value");
    }
    setUpdateStatus(p.message || "");
  });

  await listen("trigger-update-check", () => {
    runUpdateCheck({ interactive: true });
  });

  el("chuaLabsLink")?.addEventListener("click", (e) => {
    e.preventDefault();
    invoke("open_external_url", { url: "https://chualabs.com/" }).catch(() => {});
  });
  el("checkUpdateBtn")?.addEventListener("click", () => {
    runUpdateCheck({ interactive: true });
  });
  el("updateBannerNotesBtn")?.addEventListener("click", () => {
    renderUpdateDialog(state.updateInfo);
    openUpdateDialog();
  });
  el("updateBannerNowBtn")?.addEventListener("click", () => {
    renderUpdateDialog(state.updateInfo);
    startUpdateInstall();
  });
  el("updateBannerDismiss")?.addEventListener("click", () => {
    if (el("updateBanner")) el("updateBanner").hidden = true;
  });
  updateActionBtn?.addEventListener("click", startUpdateInstall);

  // Silent background check 2.5s after launch
  setTimeout(() => {
    runUpdateCheck({ interactive: false });
  }, 2500);
  } catch (err) {
    showUiError(`Failed to load stations: ${err && err.message ? err.message : err}`);
  }
}

if (document.readyState === "loading") {
  document.addEventListener("DOMContentLoaded", init);
} else {
  init();
}
