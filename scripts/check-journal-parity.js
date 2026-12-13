/* Actual Web UI against the two isolated real APIs. No sign-in or token input.
 * Supply the public synthetic manifest as window.POCKETLOG_PARITY_FIXTURE first. */
(async () => {
  const fixture = window.POCKETLOG_PARITY_FIXTURE;
  if (!fixture || fixture.schema !== 'pocketlog-synthetic-parity-v1' || location.hostname !== '127.0.0.1' || !['18796', '18798'].includes(location.port)) throw Error('Isolated synthetic dev API required');
  const evidence = { fixtureHash: fixture.hash, source: location.port === '18796' ? 'local-real-api' : 'sky-server-isolated-real-api', width: innerWidth, checks: [], searchCases: [] };
  const assert = (ok, message) => { if (!ok) throw Error(message); };
  const until = async check => { for (let i = 0; i < 200; i++) { if (check()) return; await new Promise(r => setTimeout(r, 50)); } throw Error('UI did not settle'); };
  const key = name => document.querySelector(`[data-key="${name}"]`);
  const click = async name => { assert(key(name), `Missing ${name}`); key(name).click(); await until(() => !document.querySelector('.loading-state')); };
  const date = async value => { const input = document.querySelector('input[type=date]'); input.value = value; input.dispatchEvent(new Event('change')); await until(() => !document.querySelector('.loading-state')); };
  try {
    await click('nav-timeline');
    await date(fixture.day);
    if (search) await click('search-close');
    const card = [...document.querySelectorAll('.activity')].find(n =>
      [n.dataset.key, ...(n.visitKeys || [])].some(key => key?.startsWith('card-d0-c12-')));
    assert(card, 'Fixed activity missing');
    card.scrollIntoView({ block: 'center' });
    const originalY = scrollY;
    const inline = card.parentElement.querySelector('.activity-replay-toggle'); inline.click();
    const host = card.parentElement.querySelector('.inline-card-replay');
    await until(() => host.querySelector('input[type=range]'));
    const range = host.querySelector('input[type=range]');
    host.querySelector('.replay-play[data-state="pause"]')?.click();
    const starts = range.replayStarts;
    assert(starts?.length === 12, 'Twelve screenshots required');
    for (const start of starts) {
      range.value = String(start); range.dispatchEvent(new Event('input'));
      await until(() => host.querySelector(`.replay-stage canvas[data-position="${starts.indexOf(start)}"]`)?.width > 0);
      assert(range.getAttribute('aria-valuetext').startsWith(replaySpoken(start)), 'Replay label mismatch');
    }
    range.value = String(starts[6]); range.dispatchEvent(new Event('input')); await until(() => host.querySelector('.replay-stage canvas[data-position="6"]')?.width > 0);
    evidence.replay = { decoded: 12, selected: 7, label: range.getAttribute('aria-valuetext'), before: originalY };
    const collapse = [...host.querySelectorAll('.replay-collapse, .bottom-collapse')].filter(button => button.offsetHeight);
    assert(collapse.length === 1, 'Missing unique visible replay collapse action');
    collapse[0].click();
    evidence.replay.after = scrollY; evidence.replay.focusRestored = document.activeElement === inline;
    assert(Math.abs(scrollY - originalY) < 2 && document.activeElement === inline, 'Replay return context lost');
    await date(shift(fixture.day, -1)); await date(fixture.day);
    evidence.date = { before: originalY, after: scrollY }; assert(Math.abs(scrollY - originalY) < 2, 'Date return lost position');
    for (const selectedDay of [...new Set([journalDate(), shift(fixture.day, -2)])]) {
      await date(selectedDay); window.scrollTo(0, 500);
      for (const days of [1, 7, 30]) for (const query of ['核對出貨', '沒有這項合成活動', '合成', '合成跨日界'])
        for (const category of query === '合成' ? ['', 'work', 'learning'] : ['']) {
        const before = scrollY; await click('search-toggle');
        key('search-q').value = query; key('search-q').dispatchEvent(new Event('input'));
        key('search-days').value = String(days); key('search-days').dispatchEvent(new Event('change'));
        key('search-category').value = category; key('search-category').dispatchEvent(new Event('change'));
        await click('search-submit'); await until(() => search?.ran && document.querySelector('.search-results'));
        const firstCount = search.cards.length;
        if (search.cursor) { await click('search-more'); await until(() => !search.cursor && document.querySelector('.search-scope') && document.querySelector('.search-results') && !document.querySelector('.loading-state')); }
        const expected = fixture.cards.filter(c => c.end_ms > search.fromMs && c.start_ms < search.toMs && (!category || c.category === category) && [c.app,c.title,c.summary].some(s => s.toLowerCase().includes(query.toLowerCase())))
          .sort((a,b) => a.start_ms-b.start_ms || a.id.localeCompare(b.id)).map(c => c.id);
        const actual = search.cards.map(c => c.id);
        assert(JSON.stringify(actual) === JSON.stringify(expected), `Search mismatch ${days} ${query}`);
        assert(search.toMs - search.fromMs === days * 86400000, 'Rolling period differs');
        const result = { selectedDay, days, query, category, from_ms: search.fromMs, to_ms: search.toMs, firstCount, actual, expected, scope: document.querySelector('.search-scope').innerText, before };
        assert(document.documentElement.scrollWidth <= innerWidth, 'Search overflows viewport');
        await click('search-close'); result.after = scrollY; result.returnedDay = day;
        assert(day === selectedDay && Math.abs(scrollY-before)<2, 'Search return context lost');
        evidence.searchCases.push(result);
      }
    }
    await date(fixture.day); await click('nav-review'); await click('review-mode-week');
    const list = document.querySelector('.week-day-list'); list.scrollIntoView({ block:'center' });
    const before = scrollY;
    evidence.week = { rows: [...list.children].map(n=>n.innerText), before };
    await click(`week-day-${shift(fixture.day,-1)}`); await click('nav-review');
    evidence.week.after=scrollY; assert(Math.abs(scrollY-before)<2,'Week return lost position');
    assert(document.documentElement.scrollWidth <= innerWidth,'Week overflows viewport');
    evidence.checks = ['actual UI replay/decode/seek/collapse/focus','date round trip','actual submitted search/hit/miss/50+cursor/rolling bounds from two dates','week/date/timeline return'];
    evidence.passed = true;
  } catch (error) { evidence.passed=false; evidence.error=error.message; }
  return evidence;
})()
