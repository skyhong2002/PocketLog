// Uses an existing Playwright Chromium install. The API and worker are started by dayflow-journey.py.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || "playwright-core");
const [origin, keyFile, output, variant, phase] = process.argv.slice(2);
const title = "合成活動：核對兩份出貨清單";
const candidate = variant === "candidate";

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
    await page.goto(origin);
    await page.locator('input[name="owner-key"]').fill(fs.readFileSync(keyFile, "utf8"));
    await page.getByRole("button", { name: "開啟我的日誌" }).click();
    const panel = page.getByRole("region", { name: "活動時間軸" });
    await panel.waitFor();
    const screenshot = name => page.screenshot({ path: path.join(output, `${variant}-${mode}-${name}.png`), animations: "disabled" });
    if (phase === "pending") {
      const expected = candidate ? "畫面已收到，活動卡待整理" : "今天還沒有活動卡";
      await panel.getByText(expected, { exact: true }).waitFor();
      if (candidate) {
        await page.getByRole("button", { name: /^AI 整理中/ }).waitFor();
        const refresh = page.getByRole("button", { name: "載入更新" });
        await refresh.press("Enter");
        await panel.getByText(expected, { exact: true }).waitFor();
      }
      assert.equal(await panel.getByRole("button", { name: new RegExp(title) }).count(), 0);
      await screenshot("pending");
      return { pending: expected };
    }
    const card = panel.getByRole("button", { name: new RegExp(title) });
    await card.waitFor();
    const cardLabel = await card.getAttribute("aria-label");
    assert.match(cardLabel, candidate ? /已擷取 20 秒/ : /3 分/);
    if (candidate) {
      assert.equal(await panel.getByRole("button", { name: /gap/i }).count(), 1);
      const duration = card.getByText(/已擷取 20 秒/);
      assert.ok(await duration.evaluate(node => node.scrollWidth <= node.clientWidth));
    }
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
    let sourceMs;
    if (candidate) {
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
      await detail.getByRole("status").filter({ hasText: "共 2 張" }).waitFor();
      assert.equal(await detail.getByRole("link", { name: /在新分頁開啟/ }).count(), 2);
      await detail.getByRole("link", { name: /dispatch/i }).waitFor();
      sourceMs = Math.round(performance.now() - sourceBegin);
    } else {
      await detail.locator(".thumb-grid a").first().waitFor();
      assert.equal(await detail.locator(".thumb-grid a").count(), 1);
    }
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
    assert.deepEqual(errors, []);
    return { cardLabel, openMs, beforeSource: before, sourceMs, requests: counts, images, overflow, focusRestored: true };
  } finally {
    await context.close();
  }
}
(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined });
  try {
    const result = {};
    for (const [mode, width, height] of [["desktop", 1440, 1000], ["mobile", 390, 844]]) {
      result[mode] = await check(browser, mode, width, height);
    }
    fs.writeFileSync(path.join(output, `${variant}-${phase}.json`), JSON.stringify(result, null, 2) + "\n");
    console.log(variant, phase, JSON.stringify(result));
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
