#!/usr/bin/env node
'use strict';
// Every interval that shares visible time must occupy a different column.
const assert = require('node:assert/strict');
const { layoutLanes, fullDayBounds, timelineTicks } = require('../server/web/app.js');
const { customOutputLanguage, summaryChange, splitSummaryChanges } = require('../server/web/app.js');
assert.deepEqual(summaryChange('摘要', '摘要'), { offset: 2, removed: '', added: '' });
assert.deepEqual(summaryChange('🌄🌞南', '🌄🌛南'), { offset: 1, removed: '🌞', added: '🌛' });
assert.deepEqual(summaryChange('摘要', '新摘要'), { offset: 0, removed: '', added: '新' });
assert.deepEqual(summaryChange('摘要', '摘要末'), { offset: 2, removed: '', added: '末' });
assert.deepEqual(summaryChange('新摘要', '摘要'), { offset: 0, removed: '新', added: '' });
assert.deepEqual(summaryChange('摘要末', '摘要'), { offset: 2, removed: '末', added: '' });
assert.deepEqual(summaryChange('甲乙丙丁戊', '甲一丙二戊'), { offset: 1, removed: '乙丙丁', added: '一丙二' });
const middle = '段落'.repeat(160);
assert.deepEqual(splitSummaryChanges('頭' + middle + '尾', '開' + middle + '末'), [
  { offset: 0, draftOffset: 0, removed: '頭', added: '開' },
  { offset: 321, draftOffset: 321, removed: '尾', added: '末' },
]);
assert.deepEqual(splitSummaryChanges('甲乙🌙', '甲🍎乙'), [
  { offset: 1, draftOffset: 1, removed: '', added: '🍎' },
  { offset: 2, draftOffset: 3, removed: '🌙', added: '' },
]);
assert.deepEqual(splitSummaryChanges('未改', '未改'), []);
assert.equal(customOutputLanguage('  Spanish  '), 'Spanish');
assert.throws(() => customOutputLanguage('  '), /請輸入語言名稱/);
assert.throws(() => customOutputLanguage('Spanish\u0085Thai'), /控制字元/);
assert.equal(customOutputLanguage('𠀀'.repeat(40)), '𠀀'.repeat(40));
assert.throws(() => customOutputLanguage('𠀀'.repeat(41)), /最多 40 個字元/);
console.log('Web custom output language validation checks passed');
function check(intervals, minMs = 0) {
  const cards = intervals.map(([start_ms,end_ms],id) => ({id,start_ms,end_ms}));
  const copy = JSON.stringify(cards);
  const placed = layoutLanes(cards, minMs);
  assert.equal(placed.length, cards.length);
  assert.equal(JSON.stringify(cards), copy, 'layout must not mutate the journal');
  for (let i=0;i<placed.length;i++) {
    const a=placed[i]; assert.ok(a.lane>=0 && a.lane<a.lanes);
    for (let j=i+1;j<placed.length;j++) {
      const b=placed[j];
      if (a.card.start_ms < Math.max(b.card.end_ms,b.card.start_ms+minMs) && b.card.start_ms < Math.max(a.card.end_ms,a.card.start_ms+minMs)) {
        assert.notEqual(a.lane,b.lane,'overlapping cards must remain individually visible');
        assert.equal(a.lanes,b.lanes,'a connected overlap group has consistent column widths');
      }
    }
  }
  return placed;
}
assert.deepEqual(check([]), []);
check([[0,100],[10,20],[30,40],[50,60]]); // Nested cards reuse a free column.
check([[0,100],[0,100],[0,100]]); // Identical intervals.
check([[120,200],[0,100],[50,150],[300,400]]); // Transitive overlaps, unsorted input.
assert.ok(check([[0,10],[10,20],[20,30]]).every(x=>x.lanes===1));
check([[0,1],[2,3],[4,5]],10); // Minimum visual height must not obscure a short event.
assert.equal(check([[0,100],[0,10],[11,20],[101,110]])[3].lanes,1);
console.log('Web timeline overlap and journal immutability checks passed');

const originalZone = process.env.TZ;
try {
  process.env.TZ = 'America/New_York';
  for (const [date,hours] of [['2026-03-07',23],['2026-10-31',25]]) {
    const [start,end] = fullDayBounds(date);
    assert.equal(end-start,hours*3600000);
    const ticks=timelineTicks(date); assert.equal(ticks.length,hours);
    assert.ok(ticks.every(t=>t.position>=0 && t.position<24 && t.offset));
    assert.equal(ticks[0].label,'04:00');
  }
  const repeated=timelineTicks('2026-10-31').filter(t=>t.label==='01:00');
  assert.equal(repeated.length,2); assert.notEqual(repeated[0].offset,repeated[1].offset);
  process.env.TZ = 'Australia/Lord_Howe';
  const [start,end]=fullDayBounds('2026-10-03'); assert.equal(end-start,23.5*3600000);
  process.env.TZ = 'Asia/Taipei';
  assert.equal(timelineTicks('2026-10-31').length,24);
} finally { if (originalZone === undefined) delete process.env.TZ; else process.env.TZ=originalZone; }
console.log('Web 04:00 DST labels, offsets and half-hour transition checks passed');

const { metrics, attributedCategoryTotals } = require('../server/web/app.js');
// The same 90-minute union as the Android sparse-day fixture. The 40 shared minutes
// belong to the summary backed by context, leaving five for the app-only card.
const sparseDay = [
  [510,565,'work','ai'], [525,570,'learning','app_only'], [600,630,'rest','app_only'],
].map(([start,end,category,source],id) => ({id:String(id),start_ms:start*60000,end_ms:end*60000,category,source}));
assert.deepEqual(attributedCategoryTotals(sparseDay,0,86400000),{work:55*60000,learning:5*60000,rest:30*60000});
const cards = [[0,60,'work'],[30,90,'learn'],[75,120,'rest'],[100,130,'social']]
  .map(([start_ms,end_ms,category])=>({start_ms,end_ms,category}));
const before = JSON.stringify(cards);
const m = metrics(cards, c => ['work','learn'].includes(c) ? 'focus' : 'distraction');
assert.equal(m.total,130);
assert.equal(m.focus,90);
assert.equal(m.distraction,55);
assert.equal(m.longest,90);
assert.equal(m.categoryTotal,195);
assert.equal(JSON.stringify(cards),before);
assert.equal(metrics([],()=> 'neutral').total,0);
assert.equal(metrics([{start_ms:-30,end_ms:-10,category:'work'}],()=> 'focus').longest,20);
const interrupted = { start_ms: 0, end_ms: 300, category: 'work', capture_gaps: [{start_ms: 60, end_ms: 240}] };
assert.deepEqual(metrics([interrupted], () => 'focus'), {
  totals: { work: 120 }, focus: 120, distraction: 0, longest: 60, total: 120, categoryTotal: 120,
});
assert.equal(metrics([interrupted, {start_ms: 100, end_ms: 120, category: 'rest'}], () => 'neutral').total, 140);
console.log('Elapsed and role totals merge overlaps; category attribution remains explicit');

// Key issuance, validation and capture readiness are distinct facts.
const { deviceConnectionState } = require('../server/web/app.js');
const now = 180000;
const key = (scope, expires_ms, metadata = {}) => ({scope,expires_ms,...metadata});
assert.deepEqual(deviceConnectionState(null,now),{keys:null,authenticated:null,lastAuthenticatedMs:null});
assert.deepEqual(deviceConnectionState({devices:[]},now),{keys:0,authenticated:false,lastAuthenticatedMs:null});
assert.equal(deviceConnectionState({devices:[key('journal',now+1)]},now).authenticated,null,'old server stays unknown');
assert.equal(deviceConnectionState({devices:[key('journal',now+1,{last_authenticated_ms:null})]},now).authenticated,false,'issued is not authenticated');
const state=deviceConnectionState({devices:[key('collector',now+1,{last_authenticated_ms:120000}),key('journal',now,{last_authenticated_ms:120000}),key('journal',now+1,{last_authenticated_ms:null})]},now);
assert.deepEqual(state,{keys:1,authenticated:false,lastAuthenticatedMs:null},'collector and expired keys do not prove journal pairing');
assert.deepEqual(deviceConnectionState({devices:[key('journal',now+1,{last_authenticated_ms:60000}),key('journal',now+1,{last_authenticated_ms:120000})]},now),{keys:2,authenticated:true,lastAuthenticatedMs:120000});
console.log('Device setup distinguishes issued, unknown and authenticated journal keys');

