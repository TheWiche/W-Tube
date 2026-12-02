package com.wtube.lite.adblock

/**
 * Generates the document_start script injected natively via WebViewCompat.addDocumentStartJavaScript.
 * Strips ad payloads from YouTube player JSON (preventing pre-roll ads and black-screen timeouts),
 * applies cosmetic CSS rules computed by adblock-rust, and handles residual ad-slot skipping.
 */
object YouTubeAdGuardScript {

    fun buildDocumentStartScript(cosmeticCss: String): String {
        val escapedCss = cosmeticCss
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "")
            .replace("\r", "")

        return """
            (function() {
              if (window.__wtubeLiteAdGuardInstalled) return;
              window.__wtubeLiteAdGuardInstalled = true;

              const AD_KEYS = new Set([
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
                if (!node || typeof node !== "object" || depth > 12) return node;
                if (Array.isArray(node)) {
                  const out = [];
                  for (let i = 0; i < node.length; i++) {
                    const item = node[i];
                    if (item && typeof item === "object") {
                      const keys = Object.keys(item);
                      if ((keys.length === 1 && AD_KEYS.has(keys[0])) ||
                          item.adSlotRenderer ||
                          item.inFeedAdLayoutRenderer) {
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
                  if (AD_KEYS.has(k) || k === "adSlotRenderer" || k === "inFeedAdLayoutRenderer") {
                    delete node[k];
                  } else if (node[k] && typeof node[k] === "object") {
                    node[k] = stripAdsDeep(node[k], depth + 1);
                  }
                }
                return node;
              }

              // 1. Intercept JSON.parse for ytInitialPlayerResponse / inline scripts
              const origJsonParse = JSON.parse;
              JSON.parse = function(text, reviver) {
                const parsed = origJsonParse.call(this, text, reviver);
                try {
                  if (parsed && typeof parsed === "object" &&
                      (parsed.adPlacements || parsed.playerAds || parsed.adSlots || parsed.streamingData)) {
                    stripAdsDeep(parsed, 0);
                  }
                } catch (_) {}
                return parsed;
              };

              // 2. Intercept Response.prototype.json and fetch() for /youtubei/v1/player & /next
              const origRespJson = Response.prototype.json;
              Response.prototype.json = function() {
                const url = this.url || "";
                const promise = origRespJson.call(this);
                if (url.indexOf("/youtubei/v1/player") !== -1 || url.indexOf("/youtubei/v1/next") !== -1) {
                  return promise.then(function(data) {
                    try { return stripAdsDeep(data, 0); } catch (_) { return data; }
                  });
                }
                return promise;
              };

              const origFetch = window.fetch;
              if (typeof origFetch === "function") {
                window.fetch = function(input, init) {
                  const reqUrl = typeof input === "string" ? input : (input && input.url) || "";
                  if (reqUrl.indexOf("/pagead/") !== -1 ||
                      reqUrl.indexOf("/api/stats/ads") !== -1 ||
                      reqUrl.indexOf("/ptracking") !== -1 ||
                      reqUrl.indexOf("/youtubei/v1/ad") !== -1) {
                    return Promise.resolve(new Response("", { status: 204 }));
                  }
                  return origFetch.apply(this, arguments).then(function(resp) {
                    if (reqUrl.indexOf("/youtubei/v1/player") !== -1 ||
                        reqUrl.indexOf("/youtubei/v1/next") !== -1) {
                      try {
                        const clone = resp.clone();
                        return clone.text().then(function(raw) {
                          try {
                            const prefix = raw.startsWith(")]}'") ? ")]}'" : "";
                            const jsonText = prefix ? raw.slice(prefix.length) : raw;
                            const cleaned = stripAdsDeep(origJsonParse(jsonText), 0);
                            return new Response(prefix + JSON.stringify(cleaned), {
                              status: resp.status,
                              statusText: resp.statusText,
                              headers: resp.headers
                            });
                          } catch (_) {
                            return resp;
                          }
                        });
                      } catch (_) {
                        return resp;
                      }
                    }
                    return resp;
                  });
                };
              }

              // 3. Intercept XMLHttpRequest for older YouTube TV / Cobalt player paths
              const origXhrOpen = XMLHttpRequest.prototype.open;
              const origXhrSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.open = function(method, url) {
                this.__wtubeUrl = typeof url === "string" ? url : "";
                return origXhrOpen.apply(this, arguments);
              };
              XMLHttpRequest.prototype.send = function() {
                const targetUrl = this.__wtubeUrl || "";
                if (targetUrl.indexOf("/youtubei/v1/player") !== -1 ||
                    targetUrl.indexOf("/youtubei/v1/next") !== -1) {
                  this.addEventListener("readystatechange", function() {
                    if (this.readyState === 4 && this.status >= 200 && this.status < 300) {
                      try {
                        const raw = this.responseText;
                        if (raw && (raw.indexOf("adPlacements") !== -1 || raw.indexOf("playerAds") !== -1 || raw.indexOf("adSlots") !== -1)) {
                          const prefix = raw.startsWith(")]}'") ? ")]}'" : "";
                          const jsonText = prefix ? raw.slice(prefix.length) : raw;
                          const cleaned = prefix + JSON.stringify(stripAdsDeep(origJsonParse(jsonText), 0));
                          Object.defineProperty(this, "responseText", { configurable: true, value: cleaned });
                          Object.defineProperty(this, "response", { configurable: true, value: cleaned });
                        }
                      } catch (_) {}
                    }
                  });
                }
                return origXhrSend.apply(this, arguments);
              };

              // 4. Intercept initial window.ytInitialPlayerResponse assignment
              try {
                let _ytInitResp = window.ytInitialPlayerResponse;
                if (_ytInitResp && typeof _ytInitResp === "object") {
                  stripAdsDeep(_ytInitResp, 0);
                }
                Object.defineProperty(window, "ytInitialPlayerResponse", {
                  configurable: true,
                  get: function() { return _ytInitResp; },
                  set: function(val) {
                    try { _ytInitResp = stripAdsDeep(val, 0); } catch (_) { _ytInitResp = val; }
                  }
                });
              } catch (_) {}

              // 5. Inject adblock-rust cosmetic CSS + base YouTube ad selectors
              const BASE_CSS = "#player-ads,.ytp-ad-module,.ytp-ad-overlay-container,ytd-ad-slot-renderer,ytm-promoted-sparkles-web-renderer,ytm-companion-slot-renderer,ytm-ad-slot-renderer,ytm-mealbar-promo-renderer,ytlr-ad-overlay,[data-ad-slot-id]{display:none!important;visibility:hidden!important;height:0!important;}";
              const RUST_CSS = "$escapedCss";

              function ensureStyles() {
                if (document.getElementById("__wtube_adblock_css")) return;
                const parent = document.head || document.documentElement;
                if (!parent) return;
                const style = document.createElement("style");
                style.id = "__wtube_adblock_css";
                style.textContent = BASE_CSS + RUST_CSS;
                parent.appendChild(style);
              }

              // 6. Instant residual ad-skipper on <video>
              let mutedByUs = false;
              const SKIP_SELECTORS = [
                ".ytp-ad-skip-button",
                ".ytp-ad-skip-button-modern",
                ".ytp-skip-ad-button",
                "button[class*='skip-ad']",
                "ytlr-skip-button"
              ];
              function checkPlayer() {
                ensureStyles();
                const player = document.querySelector("#movie_player, .html5-video-player");
                const isAd = player && (player.classList.contains("ad-showing") || player.classList.contains("ad-interrupting"));
                const video = player ? player.querySelector("video") : null;
                if (isAd && video) {
                  if (!video.muted) { mutedByUs = true; video.muted = true; }
                  if (Number.isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.1) {
                    try { video.currentTime = video.duration; } catch (_) {}
                  }
                } else if (!isAd && video && mutedByUs) {
                  mutedByUs = false;
                  video.muted = false;
                }
                for (let i = 0; i < SKIP_SELECTORS.length; i++) {
                  const btn = document.querySelector(SKIP_SELECTORS[i]);
                  if (btn && typeof btn.click === "function") btn.click();
                }
              }

              let queued = false;
              const obs = new MutationObserver(function() {
                if (queued) return;
                queued = true;
                requestAnimationFrame(function() { queued = false; checkPlayer(); });
              });
              function bootObserver() {
                const root = document.documentElement || document.body;
                if (!root) { setTimeout(bootObserver, 30); return; }
                ensureStyles();
                obs.observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ["class"] });
                checkPlayer();
              }
              bootObserver();
            })();
        """.trimIndent()
    }
}
