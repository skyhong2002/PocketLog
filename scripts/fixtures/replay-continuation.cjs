// Synthetic only. A gated second index exercises races without a server, token or journal.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || "playwright-core");

// 45 分縮成 10 秒, or the plain words when the period is shorter than a minute.
const CONDENSED = /^(縮時播放|(?:\d+ 小時(?: \d+ 分)?|\d+ 分)縮成 .+秒)$/;
async function check(browser, action) {
  const page = await browser.newPage({ hasTouch: ["parts", "manyParts", "scrub", "toolbar", "viewport", "zoomPlayback", "fineScrub", "fling", "fallback"].includes(action), viewport: { width: 390, height: 860 }, timezoneId: "UTC", reducedMotion: "reduce" });
  const errors = [];
  page.on("pageerror", error => errors.push(error.message));
  page.setDefaultTimeout(5000);
  async function auditPlayer(state = null) {
    if (!process.env.AXE_PATH) return;
    if (!await page.evaluate(() => !!window.axe)) await page.addScriptTag({ path: process.env.AXE_PATH });
    for (const width of [320, 390, 960, 1280]) {
      await page.setViewportSize({ width, height: 740 });
      const issues = await page.evaluate(async wholePage => {
        const report = await axe.run(wholePage ? document : document.querySelector(".replay-player"));
        return report.violations.map(v => [v.id, v.nodes.map(node => [node.target, node.failureSummary])]);
      }, state !== null);
      assert.deepEqual(issues, [], `${state ?? action} at ${width}px: ${JSON.stringify(issues)}`);
    }
    await page.setViewportSize({ width: 320, height: 740 });
  }
  let disconnected = false, frameIssue = null, removedPicture = null;
  let minutes = [1, 35], failedMinutes = [1], holdPicture, holdMinute = 1;
  let release;
  const gate = new Promise(resolve => { release = resolve; });
  const requests = [];
  const picture = await page.evaluate(() => {
    const image = document.createElement("canvas");
    image.width = 120;
    image.height = 240;
    image.getContext("2d").fillRect(0, 0, 120, 240);
    return image.toDataURL().split(",")[1];
  });
  const payload = Buffer.from(picture, "base64");
  const blue = action === "scrub" && Buffer.from(await page.evaluate(() => {
    const image = document.createElement("canvas");
    image.width = 120;
    image.height = 240;
    const context = image.getContext("2d");
    context.fillStyle = "#0000ff";
    context.fillRect(0, 0, 120, 240);
    return image.toDataURL().split(",")[1];
  }), "base64");
  // Padding after the PNG end marker exercises the real encoded-byte cap.
  const body = action === "capacity" ? Buffer.concat([payload], 300000) : payload;
  await page.route("**/*", async route => {
    const url = new URL(route.request().url());
    if (url.host !== "fixture.invalid") return route.abort();
    if (action === "dayAccessibility" || action === "gridParts") {
      // Boot the shipped page, including navigation, dialogs and sticky bars. No live endpoints.
      if (["/", "/app.css", "/app.js", "/logo.png", "/fonts/notosans.woff2", "/fonts/notosanstc.woff2"].includes(url.pathname))
        return route.fulfill({ path: "server/web" + (url.pathname === "/" ? "/index.html" : url.pathname) });
      const start = Date.UTC(2026, 0, 1, 9);
      const app = "org.example.notes";
      const long = action === "gridParts";
      const from = Number(url.searchParams.get("from_ms")), to = Number(url.searchParams.get("to_ms"));
      if (long && url.pathname === "/v1/replay") requests.push([from, to, url.searchParams.get("card_id")]);
      const data = {
        "/v1/workspace": { onboarding_version: 1, categories: [{ id: "learning", name: "學習", color: "#425545" }] },
        "/v1/ai": { configured: false },
        "/v1/collection": { paused: false },
        "/v1/devices": { devices: [] },
        "/v1/timeline": { cards: [{ id: "garden", start_ms: start, end_ms: start + (long ? 2700000 : 1200000), app,
          ...(long ? { replay_parts: [0, 1], replay_linked: true } : {}),
          title: "整理花園筆記", summary: "安排週末的播種工作", category: "learning", source: "user", has_replay: true }] },
        "/v1/replay": { images: Array.from({ length: long ? 54 : 24 }, (_, i) =>
          ({ id: "garden-" + i, at_ms: start + i * 50000, app })).filter(i => i.id !== removedPicture && i.at_ms >= from && i.at_ms < to) },
      }[url.pathname];
      if (data) return route.fulfill({ json: data });
    }
    if (url.pathname === "/") return route.fulfill({ contentType: "text/html", body: "<!doctype html><body></body>" });
    if (action === "emptyParts" && url.pathname === "/v1/replay") {
      const from = Number(url.searchParams.get("from_ms")), to = Number(url.searchParams.get("to_ms"));
      requests.push([from, to, url.searchParams.get("card_id")]);
      if (disconnected) return route.abort();
      const images = minutes.map(minute => ({ id: "part-" + minute, app: "org.example.notes",
        at_ms: Date.UTC(2026, 0, 1, 5, minute) })).filter(item => item.at_ms >= from && item.at_ms < to);
      return route.fulfill({ json: { images } });
    }
    if (action === "poster" && url.pathname === "/v1/replay") {
      return route.fulfill({ json: { images: [
        { id: "cover", at_ms: Date.UTC(2026, 0, 1, 9), app: "org.example.notes" },
      ] } });
    }
    if (["parts", "manyParts", "toolbar", "viewport", "explicitPlay"].includes(action) && url.pathname === "/v1/replay") {
      const from = Number(url.searchParams.get("from_ms")), to = Number(url.searchParams.get("to_ms"));
      requests.push([from, to, url.searchParams.get("card_id")]);
      return route.fulfill({ json: { images: [
        { id: "demo-part", at_ms: from, app: "org.example.notes" },
        { id: "demo-mid", at_ms: Date.UTC(2026, 0, 1, 9, 30), app: "org.example.notes" },
        { id: "demo-end", at_ms: to - 1, app: "org.example.notes" },
      ] } });
    }
    if (url.pathname.endsWith("/image")) {
      requests.push(url.pathname);
      if (action === "emptyParts" && holdPicture && url.pathname.endsWith(`/part-${holdMinute}/image`)) await holdPicture;
      if (action === "emptyParts" && frameIssue && failedMinutes.some(minute => url.pathname.endsWith(`/part-${minute}/image`))) {
        if (frameIssue === "offline") return route.abort();
        if (frameIssue === "broken") return route.fulfill({ contentType: "image/png", body: "invalid" });
        return route.fulfill({ status: 404 });
      }
      if (action === "dayAccessibility" && url.pathname.endsWith("/garden-16/image")) await gate;
      if (action === "dayAccessibility" && url.pathname.endsWith("/garden-23/image")) await holdPicture;
      if (action === "readiness") await gate;
      if (action === "blockedWindow" && /demo-[123]\/image$/.test(url.pathname)) await gate;
      if (action === "scrub" && url.pathname.endsWith("/demo-2/image")) {
        await gate;
        return route.fulfill({ contentType: "image/png", body: blue });
      }
      if (["stall", "pausedStall", "pausedFailure"].includes(action) && url.pathname.endsWith("/demo-1/image")) {
        await gate;
        if (action === "pausedFailure" && requests.filter(path => path === url.pathname).length === 1) return route.abort();
      }
      if (action === "tail" && url.pathname.endsWith("/demo-2/image")) return route.abort();
      if (action === "missingTail" && url.pathname.endsWith("/demo-2/image")) return route.fulfill({ status: 404 });
      if (disconnected) return route.abort();
      return route.fulfill({ contentType: "image/png", body });
    }
    return route.abort();
  });
  if (action === "panNotice" || action === "chapterNotice" || action === "readiness" || action === "indexTimeout" || action === "blockedWindow" || action === "stall" || action === "pausedStall" || action === "pausedFailure" || action === "late" || action === "reconnect" || action === "manualRetry" || action === "deleteRefresh") {
    await page.clock.install({ time: new Date("2026-01-01T09:09:00Z") });
    await page.clock.pauseAt(new Date("2026-01-01T09:10:00Z"));
  } else if (action === "expiry" || action === "poster") {
    await page.clock.install({ time: new Date("2026-01-02T08:59:00Z") });
    await page.clock.pauseAt(new Date("2026-01-02T08:59:59Z"));
  } else await page.clock.setFixedTime(new Date(["parts", "toolbar", "viewport", "explicitPlay", "dayAccessibility", "gridParts"].includes(action) ? "2026-01-01T10:00:00Z" : "2026-01-01T09:10:00Z"));
  await page.goto("https://fixture.invalid/");
  if (action === "gridParts") {
    const start = Date.UTC(2026, 0, 1, 9);
    const second = [start + 1350000, start + 2700000, "garden"];
    const latest = () => requests.filter(Array.isArray).at(-1);
    await page.setViewportSize({ width: 1280, height: 800 });
    const picker = page.getByRole("combobox", { name: "選擇時段" });
    await picker.selectOption({ label: "09:22–09:45" });
    const pause = page.locator('.replay-play[data-state="pause"]');
    await pause.click();
    assert.deepEqual(latest(), second);
    const track = page.locator(".replay-slider-input");
    await track.evaluate(node => { node.value = 5000; node.dispatchEvent(new Event("input")); });
    await page.locator(".replay-collapse").click();
    await page.getByRole("button", { name: "時間表", exact: true }).click();
    for (const width of [1280, 960]) {
      await page.setViewportSize({ width, height: 800 });
      await page.locator(".event").click();
      const edit = page.getByText("修改文字", { exact: true });
      await edit.waitFor();
      assert.equal(await track.count(), 0, "Reading an event must not start playback");
      await page.keyboard.press("Escape");
      await edit.waitFor({ state: "detached" });
      await page.locator(".event-replay").click();
      await pause.click();
      if (width === 1280) {
        // The open player answers the same button: it resumes instead of ignoring the press.
        await page.locator(".event-replay").click();
        await pause.click();
      }
      assert.deepEqual(latest(), second);
      assert.equal(await track.getAttribute("max"), "27000");
      assert(Number(await track.inputValue()) >= 5000);
      assert(await page.getByText("修改文字", { exact: true }).isVisible());
      const chosen = page.locator(".activity-replay-parts button");
      assert.equal(await chosen.textContent(), "09:22–09:45");
      await chosen.click();
      await pause.click();
      await picker.selectOption({ label: "完整回放" });
      await pause.click();
      assert.deepEqual(latest(), [start, start + 2700000, "garden"]);
      assert.equal(await track.getAttribute("max"), "54000");
      await page.keyboard.press("Escape");
      await track.waitFor({ state: "detached" });
    }
    // A child visit has its own player but the schedule button belongs to the whole period.
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.route("**/v1/timeline?*", route => route.fulfill({ json: { cards: [0, 1].map(i => ({
      id: "visit-" + i, start_ms: start + i * 600000, end_ms: start + (i + 1) * 600000,
      app: "org.example.notes", title: ["整理花園筆記", "準備種子"][i], category: "learning", source: "ai", has_replay: true,
    })) } }));
    await page.getByRole("button", { name: "清單", exact: true }).click();
    await page.getByRole("button", { name: "時間表", exact: true }).click();
    await page.locator(".event").click();
    await page.locator(".visit").last().click();
    await page.locator(".card-replay summary img").waitFor({ state: "attached" });
    assert.deepEqual(latest(), [start + 600000, start + 1200000, null]);
    const playPeriod = page.locator(".event-replay");
    await playPeriod.click();
    await pause.click();
    assert.deepEqual(latest(), [start, start + 1200000, null]);
    await page.keyboard.press("Escape");
    await track.waitFor({ state: "detached" });
    // Failure leaves the player open. The same explicit play command must try again.
    await page.route("**/v1/replay?*", route => route.abort(), { times: 1 });
    await playPeriod.click();
    await page.locator(".replay-error:visible").waitFor();
    const lookups = requests.filter(Array.isArray).length;
    await playPeriod.click();
    await pause.click();
    assert.equal(requests.filter(Array.isArray).length, lookups + 1);
    assert.deepEqual(latest(), [start, start + 1200000, null]);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "dayAccessibility") {
    const card = page.locator(".activity-replay-toggle");
    await card.waitFor();
    await page.evaluate(() => Object.defineProperty(document, "fullscreenEnabled", { value: false }));
    const summary = page.locator(".activity-item:has(.activity-replay-toggle) .activity-summary");
    assert(await summary.isVisible());
    assert((await card.getAttribute("aria-label")).endsWith("播放時段回放"));
    await auditPlayer("day");
    await card.press("Enter");
    assert(await summary.isHidden());
    const jumps = page.locator(".replay-step");
    const play = page.locator(".replay-play");
    await play.waitFor();
    await page.locator('.replay-play[data-state="pause"]').waitFor();
    assert.deepEqual(await jumps.allTextContents(), ["−5 秒", "+5 秒"]);
    assert.equal(await page.locator(".replay-step[data-minute]").count(), 2);
    assert.equal(await jumps.last().getAttribute("aria-description"), null);
    assert.equal(await jumps.last().getAttribute("aria-label"), "回放快轉 5 秒");
    const center = () => play.evaluate(node => node.getBoundingClientRect().left + node.offsetWidth / 2);
    const playingCenter = await center();
    await page.locator('.replay-play[data-state="pause"]').press("Space");
    await page.locator('.replay-play[data-state="play"]').waitFor();
    const track = page.locator(".replay-slider-input");
    await track.evaluate(node => { node.value = 12000; node.dispatchEvent(new Event("input")); });
    const durationLabels = page.locator(".replay-ends > span[aria-hidden=true]");
    assert.deepEqual(await durationLabels.allTextContents(), ["12 秒", "24 秒"]);
    // Capture times describe a jump on press and to a screen reader. They are not printed next to the playback seconds.
    const minutesKept = () => jumps.evaluateAll(nodes => nodes.map(node => node.dataset.minute));
    assert(await jumps.evaluateAll(nodes => nodes.every(node => getComputedStyle(node, "::before").content === "none")));
    assert.deepEqual(await minutesKept(), ["擷取 09:05", "擷取 09:14"]);
    assert.equal(await center(), playingCenter);
    assert(await jumps.evaluateAll(nodes => nodes.every(node => node.scrollWidth <= node.clientWidth && node.offsetHeight >= 44)));
    const speed = page.getByRole("combobox", { name: "播放速度" });
    assert.equal(await speed.inputValue(), "1×");
    assert.deepEqual(await speed.locator("option").allTextContents(), ["慢讀 · 每張 2 秒", "縮時 0.5×", "縮時 1×", "縮時 2×", "縮時 4×"]);
    await speed.press("Home");
    assert.equal(await speed.inputValue(), "慢讀");
    assert.deepEqual(await durationLabels.allTextContents(), ["24 秒", "48 秒"]);
    assert.deepEqual(await minutesKept(), ["擷取 09:07", "擷取 09:11"]);
    await track.press("Home");
    // The information action describes the visible picture. A seek can
    // return before the replacement for the previous picture is decoded.
    await page.locator('.replay-stage canvas[data-position="0"]').waitFor();
    const info = page.locator(".replay-read-picture");
    await info.press("Enter");
    await page.locator(".replay-delete").waitFor();
    await auditPlayer("day with picture information");
    await info.press("Enter");
    const full = page.locator(".replay-full");
    await full.press("Enter");
    const modal = page.getByRole("dialog", { name: "全螢幕回放" });
    await modal.waitFor();
    await auditPlayer("day with full screen dialog");
    const close = modal.locator(".replay-close");
    await close.press("Shift+Tab");
    assert(await full.evaluate(node => node === document.activeElement));
    await page.keyboard.press("Tab");
    assert(await close.evaluate(node => node === document.activeElement));
    await page.keyboard.press("Escape");
    await modal.waitFor({ state: "detached" });
    assert(await full.evaluate(node => node === document.activeElement));
    assert.equal(await speed.inputValue(), "慢讀");
    await page.keyboard.press("Escape");
    assert(await card.evaluate(node => node === document.activeElement));
    assert(await summary.isVisible());
    const cue = page.locator(".activity-item:has(.activity-replay-toggle) .replay-resume");
    await cue.waitFor();
    assert.equal(await cue.textContent(), "本頁續播 · 上次 09:00");
    assert.match(await card.getAttribute("aria-label"), /本頁續播 · 上次 09:00.*，時段回放，已播 \d+%$/);
    await card.press("Enter");
    await page.locator(".replay-stage canvas").waitFor();
    assert(await cue.isHidden());
    await page.locator(".replay-play").press("Space");
    await page.locator(".replay-slider-input").press("ArrowRight");
    await page.locator(".replay-slider-input").press("ArrowRight");
    await page.locator('.replay-stage canvas[data-position="2"]').waitFor();
    await page.keyboard.press("Escape");
    removedPicture = "garden-2"; // Another device removed the bookmarked picture.
    assert.equal(await cue.textContent(), "本頁續播 · 上次 09:01");
    assert.match(await card.getAttribute("aria-label"), /本頁續播 · 上次 09:01.*，時段回放，已播 8%$/);
    assert.equal(await cue.evaluate(node => node.style.getPropertyValue("--played")), "8%");
    await auditPlayer("day with resume progress");
    assert(await cue.evaluate(node => node.scrollWidth <= node.clientWidth && parseFloat(getComputedStyle(node, "::after").width) > 0));
    await card.press("Enter");
    await page.locator(".replay-stage canvas").waitFor();
    await page.locator(".replay-play").press("Space");
    assert.match(await page.locator(".replay-slider-input").getAttribute("aria-valuetext"), /09:02:30/);
    // A slow seek is a valid destination, but isn't watched progress.
    // With picture 2 removed, picture 16 now occupies slot 15.
    await track.evaluate(node => { node.value = 30000; node.dispatchEvent(new Event("input")); });
    await page.waitForFunction(() => document.querySelector(".replay-slider-input").valueAsNumber === 30000);
    await page.keyboard.press("Escape");
    assert.equal(await cue.textContent(), "本頁從 09:13 續播");
    assert.match(await card.getAttribute("aria-label"), /本頁從 09:13 續播.*，時段回放$/);
    assert.equal(await cue.evaluate(node => getComputedStyle(node, "::after").content), "none");
    assert(requests.some(path => path.endsWith("/garden-16/image")));
    release();
    await card.press("Enter");
    await page.locator('.replay-stage canvas[data-position="15"]').waitFor();
    await page.locator('.replay-play[data-state="pause"]').press("Space");
    await page.keyboard.press("Escape");
    assert.equal(await cue.textContent(), "本頁續播 · 上次 09:13");
    assert.match(await card.getAttribute("aria-label"), /上次 09:13.*，時段回放，已播 \d+%$/);
    let releaseTail;
    holdPicture = new Promise(resolve => { releaseTail = resolve; });
    await card.press("Enter");
    await page.locator('.replay-stage canvas[data-position="15"]').waitFor();
    await track.press("End");
    await page.keyboard.press("Escape");
    assert.equal(await cue.textContent(), "本頁從 09:19 續播");
    assert.equal(await cue.evaluate(node => getComputedStyle(node, "::after").content), "none");
    releaseTail();
    await card.press("Enter");
    await page.locator('.replay-stage canvas[data-position="22"]').waitFor();
    await page.locator('.replay-play[data-state="pause"]').press("Space");
    assert(Number(await track.inputValue()) >= 44000);
    await track.press("End");
    await page.keyboard.press("Escape");
    assert.equal(await cue.count(), 0);
    assert((await card.getAttribute("aria-label")).endsWith("播放時段回放"));
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  await page.addStyleTag({ path: "server/web/app.css" });
  await page.addScriptTag({ content: fs.readFileSync("server/web/app.js", "utf8").split("if (inBrowser) {")[0] });
  if (action === "poster") {
    await page.evaluate(() => {
      const start = Date.UTC(2026, 0, 1, 9);
      document.body.append(cardReplay({ id: "test", app: "org.example.notes", start_ms: start, end_ms: start + 1000 }, () => true));
    });
    await page.waitForSelector(".replay-poster img", { state: "attached" });
    await page.clock.fastForward(1100);
    assert.equal(await page.locator(".replay-poster img").count(), 0);
    assert.match(await page.locator(".card-replay summary").textContent(), /預覽畫面已到期/);
    assert.equal(requests.length, 1);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "indexTimeout") {
    await page.evaluate(() => {
      const original = window.fetch;
      window.indexCalls = 0;
      window.aborted = [];
      window.fetch = (path, options) => {
        if (!path.startsWith("/v1/replay?")) return original(path, options);
        const attempt = ++window.indexCalls;
        const stall = () => new Promise((_, reject) => {
          options.signal.addEventListener("abort", () => { aborted.push(attempt); reject(options.signal.reason); });
        });
        if (attempt === 1 || attempt === 5) return stall();
        if (attempt === 3) return Promise.resolve({ ok: true, status: 200, json: stall });
        if (attempt === 6) {
          // Return to this tab before the opening list arrives.
          Object.defineProperty(document, "hidden", { configurable: true, value: true });
          document.dispatchEvent(new Event("visibilitychange"));
          delete document.hidden;
          document.dispatchEvent(new Event("visibilitychange"));
        }
        const images = Array.from({ length: attempt === 2 ? 1 : 2 }, (_, i) => ({
          id: "demo-" + i, app: "org.example.notes", at_ms: Date.UTC(2026, 0, 1, 9, 0, i * 10),
        }));
        return Promise.resolve({ ok: true, status: 200, json: async () => ({ images }) });
      };
      prefs = { categories: [{ id: "learning", name: "學習", color: "#425545" }] };
      activityList(document.body, [{ id: "wait", start_ms: Date.UTC(2026, 0, 1, 9), end_ms: Date.UTC(2026, 0, 1, 9, 5),
        app: "org.example.notes", title: "合成資料", category: "learning", source: "user", has_replay: true }]);
    });
    const card = page.locator(".activity-replay-toggle");
    const retry = page.getByRole("button", { name: "重新檢查回放" });
    await card.click();
    await page.getByText("正在準備回放…").waitFor();
    await page.clock.fastForward(9999);
    assert.equal(await retry.isVisible(), false);
    await page.clock.fastForward(1);
    await retry.click();
    await page.locator(".replay-stage canvas").waitFor();
    const track = page.locator(".replay-slider-input");
    assert.equal(await track.getAttribute("max"), "1000");
    assert.equal(await page.locator(".replay-play").getAttribute("data-state"), "play");
    await page.clock.fastForward(700);
    await page.clock.fastForward(10000);
    assert.deepEqual(await page.evaluate(() => aborted), [1, 3]);
    await page.evaluate(() => window.dispatchEvent(new Event("online")));
    assert.equal(await track.getAttribute("max"), "1750");
    const close = page.locator(".replay-collapse");
    await close.click();
    await card.click();
    await page.getByText("正在準備回放…").waitFor();
    await close.click();
    assert.deepEqual(await page.evaluate(() => aborted), [1, 3, 5]);
    await card.click();
    await page.locator(".replay-stage canvas").waitFor();
    assert.equal(await page.evaluate(() => indexCalls), 6);
    assert.equal(await page.locator(".replay-play").getAttribute("data-state"), "play");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "explicitPlay") {
    await page.setViewportSize({ width: 320, height: 740 });
    await page.evaluate(() => {
      prefs = { categories: [{ id: "learning", name: "學習", color: "#425545" }] };
      window.clip = { id: "mid", start_ms: Date.UTC(2026, 0, 1, 9, 20), end_ms: Date.UTC(2026, 0, 1, 9, 40),
        app: "org.example.notes", title: "合成資料", category: "learning", source: "user", has_replay: true };
      activityList(document.body, [clip]);
      window.faded = false;
      new MutationObserver(() => { if (document.querySelector(".is-leaving")) window.faded = true; })
        .observe(document.body, { attributes: true, subtree: true, attributeFilter: ["class"] });
    });
    const card = page.locator(".activity-replay-toggle");
    const play = page.locator(".replay-play");
    assert.match(await card.getAttribute("aria-label"), /播放時段回放/);
    await card.press("Enter");
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    assert.equal(await play.getAttribute("aria-label"), "暫停");
    assert.equal(await page.evaluate(() => faded), false);
    assert.equal(await page.locator(".replay-spinner").evaluate(node => getComputedStyle(node).animationName), "none");
    await play.press("Space");
    assert.equal(await play.getAttribute("aria-label"), "播放");
    await page.locator(".replay-collapse").click();
    await page.evaluate(() => {
      const holder = cardReplay(clip, () => true);
      document.body.replaceChildren(holder);
      holder.open = true;
    });
    await page.locator(".replay-stage canvas").waitFor();
    assert.equal(await play.getAttribute("data-state"), "play");
    const summary = page.locator(".card-replay summary");
    await summary.press("Enter");
    await play.waitFor({ state: "detached" });
    await summary.press("Enter");
    await page.locator(".replay-stage canvas").waitFor();
    assert.equal(await play.getAttribute("data-state"), "pause");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "viewport") {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.evaluate(() => {
      prefs = { categories: [{ id: "learning", name: "學習", color: "#425545" }] };
      const main = el("main", null, "main-timeline compact-top");
      const bar = add(el("div", null, "compact-bar"), el("button", "今天", "compact-date"));
      const space = () => Object.assign(el("div"), { style: "height: 950px" });
      main.append(bar, space());
      document.body.append(main, add(el("nav"), el("button", "時間軸")));
      activityList(main, [{ id: "mid", start_ms: Date.UTC(2026, 0, 1, 9, 20), end_ms: Date.UTC(2026, 0, 1, 9, 40),
        app: "org.example.notes", title: "合成資料", category: "learning", source: "user", has_replay: true }]);
      main.append(space());
    });
    const card = page.locator(".activity-replay-toggle");
    await card.evaluate(node => node.scrollIntoView({ block: "center" }));
    await card.tap();
    await page.locator(".replay-stage canvas").waitFor();
    const settle = () => page.evaluate(() => new Promise(resolve =>
      requestAnimationFrame(() => requestAnimationFrame(() => requestAnimationFrame(() => resolve())))));
    // Scrolling the player into view can reveal the date bar after the first layout.
    await settle();
    await page.evaluate(() => document.querySelector(".compact-bar").classList.add("is-shown"));
    for (const height of [844, 700, 740, 568]) {
      await page.setViewportSize({ width: 390, height });
      await settle();
      const bounds = await page.evaluate(() => {
        const rect = selector => document.querySelector(selector).getBoundingClientRect();
        return { top: rect(".compact-bar").bottom, close: rect(".replay-collapse").top,
          bottom: rect("nav").top, controls: rect(".replay-actions").bottom, stage: rect(".replay-stage").height };
      });
      assert(bounds.close >= bounds.top && bounds.controls <= bounds.bottom && bounds.stage >= 160,
        JSON.stringify({ height, ...bounds }));
    }
    // Measure after settling, with real pointer input and both bars present.
    const play = page.locator(".replay-play");
    const positions = () => page.evaluate(() => [".replay-play", ".replay-full", ".replay-slider-input", ".replay-stage"]
      .map(selector => {
        const { x, y, width, height } = document.querySelector(selector).getBoundingClientRect();
        return [x, y, width, height];
      }));
    for (const [width, height] of [[390, 844], [320, 568]]) {
      await page.setViewportSize({ width, height });
      await settle();
      const running = await positions();
      const [x, y, w, h] = running[0];
      // Locator taps may auto-scroll. Repeat the same physical coordinates.
      await page.touchscreen.tap(x + w / 2, y + h / 2);
      await settle();
      assert.equal(await play.getAttribute("data-state"), "play");
      assert.deepEqual(await positions(), running);
      await page.touchscreen.tap(x + w / 2, y + h / 2);
      await settle();
      assert.equal(await play.getAttribute("data-state"), "pause");
      assert.deepEqual(await positions(), running);
    }
    // A taller date bar after text reflow still leaves the dismiss button reachable.
    await page.evaluate(() => { document.querySelector(".compact-date").style.minHeight = "72px"; });
    await settle();
    assert(await page.evaluate(() => document.querySelector(".replay-collapse").getBoundingClientRect().top >=
      document.querySelector(".compact-bar").getBoundingClientRect().bottom));
    await page.evaluate(() => window.scrollBy(0, -380));
    const away = await page.evaluate(() => window.scrollY);
    await page.setViewportSize({ width: 390, height: 740 });
    await settle();
    assert.equal(await page.evaluate(() => window.scrollY), away);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "toolbar") {
    await page.evaluate(() => {
      Object.defineProperty(document, "fullscreenEnabled", { value: false });
      prefs = { categories: [{ id: "learning", name: "學習", color: "#425545" }] };
      activityList(document.body, [{ id: "clip", start_ms: Date.UTC(2026, 0, 1, 9, 20), end_ms: Date.UTC(2026, 0, 1, 9, 40),
        app: "org.example.notes", title: "合成資料", category: "learning", source: "user", has_replay: true }]);
    });
    const card = page.locator(".activity-replay-toggle");
    await card.tap();
    await page.locator(".replay-stage canvas").waitFor();
    const toolbar = page.locator(".replay-toolbar");
    const collapse = toolbar.locator(".replay-collapse");
    const stamp = toolbar.locator(".replay-stamp");
    const detail = toolbar.locator(".replay-read-picture");
    const scale = page.locator(".replay-capture-marks");
    const track = page.locator(".replay-slider-input");
    const play = page.locator(".replay-play");
    assert.equal(await play.getAttribute("data-state"), "pause");
    assert(await scale.isHidden());
    await track.dispatchEvent("pointerdown");
    assert(await scale.isVisible());
    await track.dispatchEvent("pointerup");
    assert(await scale.isHidden());
    await page.locator(".replay-stage").press("Tab");
    await track.focus();
    assert.equal(await play.getAttribute("data-state"), "pause");
    assert(await scale.isVisible());
    await play.focus();
    assert(await scale.isHidden());
    await play.press("Space");
    assert(await scale.isHidden());
    await track.dispatchEvent("pointerdown");
    assert(await scale.isVisible());
    await track.dispatchEvent("pointerup");
    assert(await scale.isHidden());
    // Between the phone and desktop layouts the speed menu is wider than full screen. Play must stay centred.
    for (const width of [440, 480, 560, 640]) {
      await page.setViewportSize({ width, height: 740 });
      const offset = await page.locator(".replay-actions").evaluate(node => {
        const mid = el => el.getBoundingClientRect().left + el.getBoundingClientRect().width / 2;
        return mid(node.querySelector(".replay-play")) - mid(node);
      });
      assert(Math.abs(offset) <= 1, JSON.stringify({ width, offset }));
    }
    for (const width of [320, 390]) {
      await page.setViewportSize({ width, height: 740 });
      // Inspect both rectangles in the same layout, even during scroll alignment.
      const row = await toolbar.evaluate(node => {
        const box = node.getBoundingClientRect();
        return { height: box.height, bottom: box.bottom, stage: document.querySelector(".replay-stage").getBoundingClientRect().top };
      });
      assert(row.height <= 48 && row.bottom <= row.stage, JSON.stringify(row));
      for (const speed of ["0.5×", "2×", "4×", "慢讀", "1×"]) {
        await page.locator(".replay-speed").selectOption(speed);
        const bounds = await page.locator(".replay-actions").evaluate(node => {
          const mid = el => el.getBoundingClientRect().left + el.getBoundingClientRect().width / 2;
          const moves = [...node.querySelectorAll(".replay-picture-step, .replay-step, .replay-play")];
          return { offset: mid(node.querySelector(".replay-play")) - mid(node),
            // Previous picture, back, play, ahead, next picture: one row, in order around play.
            order: moves.map(el => ["replay-picture-step", "replay-step", "replay-play"].find(name => el.classList.contains(name))).join() ===
                "replay-picture-step,replay-step,replay-play,replay-step,replay-picture-step" &&
              moves.every((el, i) => !i || el.getBoundingClientRect().left >= moves[i - 1].getBoundingClientRect().right - 1 &&
                el.getBoundingClientRect().top < moves[0].getBoundingClientRect().bottom),
            targets: [...node.querySelectorAll("button, select")].map(el => [el.offsetWidth, el.offsetHeight]) };
        });
        assert(Math.abs(bounds.offset) <= 1 && bounds.order && bounds.targets.length === 7 &&
          bounds.targets.every(([w, h]) => w >= 44 && h >= 44), JSON.stringify({ width, speed, bounds }));
      }
      await track.focus();
      assert(await scale.isVisible());
      const ticks = await page.locator(".replay-capture-marks span").evaluateAll(nodes => {
        const input = document.querySelector(".replay-slider-input");
        const box = input.getBoundingClientRect();
        return nodes.map((node, i) => {
          const r = node.getBoundingClientRect();
          const x = box.left + 8 + (box.width - 16) * (i + 1) / 4;
          return [node.textContent, Math.abs(r.left + r.width / 2 - x) < 1,
            r.bottom <= box.top + 19, document.elementFromPoint(x, r.top + 5) === input];
        });
      });
      assert.deepEqual(ticks, ["09:20", "09:30", "09:39"].map(label => [label, true, true, true]));
      for (const button of await toolbar.locator("button:visible").all()) {
        const b = await button.boundingBox();
        assert(b.width >= 44 && b.height >= 44 && b.x >= 0 && b.x + b.width <= width);
      }
      const time = toolbar.getByRole("combobox", { name: "跳至時間" });
      const rect = await time.boundingBox();
      assert(rect.width >= 44 && rect.height >= 44 && rect.x >= 0 && rect.x + rect.width <= width);
      assert(await stamp.evaluate(node => node.offsetWidth + node.previousElementSibling.offsetWidth >= 65 &&
        node.scrollWidth <= node.offsetWidth));
    }
    assert(await toolbar.locator(".replay-delete").isHidden());
    await detail.tap();
    assert.match(await stamp.innerText(), /重新整理或關閉網頁會清除位置/);
    await auditPlayer();
    await toolbar.locator(".replay-delete").tap();
    await toolbar.getByRole("button", { name: "取消" }).click();
    assert(await toolbar.locator(".replay-delete").evaluate(node => node === document.activeElement));
    await detail.tap();
    assert(await toolbar.locator(".replay-delete").isHidden());
    await page.locator(".replay-full").tap();
    const dialog = page.getByRole("dialog", { name: "全螢幕回放" });
    await dialog.locator(".replay-info").waitFor();
    const ax = await page.context().newCDPSession(page);
    const tree = await ax.send("Accessibility.getFullAXTree");
    assert(tree.nodes.some(n => !n.ignored && n.role?.value === "dialog" && n.name?.value === "全螢幕回放，合成資料"));
    await ax.detach();
    const title = await dialog.locator(".replay-stamp").evaluate(node => ({
      text: getComputedStyle(node, "::before").content, height: node.offsetHeight, width: node.offsetWidth,
    }));
    assert(title.text.includes("合成資料") && title.height <= 44 && title.width >= 56, JSON.stringify(title));
    const fullInfo = await dialog.locator(".replay-info").boundingBox();
    assert(fullInfo.y + fullInfo.height <= (await dialog.locator(".replay-stage").boundingBox()).y);
    const closeBox = await dialog.locator(".replay-close").boundingBox();
    const zoomBox = await dialog.locator(".replay-zoom").boundingBox();
    assert.equal(closeBox.y, zoomBox.y);
    assert(zoomBox.height >= 44 && zoomBox.width >= 44);
    assert.equal(await dialog.locator(".replay-zoom .icon").getAttribute("data-icon"), "zoomIn");
    await dialog.locator(".replay-read-picture").tap();
    await dialog.locator(".replay-delete").tap();
    await dialog.getByRole("button", { name: "取消" }).click();
    await dialog.locator(".replay-read-picture").tap();
    assert.equal(await dialog.locator(".replay-collapse").count(), 0);
    await page.keyboard.press("Escape");
    await collapse.tap();
    assert(await card.evaluate(node => node === document.activeElement));
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "emptyParts") {
    const start = Date.UTC(2026, 0, 1, 5);
    const lists = () => requests.filter(Array.isArray);
    const first = [start + 900000, start + 1800000, "four"];
    const second = [start + 1800000, start + 3600000, "four"];
    const primary = page.locator(".activity-replay-parts button");
    const picker = page.getByRole("combobox", { name: "選擇時段" });
    const canvas = page.locator(".replay-stage canvas");
    const empty = page.getByText("這段時間沒有可回放的畫面。", { exact: true });
    async function render(grid = false, bookmark = false, unlinked = false) {
      requests.length = 0;
      await page.evaluate(({ start, grid, bookmark, unlinked }) => {
        replayMemory.clear();
        prefs = { categories: [{ id: "learning", name: "學習", color: "#425545" }] };
        const visit = { id: "four", start_ms: start, end_ms: start + 14400000, category: "learning",
          app: "org.example.notes", title: "合成資料", source: "user", replay_linked: true, has_replay: true,
          replay_parts: Array.from({ length: 8 }, (_, i) => i) };
        view = grid ? "grid" : "list";
        document.body.replaceChildren();
        if (unlinked) {
          visit.replay_linked = false;
          visit.capture_gaps = [{ start_ms: start + 3600000, end_ms: start + 5400000 }];
          visit.replay_parts = [0, 1, 2, 4];
        }
        if (bookmark) replayMemory.set(replayBookmarkKey(replayParts(visit)[0]),
          { id: "part-2", at: start + 120000, fraction: 0 });
        if (grid) document.body.append(detailReplay(visit, () => true));
        else activityList(document.body, [visit]);
      }, { start, grid, bookmark, unlinked });
    }
    // A nonempty index can outlive its image. Only an untouched automatic
    // start may recover. A missing picture must not hide a good sibling.
    await page.clock.setFixedTime(new Date("2026-01-02T05:00:00Z"));
    const initial = [start, start + 1800000, "four"];
    const failure = page.locator(".replay-frame-error");
    const close = page.locator(".replay-collapse");
    for (const grid of [false, true]) {
      if (grid) await page.setViewportSize({ width: 960, height: 800 });
      frameIssue = grid ? "broken" : "missing";
      await render(grid);
      await primary.click();
      await canvas.waitFor();
      assert.deepEqual(lists(), [initial, second]);
      if (grid) {
        assert.equal(await primary.textContent(), "05:30–06:00");
        assert(await primary.evaluate(node => node === document.activeElement));
      } else {
        assert.equal(await picker.locator("option:checked").textContent(), "05:30–06:00");
        await close.click();
        assert(await primary.evaluate(node => node === document.activeElement));
      }
    }
    await page.setViewportSize({ width: 390, height: 860 });
    minutes = [1, 2, 35];
    await render();
    await primary.click();
    await canvas.waitFor();
    assert.equal(await canvas.getAttribute("data-position"), "1");
    assert.deepEqual(lists(), [initial]);
    await close.click();
    // The final picture at the saved position has disappeared. Give
    // earlier frames in this same range a chance before leaving it.
    frameIssue = "missing";
    for (const allMissing of [false, true]) {
      failedMinutes = allMissing ? [1, 2] : [2];
      await render(false, true);
      assert.equal(await primary.textContent(), "續播 05:00–05:30");
      let finish;
      holdPicture = new Promise(resolve => { finish = resolve; });
      const earlier = page.waitForRequest("**/part-1/image");
      await primary.click();
      await earlier;
      await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
      assert.equal(await page.locator(".replay-slider-input").inputValue(), "0");
      finish();
      holdPicture = null;
      await canvas.waitFor();
      if (!allMissing) {
        await page.locator(".replay-play[data-state=pause]").click();
        assert(Number(await page.locator(".replay-slider-input").inputValue()) < 1000);
        assert.equal(await page.evaluate(() => [...replayMemory.values()].at(-1).id), "part-1");
      }
      assert.deepEqual(lists(), allMissing ? [initial, second] : [initial]);
      assert.deepEqual(requests.filter(path => typeof path === "string"),
        (allMissing ? [2, 1, 35] : [2, 1]).map(minute => `/v1/replay/part-${minute}/image`));
      await close.click();
    }
    await page.setViewportSize({ width: 960, height: 800 });
    await render(true, true);
    await page.getByText("0:02 · 本頁續播 0:01", { exact: true }).waitFor();
    // Enter full screen before the bookmarked picture returns 404.
    await page.setViewportSize({ width: 390, height: 860 });
    holdMinute = 2;
    for (const mode of ["native", "dialog", "exit", "pause", "nextRange", "nativeNext", "moveFocus"]) {
      const nextRange = ["nextRange", "nativeNext", "moveFocus"].includes(mode);
      failedMinutes = nextRange ? [1, 2] : [2];
      await render(false, true);
      let releaseBookmark;
      holdPicture = new Promise(resolve => { releaseBookmark = resolve; });
      const pending = page.waitForRequest("**/part-2/image");
      await primary.click();
      await pending;
      const fallback = mode !== "native" && mode !== "nativeNext";
      if (fallback) await page.locator(".replay-player").evaluate(node => {
        node.requestFullscreen = () => Promise.reject(new Error("Denied"));
      });
      await page.locator(".replay-full").click();
      const expanded = page.locator(fallback ? ".replay-player.is-filling" : ".replay-player:fullscreen");
      await expanded.waitFor();
      if (mode === "exit") await expanded.locator(".replay-close").click();
      if (mode === "pause") await expanded.locator(".replay-play[data-state=pause]").click();
      let continueLookup;
      if (mode === "moveFocus") {
        const gate = new Promise(resolve => { continueLookup = resolve; });
        await page.route("**/v1/replay?*", async route => { await gate; await route.fallback(); }, { times: 1 });
      }
      releaseBookmark();
      holdPicture = null;
      if (mode === "moveFocus") {
        await page.getByText("正在準備回放…", { exact: true }).waitFor();
        await picker.focus();
        continueLookup();
      }
      if (mode === "pause") await failure.waitFor();
      else {
        await page.locator(".replay-stage canvas[data-position='0']").waitFor();
        if (mode === "moveFocus") assert(await picker.evaluate(node => node === document.activeElement));
        await page.locator(".replay-play[data-state=pause]").click();
        const expected = nextRange ? "part-35" : "part-1";
        assert.equal(await page.evaluate(() => [...replayMemory.values()].at(-1).id), expected);
      }
      assert.deepEqual(lists(), nextRange ? [initial, second] : [initial]);
      const fetched = mode === "pause" ? [2] : nextRange ? [2, 1, 35] : [2, 1];
      assert.deepEqual(requests.filter(path => typeof path === "string"),
        fetched.map(minute => `/v1/replay/part-${minute}/image`));
      if (mode !== "exit" && mode !== "moveFocus") {
        const window = nextRange ? page.locator("dialog.replay-window[open]") : expanded;
        await window.locator(".replay-close").click();
      }
      await expanded.waitFor({ state: "detached" });
      assert.equal(await page.locator("html.replay-filling, .replay-window").count(), 0);
      await close.click();
    }
    holdMinute = 1;
    failedMinutes = [1];
    minutes = [1, 35];
    await render();
    await picker.selectOption({ label: "05:00–05:30" });
    await failure.waitFor();
    assert.deepEqual(lists(), [initial]);
    await close.click();
    frameIssue = "offline";
    await render();
    await primary.click();
    await failure.waitFor();
    assert.match(await failure.textContent(), /連不上/);
    assert.deepEqual(lists(), [initial]);
    await close.click();
    frameIssue = "held";
    for (const interaction of ["pause", "seek", "close"]) {
      let finish;
      holdPicture = new Promise(resolve => { finish = resolve; });
      await render();
      const pending = page.waitForRequest("**/part-1/image");
      await primary.click();
      await pending;
      if (interaction === "pause") await page.locator(".replay-play[data-state=pause]").click();
      if (interaction === "seek") await page.locator(".replay-stage").press("l");
      if (interaction === "close") await close.click();
      finish();
      if (interaction === "close") {
        await primary.waitFor();
        assert.equal(await page.locator(".replay-player").count(), 0);
      } else {
        await failure.waitFor();
        if (interaction === "pause") {
          await page.locator(".replay-play").click();
          await page.locator(".replay-play[data-state=play]").waitFor();
        }
        await close.click();
      }
      assert(lists().every(range => range[1] === initial[1]));
    }
    // A third scoped index can skip empty parts without starting a
    // fourth lookup. Only the chosen half hour may fetch image bytes.
    frameIssue = "missing";
    minutes = [1, 95, 125];
    const remaining = [start + 3600000, start + 14400000, "four"];
    for (const grid of [false, true]) {
      if (grid) await page.setViewportSize({ width: 960, height: 800 });
      await render(grid);
      if (grid) await page.getByText("0:01", { exact: true }).waitFor();
      await primary.click();
      await canvas.waitFor();
      assert.deepEqual(lists(), [initial, second, remaining]);
      assert.equal(grid ? await primary.textContent() : await picker.locator("option:checked").textContent(), "06:30–07:00");
      assert.equal(await page.locator(".replay-slider-input").getAttribute("max"), "1000");
      assert(requests.includes("/v1/replay/part-95/image"));
      assert(!requests.includes("/v1/replay/part-125/image"));
      if (grid) assert(await primary.evaluate(node => node === document.activeElement));
      else await close.click();
    }
    await page.setViewportSize({ width: 390, height: 860 });
    // A bad picture in the combined list must not strand a later
    // usable range. An empty list cost no image requests.
    for (const grid of [false, true]) {
      frameIssue = grid ? "broken" : "missing";
      if (grid) await page.setViewportSize({ width: 960, height: 800 });
      minutes = grid ? [1, 95, 125, 155] : [1, 65, 125, 155];
      failedMinutes = [1, 65, 95];
      await render(grid);
      if (grid) await page.getByText("0:01", { exact: true }).waitFor();
      await primary.click();
      await canvas.waitFor();
      assert.deepEqual(lists(), [initial, second, remaining]);
      assert.equal(grid ? await primary.textContent() : await picker.locator("option:checked").textContent(), "07:00–07:30");
      assert(requests.includes("/v1/replay/part-125/image"));
      assert(!requests.includes("/v1/replay/part-155/image"));
      if (grid) assert(await primary.evaluate(node => node === document.activeElement));
      else await close.click();
    }
    await page.setViewportSize({ width: 390, height: 860 });
    frameIssue = "missing";
    // Pausing overrides automatic recovery even after the list was fetched.
    holdMinute = 95;
    let releasePart;
    holdPicture = new Promise(resolve => { releasePart = resolve; });
    await render();
    const pendingPart = page.waitForRequest("**/part-95/image");
    await primary.click();
    await pendingPart;
    await page.locator(".replay-play[data-state=pause]").click();
    releasePart();
    await failure.waitFor();
    assert.equal(await picker.locator("option:checked").textContent(), "06:30–07:00");
    assert(!requests.includes("/v1/replay/part-125/image"));
    await close.click();
    // Limit image reads to three nonempty parts even with more metadata.
    minutes = [1, 35, 65, 95];
    failedMinutes = [1, 35, 65];
    await render();
    await primary.click();
    await failure.waitFor();
    assert.deepEqual(lists(), [initial, second, remaining]);
    assert(!requests.includes("/v1/replay/part-95/image"));
    await close.click();
    failedMinutes = [1];
    // In a time-scoped visit, minute 65 is excluded by a capture gap,
    // and minute 95 is outside the advertised parts.
    minutes = [1, 65, 95, 125];
    await render(false, false, true);
    await primary.click();
    await canvas.waitFor();
    assert.equal(await picker.locator("option:checked").textContent(), "07:00–07:30");
    assert.deepEqual(lists().at(-1), [start + 3600000, start + 9000000, null]);
    assert.deepEqual(requests.filter(path => typeof path === "string"),
      ["/v1/replay/part-1/image", "/v1/replay/part-125/image"]);
    await close.click();
    minutes = [1, 35];
    frameIssue = null;
    // The first range still overlaps retention, but its only picture expired.
    await page.clock.setFixedTime(new Date("2026-01-02T05:15:00Z"));
    for (const trigger of [primary, page.locator(".activity-replay-toggle")]) {
      await render();
      await trigger.click();
      await canvas.waitFor();
      assert.deepEqual(lists(), [first, second]);
      assert.equal(await picker.locator("option:checked").textContent(), "05:30–06:00");
      await page.locator(".replay-collapse").click();
      assert(await trigger.evaluate(node => node === document.activeElement));
    }
    await render();
    await picker.selectOption({ label: "05:00–05:30" });
    await empty.waitFor();
    assert.deepEqual(lists(), [first]);
    await page.locator(".replay-collapse").click();
    await render();
    disconnected = true;
    await primary.click();
    await page.locator(".replay-error").waitFor();
    assert.deepEqual(lists(), [first]);
    disconnected = false;
    await page.locator(".replay-collapse").click();
    await page.setViewportSize({ width: 960, height: 800 });
    for (const trigger of [primary, page.locator(".card-replay summary")]) {
      await render(true);
      await page.getByText("這段時間沒有可回放的畫面", { exact: true }).waitFor();
      assert.deepEqual(lists(), [first]); // A poster alone must not traverse the visit.
      await trigger.click();
      await canvas.waitFor();
      assert.equal(await primary.textContent(), "05:30–06:00");
      assert.deepEqual(lists().at(-1), second);
      assert(await trigger.evaluate(node => node === document.activeElement));
      await picker.selectOption({ label: "05:00–05:30" });
      await empty.waitFor();
      assert.equal(await primary.textContent(), "05:00–05:30");
    }
    await page.clock.setFixedTime(new Date("2026-01-02T05:45:00Z"));
    await render();
    await primary.click();
    await empty.waitFor();
    assert.deepEqual(lists().map(request => request[1]), [60, 90, 240].map(minute => start + minute * 60000));
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "manyParts") {
    await page.setViewportSize({ width: 320, height: 568 });
    const start = Date.UTC(2026, 0, 1, 5);
    await page.evaluate(start => {
      prefs = { categories: [{ id: "learning", name: "學習", color: "#425545" }] };
      window.fourHours = { id: "four", start_ms: start, end_ms: start + 14400000, category: "learning",
        app: "org.example.notes", title: "合成資料", source: "user", replay_linked: true, has_replay: true,
        replay_parts: Array.from({ length: 8 }, (_, i) => i) };
      activityList(document.body, [fourHours]);
    }, start);
    const row = page.locator(".activity-replay-parts");
    const primary = row.locator("button");
    const picker = row.getByRole("combobox", { name: "選擇時段" });
    const card = page.locator(".activity-replay-toggle");
    assert.equal(await primary.textContent(), "播放 05:00–05:30");
    assert.equal(await picker.locator("option").count(), 10);
    assert((await picker.boundingBox()).height >= 44);
    assert((await row.boundingBox()).height <= 102);
    assert.equal(requests.length, 0);
    const latest = () => requests.filter(Array.isArray).at(-1);
    await picker.selectOption({ label: "08:30–09:00" });
    await page.locator(".replay-stage canvas").waitFor();
    assert.deepEqual(latest(), [start + 12600000, start + 14400000, "four"]);
    await page.locator(".replay-play").tap();
    await page.locator(".replay-collapse").click();
    assert(await picker.evaluate(node => node === document.activeElement && node.selectedIndex === 0));
    assert.equal(await primary.textContent(), "續播 08:30–09:00");
    assert((await card.getAttribute("aria-label")).endsWith("續播 08:30–09:00 時段回放"));
    await card.click();
    await page.locator(".replay-stage canvas").waitFor();
    assert.deepEqual(latest(), [start + 12600000, start + 14400000, "four"]);
    await picker.selectOption({ label: "完整回放" });
    await page.locator(".replay-stage canvas").waitFor();
    assert.deepEqual(latest(), [start, start + 14400000, "four"]);
    await page.locator(".replay-collapse").click();
    await page.setViewportSize({ width: 960, height: 800 });
    await page.evaluate(() => {
      view = "grid";
      document.body.replaceChildren(detailReplay(fourHours, () => true));
    });
    await picker.selectOption({ label: "06:00–06:30" });
    await page.locator(".replay-stage canvas").waitFor();
    assert.deepEqual(latest(), [start + 3600000, start + 5400000, "four"]);
    assert.equal(await primary.textContent(), "06:00–06:30");
    await picker.selectOption({ label: "完整回放" });
    await page.locator(".replay-stage canvas").waitFor();
    assert.equal(await primary.textContent(), "完整回放");
    assert.deepEqual(latest(), [start, start + 14400000, "four"]);
    await page.clock.setFixedTime(new Date("2026-01-02T05:30:00Z"));
    await primary.focus();
    await picker.focus();
    assert(await picker.locator("option").nth(1).isDisabled());
    assert(await picker.locator("option").nth(2).isEnabled());
    // The schedule detail has both a range button and a poster.
    // The first part can expire while either control is idle.
    for (const trigger of [primary, page.locator(".card-replay summary")]) {
      await page.clock.setFixedTime(new Date("2026-01-02T05:29:59Z"));
      await page.evaluate(() => {
        replayMemory.clear();
        document.body.replaceChildren(detailReplay(fourHours, () => true));
      });
      await page.locator(".replay-poster img").waitFor();
      assert.equal(await primary.textContent(), "05:00–05:30");
      await page.clock.setFixedTime(new Date("2026-01-02T05:30:00Z"));
      await trigger.click();
      await page.locator(".replay-stage canvas").waitFor();
      assert.equal(await primary.textContent(), "05:30–06:00");
      assert.deepEqual(latest(), [start + 1800000, start + 3600000, "four"]);
      assert(await trigger.evaluate(node => node === document.activeElement));
    }
    // An idle list can keep the first half hour on its main button
    // while that range expires. Never request that stale selection.
    await page.clock.setFixedTime(new Date("2026-01-02T05:29:59Z"));
    await page.evaluate(() => {
      replayMemory.clear();
      view = "list";
      document.body.replaceChildren();
      activityList(document.body, [fourHours]);
    });
    assert.equal(await primary.textContent(), "播放 05:00–05:30");
    await page.clock.setFixedTime(new Date("2026-01-02T05:30:00Z"));
    await primary.click();
    await page.locator(".replay-stage canvas").waitFor();
    assert.deepEqual(latest(), [start + 1800000, start + 3600000, "four"]);
    assert(await primary.isHidden());
    assert.equal(await picker.locator("option:checked").textContent(), "05:30–06:00");
    // The first choice went stale while the picker was open.
    const beforeStaleChoice = requests.filter(Array.isArray).length;
    await picker.evaluate(node => {
      node.selectedIndex = 1;
      node.dispatchEvent(new Event("change"));
    });
    assert.equal(await picker.locator("option:checked").textContent(), "05:30–06:00");
    assert(await picker.locator("option").nth(1).isDisabled());
    assert.equal(requests.filter(Array.isArray).length, beforeStaleChoice);
    await page.locator(".replay-collapse").click();
    assert(await primary.evaluate(node => node === document.activeElement));
    // With no surviving range the detail must not fetch an expired
    // image or issue a request for an empty time interval.
    await page.evaluate(() => {
      view = "grid";
      document.body.replaceChildren(detailReplay(fourHours, () => true));
    });
    await page.locator(".replay-poster img").waitFor();
    const beforeExpiry = requests.length;
    await page.clock.setFixedTime(new Date("2026-01-02T09:00:00Z"));
    await primary.click();
    await page.getByText("這段活動已超過回放保存期限。").waitFor();
    assert.equal(await page.locator(".replay-poster img, .replay-stage canvas").count(), 0);
    assert.equal(requests.length, beforeExpiry);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "parts") {
    await page.setViewportSize({ width: 320, height: 568 });
    const from = Date.UTC(2026, 0, 1, 9);
    await page.evaluate(from => {
      prefs = { categories: [{ id: "learning", name: "學習", color: "#425545" }] };
      window.longVisit = length => activityList(document.body, [{ id: "long", start_ms: from, end_ms: from + length, category: "learning",
        app: "org.example.notes", title: "合成資料", summary: "安排週末的播種工作", source: "user", replay_linked: true, has_replay: true, replay_parts: [0, 1] }]);
      window.longVisit(2700000);
    }, from);
    const primary = page.locator(".activity-replay-parts button");
    const picker = page.getByRole("combobox", { name: "選擇時段" });
    assert.equal(await primary.count(), 1);
    assert.equal(await picker.locator("option").count(), 4);
    assert((await page.locator(".activity-replay-parts").boundingBox()).height <= 52);
    const resume = page.getByRole("button", { name: /^續播 .* 時段回放$/ });
    assert.equal(await resume.count(), 0);
    assert.equal(requests.length, 0);
    const mainCard = page.locator(".activity-replay-toggle");
    async function checkTarget(index, label) {
      assert.equal(await primary.textContent(), label);
      assert.equal(await picker.locator("option").nth(index + 1).textContent(), label.slice(3));
      assert((await mainCard.getAttribute("aria-label")).endsWith(`，${label} 時段回放`));
      assert.equal(await primary.getAttribute("aria-label"), `${label} 時段回放`);
    }
    await checkTarget(0, "播放 09:00–09:22");
    await mainCard.click();
    assert.match(await mainCard.getAttribute("aria-label"), /，收合時段回放$/);
    await page.locator(".replay-stage canvas").waitFor();
    assert.deepEqual(requests[0], [from, from + 1350000, "long"]);
    await page.locator(".replay-collapse").click();
    assert(await mainCard.evaluate(node => node === document.activeElement));
    await picker.selectOption({ label: "完整回放" });
    await page.locator(".replay-stage canvas").waitFor();
    assert.deepEqual(requests.filter(Array.isArray).at(-1), [from, from + 2700000, "long"]);
    await page.locator(".replay-collapse").click();
    await picker.selectOption({ label: "09:22–09:45" });
    await page.locator(".replay-stage canvas").waitFor();
    assert.equal(await page.locator(".replay-play").getAttribute("data-state"), "pause");
    await page.locator(".replay-play").click();
    const visiblePanel = async () => {
      await page.waitForFunction(() => {
        const box = document.querySelector(".inline-card-replay").getBoundingClientRect();
        return box.top >= 0 && box.bottom <= innerHeight;
      });
      assert((await page.locator(".replay-stage").boundingBox()).height >= 160);
    };
    await visiblePanel();
    await page.locator(".replay-zoom").tap();
    await page.locator(".replay-pan").waitFor();
    await visiblePanel();
    await page.locator(".replay-zoom").tap();
    await page.setViewportSize({ width: 320, height: 740 });
    assert.deepEqual(requests.filter(Array.isArray).at(-1), [from + 1350000, from + 2700000, "long"]);
    assert(await primary.isHidden());
    assert.equal(await picker.locator("option:checked").textContent(), "09:22–09:45");
    assert(await page.locator(".replay-period-heading").isHidden());
    const remove = page.getByRole("button", { name: "刪除這張回放畫面" });
    assert.equal(await remove.count(), 0);
    const read = page.getByRole("button", { name: "朗讀畫面資訊" });
    await read.tap();
    assert((await remove.boundingBox()).height >= 44);
    await remove.tap();
    await page.locator(".replay-confirm").getByRole("button", { name: "取消" }).click();
    assert(await remove.evaluate(node => node === document.activeElement && node.offsetWidth >= 44));
    await read.tap();
    assert(await read.evaluate(node => {
      const box = node.getBoundingClientRect();
      return box.width >= 44 && box.height >= 44 && getComputedStyle(node).clipPath === "none";
    }));
    await read.tap();
    assert.equal(await read.getAttribute("aria-expanded"), "true");
    assert.equal(await page.locator(".replay-stamp").getAttribute("aria-hidden"), "false");
    assert.match(await page.locator(".replay-stamp").innerText(), /09:22:30，Notes。活動說明，合成資料，安排週末的播種工作/);
    assert(await page.locator(".replay-stamp").evaluate(node => node.scrollWidth <= node.offsetWidth));
    await page.getByRole("status").filter({ hasText: "09:22:30，Notes。活動說明，合成資料，安排週末的播種工作" }).waitFor({ state: "attached" });
    assert(await read.evaluate(node => node.getBoundingClientRect().width >= 44 && document.documentElement.scrollWidth <= innerWidth));
    assert(await picker.evaluate(node => node.offsetHeight >= 44 && document.documentElement.scrollWidth <= innerWidth));
    await auditPlayer();
    await read.press("Enter");
    assert.equal(await read.getAttribute("aria-expanded"), "false");
    assert.equal(await page.locator(".replay-stamp").getAttribute("aria-hidden"), "true");
    await read.press("Enter");
    assert.equal(await read.getAttribute("aria-expanded"), "true");
    const progress = page.locator(".replay-slider-input");
    const next = page.getByRole("button", { name: "下一張", exact: true });
    const previous = page.getByRole("button", { name: "上一張", exact: true });
    for (const step of [previous, next]) {
      assert(["上一張", "下一張"].includes(await step.innerText()));
      const bounds = await step.boundingBox();
      assert(bounds.width >= 44 && bounds.height >= 44 && bounds.x >= 0 && bounds.x + bounds.width <= 320);
    }
    await next.tap();
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    await previous.press("Enter");
    assert(await previous.evaluate(node => node === document.activeElement && node.getAttribute("aria-disabled") === "true"));
    assert.equal(await progress.inputValue(), "0");
    await next.tap();
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    assert.equal(await read.getAttribute("aria-expanded"), "false");
    await page.locator(".replay-player").evaluate(node => {
      node.requestFullscreen = () => Promise.reject(new Error("Denied"));
    });
    await page.locator(".replay-full").click();
    await page.getByRole("dialog", { name: "全螢幕回放" }).waitFor();
    await page.keyboard.press("Escape");
    assert.equal(await progress.inputValue(), "1000");
    assert(await page.locator(".replay-full").evaluate(node => node === document.activeElement));
    await page.locator(".replay-collapse").click();
    assert(await picker.evaluate(node => node === document.activeElement && node.selectedIndex === 0));
    assert.equal(await resume.textContent(), "續播 09:22–09:45");
    await page.evaluate(() => {
      document.body.replaceChildren();
      window.longVisit(2760000);
      // Capture the restored offset before the next animation frame advances it.
      const observer = new MutationObserver(() => {
        const input = document.querySelector(".replay-slider-input");
        if (!input) return;
        window.restoredPosition = input.value;
        observer.disconnect();
      });
      observer.observe(document.body, { childList: true, subtree: true });
    });
    assert.equal(await resume.textContent(), "續播 09:23–09:46");
    await checkTarget(1, "續播 09:23–09:46");
    await mainCard.click();
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    assert.equal(await page.locator(".replay-play").getAttribute("data-state"), "pause");
    assert.equal(await page.evaluate(() => restoredPosition), "1000");
    assert.match(await progress.getAttribute("aria-valuetext"), /09:30:00/);
    assert.deepEqual(requests.filter(Array.isArray).at(-1), [from + 1380000, from + 2760000, "long"]);
    await page.locator(".replay-collapse").click();
    await resume.tap();
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    assert.deepEqual(requests.filter(Array.isArray).at(-1), [from + 1380000, from + 2760000, "long"]);
    await page.locator(".replay-collapse").click();
    await picker.selectOption({ label: "09:00–09:23" });
    await page.locator(".replay-stage canvas").waitFor();
    await page.locator(".replay-collapse").click();
    assert.equal(await resume.textContent(), "續播 09:00–09:23");
    await page.evaluate(() => { document.body.replaceChildren(); window.longVisit(2760000); });
    await mainCard.click();
    await page.locator(".replay-stage canvas").waitFor();
    assert.deepEqual(requests.filter(Array.isArray).at(-1), [from, from + 1380000, "long"]);
    await page.locator(".replay-collapse").click();
    await checkTarget(0, "續播 09:00–09:23");
    // Let just the first segment expire without refreshing the list.
    await page.clock.setFixedTime(new Date("2026-01-02T09:23:00Z"));
    await mainCard.click();
    await page.locator(".replay-stage canvas").waitFor();
    assert.deepEqual(requests.filter(Array.isArray).at(-1), [from + 1380000, from + 2760000, "long"]);
    await page.locator(".replay-collapse").click();
    await picker.focus();
    assert(await picker.locator("option").nth(1).isDisabled());
    await checkTarget(1, "續播 09:23–09:46");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  await page.evaluate(action => {
    const total = { zoomPlayback: 24, readiness: 1, fineScrub: 256, scrub: 3, tail: 3, missingTail: 3, chapters: 91, offline: 32, capacity: 90, gap: 12, resume: 24, expiry: 2, blockedWindow: 5, stall: 3, pausedStall: 3, pausedFailure: 3, fullscreen: 24, fallback: 24 }[action];
    const images = Array.from({length: total || 4}, (_, i) => i).map(i => ({ id: "demo-" + i, at_ms: Date.UTC(2026, 0, 1, 9, 0, i * (action === "chapters" ? 30 : 10)), app: "org.example.notes" }));
    const replace = action === "replace" || action === "evict";
    const gate = new Promise(resolve => { window.releaseIndex = () => resolve(replace ? images.slice(1) : images.slice(0, 3)); });
    window.openClip = (key, periodDay = null) => document.body.replaceChildren(...replayPlayer(images.slice(), {
      periodDay,
      memoryKey: key, current: () => true, setStop: stop => { window.stopPlayer = stop; },
    }));
    if (action === "panNotice" || action === "chapterNotice") {
      Object.defineProperty(document, "fullscreenEnabled", { value: false });
      images[0].at_ms = images[1].at_ms - (action === "panNotice" ? 2 : 45) * 60000;
      document.body.append(...replayPlayer(images.slice(0, 2), {
        current: () => true, setStop: stop => { window.stopPlayer = stop; }, refreshIndex: () => gate,
      }));
      return;
    }
    if (action === "emptyWait") {
      // Everything was deleted elsewhere while the player waited for more.
      document.body.append(...replayPlayer(images.slice(0, 2), {
        current: () => true, setStop: stop => { window.stopPlayer = stop; }, startPlaying: true,
        refreshIndex: () => new Promise(resolve => { window.releaseIndex = () => resolve([]); }),
        onEmpty: () => { window.emptied = true; },
      }));
      return;
    }
    if (action === "deleteRefresh") {
      window.checks = 0;
      const inlineHeading = el("div", null, "replay-heading");
      document.body.append(inlineHeading, ...replayPlayer(images.slice(0, 2), {
        inlineHeading, current: () => true, setStop: stop => { window.stopPlayer = stop; },
        onDelete: async item => { window.removed = item.id; },
        refreshIndex: () => ++window.checks === 1 ? gate : Promise.resolve(images.slice()),
      }));
      return;
    }
    if (action === "fling") {
      window.checks = 0;
      window.taps = [];
      document.addEventListener("click", event => {
        const button = event.target.closest("button");
        if (button) window.taps.push([button.className, event.isTrusted]);
      }, true);
      document.body.append(...replayPlayer(images.slice(), {
        current: () => true, setStop: stop => { window.stopPlayer = stop; },
        refreshIndex: async () => { window.checks++; throw new TypeError("offline"); },
      }));
      document.body.style.minHeight = "200vh";
      return;
    }
    if (action === "late" || action === "reconnect" || action === "manualRetry") {
      window.checks = 0;
      document.body.append(...replayPlayer(images.slice(0, 2), {
        current: () => true, setStop: stop => { window.stopPlayer = stop; },
        refreshIndex: async () => {
          window.checks++;
          if (["reconnect", "manualRetry"].includes(action) && window.checks === 1) throw new TypeError("offline");
          if (action === "manualRetry" && window.checks === 2) throw new TypeError("offline");
          return images.slice(0, action === "manualRetry" ? 3 : window.checks + 1);
        },
      }));
      return;
    }
    if (action === "regroup") {
      images[1].at_ms = images[0].at_ms;
      window.changeApp = () => { images[1] = { ...images[1], app: "org.example.other" }; };
      return window.openClip("original", "today");
    }
    if (action === "simultaneous") {
      images[1].at_ms = images[0].at_ms;
      window.removeSecond = () => images.splice(1, 1);
      return window.openClip("same-time");
    }
    if (action === "resume") return window.openClip("first");
    if (action === "fallback" || action === "expiry") {
      Object.defineProperty(document, "fullscreenEnabled", { value: false });
      document.body.append(el("button", "背景活動"));
    }
    document.body.append(...replayPlayer(images.slice(0, total || (replace ? 3 : 1)), {
      heading: action === "fullscreen" ? "合成全螢幕標題" : "",
      memoryKey: action === "missingTail" ? "missing-tail" : null,
      current: () => true, setStop: stop => { window.stopPlayer = stop; }, refreshIndex: total ? null : () => gate,
      onEmpty: () => { window.stopPlayer(); document.body.replaceChildren(); },
    }));
  }, action);
  const track = page.locator(".replay-slider-input");
  const play = page.locator(".replay-play");
  const first = page.locator('.replay-stage canvas[data-position="0"]');
  if (action === "readiness") {
    const status = page.locator('.replay-player [role="status"]').filter({ hasText: "回放已就緒" });
    await page.clock.runFor(750);
    assert.equal(await status.count(), 0);
    assert.equal(await first.count(), 0);
    release();
    await first.waitFor();
    await page.clock.runFor(100);
    assert.equal(await status.count(), 1);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  await first.waitFor();
  if (action === "panNotice" || action === "chapterNotice") {
    const minutes = action === "panNotice" ? 2 : 45;
    const marker = page.locator(".replay-gap-marks span");
    const checkGap = async () => {
      const rail = await track.boundingBox();
      const tick = await marker.boundingBox();
      assert.equal(await marker.count(), 1);
      assert(Math.abs(tick.x + tick.width / 2 - rail.x - rail.width / 2) < 1);
      assert(tick.y > rail.y + rail.height / 2 && tick.y + tick.height <= rail.y + rail.height);
      assert.equal(await marker.evaluate(node => getComputedStyle(node).pointerEvents), "none");
      assert((await track.getAttribute("aria-valuetext")).includes(`1 處沒有記錄，最長約 ${minutes} 分`));
    };
    await checkGap();
    if (minutes === 2) assert.equal(await page.locator(".replay-gap:visible").textContent(), "1 處沒有記錄，已跳過");
    const details = page.locator(".replay-read-picture");
    await details.press("Enter");
    assert((await page.locator(".replay-stamp").textContent()).includes(`1 處沒有記錄，最長約 ${minutes} 分`));
    await details.press("Enter");
    await page.setViewportSize({ width: 844, height: 390 });
    await page.locator(".replay-full").press("Enter");
    await page.locator(".replay-zoom").press("Enter");
    const notice = page.locator(".replay-notice");
    await checkGap();
    const pan = action === "panNotice";
    const control = pan ? page.getByRole("button", { name: "展開平移按鈕" }) :
      page.getByRole("combobox", { name: "跳至時段" });
    const checkControl = async () => {
      assert(await control.isVisible());
      assert.equal(await (pan ? control : control.locator("option:checked")).textContent(), pan ? "平移 ▾" : "跳至時段");
    };
    await checkControl();
    await play.press("Enter");
    await page.clock.runFor(1250);
    await notice.waitFor();
    assert.match(await notice.textContent(), /^跳過 /);
    await checkControl();
    await page.clock.runFor(1000);
    assert.equal(await play.getAttribute("aria-label"), "取消續播");
    assert(await notice.isVisible());
    assert.equal(await notice.textContent(), "確認後續");
    await checkControl();
    await play.press("Enter");
    assert(await notice.isHidden());
    await checkControl();
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "zoomPlayback") {
    const stage = page.locator(".replay-stage");
    const zoom = page.locator(".replay-zoom");
    await stage.dblclick();
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.equal(await track.inputValue(), "0");
    await stage.dblclick();
    assert(await page.locator(".replay-pan").isHidden());
    await play.click();
    await zoom.click();
    assert.equal(await play.getAttribute("data-state"), "pause");
    await stage.tap({ position: { x: 80, y: 120 } });
    assert.equal(await play.getAttribute("data-state"), "play");
    await stage.tap({ position: { x: 200, y: 260 } });
    assert.equal(await play.getAttribute("data-state"), "pause");
    assert(await page.locator(".replay-pan").isVisible());
    await zoom.click();
    await stage.dblclick();
    assert.equal(await play.getAttribute("data-state"), "pause");
    assert(await page.locator(".replay-pan").isVisible());
    await zoom.click();
    const before = Number(await track.inputValue());
    const touch = await page.context().newCDPSession(page);
    const box = await stage.boundingBox();
    const pinch = (type, span) => touch.send("Input.dispatchTouchEvent", { type, touchPoints: span ?
      [-1, 1].map((side, id) => ({ id, x: box.x + box.width / 2 + span * side, y: box.y + box.height / 2 })) : [] });
    await pinch("touchStart", 30);
    await pinch("touchMove", 60);
    await pinch("touchMove", 80);
    await pinch("touchEnd");
    await page.locator(".replay-pan").waitFor();
    await page.waitForFunction(at => +document.querySelector(".replay-slider-input").value > at + 250, before);
    assert.equal(await play.getAttribute("data-state"), "pause");
    // Start with a real one-finger scrub. Only then introduce the second contact.
    for (const running of [true, false]) {
      await zoom.click();
      if (!running) await play.click();
      const one = (type, dx) => touch.send("Input.dispatchTouchEvent", { type, touchPoints: [
        { id: 0, x: box.x + box.width / 2 + dx, y: box.y + box.height / 2 },
      ] });
      await one("touchStart", -65);
      await one("touchMove", -30);
      await page.locator(".replay-scrub-time").waitFor();
      const at = Number(await track.inputValue());
      await pinch("touchStart", 30);
      await pinch("touchMove", 65);
      await pinch("touchEnd");
      await page.locator(".replay-pan").waitFor();
      assert.equal(await play.getAttribute("data-state"), running ? "pause" : "play");
      assert(await page.locator(".replay-scrub-time").isHidden());
      if (running) await page.waitForFunction(value => +document.querySelector(".replay-slider-input").value > value, at);
      else assert.equal(Number(await track.inputValue()), at);
    }
    // A second pinch about the center must keep the same line of text
    // there after a pan. Our portrait fixture fills the height.
    await page.getByRole("button", { name: "向下查看" }).tap();
    const line = () => stage.evaluate(node => {
      const scale = Number(node.style.getPropertyValue("--zoom-scale"));
      const origin = parseFloat(node.style.getPropertyValue("--zoom-y"));
      return 50 + (origin - 50) * (scale - 1) / scale;
    });
    const anchor = await line();
    assert(anchor > 55);
    const rect = await stage.boundingBox();
    const centeredPinch = (type, span) => touch.send("Input.dispatchTouchEvent", { type, touchPoints: span ?
      [-1, 1].map((side, id) => ({ id, x: rect.x + rect.width / 2 + span * side, y: rect.y + rect.height / 2 })) : [] });
    await centeredPinch("touchStart", 40);
    await centeredPinch("touchMove", 55);
    await centeredPinch("touchMove", 70);
    await centeredPinch("touchEnd");
    assert(Math.abs((await line()) - anchor) < .2, "Second pinch lost the selected line");
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "fling") {
    const info = page.locator(".replay-read-picture");
    const retry = page.locator(".replay-retry-list");
    await retry.waitFor();
    const box = await page.locator(".replay-stage").boundingBox();
    const touch = await page.context().newCDPSession(page);
    const move = (type, x, y) => touch.send("Input.dispatchTouchEvent", {
      type, touchPoints: type === "touchEnd" ? [] : [{ x: box.x + x * box.width, y: box.y + y * box.height }],
    });
    // A quick horizontal drag must leave the next tap to the browser.
    // Each control gets exactly one trusted click, even when it changes layout.
    for (const button of [info, retry]) {
      await track.press("Home");
      await move("touchStart", .2, .5);
      await move("touchMove", .65, .5);
      await page.locator(".replay-scrub-time").waitFor();
      await move("touchEnd");
      await page.locator(".replay-scrub-time").waitFor({ state: "hidden" });
      await button.tap();
      assert.deepEqual(await page.evaluate(() => window.taps.splice(0)), [[await button.getAttribute("class"), true]]);
      if (button === info) {
        assert.equal(await info.getAttribute("aria-expanded"), "true");
        await info.press("Enter");
        await page.evaluate(() => { window.taps.length = 0; });
      } else assert.equal(await page.evaluate(() => window.checks), 2);
    }
    const position = await track.inputValue();
    assert.equal(await page.evaluate(() => scrollY), 0);
    await move("touchStart", .5, .7);
    await move("touchMove", .5, .45);
    await move("touchMove", .5, .2);
    await move("touchEnd");
    await page.waitForFunction(() => scrollY > 0);
    assert.equal(await track.inputValue(), position);
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "fineScrub") {
    const box = await page.locator(".replay-stage").boundingBox();
    const touch = await page.context().newCDPSession(page);
    const move = (type, x, y) => touch.send("Input.dispatchTouchEvent", {
      type, touchPoints: type === "touchEnd" ? [] : [{ x: box.x + x * box.width, y: box.y + box.height / 2 + y }],
    });
    const time = page.locator(".replay-scrub-time");
    await move("touchStart", .2, 0);
    await move("touchMove", .45, 0);
    await time.filter({ hasText: "上移可微調" }).waitFor();
    const pos = async () => Number(await track.inputValue());
    const initial = await pos();
    assert(Math.abs(initial - Number(await track.getAttribute("max")) / 4) < 5, String(initial));
    await move("touchMove", .45, -80);
    await time.filter({ hasText: /^微調 · / }).waitFor();
    assert.equal(await pos(), initial);
    await move("touchMove", .7, -52);
    await page.waitForFunction(at => +document.querySelector(".replay-slider-input").value > at, initial);
    const fine = await pos();
    assert(Math.abs(fine - initial - 1500) < 2, JSON.stringify({ initial, fine }));
    await move("touchMove", .7, -20);
    await time.filter({ hasText: "微調" }).waitFor({state:"hidden"});
    assert.equal(await pos(), fine);
    await move("touchMove", .45, 0);
    await move("touchEnd");
    await time.waitFor({ state: "hidden" });
    assert(Math.abs(await pos() - 1500) < 5, String(await pos()));
    await move("touchStart", .2, 0);
    await move("touchMove", .45, 0);
    await time.waitFor();
    assert(!(await time.textContent()).includes("微調"));
    await move("touchEnd");
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "scrub") {
    const stage = page.locator(".replay-stage");
    const box = await stage.boundingBox();
    const x = box.x + box.width * .1, y = box.y + box.height / 2;
    await page.mouse.move(x, y);
    await page.mouse.down();
    await page.mouse.move(x + 4, y + 35);
    await page.mouse.move(x + 180, y + 50);
    await page.mouse.up();
    assert.equal(await track.inputValue(), "0");
    assert.equal(await play.getAttribute("data-state"), "play");
    const touch = await page.context().newCDPSession(page);
    const move = (type, dx, dy) => touch.send("Input.dispatchTouchEvent", {
      type, touchPoints: type === "touchEnd" ? [] : [{ x: x + dx, y: y + dy }],
    });
    // A drag takes over from the jump label, even after the old timeout.
    const time = page.locator(".replay-scrub-time");
    await track.evaluate(input => { input.value = 500; input.dispatchEvent(new Event("input")); });
    await track.press("j");
    assert.equal(await time.innerText(), "目標擷取時間 09:00:00");
    await move("touchStart", 0, 0);
    await move("touchMove", box.width * .3, 10);
    await move("touchMove", box.width * .8, 40);
    await time.filter({ hasText: "尋找擷取畫面 09:00:20…" }).waitFor();
    await page.waitForTimeout(1400);
    assert(await time.isVisible());
    assert(await first.isVisible());
    release();
    await time.filter({ hasText: /^擷取 09:00:20$/ }).waitFor();
    const target = page.locator('.replay-stage canvas[data-position="2"]');
    assert.deepEqual(await target.evaluate(node => {
      const pixel = document.createElement("canvas").getContext("2d");
      pixel.drawImage(node, 0, 0);
      return [...pixel.getImageData(0, 0, 1, 1).data];
    }), [0, 0, 255, 255]);
    await move("touchEnd");
    await time.waitFor({ state: "hidden" });
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.equal(requests.filter(url => url.endsWith("/demo-2/image")).length, 1);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "emptyWait") {
    await page.locator(".replay-gap").filter({ hasText: "確認後續" }).waitFor();
    await page.evaluate(() => window.releaseIndex());
    await page.waitForFunction(() => window.emptied === true);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "deleteRefresh") {
    // The first list request starts before deletion but completes afterwards.
    // Both responses include the removed ID and a new, distinct capture.
    await page.clock.runFor(1500);
    assert.equal(await page.evaluate(() => window.checks), 1);
    await page.locator(".replay-read-picture").click();
    await page.getByRole("button", { name: "刪除這張回放畫面" }).click();
    await page.locator(".replay-confirm-yes").click();
    assert.equal(await page.evaluate(() => window.removed), "demo-0");
    await page.locator('.replay-stage[aria-label*="09:00:10"]').waitFor();
    assert.equal(await track.getAttribute("max"), "1000");
    await page.evaluate(() => window.releaseIndex());
    await page.clock.runFor(100);
    assert.equal(await track.getAttribute("max"), "1750");
    assert.equal(await track.inputValue(), "0");
    await page.clock.runFor(12000);
    assert.equal(await page.evaluate(() => window.checks), 2);
    assert.equal(await track.getAttribute("max"), "2300");
    assert.equal(await play.getAttribute("data-state"), "play");
    await track.press("End");
    await page.locator('.replay-stage[aria-label*="09:00:30"]').waitFor();
    await track.press("Home");
    await page.locator('.replay-stage[aria-label*="09:00:10"]').waitFor();
    assert.equal(requests.filter(url => url.endsWith("/demo-0/image")).length, 1);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "manualRetry") {
    await page.setViewportSize({ width: 320, height: 568 });
    const retry = page.getByRole("button", { name: "重試載入其他回放畫面" });
    await play.press("Enter");
    await page.clock.runFor(1200);
    assert.equal(await page.evaluate(() => window.checks), 1);
    assert(await retry.isHidden());
    await play.press("Enter");
    assert(await retry.isVisible());
    assert.equal(await retry.getAttribute("title"), "重試載入其他回放畫面");
    assert.equal(await retry.innerText(), "重試載入");
    assert(await retry.evaluate(node => node.offsetHeight >= 44 && node.offsetWidth >= 44 &&
      node.getBoundingClientRect().right <= innerWidth && document.documentElement.scrollWidth <= innerWidth));
    const paused = await track.inputValue();
    await retry.press("Enter");
    assert.equal(await page.locator(".replay-gap").textContent(), "重試失敗");
    assert(await retry.isVisible());
    assert.equal(await track.inputValue(), paused);
    assert.equal(await play.getAttribute("data-state"), "play");
    await retry.press("Enter");
    assert.equal(await track.getAttribute("max"), "2300");
    assert.equal(await track.inputValue(), paused);
    assert.equal(await play.getAttribute("data-state"), "play");
    assert(await play.evaluate(node => node === document.activeElement));
    assert(await retry.isHidden());
    assert.match(await page.locator(".replay-gap").textContent(), CONDENSED);
    await page.clock.fastForward(60000);
    assert.equal(await page.evaluate(() => window.checks), 3);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "reconnect") {
    await track.press("ArrowRight");
    await page.clock.runFor(2000);
    assert.equal(await page.evaluate(() => window.checks), 1);
    await page.evaluate(() => window.dispatchEvent(new Event("online")));
    assert.equal(await track.getAttribute("max"), "2300");
    assert.equal(await track.inputValue(), "1000");
    assert.equal(await play.getAttribute("data-state"), "play");
    await page.evaluate(() => window.dispatchEvent(new Event("online")));
    await page.clock.fastForward(60000);
    assert.equal(await page.evaluate(() => window.checks), 2);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "late") {
    await track.press("ArrowRight");
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    await page.clock.runFor(2000);
    assert.equal(await page.evaluate(() => window.checks), 1);
    assert.equal(await track.getAttribute("max"), "1750");
    await page.clock.runFor(12000);
    assert.equal(await track.getAttribute("max"), "2300");
    assert.equal(await track.inputValue(), "1000");
    assert.equal(await play.getAttribute("data-state"), "play");
    await track.press("ArrowRight");
    await page.locator('.replay-stage canvas[data-position="2"]').waitFor();
    await page.clock.fastForward(60000);
    assert.equal(await page.evaluate(() => window.checks), 2);
    await page.evaluate(() => window.dispatchEvent(new Event("online")));
    assert.equal(await track.getAttribute("max"), "2700");
    assert.equal(await track.inputValue(), "1750");
    assert.equal(await play.getAttribute("data-state"), "play");
    await page.evaluate(() => window.dispatchEvent(new Event("online")));
    assert.equal(await page.evaluate(() => window.checks), 3);
    await page.clock.fastForward(16000);
    await play.click();
    assert.equal(await page.evaluate(() => window.checks), 4);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "tail" || action === "missingTail") {
    const held = page.locator('.replay-stage canvas[data-position="1"]');
    await play.click();
    await page.locator(".replay-frame-error:visible").waitFor();
    assert(await held.isVisible());
    if (action === "missingTail") {
      assert.equal(await track.inputValue(), "1750");
      assert.equal(await page.evaluate(() => replayMemory.get("missing-tail")?.id), "demo-2");
      assert.match(await page.locator(".replay-frame-error p").textContent(), /09:00:20 暫時無法載入，畫面停在 09:00:10/);
    }
    await auditPlayer();
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.match(await track.getAttribute("aria-valuetext"), /09:00:20/);
    await page.getByRole("button", { name: "重試", exact: true }).click();
    await page.locator(".replay-frame-error:visible").waitFor();
    assert(await held.isVisible());
    await page.locator(".replay-stage").press("i");
    await page.getByRole("status").filter({ hasText: "回放畫面，09:00:10，Notes" }).waitFor({ state: "attached" });
    await page.getByRole("button", { name: "查看已載入的 09:00:10" }).click();
    assert.equal(await track.inputValue(), "1000");
    assert(await held.isVisible());
    await track.evaluate(input => { input.value = 2000; input.dispatchEvent(new Event("input")); });
    await page.locator(".replay-frame-error:visible").waitFor();
    assert.equal(await page.locator(".replay-stage canvas").count(), 0);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "chapters") {
    await page.setViewportSize({ width: 320, height: 740 });
    const menu = page.getByRole("combobox", { name: "跳至時段" });
    assert.deepEqual(await menu.locator("option").allTextContents(), ["跳至時段", "09:00:00–09:22:00", "09:22:30–09:45:00"]);
    assert(await menu.evaluate(node => node.getBoundingClientRect().height >= 44 && document.documentElement.scrollWidth <= innerWidth));
    await menu.selectOption("demo-45");
    await page.locator('.replay-stage canvas[data-position="45"]').waitFor();
    assert.equal(await track.inputValue(), "34700");
    assert.equal(await play.getAttribute("data-state"), "play");
    await page.locator(".replay-speed").selectOption("慢讀");
    await menu.selectOption("demo-0");
    await first.waitFor();
    await menu.selectOption("demo-45");
    assert.equal(await track.inputValue(), "90000");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "regroup") {
    const second = page.locator('.replay-stage canvas[data-position="1"]');
    const move = () => track.evaluate(input => { input.value = 1250; input.dispatchEvent(new Event("input")); });
    await move();
    await second.waitFor();
    await page.evaluate(() => { stopPlayer(); openClip("regrouped", "today"); });
    await second.waitFor();
    assert.equal(await track.inputValue(), "1250");
    await page.evaluate(() => { stopPlayer(); openClip("different-day", "tomorrow"); });
    await first.waitFor();
    assert.equal(await track.inputValue(), "0");
    await page.evaluate(() => { stopPlayer(); openClip("original", "today"); });
    await second.waitFor();
    assert.equal(await track.inputValue(), "1250");
    await page.evaluate(() => { stopPlayer(); changeApp(); openClip("unrelated", "today"); });
    await first.waitFor();
    assert.equal(await track.inputValue(), "0");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "simultaneous") {
    await track.evaluate(input => { input.value = input.replayStarts[1]; input.dispatchEvent(new Event("input")); });
    const second = page.locator('.replay-stage canvas[data-position="1"]');
    await second.waitFor();
    await page.evaluate(() => { window.stopPlayer(); window.openClip("same-time"); });
    await second.waitFor();
    assert.equal(await track.inputValue(), "1000");
    await page.evaluate(() => { window.stopPlayer(); window.removeSecond(); window.openClip("same-time"); });
    await first.waitFor();
    assert.equal(await track.inputValue(), "0");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "resume") {
    const speed = page.locator(".replay-speed");
    const steps = page.locator(".replay-picture-step:visible");
    assert.equal(await steps.count(), 2);
    const jumps = page.locator(".replay-step");
    assert.deepEqual(await jumps.allTextContents(), ["−1 秒", "+1 秒"]);
    assert.equal(await page.locator(".replay-step[data-minute]").count(), 0);
    const destination = page.locator(".replay-scrub-time");
    const forward = jumps.last();
    const back = jumps.first();
    assert(await back.isDisabled() && await forward.isEnabled());
    await back.press("Enter");
    await track.press("j");
    assert(await destination.isHidden());
    await track.press("End");
    assert(await back.isEnabled() && await forward.isDisabled());
    await forward.press("Enter");
    await track.press("l");
    assert(await destination.isHidden());
    await track.press("Home");
    await first.waitFor();
    assert(await back.isDisabled() && await forward.isEnabled());
    assert.equal(await forward.getAttribute("aria-description"), "目標擷取時間 09:00:10");
    assert.equal(await forward.getAttribute("title"), "回放快轉 1 秒，目標擷取時間 09:00:10");
    await page.setViewportSize({ width: 320, height: 740 });
    const rect = await forward.boundingBox();
    await page.mouse.move(rect.x + rect.width / 2, rect.y + rect.height / 2);
    await page.mouse.down();
    assert.equal(await track.inputValue(), "0");
    assert.equal(await forward.evaluate(button => getComputedStyle(button, "::after").content), '"目標擷取時間 09:00:10"');
    await page.mouse.up();
    assert.equal(await track.inputValue(), "1000");
    assert(await back.isEnabled());
    assert.equal(await destination.innerText(), "目標擷取時間 09:00:10");
    await page.getByRole("status").filter({ hasText: "目標擷取時間 09:00:10" }).waitFor({ state: "attached" });
    await track.press("j");
    assert.equal(await track.inputValue(), "0");
    assert(await back.isDisabled());
    assert.equal(await destination.innerText(), "目標擷取時間 09:00:00");
    await destination.waitFor({ state: "hidden" });
    const read = page.getByRole("button", { name: "朗讀畫面資訊" });
    const minutes = page.getByRole("combobox", { name: "跳至時間" });
    assert.equal(await read.getAttribute("aria-expanded"), "false");
    assert.deepEqual(await minutes.locator("option").allTextContents(),
      ["擷取 09:00", "09:00:00", "09:01:00", "09:02:00", "09:03:00"]);
    await play.click();
    assert.equal(await forward.getAttribute("aria-description"), null);
    await minutes.dispatchEvent("pointerdown");
    assert.equal(await play.getAttribute("data-state"), "play");
    assert((await minutes.boundingBox()).height >= 44);
    await minutes.selectOption({ label: "09:02:00" });
    await page.locator('.replay-stage canvas[data-position="12"]').waitFor();
    assert.equal(await play.getAttribute("data-state"), "play");
    assert(await minutes.evaluate(node => node === document.activeElement && node.selectedOptions[0].text === "擷取 09:02"));
    for (const mode of ["慢讀", "1×"]) {
      await speed.selectOption(mode);
      assert.equal(await minutes.evaluate(node => node.selectedOptions[0].text), "擷取 09:02");
      assert(await page.locator('.replay-stage canvas[data-position="12"]').isVisible());
    }
    await read.click();
    assert.equal(await minutes.count(), 0);
    await read.click();
    await minutes.selectOption({ label: "09:00:00" });
    await first.waitFor();
    assert.equal(await track.inputValue(), "0");
    const pausedBounds = await play.boundingBox();
    await play.click();
    // The same controls stay in place while playing.
    assert.equal(await steps.count(), 2);
    assert.deepEqual(await play.boundingBox(), pausedBounds);
    for (let i = 1; i <= 8; i++) {
      await track.press("ArrowRight");
      await page.locator(`.replay-stage canvas[data-position="${i}"]`).waitFor();
      assert.equal(await play.getAttribute("data-state"), "play");
    }
    await track.press("ArrowLeft");
    assert.equal(await track.inputValue(), "3500");
    assert.equal(await steps.count(), 2);
    const previous = page.getByRole("button", { name: "上一張", exact: true });
    const next = page.getByRole("button", { name: "下一張", exact: true });
    await next.click();
    assert.equal(await track.inputValue(), "3750");
    await previous.click();
    assert.equal(await track.inputValue(), "3500");
    await track.press("End");
    await page.locator('.replay-stage canvas[data-position="23"]').waitFor();
    assert(await next.isDisabled());
    await previous.click();
    await page.locator('.replay-stage canvas[data-position="22"]').waitFor();
    await track.press("End");
    await track.press("ArrowLeft");
    await page.locator('.replay-stage canvas[data-position="22"]').waitFor();
    assert.equal(await track.inputValue(), "7250");
    await track.press("Home");
    assert(await previous.isDisabled());
    await first.waitFor();
    await speed.selectOption("2×");
    // Twenty-four pictures, ten seconds apart.
    assert.equal(await page.locator(".replay-gap").textContent(), "4 分縮成 7 秒");
    assert.equal(await speed.locator("optgroup").getAttribute("label"), "縮時播放");
    await page.locator(".replay-zoom").click();
    await play.click();
    // After the opening, 2× holds dense pictures for 125 ms. Check actual canvas advancement
    // on animation frames so a polling interval cannot miss that one picture.
    await page.waitForFunction(() => [...document.querySelectorAll(".replay-stage canvas")]
      .some(canvas => Number(canvas.dataset.position) >= 2 && canvas.getBoundingClientRect().width > 0));
    await play.click();
    assert(await page.locator(".replay-stage.is-zoomed").isVisible());
    await track.evaluate(input => { input.value = 7450; input.dispatchEvent(new Event("input")); });
    await page.evaluate(() => { window.stopPlayer(); window.openClip("second"); });
    assert.equal(await speed.inputValue(), "2×");
    await speed.selectOption("慢讀");
    assert.equal(await page.locator(".replay-gap").textContent(), "每張 2 秒");
    await page.evaluate(() => { window.stopPlayer(); window.openClip("first"); });
    assert.equal(await speed.inputValue(), "慢讀");
    assert.equal(await page.locator(".replay-gap").textContent(), "每張 2 秒");
    assert.equal(await track.inputValue(), "45600");
    assert.deepEqual(await jumps.allTextContents(), ["−5 秒", "+5 秒"]);
    assert.equal(await jumps.first().getAttribute("aria-description"), "目標擷取時間 09:03:20");
    assert.equal(await track.evaluate(input => input.style.getPropertyValue("--played")), "95%");
    await jumps.first().click();
    assert.equal(await track.inputValue(), "40600");
    assert.equal(await destination.innerText(), "目標擷取時間 09:03:20");
    await jumps.last().click();
    assert.equal(await destination.innerText(), "目標擷取時間 09:03:40");
    await speed.selectOption("1×");
    assert.match(await page.locator(".replay-gap").textContent(), CONDENSED);
    assert.equal(await track.inputValue(), "7450");
    await speed.selectOption("慢讀");
    await play.click();
    await page.locator('.replay-play[data-state="restart"]').waitFor();
    await page.evaluate(() => { window.stopPlayer(); window.openClip("first"); });
    assert.equal(await track.inputValue(), "0");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "expiry") {
    await first.evaluate(node => { window.oldFrame = node; });
    await page.clock.fastForward(1100);
    await first.waitFor();
    assert.equal(await track.getAttribute("max"), "1000");
    assert.equal(await page.evaluate(() => window.oldFrame.isConnected), false);
    assert.match(await track.getAttribute("aria-valuetext"), /09:00:10/);
    await page.locator(".replay-full").evaluate(node => node.click());
    assert.equal(await page.locator("dialog.replay-window[open]").count(), 1);
    await page.clock.fastForward(10000);
    assert.equal(await page.locator(".replay-stage canvas").count(), 0);
    assert.equal(await page.locator("html.replay-filling, .replay-window").count(), 0);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (["offline", "capacity", "gap"].includes(action)) {
    const seek = async index => {
      await track.evaluate((input, i) => {
        input.value = input.replayStarts[i];
        input.dispatchEvent(new Event("input"));
      }, index);
    };
    if (action === "gap") {
      // Keep the first two and the last two pictures, with an uncached stretch in between.
      await seek(10);
      await page.locator('.replay-stage canvas[data-position="10"]').waitFor();
      await seek(0);
      await first.waitFor();
      disconnected = true;
      await play.click();
      // Observe on animation frames. Picture 10 lasts just 250 ms.
      await page.waitForFunction(() => document.querySelector('.replay-stage canvas[data-position="10"]'));
      assert.equal(await play.getAttribute("data-state"), "pause");
      assert.match(await page.locator(".replay-gap").textContent(), /^略過 [89] 張$/);
      await play.click();
      await seek(4);
      await page.locator(".replay-frame-error:visible").waitFor();
      assert.equal(await track.inputValue(), "2700");
      assert.deepEqual(errors, []);
      await page.close();
      console.log("Passed", action);
      return;
    }
    for (let i = 1; i < (action === "capacity" ? 90 : 24); i++) {
      await seek(i);
      await page.locator(`.replay-stage canvas[data-position="${i}"]`).waitFor();
    }
    disconnected = true;
    if (action === "capacity") {
      // 83 full payloads fit. Seeking to a retained picture works offline,
      // while the evicted first picture requires another request.
      await seek(12);
      await page.locator('.replay-stage canvas[data-position="12"]').waitFor();
      await seek(0);
      await page.locator(".replay-frame-error:visible").waitFor();
      assert.equal(requests.filter(path => path.endsWith("/demo-0/image")).length, 2);
    } else {
      await seek(0);
      await first.waitFor();
      assert.equal(requests.filter(path => path.endsWith("/demo-0/image")).length, 1);
      await seek(31);
      await page.locator(".replay-frame-error:visible").waitFor();
      await page.getByRole("button", { name: /查看已載入的/ }).click();
      await page.locator('.replay-stage canvas').waitFor();
      assert(await page.locator(".replay-stage").evaluate(node => node === document.activeElement));
      await seek(12);
      await page.locator('.replay-stage canvas[data-position="12"]').waitFor();
      assert.equal(requests.filter(path => path.endsWith("/demo-12/image")).length, 1);
      await seek(31);
      disconnected = false;
      await page.evaluate(() => window.dispatchEvent(new Event("online")));
      await page.locator('.replay-stage canvas[data-position="31"]').waitFor();
      assert.equal(await play.getAttribute("data-state"), "play");
    }
    await page.evaluate(() => window.stopPlayer());
    assert.equal(await page.locator(".replay-stage canvas").count(), 0);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "fallback") {
    const full = page.locator(".replay-full"), close = page.locator(".replay-close");
    const modal = page.getByRole("dialog", { name: "全螢幕回放" });
    await full.click();
    await modal.waitFor();
    await page.evaluate(() => document.body.append(el("button", "背景更新")));
    // DOM role queries still find inert elements behind a native modal.
    const session = await page.context().newCDPSession(page);
    const exposed = async () => (await session.send("Accessibility.getFullAXTree")).nodes
      .filter(node => !node.ignored).map(node => node.name?.value);
    const names = await exposed();
    assert(names.includes("全螢幕回放") && names.includes("回放進度"));
    assert(!names.includes("背景活動") && !names.includes("背景更新"));
    await page.evaluate(() => document.body.lastElementChild.focus());
    assert(await modal.evaluate(node => node.contains(document.activeElement)));
    await close.press("Shift+Tab");
    assert(await full.evaluate(node => node === document.activeElement));
    await page.keyboard.press("Tab");
    assert(await close.evaluate(node => node === document.activeElement));
    await auditPlayer();
    // Exercise the narrow full-screen layout even when axe is unavailable.
    await page.setViewportSize({ width: 320, height: 740 });
    assert((await page.locator(".replay-stage").boundingBox()).height > 400);
    await page.locator(".replay-zoom").tap();
    const portrait = page.locator(".replay-stage.is-zoomed");
    const pausedPortrait = await track.inputValue();
    const visibleHeight = (await portrait.boundingBox()).height;
    await page.locator(".replay-player.is-idle").waitFor();
    const readingHeight = (await portrait.boundingBox()).height;
    assert(readingHeight > visibleHeight && readingHeight >= 740 * .9);
    assert(await page.locator(".replay-pan").evaluate(node => getComputedStyle(node).pointerEvents === "none"));
    await page.touchscreen.tap(150, 350);
    await page.locator(".replay-player.is-idle").waitFor({ state: "detached" });
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.equal(await track.inputValue(), pausedPortrait);
    assert.equal((await portrait.boundingBox()).height, visibleHeight);
    await page.locator(".replay-zoom").tap();
    await page.setViewportSize({ width: 844, height: 390 });
    const landscape = await page.locator(".replay-stage").boundingBox();
    const transport = await page.locator(".replay-actions").boundingBox();
    assert(landscape.width >= 844 * .6 && landscape.height >= 312 && landscape.x + landscape.width <= transport.x);
    assert(transport.y + transport.height <= 390 && transport.x + transport.width <= 844);
    await page.locator(".replay-speed").selectOption("慢讀");
    await page.locator(".replay-zoom").tap();
    const panToggle = page.locator(".replay-pan-toggle");
    const arrows = page.locator(".replay-pan");
    assert(await arrows.isHidden());
    const panBounds = await panToggle.boundingBox();
    assert(panBounds.width >= 44 && panBounds.height >= 44);
    const beforePan = await track.inputValue();
    await panToggle.press("Enter");
    assert(await arrows.evaluate(node => node.contains(document.activeElement)));
    assert.equal(await panToggle.getAttribute("aria-expanded"), "true");
    await page.getByRole("button", { name: "向下查看" }).tap();
    await panToggle.tap();
    assert(await arrows.isHidden());
    assert.equal(await track.inputValue(), beforePan);
    await play.tap();
    const enlarged = page.locator(".replay-stage.is-zoomed");
    await page.locator(".replay-player.is-idle").waitFor();
    assert((await enlarged.boundingBox()).width >= 844 * .9);
    assert(await page.locator(".replay-pan").evaluate(node => getComputedStyle(node).pointerEvents === "none"));
    await page.touchscreen.tap(350, 150);
    await page.locator(".replay-player.is-idle").waitFor({ state: "detached" });
    assert.equal(await play.getAttribute("data-state"), "pause");
    assert((await enlarged.boundingBox()).width === landscape.width);
    await play.tap();
    const pausedAt = await track.inputValue();
    await page.locator(".replay-player.is-idle").waitFor();
    assert((await enlarged.boundingBox()).width >= 844 * .9);
    await page.touchscreen.tap(350, 150);
    await page.locator(".replay-player.is-idle").waitFor({ state: "detached" });
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.equal(await track.inputValue(), pausedAt);
    assert.equal((await enlarged.boundingBox()).width, landscape.width);
    await page.locator(".replay-zoom").tap();
    await track.press("Home");
    await play.tap();
    await page.locator(".replay-player.is-idle").waitFor();
    const beforeDrag = Number(await track.inputValue());
    const drag = (type, x) => session.send("Input.dispatchTouchEvent", {
      type, touchPoints: type === "touchEnd" ? [] : [{ x, y: 150 }],
    });
    await drag("touchStart", 110);
    await drag("touchMove", 310);
    await page.locator(".replay-scrub-time").waitFor({ timeout: 1500 });
    assert(Number(await track.inputValue()) > beforeDrag + 8000);
    // Release immediately, then tap Pause while Chromium can still
    // suppress the native click after the fling.
    await drag("touchEnd");
    await page.locator(".replay-scrub-time").waitFor({ state: "hidden" });
    assert.equal(await play.getAttribute("data-state"), "pause");
    await play.tap();
    assert.equal(await play.getAttribute("data-state"), "play");
    await page.waitForTimeout(200);
    assert.equal(await play.getAttribute("data-state"), "play");
    await track.press("Home");
    await play.tap();
    await drag("touchStart", 110);
    await drag("touchMove", 310);
    await page.locator(".replay-scrub-time").waitFor();
    await page.waitForTimeout(180);
    await drag("touchMove", 311);
    await drag("touchEnd");
    await page.locator(".replay-scrub-time").waitFor({ state: "hidden" });
    assert.equal(await play.getAttribute("data-state"), "pause");
    await play.tap();
    assert.equal(await play.getAttribute("data-state"), "play");
    // A paused fling must keep the selected point. Verify exact deltas
    // after both fast and slow releases.
    for (const [selector, delta] of [[".replay-step", 5000], [".replay-picture-step", 2000]]) {
      for (const direction of [-1, 1]) {
        await track.press("Home");
        await drag("touchStart", 110);
        await drag("touchMove", 310);
        await page.locator(".replay-scrub-time").waitFor();
        if (direction > 0) {
          await page.waitForTimeout(180);
          await drag("touchMove", 311);
        }
        await drag("touchEnd");
        await page.locator(".replay-scrub-time").waitFor({ state: "hidden" });
        const chosen = Number(await track.inputValue());
        const from = selector === ".replay-step" ? chosen : Math.floor(chosen / 2000) * 2000;
        await page.locator(selector).nth(direction < 0 ? 0 : 1).tap();
        await page.waitForTimeout(100);
        assert.equal(Number(await track.inputValue()), from + direction * delta, selector);
        assert.equal(await play.getAttribute("data-state"), "play");
      }
    }
    const flingAndTap = async control => {
      await track.press("Home");
      await drag("touchStart", 110);
      for (const x of [126, 155, 197, 250, 310]) await drag("touchMove", x);
      await page.locator(".replay-scrub-time").waitFor();
      await drag("touchEnd");
      await page.locator(".replay-scrub-time").waitFor({ state: "hidden" });
      await control.tap();
    };
    await track.press("Home");
    await play.tap();
    await flingAndTap(play);
    assert.equal(await play.getAttribute("data-state"), "play");
    const zoomAfterDrag = page.locator(".replay-zoom");
    await flingAndTap(zoomAfterDrag);
    assert.equal(await zoomAfterDrag.getAttribute("aria-label"), "縮回全圖");
    await zoomAfterDrag.tap();
    await flingAndTap(full);
    await modal.waitFor({ state: "detached" });
    await full.click();
    await modal.waitFor();
    const picker = page.locator(".replay-speed");
    await flingAndTap(picker);
    assert(await picker.evaluate(node => node.matches(":open")));
    await page.keyboard.press("Escape");
    await modal.waitFor();
    await track.press("Home");
    await first.waitFor();
    await page.setViewportSize({ width: 320, height: 740 });
    await page.keyboard.press("Escape");
    assert(await full.evaluate(node => node === document.activeElement));
    const restored = await exposed();
    assert(restored.includes("背景活動") && restored.includes("背景更新"));
    await session.detach();
    assert(await first.isVisible());
    await page.evaluate(() => {
      const outer = el("dialog");
      document.body.append(outer);
      outer.append(el("button", "詳情按鈕"), document.querySelector(".replay-player"));
      outer.showModal();
    });
    await full.click();
    await modal.waitFor();
    await page.locator(".replay-speed").press("Escape");
    await modal.waitFor({ state: "detached" });
    assert(await page.getByRole("button", { name: "詳情按鈕" }).isVisible());
    await full.click();
    await page.evaluate(() => window.stopPlayer());
    assert.equal(await page.locator("html.replay-filling, .replay-window").count(), 0);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "fullscreen") {
    await page.locator(".replay-full").click();
    const stage = page.locator(".replay-stage");
    await page.waitForFunction(() => document.fullscreenElement || document.querySelector(".is-filling"));
    const fullRole = await page.evaluate(() => !!document.fullscreenElement) ? "group" : "dialog";
    await page.getByRole(fullRole, { name: "全螢幕回放，合成全螢幕標題", exact: true }).waitFor();
    const before = (await stage.boundingBox()).height;
    await play.click();
    await page.locator(".replay-player.is-idle").waitFor();
    assert((await stage.boundingBox()).height > before);
    assert.match(await stage.getAttribute("aria-label"), /按下暫停/);
    await stage.evaluate(node => node.click());
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.equal(await page.locator(".replay-player.is-idle").count(), 0);
    // Direct activation can leave focus on the picture. The other
    // controls must remain available beyond the normal hide delay.
    await track.press("Home");
    await stage.focus();
    await stage.evaluate(node => node.click());
    await page.waitForTimeout(3300);
    assert.equal(await play.getAttribute("data-state"), "pause");
    assert.equal(await page.locator(".replay-player.is-idle").count(), 0);
    assert.equal(await play.evaluate(node => {
      const rect = node.getBoundingClientRect();
      return node.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2));
    }), true);
    await play.click();
    await track.press("Home");
    await play.click();
    await page.locator(".replay-player.is-idle").waitFor();
    await stage.evaluate(node => node.click());
    await stage.press("k");
    assert.equal(await play.getAttribute("data-state"), "pause");
    await stage.press("k");
    assert.equal(await play.getAttribute("data-state"), "play");
    assert(await play.isVisible());
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "pausedStall" || action === "pausedFailure") {
    const go = page.getByRole("button", { name: "跳至 09:00:20" });
    const loaded = page.waitForResponse(response => response.url().endsWith("/demo-2/image"));
    await track.press("ArrowRight");
    await (await loaded).finished();
    await page.clock.runFor(399);
    assert(await go.isHidden());
    await page.clock.runFor(1);
    await go.waitFor();
    assert.equal(await track.inputValue(), "1000");
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.equal(await page.locator(".replay-frame-error p").textContent(), "09:00:10 載入中");
    assert(await page.locator(".replay-frame-error button").last().isHidden());
    assert((await go.boundingBox()).height >= 44);
    if (action === "pausedFailure") {
      release();
      const retry = page.locator(".replay-frame-error").getByRole("button", { name: "重試" });
      await retry.waitFor();
      assert.match(await page.locator(".replay-frame-error [role=alert]").textContent(), /暫時連不上/);
      assert.equal(await track.inputValue(), "1000");
      await retry.press("Enter");
      await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
      assert(await retry.isHidden());
      assert.equal(await play.getAttribute("data-state"), "play");
      assert.deepEqual(errors, []);
      await page.close();
      console.log("Passed", action);
      return;
    }
    await go.press("Enter");
    const third = page.locator('.replay-stage canvas[data-position="2"]');
    await third.waitFor();
    assert(await page.locator(".replay-stage").evaluate(node => node === document.activeElement));
    const delivered = page.waitForResponse(response => response.url().endsWith("/demo-1/image"));
    release();
    await delivered;
    await page.clock.runFor(1000);
    assert(await third.isVisible());
    assert.equal(await track.inputValue(), "1750");
    assert.equal(await play.getAttribute("data-state"), "play");
    assert(await go.isHidden());
    await track.press("ArrowLeft");
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    assert.equal(requests.filter(path => path.endsWith("/demo-1/image")).length, 1);
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "blockedWindow") {
    const fifth = page.locator('.replay-stage canvas[data-position="4"]');
    const probe = page.waitForResponse(response => response.url().endsWith("/demo-4/image"));
    await play.click();
    await page.clock.runFor(1600);
    assert(await first.isVisible());
    assert.equal(requests.filter(path => path.endsWith("/demo-4/image")).length, 0);
    await page.clock.runFor(240);
    await (await probe).finished();
    await page.clock.runFor(120);
    await fifth.waitFor();
    await play.click();
    assert(Number(await track.inputValue()) >= 2700);
    assert.equal(requests.filter(path => path.endsWith("/demo-4/image")).length, 1);
    assert.equal(requests.filter(path => path.endsWith("/demo-1/image")).length, 1);
    release();
    await track.press("ArrowLeft");
    await page.locator('.replay-stage canvas[data-position="3"]').waitFor();
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "stall") {
    await play.click();
    const stage = page.locator(".replay-stage");
    // Inspect the gap between the 400 ms spinner and 750 ms skip without
    // racing the test runner or a delayed announcement under load.
    await page.clock.runFor(1600);
    assert(await page.locator(".replay-spinner").isVisible());
    assert(await first.isVisible());
    await stage.press("i");
    await page.clock.runFor(80);
    await page.getByRole("status").filter({ hasText: "回放畫面，09:00:00，Notes" }).waitFor({ state: "attached" });
    assert.equal(await play.getAttribute("data-state"), "pause");
    await track.focus();
    assert.match(await track.getAttribute("aria-valuetext"), /09:00:10，Notes/);
    const third = page.locator('.replay-stage canvas[data-position="2"]');
    await page.clock.runFor(160);
    await third.waitFor({ timeout: 3500 });
    assert(await track.evaluate(node => document.activeElement === node));
    assert.match(await track.getAttribute("aria-valuetext"), /^1 秒，.*09:00:20，Notes/);
    await page.clock.runFor(300);
    assert.equal(await play.getAttribute("data-state"), "pause");
    assert.match(await track.getAttribute("aria-valuetext"), /^2 秒，.*09:00:20，Notes/);
    await play.click();
    assert.equal(await play.getAttribute("data-state"), "play");
    await track.evaluate(input => { input.value = 1100; input.dispatchEvent(new Event("input")); });
    release();
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    assert.equal(await track.inputValue(), "1100");
    assert.equal(await play.getAttribute("data-state"), "play");
    assert.deepEqual(errors, []);
    await page.close();
    console.log("Passed", action);
    return;
  }
  if (action === "evict") {
    await page.evaluate(() => window.releaseIndex());
    await page.waitForFunction(() => document.querySelector(".replay-slider-input")
      .getAttribute("aria-valuetext").includes("09:00:10"));
    await track.press("End");
    await page.locator('.replay-stage canvas[data-position="2"]').waitFor();
    assert.match(await track.getAttribute("aria-valuetext"), /09:00:30/);
  } else if (action === "replace") {
    // Halfway through the second hold (750 ms) becomes half of the first (1 s).
    await track.evaluate(input => { input.value = 1375; input.dispatchEvent(new Event("input")); });
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    await page.evaluate(() => window.releaseIndex());
    await page.waitForFunction(() => document.querySelector(".replay-slider-input").value === "500");
    assert(await first.isVisible());
    await track.press("End");
    await page.locator('.replay-stage canvas[data-position="2"]').waitFor();
  } else if (action === "zoom") {
    const zoom = page.locator(".replay-zoom");
    await zoom.click();
    const stage = page.locator(".replay-stage");
    await stage.press("ArrowRight");
    await stage.press("ArrowDown");
    const axes = () => stage.evaluate(node => ["x", "y"].map(axis => parseFloat(node.style.getPropertyValue("--zoom-" + axis))));
    const center = await axes();
    assert(center.every(value => value > 50));
    // A wide stage temporarily fits the entire width of this portrait
    // picture. Returning must reveal the same column we were reading.
    await page.setViewportSize({ width: 1280, height: 390 });
    await page.waitForFunction(() => document.querySelector(".replay-stage").style.getPropertyValue("--zoom-x") === "50%");
    // Reading another line in landscape must not discard the portrait column.
    await stage.press("ArrowUp");
    assert((await axes())[1] < center[1]);
    await stage.press("ArrowDown");
    await page.setViewportSize({ width: 390, height: 860 });
    await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
    const restored = await axes();
    assert(restored.every((value, i) => Math.abs(value - center[i]) < .001),
      `Reading point changed from ${center} to ${restored} after portrait return`);
    await page.getByRole("button", { name: "向上查看" }).click();
    await page.getByRole("button", { name: "向左查看" }).click();
    assert((await axes()).every(value => value <= 50.001));
    const down = page.getByRole("button", { name: "向下查看" });
    for (let i = 0; i < 3 && await down.isEnabled(); i++) await down.click();
    assert(await down.isDisabled());
    assert(await down.evaluate(node => node === document.activeElement));
    const up = page.getByRole("button", { name: "向上查看" });
    await up.click();
    assert(await down.isEnabled());
    await zoom.click();
    assert(await page.locator(".replay-pan").isHidden());
    assert.equal(await track.inputValue(), "0");
    await zoom.click();
    await stage.evaluate(node => node.click());
    assert.equal(await play.getAttribute("data-state"), "pause");
    assert(await page.locator(".replay-pan").isVisible());
    await play.click();
    await page.evaluate(() => window.releaseIndex());
  } else if (action === "drag") {
    const rect = await track.boundingBox();
    await page.mouse.move(rect.x + rect.width / 2, rect.y + rect.height / 2);
    await page.mouse.down();
    assert.equal(await page.locator(".replay-scrub-time:visible").textContent(), "擷取 09:00:00");
    await page.evaluate(() => window.releaseIndex());
    await page.waitForTimeout(850); // Refresh timer fires at 650 ms, while the pointer is held.
    assert.equal(await track.getAttribute("max"), "1000");
    await page.mouse.up();
    await page.locator(".replay-scrub-time").waitFor({ state: "hidden" });
  } else {
    await play.click();
    await page.locator(".replay-gap").filter({ hasText: "確認後續" }).waitFor();
    assert.deepEqual(await page.locator(".replay-ends > span[aria-hidden=true]").allTextContents(), ["1 秒", "1 秒"]);
    assert.equal(await play.getAttribute("aria-label"), "取消續播");
    assert.match(await page.locator(".replay-stage").getAttribute("aria-label"), /取消續播/);
    if (action === "timeout") {
      await page.locator('.replay-play[data-state="restart"]').waitFor({ timeout: 1800 });
      assert.match(await page.locator(".replay-gap").textContent(), CONDENSED);
    }
    if (action === "cancel") await play.click();
    await page.evaluate(() => window.releaseIndex());
  }
  await page.waitForFunction(() => document.querySelector(".replay-slider-input").max === "2300");
  if (action === "continue") {
    await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
    assert.equal(await play.getAttribute("data-state"), "pause");
  } else if (action !== "replace" && action !== "evict") {
    assert.equal(await play.getAttribute("data-state"), "play");
    assert(await first.isVisible());
    assert(+await track.inputValue() < 1000);
    if (action === "timeout") {
      await page.locator('.replay-player [role="status"]').filter({ hasText: "已新增後續畫面，按播放可繼續" }).waitFor();
      assert.equal(await page.locator(".replay-gap:visible").textContent(), "可續播");
      assert(await page.locator(".replay-notice").isHidden());
      await page.setViewportSize({ width: 844, height: 390 });
      await page.locator(".replay-full").press("Enter");
      await page.locator(".replay-zoom").press("Enter");
      await page.locator(".replay-stage").focus();
      await page.waitForTimeout(3300);
      assert.equal(await page.locator(".replay-player.is-idle").count(), 0);
      assert.equal(await page.locator(".replay-notice:visible").textContent(), "可續播");
      // A physical press restores normal pointer hiding without
      // activating a control or changing the paused continuation.
      await page.locator(".replay-top").click({ position: { x: 1, y: 1 } });
      await page.locator(".replay-player.is-idle").waitFor();
      assert(await page.locator(".replay-notice").isHidden());
      await page.waitForTimeout(1200); // Outlast the former four-second timeout.
      await page.mouse.move(100, 100);
      assert.equal(await page.locator(".replay-notice:visible").textContent(), "可續播");
      assert.equal(await page.locator(".replay-pan-toggle:visible").textContent(), "平移 ▾");
      assert.equal(await play.getAttribute("aria-label"), "播放後續畫面");
      await play.press("Enter");
      assert(await page.locator(".replay-notice").isHidden());
      await page.locator('.replay-stage canvas[data-position="1"]').waitFor();
      assert.notEqual(await page.locator(".replay-gap").textContent(), "可續播");
    } else assert.notEqual(await page.locator(".replay-gap").textContent(), "可續播");
  }
  assert.deepEqual(errors, []);
  await page.close();
  console.log("Passed", action);
}

(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_EXECUTABLE });
  try {
    for (const action of ["panNotice", "emptyParts", "chapterNotice", "gridParts", "dayAccessibility", "explicitPlay", "zoomPlayback", "viewport", "indexTimeout", "toolbar", "deleteRefresh", "emptyWait", "scrub", "readiness", "fineScrub", "fling", "poster", "parts", "manyParts", "late", "reconnect", "manualRetry", "tail", "missingTail", "chapters", "resume", "regroup", "simultaneous", "gap", "continue", "cancel", "timeout", "drag", "replace", "zoom", "offline", "expiry", "capacity", "blockedWindow", "stall", "pausedStall", "pausedFailure", "evict", "fullscreen", "fallback"]) await check(browser, action);
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