// The footer must never replace the primary range, regardless of response order.
(async () => {
  const { loadDays } = require('../server/web/app.js');
  const savedFetch = global.fetch;
  const watchdog = setTimeout(() => {
    console.error('Day/week request test did not settle its response gates');
    process.exitCode = 1;
  }, 5000);
  try {
    for (const weekFirst of [false, true]) {
      const waiting = {};
      let arrived;
      const bothArrived = new Promise(resolve => { arrived = resolve; });
      global.fetch = async (path) => {
        const u = new URL(path, 'http://synthetic.invalid');
        const from = Number(u.searchParams.get('from_ms'));
        const to = Number(u.searchParams.get('to_ms'));
        const response = value => ({ ok: true, status: 200, json: async () => value });
        if (u.pathname === '/v1/reviews') {
          const scope = to - from > 86400000 ? 'week' : 'day';
          const result = new Promise(resolve => { waiting[scope] = () => resolve(response({ records: [{ id: scope }], truncated: scope === 'week' })); });
          if (waiting.day && waiting.week) arrived();
          return result;
        }
        const emptyDayStart = fullDayBounds('2026-11-10')[0];
        return response({ cards: from === emptyDayStart ? [] : [{ id: 'other-day', start_ms: from, end_ms: from + 60000 }], reflections: [], checkins: [] });
      };
      const dayRange = loadDays(['2026-11-10'], 0);
      const weekRange = loadDays(['2026-11-09','2026-11-10'], 0);
      await bothArrived;
      waiting[weekFirst ? 'week' : 'day']();
      const first = await (weekFirst ? weekRange : dayRange);
      const firstSnapshot = JSON.stringify(first);
      waiting[weekFirst ? 'day' : 'week']();
      const [day, week] = await Promise.all([dayRange, weekRange]);
      assert.equal(JSON.stringify(first), firstSnapshot, 'later response must not change the earlier snapshot');
      assert.equal(day.cards.length, 0, 'selected empty day stays empty');
      assert.equal(week.cards.length, 1, 'footer retains other-day activity');
      assert.deepEqual(day.reviews, [{ id: 'day' }]);
      assert.deepEqual(week.reviews, [{ id: 'week' }]);
      assert.equal(day.reviewsTruncated, false);
      assert.equal(week.reviewsTruncated, true);
      assert.equal(day.days.length, 1);
      const previousFetch = global.fetch;
      global.fetch = async path => {
        if (path.startsWith('/v1/reviews')) return { ok: true, status: 200, json: async () => ({ records: [] }) };
        return previousFetch(path);
      };
      await assert.rejects(loadDays(['2026-11-10'], 1), error => String(error) === 'Symbol(stale render)');
    }
    const dates = ['2026-11-09', '2026-11-10'];
    const failedStart = fullDayBounds(dates[0])[0];
    global.fetch = async path => path.includes('from_ms=' + failedStart)
      ? { ok: false, status: 503 }
      : { ok: true, status: 200, json: async () => ({ cards: [{ id: 'available' }] }) };
    const comparison = await loadDays(dates, 0, false);
    assert.equal(comparison.days[0].unavailable, true);
    assert.deepEqual(comparison.cards, [{ id: 'available' }]);
    await assert.rejects(loadDays(dates, 0), error => error.status === 503);
    await assert.rejects(loadDays(dates, 1, false), error => String(error) === 'Symbol(stale render)');
    global.fetch = async () => ({ ok: true, status: 200, json: async () => null });
    await assert.rejects(loadDays(dates, 0), /無法匯出/);
  } finally { global.fetch = savedFetch; clearTimeout(watchdog); }
  console.log('Independent day/week snapshots survive both response orders and stale renders');
})().catch(error => { console.error(error); process.exitCode = 1; });

// An explicit classification retry must retain current unrelated preferences.
{
  const { classificationRecovery } = require('../server/web/app.js');
  const base = {revision: 10, focus_minutes: 270, distraction_minutes: 60, onboarding_version: 1,
    categories: [{id:'work',name:'Work',color:'#123456',role:'focus'}],
    rules: [{id:'rule-a',app:null,title_contains:'code',category:'work',enabled:true}]};
  const draft=structuredClone(base);draft.categories[0].name='Local';draft.rules[0].title_contains='edited';
  const remote=structuredClone(base);remote.revision=11;remote.focus_minutes=333;remote.distraction_minutes=77;
  const original=JSON.stringify([base,draft,remote]);
  const result=classificationRecovery(base,draft,remote);
  assert.equal(result.kind,'other');assert.equal(result.candidate.revision,11);
  assert.equal(result.candidate.focus_minutes,333);assert.equal(result.candidate.distraction_minutes,77);
  assert.equal(result.candidate.onboarding_version,1);assert.deepEqual(result.candidate.categories,draft.categories);assert.deepEqual(result.candidate.rules,draft.rules);
  assert.equal(JSON.stringify([base,draft,remote]),original,'recovery must not mutate original/server/draft snapshots');
  result.candidate.categories[0].name='Isolated';assert.equal(draft.categories[0].name,'Local');
  const stored = { ...structuredClone(draft), revision: 11, focus_minutes: 333 };
  assert.equal(classificationRecovery(base, draft, stored).kind, 'saved', 'retry after a lost response');
  assert.equal(classificationRecovery(base, draft, stored, 11).kind, 'used', 'same-revision rejection still wins');
  for (const mutate of [
    w => { w.categories[0].role = 'neutral'; },
    w => { w.rules[0].enabled = false; },
    w => { w.rules[0].title_contains = 'changed'; },
  ]) {
    const different = structuredClone(stored);
    mutate(different);
    assert.equal(classificationRecovery(base, draft, different).kind, 'classification');
  }
  const ordered = structuredClone(stored);
  ordered.rules.push({ ...ordered.rules[0], id: 'rule-b' });
  const reversed = structuredClone(ordered);
  reversed.rules.reverse();
  assert.equal(classificationRecovery(base, ordered, reversed, 10).kind, 'classification');
  const changed=structuredClone(remote);changed.categories[0].color='#abcdef';
  assert.equal(classificationRecovery(base,draft,changed).kind,'classification','remote classification changes require a separate explicit choice');
  const ruleChange=structuredClone(remote);ruleChange.rules[0].enabled=false;
  assert.equal(classificationRecovery(base,draft,ruleChange).kind,'classification');
  assert.equal(classificationRecovery(base,draft,base).kind,'used','same-revision409 is distinct from optimistic conflict');
  assert.equal(classificationRecovery(base,draft,remote,11).kind,'used','a rebased write may separately hit used-category protection');
  const reordered=structuredClone(remote);reordered.categories=[{role:'focus',color:'#123456',name:'Work',id:'work'}];
  assert.equal(classificationRecovery(base,draft,reordered).kind,'other','object key order must not create a false classification conflict');
  console.log('Classification conflict recovery preserves drafts, remote goals, revision and independent snapshots');
}


const { timelineGroups } = require('../server/web/app.js');
const dense = Array.from({length:1000},(_,id)=>({id,start_ms:id*1000,end_ms:(id+1)*1000}));
const denseCopy = JSON.stringify(dense);
const groups = timelineGroups(dense, 1350000, 4);
assert.equal(groups.length,1);
assert.equal(groups[0].collapsed,true);
assert.equal(groups[0].placed.length,1000);
assert.equal(groups[0].start,0);
assert.equal(groups[0].end,1000000);
assert.equal(JSON.stringify(dense),denseCopy);
const mixed = timelineGroups([...dense,{id:'later',start_ms:4000000,end_ms:4100000}],1350000,4);
assert.deepEqual(mixed.map(g=>[g.collapsed,g.placed.length]),[[true,1000],[false,1]]);
assert.equal(new Set(mixed.flatMap(g=>g.placed.map(p=>p.card.id))).size,1001);
assert.equal(timelineGroups([{id:1,start_ms:0,end_ms:100},{id:2,start_ms:10,end_ms:20}],0,4)[0].collapsed,false);
assert.deepEqual(timelineGroups([],0,4),[]);
// Short cards can collide on the rendered hourly axis even when their times do not.
const shortCards = [0, 60_000, 240_000].map((start_ms, id) => ({ id, start_ms, end_ms: start_ms + 10_000 }));
const [visual] = timelineGroups(shortCards, 48, 3, at => at * 96 / 3_600_000);
assert.equal(visual.collapsed, false);
assert.deepEqual(visual.placed.map(p => p.lane), [0, 1, 2]);
assert.deepEqual(visual.placed.map(p => p.card), shortCards);
assert.equal(visual.end, 250_000);
assert.equal(visual.bottom, 54.4);
console.log('Dense display groups preserve every record, true bounds and ordinary overlaps');

const { duration } = require('../server/web/app.js');
assert.equal(duration(0),'0 分');
assert.equal(duration(-1000),'0 分');
assert.equal(duration(1),'不到 1 分');
assert.equal(duration(29999),'不到 1 分');
assert.equal(duration(30000),'不到 1 分');
assert.equal(duration(59999),'不到 1 分');
assert.equal(duration(60000),'1 分');
assert.equal(duration(89999),'1 分');
assert.equal(duration(90000),'2 分');
assert.equal(duration(3600000),'1 小時');
assert.equal(duration(3660000),'1 小時 1 分');
console.log('Positive brief durations stay distinct from zero; minute/hour rounding retained');

const { exportSnapshot } = require('../server/web/app.js');
const exportDays = [{date:'2026-11-10',cards:[{id:'synthetic-card'}],truncated:false}];
const exportReviews = [{id:'synthetic-review'}];
const beforeExport = JSON.stringify([exportDays,exportReviews]);
for (const [cardLimit,reviewLimit] of [[false,false],[true,false],[false,true],[true,true]]) {
  const days = exportDays.map(d=>({...d,truncated:cardLimit}));
  const snapshot = exportSnapshot(days,exportReviews,reviewLimit);
  assert.equal(snapshot.version,1);
  assert.equal(snapshot.truncated,cardLimit||reviewLimit);
  assert.equal(snapshot.reviews_truncated,reviewLimit);
  assert.deepEqual(snapshot.days,days);
  assert.deepEqual(snapshot.reviews,exportReviews);
}
assert.equal(JSON.stringify([exportDays,exportReviews]),beforeExport);
assert.equal(exportSnapshot(exportDays,exportReviews).reviews_truncated,false);
console.log('Journal exports retain activity/review completeness without changing data');

