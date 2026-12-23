async function waitForTauri() {
  for (let i = 0; i < 40; i++) {
    if (window.__TAURI__ && window.__TAURI__.core && window.__TAURI__.event) {
      return window.__TAURI__;
    }
    await new Promise((r) => setTimeout(r, 50));
  }
  throw new Error("Tauri bridge unavailable");
}

let invoke = null;
let listen = null;

const PIN_SVG = `<svg class="pin-ico" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true"><path d="M8 1.5a4.5 4.5 0 0 0-4.5 4.5c0 3.25 4.5 8.5 4.5 8.5s4.5-5.25 4.5-8.5A4.5 4.5 0 0 0 8 1.5Zm0 6.2a1.7 1.7 0 1 1 0-3.4 1.7 1.7 0 0 1 0 3.4Z"/></svg>`;

function escapeHtml(str) {
  return String(str || "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function render(p) {
  if (!p) return;
  const isPlaying = p.status === "playing" || p.status === "buffering";
  document.getElementById("wPulse").classList.toggle("live", isPlaying);
  document.getElementById("wPlay").innerHTML = isPlaying ? "&#10074;&#10074;" : "&#9654;";

  const stEl = document.getElementById("wStation");
  const tagsEl = document.getElementById("wTags");
  const trackEl = document.getElementById("wTrack");
  const speedEl = document.getElementById("wSpeed");
  const artEl = document.getElementById("wArt");
  const pulseEl = document.getElementById("wPulse");

  const nextArt = p.artwork_url || p.station?.logo || "";
  const isStationLogo = !p.artwork_url && Boolean(p.station?.logo);
  if (artEl) {
    const loadWidgetArt = (targetUrl, asLogo, fallbackLogoUrl) => {
      artEl.dataset.src = targetUrl;
      artEl.dataset.isLogo = String(asLogo);
      artEl.onload = () => {
        if (artEl.dataset.src !== targetUrl) return;
        const nw = artEl.naturalWidth || 0;
        const nh = artEl.naturalHeight || 0;
        const ratio = nw > 0 && nh > 0 ? Math.max(nw / nh, nh / nw) : 1;
        artEl.classList.toggle("is-logo", asLogo && ratio > 1.15);
        artEl.style.display = "block";
        if (pulseEl) pulseEl.style.display = "none";
      };
      artEl.onerror = () => {
        if (artEl.dataset.src !== targetUrl) return;
        if (!asLogo && fallbackLogoUrl && fallbackLogoUrl !== targetUrl) {
          loadWidgetArt(fallbackLogoUrl, true, "");
          return;
        }
        artEl.dataset.src = "";
        artEl.style.display = "none";
        artEl.classList.remove("is-logo");
        if (pulseEl) pulseEl.style.display = "";
      };
      artEl.src = targetUrl;
      if (artEl.complete && artEl.naturalWidth > 0) {
        artEl.onload();
      }
    };

    if (nextArt) {
      if (artEl.dataset.src !== nextArt || artEl.dataset.isLogo !== String(isStationLogo)) {
        loadWidgetArt(nextArt, isStationLogo, p.station?.logo || "");
      }
    } else {
      artEl.dataset.src = "";
      artEl.dataset.isLogo = "";
      artEl.removeAttribute("src");
      artEl.style.display = "none";
      artEl.classList.remove("is-logo");
      if (pulseEl) pulseEl.style.display = "";
    }
  }

  const tel = window.AetherQuality.formatTelemetry(p, true);
  if (tel && p.station) {
    speedEl.style.display = "inline-flex";
    speedEl.title = tel.tooltip;
    speedEl.innerHTML = `<span class="speed-dot"></span><span>${escapeHtml(tel.text)}</span>`;
  } else {
    speedEl.style.display = "none";
  }

  if (!p.station) {
    stEl.textContent = "Pureband";
    tagsEl.innerHTML = "";
    trackEl.textContent = "Select a station to play";
    trackEl.classList.add("idle");
    return;
  }

  const st = p.station;
  const q = window.AetherQuality.getFormatMeta(st.format);
  stEl.textContent = st.name;
  stEl.title = st.name;
  tagsEl.innerHTML = `
    <span class="pill pill-loc" title="${escapeHtml(st.location)}">${PIN_SVG}<span>${escapeHtml(st.location)}</span></span>
    <span class="pill pill-lang" title="${escapeHtml(st.language)}"><span>${escapeHtml(st.language)}</span></span>
    <span class="pill pill-fmt tier-${q.tier}" title="${escapeHtml(q.tooltip)}"><span>${escapeHtml(q.label)} · ${escapeHtml(q.raw)}</span></span>
  `;

  if (p.now_playing) {
    trackEl.textContent = `♪ ${p.now_playing}`;
    trackEl.title = p.now_playing;
    trackEl.classList.remove("idle");
  } else if (p.status === "buffering") {
    trackEl.textContent = "Connecting...";
    trackEl.title = "";
    trackEl.classList.add("idle");
  } else if (p.status === "playing") {
    trackEl.textContent = `Live • ${st.genre}`;
    trackEl.title = st.genre;
    trackEl.classList.add("idle");
  } else {
    trackEl.textContent = "Paused / Stopped";
    trackEl.title = "";
    trackEl.classList.add("idle");
  }
}

async function init() {
  const tauri = await waitForTauri();
  invoke = tauri.core.invoke;
  listen = tauri.event.listen;

  const boot = await invoke("get_bootstrap");
  render(boot.player);

  await listen("player-state", (event) => render(event.payload));

  document.getElementById("wPlay").addEventListener("click", () => invoke("toggle_play_pause"));
  document.getElementById("wPrev").addEventListener("click", () => invoke("step_station", { direction: -1 }));
  document.getElementById("wNext").addEventListener("click", () => invoke("step_station", { direction: 1 }));
  document.getElementById("wExpand").addEventListener("click", () => invoke("show_main_window"));
  document.getElementById("wClose").addEventListener("click", () => invoke("hide_widget"));
}

if (document.readyState === "loading") {
  document.addEventListener("DOMContentLoaded", init);
} else {
  init();
}
