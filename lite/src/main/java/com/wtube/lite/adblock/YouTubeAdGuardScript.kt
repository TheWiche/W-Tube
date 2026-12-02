package com.wtube.lite.adblock

/**
 * Generates the document_start script injected natively via WebViewCompat.addDocumentStartJavaScript.
 * - Disables software AV1 (av01) negotiation so older TV Boxes & phones use hardware H.264/VP9 immediately
 * - Strips ad payloads from YouTube player/get_watch/next JSON (preventing ad-wait black screens)
 * - Returns fast valid 200 JSON stubs for blocked ad telemetry/ad_break calls
 * - Applies cosmetic CSS rules computed by adblock-rust and skips any residual ad slot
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

              // 0. Prefer hardware-accelerated H.264 / VP9 over CPU AV1 (av01) to prevent
              //    long black-screen startup delays and stuttering on older TV Boxes & mobile WebViews.
              function isAv1Mime(mime) {
                if (!mime || typeof mime !== "string") return false;
                const m = mime.toLowerCase();
                return m.indexOf("av01") !== -1 || m.indexOf("video/av1") !== -1;
              }
              try {
                if (typeof MediaSource !== "undefined" && typeof MediaSource.isTypeSupported === "function") {
                  const origIsType = MediaSource.isTypeSupported.bind(MediaSource);
                  MediaSource.isTypeSupported = function(mime) {
                    if (isAv1Mime(mime)) return false;
                    return origIsType(mime);
                  };
                }
                if (typeof HTMLMediaElement !== "undefined" && HTMLMediaElement.prototype.canPlayType) {
                  const origCanPlay = HTMLMediaElement.prototype.canPlayType;
                  HTMLMediaElement.prototype.canPlayType = function(mime) {
                    if (isAv1Mime(mime)) return "";
                    return origCanPlay.call(this, mime);
                  };
                }
                if (navigator.mediaCapabilities && typeof navigator.mediaCapabilities.decodingInfo === "function") {
                  const origDecodingInfo = navigator.mediaCapabilities.decodingInfo.bind(navigator.mediaCapabilities);
                  navigator.mediaCapabilities.decodingInfo = function(config) {
                    const contentType = config && config.video && config.video.contentType;
                    if (isAv1Mime(contentType)) {
                      return Promise.resolve({ supported: false, smooth: false, powerEfficient: false });
                    }
                    return origDecodingInfo(config);
                  };
                }
              } catch (_) {}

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

              function isWatchPayloadUrl(url) {
                return !!url && (
                  url.indexOf("/youtubei/v1/player") !== -1 ||
                  url.indexOf("/youtubei/v1/get_watch") !== -1 ||
                  url.indexOf("/youtubei/v1/next") !== -1
                );
              }

              function isAdFetchUrl(url) {
                return !!url && (
                  url.indexOf("/pagead/") !== -1 ||
                  url.indexOf("/api/stats/ads") !== -1 ||
                  url.indexOf("/ptracking") !== -1 ||
                  url.indexOf("/get_midroll_info") !== -1 ||
                  url.indexOf("/measurement/") !== -1 ||
                  url.indexOf("/youtubei/v1/player/ad_break") !== -1 ||
                  url.indexOf("/youtubei/v1/ad") !== -1
                );
              }

              function stripAdsDeep(node, depth) {
                if (!node || typeof node !== "object" || depth > 14) return node;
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

              function maybeStripParsed(parsed) {
                if (!parsed || typeof parsed !== "object") return parsed;
                if (Array.isArray(parsed)) {
                  if (parsed.length <= 16) {
                    for (let i = 0; i < parsed.length; i++) {
                      const el = parsed[i];
                      if (el && typeof el === "object" &&
                          (el.playerResponse || el.adPlacements || el.playerAds || el.adSlots || el.streamingData)) {
                        return stripAdsDeep(parsed, 0);
                      }
                    }
                  }
                  return parsed;
                }
                if (parsed.adPlacements || parsed.playerAds || parsed.adSlots ||
                    parsed.streamingData || parsed.playerResponse || parsed.adBreakHeartbeatParams) {
                  return stripAdsDeep(parsed, 0);
                }
                return parsed;
              }

              const origJsonParse = JSON.parse;
              function cleanRawResponseText(raw) {
                if (!raw || typeof raw !== "string") return raw;
                if (raw.indexOf("adPlacements") === -1 &&
                    raw.indexOf("playerAds") === -1 &&
                    raw.indexOf("adSlots") === -1 &&
                    raw.indexOf("adBreakHeartbeatParams") === -1) {
                  return raw;
                }
                const prefix = raw.startsWith(")]}'") ? ")]}'" : "";
                const jsonText = prefix ? raw.slice(prefix.length) : raw;
                try {
                  const parsed = origJsonParse(jsonText);
                  return prefix + JSON.stringify(stripAdsDeep(parsed, 0));
                } catch (_) {
                  // Fallback for chunked/multipart /get_watch responses: rename ad keys cleanly in-place
                  return raw.replace(
                    /"(adPlacements|playerAds|adSlots|adBreakHeartbeatParams|adBreakServiceRenderer|instreamAdBreakRenderer)"\s*:/g,
                    '"__wt_no_ad_$1":'
                  );
                }
              }

              // 1. Intercept JSON.parse for ytInitialPlayerResponse / inline scripts / get_watch chunks
              JSON.parse = function(text, reviver) {
                const parsed = origJsonParse.call(this, text, reviver);
                try {
                  return maybeStripParsed(parsed);
                } catch (_) {
                  return parsed;
                }
              };

              // 2. Intercept Response.prototype.json and Response.prototype.text
              const origRespJson = Response.prototype.json;
              Response.prototype.json = function() {
                const url = this.url || "";
                const promise = origRespJson.call(this);
                if (isWatchPayloadUrl(url)) {
                  return promise.then(function(data) {
                    try { return stripAdsDeep(data, 0); } catch (_) { return data; }
                  });
                }
                return promise;
              };

              const origRespText = Response.prototype.text;
              Response.prototype.text = function() {
                const url = this.url || "";
                const promise = origRespText.call(this);
                if (isWatchPayloadUrl(url)) {
                  return promise.then(function(raw) {
                    try { return cleanRawResponseText(raw); } catch (_) { return raw; }
                  });
                }
                return promise;
              };

              // 3. Intercept fetch() for ad endpoints (instant valid 200 {}) & player payloads
              const origFetch = window.fetch;
              if (typeof origFetch === "function") {
                window.fetch = function(input, init) {
                  const reqUrl = typeof input === "string" ? input : (input && input.url) || "";
                  if (isAdFetchUrl(reqUrl)) {
                    return Promise.resolve(new Response("{}", {
                      status: 200,
                      headers: { "Content-Type": "application/json; charset=utf-8" }
                    }));
                  }
                  return origFetch.apply(this, arguments).then(function(resp) {
                    if (isWatchPayloadUrl(reqUrl) && resp && resp.ok) {
                      try {
                        const clone = resp.clone();
                        return clone.text().then(function(raw) {
                          try {
                            const cleanedText = cleanRawResponseText(raw);
                            const headers = new Headers(resp.headers);
                            headers.delete("content-length");
                            headers.delete("content-encoding");
                            const rebuilt = new Response(cleanedText, {
                              status: resp.status,
                              statusText: resp.statusText,
                              headers: headers
                            });
                            try {
                              Object.defineProperty(rebuilt, "url", { value: resp.url || reqUrl });
                            } catch (_) {}
                            return rebuilt;
                          } catch (_) {
                            return resp;
                          }
                        }).catch(function() { return resp; });
                      } catch (_) {
                        return resp;
                      }
                    }
                    return resp;
                  });
                };
              }

              // 4. Intercept XMLHttpRequest for YouTube TV (kabuki) & legacy player paths
              const origXhrOpen = XMLHttpRequest.prototype.open;
              const origXhrSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.open = function(method, url) {
                this.__wtubeUrl = typeof url === "string" ? url : "";
                return origXhrOpen.apply(this, arguments);
              };
              XMLHttpRequest.prototype.send = function() {
                const targetUrl = this.__wtubeUrl || "";
                if (isWatchPayloadUrl(targetUrl)) {
                  this.addEventListener("readystatechange", function() {
                    if (this.readyState === 4 && this.status >= 200 && this.status < 300) {
                      try {
                        const rt = this.responseType || "";
                        if (rt === "json") {
                          const obj = this.response;
                          if (obj && typeof obj === "object") {
                            stripAdsDeep(obj, 0);
                          }
                        } else if (rt === "" || rt === "text") {
                          const raw = this.responseText;
                          const cleaned = cleanRawResponseText(raw);
                          if (cleaned !== raw) {
                            Object.defineProperty(this, "responseText", { configurable: true, value: cleaned });
                            Object.defineProperty(this, "response", { configurable: true, value: cleaned });
                          }
                        }
                      } catch (_) {}
                    }
                  });
                }
                return origXhrSend.apply(this, arguments);
              };

              // 5. Intercept initial window.ytInitialPlayerResponse assignment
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

              // 6. Inject adblock-rust cosmetic CSS + base YouTube ad selectors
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

              // 7. Instant residual ad-skipper on <video>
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
                const player = document.querySelector("#movie_player, #ytlr-player__player-container-player, .html5-video-player");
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