// Bounded search keeps reading sparse pages, resumes from its cursor and stops at its budget.
{
  const { searchActivities } = require('../server/web/app.js');
  const pages = (all, per) => {
    const seen = [];
    const fetchPage = async (path) => {
      const q = new URL(path, 'https://journal.invalid').searchParams;
      seen.push(Object.fromEntries(q));
      const start = q.has('after_id') ? Number(q.get('after_id').slice(1)) + 1 : 0;
      assert.equal(q.has('after_id'), q.has('epoch'), 'cursor always carries its epoch');
      const rows = all.slice(start, start + per);
      const end = start + rows.length;
      return {
        cards: rows.filter((r) => r.match).map((r) => ({ id: r.id })),
        scanned: rows.length,
        journal_epoch: 3,
        next_cursor: end < all.length ? { after_start_ms: end, after_id: 'r' + (end - 1) } : null,
      };
    };
    return { fetchPage, seen };
  };
  const rows = Array.from({ length: 10 }, (_, i) => ({ id: 'r' + i, match: i === 1 || i === 8 }));
  (async () => {
    let { fetchPage, seen } = pages(rows, 3);
    let r = await searchActivities(fetchPage, { q: 'report', category: 'work', fromMs: 1, toMs: 2 });
    assert.deepEqual(r.cards.map((c) => c.id), ['r1', 'r8']);
    assert.equal(r.done, true); assert.equal(r.scanned, 10); assert.equal(seen.length, 4);
    assert.equal(seen[0].q, 'report'); assert.equal(seen[0].category, 'work');
    assert.ok(!('after_id' in seen[0]));
    ({ fetchPage, seen } = pages(rows, 3));
    r = await searchActivities(fetchPage, { q: 'x', fromMs: 1, toMs: 2, maxRequests: 2 });
    assert.deepEqual(r.cards.map((c) => c.id), ['r1']);
    assert.equal(r.done, false, 'request budget stops before the end without claiming no results');
    assert.deepEqual(r.cursor, { after_start_ms: 6, after_id: 'r5', epoch: 3 });
    const rest = await searchActivities(fetchPage, { q: 'x', fromMs: 1, toMs: 2, cursor: r.cursor });
    assert.deepEqual(rest.cards.map((c) => c.id), ['r8']);
    assert.equal(seen[2].after_id, 'r5'); assert.equal(seen[2].epoch, '3');
    ({ fetchPage, seen } = pages(rows, 10));
    r = await searchActivities(fetchPage, { q: 'x', fromMs: 1, toMs: 2, want: 1 });
    assert.equal(seen[0].limit, '1');
    console.log('Web bounded search pagination checks passed');
  })().catch((e) => { console.error(e); process.exit(1); });
}

// The timeline status line shows one state, in priority order, from server facts.
{
  const { captureStatus } = require('../server/web/app.js');
  const now = 10 * 86400000;
  const phone = (extra = {}) => ({ scope: 'journal', expires_ms: now + 1, last_authenticated_ms: now - 60000, ...extra });
  const on = { enabled: true, auto_summarize: true };
  const kind = (input) => captureStatus({ now, ai: on, pending: 0, paused: false, devices: [phone()], ...input }).kind;
  assert.equal(kind({}), 'ok');
  assert.match(captureStatus({ now, ai: on, paused: false, devices: [phone()] }).text, /^裝置上次連線 /);
  assert.equal(kind({ paused: null }), 'unknown');
  assert.equal(kind({ devices: null }), 'unknown');
  assert.equal(kind({ paused: true, devices: [] }), 'paused', 'pause wins over everything');
  assert.equal(kind({ devices: [] }), 'not-started');
  assert.equal(kind({ devices: [phone({ scope: 'collector' })] }), 'not-started', 'collector keys are not phones');
  assert.equal(kind({ devices: [phone({ expires_ms: now - 1 })] }), 'expired');
  assert.equal(captureStatus({ now, ai: on, devices: [phone({ expires_ms: now })] }).text, '金鑰失效，請重新連線');
  assert.equal(kind({ devices: [phone({ last_authenticated_ms: null })] }), 'not-started', 'issued but never connected');
  assert.equal(kind({ devices: [phone({ last_authenticated_ms: now - 2 * 86400000 })] }), 'stale');
  assert.equal(kind({ devices: [phone({ last_authenticated_ms: undefined })].map(({ last_authenticated_ms, ...d }) => d) }), 'ok', 'older servers without last-seen are not warned about');
  assert.equal(kind({ ai: { enabled: false } }), 'no-ai');
  assert.equal(captureStatus({ now, ai: { enabled: false }, devices: [phone()] }).target, 'ai');
  assert.equal(kind({ ai: { enabled: true, auto_summarize: false } }), 'ai-off');
  const busy = captureStatus({ now, ai: on, devices: [phone()], pending: 3 });
  assert.equal(busy.kind, 'processing'); assert.equal(busy.text, 'AI 整理中（3 張）');
  // No successful read means no claim about recording or recent contact.
  assert.equal(captureStatus({ now, paused: null, devices: null, ai: on }).kind, 'unknown');
  assert.equal(captureStatus({ now, paused: null, devices: null, ai: null }).kind, 'unknown');
  console.log('Status line chooses one state: paused, keys, phone contact, AI, then pending cards');
}

// AI presets fill in the endpoint and protocol; only 自訂 takes a typed endpoint.
{
  const { providerSettings, presetFor, aiLabel, AI_PROVIDERS } = require('../server/web/app.js');
  assert.deepEqual(AI_PROVIDERS.map(p => p.id), ['openai', 'anthropic', 'gemini', 'openrouter', 'deepseek', 'custom']);
  const cases = [
    ['openai', 'gpt-x', 'openai', 'https://api.openai.com/v1/chat/completions'],
    ['anthropic', 'claude-x', 'anthropic', 'https://api.anthropic.com/v1/messages'],
    ['gemini', 'gemini-2.5-flash', 'gemini', 'https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent'],
    ['openrouter', 'vendor/model', 'openai', 'https://openrouter.ai/api/v1/chat/completions'],
    ['deepseek', 'deepseek-chat', 'openai', 'https://api.deepseek.com/chat/completions'],
  ];
  for (const [id, model, protocol, endpoint] of cases) {
    const settings = providerSettings(id, `  ${model} `, 'https://ignored.example/v1');
    assert.equal(settings.protocol, protocol, id);
    assert.equal(settings.endpoint, endpoint, id);
    assert.equal(settings.model, model, 'model is trimmed');
    assert.equal(presetFor(settings), id, 'saved settings map back to their provider');
  }
  assert.equal(providerSettings('openai', 'm').response_format, 'json_schema');
  assert.equal(providerSettings('deepseek', 'm').response_format, 'json_object');
  const custom = providerSettings('custom', 'llama3.2-vision', ' http://127.0.0.1:11434/v1/chat/completions ');
  assert.deepEqual([custom.protocol, custom.endpoint], ['openai', 'http://127.0.0.1:11434/v1/chat/completions']);
  assert.equal(presetFor(custom), 'custom');
  assert.equal(providerSettings('custom', 'm', 'http://[::1]:8080/v1/chat/completions').endpoint, 'http://[::1]:8080/v1/chat/completions');
  assert.equal(providerSettings('custom', 'm', 'https://llm.example/v1/chat/completions').endpoint, 'https://llm.example/v1/chat/completions');
  // Private-network http is allowed (same rule as the server); public http is not.
  assert.equal(providerSettings('custom', 'm', 'http://localhost:11434/v1').endpoint, 'http://localhost:11434/v1');
  assert.equal(providerSettings('custom', 'm', 'http://192.168.1.2:8317/v1').endpoint, 'http://192.168.1.2:8317/v1');
  assert.equal(providerSettings('custom', 'm', 'http://cliproxy:8317/v1').endpoint, 'http://cliproxy:8317/v1');
  assert.throws(() => providerSettings('custom', 'm', 'http://llm.example.com/v1'), /HTTPS/);
  assert.throws(() => providerSettings('custom', 'm', 'http://8.8.8.8/v1'), /HTTPS/);
  assert.throws(() => providerSettings('custom', 'm', 'https://user:pw@llm.example/v1'), /帳號或密碼/);
  assert.throws(() => providerSettings('custom', 'm', 'not a url'), /完整/);
  assert.throws(() => providerSettings('gemini', 'gemini/../x'), /Gemini/);
  assert.throws(() => providerSettings('openai', '   '), /模型/);
  assert.throws(() => providerSettings('nope', 'm'), /提供者/);
  assert.equal(presetFor({ protocol: 'anthropic', endpoint: 'https://proxy.example/v1/messages', model: 'm' }), null, 'unknown native endpoints are not relabelled');
  assert.equal(presetFor({ protocol: 'gemini', endpoint: cases[2][3], model: 'other' }), null, 'Gemini endpoint must match its model');
  assert.equal(presetFor({}), null);
  assert.equal(aiLabel({ protocol: 'anthropic', endpoint: cases[1][3], model: 'claude-x' }), 'Anthropic · claude-x');
  assert.equal(aiLabel({ protocol: 'openai', endpoint: 'https://llm.example/v1/chat/completions', model: 'm' }), '自訂 · m');
  console.log('AI provider presets map to fixed endpoints/protocols and back; custom endpoints are validated');
}

