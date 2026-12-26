package com.wtube.lite.adblock

import com.wtube.lite.config.UiAppearanceOptions

/**
 * Generates the document_start script injected natively via WebViewCompat.addDocumentStartJavaScript.
 * - Disables software AV1 (av01) negotiation so older TV Boxes & phones use hardware H.264/VP9 immediately
 * - Strips ad payloads from YouTube player/get_watch/next JSON (preventing ad-wait black screens)
 * - Returns fast valid 200 JSON stubs for blocked ad telemetry/ad_break calls
 * - Applies cosmetic CSS rules computed by adblock-rust and skips any residual ad slot
 * - Applies W-Tube custom UI theme (OLED / Midnight / Classic), Shorts filter, clean UI, and playback speed
 */
object YouTubeAdGuardScript {

    fun buildUiConfigJson(options: UiAppearanceOptions): String {
        val bg = escapeJsString(options.theme.bgHex)
        val surface = escapeJsString(options.theme.surfaceHex)
        val accent = escapeJsString(options.theme.accentHex)
        val glow = escapeJsString(options.theme.accentGlowCss)
        val themeId = escapeJsString(options.theme.id)
        return """{"themeId":"$themeId","bgHex":"$bg","surfaceHex":"$surface","accentHex":"$accent","accentGlowCss":"$glow","hideShorts":${options.hideShorts},"videoOnly":${options.videoOnly},"cleanInterface":${options.cleanInterface},"playbackSpeed":${options.playbackSpeed},"backgroundPlayback":${options.backgroundPlayback}}"""
    }

