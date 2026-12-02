// Real-browser keyboard journey on the disposable journal started by dayflow-journey.py --focus.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || "playwright-core");
const [origin, keyFile, output, fixedTime] = process.argv.slice(2);
const clock = Number(fixedTime);
const start = clock - 360_000;
const at = offset => new Date(start + offset * 1000).toISOString().slice(11, 16);
const reproduce = process.env.FIXTURE_REPRODUCE_FOCUS === "1";
const reproduceRing = process.env.FIXTURE_REPRODUCE_FOCUS_RING === "1";

async function focused(locator) {
  return await locator.evaluate(node => node === document.activeElement);
}

async function hasFocusRing(locator) {
  return await locator.evaluate(node => {
    const style = getComputedStyle(node);
    return node.matches(":focus-visible") && style.outlineStyle === "solid" && parseFloat(style.outlineWidth) > 0;
  });
}

async function check(browser, width, height) {
  const mobile = width < 861;
  const context = await browser.newContext({
    viewport: { width, height }, isMobile: mobile, hasTouch: mobile,
    timezoneId: "UTC", locale: "zh-TW", colorScheme: "light", reducedMotion: "reduce",
  });
  try {
    const page = await context.newPage();
    page.setDefaultTimeout(7000);
    const errors = [];
    page.on("pageerror", error => errors.push(error.message));
    const key = name => page.keyboard.press(name);
    const shot = name => page.screenshot({ path: path.join(output, `${width}-${name}.png`), animations: "disabled" });
    await page.clock.setFixedTime(clock);
    await page.goto(origin);
    await page.locator('input[name="owner-key"]').fill(fs.readFileSync(keyFile, "utf8"));
    await page.getByRole("button", { name: "開啟我的日誌" }).click();
    const timeline = page.getByRole("region", { name: "活動時間軸" });
    const cards = timeline.locator(".activity-list .activity");
    if (!mobile) {
      const grid = timeline.getByRole("group", { name: /的時間軸/ });
      const fallback = grid.getByRole("button", { name: /5 筆活動 · 改用清單/ });
      await fallback.waitFor();
      await shot("fallback");
      await grid.focus();
      await key("Tab");
      assert.ok(await focused(fallback));
      await key("Enter");
    }
    await cards.first().waitFor();
    assert.equal(await cards.count(), 5);
    const labels = await cards.evaluateAll(nodes => nodes.map(node => node.getAttribute("aria-label")));
    const expected = [
      [0, /Reader/i, "工作"], [60, /Maps/i, "學習"], [120, /Notes/i, "休息"],
      [180, /Music/i, "學習"], [300, /Mail/i, "工作"],
    ];
    for (const [index, [offset, title, category]] of expected.entries()) {
      assert.ok(labels[index].startsWith(at(offset)), labels[index]);
      assert.match(labels[index], title);
      assert.ok(labels[index].includes(category), labels[index]);
    }
    assert.match(labels[3], /2 次/);
    const detail = mobile ? page.locator("#modal") : page.locator("#activity-inspector");
    const closeButton = detail.getByRole("button", { name: mobile ? "關閉" : "關閉活動詳情", exact: true });
    async function close(useEscape = width === 390) {
      if (useEscape) await key("Escape");
      else {
        for (let step = 0; step < 6 && !(await focused(closeButton)); step++) {
          await key("Shift+Tab");
        }
        assert.ok(await focused(closeButton), "the close button must be reachable from the detail");
        await key("Enter");
      }
    }
    if (mobile) await cards.first().focus();
    assert.ok(await focused(cards.first()), "the fallback must focus the first list entry");
    const listFocusRing = await hasFocusRing(cards.first());
    if (!mobile) assert.equal(listFocusRing, !reproduceRing, "keyboard fallback must show the restored focus");
    await page.evaluate(() => window.scrollTo(0, 0));
    await shot("list-focus");
    for (const [index, title] of [[0, /Reader/i], [1, /Maps/i], [2, /Notes/i]]) {
      const card = cards.nth(index);
      assert.ok(await focused(card));
      await key("Enter");
      await detail.getByRole("heading", { name: title }).waitFor();
      assert.match(await detail.locator(".detail-meta").innerText(), new RegExp(at(index * 60)));
      await close();
      await detail.waitFor({ state: "hidden" });
      assert.ok(await focused(card), "a list entry must receive focus on close");
      if (!mobile) assert.equal(await hasFocusRing(card), !reproduceRing, "keyboard close must show restored focus");
      await key("Tab");
    }
    const group = cards.nth(3);
    assert.ok(await focused(group));
    await key("Enter");
    const visits = detail.getByRole("list", { name: "每一次使用" }).getByRole("button");
    await visits.first().waitFor();
    assert.equal(await visits.count(), 2);
    const visitLabels = await visits.allTextContents();
    assert.ok(visitLabels[0].startsWith(at(180)) && visitLabels[1].startsWith(at(240)));
    for (let attempt = 0; attempt < 4 && !(await focused(visits.first())); attempt++) await key("Tab");
    assert.ok(await focused(visits.first()));
    await key("Tab");
    assert.ok(await focused(visits.nth(1)));
    await key("Enter");
    await visits.first().waitFor({ state: "hidden" });
    assert.match(await detail.locator(".detail-meta").innerText(), new RegExp(at(240)));
    assert.equal(await detail.locator(".category-picker button[aria-pressed=true]").textContent(), "休息");
    await close(!mobile || width === 390);
    const restored = await visits.nth(1).isVisible() && await focused(visits.nth(1));
    await page.evaluate(() => window.scrollTo(0, 0));
    const scrollY = await page.evaluate(() => window.scrollY);
    await shot("visit-return");
    assert.equal(restored, !reproduce, "closing the second visit must reopen the group and focus that visit");
    let groupFocusRing, pointerFocusRing;
    if (!reproduce) {
      assert.deepEqual(await visits.allTextContents(), visitLabels);
      if (!mobile) {
        assert.equal(await hasFocusRing(visits.nth(1)), !reproduceRing, "keyboard Escape must show the visit focus");
        await page.getByRole("combobox", { name: "依分類篩選" }).focus();
        await key("Escape");
        assert.ok(await visits.nth(1).isVisible(), "Escape outside the inspector must leave it open");
        await visits.nth(1).focus();
      }
      await key("Shift+Tab");
      assert.ok(await focused(visits.first()));
      await key("Enter");
      await visits.first().waitFor({ state: "hidden" });
      assert.match(await detail.locator(".detail-meta").innerText(), new RegExp(at(180)));
      assert.equal(await detail.locator(".category-picker button[aria-pressed=true]").textContent(), "學習");
      await close();
      assert.ok(await focused(visits.first()));
      await close(!mobile || width === 390);
      await detail.waitFor({ state: "hidden" });
      assert.ok(await focused(group));
      groupFocusRing = await hasFocusRing(group);
      if (!mobile) assert.equal(groupFocusRing, !reproduceRing, "keyboard group close must show restored focus");
      await shot("group-focus");
      if (mobile) {
        // This short fixture otherwise stops scrolling before the fourth card reaches the header.
        await group.evaluate(card => {
          const main = document.querySelector("#main");
          main.style.paddingBottom = '100vh';
          const header = document.querySelector(".main-timeline .top");
          const cardTop = card.getBoundingClientRect().top + scrollY;
          window.scrollTo(0, cardTop - header.offsetHeight + 16);
        });
        const headerClearance = () => group.evaluate(card =>
          card.getBoundingClientRect().top - document.querySelector(".main-timeline .top").getBoundingClientRect().bottom);
        assert.ok(await headerClearance() < 0, "precondition: the sticky header partly covers the focused card");
        await key("Enter");
        await detail.waitFor();
        await close(width === 390);
        await detail.waitFor({ state: "hidden" });
        assert.ok(await focused(group));
        assert.ok(await hasFocusRing(group), "the restored card keeps its keyboard focus ring");
        // Native dialog focus returns before the queued close event that clears the header.
        await page.waitForFunction(card => {
          const header = document.querySelector(".main-timeline .top");
          return card.getBoundingClientRect().top - header.getBoundingClientRect().bottom >= 4;
        }, await group.elementHandle(), { timeout: 1_000 });
        await shot("group-focus-after-sticky-header");
        await page.locator("#main").evaluate(main => main.style.removeProperty("padding-bottom"));
      }
      await key("Tab");
      assert.ok(await focused(cards.nth(4)), "the following card must remain a separate entry");
      await key("Enter");
      await detail.getByRole("heading", { name: /Mail/i }).waitFor();
      await close();
      assert.ok(await focused(cards.nth(4)));
      if (!mobile) {
        await group.click();
        await visits.nth(1).click();
        await closeButton.click();
        assert.ok(await focused(visits.nth(1)));
        assert.equal(await hasFocusRing(visits.nth(1)), false, "pointer close must hide the visit focus ring");
        await closeButton.click();
        await detail.waitFor({ state: "hidden" });
        assert.ok(await focused(group));
        pointerFocusRing = await hasFocusRing(group);
        assert.equal(pointerFocusRing, false, "pointer close must retain its original focus treatment");
      }
    }
    assert.deepEqual(await cards.evaluateAll(nodes => nodes.map(node => node.getAttribute("aria-label"))), labels);
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false);
    assert.deepEqual(errors, []);
    return { width, height, fallback: !mobile, labels, visitLabels, restored, scrollY, listFocusRing, groupFocusRing, pointerFocusRing };
  } finally {
    await context.close();
  }
}

(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined });
  try {
    for (const [width, height] of [[1440, 1000], [390, 844], [320, 844]]) {
      console.log(JSON.stringify(await check(browser, width, height)));
    }
  } finally {
    await browser.close();
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