// Package names become readable app names; app-only card titles fall back to them.
{
  const { appName, cardTitle } = require('../server/web/app.js');
  assert.equal(appName('com.google.android.youtube'), 'YouTube');
  assert.equal(appName('com.example.notes'), 'Notes');
  assert.equal(appName('org.example.app'), 'Example');
  assert.equal(appName(''), '未知的 app');
  assert.equal(cardTitle({ app: 'com.example.notes', title: 'com.example.notes' }), 'Notes');
  assert.equal(cardTitle({ app: 'com.example.notes', title: '' }), 'Notes');
  assert.equal(cardTitle({ app: 'com.example.notes', title: '寫週報' }), '寫週報');
  console.log('App display names and app-only title fallback');
}

// Cross-platform consistency (UX round 1): zh-TW dates, compact units, exception-only labels, true-overlap columns.
{
  const { shortDate, weekRange, cardLength, cardTimes, cardBadges, layoutLanes, captureStatus } = require('../server/web/app.js');
  assert.equal(shortDate('2026-11-16'), '11月16日（週一）');
  assert.equal(shortDate('2026-11-16', false), '11月16日');
  assert.equal(weekRange('2026-11-16', '2026-11-22'), '11月16日 – 22日');
  assert.equal(weekRange('2026-11-30', '2026-12-06'), '11月30日 – 12月6日');
  const at = new Date('2026-11-16T01:26:00').getTime();
  assert.equal(cardLength({ start_ms: at, end_ms: at }), '不到 1 分');
  assert.equal(cardTimes({ start_ms: at, end_ms: at }), '01:26');
  const boundary = fullDayBounds('2026-12-09')[0];
  assert.equal(cardTimes({ start_ms: boundary, end_ms: boundary + 300000, stored_start_ms: boundary - 300000 }), '接續前一天 · 04:00–04:05');
  assert.equal(cardTimes({ start_ms: boundary + 3600000, end_ms: boundary + 3900000, stored_start_ms: boundary + 3500000 }), '05:00–05:05', 'rolling-search clipping is not a previous journal day');
  assert.equal(cardLength({ start_ms: at, end_ms: at + 56 * 60000 }), '56 分');
  assert.equal(cardLength({ start_ms: at, end_ms: at + 64 * 60000 }), '1 小時 4 分');
  const gapped = {
    start_ms: at, end_ms: at + 190_000, source: 'ai',
    capture_gaps: [{ start_ms: at + 10_000, end_ms: at + 180_000 }],
  };
  assert.equal(cardLength(gapped), '已擷取 20 秒');
  assert.deepEqual(cardBadges(gapped, false), ['AI 整理']);
  assert.equal(captureStatus({ now: at, contextPending: true }).kind, 'processing');
  assert.deepEqual(cardBadges({ source: 'ai' }), [], 'normal AI cards carry no label');
  // Compact rows show one exception; AI 整理中 never appears with 只有 app.
  assert.deepEqual(cardBadges({ source: 'app_only', pending_context: true, protected_screen: true }), ['AI 整理中']);
  assert.deepEqual(cardBadges({ source: 'app_only', pending_context: true }, false), ['AI 整理中']);
  assert.deepEqual(cardBadges({ source: 'app_only' }), ['只有應用程式']);
  assert.deepEqual(cardBadges({ source: 'user', protected_screen: true }, false), ['受保護畫面（無截圖）', '你改過']);
  // 08:10–08:28 and 08:32 do not overlap, so they share one column.
  const t = (h, m) => new Date(`2026-11-16T${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:00`).getTime();
  const placed = layoutLanes([{ start_ms: t(8, 10), end_ms: t(8, 28) }, { start_ms: t(8, 32), end_ms: t(8, 40) }], 60000);
  assert.ok(placed.every(p => p.lanes === 1), 'adjacent activities must not split into columns');
  assert.equal(layoutLanes([{ start_ms: t(8, 10), end_ms: t(8, 30) }, { start_ms: t(8, 20), end_ms: t(8, 40) }], 60000)[0].lanes, 2);
  assert.equal(captureStatus({ now: 1, ai: { enabled: false }, devices: null }).text, 'AI 未設定，只顯示 app 名稱');
  assert.equal(captureStatus({ now: 1, ai: { enabled: true, auto_summarize: false }, devices: null }).text, 'AI 自動整理已關閉');
  console.log('zh-TW dates, compact units, exception-only labels and true-overlap columns');
}

// Round 2: collapsed empty hours, private networks, model lists, storage and review rules.
{
  const m = require('../server/web/app.js');
  const H = 3600000, bounds = Array.from({ length: 25 }, (_, i) => i * H); // 04:00 = 0 … next 04:00 = 24h
  const card = (from, to) => ({ start_ms: from * H, end_ms: to * H });
  // Cards 5–6h and 12–13h (09:00 and 16:00): 0–5 empty (gap), 6–12 empty (gap), 13–24 empty (gap).
  let axis = m.timeAxis(bounds, [card(5, 6), card(12, 13)]);
  assert.deepEqual(axis.segments.map(s => [s.kind, s.from / H, s.to / H]), [['gap', 0, 5], ['time', 5, 6], ['gap', 6, 12], ['time', 12, 13], ['gap', 13, 24]]);
  assert.equal(axis.height, 3 * 18 + 2 * 96);
  assert.equal(axis.y(5.5 * H), 18 + 48, 'times map inside their hour');
  assert.ok(axis.y(12 * H) > axis.y(6 * H), 'later times stay below earlier ones');
  // Every empty hour collapses consistently (even a single one); zero-length cards keep their hour; now keeps its hour.
  axis = m.timeAxis(bounds, [card(5, 6), card(7, 7), card(9, 10)], { now: 20.5 * H });
  assert.deepEqual(axis.segments.filter(s => s.kind === 'time').map(s => [s.from / H, s.to / H]), [[5, 6], [7, 8], [9, 10], [20, 21]]);
  assert.deepEqual(axis.segments.filter(s => s.kind === 'gap').map(s => [s.from / H, s.to / H]), [[0, 5], [6, 7], [8, 9], [10, 20], [21, 24]]);
  // Adjacent busy hours stay one segment.
  assert.deepEqual(m.timeAxis(bounds, [card(5, 6), card(6, 7)]).segments.filter(s => s.kind === 'time').map(s => [s.from / H, s.to / H]), [[5, 7]]);
  assert.equal(m.timeAxis(bounds, []).segments.length, 1, 'an empty day collapses to one gap');
  assert.deepEqual(m.timeAxis(bounds, [card(0, 24)]).segments.map(s => s.kind), ['time']);
  // Networks: same private-host rule as the server.
  for (const h of ['127.0.0.1', 'localhost', '10.1.2.3', '172.16.0.1', '172.31.255.1', '192.168.0.5', '100.64.0.1', '100.127.1.1', '[::1]', '[fd12::1]', '[fe80::1]', 'nas', 'pi.local', 'box.lan', 'svc.internal', 'home.home.arpa'])
    assert.equal(m.isPrivateHost(h), true, h);
  for (const h of ['8.8.8.8', '172.32.0.1', '100.128.0.1', '192.169.1.1', 'example.com', '[2001:db8::1]', '999.1.1.1'])
    assert.equal(m.isPrivateHost(h), false, h);
  // Loopback over http shows both the loopback hint and the no-HTTPS warning.
  assert.deepEqual(m.originHints({ hostname: '127.0.0.1', protocol: 'http:' }), ['這是本機位址；手機請用 VPN／區網位址', '這個連線沒有 HTTPS，資料保護依賴你的 VPN／私人網路']);
  assert.deepEqual(m.originHints({ hostname: '100.80.1.2', protocol: 'http:' }), ['這個連線沒有 HTTPS，資料保護依賴你的 VPN／私人網路']);
  assert.deepEqual(m.originHints({ hostname: 'localhost', protocol: 'https:' }), ['這是本機位址；手機請用 VPN／區網位址']);
  assert.deepEqual(m.originHints({ hostname: 'journal.example', protocol: 'https:' }), []);
  // Proxy base URL display and the models request/response.
  assert.equal(m.proxyBase('http://127.0.0.1:8317/v1/chat/completions'), 'http://127.0.0.1:8317/v1');
  assert.equal(m.proxyBase('https://openrouter.ai/api/v1'), 'https://openrouter.ai/api/v1');
  assert.deepEqual(m.modelsRequest('custom', '', 'http://127.0.0.1:8317/v1', ''), { protocol: 'openai', endpoint: 'http://127.0.0.1:8317/v1' });
  assert.deepEqual(m.modelsRequest('anthropic', 'x', '', 'k'), { protocol: 'anthropic', endpoint: 'https://api.anthropic.com/v1/messages', api_key: 'k' });
  assert.equal(m.modelsRequest('gemini', '', '', '').endpoint, 'https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent', 'Gemini lists via a valid model path');
  assert.equal(m.modelsRequest('gemini', 'gemini-pro', '', '').endpoint.includes('/models/gemini-pro:'), true);
  assert.throws(() => m.modelsRequest('custom', 'm', 'http://public.example.com/v1', ''), /HTTPS/);
  assert.deepEqual(m.parseModels({ models: ['models/gemini-2.5-flash', 'gpt-x', 'gpt-x', '', 7, ' claude '] }), ['gemini-2.5-flash', 'gpt-x', 'claude']);
  assert.deepEqual(m.parseModels({}), []);
  assert.equal(m.parseModels({ models: Array.from({ length: 400 }, (_, i) => 'm' + i) }).length, 300);
  // Storage, week values, topics, examples and app-only summaries.
  assert.equal(m.gib(0), '0 MB');
  assert.equal(m.gib(512 * 1024 ** 2), '512 MB');
  assert.equal(m.gib(3.24 * 1024 ** 3), '3.2 GB');
  assert.equal(m.weekHours(4.1 * H), '4.1 時');
  assert.equal(m.weekHours(0), '0.0 時');
  assert.equal(m.topicsVisible({ keyword_mode: 'local', title_keywords: [['a', 1]] }), false);
  assert.equal(m.topicsVisible({ keyword_mode: 'model', title_keywords: [['a', 1]] }), true);
  assert.equal(m.topicsVisible({ keyword_mode: 'mixed', title_keywords: [] }), false);
  assert.deepEqual(m.askExamples('day'), ['今天花最多時間在哪？', '今天學了什麼？', '有哪些分心的時段？']);
  assert.deepEqual(m.askExamples('week'), ['這週花最多時間在哪？', '這週學了什麼？', '這週有哪些分心的時段？']);
  assert.equal(m.cardSummary({ source: 'app_only', summary: '' }), '只知道使用了這個應用程式');
  assert.equal(m.cardSummary({ source: 'ai', summary: '寫報告' }), '寫報告');
  console.log('Collapsed empty hours, private-network hosts, model lists, storage units and review rules');
}

