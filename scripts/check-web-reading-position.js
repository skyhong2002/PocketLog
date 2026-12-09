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
    if (innerWidth > 860) await click('view-list');
    const card = [...document.querySelectorAll('.activity')].find(n => n.textContent.includes('核對出貨'));
    assert(card, 'Fixed long-content activity missing');
    card.scrollIntoView({ block: 'center' });
    const originalY = scrollY, originalDay = day;
    card.click(); await until(() => document.querySelector('#modal').open || document.querySelector('#activity-inspector')?.innerText.includes('核對出貨'));
    const detail = document.querySelector('#modal').open ? document.querySelector('#modal-body') : document.querySelector('#activity-inspector');
    const replay = detail.querySelector('.card-replay'); assert(replay, 'Replay action missing');
    replay.open = true;
    await until(() => replay.querySelector('input[type=range]'));
    const progress = replay.querySelector('input[type=range]');
    assert(Number(progress.max) === 11, 'Fixture must contain twelve screenshots');
    for (let index = 0; index <= Number(progress.max); index++) {
      progress.value = String(index); progress.dispatchEvent(new Event('input'));
      const image = replay.querySelector('img'); await image.decode();
      assert(image.naturalWidth > 0 && progress.getAttribute('aria-valuetext').startsWith(`第 ${index + 1} 張`), 'Screenshot position/label mismatch');
    }
    evidence.checks.push('找到固定活動→展開回放→定位並解碼全部12張截圖');
    if (document.querySelector('#modal').open) close();
    assert(Math.abs(scrollY - originalY) < 2, 'Closing detail lost reading position');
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
    await click('search-toggle');
    assert(Math.abs(scrollY - originalY) < 2, 'Closing search lost timeline position');
    evidence.search = { query: '核對出貨', found, before: originalY, after: scrollY, passed: Math.abs(scrollY - originalY) < 2 };
    evidence.checks.push('日期往返與搜尋返回維持原閱讀位置');
    await click('nav-review'); await click('review-mode-week');
    const daily = document.querySelector('.week-day-list'); assert(daily, 'Week date list missing');
    daily.scrollIntoView({ block: 'center' });
    const weekY = scrollY;
    assert(daily.innerText.includes('部分載入') && daily.innerText.includes('持續累積'), 'Partial/current-day labels missing');
    daily.querySelector('button').click(); await settle(); await until(() => document.querySelector('.page-timeline'));
    await click('nav-review');
    assert(Math.abs(scrollY - weekY) < 2, 'Week→timeline→week lost position');
    evidence.weekPosition = { before: weekY, after: scrollY };
    evidence.checks.push('週回顧辨識部分載入與持續累積→日期時間軸→返回週原位置');
    await date(shift(originalDay, -4)); await click('nav-timeline');
    assert(document.querySelector('.empty')?.innerText.includes('不代表沒有活動'), 'Missing records must not imply zero activity');
    assert(document.querySelector('[data-key=search-toggle]'), 'Empty-day search unreachable');
    assert(document.documentElement.scrollWidth <= innerWidth, 'Horizontal overflow');
    evidence.checks.push('空白日不等於零活動，仍可搜尋其他日');
    return { passed: true, ...evidence };
  } finally { delete window.POCKETLOG_SYNTHETIC_READING_CHECK; }
})()
