// Synthetic only. A gated second index exercises races without a server, token or journal.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || "playwright-core");

async function check(browser, action) {
  const page = await browser.newPage({ viewport: { width: 390, height: 860 }, timezoneId: "UTC", reducedMotion: "reduce" });
  const errors = [];
  page.on("pageerror", error => errors.push(error.message));
  page.setDefaultTimeout(5000);
  await page.route("**/*", route => {
    const url = new URL(route.request().url());
    if (url.host !== "fixture.invalid") return route.abort();
    if (url.pathname === "/") return route.fulfill({ contentType: "text/html", body: "<!doctype html><body></body>" });
    if (url.pathname.endsWith("/image")) return route.fulfill({
      contentType: "image/svg+xml", body: '<svg xmlns="http://www.w3.org/2000/svg" width="120" height="240"><rect width="120" height="240"/></svg>',
    });
    return route.abort();
  });
  await page.goto("https://fixture.invalid/");
  await page.addStyleTag({ path: "server/web/app.css" });
  await page.addScriptTag({ content: fs.readFileSync("server/web/app.js", "utf8").split("if (inBrowser) {")[0] });
  await page.evaluate(() => {
    const images = [0, 1, 2].map(i => ({ id: "demo-" + i, at_ms: Date.UTC(2026, 0, 1, 9, 0, i * 10), app: "org.example.notes" }));
    const gate = new Promise(resolve => { window.releaseIndex = () => resolve(images); });
    document.body.append(...replayPlayer(images.slice(0, 1), {
      current: () => true, setStop: () => {}, refreshIndex: () => gate,
    }));
  });
  const track = page.locator(".replay-slider-input");
  const play = page.locator(".replay-play");
  const first = page.locator('.replay-stage img[src*="demo-0"]');
  await first.waitFor();
  if (action === "drag") {
    const rect = await track.boundingBox();
    await page.mouse.move(rect.x + rect.width / 2, rect.y + rect.height / 2);
    await page.mouse.down();
    assert.equal(await page.locator(".replay-scrub-time:visible").textContent(), "09:00:00");
    await page.evaluate(() => window.releaseIndex());
    await page.waitForTimeout(850); // Refresh timer fires at 650 ms, while the pointer is held.
    assert.equal(await track.getAttribute("max"), "1000");
    await page.mouse.up();
    await page.locator(".replay-scrub-time").waitFor({ state: "hidden" });
  } else {
    await play.click();
    await page.getByText("載入中…", { exact: true }).waitFor();
    assert.equal(await play.getAttribute("aria-label"), "暫停");
    if (action === "cancel") await play.click();
    await page.evaluate(() => window.releaseIndex());
  }
  await page.waitForFunction(() => document.querySelector(".replay-slider-input").max === "3000");
  if (action === "continue") {
    await page.locator('.replay-stage img[src*="demo-1"]').waitFor();
    assert.equal(await play.getAttribute("data-state"), "pause");
  } else {
    assert.equal(await play.getAttribute("data-state"), "play");
    assert(await first.isVisible());
    assert(+await track.inputValue() < 1000);
  }
  assert.deepEqual(errors, []);
  await page.close();
  console.log("Passed", action);
}

(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_EXECUTABLE });
  try {
    for (const action of ["continue", "cancel", "drag"]) await check(browser, action);
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