// Round 3: zero-length ranges, recording status, storage, week average and copy.
{
  const m = require('../server/web/app.js');
  const at = new Date('2026-11-17T01:26:10').getTime();
  assert.equal(m.cardTimes({ start_ms: at, end_ms: at + 20000 }), '01:26', 'same-minute ranges show only the start');
  assert.equal(m.cardLength({ start_ms: at, end_ms: at + 20000 }), '不到 1 分');
  const now = new Date('2026-11-17T03:30:00').getTime();
  const phone = last => ({ scope: 'journal', expires_ms: now + 1, last_authenticated_ms: last });
  assert.equal(m.recordState(null, []), '暫時讀不到記錄狀態');
  assert.equal(m.recordState({ paused: true }, [phone(now)]), '已暫停：伺服器不接受新的記錄');
  assert.equal(m.recordState({ paused: false }, []), '還沒有連接手機');
  assert.equal(m.recordState({ paused: false }, [phone(now)]), '', 'never 記錄中 from last-seen alone; the device row says it');
  assert.equal(m.deviceStatus(phone(null), now), '還沒連線過');
  assert.equal(m.deviceStatus(phone(new Date('2026-11-17T03:17:00').getTime()), now), '最後連線 11/17 03:17');
  assert.equal(m.deviceStatus(phone(new Date('2026-11-15T03:17:00').getTime()), now), '超過一天沒有連線（最後 11/15 03:17）');
  assert.equal(m.storageLine({ used_bytes: 0, limit_bytes: 10 * 1024 ** 3 }), '已用 0 MB / 10.0 GB');
  assert.equal(m.weekAverage(3 * 3600000, 2), '平均每天 1 小時 30 分（已過 2 天）');
  assert.equal(m.askDisclosure('api.example.com'), '會把問題和這段時間的活動卡送到 api.example.com（不含截圖）。');
  assert.equal(m.badgeClass('AI 整理中'), 'badge pending');
  assert.equal(m.badgeClass('受保護畫面'), 'badge protected');
  assert.equal(m.badgeClass('只有應用程式'), 'badge');
  console.log('Same-minute ranges, recording status from last contact, storage, week average and copy');
}

// Round 4: empty stretches split at the calendar midnight; pending cards have a summary placeholder.
{
  const m = require('../server/web/app.js');
  const H = 3600000, bounds = Array.from({ length: 25 }, (_, i) => i * H);
  const axis = m.timeAxis(bounds, [{ start_ms: 5 * H, end_ms: 6 * H }], { splitAt: [20 * H] });
  assert.deepEqual(axis.segments.filter(s => s.kind === 'gap').map(s => [s.from / H, s.to / H]), [[0, 5], [6, 20], [20, 24]], '隔天凌晨 sits between two gaps');
  assert.equal(axis.y(20 * H), axis.segments.find(s => s.from === 20 * H).top);
  assert.equal(m.cardSummary({ source: 'app_only', pending_context: true, summary: '' }), '正在整理這段活動…');
  assert.equal(m.cardSummary({ source: 'ai', pending_context: true, summary: '寫週報' }), '寫週報');
  console.log('Gaps split at midnight; pending summary placeholder');
}

// Round 5: app-only collapsing, AI summary wording, and no ASCII "..." in user-facing strings.
{
  const m = require('../server/web/app.js');
  const M = 60000;
  const card = (id, app, start, end, extra = {}) => ({ id, app, start_ms: start * M, end_ms: end * M, source: 'app_only', category: 'work', ...extra });
  const cards = [card('a', 'x', 0, 0), card('b', 'x', 3, 3), card('c', 'x', 7, 8), card('d', 'y', 9, 10), card('e', 'x', 11, 12), card('f', 'x', 30, 31)];
  const before = JSON.stringify(cards);
  const out = m.collapseAppOnly(cards);
  assert.equal(JSON.stringify(cards), before, 'collapsing never mutates the journal');
  assert.deepEqual(out.map(c => c.members ? c.members.map(x => x.id).join('+') : c.id), ['a+b+c', 'd', 'e', 'f'], 'only consecutive same-app cards ≤ 5 min apart join');
  assert.equal(m.cardLength(out[0]), '3 次 · 1 分');
  assert.equal(m.cardLength(m.collapseAppOnly([card('a', 'x', 0, 0), card('b', 'x', 1, 1)])[0]), '2 次 · 不到 1 分');
  assert.equal(out[0].start_ms, 0); assert.equal(out[0].end_ms, 8 * M);
  assert.equal(m.collapseAppOnly([card('a', 'x', 0, 1), card('b', 'x', 2, 3, { source: 'ai' })]).length, 2, 'AI cards never collapse');
  assert.equal(m.collapseAppOnly([card('a', 'x', 0, 1), card('b', 'x', 2, 3, { pending_context: true })]).length, 2, 'pending cards never collapse');
  assert.equal(m.aiSummary('claude-haiku-4-5', true, false), 'claude-haiku-4-5 · 自動整理開啟 · 每日回顧關閉');
  assert.equal(m.providerName({ protocol: 'anthropic', endpoint: 'https://api.anthropic.com/v1/messages', model: 'x' }), 'Anthropic');
  // Typography: user-facing strings never contain ASCII "..." (code spreads are not strings).
  const fs = require('node:fs');
  const source = fs.readFileSync(require.resolve('../server/web/app.js'), 'utf8');
  const strings = source.match(/"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|`(?:[^`\\]|\\.)*`/g) || [];
  const offenders = strings.map(s => s.replace(/\$\{[^}]*\}/g, '')).filter(s => s.includes('...'));
  assert.deepEqual(offenders, [], 'use the ellipsis character … in UI text, never ASCII ...');
  console.log('App-only collapsing, AI summary wording and no ASCII ... in UI strings');
}

// The weekly chart uses elapsed time, not the sum of overlapping card lengths.
{
  const { weekActivityRows } = require('../server/web/app.js');
  const start = fullDayBounds('2026-11-16')[0];
  const hour = 3600000;
  const day = {
    date: '2026-11-16', truncated: true,
    cards: [
      { start_ms: start - hour, end_ms: start + hour / 2 },
      { start_ms: start + hour / 4, end_ms: start + hour * 1.25 },
      { start_ms: start + hour * 2, end_ms: start + hour * 2.5 },
    ],
  };
  const rows = weekActivityRows([
    day,
    { date: '2026-11-17', cards: [] },
    { date: '2026-11-18', cards: [] },
  ], '2026-11-17');
  assert.equal(rows[0].total, hour * 1.75);
  assert.deepEqual(rows[0].buckets.slice(0, 4).map(b => b.ms), [hour, hour / 4, hour / 2, 0]);
  assert.equal(rows[0].truncated, true);
  assert.equal(rows[1].future, false);
  assert.equal(rows[2].future, true);
}
console.log('Weekly charts use clipped interval unions and distinguish future days');
{
  const { weekActivityRows } = require('../server/web/app.js');
  const [start] = fullDayBounds('2026-11-16');
  const hour = 3600000;
  const tied = weekActivityRows([{ date: '2026-11-16', cards: [
    { category: 'work', start_ms: start, end_ms: start + hour },
    { category: 'learning', start_ms: start + hour, end_ms: start + 2 * hour },
    { category: 'rest', start_ms: start, end_ms: start },
  ] }], '2026-11-16')[0];
  assert.equal(tied.total, 2 * hour, 'separate equal categories retain an actual tie');
  assert.deepEqual(tied.topCategories, ['work', 'learning'], 'equal categories must not become a single dominant category');
  assert.deepEqual(weekActivityRows([{ date: '2026-11-16', cards: [] }], '2026-11-16')[0].topCategories, []);
  const corrected = weekActivityRows([{ date: '2026-11-16', cards: [
    {id:'raw',category:'work',source:'app_only',start_ms:start,end_ms:start+20*60000},
    {id:'corrected',category:'learning',source:'user',screen_derived:true,start_ms:start,end_ms:start+14*60000},
  ] }], '2026-11-16')[0];
  assert.equal(corrected.total, 20*60000);
  assert.deepEqual(corrected.topCategories, ['learning'], 'user correction owns its overlapping instants, matching Android/API');
}
console.log('Week leading categories retain ties and ignore zero-duration attribution');

