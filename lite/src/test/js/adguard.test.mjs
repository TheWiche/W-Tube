// Runs the document_start script from YouTubeAdGuardScript.kt against a minimal fake page.
// Usage: node --test lite/src/test/js/adguard.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

const KOTLIN = readFileSync(
  new URL("../../main/java/com/wtube/lite/adblock/YouTubeAdGuardScript.kt", import.meta.url),
  "utf8"
);
const UI_CONFIG = {
  themeId: "oled", bgHex: "#000000", surfaceHex: "#0e0e14", accentHex: "#ff2e4c",
  accentGlowCss: "rgba(255,46,76,0.4)", hideShorts: true, videoOnly: true, cleanInterface: true,
  playbackSpeed: 1.0, backgroundPlayback: false
};
const SCRIPT = KOTLIN
  .split('return """').at(-1)
  .split('""".trimIndent()')[0]
  .replace("$initialUiJson", () => JSON.stringify(UI_CONFIG))
  .replace("$escapedCss", "");

const FEED_CARDS = "ytm-rich-item-renderer,ytm-video-with-context-renderer";
const PLAYER_URL = "https://m.youtube.com/youtubei/v1/get_watch?prettyPrint=false";

function loadPage({ fetchImpl, streams = true } = {}) {
  let clock = 10_000;
  let timers = [];
  let frames = [];
  let onMutation = null;
  const counts = { feedScans: 0, skipClicks: 0 };
  const skipButton = { click: () => counts.skipClicks++ };

  class FakeResponse extends Response {}
  class FakeDocument {
    addEventListener() {}
  }
  const styles = new Map();
  const appendChild = (el) => styles.set(el.id, el);
  const document = Object.assign(new FakeDocument(), {
    documentElement: { classList: { toggle() {} } },
    head: { appendChild },
    title: "",
    getElementById: (id) => styles.get(id) ?? null,
    createElement: () => ({ textContent: "" }),
    querySelector: (selector) => (selector === ".ytp-ad-skip-button" ? skipButton : null),
    querySelectorAll: (selector) => {
      if (selector.startsWith(FEED_CARDS)) counts.feedScans++;
      return [];
    }
  });

  const context = {
    document,
    Document: FakeDocument,
    navigator: {},
    location: { pathname: "/", href: "https://m.youtube.com/" },
    Response: FakeResponse,
    Headers, URL, TextDecoder, TextEncoder,
    TransformStream: streams ? TransformStream : undefined,
    XMLHttpRequest: class { open() {} send() {} },
    MutationObserver: class {
      constructor(callback) { onMutation = callback; }
      observe() {}
    },
    requestAnimationFrame: (callback) => frames.push(callback),
    setTimeout: (callback, ms = 0) => timers.push({ at: clock + ms, callback }),
    Date: { now: () => clock },
    addEventListener() {},
    fetch: fetchImpl
  };
  context.window = context;
  vm.createContext(context);
  vm.runInContext(SCRIPT, context);

  return {
    window: context,
    FakeResponse,
    counts,
    /** One DOM change followed by the animation frame that handles it. */
    mutate() {
      onMutation();
      const due = frames;
      frames = [];
      due.forEach((frame) => frame());
    },
    advance(ms) {
      clock += ms;
      const due = timers.filter((t) => t.at <= clock);
      timers = timers.filter((t) => t.at > clock);
      due.forEach((t) => t.callback());
    }
  };
}

/** A network response whose chunks the test releases one at a time. */
function streamingFetch(url = PLAYER_URL) {
  let controller;
  const body = new ReadableStream({ start(c) { controller = c; } });
  let response;
  return {
    fetch: async () => {
      response = new Response(body, { status: 200, headers: { "Content-Type": "application/json" } });
      Object.defineProperty(response, "url", { value: url });
      response.clone = response.clone.bind(response);
      return response;
    },
    original: () => response,
    push: (chunk) => controller.enqueue(typeof chunk === "string" ? new TextEncoder().encode(chunk) : chunk),
    close: () => controller.close()
  };
}

