// Run from repository root. Pass an output directory and, optionally, an archived
// server/web directory. No real login, network service, journal or AI call.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || "playwright-core"),
  fs = require("fs"),
  assert = require("assert/strict");
const [, , dir, root = "server/web"] = process.argv;
assert(dir, "Specify a disposable screenshot directory");
fs.mkdirSync(dir, { recursive: true });
const now = Date.parse("2026-12-23T16:30:00+08:00"),
  hour = 3600000;
const categories = [
  ["work", "工作", "#b9a4ed", "focus"],
  ["learning", "學習", root === "server/web" ? "#315980" : "#87bcb4", "focus"],
  ["rest", "休息", "#80bda1", "neutral"],
  ["social", "社交", "#e69c9c", "neutral"],
  ["unsorted", "未分類", "#b1a797", "neutral"],
].map(([id, name, color, role]) => ({ id, name, color, role }));
const cards = [
  [8, 45, 0, "整理專案與今天的計畫", "整理本週待辦，確認花園工程的材料清單。", "Notion"],
  [9, 60, 1, "閱讀香草栽種指南", "比較薄荷與羅勒需要的日照，記下澆水時間。", "Reader"],
  [10, 50, 0, "估算花園的建置費用", "按區域整理報價，標出需要重新確認的項目。", "Sheets"],
  [11, 30, 3, "討論週末的分工", "約好週六一起去花市挑選苗株。", "Messages"],
  [12, 35, 2, "午間散步", "沿著河岸散步。", "Maps"],
  [14, 45, 4, "整理閱讀筆記", "把日照與濕度的觀察寫進種植日曆。", "Notion"],
].map(([h, m, c, title, summary, app], i) => ({
  id: "item" + i,
  app,
  title,
  summary,
  category: categories[c].id,
  source: i === 2 ? "user" : "ai",
  start_ms: now + (h - 16.5) * hour,
  end_ms: now + (h - 16.5) * hour + m * 60000,
  has_replay: i === 0,
}));
function overview(items) {
  const totals = (key) =>
    [...new Set(items.map((c) => c[key]))]
      .map((id) => ({
        [key]: id,
        duration_ms: items.filter((c) => c[key] === id).reduce((sum, c) => sum + c.end_ms - c.start_ms, 0),
      }))
      .sort((a, b) => b.duration_ms - a.duration_ms);
  return {
    categories: totals("category"),
    apps: totals("app"),
    keyword_mode: "model",
    title_keywords: [
      ["園藝", 3],
      ["專案計畫", 2],
      ["閱讀", 2],
    ],
  };
}
const data = {
  workspace: {
    revision: 1,
    onboarding_version: 1,
    output_language: "Traditional Chinese",
    categories,
    rules: [],
  },
  ai: {
    available: true,
    enabled: true,
    auto_summarize: true,
    model: "garden",
    provider_id: "a".repeat(64),
    protocol: "openai",
    endpoint: "https://ai.example/v1/chat/completions",
    has_key: true,
  },
  collection: { paused: false },
  devices: {
    devices: [
      {
        id: "sample",
        scope: "journal",
        label: "Android",
        expires_ms: now + 720 * hour,
        last_authenticated_ms: now - 600000,
      },
    ],
  },
  status: {
    storage: {
      limit_bytes: 10 * 1024 ** 3,
      used_bytes: 3 * 1024 ** 3,
      image_count: 17500,
      image_bytes: 2.7 * 1024 ** 3,
      min_limit_bytes: 1024 ** 3,
      max_limit_bytes: 1024 ** 4,
    },
  },
  "briefs/schedule": { enabled: false },
  briefs: {
    briefs: ["daily", "weekly"].map((kind) => ({
      id: kind,
      kind,
      from_ms: now - 12 * hour,
      to_ms: now,
      text: "上午整理花園計畫和預算，午休後繼續閱讀香草栽種指南。週末預計採買苗株。",
    })),
  },
  replay: {
    images: Array.from({ length: 10 }, (_, i) => ({
      id: "sample" + i,
      at_ms: cards[0].start_ms + i * 60000,
      app: "Notion",
    })),
  },
};
(async () => {
  const browser = await chromium.launch();
  try {
    for (const width of process.env.WIDTH ? [+process.env.WIDTH] : [1440, 390]) {
      const page = await browser.newPage({
        viewport: { width, height: width > 800 ? 960 : 844 },
        locale: "zh-TW",
        timezoneId: "Asia/Taipei",
        reducedMotion: "reduce",
        isMobile: width < 800,
        hasTouch: width < 800,
      });
      page.setDefaultTimeout(6500);
      await page.clock.setFixedTime(now);
      await page.addInitScript(() => { history.scrollRestoration = "manual"; });
      if (process.env.LARGE_TEXT)
        await page.addInitScript(() =>
          document.addEventListener(
            "DOMContentLoaded",
            () => (document.documentElement.style.fontSize = "30px"),
          ),
        );
      let mode = "login";
      let picture;
      const errors = [];
      page.on("pageerror", (e) => errors.push(e.message));
      await page.route("**/*", async (route) => {
        const url = new URL(route.request().url()),
          p = url.pathname;
        if (url.host !== "fixture.invalid" || route.request().method() !== "GET") {
          errors.push("Unexpected request");
          return route.abort();
        }
        if (!p.startsWith("/v1/")) {
          assert(
            [
              "/",
              "/app.js",
              "/app.css",
              "/dawn.svg",
              "/logo.png",
              "/fonts/notosans.woff2",
              "/fonts/notosanstc.woff2",
            ].includes(p),
          );
          return route.fulfill({ path: root + (p === "/" ? "/index.html" : p) });
        }
        if (p.endsWith("/image")) return route.fulfill({ body: picture, contentType: "image/png" });
        if (mode === "login" || mode === "down")
          return route.fulfill({ status: mode === "login" ? 401 : 503, json: {} });
        const name = p.slice(4),
          from = Number(url.searchParams.get("from_ms")),
          q = url.searchParams.get("q");
        if (name === "timeline" && mode === "error") return route.fulfill({ status: 503, json: {} });
        if (name === "timeline" && mode === "loading") return;
        const offset = Math.floor((now - from) / (24 * hour)) * 24 * hour;
        const json =
          name === "overview"
            ? overview(
                Array.from({ length: offset / (24 * hour) + 1 }, (_, i) => cards.slice(0, 6 - i)).flat(),
              )
            : name === "timeline"
              ? {
                  cards: ["empty", "pending"].includes(mode)
                    ? []
                    : cards
                        .slice(0, 6 - offset / (24 * hour))
                        .map((d) => ({ ...d, start_ms: d.start_ms - offset, end_ms: d.end_ms - offset })),
                  truncated: mode === "partial",
                  context_pending: mode === "pending",
                }
              : name === "activities"
                ? { cards: cards.filter((d) => (d.title + d.summary).includes(q)), scanned: 6 }
                : data[name];
        if (!json) errors.push(p);
        return route.fulfill({ json: json || {} });
      });
      const click = (k) =>
        page
          .locator('[data-key="' + k + '"]')
          .first()
          .click();
      const shot = async (name) => {
        await page.mouse.move(0, 0);
        await page.evaluate(() => document.fonts.ready);
        await page.waitForTimeout(160);
        const issues = await page.evaluate(() => [
          document.documentElement.scrollWidth > innerWidth,
          ...[...document.querySelectorAll("button,summary,dialog[open]")]
            .filter((e) => e.clientWidth > 1 && e.scrollWidth - e.clientWidth > 3)
            .map((e) => e.className),
        ]);
        assert(!issues.some(Boolean), JSON.stringify([width, name, issues]));
        assert.doesNotMatch(await page.locator("body").innerText(), /NaN|undefined/);
        await page.screenshot({ path: dir + "/" + width + "-" + name + ".png", animations: "disabled" });
      };
      await page.goto("https://fixture.invalid/");
      await page.waitForSelector(".gate-card");
      if (root === "server/web") {
        assert.equal(await page.locator(".gate-help .segmented button:visible").count(), 3);
        assert.equal(await page.locator(".gate-help code").count(), 0);
      }
      await shot("login");
      // Same synthetic portrait capture on both versions. No user files or screenshots.
      picture = Buffer.from(await page.evaluate(async () => {
        const canvas = document.createElement("canvas");
        canvas.width = 720;
        canvas.height = 1440;
        const ctx = canvas.getContext("2d");
        await document.fonts.load('400 36px "Noto Sans TC"', "花園");
        ctx.fillStyle = "#fffdf7";
        ctx.fillRect(0, 0, 720, 1440);
        function line(text, y, size, color = "#263e35", weight = 400) {
          ctx.font = weight + ' ' + size + 'px "Noto Sans TC"';
          ctx.fillStyle = color;
          ctx.fillText(text, 56, y);
        }
        line("筆記　 /　花園工程", 100, 33, "#506f63");
        line("週末的花園計畫", 260, 59, "#263e35", 700);
        line("12 月 23 日　星期三", 335, 32, "#506f63");
        line("先整理靠窗的花架，把薄荷和", 478, 39);
        line("羅勒分盆，留出走道。", 543, 39);
        line("材料清單", 710, 44, "#263e35", 700);
        for (const [i, title] of ["陶盆　3 個", "培養土　2 袋", "木製標牌　6 支"].entries()) {
          ctx.fillStyle = "#e4efe5";
          ctx.fillRect(56, 773 + i * 103, 608, 90);
          line("□　" + title, 832 + i * 103, 37);
        }
        line("合成範例", 1340, 30, "#506f63");
        return canvas.toDataURL().split(",")[1];
      }), "base64");
      if (await page.locator("details.gate-help").count()) await page.locator(".gate-help summary").click();
      if (root === "server/web") {
        assert.equal(await page.locator(".gate-help .active").count(), 0);
        assert.equal(await page.locator(".gate-help code").count(), 0);
      }
      await page.locator(".gate-help").evaluate((e) => e.scrollIntoView());
      await shot("guide");
      for (let i = 0; i < 3; i++) {
        await page.locator(".gate-help .segmented button").nth(i).click();
        await page.locator(".gate-help").evaluate((e) => e.scrollIntoView());
        if (root === "server/web") {
          assert.equal(await page.locator(".gate-help [aria-expanded=true]").count(), 1);
          if (i !== 0) assert.equal(await page.locator(".gate-help code").count(), 0);
        }
        await shot("guide" + i);
      }
      mode = "down";
      await page.reload();
      await page.waitForSelector(".gate-card");
      await shot("down");
      mode = "ready";
      await page.reload();
      await page.waitForSelector(".activity");
      for (let i = 0; i < 3; i++) {
        await page.evaluate((i) => {
          ai.enabled = false;
          onboard(i);
        }, i);
        await shot("intro" + i);
        if (root === "server/web" && i === 1) {
          const saved = { ...data.ai, probe_provider_binding: true, auto_summarize: false };
          await page.route("https://fixture.invalid/v1/ai", (r) => r.fulfill({ json: saved }), { times: 1 });
          await page.route("https://fixture.invalid/v1/ai/test", (r) => r.fulfill({ status: 502, json: {} }), { times: 1 });
          await click("provider-custom");
          await page.locator('.onboarding input[type="url"]').fill("https://ai.example/v1");
          await page.locator('.onboarding input[type="text"]').last().fill(saved.model);
          await click("ai-save");
          await page.getByText(/設定已儲存，但測試沒有成功/).waitFor();
          assert.equal(await page.locator('[data-key="onboard-next"]').innerText(), "下一步");
          await page.locator('[data-key="ai-save"]').waitFor();
        }
      }
      await page.reload();
      await page.waitForSelector(".activity");
      await shot("timeline");
      if (root === "server/web") {
        const first = await page.locator(".activity-item").first().boundingBox();
        console.log("First activity", width, first);
        if (width === 390) assert(first.y < page.viewportSize().height * 0.38);
        assert.equal(await page.locator(".stack-legend li").count(), 5);
        assert.match(await page.locator(".status-line").innerText(), /上次連線/);
      }
      await page.locator(".breakdown summary").click();
      await shot("breakdown");
      await page.locator(".breakdown summary").click();
      await page.locator(".activity-replay-toggle").first().click();
      await page.locator(".replay-play").waitFor();
      // The player scrolls into its final place after the first picture. An earlier click makes the test tool
      // scroll the page itself, and the player then rightly leaves the page where it was put.
      if (root === "server/web") await page.waitForFunction(() => {
        const nav = document.querySelector("nav").getBoundingClientRect();
        return document.querySelector(".replay-actions").getBoundingClientRect().bottom <= (nav.top > innerHeight / 2 ? nav.top : innerHeight);
      });
      await page.locator(".replay-play").click();
      await shot("replay");
      await page.locator(root === "server/web" ? ".activity" : "[data-key^=detail-card-]").first().click();
      if (root === "server/web") {
        await page.locator('[data-key="edit-text"]').waitFor();
        assert.equal(await page.locator(".replay-play").count(), 0);
      }
      await shot("detail");
      await click("edit-text");
      await shot("edit");
      await page.keyboard.press("Escape");
      await page.reload();
      await page.waitForSelector(".activity");
      await page.getByRole("button", { name: "時間表", exact: true }).click();
      await shot("grid");
      if (root === "server/web" && width >= 390) {
        const badge = page.locator(".event-head .badge").first();
        assert(await badge.evaluate((node) => {
          const rect = node.getBoundingClientRect();
          return [node.parentElement, node.closest(".event")].every((box) => rect.bottom <= box.getBoundingClientRect().bottom + 1);
        }));
      }
      if (root === "server/web") {
        // A visible midnight tick and its day label share the narrow time gutter.
        const midnight = await page.evaluate(card => {
          const start = Date.parse("2026-12-23T00:00:00+08:00");
          const lane = track({ date: "2026-12-22" }, [{ ...card, start_ms: start, end_ms: start + 3600000 }]);
          return [...lane.querySelectorAll(".hour, .midnight")].map(label => label.textContent);
        }, cards[0]);
        assert.deepEqual(midnight, ["隔天00:00"]);
        const edges = await page.evaluate(card => {
          const start = Date.parse("2026-12-23T00:00:00+08:00");
          const labels = (minute) => {
            const from = start + minute * 60000;
            const lane = track({ date: "2026-12-22" }, [{ ...card, start_ms: from, end_ms: from + 3600000 }]);
            return {
              times: [...lane.querySelectorAll(".hour")].map(label => label.textContent),
              gap: lane.querySelector(".axis-gap").getAttribute("aria-label"),
            };
          };
          return [labels(-1), labels(59), labels(-30), labels(235)];
        }, cards[0]);
        assert.deepEqual(edges[0].times, ["隔天00:00"]);
        assert.match(edges[0].gap, /–23:59 未記錄/);
        assert.deepEqual(edges[1].times, ["01:00"]);
        assert.deepEqual(edges[2].times.sort(), ["23:30", "隔天00:00"]);
        assert.deepEqual(edges[3].times, ["03:55"]); // no following tick inside this journal day
      }
      if (root === "server/web" && width >= 830) {
        const fits = await page.evaluate((cards) => {
          const overlap = cards.slice(0, 3).map((c, i) => ({ ...c, has_replay: true,
            source: "user", start_ms: cards[0].start_ms, end_ms: cards[0].start_ms + (20 + i) * 60000 }));
          const lane = track({ date: journalDate() }, overlap);
          document.querySelector(".timeline").replaceWith(lane);
          const titles = [...lane.querySelectorAll(".event strong")];
          return titles.length === 3 && titles.every((title) =>
            title.getBoundingClientRect().bottom <= title.closest(".event").getBoundingClientRect().bottom);
        }, cards);
        assert(fits, "Overlapping replay titles extend past the end of their cards");
      }
      await click("search-toggle");
      await shot("search");
      if (root === "server/web") {
        // Deliver the old match after the new empty response.
        let release;
        const blocked = new Promise((resolve) => { release = resolve; });
        const old = "**/v1/activities?*q=" + encodeURIComponent("花園");
        await page.route(old, async (route) => {
          await blocked;
          await route.fulfill({ json: { cards: [cards[0]], scanned: 1 } });
        }, { times: 1 });
        const query = page.locator("#search-query");
        await query.fill("花園");
        const sent = page.waitForRequest(old);
        await query.press("Enter");
        await sent;
        assert.equal(await page.locator('.search-panel [role="status"]').innerText(), "搜尋中…");
        await query.fill("雨傘");
        await query.press("Enter");
        await page.waitForSelector(".search-results");
        // Words typed while a search runs survive its answer, and keep the focus.
        let finish;
        const hold = new Promise(resolve => { finish = resolve; });
        await page.route("**/v1/activities?*q=" + encodeURIComponent("雨傘"), async r => { await hold; await r.fallback(); }, { times: 1 });
        await query.press("Enter");
        await query.fill("澆水");
        finish();
        await page.waitForSelector(".search-results:visible");
        assert.equal(await query.inputValue(), "澆水");
        assert(await query.evaluate(node => node === document.activeElement));
        assert.equal(await page.locator(".query-used").innerText(), "「雨傘」");
        assert(await page.locator(".search-draft").isVisible());
        assert(await page.locator("#search-widen").isDisabled());
        await query.fill("雨傘");
        assert(await page.locator("#search-widen").isEnabled());
        assert(await page.locator(".search-draft").isHidden());
        assert.equal(await page.evaluate(() => search.draft), null);
        const received = page.waitForResponse(old);
        release();
        await received;
        await page.waitForTimeout(100);
        assert.equal(await page.locator(".search-item").count(), 0);
        assert.equal(await page.locator(".query-used").innerText(), "「雨傘」");
        assert(await query.isVisible());
        assert.equal(await page.locator(".search-refine[open]").count(), 0);
        // A late page with a cursor must not replace the new draft with the submitted term.
        let resume, pages = 0;
        const pending = new Promise(resolve => { resume = resolve; });
        await page.route("**/v1/activities?*q=" + encodeURIComponent("雨傘") + "*", async route => {
          await pending;
          pages++;
          await route.fulfill({ json: { cards: [], scanned: 1, journal_epoch: 1,
            next_cursor: pages <= 5 ? { after_start_ms: now - hour, after_id: "item" + pages } : null } });
        }, { times: 6 });
        await query.press("Enter");
        await query.fill("澆水");
        resume();
        const more = page.locator(".search-more");
        await more.waitFor();
        assert(await more.isDisabled());
        assert.equal(await query.inputValue(), "澆水");
        await query.fill("雨傘");
        assert(await more.isEnabled());
        await more.click();
        await page.locator("#search-widen").waitFor();
        assert.equal(pages, 6);
        await page.locator(".search-refine summary").click();
        await page.locator('[data-key="search-days"]').selectOption("30");
        await page.locator(".search-refine summary").click();
        assert.match(await page.locator(".search-refine summary").innerText(), /30 天/);
        assert(await page.locator(".search-range-used").isVisible());
        assert(await page.locator("#search-widen").isDisabled());
        await page.locator(".search-refine summary").click();
        await page.locator('[data-key="search-days"]').selectOption("7");
        assert(await page.locator("#search-widen").isEnabled());
        await page.locator(".search-refine summary").click();
      }
      for (const [q, n] of [
        ["花園", "hits"],
        ["雨傘", "miss"],
      ]) {
        if (n === "miss" && root !== "server/web") await page.locator(".search-refine summary").click();
        await page.locator("#search-query").fill(q);
        await page.locator("#search-query").press("Enter");
        await page.waitForTimeout(250);
        if (root === "server/web") {
          assert(await page.locator("#search-query").isVisible());
          assert.equal(await page.locator("#search-query").inputValue(), q);
          assert.equal(await page.locator(".search-item").count(), n === "miss" ? 0 : 2);
        }
        await shot(n);
      }
      if (root === "server/web") {
        const requests = [];
        const pages = "**/v1/activities?*";
        const stale = async route => {
          requests.push(new URL(route.request().url()).searchParams);
          if (requests.length === 6) return route.fulfill({status: 409, json: {error: "cursor expired"}});
          if (requests.length > 6) return route.fallback();
          return route.fulfill({json: {
            cards: requests.length === 1 ? [cards[0]] : [], scanned: 1, journal_epoch: 7,
            next_cursor: { after_start_ms: requests.length, after_id: "old" },
          }});
        };
        await page.route(pages, stale);
        const query = page.locator("#search-query");
        await query.fill("花園");
        await query.press("Enter");
        await page.waitForSelector(".search-more");
        assert.equal(await page.locator(".search-item").count(), 1);
        await click("search-more");
        await page.waitForSelector('.search-panel [role="alert"]');
        assert.match(await page.locator('.search-panel [role="alert"]').innerText(), /活動已更新/);
        assert.equal(await page.locator(".search-item, .search-more").count(), 0);
        assert.equal(await query.inputValue(), "花園");
        assert.equal(requests[5].get("epoch"), "7");
        await shot("search-expired");
        await query.press("Enter");
        await page.waitForSelector(".search-item");
        assert.equal(requests.length, 7);
        assert.deepEqual([...requests[6]], [...requests[0]]);
        await page.unroute(pages, stale);

        // A late search answer can be read on return without rebuilding the review.
        let release;
        const pending = new Promise(resolve => { release = resolve; });
        await page.route(pages, async route => { await pending; await route.fallback(); }, { times: 1 });
        const sent = page.waitForRequest(pages);
        await query.press("Enter");
        await sent;
        await click("nav-review");
        await page.waitForSelector(".review-layout");
        const week = page.getByRole("button", { name: "週", exact: true });
        await week.focus();
        release();
        await page.waitForFunction(() => search.ran);
        assert.ok(await week.evaluate(button => button === document.activeElement));
        await click("nav-timeline");
        await page.waitForSelector(".search-item");
      }
      await click("nav-review");
      await page.waitForSelector(".review-layout");
      await shot("review");
      await page.getByRole("button", { name: "週", exact: true }).click();
      await page.waitForSelector(".weekly-activity");
      if (root === "server/web") assert.equal(await page.getByText(/^滿格 /).count(), 1);
      await shot("week");
      if (root === "server/web") {
        // One missing response must not erase the other days or the overview.
        const monday = Date.parse("2026-12-21T04:00:00+08:00");
        const failedDay = "**/v1/timeline?from_ms=" + monday + "&*";
        const overviewTotal = await page.locator(".review-total").innerText();
        await page.route(failedDay, r => r.fulfill({ status: 503, json: {} }), { times: 1 });
        await page.evaluate(() => shell());
        assert.equal(await page.locator(".week-comparison-row").count(), 7);
        assert.match(await page.locator("#week-day-2026-12-21").textContent(), /暫時讀不到/);
        assert.equal(await page.locator(".week-horizontal-track i").count(), 2);
        assert.equal(await page.locator(".week-comparison-row.is-future").count(), 4);
        assert.match(await page.locator(".week-average summary").textContent(), /有記錄的 1 天/);
        assert.match(await page.locator(".week-hour-details li").first().textContent(), /暫時讀不到/);
        assert.equal(await page.locator(".review-total").innerText(), overviewTotal);
        assert.equal(await page.evaluate(() => knownDays.get("2026-12-21")), 4);
        assert.match(await page.locator(".status-banner-slot").innerText(), /1 天未完整載入/);
        await shot("week-unavailable");
        await click("banner-action");
        await page.waitForSelector("#week-day-2026-12-21 .week-horizontal-track i");
        assert.match(await page.locator(".week-average summary").textContent(), /有記錄的 2 天/);
        // A date chosen from the week supersedes the search left open above.
        const mondayRow = page.locator("#week-day-2026-12-21");
        await mondayRow.press("Enter");
        await page.waitForSelector(".timeline-panel");
        assert.equal(await page.locator('input[type="date"]').inputValue(), "2026-12-21");
        assert.equal(await page.locator(".timeline-panel:focus").count(), 1);
        await click("nav-review");
        await mondayRow.waitFor();
        assert.ok(await mondayRow.evaluate(row => row === document.activeElement));

        // Moving back a day crosses into another week. Return to the selected Sunday.
        await mondayRow.press("Enter");
        await page.waitForSelector(".timeline-panel");
        await click("day-prev");
        await page.waitForSelector(".timeline-panel");
        await click("nav-review");
        const sunday = page.locator("#week-day-2026-12-20");
        await sunday.waitFor();
        assert.ok(await sunday.evaluate(row => {
          const rect = row.getBoundingClientRect();
          return row === document.activeElement &&
            row.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2));
        }));
        // The empty day's own return link keeps the same date and reading position.
        const weekY = await page.evaluate(() => scrollY);
        mode = "empty";
        await sunday.press("Enter");
        await page.waitForSelector("#empty-week");
        mode = "ready";
        await page.locator("#empty-week").press("Enter");
        await sunday.waitFor();
        assert.ok(await sunday.evaluate(row => row === document.activeElement));
        assert.ok(Math.abs(await page.evaluate(() => scrollY) - weekY) < 2);
        await click("nav-timeline");
        await page.waitForSelector(".timeline-panel");
        await page.evaluate(() => setDay(journalDate()));
      }
      await click("nav-settings");
      await page.waitForSelector(".settings-section");
      await shot("settings");
      await click("settings-collection");
      await page.waitForSelector("#confirm[open]");
      if (root === "server/web") assert.match(await page.locator("#confirm").innerText(), /離線.*補傳/);
      await shot("pause");
      await page.keyboard.press("Escape");
      await page.waitForSelector("#confirm[open]", { state: "detached" });
      for (const id of ["record", "ai", "categories", "devices", "data", "help"]) {
        if (await page.locator("[data-key=jump-" + id + "]").isVisible()) {
          await click("jump-" + id);
          assert.equal(await page.evaluate(() => document.activeElement.dataset.key), "settings-" + id);
        }
        await page.locator("[data-section=" + id + "]").evaluate((e) => e.scrollIntoView());
        await page.waitForTimeout(350);
        if (root === "server/web" && width < 1100) {
          const nav = await page.locator(".section-jump").boundingBox();
          const section = await page.locator("[data-section=" + id + "]").boundingBox();
          assert(nav.y >= -1 && section.y >= nav.y + nav.height - 1, JSON.stringify({ id, nav, section }));
        }
        await shot("settings-" + id);
        if (root === "server/web" && id === "data" && await page.locator("[data-key=jump-help]").isVisible()) {
          await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
          await page.waitForSelector('[data-key="jump-help"][aria-current="location"]');
        }
        if (root === "server/web" && id === "help" && await page.locator("[data-key=jump-help]").isVisible())
          assert.equal(await page.locator("[data-key=jump-help]").getAttribute("aria-current"), "location");
      }
      for (const id of ["ai-setup", "language", "categories-edit", "devices-manage", "storage", "delete"]) {
        await click("settings-" + id);
        await page.waitForSelector("dialog[open]");
        await shot(id);
        if (id === "categories-edit" && root === "server/web") {
          const form = page.locator("#modal"), confirm = page.locator("#confirm");
          const name = form.locator(".category-row input:not([type=color])").first();
          // Saving is on screen before any scrolling.
          const save = await page.getByRole("button", { name: "儲存分類" }).boundingBox();
          assert(save.y + save.height <= page.viewportSize().height, "Save below the fold");
          const before = await name.inputValue();
          for (const leave of [() => page.keyboard.press("Escape"), () => form.locator("form .close").click(), () => form.getByRole("button", { name: "取消" }).click()]) {
            await name.fill("尚未儲存的名稱");
            await leave();
            await confirm.getByText("放棄還沒儲存的修改？").waitFor();
            await confirm.getByRole("button", { name: "取消" }).click();
            await confirm.waitFor({ state: "hidden" });
            assert(await form.isVisible());
            assert.equal(await name.inputValue(), "尚未儲存的名稱");
          }
          // Escape grants no user activation. Repeating it with nothing in between must keep asking.
          await name.fill("連按三次也要保留");
          for (let i = 0; i < 3; i++) {
            await page.keyboard.press("Escape");
            await page.waitForTimeout(60);
          }
          assert(await form.isVisible());
          assert.equal(await name.inputValue(), "連按三次也要保留");
          if (await confirm.isVisible()) await confirm.getByRole("button", { name: "取消" }).click();
          await confirm.waitFor({ state: "hidden" });
          // A save in flight cannot be abandoned.
          let answer;
          const gate = new Promise(resolve => { answer = resolve; });
          await page.route("https://fixture.invalid/v1/workspace", async r => {
            await gate;
            await r.fulfill({ status: 500, json: {} });
          }, { times: 1 });
          await page.getByRole("button", { name: "儲存分類" }).click();
          // The pressed button is disabled now, so the keys start outside the dialog.
          for (let i = 0; i < 3; i++) {
            await page.keyboard.press("Escape");
            await page.waitForTimeout(60);
          }
          assert(await form.isVisible());
          await form.locator("form .close").click();
          await page.getByText("正在儲存或核對最新設定，請稍候。").waitFor();
          assert(await form.isVisible() && await confirm.isHidden());
          answer();
          await page.waitForFunction(() => !document.querySelector("#modal .category-row input:not([type=color])").disabled);
          assert.equal(await name.inputValue(), "連按三次也要保留");
          // An edit that was undone by hand is not a change: the shared close step below must not ask.
          await name.fill(before);
          await page.keyboard.press("Escape");
          await form.waitFor({ state: "hidden" });
          await click("settings-categories-edit");
          // The first PUT reached the server, but the client lost its reply.
          await name.fill("庭園工作");
          const endpoint = "https://fixture.invalid/v1/workspace";
          let stored, writes = 0;
          const lostReply = async (route) => {
            const request = route.request();
            if (request.method() === "GET") return route.fulfill({ json: stored });
            assert.equal(request.method(), "PUT");
            if (++writes === 1) {
              stored = { ...request.postDataJSON(), revision: data.workspace.revision + 1 };
              return route.abort();
            }
            return route.fulfill({ status: 409, json: {} });
          };
          await page.route(endpoint, lostReply);
          const submit = form.getByRole("button", { name: "儲存分類" });
          await submit.click();
          await form.locator(".dialog-feedback[role=alert]").waitFor();
          assert.equal(await name.inputValue(), "庭園工作");
          await submit.click();
          await page.waitForFunction(() => !document.querySelector("#modal").open ||
            document.querySelector("#modal").innerText.includes("遠端分類與規則也已變更"));
          await shot("category-retry");
          assert(await form.isHidden(), "The saved draft was mistaken for a conflicting change");
          assert.equal(writes, 2);
          await click("settings-categories-edit");
          assert.equal(await name.inputValue(), "庭園工作");
          await name.fill("新的名稱");
          stored = { ...stored, revision: stored.revision + 1, categories: structuredClone(stored.categories) };
          stored.categories[0].name = "另一部裝置的修改";
          await submit.click();
          await form.getByText("遠端分類與規則也已變更").waitFor();
          assert.equal(await name.inputValue(), "新的名稱");
          assert.equal(writes, 3, "Different classifications must not be overwritten automatically");
          await page.unroute(endpoint, lostReply);
          await name.fill("庭園工作");
        }
        if (id === "ai-setup") {
          await page.locator(".ai-automation").scrollIntoViewIfNeeded();
          await shot("automation");
          if (root === "server/web") assert.match(await page.locator(".ai-automation").innerText(), /不含截圖/);
          await page.evaluate(() => {
            ai = { ...ai, auto_summarize: false, image_support: false };
            providerDialog(shell);
          });
          await click("switch-auto");
          await page.waitForSelector("#confirm[open]");
          if (root === "server/web") assert.match(await page.locator("#confirm").innerText(), /待整理.*不含截圖/);
          await shot("ai-consent");
          await page.keyboard.press("Escape");
          await page.waitForSelector("#confirm[open]", { state: "detached" });
          if (root === "server/web") {
            // A saved provider remains effective even if its subsequent probe fails.
            const saved = { ...data.ai, model: "garden-vision", provider_id: "b".repeat(64),
              probe_provider_binding: true, image_support: true, auto_summarize: false };
            const requests = [];
            for (const [path, json, status] of [["ai", saved, 200], ["ai/test", {}, 502],
              ["ai/auto", { ...saved, auto_summarize: true }, 200]]) {
              await page.route("https://fixture.invalid/v1/" + path, (route) => {
                const request = route.request();
                requests.push([path, request.method(), request.postDataJSON()]);
                return route.fulfill({ status, json });
              }, { times: 1 });
            }
            await page.locator('#modal input[type="text"]').last().fill(saved.model);
            await page.locator('#modal input[type="checkbox"]').check();
            await click("ai-save");
            await page.getByText(/設定已儲存，但測試沒有成功/).waitFor();
            await click("switch-auto");
            await page.waitForSelector("#confirm[open]");
            assert.match(await page.locator("#confirm").innerText(), /garden-vision.*畫面文字與截圖/);
            await page.locator("#confirm .primary").click();
            await page.waitForSelector('[data-key="switch-auto"][aria-checked="true"]');
            assert.equal(requests[0][2].image_support, true);
            assert.deepEqual(requests.slice(1), [
              ["ai/test", "POST", { provider_id: saved.provider_id }],
              ["ai/auto", "PUT", { provider_id: saved.provider_id, enabled: true }],
            ]);
          }
          await page.evaluate((original) => { ai = original; }, data.ai);
        }
        await page.keyboard.press("Escape");
        await page.waitForSelector("dialog[open]", { state: "detached" });
        if (root === "server/web") await page.waitForSelector("#modal-title", { state: "detached" });
      }
      for (mode of ["empty", "pending", "partial", "error", "loading"]) {
        await page.reload();
        await page.waitForSelector("main");
        await page.waitForTimeout(280);
        if (mode === "pending" && root === "server/web") {
          assert.equal(await page.locator('[data-key="timeline-load-updates"]').innerText(), "重新檢查");
          assert.match(await page.locator(".update-notice").innerText(), /每 2 分鐘/);
          assert.doesNotMatch(await page.locator(".timeline-panel").innerText(), /AI 整理中/);
        }
        await shot(mode);
        if (mode === "empty" && root === "server/web") {
          await page.getByRole("button", { name: "查看前一天" }).press("Enter");
          await page.waitForFunction(() => document.activeElement.dataset.key === "day-date");
        }
      }
      assert.deepEqual(errors, []);
      await page.close();
      console.log("Passed", width);
    }
  } finally {
    await browser.close();
  }
})().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