// Round 6: shared reading model helpers (docs/ux/timeline-review/round6/DESIGN.md).
{
  const m = require('../server/web/app.js');
  const H = 3600000, M = 60000, bounds = Array.from({ length: 25 }, (_, i) => i * H);
  // Any unrecorded stretch ≥ 1 h collapses wherever it starts or ends (not only whole hours).
  const sparse = m.timeAxis(bounds, [{ start_ms: 4 * H, end_ms: 4 * H + 46 * M }, { start_ms: 23 * H + 55 * M, end_ms: 24 * H }], { splitAt: [20 * H] });
  assert.deepEqual(sparse.segments.map(s => [s.kind, s.from / M, s.to / M]),
    [['gap', 0, 240], ['time', 240, 286], ['gap', 286, 1200], ['gap', 1200, 1435], ['time', 1435, 1440]],
    '04:46–03:55 is one compressed stretch split at midnight; 03:55 is not padded to 03:00');
  assert.equal(sparse.height, 3 * 18 + (46 / 60) * 96 + (5 / 60) * 96);
  // Shorter unrecorded stretches stay on the time scale between their cards.
  const short = m.timeAxis(bounds, [{ start_ms: 5 * H, end_ms: 5 * H + 10 * M }, { start_ms: 5 * H + 50 * M, end_ms: 6 * H }]);
  assert.deepEqual(short.segments.filter(s => s.kind === 'time').map(s => [s.from / M, s.to / M]), [[300, 360]]);
  assert.ok(short.y(5 * H + 30 * M) > short.y(5 * H + 10 * M), 'a 40-minute hole keeps its scale');

  // Week row status wording is exact and shared with Android.
  const name = id => ({ work: '工作', learning: '學習' })[id];
  const row = (extra) => ({ date: '2026-12-08', total: 2 * H + 24 * M, future: false, truncated: false, topCategories: ['work'], ...extra });
  assert.equal(m.weekRowStatus(row(), '2026-12-10', name), '已記錄 2 小時 24 分 · 主要為工作');
  assert.equal(m.weekRowStatus(row({ topCategories: ['work', 'learning'] }), '2026-12-10', name), '已記錄 2 小時 24 分 · 工作、學習 並列最多');
  assert.equal(m.weekRowStatus(row({ truncated: true }), '2026-12-10', name), '部分載入 · 至少 2 小時 24 分');
  assert.equal(m.weekRowStatus(row({ date: '2026-12-10', total: 48 * M }), '2026-12-10', name), '今天 · 累積中 48 分');
  assert.equal(m.weekRowStatus(row({ total: 0, topCategories: [] }), '2026-12-10', name), '沒有收到記錄（不代表沒有活動）');
  assert.equal(m.weekRowStatus(row({ date: '2026-12-10', total: 0 }), '2026-12-10', name), '沒有收到記錄（不代表沒有活動）');
  assert.equal(m.weekRowStatus(row({ truncated: true, total: 0 }), '2026-12-10', name), '部分載入 · 時長未知');
  const [missing] = m.weekActivityRows([{date: '2026-12-09', cards: [], unavailable: true}], '2026-12-10');
  assert.equal(m.weekRowStatus(missing, '2026-12-10', name), '暫時讀不到這天的記錄');
  assert.equal(m.weekRowStatus(row({ date: '2026-12-11', future: true, total: 0 }), '2026-12-10', name), '尚未到來');

  // One status banner, highest priority first.
  assert.deepEqual(m.bannerState({ error: '伺服器沒有回應', offline: true, partial: true, label: '12月10日（週四）' }),
    { kind: 'error', text: '無法載入 12月10日（週四）', reason: '伺服器沒有回應', action: '重試' });
  assert.equal(m.bannerState({ offline: true, partial: true }).action, '重試連線');
  assert.equal(m.bannerState({ partial: true, loading: true }).text, '這天部分載入，統計為下限');
  assert.equal(m.bannerState({ partial: true, scope: '這週' }).text, '這週部分載入，統計為下限');
  assert.equal(m.bannerState({ loading: true, label: '12月10日（週四）' }).text, '正在載入 12月10日（週四）…');
  assert.equal(m.bannerState({ pendingSync: 2 }).text, '2 項修改待同步');
  assert.equal(m.bannerState({}), null);

  // Nearest recorded day uses only already-known data and never looks forward.
  const known = new Map([['2026-12-05', 5], ['2026-12-06', 0], ['2026-12-09', 3], ['2026-12-03', 2]]);
  assert.equal(m.nearestRecordedDay('2026-12-08', known), '2026-12-05');
  assert.equal(m.nearestRecordedDay('2026-12-10', known), '2026-12-09');
  assert.equal(m.nearestRecordedDay('2026-12-05', known), '2026-12-03');
  assert.equal(m.nearestRecordedDay('2026-12-03', known), null, 'unknown → caller offers 看前一天');
  assert.equal(m.nearestRecordedDay('2026-12-08', new Map()), null);

  // Search results group by calendar date; the 04:00 boundary names the timeline day.
  const at = (s) => new Date(s).getTime();
  const late = { id: 'a', start_ms: at('2026-12-09T03:55:00'), end_ms: at('2026-12-09T04:05:00') };
  assert.equal(m.timelineDayOf(late.start_ms), '2026-12-08');
  assert.equal(m.timelineDayOf(at('2026-12-09T04:00:00')), '2026-12-09');
  const groups = m.searchGroups([{ id: 'x', start_ms: at('2026-12-10T09:00:00') }, late, { id: 'y', start_ms: at('2026-12-10T11:00:00') }]);
  assert.deepEqual(groups.map(g => [g.date, g.cards.map(c => c.id)]), [['2026-12-10', ['x', 'y']], ['2026-12-09', ['a']]]);

  // Replay plays on one continuous clock, the same rules as Android's ReplayTimeline.
  const tl = m.replayTimeline(Array.from({ length: 31 }, (_, i) => 1e6 + i * 10000));
  assert.equal(tl.duration, 9500);
  assert.equal(tl.frameAt(999), 0);
  assert.equal(tl.frameAt(1000), 1);
  assert.equal(tl.startOf(12), 4750);
  assert.equal(tl.jumpMs, 1000);
  assert.equal(tl.holdAt(30), 250);
  assert.deepEqual([0, 1, 2, 3, 4, 5].map(tl.holdAt), [1000, 750, 550, 400, 300, 250]);
  const captures = Array.from({ length: 24 }, (_, i) => i * 50000);
  const garden = m.replayTimeline(captures);
  assert.equal(garden.duration, 24000);
  const jumpSeconds = position => [-garden.jumpMs, 0, garden.jumpMs].map(delta => captures[garden.frameAt(position + delta)] / 1000);
  assert.deepEqual(jumpSeconds(12000), [350, 600, 850]);
  assert.deepEqual(jumpSeconds(13000), [400, 650, 900]);
  const reading = m.replayTimeline(captures, true);
  assert.equal(reading.duration, 48000);
  assert.equal(reading.frameAt(23999), 11);
  assert.equal(reading.frameAt(24000), 12);
  const empty = { start_ms: 1000, end_ms: 2000, has_replay: false };
  assert.equal(m.replayAvailable(empty, 5000), false);
  assert.equal(m.pastDayReplayNote([empty], 5000), false);
  assert.equal(m.replayAvailable(m.replayPeriods([empty, {start_ms: 2000, end_ms: 3000, has_replay: true}])[0], 5000), true);
  assert.equal(tl.stallMs(1, 1), 750);
  assert.equal(tl.stallMs(5, 1), 250);
  assert.equal(tl.stallMs(5, 4), 250);
  assert.equal(tl.stallMs(5, .5), 500);
  assert.equal(reading.stallMs(0, 1), 900);
  assert.equal(m.replayTimeline(Array.from({ length: 60 }, (_, i) => i * 10000)).jumpMs, 5000);
  const picture = { app: "org.example.notes", at_ms: 1500 };
  const note = { ...empty, app: picture.app, title: "花園筆記", summary: "播種工作" };
  assert.equal(m.replayActivityDescription(note, picture), "活動說明，花園筆記，播種工作");
  assert.equal(m.replayActivityDescription({ members: [note, { ...note, app: "other" }] }, picture), "活動說明，花園筆記，播種工作");
  assert.equal(m.replayActivityDescription({ members: [note, note] }, picture), "");
  assert.equal(m.replayActivityDescription({ ...note, source: "app_only" }, picture), "");
  assert.equal(m.replayActivityDescription({ ...note, capture_gaps: [{ start_ms: 1500, end_ms: 1800 }] }, picture), "");
  assert.equal(m.replayActivityDescription({ ...note, app: "other" }, picture), "");
  const recording = { id: "original", start_ms: 0, end_ms: 2700000, replay_linked: true, replay_parts: [0, 1] };
  const parts = m.replayParts(recording, 2700001);
  assert.deepEqual(parts.map(c => [c.start_ms, c.end_ms]), [[0, 1350000], [1350000, 2700000]]);
  assert.ok(parts.every(c => c.replay_linked && c.id === recording.id));
  assert.equal(m.replayParts({ ...recording, replay_parts: [1] }, 2700001).length, 1);
  assert.notEqual(m.replayBookmarkKey(recording), m.replayBookmarkKey(parts[0]));
  const longer = m.replayParts({ ...recording, end_ms: 2760000 }, 2760001);
  assert.equal(longer[1].start_ms, 1380000);
  assert.equal(m.replayBookmarkKey(parts[1]), m.replayBookmarkKey(longer[1]));
  assert.notEqual(m.replayBookmarkKey(parts[0]), m.replayBookmarkKey(longer[1]));
  assert.equal(recording.end_ms, 2700000);
  const growing = { id: "same", start_ms: 0, end_ms: 1200000, app: "notes" };
  const extended = { ...growing, end_ms: 1320000 };
  assert.equal(m.replayBookmarkKey(growing), m.replayBookmarkKey(extended));
  for (const changed of [{ id: "other" }, { start_ms: 1 }, { app: "other" }, { replay_linked: true },
    { members: [growing] }, { capture_gaps: [{ start_ms: 10, end_ms: 50 }] }]) {
    assert.notEqual(m.replayBookmarkKey(growing), m.replayBookmarkKey({ ...extended, ...changed }));
  }
  const long = Array.from({ length: 271 }, (_, i) => i * 10000);
  assert.deepEqual(m.replayTimeline(long.slice(0, 181)).chapters, []);
  assert.deepEqual(m.replayTimeline(long).chapters, [0, 135]);
  assert.deepEqual(m.replayTimeline(long, true).chapters, [0, 135]);
  assert.deepEqual(m.replayTimeline([...long, 7200000]).chapters, [0, 135, 271]);
  const dense = Array.from({length: 121}, (_, i) => i * 10000);
  const timesWithGaps = [0, 59999, 119999, 119999, 419999];
  const marked = m.replayTimeline(timesWithGaps);
  assert.deepEqual(marked.gapMarkers, [2, 4]);
  assert.equal(marked.gapCount, 2);
  assert.equal(marked.longestGap, 4);
  assert.equal(marked.startOf(2), 2000);
  assert.equal(m.replayTimeline(timesWithGaps, true).startOf(2), 4000);
  const crowded = m.replayTimeline(Array.from({ length: 101 }, (_, i) => i * 60000 + (i >= 37 ? 5000 : 0)));
  assert.equal(crowded.gapCount, 100);
  assert.equal(crowded.gapMarkers.length, 20);
  assert.equal(crowded.longestGap, 37);
  assert(crowded.gapMarkers.includes(37));
  assert.deepEqual(m.replayTimeline([]).gapMarkers, []);
  assert.deepEqual(m.replayTimeline(dense).captureQuarters, [25, 57, 89]);
  assert.deepEqual(m.replayTimeline(dense, true).captureQuarters, [30, 60, 90]);
  assert.deepEqual(m.replayTimeline([0, 10000, 20000, 300000, 600000, 900000]).captureQuarters, [1, 3, 4]);
  assert.deepEqual(m.replayTimeline([0, 50000]).captureQuarters, []);
  assert.deepEqual(m.replayTimeline([0, 5000, 10000, 15000]).captureQuarters, []);
  const gaps = m.replayTimeline([0, 10000, 20000, 30000, 32000, 1832000, 1842000]);
  assert.deepEqual([0, 1, 2, 3, 4, 5, 6].map(gaps.startOf), [0, 1000, 1750, 2300, 2700, 2875, 3875]);
  assert.equal(gaps.duration, 4125);
  for (let n = 1; n <= 256; n++) {
    const before = m.replayTimeline(long.slice(0, n - 1)), after = m.replayTimeline(long.slice(0, n));
    assert.equal(after.startOf(n - 1), before.duration);
    for (let i = 0; i < n - 1; i++) assert.equal(after.startOf(i), before.startOf(i));
  }
  assert.equal(m.replayTimeline(long.slice(0, 5)).duration, 3000);
  assert.equal(m.replayTimeline(long.slice(0, 13)).duration, 5000);
  const mixed = [0, 1, 2, 3, 10004, 30005, 60006, 500000];
  for (const at of [...mixed, 15005, 45007, 400000]) {
    assert(m.replayTimeline([...mixed, at].sort((a, b) => a - b)).duration >= m.replayTimeline(mixed).duration);
  }
  assert.equal(m.replayTimeline([]).frameAt(0), -1);
  assert.equal(m.replayPlaybackTime(0), '0 秒');
  assert.equal(m.replayPlaybackTime(59999), '59 秒');
  assert.equal(m.replayPlaybackTime(60000), '1分00秒');
  assert.equal(m.replayPlaybackTime(3723000), '1:02:03');
  assert.equal(m.replayClock(31400), '0:31');
  assert.equal(m.replayClock(3723000), '1:02:03');
  assert.equal(m.replaySpoken(65000), '1 分 5 秒');
  assert.equal(m.replaySpoken(8000), '8 秒');
  // Card line 2 parts.
  const continued = { start_ms: at('2026-12-10T04:00:00'), stored_start_ms: at('2026-12-10T03:55:00'), end_ms: at('2026-12-10T04:05:00') };
  assert.equal(m.cardContinued(continued), true);
  assert.equal(m.cardRange(continued), '04:00–04:05');
  assert.equal(m.cardTimes(continued), '接續前一天 · 04:00–04:05');
  console.log('Round 6 axis compression, week wording, banner priority, nearest day, search grouping and replay clock');
}

