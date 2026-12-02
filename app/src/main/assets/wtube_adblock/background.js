"use strict";

const AD_BLOCK_URLS = [
  "*://*.doubleclick.net/*",
  "*://*.googlesyndication.com/*",
  "*://*.googleadservices.com/*",
  "*://*.youtube.com/pagead/*",
  "*://*.youtube.com/api/stats/ads*",
  "*://*.youtube.com/ptracking*",
  "*://*.youtube.com/get_midroll_info*",
  "*://*.youtube.com/youtubei/v1/ad*"
];

const AD_JSON_KEYS = new Set([
  "adPlacements",
  "playerAds",
  "adSlots",
  "adBreakHeartbeatParams",
  "adBreakServiceRenderer",
  "linearAdSequenceRenderer",
  "instreamAdBreakRenderer",
  "playerLegacyDesktopWatchAdsRenderer",
  "promotedSparklesWebRenderer",
  "promotedSparklesTextSearchRenderer",
  "displayAdRenderer",
  "bannerPromoRenderer",
  "statementBannerRenderer",
  "actionCompanionAdRenderer",
  "carouselAdRenderer",
  "brandVideoSingletonRenderer",
  "mealbarPromoRenderer",
  "sparkleCardRenderer"
]);

function stripAdsDeep(node, depth) {
  if (!node || typeof node !== "object" || depth > 14) {
    return node;
  }
  if (Array.isArray(node)) {
    const out = [];
    for (let i = 0; i < node.length; i++) {
      const item = node[i];
      if (item && typeof item === "object") {
        let isPureAdWrapper = false;
        const keys = Object.keys(item);
        if (keys.length === 1 && AD_JSON_KEYS.has(keys[0])) {
          isPureAdWrapper = true;
        } else if (item.adSlotRenderer || item.inFeedAdLayoutRenderer) {
          isPureAdWrapper = true;
        }
        if (isPureAdWrapper) {
          continue;
        }
        out.push(stripAdsDeep(item, depth + 1));
      } else {
        out.push(item);
      }
    }
    return out;
  }

  const keys = Object.keys(node);
  for (let i = 0; i < keys.length; i++) {
    const k = keys[i];
    if (AD_JSON_KEYS.has(k) || k === "adSlotRenderer" || k === "inFeedAdLayoutRenderer") {
      delete node[k];
    } else if (node[k] && typeof node[k] === "object") {
      node[k] = stripAdsDeep(node[k], depth + 1);
    }
  }
  return node;
}

browser.webRequest.onBeforeRequest.addListener(
  () => ({ cancel: true }),
  { urls: AD_BLOCK_URLS },
  ["blocking"]
);

browser.webRequest.onBeforeRequest.addListener(
  (details) => {
    if (typeof browser.webRequest.filterResponseData !== "function") {
      return {};
    }
    const filter = browser.webRequest.filterResponseData(details.requestId);
    const chunks = [];

    filter.ondata = (event) => {
      chunks.push(new Uint8Array(event.data));
    };

    filter.onstop = () => {
      let totalLength = 0;
      for (let i = 0; i < chunks.length; i++) {
        totalLength += chunks[i].length;
      }
      const combined = new Uint8Array(totalLength);
      let offset = 0;
      for (let i = 0; i < chunks.length; i++) {
        combined.set(chunks[i], offset);
        offset += chunks[i].length;
      }

      try {
        const decoder = new TextDecoder("utf-8");
        let text = decoder.decode(combined);
        const prefix = text.startsWith(")]}'") ? ")]}'" : "";
        if (prefix) {
          text = text.slice(prefix.length);
        }
        const parsed = JSON.parse(text);
        const cleaned = stripAdsDeep(parsed, 0);
        const serialized = prefix + JSON.stringify(cleaned);
        filter.write(new TextEncoder().encode(serialized));
      } catch (_) {
        filter.write(combined);
      }
      filter.close();
    };

    filter.onerror = () => {
      try {
        filter.close();
      } catch (_) {}
    };

    return {};
  },
  {
    urls: [
      "*://*.youtube.com/youtubei/v1/player*",
      "*://*.youtube.com/youtubei/v1/next*"
    ]
  },
  ["blocking"]
);
