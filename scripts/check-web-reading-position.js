/* Explicit loopback-only synthetic browser task check; no writes or AI calls.
 * Evaluate in the fixture page after setting POCKETLOG_SYNTHETIC_READING_CHECK=true.
 * Uses the real date/search/navigation controls and screenshot progress input. */
(async () => {
  if (!window.POCKETLOG_SYNTHETIC_READING_CHECK || !['localhost', '127.0.0.1'].includes(location.hostname) || location.port !== '18790')
    throw Error('Disposable synthetic reading fixture required');
  const assert = (ok, message) => { if (!ok) throw Error(message); };
  const settle = () => new Promise(resolve => setTimeout(resolve, 50));
  const until = async condition => { for (let i = 0; i < 100; i++) { if (condition()) return; await settle(); } throw Error('UI did not settle'); };
  const click = async key => { const node = document.querySelector(`[data-key="${key}"]`); assert(node, `Missing ${key}`); node.click(); await settle(); await until(() => !document.querySelector('.loading-state')); };
  const date = async value => { const input = document.querySelector('input[type=date]'); input.value = value; input.dispatchEvent(new Event('change')); await settle(); await until(() => !document.querySelector('.loading-state')); };
  const evidence = { width: innerWidth, checks: [] };
  try {
    await date(journalDate());
    await click('nav-timeline');
    if (document.querySelector('[data-key=search-close]')) await click('search-close');
    if (innerWidth > 860) await click('view-list');
    const card = [...document.querySelectorAll('.activity')].find(n => n.textContent.includes('核對出貨'));
    assert(card, 'Fixed long-content activity missing');
    card.scrollIntoView({ block: 'center' });
    const originalY = scrollY, originalDay = day;
    const inlineToggle = card.parentElement.querySelector('.activity-replay-toggle');
    assert(inlineToggle, 'Visible in-card replay action missing');
    inlineToggle.click();
    const detail = card.parentElement.querySelector('.inline-card-replay');
    const replay = detail.querySelector('.card-replay'); assert(replay, 'Replay action missing');
    replay.open = true;
    await until(() => replay.querySelector('input[type=range]'));
    const progress = replay.querySelector('input[type=range]');
    const starts = progress.replayStarts;
    assert(starts?.length === 12, 'Fixture must contain twelve screenshots');
    for (const start of starts) {
      progress.value = String(start); progress.dispatchEvent(new Event('input'));
      await until(() => replay.querySelector('.replay-stage img:not([hidden])')?.src.includes('/v1/replay/'));
      const image = replay.querySelector('.replay-stage img'); await image.decode();
      assert(image.naturalWidth > 0 && progress.getAttribute('aria-valuetext').startsWith(replaySpoken(start)), 'Replay position/label mismatch');
    }
    evidence.checks.push('找到固定活動→展開回放→定位並解碼全部12張截圖');
    detail.querySelector('.replay-collapse').click();
    assert(inlineToggle.getAttribute('aria-expanded') === 'false' && detail.hidden, 'Inline replay did not collapse');
    assert(Math.abs(scrollY - originalY) < 2, 'Closing detail lost reading position');
    evidence.replay = { inline: true, decoded: 12, before: originalY, after: scrollY, focusRestored: document.activeElement === inlineToggle };
    assert(evidence.replay.focusRestored, 'Collapsing replay lost its control focus');
    await date(shift(originalDay, -1)); await date(originalDay);
    assert(Math.abs(scrollY - originalY) < 2, 'Date round trip lost reading position');
    evidence.datePosition = { before: originalY, after: scrollY };
    await click('search-toggle');
    const query = document.querySelector('[data-key=search-q]');
    query.value = '核對出貨'; query.dispatchEvent(new Event('input'));
    await click('search-submit');
    await until(() => document.querySelector('.search-results'));
    assert(document.querySelector('.search-results')?.innerText.includes('核對出貨'), 'Existing bounded activity search failed');
    const found = document.querySelector('.search-results .activity-title')?.textContent;
    assert(document.activeElement?.id === 'search-results-heading' && /^(找到 \d+ 張活動卡|已顯示 \d+ 張，還有更多)$/.test(document.activeElement.textContent), 'Search submit must focus the result summary');
    assert(!document.querySelector('[data-key=day-date]'), 'Search screen must not keep the date pager');
    await click('search-close');
    assert(Math.abs(scrollY - originalY) < 2, 'Closing search lost timeline position');
    evidence.search = { query: '核對出貨', found, before: originalY, after: scrollY, passed: Math.abs(scrollY - originalY) < 2 };
    evidence.checks.push('日期往返與搜尋返回維持原閱讀位置');
    evidence.searchCases = [];
    for (const selectedDay of [originalDay, shift(originalDay, -2)]) {
      await date(selectedDay);
      window.scrollTo(0, 600);
      for (const term of ['核對出貨', '沒有這項合成活動']) {
        const before = scrollY;
        await click('search-toggle');
        const input = document.querySelector('[data-key=search-q]');
        input.value = term; input.dispatchEvent(new Event('input'));
        await click('search-submit');
        await until(() => document.querySelector('.search-results'));
        const count = document.querySelectorAll('.search-results .activity').length;
        assert(count === (term === '核對出貨' ? 1 : 0), 'Global search changed with selected timeline date');
        assert(!document.querySelector('.dashboard'), 'Ordinary timeline mixed into search results');
        assert(document.querySelector('.search-scope').innerText.startsWith('以現在為準：'), 'Search anchor must be visible');
        const scope = { from_ms: search.fromMs, to_ms: search.toMs, text: document.querySelector('.search-scope').innerText };
        assert(scope.to_ms - scope.from_ms === 7 * 86400000, 'Search range changed');
        await click('search-close');
        assert(day === selectedDay && Math.abs(scrollY - before) < 2, 'Search return changed selected day or position');
        evidence.searchCases.push({ selectedDay, query: term, count, scope, before, after: scrollY, returnedDay: day, passed: true });
      }
    }
    await date(originalDay);
    evidence.checks.push('今天與舊日期真正送出命中／未命中搜尋，範圍明示且返回日期與位置不變');
    await click('nav-review'); await click('review-mode-week');
    const daily = document.querySelector('.week-day-list'); assert(daily, 'Week date list missing');
    daily.scrollIntoView({ block: 'center' });
    const weekY = scrollY;
    assert(daily.innerText.includes('部分載入 · 至少') && daily.innerText.includes('今天 · 累積中'), 'Partial/current-day labels missing');
    const row = daily.querySelector('button'), rowKey = row.dataset.key;
    row.click(); await settle(); await until(() => document.querySelector('.page-timeline'));
    await click('nav-review');
    assert(Math.abs(scrollY - weekY) < 2, 'Week→timeline→week lost position');
    assert(document.activeElement?.dataset.key === rowKey, 'Returning to the week must focus the originating row');
    evidence.weekPosition = { before: weekY, after: scrollY, focusedRow: rowKey };
    evidence.checks.push('週回顧辨識部分載入與今天累積中→日期時間軸→返回週原位置並聚焦原列');
    await date(shift(originalDay, -4)); await click('nav-timeline');
    assert(document.querySelector('.empty')?.innerText.includes('不代表沒有活動'), 'Missing records must not imply zero activity');
    assert(document.querySelector('[data-key=search-toggle]'), 'Empty-day search unreachable');
    assert(document.documentElement.scrollWidth <= innerWidth, 'Horizontal overflow');
    evidence.checks.push('空白日不等於零活動，仍可搜尋其他日');
    return { passed: true, ...evidence };
  } catch (error) { return { passed: false, ...evidence, error: error.message }; }
  finally { delete window.POCKETLOG_SYNTHETIC_READING_CHECK; }
})()