// Round 6 review fixes: search heading, nearest day from one read, label length, week average, date tokens.
{
  const m = require('../server/web/app.js');
  const H = 3600000;
  // W1: the heading always counts what is loaded and says when more remain.
  assert.equal(m.searchHeading(50, false), '已顯示 50 張，還有更多');
  assert.equal(m.searchHeading(53, true), '找到 53 張活動卡');
  assert.equal(m.searchHeading(0, true), '沒有找到符合的活動');
  assert.equal(m.searchHeading(0, false), '還沒有找到符合的活動');

  // W4: one bounded read over the 7 journal days before an empty day.
  const path = m.nearestLookupPath('2026-12-08', fullDayBounds('2026-12-10')[0]);
  const q = new URL(path, 'http://synthetic.invalid').searchParams;
  assert.equal(new URL(path, 'http://synthetic.invalid').pathname, '/v1/activities');
  assert.equal(Number(q.get('from_ms')), fullDayBounds('2026-12-01')[0]);
  assert.equal(Number(q.get('to_ms')), fullDayBounds('2026-12-08')[0], 'never reads the empty day itself or later');
  assert.ok(Number(q.get('to_ms')) - Number(q.get('from_ms')) <= 30 * 86400000, 'within the existing 30-day bound');
  assert.ok(!q.has('q') && !q.has('after_id'), 'one first page, no keyword');
  assert.equal(m.nearestLookupPath('2020-01-01'), null, 'nothing before the journal start');
  assert.equal(Number(new URL(m.nearestLookupPath('2020-01-03'), 'http://x.invalid').searchParams.get('from_ms')), fullDayBounds('2020-01-01')[0]);
  const at = (date, hour) => fullDayBounds(date)[0] + hour * H; // hours after 04:00
  const cards = [at('2026-12-02', 1), at('2026-12-05', 3), at('2026-12-05', 22)].map(start_ms => ({ start_ms }));
  assert.equal(m.nearestFromActivities('2026-12-08', cards, true), '2026-12-05', 'latest day wins, 02:00 belongs to the journal day before');
  assert.equal(m.nearestFromActivities('2026-12-08', [], true), null, 'none in 7 days → 看前一天');
  assert.equal(m.nearestFromActivities('2026-12-08', cards, false), null, 'a cut-off page leaves later days unknown, never empty');
  assert.equal(m.nearestFromActivities('2026-12-08', [...cards, { start_ms: at('2026-12-07', 2) }], false), '2026-12-07', 'the day just before is certain even when cut off');
  assert.equal(m.nearestFromActivities('2026-12-08', [{ start_ms: at('2026-11-30', 1) }, { start_ms: at('2026-12-08', 1) }], true), null, 'outside the 7-day window and the day itself are ignored');

  // W7: accessible names keep the summary to 60 characters plus 「…」.
  assert.equal(m.clipText('短摘要'), '短摘要');
  const long = '先比較兩份合成清單的品項、數量和交期，再記下待確認的變更。'.repeat(12);
  const clipped = m.clipText(long);
  assert.equal(Array.from(clipped).length, 61); assert.ok(clipped.endsWith('…'));
  assert.equal(m.clipText('𠀀'.repeat(70)), '𠀀'.repeat(60) + '…', 'never splits a surrogate pair');
  const start = new Date('2026-12-09T08:00:00').getTime();
  const label = m.eventLabel({ title: '核對出貨', app: 'com.example.notes', category: 'work', source: 'user', summary: long, start_ms: start, end_ms: start + 12 * 60000 }, () => '工作');
  assert.ok(label.startsWith('核對出貨，08:00–08:12，12 分，Notes，工作，你改過，'), label);
  assert.ok(label.length < 120 && label.endsWith('…'), 'full summary stays on the card and in the detail');

  // W9: today is still accumulating and never enters the average.
  const row = (date, total, extra = {}) => ({ date, total, future: false, truncated: false, ...extra });
  const week = [row('2026-12-07', 2 * H), row('2026-12-08', 4 * H), row('2026-12-09', 0), row('2026-12-10', 9 * H, { truncated: true }),
    row('2026-12-11', 1 * H), row('2026-12-12', 0, { future: true }), row('2026-12-13', 0, { future: true })];
  assert.equal(m.weekAverageText(week, '2026-12-11'), '平均（不含今天）：每天記錄 3 小時（納入 2 天；不含未記錄及部分載入的日子）');
  assert.equal(m.weekAverageText(week.slice(0, 5), '2026-12-20'), '平均：每天記錄 2 小時 20 分（納入 3 天；不含未記錄及部分載入的日子）');
  assert.equal(m.weekAverageText([row('2026-12-11', 2 * H)], '2026-12-11'), null, 'today alone has no average');

  // W3: dates and times are whole tokens.
  const tokens = text => m.dateTokens(text).filter(p => p.token).map(p => p.text);
  assert.deepEqual(tokens('12月7日 – 13日'), ['12月7日', '13日']);
  assert.deepEqual(tokens('12月9日（週二）'), ['12月9日', '（週二）']);
  assert.deepEqual(tokens('以現在為準：2026/12/3 18:46 至 2026/12/10 18:46'), ['2026/12/3 18:46', '2026/12/10 18:46']);
  assert.equal(m.dateTokens('無法載入 12月10日（週四）').map(p => p.text).join(''), '無法載入 12月10日（週四）', 'tokens keep every character');

  // W10: the partial banner offers 重新載入.
  assert.equal(m.bannerState({ partial: true }).action, '重新載入');
  assert.equal(m.bannerState({ partial: true, scope: '這週' }).action, '重新載入');
  console.log('Round 6 review: search heading, one-read nearest day, short accessible names, week average without today, date tokens, partial reload');
}