    private fun escapeJsString(raw: String): String = raw
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "")
        .replace("\r", "")

    fun buildDocumentStartScript(
        cosmeticCss: String,
        uiOptions: UiAppearanceOptions = UiAppearanceOptions()
    ): String {
        val escapedCss = escapeJsString(cosmeticCss)
        val initialUiJson = buildUiConfigJson(uiOptions)

        return """
            (function() {
              if (window.__wtubeLiteAdGuardInstalled) return;
              window.__wtubeLiteAdGuardInstalled = true;
              let currentUiConfig = $initialUiJson;
              let appInBackground = false;
              let explicitUserPause = false;
              let lastBgResumeAttemptMs = 0;
              let lastUserInteractionMs = 0;

              // 0a. Keep Page Visibility "visible" when background playback is enabled so YouTube
              //     does not auto-pause when the screen turns off or the user switches apps.
              try {
                const origDocAddListener = Document.prototype.addEventListener;
                const origWinAddListener = window.addEventListener;
                const markUserTap = function() { lastUserInteractionMs = Date.now(); };
                origDocAddListener.call(document, "pointerdown", markUserTap, true);
                origDocAddListener.call(document, "touchstart", markUserTap, true);
                origDocAddListener.call(document, "mousedown", markUserTap, true);
                origDocAddListener.call(document, "keydown", markUserTap, true);

                const origHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, "hidden");
                const origVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, "visibilityState");
                Object.defineProperty(Document.prototype, "hidden", {
                  configurable: true,
                  get: function() {
                    if (currentUiConfig.backgroundPlayback) return false;
                    return origHiddenDesc && origHiddenDesc.get ? origHiddenDesc.get.call(this) : false;
                  }
                });
                Object.defineProperty(Document.prototype, "visibilityState", {
                  configurable: true,
                  get: function() {
                    if (currentUiConfig.backgroundPlayback) return "visible";
                    return origVisDesc && origVisDesc.get ? origVisDesc.get.call(this) : "visible";
                  }
                });
                Document.prototype.addEventListener = function(type, listener, options) {
                  if (currentUiConfig.backgroundPlayback &&
                      (type === "visibilitychange" || type === "webkitvisibilitychange" || type === "freeze")) {
                    return;
                  }
                  return origDocAddListener.call(this, type, listener, options);
                };
                window.addEventListener = function(type, listener, options) {
                  if (currentUiConfig.backgroundPlayback &&
                      (type === "visibilitychange" || type === "webkitvisibilitychange" || type === "pagehide" || type === "freeze")) {
                    return;
                  }
                  return origWinAddListener.call(this, type, listener, options);
                };
              } catch (_) {}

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
                "promotedVideoRenderer",
                "compactPromotedVideoRenderer",
                "searchPyvRenderer",
                "brandVideoShelfRenderer",
                "fullWidthPortraitAdRenderer",
                "squareImageAdRenderer",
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

              function isAdObjectNode(obj) {
                if (!obj || typeof obj !== "object") return false;
                if (obj.adSlotRenderer || obj.inFeedAdLayoutRenderer ||
                    obj.promotedVideoRenderer || obj.compactPromotedVideoRenderer ||
                    obj.promotedSparklesWebRenderer || obj.searchPyvRenderer) {
                  return true;
                }
                const richContent = obj.richItemRenderer && obj.richItemRenderer.content;
                if (richContent && typeof richContent === "object" &&
                    (richContent.adSlotRenderer || richContent.inFeedAdLayoutRenderer || richContent.promotedVideoRenderer)) {
                  return true;
                }
                const keys = Object.keys(obj);
                return keys.length === 1 && AD_KEYS.has(keys[0]);
              }

              function stripAdsDeep(node, depth) {
                if (!node || typeof node !== "object" || depth > 16) return node;
                if (Array.isArray(node)) {
                  const out = [];
                  for (let i = 0; i < node.length; i++) {
                    const item = node[i];
                    if (item && typeof item === "object") {
                      if (isAdObjectNode(item)) {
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
                          (el.playerResponse || el.adPlacements || el.playerAds || el.adSlots ||
                           el.streamingData || el.contents || el.onResponseReceivedActions)) {
                        return stripAdsDeep(parsed, 0);
                      }
                    }
                  }
                  return parsed;
                }
                if (parsed.adPlacements || parsed.playerAds || parsed.adSlots ||
                    parsed.streamingData || parsed.playerResponse || parsed.adBreakHeartbeatParams ||
                    parsed.contents || parsed.onResponseReceivedActions ||
                    parsed.onResponseReceivedCommands || parsed.continuationContents) {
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
                    raw.indexOf("adBreakHeartbeatParams") === -1 &&
                    raw.indexOf("adSlotRenderer") === -1 &&
                    raw.indexOf("inFeedAdLayoutRenderer") === -1 &&
                    raw.indexOf("promotedVideoRenderer") === -1) {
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
                    /"(adPlacements|playerAds|adSlots|adBreakHeartbeatParams|adBreakServiceRenderer|instreamAdBreakRenderer|adSlotRenderer|inFeedAdLayoutRenderer)"\s*:/g,
                    '"__wt_no_ad_$1":'
                  );
                }
              }

              // 1. Intercept JSON.parse for ytInitialPlayerResponse / ytInitialData / inline scripts / get_watch chunks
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

              // 3. Intercept fetch() for ad endpoints (instant valid 200 {}) & player/feed payloads.
              //    The body is handed over as it downloads: waiting for all of it delayed video start.
              //    Only player ad keys are renamed in flight; feed ad cards are removed by the
              //    JSON.parse / Response hooks above, which see complete objects.
              const PLAYER_AD_KEYS = [
                "adPlacements", "playerAds", "adSlots", "adBreakHeartbeatParams",
                "adBreakServiceRenderer", "instreamAdBreakRenderer"
              ];
              const PLAYER_AD_KEY_RE = new RegExp('"(' + PLAYER_AD_KEYS.join("|") + ')"\\s*:', "g");

              // Index from which the tail of a chunk could be an ad key cut in half.
              function partialKeyStart(text) {
                for (let i = Math.max(0, text.length - 40); i < text.length; i++) {
                  if (text[i] !== '"') continue;
                  const rest = text.slice(i + 1);
                  const mayBeKey = PLAYER_AD_KEYS.some(function(key) {
                    if (rest.length <= key.length) return key.startsWith(rest);
                    return rest.startsWith(key + '"') && rest.slice(key.length + 1).trim() === "";
                  });
                  if (mayBeKey) return i;
                }
                return text.length;
              }

              function streamWithoutPlayerAds(body) {
                const decoder = new TextDecoder();
                const encoder = new TextEncoder();
                let pending = "";
                function emit(controller, text, isLast) {
                  pending = (pending + text).replace(PLAYER_AD_KEY_RE, '"__wt_no_ad_$1":');
                  const cut = isLast ? pending.length : partialKeyStart(pending);
                  if (cut > 0) controller.enqueue(encoder.encode(pending.slice(0, cut)));
                  pending = pending.slice(cut);
                }
                return body.pipeThrough(new TransformStream({
                  transform: function(chunk, controller) {
                    emit(controller, decoder.decode(chunk, { stream: true }), false);
                  },
                  flush: function(controller) { emit(controller, decoder.decode(), true); }
                }));
              }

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
                    if (!isWatchPayloadUrl(reqUrl) || !resp || !resp.ok || !resp.body ||
                        typeof TransformStream !== "function") {
                      return resp;
                    }
                    try {
                      const headers = new Headers(resp.headers);
                      headers.delete("content-length");
                      headers.delete("content-encoding");
                      const rebuilt = new Response(streamWithoutPlayerAds(resp.body), {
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

              // 6. Inject adblock-rust cosmetic CSS + base YouTube ad selectors + W-Tube UI styling
              const BASE_CSS = "#player-ads,.ytp-ad-module,.ytp-ad-overlay-container,ytd-ad-slot-renderer,ytm-promoted-sparkles-web-renderer,ytm-companion-slot-renderer,ytm-ad-slot-renderer,ytm-promoted-video-renderer,ytm-mealbar-promo-renderer,ytlr-ad-overlay,ad-badge-view-model,[data-ad-slot-id],[data-wtube-ad-card='1']{display:none!important;visibility:hidden!important;height:0!important;margin:0!important;padding:0!important;}";
              const RUST_CSS = "$escapedCss";
              let appPaintedNotified = false;

              function buildCustomUiCss(cfg) {
                const isOledOrMidnight = cfg.themeId === "oled" || cfg.themeId === "midnight";
                let css = ":root{--wt-bg:" + cfg.bgHex + ";--wt-surface:" + cfg.surfaceHex + ";--wt-accent:" + cfg.accentHex + ";--wt-accent-glow:" + cfg.accentGlowCss + ";}";
                // CRITICAL for YouTube TV: never paint opaque backgrounds over ytlr-app/ytlr-watch-page/video punch-through!
                css += "ytlr-browse-page,ytlr-search-page,ytlr-surface-background,ytm-app,#app,#page-manager,header.ghost-header{background-color:var(--wt-bg)!important;box-shadow:none!important;}";
                css += "ytlr-watch-page,#ytlr-player__player-container-player,.html5-video-player,.html5-video-container,video{background-color:transparent!important;}";
                css += "html.__wtube-tv-watch,html.__wtube-tv-watch body,html.__wtube-tv-watch ytlr-app{background-color:transparent!important;}";
                if (isOledOrMidnight) {
                  css += "ytm-mobile-topbar-renderer,ytm-pivot-bar-renderer{background-color:var(--wt-bg)!important;border-color:rgba(255,255,255,0.08)!important;}";
                }
                // TV & Mobile modern card corners + custom focus glow + accent progress bars
                css += "ytlr-thumbnail-details,ytlr-thumbnail-details img,.ytm-media-item-thumbnail-container,ytm-thumbnail-cover{border-radius:12px!important;overflow:hidden!important;}";
                css += "ytlr-tile-renderer[focused],ytlr-focused-item-outline,[data-wtube-focused='1']{box-shadow:0 0 0 2px var(--wt-accent),0 8px 24px var(--wt-accent-glow)!important;border-radius:14px!important;}";
                css += ".ytp-play-progress,.ytp-scrubber-button,.ytm-progress-bar-played,.progress-bar-played,ytlr-progress-bar .ytlr-progress-bar__played{background-color:var(--wt-accent)!important;}";
                css += "ytlr-progress-bar .ytlr-progress-bar__scrubber{background-color:var(--wt-accent)!important;box-shadow:0 0 10px var(--wt-accent-glow)!important;}";
                css += ".ytp-chrome-bottom,.player-controls-bottom{backdrop-filter:blur(8px);-webkit-backdrop-filter:blur(8px);}";
                // Subtle W-Tube micro-badge next to YouTube logo without shifting interactive controls
                css += "ytm-logo::after,ytlr-logo-entity::after{content:'W';display:inline-flex;align-items:center;justify-content:center;margin-left:6px;padding:1px 6px;border-radius:999px;background:var(--wt-accent);color:#fff;font-size:10px;font-weight:800;letter-spacing:0.06em;vertical-align:middle;line-height:1.3;}";
                // Always hide Open App / Abrir app buttons & external app promos inside W-Tube
                css += "ytm-open-app-promo-renderer,a[href^='intent://'],a[href*='youtube.app.goo.gl'],a[href*='play.google.com/store/apps/details?id=com.google.android.youtube'],[data-wtube-openapp='1']{display:none!important;width:0!important;height:0!important;overflow:hidden!important;margin:0!important;padding:0!important;}";
                // Clean interface rules (hides Premium promos, mealbars, surveys, broken download/upsell clutter)
                if (cfg.cleanInterface) {
                  css += "ytm-mealbar-promo-renderer,ytlr-mealbar-promo-renderer,ytm-statement-banner-renderer,ytd-banner-promo-renderer,ytm-brand-video-shelf-renderer,ytlr-promo-banner-renderer,ytlr-toast-renderer[data-promo],ytm-clarification-renderer,ytm-info-panel-container-renderer,ytm-merch-shelf-renderer,[data-wtube-clutter='1']{display:none!important;height:0!important;margin:0!important;padding:0!important;}";
                }
                // Hide Shorts rules (live-toggleable without reload)
                if (cfg.hideShorts) {
                  css += "ytm-reel-shelf-renderer,ytm-shorts-lockup-view-model,ytd-reel-shelf-renderer,ytd-rich-shelf-renderer[is-shorts],[data-wtube-shorts='1']{display:none!important;height:0!important;margin:0!important;padding:0!important;}";
                }
                // Video-only watch page: the player and the videos up next, nothing else
                if (cfg.videoOnly) {
                  css += "ytm-watch ytm-slim-video-metadata-section-renderer,ytm-watch ytm-comments-entry-point-header-renderer,ytm-watch ytm-comments-entry-point-teaser-renderer,ytm-watch ytm-comment-section-renderer,ytm-watch [section-identifier='comments-entry-point'],ytm-watch yt-video-metadata-carousel-view-model,ytm-watch ytm-related-chip-cloud-renderer,ytm-watch ytm-merch-shelf-renderer,ytm-watch ytm-reel-shelf-renderer,[data-wtube-extra='1']{display:none!important;}";
                }
                // Floating Miniplayer isolation mode for m.youtube.com
                css += "html.__wtube-mini-mode,html.__wtube-mini-mode body{overflow:hidden!important;background:#000!important;}";
                css += "html.__wtube-mini-mode #player-container-id,html.__wtube-mini-mode #movie_player{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;z-index:2147483647!important;margin:0!important;padding:0!important;background:#000!important;}";
                css += "html.__wtube-mini-mode #player-container-id video,html.__wtube-mini-mode #movie_player video{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;object-fit:cover!important;}";
                css += "html.__wtube-mini-mode ytm-mobile-topbar-renderer,html.__wtube-mini-mode ytm-pivot-bar-renderer,html.__wtube-mini-mode #below,html.__wtube-mini-mode .ytp-chrome-bottom,html.__wtube-mini-mode .player-controls-content{display:none!important;}";
                return css;
              }

              let uiCss = "";
              let uiCssConfig = null;
              function ensureStyles() {
                const parent = document.head || document.documentElement;
                if (!parent) return;
                if (document.documentElement) {
                  const isTvWatch = location.pathname.indexOf("/tv") === 0 && !!document.querySelector("ytlr-watch-page");
                  document.documentElement.classList.toggle("__wtube-tv-watch", isTvWatch);
                }
                if (!document.getElementById("__wtube_adblock_css")) {
                  const style = document.createElement("style");
                  style.id = "__wtube_adblock_css";
                  style.textContent = BASE_CSS + RUST_CSS;
                  parent.appendChild(style);
                }
                let uiStyle = document.getElementById("__wtube_custom_ui_css");
                if (!uiStyle) {
                  uiStyle = document.createElement("style");
                  uiStyle.id = "__wtube_custom_ui_css";
                  parent.appendChild(uiStyle);
                }
                if (uiCssConfig !== currentUiConfig) {
                  uiCssConfig = currentUiConfig;
                  uiCss = buildCustomUiCss(currentUiConfig);
                }
                if (uiStyle.textContent !== uiCss) {
                  uiStyle.textContent = uiCss;
                }
              }

              function syncDynamicDomFilters() {
                // 1. Always hide "Abrir app" / "Open app" header & promo buttons
                const appLinks = document.querySelectorAll(
                  "ytm-mobile-topbar-renderer a,ytm-mobile-topbar-renderer button,ytm-button-renderer,a.ytm-open-app-button,yt-button-view-model button,yt-button-view-model a"
                );
                for (let i = 0; i < appLinks.length; i++) {
                  const el = appLinks[i];
                  const txt = ((el.getAttribute("aria-label") || "") + " " + (el.textContent || "")).trim().toLowerCase();
                  if (txt === "abrir app" || txt === "open app" || txt === "abrir la app" ||
                      txt === "usar la app" || txt === "use app" || txt === "get app" ||
                      txt === "abrir en la app" || txt === "open in app") {
                    const host = el.closest("ytm-button-renderer,yt-button-view-model") || el;
                    host.setAttribute("data-wtube-openapp", "1");
                  }
                }

                // 2. Always hide Sponsored / Patrocinado ad cards in Home & Search feeds (leaf cards only!)
                const feedCards = document.querySelectorAll(
                  "ytm-rich-item-renderer,ytm-video-with-context-renderer,ytm-compact-video-renderer,ytlr-tile-renderer"
                );
                for (let i = 0; i < feedCards.length; i++) {
                  const card = feedCards[i];
                  if (card.getAttribute("data-wtube-ad-card") === "1") continue;
                  if (card.querySelector("ytm-ad-slot-renderer,ad-badge-view-model,.badge-style-type-ad,[data-ad-slot-id],ytm-promoted-video-renderer,ytm-promoted-sparkles-web-renderer")) {
                    card.setAttribute("data-wtube-ad-card", "1");
                    continue;
                  }
                  const badges = card.querySelectorAll("yt-badge-view-model,.yt-badge-shape__text,.badge-style-type-ad,ytm-badge-and-byline-renderer span");
                  for (let j = 0; j < badges.length; j++) {
                    const bTxt = (badges[j].textContent || "").trim().toLowerCase();
                    if (bTxt === "patrocinado" || bTxt === "sponsored" || bTxt === "anuncio" || bTxt === "patrocinada") {
                      card.setAttribute("data-wtube-ad-card", "1");
                      break;
                    }
                  }
                }

                // 3. Tag Shorts shelves/tabs/cards safely across all WebView versions
                if (currentUiConfig.hideShorts) {
                  const shortsLinks = document.querySelectorAll("a[href*='/shorts/']");
                  for (let i = 0; i < shortsLinks.length; i++) {
                    const card = shortsLinks[i].closest("ytm-rich-item-renderer,ytm-video-with-context-renderer,ytm-compact-video-renderer,ytlr-tile-renderer,ytm-reel-shelf-renderer");
                    if (card) card.setAttribute("data-wtube-shorts", "1");
                  }
                  const pivotItems = document.querySelectorAll("ytm-pivot-bar-item-renderer,ytlr-guide-entry-renderer");
                  for (let i = 0; i < pivotItems.length; i++) {
                    const el = pivotItems[i];
                    const txt = (el.textContent || "").trim().toLowerCase();
                    if (txt === "shorts") {
                      el.setAttribute("data-wtube-shorts", "1");
                    }
                  }
                  const shelves = document.querySelectorAll("ytlr-shelf-renderer,ytm-item-section-renderer,ytm-rich-section-renderer");
                  for (let i = 0; i < shelves.length; i++) {
                    const s = shelves[i];
                    if (s.querySelector("ytm-reel-shelf-renderer,ytm-shorts-lockup-view-model,a[href*='/shorts/']") &&
                        (s.textContent || "").toLowerCase().indexOf("shorts") !== -1) {
                      s.setAttribute("data-wtube-shorts", "1");
                    }
                  }
                } else {
                  const tagged = document.querySelectorAll("[data-wtube-shorts='1']");
                  for (let i = 0; i < tagged.length; i++) {
                    tagged[i].removeAttribute("data-wtube-shorts");
                  }
                }

                // 4. Video-only: tag the wrappers left around the hidden blocks. A section that
                // holds videos is never tagged, so the up-next list cannot disappear with them.
                if (currentUiConfig.videoOnly) {
                  const panels = document.querySelectorAll("ytm-watch .single-column-watch-next-modern-panels");
                  for (let i = 0; i < panels.length; i++) {
                    const panel = panels[i];
                    const holdsVideos = panel.getAttribute("section-identifier") === "related-items" ||
                      !!panel.querySelector("ytm-video-with-context-renderer,ytm-compact-video-renderer,ytm-playlist-panel-renderer,yt-lockup-view-model,a[href*='/watch']");
                    if (holdsVideos) {
                      panel.removeAttribute("data-wtube-extra");
                    } else {
                      panel.setAttribute("data-wtube-extra", "1");
                    }
                  }
                } else {
                  const extras = document.querySelectorAll("[data-wtube-extra='1']");
                  for (let i = 0; i < extras.length; i++) {
                    extras[i].removeAttribute("data-wtube-extra");
                  }
                }

                // 5. Tag non-functional download / Premium upsell buttons when cleanInterface is on
                if (currentUiConfig.cleanInterface) {
                  const clutterBtns = document.querySelectorAll("ytm-button-renderer button,ytm-download-button-renderer");
                  for (let i = 0; i < clutterBtns.length; i++) {
                    const b = clutterBtns[i];
                    const label = ((b.getAttribute("aria-label") || "") + " " + (b.textContent || "")).toLowerCase();
                    if (label.indexOf("descargar") !== -1 || label.indexOf("download") !== -1 || label.indexOf("prueba premium") !== -1) {
                      const host = b.closest("ytm-download-button-renderer,ytm-button-renderer") || b;
                      host.setAttribute("data-wtube-clutter", "1");
                    }
                  }
                }
              }

              // The DOM filters scan the whole page, so they run at most once per interval.
              // Ad skipping and media controls stay on every frame.
              const DOM_FILTER_INTERVAL_MS = 250;
              let lastDomFilterMs = 0;
              let domFilterTimer = null;
              function runDomFilters() {
                domFilterTimer = null;
                lastDomFilterMs = Date.now();
                syncDynamicDomFilters();
              }
              function scheduleDomFilters() {
                if (domFilterTimer !== null) return;
                const wait = lastDomFilterMs + DOM_FILTER_INTERVAL_MS - Date.now();
                if (wait <= 0) {
                  runDomFilters();
                } else {
                  domFilterTimer = setTimeout(runDomFilters, Math.min(wait, DOM_FILTER_INTERVAL_MS));
                }
              }

              window.__wtubeSetMiniMode = function(enabled) {
                if (!document.documentElement) return;
                document.documentElement.classList.toggle("__wtube-mini-mode", !!enabled);
              };

              window.__wtubeTogglePlayPause = function() {
                const v = document.querySelector("#movie_player video, video");
                if (!v) return false;
                if (v.paused) {
                  explicitUserPause = false;
                  v.play();
                  return true;
                }
                explicitUserPause = true;
                v.pause();
                return false;
              };

              function extractVideoId() {
                try {
                  const u = new URL(location.href);
                  const v = u.searchParams.get("v");
                  if (v) return v;
                  const m = u.pathname.match(/\/shorts\/([A-Za-z0-9_-]{6,})/);
                  if (m) return m[1];
                  if (u.hash && u.hash.indexOf("v=") !== -1) {
                    const hm = u.hash.match(/[?&]v=([A-Za-z0-9_-]{6,})/);
                    if (hm) return hm[1];
                  }
                } catch (_) {}
                return "";
              }

              function readCurrentMetadata() {
                const msMeta = navigator.mediaSession && navigator.mediaSession.metadata;
                let title = (msMeta && msMeta.title) ? String(msMeta.title).trim() : "";
                let artist = (msMeta && msMeta.artist) ? String(msMeta.artist).trim() : "";
                let artworkUrl = "";
                if (msMeta && Array.isArray(msMeta.artwork) && msMeta.artwork.length > 0) {
                  artworkUrl = msMeta.artwork[msMeta.artwork.length - 1].src || "";
                }
                if (!title) {
                  const titleEl = document.querySelector("h2.slim-video-information-title,.ytlr-video-title,#ytlr-player__title,h1.ytd-watch-metadata");
                  title = titleEl ? (titleEl.textContent || "").trim() : "";
                }
                if (!title) {
                  title = (document.title || "").replace(/\s*-\s*YouTube$/i, "").trim();
                }
                if (!artist) {
                  const artistEl = document.querySelector(".slim-owner-icon-and-title,ytm-slim-owner-renderer .ytm-channel-name,#ytlr-player__channel-name,ytd-channel-name");
                  artist = artistEl ? (artistEl.textContent || "").trim() : "";
                }
                if (!artworkUrl) {
                  const vid = extractVideoId();
                  if (vid) artworkUrl = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
                }
                return { title: title, artist: artist || "YouTube", artworkUrl: artworkUrl };
              }

              let lastSentMediaSig = "";
              let lastSentPosBucket = -1;
              function reportMediaState(force) {
                if (!window.__wtubeBridge || typeof window.__wtubeBridge.onMediaState !== "function") return;
                const player = document.querySelector("#movie_player, #ytlr-player__player-container-player, .html5-video-player");
                const isAd = player && (player.classList.contains("ad-showing") || player.classList.contains("ad-interrupting"));
                if (isAd) return;
                const video = (player ? player.querySelector("video") : null) || document.querySelector("video");
                if (!video) return;

                const isPlaying = !video.paused && !video.ended && video.readyState >= 2;
                const meta = readCurrentMetadata();
                const durationMs = Number.isFinite(video.duration) && video.duration > 0 ? Math.round(video.duration * 1000) : 0;
                const positionMs = Number.isFinite(video.currentTime) && video.currentTime >= 0 ? Math.round(video.currentTime * 1000) : 0;
                const speed = Number(video.playbackRate) || 1.0;
                const posBucket = Math.floor(positionMs / 4000);
                const sig = [isPlaying ? 1 : 0, meta.title, meta.artist, meta.artworkUrl, durationMs, speed].join("|");
                if (!force && sig === lastSentMediaSig && posBucket === lastSentPosBucket) return;
                lastSentMediaSig = sig;
                lastSentPosBucket = posBucket;
                try {
                  window.__wtubeBridge.onMediaState(isPlaying, meta.title, meta.artist, meta.artworkUrl, durationMs, positionMs, speed);
                } catch (_) {}
              }

              let hookedVideoEl = null;
              function bindVideoMediaListeners(video) {
                if (!video || hookedVideoEl === video) return;
                hookedVideoEl = video;
                video.addEventListener("play", function() {
                  explicitUserPause = false;
                  reportMediaState(true);
                });
                video.addEventListener("playing", function() {
                  explicitUserPause = false;
                  reportMediaState(true);
                });
                video.addEventListener("pause", function() {
                  const now = Date.now();
                  const recentUserTap = (now - lastUserInteractionMs) < 900;
                  if (!appInBackground && recentUserTap) {
                    explicitUserPause = true;
                  }
                  if (appInBackground && currentUiConfig.backgroundPlayback && !explicitUserPause && !video.ended) {
                    if (now - lastBgResumeAttemptMs > 300) {
                      lastBgResumeAttemptMs = now;
                      setTimeout(function() {
                        if (!explicitUserPause && video.paused && !video.ended) {
                          try { video.play().catch(function() {}); } catch (_) {}
                        }
                      }, 80);
                      return;
                    }
                  }
                  reportMediaState(true);
                });
                video.addEventListener("seeked", function() { reportMediaState(true); });
                video.addEventListener("loadedmetadata", function() { reportMediaState(true); });
                video.addEventListener("timeupdate", function() { reportMediaState(false); });
                video.addEventListener("ended", function() {
                  explicitUserPause = true;
                  reportMediaState(true);
                });
              }

              window.__wtubeOnBackground = function(inBg) {
                appInBackground = !!inBg;
                if (!appInBackground || !currentUiConfig.backgroundPlayback) return;
                const v = document.querySelector("#movie_player video, video");
                if (v && !explicitUserPause && !v.ended) {
                  setTimeout(function() {
                    if (!explicitUserPause && v.paused && !v.ended) {
                      try { v.play().catch(function() {}); } catch (_) {}
                    }
                  }, 140);
                  setTimeout(function() {
                    if (!explicitUserPause && v.paused && !v.ended) {
                      try { v.play().catch(function() {}); } catch (_) {}
                    }
                  }, 420);
                }
              };

              window.__wtubeMediaAction = function(action, value) {
                const v = document.querySelector("#movie_player video, video");
                if (action === "play") {
                  explicitUserPause = false;
                  if (v) { try { v.play().catch(function() {}); } catch (_) {} }
                  reportMediaState(true);
                } else if (action === "pause" || action === "stop") {
                  explicitUserPause = true;
                  if (v) { try { v.pause(); } catch (_) {} }
                  reportMediaState(true);
                } else if (action === "toggle") {
                  window.__wtubeTogglePlayPause();
                  reportMediaState(true);
                } else if (action === "seek" && v) {
                  const targetSec = Math.max(0, Number(value) / 1000);
                  if (Number.isFinite(targetSec)) {
                    try { v.currentTime = targetSec; } catch (_) {}
                  }
                  reportMediaState(true);
                } else if (action === "next") {
                  const nextBtn = document.querySelector(".ytp-next-button,button[aria-label*='Siguiente'],button[aria-label*='Next'],ytlr-next-button");
                  if (nextBtn && typeof nextBtn.click === "function") {
                    nextBtn.click();
                  } else if (v) {
                    const dur = Number.isFinite(v.duration) ? v.duration : v.currentTime + 10;
                    try { v.currentTime = Math.min(dur, v.currentTime + 10); } catch (_) {}
                  }
                  reportMediaState(true);
                } else if (action === "prev") {
                  const prevBtn = document.querySelector(".ytp-prev-button,button[aria-label*='Anterior'],button[aria-label*='Previous']");
                  if (v && v.currentTime > 4) {
                    try { v.currentTime = Math.max(0, v.currentTime - 10); } catch (_) {}
                  } else if (prevBtn && typeof prevBtn.click === "function") {
                    prevBtn.click();
                  } else if (v) {
                    try { v.currentTime = 0; } catch (_) {}
                  }
                  reportMediaState(true);
                }
              };

              function checkAppPainted() {
                if (appPaintedNotified) return;
                const readyNode = document.querySelector(
                  "ytlr-tile-renderer,ytlr-browse-page ytlr-shelf-renderer,ytlr-watch-page,#movie_player video,ytm-rich-item-renderer,ytm-video-with-context-renderer,ytm-watch-flexy,form[action*='signin']"
                );
                if (readyNode) {
                  appPaintedNotified = true;
                  try {
                    if (window.__wtubeBridge && typeof window.__wtubeBridge.notifyAppPainted === "function") {
                      window.__wtubeBridge.notifyAppPainted();
                    }
                  } catch (_) {}
                }
              }

              window.__wtubeApplyUiConfig = function(nextCfg) {
                if (!nextCfg || typeof nextCfg !== "object") return;
                currentUiConfig = nextCfg;
                ensureStyles();
                syncDynamicDomFilters();
                checkPlayer();
              };

              // 7. Instant residual ad-skipper + persistent playback speed on <video>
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
                scheduleDomFilters();
                checkAppPainted();
                const player = document.querySelector("#movie_player, #ytlr-player__player-container-player, .html5-video-player");
                const isAd = player && (player.classList.contains("ad-showing") || player.classList.contains("ad-interrupting"));
                const video = (player ? player.querySelector("video") : null) || document.querySelector("video");
                if (video) {
                  bindVideoMediaListeners(video);
                }
                if (isAd && video) {
                  if (!video.muted) { mutedByUs = true; video.muted = true; }
                  if (Number.isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.1) {
                    try { video.currentTime = video.duration; } catch (_) {}
                  }
                } else if (!isAd && video) {
                  if (mutedByUs) {
                    mutedByUs = false;
                    video.muted = false;
                  }
                  const targetRate = Number(currentUiConfig.playbackSpeed) || 1.0;
                  if (Math.abs(video.playbackRate - targetRate) > 0.01 && !video.paused) {
                    try { video.playbackRate = targetRate; } catch (_) {}
                  }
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
                obs.observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ["class", "focused"] });
                checkPlayer();
              }
              bootObserver();
            })();
        """.trimIndent()
    }
}
