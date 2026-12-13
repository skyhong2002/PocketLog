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
    const initialCard = document.querySelector('.activity-item');
    if (innerWidth === 320 && parseFloat(getComputedStyle(document.documentElement).fontSize) >= 28) {
      // The caller may have just expanded the breakdown. Check the compact
      // reading layout from the top, restoring the user's prior state below.
      const details = document.querySelector('.day-summary .breakdown');
      const expanded = details.open;
      details.open = false;
      await settle();
      window.scrollTo(0, 0);
      await settle();
      const replay = initialCard.querySelector('.activity-replay-toggle');
      const nav = document.querySelector('nav').getBoundingClientRect();
      const item = initialCard.getBoundingClientRect();
      assert(item.bottom < nav.top && replay.getBoundingClientRect().height >= 44, 'First replay outside viewport');
      for (const node of [replay, initialCard.querySelector('.activity-title'), initialCard.querySelector('.activity-head')]) {
        const b = node.getBoundingClientRect();
        assert(b.height > 0 && b.bottom < nav.top && node.contains(document.elementFromPoint(b.left + b.width / 2, b.top + b.height / 2)),
          'First card control obscured');
      }
      evidence.initialCard = { top: item.top, bottom: item.bottom, replayBottom: replay.getBoundingClientRect().bottom, nav: nav.top };
      details.open = expanded;
      await settle();
    }
    const breakdown = document.querySelector('.day-summary .breakdown');
    const original = breakdown.open;
    const total = document.querySelector('.landscape strong').textContent;
    const toggle = breakdown.querySelector('summary');
    toggle.click(); await settle();
    assert(breakdown.open !== original, 'Category disclosure did not toggle');
    toggle.click(); await settle();
    assert(breakdown.open === original && document.querySelector('.landscape strong').textContent === total, 'Category disclosure changed total');
    const first = document.querySelector('.activity');
    for (const key of ['day-prev', 'day-date', 'day-next']) {
      const bounds = document.querySelector(`[data-key="${key}"]`).getBoundingClientRect();
      assert(bounds.width >= 44 && bounds.left >= 0 && bounds.right <= innerWidth, 'Date control out of bounds');
    }
    if (innerWidth >= 1100) {
      const x = first.getBoundingClientRect().left, w = first.offsetWidth;
      first.click(); await settle();
      assert(document.querySelector('.activity-inspector') && first.offsetWidth === w && Math.abs(first.getBoundingClientRect().left - x) < 2,
        'Inspector moved the reading column');
      const distribution = document.querySelector('.inspector-breakdown');
      const originalRows = [...breakdown.querySelectorAll('.stack-legend li')].map(row => row.textContent);
      const origin = scrollY;
      for (const open of [true, false]) {
        distribution.querySelector('summary').click(); await settle();
        const rows = [...distribution.querySelectorAll('li')].map(row => row.textContent);
        assert(distribution.open === open && originalRows.length > 0 && JSON.stringify(originalRows) === JSON.stringify(rows),
          'Inspector category distribution changed');
        if (open) {
          const box = distribution.closest('.inspector-total').getBoundingClientRect();
          const last = distribution.querySelector('li:last-child').getBoundingClientRect();
          assert(last.bottom <= box.bottom && last.right <= box.right, 'Inspector cuts off category rows');
        }
        assert(origin === scrollY && first.offsetWidth === w, 'Category disclosure moved the list');
      }
      evidence.checks.push('桌機詳情展開全日分類明細，逐項核對分類及時長，收合後位置不變');
      await click('inspector-close');
      assert(document.activeElement === first, 'Inspector did not return focus');
    }
    evidence.checks.push('分類明細開合、日期按鍵範圍及寬螢幕詳情返回');
    await click('jump-activity');
    assert(document.activeElement === first && first.getBoundingClientRect().top >= document.querySelector('main > .top').getBoundingClientRect().bottom,
      'Jump left the first card under the date controls');
    evidence.checks.push('首卡跳轉保留焦點且位於日期列下方');
    await click('view-grid');
    const tickClearance = () => {
      const axis = document.querySelector('.timeline');
      const times = [...axis.querySelectorAll('.hour')].filter(t => /^(08|09):00/.test(t.textContent));
      const bars = [...axis.querySelectorAll('.recorded-span')];
      assert(times.length >= 2 && bars.length, 'Missing time ticks');
      const edge = Math.min(...bars.map(bar => bar.getBoundingClientRect().left));
      return times.map(tick => {
        const range = document.createRange();
        range.selectNodeContents(tick);
        const box = range.getBoundingClientRect();
        assert(range.getClientRects().length === 1, 'Time tick split across lines');
        assert(box.left >= 0 && edge - box.right >= 4, 'Time label behind activity bar');
        return { time: tick.textContent, clearance: edge - box.right };
      });
    };
    evidence.ticks = { initial: tickClearance() };
    await click('jump-activity');
    evidence.ticks.focused = tickClearance();
    for (const time of document.querySelectorAll('.narrow-scale .event.compact small:first-of-type')) {
      assert(time.scrollWidth <= time.clientWidth + 1 && time.scrollHeight <= time.clientHeight + 1,
        'Truncated schedule time');
    }
    const event = document.querySelector('.timeline .event');
    const rect = event.getBoundingClientRect();
    const key = document.querySelector('.schedule-key');
    const header = document.querySelector('main > .top');
    const covered = Math.max(header.getBoundingClientRect().bottom,
      getComputedStyle(key).position === 'sticky' ? key.getBoundingClientRect().bottom : 0);
    const navTop = document.querySelector('nav').getBoundingClientRect().top;
    const limit = navTop > innerHeight / 2 ? navTop : innerHeight;
    assert(document.activeElement === event && rect.top >= covered + 4 && rect.bottom <= limit - 4 &&
      event.contains(document.elementFromPoint(rect.left + 12, rect.top + 3)), 'Schedule event hidden by fixed UI');
    evidence.scheduleJump = { covered, top: rect.top, bottom: rect.bottom, limit };
    evidence.checks.push('時間表首卡焦點框避開固定標頭、說明列及底部導覽，標題區可直接點擊');
    await click('view-list');
    const card = [...document.querySelectorAll('.activity')].find(n => n.textContent.includes('核對出貨'));
    assert(card, 'Fixed long-content activity missing');
    card.scrollIntoView({ block: 'center' });
    const originalY = scrollY, originalDay = day;
    if (innerWidth >= 1100) {
      card.click(); await settle();
      const jump = document.querySelector('.activity-inspector .go-category');
      assert(jump, 'Missing long-text category shortcut');
      const y = card.getBoundingClientRect().top;
      jump.click(); await settle();
      const selected = document.querySelector('.activity-inspector [aria-pressed="true"]');
      assert(selected && document.activeElement === selected, 'Category shortcut missed current category');
      const row = selected.getBoundingClientRect(), pane = selected.closest('.inspector-body').getBoundingClientRect();
      assert(row.top >= pane.top && row.bottom <= pane.bottom, 'Selected category clipped');
      assert(Math.abs(y - card.getBoundingClientRect().top) < 1 && originalY === scrollY, 'Category shortcut moved the journal');
      await click('inspector-close');
      assert(document.activeElement === card, 'Category inspection did not return to the original card');
      evidence.checks.push('長文跳至已選分類，右欄完整顯示選項，左欄位置不變，關閉後焦點回原卡');
    }
    card.click(); await settle();
    const panel = document.querySelector('.activity-inspector, #modal.activity-detail[open]');
    const edit = panel.querySelector('[data-key=edit-text]');
    edit.click(); await settle();
    const draft = panel.querySelector('.edit-summary');
    const compare = panel.querySelector('.compare-original');
    const source = compare.querySelector('.detail-summary');
    assert(draft.value.length > 200 && draft.value === source.textContent, 'Missing full draft or original');
    const checkLabel = () => {
      const view = draft.closest('#modal-body, .inspector-body').getBoundingClientRect();
      const label = panel.querySelector('.summary-tools label').getBoundingClientRect();
      assert(label.height > 0 && label.top >= view.top && label.bottom <= draft.getBoundingClientRect().top + 1, 'Draft label clipped');
    };
    evidence.compare = [];
    for (const position of [0, 0.5, 1]) {
      draft.scrollTop = (draft.scrollHeight - draft.clientHeight) * position;
      compare.open = true; await settle(); await settle();
      checkLabel();
      assert(compare.querySelector('.summary-changes').hidden, 'Unedited text marked as changed');
      const line = parseFloat(getComputedStyle(source).lineHeight);
      assert(draft.clientHeight === source.clientHeight && Math.abs(source.clientHeight - Math.round(source.clientHeight / line) * line) < 1,
        'Comparison clips a text line');
      assert(Math.abs(draft.scrollTop - source.scrollTop) < 2, 'Original misses draft line');
      assert(source.getBoundingClientRect().bottom <= panel.querySelector('.text-editor .actions').getBoundingClientRect().top + 1,
        'Comparison covered by editor actions');
      evidence.compare.push({ position, draft: draft.scrollTop, source: source.scrollTop, lines: Math.round(source.clientHeight / line) });
      compare.open = false; await settle();
    }
    const resize = panel.querySelector('.summary-tools button');
    resize.click(); await settle();
    assert(draft.classList.contains('expanded'), 'Summary failed to expand');
    compare.open = true; await settle(); await settle();
    checkLabel();
    assert(draft.clientHeight === source.clientHeight && resize.getAttribute('aria-expanded') === 'false', 'Compare kept an oversized draft');
    compare.open = false; await settle();
    evidence.checks.push('摘要原本展開時切至對照，兩區回到相同高度，摘要欄名完整可見');
    const initial = draft.value;
    evidence.editedCompare = [];
    for (const position of [0, 0.5, 1]) {
      for (const remove of [false, true]) {
        const offset = Math.floor((initial.length - (remove ? 6 : 0)) * position);
        const change = remove ? '' : '新增一行測試';
        draft.value = initial.slice(0, offset) + change + initial.slice(offset + (remove ? 6 : 0));
        draft.setSelectionRange(offset + change.length, offset + change.length);
        draft.dispatchEvent(new Event('input', { bubbles: true }));
        draft.scrollTop = position === 0 ? draft.scrollHeight : 0;
        compare.open = true; await settle(); await settle();
        const line = parseFloat(getComputedStyle(source).lineHeight);
        const bounds = source.getBoundingClientRect();
        checkLabel();
        const target = document.createRange();
        target.setStart(source.firstChild, Math.max(offset - 1, 0));
        target.setEnd(source.firstChild, Math.max(offset, 1));
        const anchor = target.getBoundingClientRect();
        assert(anchor.top >= bounds.top && anchor.bottom <= bounds.bottom, 'Edited comparison misses original passage');
        const visibleEnd = draft.scrollTop + draft.clientHeight >= draft.scrollHeight - 1;
        assert(position !== 1 || visibleEnd, 'Edited draft end clipped');
        assert(position !== 0 || draft.scrollTop === 0, 'Edited draft start clipped');
        assert(position !== 0.5 || (draft.scrollTop > 0 && !visibleEnd), 'Edited draft stuck at edge');
        assert(bounds.bottom <= panel.querySelector('.text-editor .actions').getBoundingClientRect().top + 1,
          'Edited original covered by actions');
        const changes = compare.querySelector('.summary-changes');
        const toggle = changes.querySelector('summary');
        assert(!changes.hidden && toggle.innerText.includes(remove ? '刪除' : '新增'), 'Change label missing');
        toggle.click(); await settle(); await settle();
        const mark = changes.querySelector(remove ? 'del' : 'ins');
        const start = Number(toggle.innerText.match(/\d+/)[0]) - 1;
        const original = Array.from(initial);
        const removed = original.splice(start, remove ? 6 : 0, remove ? '' : mark.textContent);
        assert(changes.open && original.join('') === draft.value && (!remove || removed.join('') === mark.textContent),
          'Change excerpt does not reconstruct the draft');
        assert(mark.getBoundingClientRect().bottom <= panel.querySelector('.text-editor .actions').getBoundingClientRect().top,
          'Excerpt covered by actions');
        toggle.click(); await settle(); await settle();
        checkLabel();
        evidence.editedCompare.push({ position, remove, draft: draft.scrollTop, source: source.scrollTop, line, start, excerpt: mark.textContent });
        compare.open = false; await settle();
      }
    }
    const separated = '開頭增加文字' + initial + '文末增加文字';
    draft.value = separated;
    draft.dispatchEvent(new Event('input', { bubbles: true }));
    compare.open = true; await settle(); await settle();
    const changes = compare.querySelector('.summary-changes');
    changes.querySelector('summary').click(); await settle(); await settle();
    const jumps = changes.querySelectorAll('.change-part button');
    assert(jumps.length === 2 && [...changes.querySelectorAll('ins')].every(node => node.textContent.length === 6), 'Combined distant edits');
    for (const n of [1, 0]) {
      jumps[n].click(); await settle();
      const expected = n === 0 ? 0 : initial.length + 6;
      assert(document.activeElement === draft && draft.value === separated && draft.selectionStart === expected &&
        draft.selectionEnd === expected, 'Edit jump changed text or missed position');
      assert(n === 0 ? !draft.scrollTop : draft.scrollTop + draft.clientHeight >= draft.scrollHeight - 1, 'Draft location outside viewport');
      checkLabel();
    }
    const cycle = changes.querySelector('button');
    for (const n of [1, 0]) {
      cycle.click(); await settle();
      assert(document.activeElement === draft && draft.selectionStart === (n ? initial.length + 6 : 0) &&
        cycle.innerText === (n ? '回首處' : '下一處') && draft.value === separated, 'Next change navigation');
    }
    evidence.checks.push('長文首尾各新增六字，檢查兩處獨立標示，分別跳到文末與開頭並核對游標和草稿');
    panel.querySelector('.text-editor .actions button').click(); await settle();
    assert(document.activeElement === edit, 'Cancel lost edit focus');
    panel.querySelector('[data-key=inspector-close], .close').click(); await settle();
    assert(document.activeElement === card && Math.abs(scrollY - originalY) < 2, 'Comparison lost card');
    evidence.checks.push('長文原稿與編輯欄首段、中段及文末整行對齊，取消後回到原卡');
    const inlineToggle = card.parentElement.querySelector('.activity-replay-toggle');
    assert(inlineToggle, 'Visible in-card replay action missing');
    inlineToggle.click();
    const detail = card.parentElement.querySelector('.inline-card-replay');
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
    const zoom = replay.querySelector('.replay-zoom');
    const selectFrame = async index => {
      progress.value = String(index); progress.dispatchEvent(new Event('input'));
      await replay.querySelector('img').decode(); await until(() => !zoom.disabled);
    };
    const verifyViewer = async (start, changes) => {
      await selectFrame(start);
      zoom.click(); await settle();
      const viewer = replay.querySelector('.replay-viewer[open]');
      const frame = viewer.querySelector('.replay-frame.is-large');
      assert(frame && frame === document.activeElement && frame.clientHeight > innerHeight * .6, 'Large replay cannot be navigated');
      const [previous, next] = viewer.querySelectorAll('.viewer-step');
      let index = start;
      for (const delta of changes) {
        const control = delta < 0 ? previous : next;
        control.focus(); control.click(); await settle();
        await frame.querySelector('img').decode();
        index += delta;
        assert(Number(progress.value) === index && viewer.querySelector('strong').textContent.endsWith(`${index + 1}/12`), 'Large frame position mismatch');
        assert(frame.querySelector('img').alt.startsWith(`第 ${index + 1} 張`), 'Large frame description mismatch');
        assert(previous.disabled === (index === 0) && next.disabled === (index === 11), 'Large frame limits wrong');
        assert(viewer.contains(document.activeElement) && !document.activeElement.disabled, 'Focus lost on last frame');
      }
      for (const x of [0, frame.scrollWidth - frame.clientWidth]) {
        for (const y of [0, frame.scrollHeight - frame.clientHeight]) {
          frame.scrollTo(x, y); await settle();
          assert(Math.abs(frame.scrollLeft - x) < 2 && Math.abs(frame.scrollTop - y) < 2, 'Frame corner inaccessible');
        }
      }
      viewer.querySelector('button.primary').click(); await settle();
      assert(document.activeElement === zoom && !viewer.open && Number(progress.value) === index, 'Zoom did not restore control focus and position');
    };
    await verifyViewer(6, [1, -1, 1]);
    await verifyViewer(10, [1]);
    await verifyViewer(11, []);
    evidence.checks.push('放大時第七張→八→七→八，另測末張的停用鍵及焦點，回卡內保留影格');
    evidence.checks.push('放大檢視可用高度超過六成，四角可達，縮回後焦點回到放大鍵');
    assert(!replay.querySelector('.replay-frame.is-large') && progress.value === '11', 'Zoom reset changed frame');
    evidence.checks.push('找到固定活動→展開回放→解碼全部12張截圖，末張放大再縮回保留影格');
    const collapse = [...detail.querySelectorAll('.replay-collapse, .bottom-collapse')].filter(n => n.offsetHeight);
    assert(collapse.length === 1, 'Expected one visible replay collapse button');
    collapse[0].click();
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
    const verifyScope = async () => {
      const interval = document.querySelector('.query-interval');
      const scope = document.querySelector('.search-scope');
      if (interval) {
        const summary = interval.querySelector('summary');
        assert(summary.offsetHeight && summary.textContent.includes('已查完') && !interval.open, 'Compact query missing completion or not collapsed');
        summary.click(); await settle();
        assert(interval.querySelector('.hint').offsetHeight && interval.innerText.includes('檢查 52 筆'), 'Query details missing count');
      } else {
        assert(document.querySelector('.query-overview .search-checked')?.textContent.includes('已查完'), 'Search completion missing from heading');
      }
      assert(scope.offsetHeight && scope.innerText.startsWith('以現在為準：'), 'Search anchor must be visible');
      const text = scope.innerText;
      if (interval) { interval.querySelector('summary').click(); await settle(); }
      return text;
    };
    await verifyScope();
    const hit = document.querySelector('.search-results .activity');
    assert(hit.querySelector('mark')?.textContent === '核對出貨', 'Missing literal search highlight');
    const hitKey = hit.dataset.key;
    await click(hitKey);
    assert(document.activeElement.dataset.key === hitKey.slice('search-'.length), 'Search did not focus its activity');
    await click('search-return');
    assert(document.activeElement.dataset.key === hitKey && document.querySelector('#search-query').value === '核對出貨', 'Lost result focus or query');
    evidence.checks.push('由命中卡進入時間軸，返回保留查詢與原卡焦點');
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
        const scope = { from_ms: search.fromMs, to_ms: search.toMs, text: await verifyScope() };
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
    const weeklyToggle = document.querySelector('.week-toggle');
    if (weeklyToggle?.offsetHeight) {
      const brief = daily.querySelector('.is-today .week-status-brief');
      const full = document.createRange();
      full.selectNodeContents(weeklyToggle);
      assert(full.getClientRects().length === 1, 'Week toggle split across lines');
      const durations = [...daily.querySelectorAll('.week-status-brief')];
      assert(durations.length === 7, 'Week must show seven statuses');
      for (const amount of durations) {
        full.selectNodeContents(amount);
        assert(full.getClientRects().length === 1, 'Weekly status split across lines');
      }
      full.selectNodeContents(brief);
      assert(full.getClientRects().length === 1, 'Current duration split across lines');
      const partial = daily.querySelector('.is-partial .week-status-brief');
      full.selectNodeContents(partial);
      assert(full.getClientRects().length === 1 && partial.innerText.startsWith('至少'), 'Partial duration split across lines');
      const shortHeight = daily.offsetHeight;
      weeklyToggle.click(); await until(() => !weeklyToggle.disabled);
      assert(weeklyToggle.getAttribute('aria-expanded') === 'true' && daily.innerText.includes('不代表沒有活動'), 'Week detail expansion failed');
      assert(daily.offsetHeight >= shortHeight, 'Week detail unexpectedly shorter');
      weeklyToggle.click(); await until(() => !weeklyToggle.disabled);
      assert(weeklyToggle.getAttribute('aria-expanded') === 'false' && daily.offsetHeight === shortHeight, 'Week compact height changed');
      evidence.checks.push('精簡週比較展開後保留無記錄說明，收合回復原高度');
    }
    daily.scrollIntoView({ block: 'center' });
    const weekY = scrollY;
    assert(daily.querySelector('button.is-partial').getAttribute('aria-label').includes('部分載入 · 至少') && daily.innerText.includes('部分載入') && daily.innerText.includes('至少') && daily.innerText.includes('今天 · 累積中'), 'Partial/current-day labels missing');
    const row = daily.querySelector('button'), rowKey = row.dataset.key;
    row.click(); await settle(); await until(() => document.querySelector('.page-timeline'));
    await click('nav-review');
    assert(Math.abs(scrollY - weekY) < 2, 'Week→timeline→week lost position');
    assert(document.activeElement?.dataset.key === rowKey, 'Returning to the week must focus the originating row');
    evidence.weekPosition = { before: weekY, after: scrollY, focusedRow: rowKey };
    const last = [...document.querySelectorAll('.week-day-list button')].at(-1);
    last.scrollIntoView({ block: 'center' });
    const latestY = scrollY, latestKey = last.dataset.key;
    last.click(); await settle(); await until(() => document.querySelector('.page-timeline'));
    await click('nav-review');
    assert(Math.abs(scrollY - latestY) < 2 && document.activeElement?.dataset.key === latestKey, 'Lost position at end of week');
    evidence.latestPosition = { before: latestY, after: scrollY, focusedRow: latestKey };
    evidence.checks.push('週回顧辨識部分載入與今天累積中→日期時間軸→返回週原位置並聚焦原列');
    await date(shift(originalDay, -4)); await click('nav-timeline');
    assert(document.querySelector('.empty')?.innerText.includes('不代表沒有活動'), 'Missing records must not imply zero activity');
    assert(document.querySelector('[data-key=search-toggle]'), 'Empty-day search unreachable');
    assert(document.documentElement.scrollWidth <= innerWidth, 'Horizontal overflow');
    evidence.checks.push('空白日不等於零活動，仍可搜尋其他日');
    assert(document.getElementById('empty-nearest'), 'Earlier activity not offered');
    await date(shift(originalDay, -8));
    const empty = document.querySelector('.empty');
    assert(empty?.innerText.includes('前 7 天也沒有記錄') && empty.querySelector('#empty-date') &&
      !empty.querySelector('#empty-nearest') && !empty.innerText.includes('看前一天'), 'Known empty day offered');
    await click('empty-week');
    await click('nav-timeline');
    assert(day === shift(originalDay, -8), 'Empty date lost after week review');
    evidence.checks.push('前七天皆空白時可選其他日期或週回顧，返回仍為原日期');
    // Deliver yesterday's response after today's. The later selection must own the UI.
    await date(originalDay);
    const originalFetch = window.fetch;
    const count = document.querySelectorAll('.activity-item').length;
    let release;
    const blocked = new Promise(resolve => { release = resolve; });
    let held = false;
    let delivered = false;
    try {
      window.fetch = async (url, options) => {
        if (held || !String(url).includes('/v1/timeline?')) return originalFetch(url, options);
        held = true;
        const response = await originalFetch(url, options);
        await blocked;
        delivered = true;
        return response;
      };
      document.querySelector('[data-key=day-prev]').click();
      await until(() => held && document.querySelector('.loading-state'));
      const notice = document.querySelector('.loading-state [role=status]');
      const initialTop = document.querySelector('.skeleton-card').getBoundingClientRect().top;
      assert(notice && notice.closest('[aria-busy=true]'), 'Missing live loading status');
      await until(() => notice.querySelector('.slow-load'));
      assert(notice.innerText.includes('可切換日期') && notice.querySelector('.slow-load').offsetHeight &&
        !document.querySelector('.skeleton-list :is(button, a, [tabindex])'), 'Slow loading message hidden or placeholder focusable');
      const message = notice.querySelector('.slow-load');
      const visible = message.getBoundingClientRect();
      const headerBottom = document.querySelector('main > .top').getBoundingClientRect().bottom;
      assert(visible.left >= 0 && visible.right <= innerWidth && visible.top >= headerBottom && visible.bottom < innerHeight &&
        notice.scrollWidth <= notice.clientWidth && notice.scrollHeight <= notice.clientHeight, 'Slow load notice clipped ' + JSON.stringify([visible.toJSON(), scrollY, notice.clientWidth, notice.scrollWidth, notice.clientHeight, notice.scrollHeight]));
      evidence.slowLoad = notice.innerText;
      const slowTop = document.querySelector('.skeleton-card').getBoundingClientRect().top;
      const dateRange = document.createRange();
      dateRange.selectNodeContents(message.querySelector('.slow-date'));
      evidence.slowBounds = { headerBottom, top: visible.top, bottom: visible.bottom, width: visible.width, initialTop, slowTop };
      assert(Math.abs(initialTop - slowTop) <= 8 && dateRange.getClientRects().length === 1, 'Slow notice shifts first card or wraps date');
      await click('day-next');
      assert(day === originalDay && count > 0 && document.querySelectorAll('.activity-item').length === count, 'Wrong date after rapid switch');
      const current = document.querySelector('.page-timeline');
      release();
      await until(() => delivered);
      await settle();
      assert(current.isConnected && day === originalDay && !document.querySelector('.loading-state'), 'Stale day replaced a newer selection');
      evidence.checks.push('切日至昨天並暫停回應，先載入今天，再送達昨天的回應，保留今天畫面');
    } finally {
      release();
      window.fetch = originalFetch;
    }
    return { passed: true, ...evidence };
  } catch (error) { return { passed: false, ...evidence, error: error.message }; }
  finally { delete window.POCKETLOG_SYNTHETIC_READING_CHECK; }
})()
