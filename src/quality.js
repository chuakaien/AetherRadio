(function (global) {
  function getFormatMeta(formatStr) {
    const raw = String(formatStr || "Stream").trim();
    const upper = raw.toUpperCase();

    const match = upper.match(/(\d+)\s*K/);
    const kbps = match ? parseInt(match[1], 10) : 0;

    let mult = 1.0;
    let codecDesc = "Audio stream";
    if (upper.includes("AAC+") || upper.includes("AACP") || upper.includes("HE-AAC")) {
      mult = 2.0;
      codecDesc = "HE-AAC (AAC+): high efficiency, ~2x MP3 fidelity at low bitrates";
    } else if (upper.includes("AAC")) {
      mult = 1.35;
      codecDesc = "AAC-LC: cleaner stereo detail than MP3 at the same bitrate";
    } else if (upper.includes("OPUS")) {
      mult = 2.1;
      codecDesc = "Opus: ultra-efficient modern codec";
    } else if (upper.includes("FLAC") || upper.includes("LOSSLESS")) {
      return {
        raw,
        score: 1000,
        tier: "hd",
        label: "HD",
        tooltip: `${raw} — Lossless studio-grade audio`,
      };
    } else if (upper.includes("MP3")) {
      mult = 1.0;
      codecDesc = "MP3: standard compatibility codec";
    }

    const score = kbps > 0 ? Math.round(kbps * mult) : 100;

    let tier = "std";
    let label = "Std";
    let summary = "Standard broadcast quality";

    if (score >= 220) {
      tier = "hd";
      label = "HD";
      summary = "Best — HD / near-transparent audio fidelity";
    } else if (score >= 140) {
      tier = "high";
      label = "High";
      summary = "High — crisp stereo music quality";
    } else if (score >= 85) {
      tier = "std";
      label = "Std";
      summary = "Standard — clean everyday FM stream";
    } else {
      tier = "low";
      label = "Low";
      summary = "Basic — speech-friendly / data-saver bitrate";
    }

    return {
      raw,
      score,
      tier,
      label,
      tooltip: `${summary} (${raw} • ${codecDesc})`,
    };
  }

  function formatBytes(bytes) {
    const b = Number(bytes || 0);
    if (b >= 1048576) return `${(b / 1048576).toFixed(1)} MB`;
    if (b >= 1024) return `${Math.round(b / 1024)} KB`;
    return `${b} B`;
  }

  function formatTelemetry(player, compact = false) {
    if (!player || player.status === "stopped" || player.status === "paused") {
      return null;
    }
    const kbs = typeof player.stream_kbs === "number" ? player.stream_kbs : null;
    const kbps = typeof player.stream_kbps === "number" ? player.stream_kbps : null;
    const total = formatBytes(player.read_bytes || 0);

    if (kbs === null && kbps === null) {
      return {
        text: compact ? "Syncing..." : "Syncing stream...",
        tooltip: "Measuring live stream transmission rate",
      };
    }

    const speedPart = kbs !== null ? `${kbs.toFixed(1)} KB/s` : "";
    const ratePart = kbps !== null ? (compact ? `${kbps}k` : `${kbps} kbps`) : "";
    const text = [speedPart, ratePart].filter(Boolean).join(" · ");
    const tooltip = [
      speedPart ? `Live speed: ${speedPart}` : "",
      kbps !== null ? `Audio bitrate: ${kbps} kbps` : "",
      player.read_bytes > 0 ? `Received: ${total}` : "",
    ]
      .filter(Boolean)
      .join(" | ");

    return { text, tooltip };
  }

  const MULTI_PART_TLDS = new Set([
    "co.uk",
    "org.uk",
    "gov.uk",
    "com.au",
    "net.au",
    "org.au",
    "com.sg",
    "com.my",
    "com.hk",
    "com.tw",
    "co.jp",
    "or.jp",
    "co.kr",
    "co.nz",
    "com.cn",
  ]);

  const IHEART_HOSTS = ["ihrhls.com", "iheart.com", "ais-arn.streamguys1.com"];
  const BROADCAST_HOSTS = [
    "streamtheworld.com",
    "streamguys1.com",
    "revma.com",
    "ajmide.com",
    "abc-cdn.net.au",
    "bbcmedia.co.uk",
    "nhkworld.jp",
    "cri.cn",
    "cbs.co.kr",
    "ytn.co.kr",
    "franceinter.fr",
    "nrjaudio.fm",
    "axr.online",
    "ifeng.com",
    "hndt.com",
    "cdn77.org",
    "musicradio.com",
    "global.com",
    "bauermedia.co.uk",
    "mediaworks.nz",
    "radiofrance.fr",
    "akamaized.net",
    "fastly.net",
    "bbci.co.uk",
    "bbc.co.uk",
    "abc.net.au",
    "npr.org",
    "rthk.hk",
    "nhk.or.jp",
    "qingting.fm",
    "smg.cn",
    "mediacorp.sg",
    "astro.com.my",
    "audacy.com",
    "swr.de",
    "kexp.org",
    "kcrw.com",
    "somafm.com",
    "radioparadise.com",
  ];
  const RELAY_HOSTS = [
    "zeno.fm",
    "zenoradio.com",
    "myradiostream.com",
    "radioking.com",
    "radiojar.com",
    "laut.fm",
    "rcast.net",
    "shoutcast.com",
    "streema.com",
    "listen2myradio.com",
    "caster.fm",
    "radio.co",
    "voscast.com",
    "streamerr.co",
    "fastcast4u.com",
    "mixlr.com",
    "radioca.st",
    "streamafrica.net",
    "radioboss.fm",
    "airtime.pro",
    "dribbcast.com",
  ];

  function extractHost(rawUrl) {
    if (!rawUrl) return "";
    try {
      const u = new URL(String(rawUrl).trim());
      return (u.hostname || "").toLowerCase().replace(/^www\./, "");
    } catch (_) {
      return "";
    }
  }

  function rootDomain(host) {
    if (!host) return "";
    const parts = host.split(".").filter(Boolean);
    if (parts.length <= 2) return host;
    const last2 = parts.slice(-2).join(".");
    if (MULTI_PART_TLDS.has(last2) && parts.length >= 3) {
      return parts.slice(-3).join(".");
    }
    return last2;
  }

  function hostMatchesList(host, list) {
    return list.some((entry) => host === entry || host.endsWith(`.${entry}`));
  }

  function isIpHost(host) {
    return /^\d{1,3}(\.\d{1,3}){3}$/.test(host) || host.includes(":");
  }

  function getSourceMeta(url, homepage) {
    const host = extractHost(url);
    const homeHost = extractHost(homepage);
    const fullUrl = String(url || "").trim();
    if (!host) {
      return { kind: "web", label: "", host: "stream", fullUrl, tooltip: fullUrl };
    }

    const hostRoot = rootDomain(host);
    const homeRoot = rootDomain(homeHost);

    if (hostMatchesList(host, IHEART_HOSTS)) {
      return {
        kind: "iheart",
        label: "iHeart",
        host,
        fullUrl,
        tooltip: `iHeartRadio / ARN official CDN (${fullUrl})`,
      };
    }

    if (homeRoot && hostRoot && homeRoot === hostRoot && !isIpHost(host)) {
      return {
        kind: "direct",
        label: "Direct",
        host,
        fullUrl,
        tooltip: `Matches station's official domain (${homeHost}) — ${fullUrl}`,
      };
    }

    if (isIpHost(host) || hostMatchesList(host, RELAY_HOSTS)) {
      return {
        kind: "relay",
        label: "Relay",
        host,
        fullUrl,
        tooltip: `Third-party / community relay (${fullUrl})`,
      };
    }

    if (hostMatchesList(host, BROADCAST_HOSTS)) {
      return {
        kind: "broadcast",
        label: "Broadcast",
        host,
        fullUrl,
        tooltip: `Major broadcast CDN (${fullUrl})`,
      };
    }

    return {
      kind: "web",
      label: "",
      host,
      fullUrl,
      tooltip: `Stream host: ${fullUrl}`,
    };
  }

  function formatLevelerDb(db) {
    if (typeof db !== "number" || !Number.isFinite(db)) return null;
    const rounded = Math.round(db * 10) / 10;
    const abs = Math.abs(rounded);
    if (abs < 0.15) {
      return {
        text: "LVL 0.0 dB",
        cls: "flat",
        tooltip: "Auto Volume Leveler active (unity gain, 0.0 dB)",
      };
    }
    const sign = rounded > 0 ? "+" : "";
    return {
      text: `LVL ${sign}${rounded.toFixed(1)} dB`,
      cls: rounded > 0 ? "boost" : "cut",
      tooltip:
        rounded > 0
          ? `Auto Volume Leveler boosting quiet station by +${rounded.toFixed(1)} dB`
          : `Auto Volume Leveler taming loud station by ${rounded.toFixed(1)} dB`,
    };
  }

  const VOLATILE_QUERY_KEYS = new Set([
    "listenerid",
    "awparams",
    "dist",
    "source",
    "src",
    "utm_source",
    "utm_medium",
    "utm_campaign",
    "_",
  ]);

  function normalizeStreamUrl(rawUrl) {
    const trimmed = String(rawUrl || "").trim();
    if (!trimmed) return "";
    try {
      const u = new URL(trimmed);
      const host = (u.hostname || "").toLowerCase().replace(/^www\./, "");
      const port =
        (u.protocol === "http:" && u.port === "80") ||
        (u.protocol === "https:" && u.port === "443")
          ? ""
          : u.port;
      const path = (u.pathname || "/").replace(/\/+$/, "") || "";
      const keptParams = [];
      for (const [k, v] of u.searchParams.entries()) {
        const lk = k.toLowerCase();
        if (!VOLATILE_QUERY_KEYS.has(lk) && !lk.startsWith("aw_0_1st.")) {
          keptParams.push(`${lk}=${v}`);
        }
      }
      keptParams.sort();
      const qs = keptParams.length ? `?${keptParams.join("&")}` : "";
      return `${host}${port ? `:${port}` : ""}${path.toLowerCase()}${qs}`;
    } catch (_) {
      return trimmed.toLowerCase().replace(/^https?:\/\//, "").replace(/\/+$/, "");
    }
  }

  global.AetherQuality = {
    getFormatMeta,
    formatTelemetry,
    getSourceMeta,
    formatLevelerDb,
    normalizeStreamUrl,
  };
})(window);