const within = (promise, ms = 500) =>
  Promise.race([
    promise,
    new Promise((_, reject) => setTimeout(() => reject(new Error("still waiting after " + ms + " ms")), ms))
  ]);

async function readAll(reader) {
  const decoder = new TextDecoder();
  let text = "";
  for (;;) {
    const { done, value } = await within(reader.read());
    if (done) return text + decoder.decode();
    text += decoder.decode(value, { stream: true });
  }
}

test("player response reaches YouTube before the download finishes", async () => {
  const net = streamingFetch();
  const page = loadPage({ fetchImpl: net.fetch });
  net.push('[{"playerResponse":{"streamingData":{}}},');

  const response = await within(page.window.fetch(PLAYER_URL));
  const first = await within(response.body.getReader().read());

  assert.equal(new TextDecoder().decode(first.value), '[{"playerResponse":{"streamingData":{}}},');
});

test("player ad keys are renamed even when split between two chunks", async () => {
  const net = streamingFetch();
  const page = loadPage({ fetchImpl: net.fetch });
  const response = await (net.push('{"a":1,"adPlace'), within(page.window.fetch(PLAYER_URL)));
  net.push('ments":[1],"playerAds"');
  net.push(':[2],"adSlots" : [3]}');
  net.close();

  const text = await readAll(response.body.getReader());

  assert.equal(
    text,
    '{"a":1,"__wt_no_ad_adPlacements":[1],"__wt_no_ad_playerAds":[2],"__wt_no_ad_adSlots": [3]}'
  );
});

test("accented characters split between two chunks survive", async () => {
  const net = streamingFetch();
  const page = loadPage({ fetchImpl: net.fetch });
  const bytes = new TextEncoder().encode('{"title":"Canción"}');
  const cut = bytes.indexOf(0xc3) + 1;
  net.push(bytes.slice(0, cut));
  const response = await within(page.window.fetch(PLAYER_URL));
  net.push(bytes.slice(cut));
  net.close();

  assert.equal(await readAll(response.body.getReader()), '{"title":"Canción"}');
});

test("reading the whole response still removes player ads and feed ad cards", async () => {
  const net = streamingFetch();
  const page = loadPage({ fetchImpl: net.fetch });
  net.push(JSON.stringify({
    adPlacements: [1],
    contents: [{ adSlotRenderer: {} }, { videoRenderer: { videoId: "ok" } }]
  }));
  net.close();

  const response = await within(page.window.fetch(PLAYER_URL));
  const data = await within(response.json());

  assert.equal(data.adPlacements, undefined);
  assert.equal(JSON.stringify(data.contents), '[{"videoRenderer":{"videoId":"ok"}}]');
  assert.equal(response.url, PLAYER_URL);
  assert.equal(response.status, 200);
});

test("WebView without stream support gets the original response", async () => {
  const net = streamingFetch();
  const page = loadPage({ fetchImpl: net.fetch, streams: false });
  net.push('{"adPlacements":[1],"streamingData":{}}');
  net.close();

  const response = await within(page.window.fetch(PLAYER_URL));

  assert.equal(response, net.original());
});

test("page-wide filtering runs at most once every 250 ms while the page changes", () => {
  const page = loadPage();
  const afterLoad = page.counts.feedScans;

  for (let i = 0; i < 15; i++) {
    page.advance(16);
    page.mutate();
  }

  assert.ok(page.counts.feedScans - afterLoad <= 1, "scans: " + (page.counts.feedScans - afterLoad));
});

test("the last page change is still filtered after the pause", () => {
  const page = loadPage();
  page.advance(1000);
  page.mutate();
  const scanned = page.counts.feedScans;
  page.advance(16);
  page.mutate();
  assert.equal(page.counts.feedScans, scanned);

  page.advance(250);

  assert.equal(page.counts.feedScans, scanned + 1);
});

test("the ad skip button is still pressed on every page change", () => {
  const page = loadPage();
  const before = page.counts.skipClicks;

  for (let i = 0; i < 5; i++) {
    page.advance(16);
    page.mutate();
  }

  assert.equal(page.counts.skipClicks - before, 5);
});
