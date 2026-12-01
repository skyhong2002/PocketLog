// Uses an existing Playwright Chromium install. The API and worker are started by dayflow-journey.py.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || "playwright-core");
const [origin, keyFile, output, fixedTime] = process.argv.slice(2);
const { setTimeout: delay } = require("node:timers/promises");
const coordination = path.dirname(keyFile);
let pendingBrowsers = 0;

async function waitForWorker() {
  if (++pendingBrowsers === 2) fs.writeFileSync(path.join(coordination, "browser-pending"), "");
  const deadline = performance.now() + 160_000;
  while (!fs.existsSync(path.join(coordination, "worker-finished"))) {
    assert.ok(performance.now() < deadline, "fixture did not signal the worker finished");
    await delay(200);
  }
}
const title = "合成活動：核對兩份出貨清單";
const nextTitle = "合成活動：核對下週排程";

async function check(browser, mode, width, height) {
  const mobile = mode === "mobile";
  const context = await browser.newContext({
    viewport: { width, height }, isMobile: mobile, hasTouch: mobile,
    timezoneId: "UTC", deviceScaleFactor: 1, reducedMotion: "reduce",
  });
  try {
    const page = await context.newPage();
    page.setDefaultTimeout(7000);
    const errors = [];
    page.on("pageerror", error => errors.push(error.message));
    const counts = { catalogue: 0, images: 0 };
    page.on("request", request => {
      const url = new URL(request.url());
      if (url.pathname === "/v1/replay") counts.catalogue++;
      if (/^\/v1\/replay\/.*\/image$/.test(url.pathname)) counts.images++;
    });
    await page.clock.setFixedTime(Number(fixedTime));
    await page.goto(origin);
    await page.locator('input[name="owner-key"]').fill(fs.readFileSync(keyFile, "utf8"));
    await page.getByRole("button", { name: "開啟我的日誌" }).click();
    const panel = page.getByRole("region", { name: "活動時間軸" });
    const screenshot = name => page.screenshot({ path: path.join(output, `${mode}-${name}.png`), animations: "disabled" });
    const card = panel.getByRole("button", { name: new RegExp(title) });
    const pending = panel.getByText("畫面已收到，活動卡待整理", { exact: true });
    await pending.waitFor();
    await page.getByRole("button", { name: /^AI 整理中/ }).waitFor();
    assert.equal(await card.count(), 0);
    const originalDocument = await page.evaluateHandle(() => document);
    await screenshot("pending");
    await waitForWorker();
    // A worker result cannot silently replace this already-open snapshot.
    assert.equal(await card.count(), 0);
    const loaded = page.waitForResponse(response =>
      new URL(response.url()).pathname === "/v1/timeline" && response.ok());
    await panel.getByRole("button", { name: "載入更新" }).press("Enter");
    assert.equal((await (await loaded).json()).context_pending, false);
    await card.waitFor();
    await pending.waitFor({ state: "hidden" });
    await page.getByRole("button", { name: /^記錄中/ }).waitFor();
    assert.ok(await originalDocument.evaluate(documentBefore => documentBefore === document));
    await originalDocument.dispose();
    const cardLabel = await card.getAttribute("aria-label");
    assert.match(cardLabel, /已擷取 30 秒/);
    assert.equal(await panel.getByRole("button", { name: /gap/i }).count(), 1);
    const duration = card.getByText(/已擷取 30 秒/);
    assert.ok(await duration.evaluate(node => node.scrollWidth <= node.clientWidth));
    const detail = mobile ? page.getByRole("dialog") : page.locator("#activity-inspector");
    const openBegin = performance.now();
    await card.focus();
    await page.keyboard.press("Enter");
    const heading = detail.getByRole("heading", { name: title });
    await heading.waitFor();
    const openMs = Math.round(performance.now() - openBegin);
    assert.equal(await heading.evaluate(node => document.activeElement === node), true);
    await detail.getByText(/核對合成配送紀錄/).waitFor();
    const before = { ...counts };
    assert.deepEqual(before, { catalogue: 0, images: 0 });
    await detail.getByText("AI 整理", { exact: true }).waitFor();
    const gaps = detail.locator("summary").filter({ hasText: "無擷取時段" });
    const replay = detail.locator("summary").filter({ hasText: "查看來源截圖" });
    const tabbable = [];
    for (let step = 0; step < 8; step++) {
      await page.keyboard.press("Tab");
      const text = await page.evaluate(() => document.activeElement.textContent.trim());
      tabbable.push(text);
      if (text === "查看來源截圖") break;
    }
    assert.equal(tabbable.at(-1), "查看來源截圖");
    assert.ok(tabbable.some(text => text.includes("無擷取時段")));
    const focusedSize = await replay.boundingBox();
    assert.ok(focusedSize.height >= 44);
    assert.equal(await replay.evaluate(node => getComputedStyle(node).outlineStyle), "solid");
    await gaps.press("Enter");
    await detail.getByText(/2 分 50 秒/).waitFor();
    await detail.getByText(/（20 秒）/).waitFor();
    let failed = false;
    await page.route("**/v1/replay?*", async route => {
      if (!failed) {
        failed = true;
        await route.fulfill({ status: 503 });
      } else await route.continue();
    });
    await replay.press("Enter");
    await detail.getByRole("status").filter({ hasText: "暫時無法讀取截圖" }).waitFor();
    const retry = detail.getByRole("button", { name: "重新檢查截圖" });
    const sourceBegin = performance.now();
    await retry.press("Enter");
    await detail.getByRole("status").filter({ hasText: "共 3 張" }).waitFor();
    assert.equal(await detail.getByRole("link", { name: /在新分頁開啟/ }).count(), 3);
    assert.equal(await detail.getByRole("link", { name: /dispatch/i }).count(), 2);
    const sourceMs = Math.round(performance.now() - sourceBegin);
    await detail.locator(".thumb-grid img").first().scrollIntoViewIfNeeded();
    await page.waitForFunction(() => [...document.querySelectorAll(".thumb-grid img")].every(img => img.complete && img.naturalWidth > 0));
    const images = await detail.locator(".thumb-grid img").count();
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > innerWidth);
    assert.equal(overflow, false);
    await screenshot("finished");
    if (mobile) await page.keyboard.press("Escape");
    else await detail.getByRole("button", { name: "關閉活動詳情" }).press("Enter");
    await detail.waitFor({ state: "hidden" });
    assert.equal(await card.evaluate(node => node === document.activeElement), true);
    const next = panel.getByRole("button", { name: new RegExp(nextTitle) });
    await next.press("Enter");
    await detail.locator("summary").filter({ hasText: "查看來源截圖" }).press("Enter");
    await detail.getByRole("status").filter({ hasText: "共 1 張" }).waitFor();
    assert.equal(await detail.getByRole("link", { name: /calendar/i }).count(), 1);
    assert.equal(await detail.getByRole("link", { name: /inventory|dispatch/i }).count(), 0);
    assert.deepEqual(errors, []);
    return { sameDocumentRefresh: true, cardLabel, openMs, beforeSource: before, sourceMs, requests: counts,
      images, nextActivityImages: 1, overflow, focusRestored: true };
  } finally {
    await context.close();
  }
}
(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined });
  try {
    const [desktop, mobile] = await Promise.all([
      check(browser, "desktop", 1440, 1000),
      check(browser, "mobile", Number(process.env.FIXTURE_MOBILE_WIDTH || 390), 844),
    ]);
    const result = { desktop, mobile };
    fs.writeFileSync(path.join(output, "journey.json"), JSON.stringify(result, null, 2) + "\n");
    console.log("same-page journey", JSON.stringify(result));
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
