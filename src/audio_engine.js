(function (global) {
  let invokeFn = null;
  let audioEl = null;
  let hls = null;
  let activeSessionId = 0;
  let activeProxyUrl = "";
  let activeIsHls = false;
  let triedFallback = false;
  let recoverAttempts = 0;
  let directRetryCount = 0;
  let isTearingDown = false;
  let retryTimer = null;
  let connectWatchdog = null;
  let lastReportedStatus = "";
  let lastReportedBitrate = null;

  // Two-phase Web Audio Station Loudness Normalizer + transparent safety limiter
  let audioCtx = null;
  let mediaSourceNode = null;
  let rawAnalyser = null;
  let agcGainNode = null;
  let compressorNode = null;
  let outputGainNode = null;
  let analyserBuf = null;
  let agcTimer = null;
  let autoLevelEnabled = true;
  let currentAgcGain = 1.0;
  let smoothedPower = 0.0;
  let activeStationSec = 0.0;
  let lastReportedLevelerDb = null;
  let desiredUserVolume = 0.8;
  let desiredUserMuted = false;

  const AGC_TICK_SEC = 0.12;
  const AGC_TARGET_RMS = 0.1585; // -16 dBFS target loudness
  const AGC_SILENCE_GATE = 0.015; // -36.5 dBFS absolute floor gate
  const AGC_MIN_GAIN = 0.45; // -7 dB cut on hot stations
  const AGC_MAX_GAIN = 3.5; // +10.9 dB lift on quiet stations
  const AGC_LOCKIN_SEC = 3.5; // Fast initial station lock-in window
  const AGC_RELATIVE_GATE = 0.316; // -10 dB below station average (preserves quiet verses)
  const AGC_DEADBAND_LOW = 0.776; // -2.2 dB deadband
  const AGC_DEADBAND_HIGH = 1.288; // +2.2 dB deadband

  function ensureWebAudioGraph() {
    if (audioCtx) {
      if (audioCtx.state === "suspended") {
        audioCtx.resume().catch(() => {});
      }
      return true;
    }
    const AudioCtxCtor = global.AudioContext || global.webkitAudioContext;
    if (!AudioCtxCtor || !audioEl) return false;
    try {
      audioCtx = new AudioCtxCtor();
      mediaSourceNode = audioCtx.createMediaElementSource(audioEl);

      // Measure raw input loudness BEFORE gain so volume slider & leveler never fight
      rawAnalyser = audioCtx.createAnalyser();
      rawAnalyser.fftSize = 2048;
      analyserBuf = new Float32Array(rawAnalyser.fftSize);

      agcGainNode = audioCtx.createGain();
      agcGainNode.gain.value = 1.0;

      // Transparent peak safety limiter (only catches peaks near 0 dBFS so normal songs stay dynamic)
      compressorNode = audioCtx.createDynamicsCompressor();
      compressorNode.threshold.value = -2;
      compressorNode.knee.value = 4;
      compressorNode.ratio.value = 12;
      compressorNode.attack.value = 0.003;
      compressorNode.release.value = 0.08;

      outputGainNode = audioCtx.createGain();
      outputGainNode.gain.value = desiredUserMuted ? 0 : desiredUserVolume;

      mediaSourceNode.connect(rawAnalyser);
      rawAnalyser.connect(agcGainNode);
      agcGainNode.connect(compressorNode);
      compressorNode.connect(outputGainNode);
      outputGainNode.connect(audioCtx.destination);

      // Keep <audio> unattenuated so rawAnalyser sees true stream loudness; outputGainNode controls user volume
      audioEl.volume = 1.0;
      audioEl.muted = false;

      if (audioCtx.state === "suspended") {
        audioCtx.resume().catch(() => {});
      }
      startAgcLoop();
      return true;
    } catch (_) {
      audioCtx = null;
      return false;
    }
  }

  function reportLevelerDb(gain, force = false) {
    if (!invokeFn || activeSessionId === 0) return;
    const db =
      autoLevelEnabled && gain > 0
        ? Math.round(20 * Math.log10(gain) * 10) / 10
        : null;
    if (
      !force &&
      db === lastReportedLevelerDb
    ) {
      return;
    }
    if (
      !force &&
      db !== null &&
      lastReportedLevelerDb !== null &&
      Math.abs(db - lastReportedLevelerDb) < 0.2
    ) {
      return;
    }
    lastReportedLevelerDb = db;
    invokeFn("report_leveler_gain", {
      sessionId: activeSessionId,
      levelerDb: db,
    }).catch(() => {});
  }

  function resetAgcGain() {
    currentAgcGain = 1.0;
    smoothedPower = 0.0;
    activeStationSec = 0.0;
    lastReportedLevelerDb = null;
    if (audioCtx && agcGainNode) {
      const now = audioCtx.currentTime;
      agcGainNode.gain.cancelScheduledValues(now);
      agcGainNode.gain.setValueAtTime(1.0, now);
    }
    if (autoLevelEnabled) {
      reportLevelerDb(1.0, true);
    }
  }

  function applyAutoLevelSetting(enabled) {
    autoLevelEnabled = Boolean(enabled);
    if (!autoLevelEnabled) {
      currentAgcGain = 1.0;
      smoothedPower = 0.0;
      activeStationSec = 0.0;
      if (audioCtx && agcGainNode) {
        agcGainNode.gain.setTargetAtTime(1.0, audioCtx.currentTime, 0.08);
      }
      reportLevelerDb(0, true);
    } else {
      reportLevelerDb(currentAgcGain, true);
    }
  }

  function startAgcLoop() {
    if (agcTimer) return;
    agcTimer = setInterval(() => {
      if (!audioCtx || !rawAnalyser || !agcGainNode || !analyserBuf || !audioEl) return;
      if (!autoLevelEnabled || audioEl.paused || activeSessionId === 0) return;
      if (audioCtx.state === "suspended") return;

      rawAnalyser.getFloatTimeDomainData(analyserBuf);
      let sumSq = 0;
      for (let i = 0; i < analyserBuf.length; i++) {
        const s = analyserBuf[i];
        sumSq += s * s;
      }
      const chunkMeanSq = sumSq / analyserBuf.length;
      const chunkRms = Math.sqrt(chunkMeanSq);
      if (!Number.isFinite(chunkRms) || chunkRms < AGC_SILENCE_GATE) {
        // Hold steady through dead air, fades, and speech pauses
        return;
      }

      const isLocked = activeStationSec >= AGC_LOCKIN_SEC;
      if (isLocked && smoothedPower > 0) {
        const refRms = Math.sqrt(smoothedPower);
        // EBU-style relative gate: ignore quiet verses/breaks >10 dB below station average
        if (chunkRms < refRms * AGC_RELATIVE_GATE) {
          return;
        }
      }

      if (smoothedPower <= 0) {
        smoothedPower = chunkMeanSq;
      } else {
        const powerTau = isLocked ? 12.0 : 1.0;
        const pAlpha = 1.0 - Math.exp(-AGC_TICK_SEC / powerTau);
        smoothedPower += (chunkMeanSq - smoothedPower) * pAlpha;
      }
      activeStationSec = Math.min(AGC_LOCKIN_SEC + 1.0, activeStationSec + AGC_TICK_SEC);

      const stationRms = Math.max(AGC_SILENCE_GATE, Math.sqrt(smoothedPower));
      const rawTarget = Math.max(AGC_MIN_GAIN, Math.min(AGC_MAX_GAIN, AGC_TARGET_RMS / stationRms));

      if (isLocked) {
        const ratio = rawTarget / Math.max(0.01, currentAgcGain);
        if (ratio >= AGC_DEADBAND_LOW && ratio <= AGC_DEADBAND_HIGH) {
          return;
        }
      }

      const tauSec = !isLocked
        ? rawTarget < currentAgcGain ? 0.55 : 1.35
        : rawTarget < currentAgcGain ? 10.0 : 20.0;
      const alpha = 1.0 - Math.exp(-AGC_TICK_SEC / tauSec);
      currentAgcGain += (rawTarget - currentAgcGain) * alpha;
      agcGainNode.gain.setTargetAtTime(currentAgcGain, audioCtx.currentTime, isLocked ? 0.4 : 0.12);
      reportLevelerDb(currentAgcGain, false);
    }, 120);
  }

  function ensureAudioElement() {
    if (audioEl) return audioEl;
    audioEl = document.createElement("audio");
    audioEl.id = "aetherAudio";
    audioEl.preload = "none";
    audioEl.crossOrigin = "anonymous";
    audioEl.style.display = "none";
    document.body.appendChild(audioEl);

    audioEl.addEventListener("playing", () => {
      recoverAttempts = 0;
      directRetryCount = 0;
      clearTimers();
      reportState("playing", null, lastReportedBitrate);
    });

    audioEl.addEventListener("waiting", () => {
      if (activeSessionId > 0 && !audioEl.paused) {
        reportState("buffering", null, lastReportedBitrate);
      }
    });

    audioEl.addEventListener("error", () => {
      if (isTearingDown || activeSessionId === 0 || !activeProxyUrl || !audioEl.getAttribute("src")) {
        return;
      }
      // If direct playback failed, try HLS once in case the stream redirected to .m3u8
      if (!activeIsHls && !triedFallback && global.Hls && global.Hls.isSupported()) {
        triedFallback = true;
        startHls(activeSessionId, activeProxyUrl);
        return;
      }
      // Retry transient network drops cleanly before giving up
      if (!activeIsHls && directRetryCount < 2) {
        const retrySid = activeSessionId;
        const retryUrl = activeProxyUrl;
        directRetryCount += 1;
        const waitMs = directRetryCount === 1 ? 1200 : 2500;
        reportState("buffering", null, lastReportedBitrate);
        clearTimers();
        retryTimer = setTimeout(() => {
          if (activeSessionId === retrySid) {
            startDirect(retrySid, retryUrl);
          }
        }, waitMs);
        return;
      }
      const code = audioEl.error ? audioEl.error.code : 0;
      const msg =
        code === 4
          ? "Stream format not supported or station is offline."
          : "Unable to connect to stream. The station may be temporarily offline.";
      clearTimers();
      reportState("stopped", msg, null);
    });

    return audioEl;
  }

  function reportState(status, error, bitrateKbps) {
    if (!invokeFn || activeSessionId === 0) return;
    if (status === lastReportedStatus && !error && bitrateKbps === lastReportedBitrate) {
      return;
    }
    lastReportedStatus = status;
    if (typeof bitrateKbps === "number" && bitrateKbps > 0) {
      lastReportedBitrate = bitrateKbps;
    }
    invokeFn("report_audio_state", {
      sessionId: activeSessionId,
      status,
      error: error || null,
      bitrateKbps: lastReportedBitrate,
    }).catch(() => {});
  }

  function reportNowPlaying(rawTitle) {
    if (!invokeFn || activeSessionId === 0 || !rawTitle) return;
    invokeFn("report_now_playing", {
      sessionId: activeSessionId,
      rawTitle: String(rawTitle),
    }).catch(() => {});
  }

  function clearTimers() {
    if (retryTimer) {
      clearTimeout(retryTimer);
      retryTimer = null;
    }
    if (connectWatchdog) {
      clearTimeout(connectWatchdog);
      connectWatchdog = null;
    }
  }

  function armConnectWatchdog(sessionId, proxyUrl, isHls) {
    if (connectWatchdog) {
      clearTimeout(connectWatchdog);
    }
    connectWatchdog = setTimeout(() => {
      connectWatchdog = null;
      if (activeSessionId !== sessionId || lastReportedStatus === "playing") return;
      if (directRetryCount < 2) {
        directRetryCount += 1;
        reportState("buffering", null, lastReportedBitrate);
        if (isHls && global.Hls && global.Hls.isSupported()) {
          startHls(sessionId, proxyUrl);
        } else {
          startDirect(sessionId, proxyUrl);
        }
      }
    }, 14000);
  }

  function teardownPlayback() {
    isTearingDown = true;
    clearTimers();
    if (hls) {
      try {
        hls.destroy();
      } catch (_) {}
      hls = null;
    }
    if (audioEl) {
      try {
        audioEl.pause();
        audioEl.removeAttribute("src");
      } catch (_) {}
    }
    setTimeout(() => {
      isTearingDown = false;
    }, 0);
  }

  function decodeId3Text(bytes) {
    if (!bytes || bytes.length < 2) return "";
    const enc = bytes[0];
    const payload = bytes.slice(1);
    try {
      if (enc === 1 || enc === 2) {
        return new TextDecoder("utf-16").decode(payload).replace(/\0+$/, "").trim();
      }
      return new TextDecoder(enc === 3 ? "utf-8" : "iso-8859-1")
        .decode(payload)
        .replace(/\0+$/, "")
        .trim();
    } catch (_) {
      return "";
    }
  }

  function extractId3FromSample(data) {
    if (!data || data.length < 10) return;
    // Check ID3v2 header
    if (data[0] !== 0x49 || data[1] !== 0x44 || data[2] !== 0x33) return;
    const major = data[3];
    const tagSize =
      ((data[6] & 0x7f) << 21) |
      ((data[7] & 0x7f) << 14) |
      ((data[8] & 0x7f) << 7) |
      (data[9] & 0x7f);
    let offset = 10;
    const end = Math.min(data.length, 10 + tagSize);

    let title = "";
    let artist = "";
    let rawFallback = "";

    while (offset + 10 <= end) {
      const frameId = String.fromCharCode(
        data[offset],
        data[offset + 1],
        data[offset + 2],
        data[offset + 3]
      );
      if (!/^[A-Z0-9]{4}$/.test(frameId)) break;
      const frameSize =
        major >= 4
          ? ((data[offset + 4] & 0x7f) << 21) |
            ((data[offset + 5] & 0x7f) << 14) |
            ((data[offset + 6] & 0x7f) << 7) |
            (data[offset + 7] & 0x7f)
          : (data[offset + 4] << 24) |
            (data[offset + 5] << 16) |
            (data[offset + 6] << 8) |
            data[offset + 7];
      offset += 10;
      if (frameSize <= 0 || offset + frameSize > end) break;
      const body = data.slice(offset, offset + frameSize);
      offset += frameSize;

      if (frameId === "TIT2") {
        title = decodeId3Text(body);
      } else if (frameId === "TPE1") {
        artist = decodeId3Text(body);
      } else if (frameId === "TXXX") {
        const text = decodeId3Text(body).replace(/\0/g, " ").trim();
        if (text && !rawFallback) rawFallback = text;
      } else if (frameId === "PRIV") {
        try {
          const text = new TextDecoder("utf-8").decode(body).replace(/\0/g, " ").trim();
          if (text.includes("text=\"") || text.includes("song_spot=\"")) {
            rawFallback = text;
          }
        } catch (_) {}
      }
    }

    if (artist && title) {
      reportNowPlaying(`${artist} - ${title}`);
    } else if (title) {
      reportNowPlaying(title);
    } else if (rawFallback) {
      reportNowPlaying(rawFallback);
    }
  }

  function startDirect(sessionId, proxyUrl) {
    teardownPlayback();
    isTearingDown = false;
    activeIsHls = false;
    const el = ensureAudioElement();
    armConnectWatchdog(sessionId, proxyUrl, false);
    el.src = proxyUrl;
    el.play().catch((err) => {
      if (activeSessionId !== sessionId) return;
      if (err && err.name === "AbortError") return;
      if (!triedFallback && global.Hls && global.Hls.isSupported()) {
        triedFallback = true;
        startHls(sessionId, proxyUrl);
        return;
      }
      if (directRetryCount < 2) {
        directRetryCount += 1;
        retryTimer = setTimeout(() => {
          if (activeSessionId === sessionId) {
            startDirect(sessionId, proxyUrl);
          }
        }, 1200);
        return;
      }
      reportState("stopped", `Playback failed: ${err && err.message ? err.message : err}`, null);
    });
  }

  const isAppleWebKit =
    typeof navigator !== "undefined" &&
    /Apple/i.test(navigator.vendor || "") &&
    !/Chrome|Edg/i.test(navigator.userAgent || "");

  function supportsNativeHls(el) {
    if (!el || typeof el.canPlayType !== "function") return false;
    return Boolean(
      el.canPlayType("application/vnd.apple.mpegurl") ||
        el.canPlayType("audio/mpegurl")
    );
  }

  function startHls(sessionId, proxyUrl) {
    teardownPlayback();
    isTearingDown = false;
    activeIsHls = true;
    const el = ensureAudioElement();
    const HlsCtor = global.Hls;
    if (!HlsCtor || !HlsCtor.isSupported()) {
      startDirect(sessionId, proxyUrl);
      return;
    }
    armConnectWatchdog(sessionId, proxyUrl, true);

    const instance = new HlsCtor({
      enableWorker: !isAppleWebKit,
      lowLatencyMode: false,
      backBufferLength: 30,
      liveSyncDurationCount: 3,
      manifestLoadingMaxRetry: 3,
      levelLoadingMaxRetry: 3,
      fragLoadingMaxRetry: 4,
    });
    hls = instance;

    instance.on(HlsCtor.Events.MANIFEST_PARSED, (_evt, data) => {
      if (activeSessionId !== sessionId) return;
      if (data && Array.isArray(data.levels) && data.levels.length > 0) {
        const br = data.levels[0].bitrate;
        if (br > 0) {
          lastReportedBitrate = Math.round(br / 1000);
        }
      }
      el.play().catch((err) => {
        if (activeSessionId !== sessionId) return;
        reportState("stopped", `Playback failed: ${err && err.message ? err.message : err}`, null);
      });
    });

    instance.on(HlsCtor.Events.LEVEL_SWITCHED, (_evt, data) => {
      if (activeSessionId !== sessionId) return;
      const lvl = instance.levels && instance.levels[data.level];
      if (lvl && lvl.bitrate > 0) {
        reportState(lastReportedStatus || "playing", null, Math.round(lvl.bitrate / 1000));
      }
    });

    instance.on(HlsCtor.Events.FRAG_PARSING_METADATA, (_evt, data) => {
      if (activeSessionId !== sessionId || !data || !Array.isArray(data.samples)) return;
      for (const sample of data.samples) {
        if (sample && sample.data) {
          extractId3FromSample(sample.data);
        }
      }
    });

    instance.on(HlsCtor.Events.ERROR, (_evt, data) => {
      if (activeSessionId !== sessionId || !data || !data.fatal) return;

      // If manifest failed because the URL was actually a raw AAC/MP3 stream, fall back once
      if (
        !triedFallback &&
        (data.details === HlsCtor.ErrorDetails.MANIFEST_PARSING_ERROR ||
          data.details === HlsCtor.ErrorDetails.MANIFEST_INCOMPATIBLE_CODECS_ERROR)
      ) {
        triedFallback = true;
        startDirect(sessionId, proxyUrl);
        return;
      }

      if (recoverAttempts < 3) {
        recoverAttempts += 1;
        reportState("buffering", null, lastReportedBitrate);
        if (data.type === HlsCtor.ErrorTypes.NETWORK_ERROR) {
          instance.startLoad();
          return;
        }
        if (data.type === HlsCtor.ErrorTypes.MEDIA_ERROR) {
          instance.recoverMediaError();
          return;
        }
      }

      // On macOS WKWebView / Safari, fall back once to native AVFoundation HLS if hls.js fails
      if (!triedFallback && supportsNativeHls(el)) {
        triedFallback = true;
        startDirect(sessionId, proxyUrl);
        return;
      }

      teardownPlayback();
      reportState("stopped", "Stream interrupted or station is temporarily offline.", null);
    });

    instance.loadSource(proxyUrl);
    instance.attachMedia(el);
  }

  function applyVolume(volume, muted) {
    const el = ensureAudioElement();
    const v = Math.max(0, Math.min(100, Number(volume) || 0));
    desiredUserVolume = v / 100;
    desiredUserMuted = Boolean(muted);
    if (audioCtx && outputGainNode) {
      el.volume = 1.0;
      el.muted = false;
      outputGainNode.gain.setTargetAtTime(
        desiredUserMuted ? 0 : desiredUserVolume,
        audioCtx.currentTime,
        0.02
      );
    } else {
      el.volume = desiredUserVolume;
      el.muted = desiredUserMuted;
    }
  }

  function handleCommand(cmd) {
    if (!cmd || !cmd.cmd) return;
    switch (cmd.cmd) {
      case "play":
      case "resume": {
        activeSessionId = cmd.session_id;
        activeProxyUrl = cmd.proxy_url;
        triedFallback = false;
        recoverAttempts = 0;
        directRetryCount = 0;
        lastReportedStatus = "buffering";
        lastReportedBitrate = null;
        ensureAudioElement();
        ensureWebAudioGraph();
        if (typeof cmd.auto_level === "boolean") {
          autoLevelEnabled = cmd.auto_level;
        }
        resetAgcGain();
        applyVolume(cmd.volume, cmd.muted);
        if (cmd.is_hls && global.Hls && global.Hls.isSupported()) {
          startHls(cmd.session_id, cmd.proxy_url);
        } else {
          startDirect(cmd.session_id, cmd.proxy_url);
        }
        break;
      }
      case "pause": {
        activeSessionId = 0;
        activeProxyUrl = "";
        lastReportedStatus = "paused";
        teardownPlayback();
        break;
      }
      case "stop": {
        activeSessionId = 0;
        activeProxyUrl = "";
        lastReportedStatus = "stopped";
        lastReportedBitrate = null;
        teardownPlayback();
        break;
      }
      case "volume": {
        applyVolume(cmd.volume, cmd.muted);
        break;
      }
      case "auto_level": {
        applyAutoLevelSetting(cmd.enabled);
        break;
      }
    }
  }

  function syncMediaSession(player) {
    if (!("mediaSession" in navigator) || !player) return;
    const st = player.station;
    if (st) {
      const artSrc = player.artwork_url || st.logo || "";
      const artwork = artSrc
        ? [{ src: artSrc, sizes: "512x512" }]
        : [];
      navigator.mediaSession.metadata = new MediaMetadata({
        title: player.now_playing || st.name,
        artist: player.now_playing ? st.name : st.location,
        album: "Pureband",
        artwork,
      });
    }
    navigator.mediaSession.playbackState =
      player.status === "playing" || player.status === "buffering"
        ? "playing"
        : player.status === "paused"
          ? "paused"
          : "none";
  }

  function init(invoke, listen) {
    invokeFn = invoke;
    ensureAudioElement();

    if ("mediaSession" in navigator) {
      const bind = (action, fn) => {
        try {
          navigator.mediaSession.setActionHandler(action, fn);
        } catch (_) {}
      };
      bind("play", () => invokeFn("toggle_play_pause").catch(() => {}));
      bind("pause", () => invokeFn("toggle_play_pause").catch(() => {}));
      bind("stop", () => invokeFn("stop_playback").catch(() => {}));
      bind("previoustrack", () => invokeFn("step_station", { direction: -1 }).catch(() => {}));
      bind("nexttrack", () => invokeFn("step_station", { direction: 1 }).catch(() => {}));
    }

    return listen("audio-cmd", (event) => handleCommand(event.payload));
  }

  global.AetherAudio = { init, syncMediaSession };
})(window);