// Compact top row date labels (short, tokenized; the full date stays in the accessible name).
{
  const { compactDate } = require('../server/web/app.js');
  assert.deepEqual(compactDate(['2026-12-10']), ['12/10', '（四）']);
  assert.deepEqual(compactDate(['2026-12-07', '2026-12-13']), ['12/7–13']);
  assert.deepEqual(compactDate(['2026-11-30', '2026-12-06']), ['11/30–12/6']);
  console.log('Compact row short dates for days and weeks');
}

// Round 7 review fixes: tie wording, newest-first search, past-day replay note, replay scroll, position tokens.
{
  const m = require('../server/web/app.js');
  const H = 3600000;
  const name = id => ({ work: '工作', learning: '學習', rest: '休息', social: '溝通' })[id];
  // Shared tie rule (both platforms).
  assert.equal(m.weekTopText([], name), null);
  assert.equal(m.weekTopText(['work'], name), '主要為工作');
  assert.equal(m.weekTopText(['work', 'learning'], name), '工作、學習 並列最多');
  assert.equal(m.weekTopText(['work', 'learning', 'rest'], name), '3 類時間相同');
  assert.equal(m.weekTopText(['work', 'learning', 'rest', 'social'], name), '4 類時間相同');
  const row = { date: '2026-12-07', total: 96 * 60000, future: false, truncated: false, topCategories: ['work', 'learning', 'rest', 'social'] };
  assert.equal(m.weekRowStatus(row, '2026-12-10', name), '已記錄 1 小時 36 分 · 4 類時間相同');
  assert.equal(m.weekRowStatus({ ...row, topCategories: [] }, '2026-12-10', name), '已記錄 1 小時 36 分');

  // Search results newest first: date groups descending and newest first within a group.
  const at = (s) => new Date(s).getTime();
  const loaded = [
    { id: 'a', start_ms: at('2026-12-05T09:00:00') }, { id: 'b', start_ms: at('2026-12-05T15:00:00') },
    { id: 'c', start_ms: at('2026-12-09T03:55:00') }, { id: 'd', start_ms: at('2026-12-10T08:00:00') },
    { id: 'e', start_ms: at('2026-12-10T08:00:00') }, { id: 'f', start_ms: at('2026-12-10T11:00:00') },
  ];
  const copy = JSON.stringify(loaded);
  const ordered = m.searchOrder(loaded);
  assert.deepEqual(ordered.map(c => c.id), ['f', 'e', 'd', 'c', 'b', 'a'], 'ties keep reversed API order');
  assert.equal(JSON.stringify(loaded), copy, 'the loaded list (counts, cursor order) is not mutated');
  assert.equal(ordered.length, loaded.length);
  assert.deepEqual(m.searchGroups(ordered).map(g => [g.date, g.cards.map(c => c.id)]),
    [['2026-12-10', ['f', 'e', 'd']], ['2026-12-09', ['c']], ['2026-12-05', ['b', 'a']]]);
  // A later page (newer cards) goes to the top; nothing is lost or duplicated.
  const more = [...loaded, { id: 'g', start_ms: at('2026-12-10T12:00:00') }];
  assert.deepEqual(m.searchOrder(more).map(c => c.id), ['g', 'f', 'e', 'd', 'c', 'b', 'a']);

  // Replay window (24 h) and the past-day note: only when the day has cards and none can replay.
  const now = at('2026-12-10T12:00:00');
  const card = (start, end) => ({ start_ms: at(start), end_ms: at(end) });
  assert.equal(m.replayAvailable(card('2026-12-09T13:00:00', '2026-12-09T13:30:00'), now), true);
  assert.equal(m.replayAvailable(card('2026-12-09T11:00:00', '2026-12-09T11:59:00'), now), false);
  assert.equal(m.replayAvailable(card('2026-12-09T11:50:00', '2026-12-09T12:10:00'), now), true, 'partly inside the window');
  assert.equal(m.pastDayReplayNote([], now), false, 'an empty day has its own page');
  assert.equal(m.pastDayReplayNote([card('2026-12-08T09:00:00', '2026-12-08T10:00:00')], now), true);
  assert.equal(m.pastDayReplayNote([card('2026-12-09T09:00:00', '2026-12-09T10:00:00'), card('2026-12-09T20:00:00', '2026-12-09T21:00:00')], now), false, 'one replayable card → no note');

  // Replay scroll: clear an upper fixed bar, then the whole card/panel or control row.
  const box = (top, bottom) => ({ top, bottom });
  assert.equal(m.replayScroll({ card: box(0, 600), panel: box(60, 600), controls: box(520, 560) }, 80, 760), -20, 'upper fixed bar clears the replay heading');
  assert.equal(m.replayScroll({ card: box(100, 600), panel: box(300, 600), controls: box(520, 560) }, 80, 760), 0);
  assert.equal(m.replayScroll({ card: box(200, 820), panel: box(400, 820), controls: box(700, 760) }, 80, 760), 60, 'whole card fits');
  assert.equal(m.replayScroll({ card: box(100, 900), panel: box(300, 900), controls: box(780, 840) }, 80, 760), 140, 'panel fits: its bottom clears the tab bar');
  assert.equal(m.replayScroll({ card: box(0, 520), panel: box(89.4, 517), controls: box(403, 503) }, 89, 491), 0, 'short screen keeps the header clear when controls use the bottom margin');
  assert.equal(m.replayScroll({ card: box(100, 1500), panel: box(200, 1500), controls: box(900, 1000) }, 80, 760), 240, 'panel too tall: the control row clears');
  assert.equal(m.replayScroll({ card: box(100, 1500), panel: box(200, 1500), controls: box(300, 400) }, 80, 760), 0);

  // Replay position: 第 n / N 張 and HH:MM:SS are whole tokens.
  const tokens = text => m.dateTokens(text).filter(p => p.token).map(p => p.text);
  assert.deepEqual(tokens('11:25:00 · 第 8 / 12 張'), ['11:25:00', '第 8 / 12 張']);
  assert.equal(m.dateTokens('11:25:00 · 第 8 / 12 張').map(p => p.text).join(''), '11:25:00 · 第 8 / 12 張');
  console.log('Round 7 review: tie wording, newest-first search, past-day replay note, replay scroll, position tokens');
}

// Android TimelineMath.displayGroups and the Web list/grid share the same boundaries.
{
  const { replayPeriods } = require('../server/web/app.js');
  const minute = 60_000;
  const visit = (start, end, extra = {}) => ({
    id: `visit-${start}`, start_ms: start * minute, end_ms: end * minute,
    source: 'app_only', app: start % 2 ? 'test.notes' : 'test.mail', ...extra,
  });
  const records = Array.from({length: 88}, (_, i) => visit(i, i + 1)).reverse();
  const before = JSON.stringify(records);
  const periods = replayPeriods(records);
  const tricky = replayPeriods([visit(0, 15), visit(15, 19), visit(19, 31), visit(31, 50)]);
  assert.deepEqual(tricky.map(c => (c.end_ms - c.start_ms) / minute), [15, 16, 19]);
  assert.deepEqual(periods.map(c => c.members.length), [29, 29, 30]);
  assert.ok(periods.every(c => c.screen_derived && !c.sameAppVisits && c.capture_gaps.length === 0));
  assert.deepEqual(periods.flatMap(c => c.members), [...records].reverse());
  assert.equal(JSON.stringify(records), before);
  const gap = (start, end) => ({start_ms: start * minute, end_ms: end * minute});
  const [joined] = replayPeriods([visit(0, 6, {capture_gaps: [gap(2, 5)]}), visit(4, 7), visit(9, 13, {capture_gaps: [gap(12, 13)]})]);
  assert.deepEqual(joined.capture_gaps, [gap(2, 4), gap(7, 9), gap(12, 13)]);
  const apart = [visit(0, 2), visit(17, 18), visit(19, 20, {source: 'user'}), visit(21, 22),
    visit(22, 23, {pending_edit: true}), visit(23, 54), visit(54, 72, {capture_gaps: [gap(55, 70)]})];
  assert.deepEqual(replayPeriods(apart), apart);
  console.log('Cross-app playback periods, preserved visits, edits and gaps passed');
}
