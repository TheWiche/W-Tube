"use strict";

(function () {
  const SKIP_SELECTORS = [
    ".ytp-ad-skip-button",
    ".ytp-ad-skip-button-modern",
    ".ytp-skip-ad-button",
    "button[class*='skip-ad']",
    "ytlr-skip-button"
  ];

  let mutedByUs = false;

  function cleanInitialResponse() {
    try {
      const pageWin = window.wrappedJSObject;
      if (pageWin && pageWin.ytInitialPlayerResponse) {
        const resp = pageWin.ytInitialPlayerResponse;
        if (resp.adPlacements) delete resp.adPlacements;
        if (resp.playerAds) delete resp.playerAds;
        if (resp.adSlots) delete resp.adSlots;
      }
    } catch (_) {}
  }

  function trySkipActiveAd() {
    cleanInitialResponse();

    const moviePlayer = document.querySelector("#movie_player, .html5-video-player");
    const isAdShowing = moviePlayer &&
      (moviePlayer.classList.contains("ad-showing") ||
       moviePlayer.classList.contains("ad-interrupting"));

    const video = moviePlayer ? moviePlayer.querySelector("video") : null;

    if (isAdShowing && video) {
      if (!video.muted) {
        mutedByUs = true;
        video.muted = true;
      }
      if (Number.isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.1) {
        try {
          video.currentTime = video.duration;
        } catch (_) {}
      }
    } else if (!isAdShowing && video && mutedByUs) {
      mutedByUs = false;
      video.muted = false;
    }

    for (let i = 0; i < SKIP_SELECTORS.length; i++) {
      const btn = document.querySelector(SKIP_SELECTORS[i]);
      if (btn && typeof btn.click === "function") {
        btn.click();
      }
    }
  }

  let scheduled = false;
  function scheduleCheck() {
    if (scheduled) return;
    scheduled = true;
    requestAnimationFrame(() => {
      scheduled = false;
      trySkipActiveAd();
    });
  }

  const observer = new MutationObserver(scheduleCheck);

  function initObserver() {
    const target = document.documentElement || document.body;
    if (!target) {
      setTimeout(initObserver, 50);
      return;
    }
    observer.observe(target, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ["class"]
    });
    trySkipActiveAd();
  }

  initObserver();
})();
