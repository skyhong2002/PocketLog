"use strict";
/* PocketLog private website. Text is always inserted as text; no HTML, Markdown or
   links from journal/model content. The owner key is never written to a URL, to
   browser storage or to a log. */
const inBrowser = typeof document !== "undefined";
const $ = (s) => document.querySelector(s);
const root = inBrowser ? $("#app") : null;
const STALE = Symbol("stale render");
const REPO = "https://github.com/skyhong2002/PocketLog";
const PROMISE = "在 Android 手機記下使用時段，選擇哪些 app 可以記錄畫面，再回到這裡查看時間軸。也可以用自己的 AI 整理活動。";
let prefs,
  ai,
  page = "timeline",
  day = journalDate(),
  // 回顧 shows the selected day or the Monday–Sunday week that contains it.
  reviewMode = "day",
  // null until the owner picks 時間表/清單; then that choice holds for the tab.
  view = null,
  filter = null,
  // Open timeline search: {q, days, category, fromMs, toMs, cards, cursor, scanned, done, error, ran}.
  search = null,
  timelineWatch,
  renderSeq = 0,
  focusKey = null,
  mounted = [],
  refreshOnClose = false,
  savedInDialog = false;
// 問 AI keeps one conversation per selected period. A retry of the same question
// reuses its request ID, so a completed paid answer is never requested twice.
let askState = null, askEpoch = 0, activeAsk = null, refreshAsk = null;
const inspectorMedia = inBrowser ? matchMedia("(min-width: 1100px)") : null;
/* A chronological list is the shared reading default; the hourly table remains selectable. */
function currentView() {
  return view || "list";
}
let timelineInspector = null, inspectedCard = null;
/* The top bar stays sticky only while it is short. When large text or a short
   window makes it taller than a quarter of the viewport, it scrolls away with the
   page instead of covering the content. The phone tab bar's measured height keeps
   every control clear of it (main padding and scroll margins read --nav-clear). */
const STICKY_MAX_SHARE = 0.25;
/* The search screen's form sits right under its bar, so its bar stays sticky only while short. */
const SEARCH_STICKY_MAX_SHARE = 0.15;
function fitChrome(target) {
  if (!target?.isConnected) return;
  if (target.tagName === "NAV") {
    const r = target.getBoundingClientRect();
    const bottomBar = getComputedStyle(target).position === "fixed" && r.top > innerHeight / 2;
    document.documentElement.style.setProperty("--nav-clear", `${bottomBar ? Math.ceil(r.height) : 0}px`);
    return;
  }
  // One row needs room for the date at the reader's text size. CSS alone cannot compare the two.
  const rem = parseFloat(getComputedStyle(document.documentElement).fontSize);
  target.classList.toggle("is-one-row", innerWidth <= 640 && innerWidth >= rem * 22 &&
    target.parentElement.matches(".main-timeline") && !target.matches(".search-top") && !target.querySelector(".back-btn"));
  const height = target.getBoundingClientRect().height;
  const tall = height > innerHeight * (target.classList.contains("search-top") ? SEARCH_STICKY_MAX_SHARE : STICKY_MAX_SHARE);
  target.classList.toggle("is-unstuck", tall);
  target.parentElement.classList.toggle("compact-top", tall && !!target.parentElement.querySelector(".compact-bar"));
  syncCompactBar();
}
/* A tall top bar scrolls away; once it is out of view a compact fixed row
   (‹ short date › and 搜尋活動) keeps date navigation and search reachable from
   mid-page without scrolling, so the reading position survives using them. */
function syncCompactBar() {
  const head = root?.querySelector("main > .top");
  if (!head) return;
  const main = head.parentElement, bar = main.querySelector(".compact-bar");
  // A notice received mid-read lives after the list until the reader returns to the top.
  if (scrollY === 0) {
    const deferred = main.querySelector(".dashboard + .update-notice");
    if (deferred && !deferred.contains(document.activeElement)) deferred.previousElementSibling.before(deferred);
  }
  const compact = main.classList.contains("compact-top") && !!bar;
  const show = compact && head.getBoundingClientRect().bottom < 1;
  if (bar && bar.classList.contains("is-shown") !== show) {
    // Focus inside a row that is going away moves to the same control in the full bar.
    const twin = !show && bar.contains(document.activeElement) ? CHROME_TWINS[document.activeElement.dataset.key] : null;
    bar.classList.toggle("is-shown", show);
    if (twin) root.querySelector(`[data-key="${twin}"]:not(:disabled)`)?.focus({ preventScroll: true });
  }
  const offset = compact ? Math.ceil(bar.getBoundingClientRect().height) : getComputedStyle(head).position === "sticky" ? head.getBoundingClientRect().height + 8 : 0;
  main.style.setProperty("--sticky-top-offset", `${offset}px`);
  document.documentElement.style.setProperty("--sticky-clear", `${offset}px`);
}
/* Compact-row controls and their full top-bar twins. */
const CHROME_TWINS = { "compact-return": "search-return", "compact-prev": "day-prev", "compact-date": "day-date", "compact-next": "day-next", "compact-search": "search-toggle" };
/* After a render, a date/search control keeps focus in whichever row is visible. */
function settleChromeFocus(key) {
  const compactKey = CHROME_TWINS[key] ? key : Object.keys(CHROME_TWINS).find((k) => CHROME_TWINS[k] === key);
  if (!compactKey) return;
  const active = document.activeElement;
  const chrome = active?.dataset?.key && (CHROME_TWINS[active.dataset.key] || Object.values(CHROME_TWINS).includes(active.dataset.key));
  if (!(chrome || active === document.body || active === $("#main"))) return;
  const shown = !!root.querySelector(".compact-bar.is-shown");
  let n = root.querySelector(`[data-key="${shown ? compactKey : CHROME_TWINS[compactKey]}"]`);
  if (!n || n.disabled) n = root.querySelector(`[data-key="${shown ? "compact-date" : "day-date"}"]`);
  if (n && !n.disabled && active !== n)
    n.focus({ preventScroll: true, focusVisible: document.documentElement.dataset.modality === "keyboard" });
}
const stickyHeaderObserver = inBrowser ? new ResizeObserver(entries => {
  for (const { target } of entries) fitChrome(target);
}) : null;
// Reading positions live only in this tab, never in persistent browser storage.
const readingPositions = new Map();
let displayedReadingKey = null;
// Card counts for days this tab already read (date → n); only used to offer the
// nearest recorded day from an empty day without extra requests.
const knownDays = new Map();
// A search result opened in its timeline day can return to the same results.
let searchReturn = null;
// The week row a day was opened from; focused again when 回顧 comes back.
let weekReturnKey = null;
let showWeekDetails = false;
let revealOnLoad = false;
function readingKey() {
  // Search is global (anchored to now), so its results keep one position for every day.
  if (page === "timeline" && search) return JSON.stringify([page, "search"]);
  // A visit from search must never overwrite the timeline position where the query began.
  if (page === "timeline" && searchReturn) return JSON.stringify([page, "result", day, currentView(), filter]);
  return JSON.stringify([page, page === "review" && reviewMode === "week" ? weekDates()[0] : day, page === "review" ? reviewMode : null,
    page === "timeline" ? [currentView(), filter, false] : null]);
}
function rememberReadingPosition() {
  if (!displayedReadingKey) return;
  const viewport = root.querySelector(".timeline-window");
  readingPositions.delete(displayedReadingKey);
  readingPositions.set(displayedReadingKey, { x: scrollX, y: scrollY, top: viewport?.scrollTop, left: viewport?.scrollLeft });
  if (readingPositions.size > 40) readingPositions.delete(readingPositions.keys().next().value);
}
function restoreReadingPosition(key) {
  const position = readingPositions.get(key);
  if (!position) { window.scrollTo(0, 0); return; }
  const viewport = root.querySelector(".timeline-window");
  if (viewport && position.top !== undefined) {
    viewport.scrollTop = position.top; viewport.scrollLeft = position.left;
  }
  window.scrollTo(position.x, position.y);
}
// One write per activity at a time, including a cancelled/reopened editor.
const cardSaves = new Set();
let providerChangePending = false, scheduleChangePending = false, deviceChangePending = false;
let modalEpoch = 0, switchFocus = null;
const titles = {
  timeline: "時間軸",
  review: "回顧",
  settings: "設定",
};
const icons = {
  phone: "M7 2h10a1 1 0 0 1 1 1v18a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1zM11 18h2",
  warning: "M12 3L2 20h20L12 3zM12 9v4m0 3v.1",
  timeline: "M9 6h11M9 12h11M9 18h11M4.5 6h.01M4.5 12h.01M4.5 18h.01",
  review: "M4 6h16v14H4zM4 10.5h16M8 3.5v4M16 3.5v4",
  info: "M12 4.5a7.5 7.5 0 1 0 0 15a7.5 7.5 0 1 0 0-15zM12 11v5M12 8h.01",
  check: "M5 12.5l4.5 4.5L19 7.5",
  settings: "M4 7h9M17 7h3M4 17h3M11 17h9M15 4.5v5M9 14.5v5",
  search: "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13zM15.3 15.3L20 20",
  zoomIn: "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13zM15.3 15.3L20 20M7.5 10.5h6M10.5 7.5v6",
  zoomOut: "M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0-13zM15.3 15.3L20 20M7.5 10.5h6",
  refresh: "M19.5 11a7.5 7.5 0 1 0-2.2 5.6M19.5 4.5V11H13",
  prev: "M14.5 5.5L8 12l6.5 6.5",
  next: "M9.5 5.5L16 12l-6.5 6.5",
  done: "M5 12.5l4.5 4.5L19 7.5",
  close: "M6.5 6.5l11 11M17.5 6.5l-11 11",
  edit: "M4.5 19.5l1-4 10-10 3 3-10 10zM14 7l3 3",
  clock: "M12 4.5a7.5 7.5 0 1 0 0 15a7.5 7.5 0 1 0 0-15zM12 8v4.5l3 2",
  shield: "M12 3.5l7 2.8v5.2c0 4.3-3 7.4-7 9-4-1.6-7-4.7-7-9V6.3z",
  external: "M14 5h5v5M19 5l-8 8M17 13.5V19H5V7h5.5",
  send: "M4.5 12h13M12 6.5l5.5 5.5-5.5 5.5",
  copy: "M8 8h11v12H8zM5 16V4h11",
  play: "M8 5.5v13l10.5-6.5z",
  pause: "M8.5 5.5v13M15.5 5.5v13",
  back: "M19.5 12h-14M11 5.5L4.5 12l6.5 6.5",
  fullscreen: "M4.5 9V4.5H9M15 4.5h4.5V9M19.5 15v4.5H15M9 19.5H4.5V15",
  fullscreenExit: "M9 4.5V9H4.5M15 4.5V9h4.5M19.5 15H15v4.5M4.5 15H9v4.5",
  restart: "M5.2 9.2A7.5 7.5 0 1 1 4.5 12M4.6 4.8v4.6h4.6",
};
function icon(name) {
  const ns = "http://www.w3.org/2000/svg";
  const svg = document.createElementNS(ns, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("class", "icon");
  svg.dataset.icon = name;
  svg.setAttribute("aria-hidden", "true");
  svg.setAttribute("focusable", "false");
  const path = document.createElementNS(ns, "path");
  path.setAttribute("d", icons[name]);
  svg.append(path);
  return svg;
}
function el(tag, text, cls) {
  const n = document.createElement(tag);
  if (text !== undefined && text !== null) n.textContent = text;
  if (cls) n.className = cls;
  // Every disclosure states whether it is open (kept current by the toggle listener).
  if (tag === "summary") n.setAttribute("aria-expanded", "false");
  return n;
}
function add(parent, ...nodes) {
  nodes.forEach((n) => n && parent.append(n));
  return parent;
}
function keyed(node, key) {
  node.dataset.key = key;
  return node;
}
function btn(text, fn, cls) {
  const n = el("button", text, cls);
  n.type = "button";
  n.onclick = () =>
    safe(async () => {
      focusKey = n.dataset.key || null;
      n.closest("dialog")?.querySelector(".dialog-feedback")?.remove();
      const hadFocus = document.activeElement === n;
      n.disabled = true;
      n.setAttribute("aria-busy", "true");
      try {
        await fn();
      } finally {
        n.disabled = false;
        n.removeAttribute("aria-busy");
        // Native dialog restoration runs while this async opener is disabled.
        // Restore only when nothing else claimed focus and the opener survived.
        if (hadFocus && n.isConnected && document.activeElement === document.body)
          n.focus({ preventScroll: true });
      }
    }, n);
  return n;
}
function iconBtn(name, label, fn, cls) {
  const b = btn("", fn, cls ? `icon-btn ${cls}` : "icon-btn");
  b.setAttribute("aria-label", label);
  b.title = label;
  add(b, icon(name));
  return b;
}
function field(parent, label, value = "", type = "text", hint) {
  const id = "field-" + crypto.randomUUID();
  const l = el("label", label);
  l.htmlFor = id;
  const n = el(type === "textarea" ? "textarea" : "input");
  n.id = id;
  if (type !== "textarea") n.type = type;
  n.value = value;
  n.autocomplete = "off";
  add(parent, l);
  if (hint) {
    const h = el("p", hint, "hint");
    h.id = id + "-hint";
    n.setAttribute("aria-describedby", h.id);
    add(parent, h);
  }
  add(parent, n);
  return n;
}
function select(parent, label, items, value) {
  const id = "field-" + crypto.randomUUID();
  const l = el("label", label);
  l.htmlFor = id;
  const n = el("select");
  n.id = id;
  items.forEach(([key, text]) => {
    const o = el("option", text);
    o.value = key;
    add(n, o);
  });
  n.value = value;
  add(parent, l, n);
  return n;
}
function check(parent, label, value = false, hint) {
  const l = el("label", null, "check"),
    n = el("input");
  n.type = "checkbox";
  n.setAttribute("role", "switch");
  n.className = "switch-input";
  n.checked = value;
  const text = add(el("span", null, "switch-text"), el("span", label, "switch-label"));
  if (hint) {
    const h = el("small", hint);
    h.id = "hint-" + crypto.randomUUID();
    n.setAttribute("aria-describedby", h.id);
    add(text, h);
  }
  add(l, n, text);
  add(parent, l);
  return n;
}
/* A labelled group of mutually exclusive buttons; the state is exposed with aria-pressed. */
function segmented(label, items, value, change, key) {
  const group = el("div", null, "segmented");
  group.setAttribute("role", "group");
  group.setAttribute("aria-label", label);
  items.forEach(([id, text]) => {
    const b = btn(text, () => change(id), id === value ? "active" : "");
    b.setAttribute("aria-pressed", String(id === value));
    if (key) keyed(b, `${key}-${id}`);
    add(group, b);
  });
  return group;
}
function code(text) {
  return el("code", text);
}
/* Builds a text element from strings and nodes without interpreting markup. */
function rich(tag, cls, ...parts) {
  const n = el(tag, null, cls);
  parts.forEach((p) =>
    n.append(typeof p === "string" ? document.createTextNode(p) : p),
  );
  return n;
}
function listOf(ordered, items, cls) {
  const l = el(ordered ? "ol" : "ul", null, cls);
  items.forEach((item) =>
    add(l, Array.isArray(item) ? rich("li", null, ...item) : el("li", item)),
  );
  return l;
}
function row(...nodes) {
  return add(el("div", null, "row"), ...nodes);
}
function panel(title, cls) {
  const s = el("section", null, cls);
  if (title) add(s, el("h2", title));
  return s;
}
function notice(text, error = false, source) {
  // A detached originating control belongs to an old page/dialog, never a new one.
  if (source && !source.isConnected) return;
  const dialog = source
    ? source.closest("dialog[open]")
    : $("#confirm").open ? $("#confirm") : $("#modal").open ? $("#modal") : null;
  if (dialog) {
    let feedback = dialog.querySelector(".dialog-feedback");
    if (!feedback) {
      feedback = el("p", null, "callout dialog-feedback");
      add(dialog.querySelector("#modal-body, #confirm-body"), feedback);
    }
    feedback.classList.toggle("warn", error);
    feedback.setAttribute("role", error ? "alert" : "status");
    feedback.textContent = text;
    if (error) {
      feedback.tabIndex = -1;
      feedback.focus();
    }
    return;
  }
  const n = $("#notice");
  n.textContent = text;
  n.hidden = false;
  clearTimeout(notice.timeout);
  notice.timeout = setTimeout(() => (n.hidden = true), 7000);
}
async function safe(fn, source) {
  try {
    await fn();
  } catch (e) {
    if (e !== STALE) notice(e.message || "操作失敗，請重試", true, source);
  }
}
class ApiError extends Error {
  constructor(message, status) {
    super(message);
    this.status = status;
  }
}
const statusText = {
  400: "內容或日期範圍不被接受，請檢查後重試",
  403: "這個請求被拒絕；請直接從你的 PocketLog 網址操作",
  404: "找不到這筆資料，可能已經刪除或過期",
  409: "資料已在其他裝置更新，請重新整理後再試",
  413: "內容太大，請減少後重試",
  423: "伺服器收集已暫停；到設定恢復後再試",
  429: "已達數量上限或伺服器忙碌，請稍後再試",
  502: "伺服器前方的代理暫時連不上 PocketLog 服務，請稍後再試",
  503: "伺服器暫時忙碌，請稍後再試",
  504: "伺服器回應逾時，請稍後再試",
  507: "已達儲存上限；刪除不需要的記錄後再試",
};
async function request(path, body, method = body ? "POST" : "GET", signal) {
  try {
    return await fetch(path, {
      method, signal,
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", "X-PocketLog": "1" },
      body: body ? JSON.stringify(body) : undefined,
      cache: "no-store",
      redirect: "error",
    });
  } catch {
    throw new ApiError(
      navigator.onLine === false
        ? "這台裝置目前離線；恢復網路後再試"
        : `連不上你的 PocketLog 伺服器；請確認網路、${PRIVATE_NETWORKS}與伺服器狀態`,
      0,
    );
  }
}
async function api(path, body, method, isCurrent, signal) {
  const seq = renderSeq;
  const current = isCurrent || (() => seq === renderSeq);
  const read = (method || (body ? "POST" : "GET")) === "GET";
  const r = await request(path, body, method, signal);
  // Ordinary reads and errors belong to their dispatch page. Successful writes
  // retain completion bookkeeping (notably logout/deletion) across navigation;
  // dialog/draft callers can explicitly own every response more narrowly.
  if ((isCurrent || read || !r.ok) && !current()) throw STALE;
  if (r.status === 401) {
    login("expired");
    throw new ApiError("請重新登入私人日誌", 401);
  }
  if (!r.ok)
    throw new ApiError(
      r.status === 502 && /^\/v1\/(ask|briefs|ai\/test)/.test(path)
        ? "模型請求未成功，請檢查 AI 設定或稍後重試"
        : statusText[r.status] || `操作未完成 (${r.status})`,
      r.status,
    );
  const value = r.status === 204 ? {} : await r.json();
  if ((isCurrent || read) && !current()) throw STALE;
  return value;
}
/* Optional data: a failure leaves the page usable and is reported beside the control. */
async function soft(path) {
  try {
    return await api(path);
  } catch (e) {
    if (e === STALE || e.status === 401) throw STALE;
    return null;
  }
}
function live(seq) {
  if (seq !== renderSeq) throw STALE;
}
function logo() {
  const n = el("img");
  n.src = "/logo.png";
  n.alt = "";
  n.width = 256;
  n.height = 256;
  return n;
}
function brand() {
  const lockup = el("div", null, "brand-lockup");
  const name = el("div", "PocketLog", "brand-wordmark");
  add(name, el("span", "口袋手記", "brand-subtitle"));
  add(lockup, logo(), name);
  return lockup;
}
function journalDate() {
  const d = new Date();
  if (d.getHours() < 4) d.setDate(d.getDate() - 1);
  return dateKey(d);
}
function dateKey(d) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
}
function shift(date, n) {
  const d = new Date(date + "T12:00:00");
  d.setDate(d.getDate() + n);
  return dateKey(d);
}
function windowFor(date) {
  const start = new Date(date + "T04:00:00");
  const next = new Date(start);
  next.setDate(next.getDate() + 1);
  return [start.getTime(), Math.min(next.getTime(), Date.now())];
}
function fullDayBounds(date) {
  return [new Date(date + "T04:00:00").getTime(), new Date(shift(date, 1) + "T04:00:00").getTime()];
}
function timelineTicks(date) {
  const [start, end] = fullDayBounds(date);
  const dst = end - start !== 86400000;
  const formatter = new Intl.DateTimeFormat("zh-TW", { timeZoneName: "shortOffset" });
  const ticks = [];
  for (let at = start; at < end; at += 3600000) {
    const offset = dst ? formatter.formatToParts(new Date(at)).find(p => p.type === "timeZoneName")?.value : "";
    ticks.push({ at, label: time(at), offset, position: ((at - start) / (end - start)) * 24 });
  }
  return ticks;
}
/* Vertical axis for one journal day. Recorded time keeps HOUR_PX per hour; every
   unrecorded stretch of at least minGapMs, wherever it starts or ends, collapses
   into one thin 未記錄 gap (split at the calendar midnight). Zero-length cards and
   the current moment keep their whole hour. Shorter unrecorded stretches stay
   visible at full scale. Returns the segments and y(ms), the pixel offset of a time. */
const HOUR_PX = 96, GAP_PX = 18;
function timeAxis(bounds, cards, { minGapMs = 3600000, now = null, hourPx = HOUR_PX, gapPx = GAP_PX, splitAt = [] } = {}) {
  const start = bounds[0], end = bounds.at(-1);
  const hourSpan = (at) => {
    const i = bounds.findIndex((from, k) => k < bounds.length - 1 && at >= from && at < bounds[k + 1]);
    return [bounds[i], bounds[i + 1]];
  };
  const spans = [];
  for (const c of cards) {
    if (c.end_ms > c.start_ms) {
      const from = Math.max(start, c.start_ms), to = Math.min(end, c.end_ms);
      if (to > from) spans.push([from, to]);
    } else if (c.start_ms >= start && c.start_ms < end) spans.push(hourSpan(c.start_ms));
  }
  if (now !== null && now >= start && now < end) spans.push(hourSpan(now));
  spans.sort((a, b) => a[0] - b[0]);
  const busy = [];
  for (const span of spans) {
    const last = busy.at(-1);
    if (last && span[0] <= last[1]) last[1] = Math.max(last[1], span[1]);
    else busy.push([...span]);
  }
  const segments = [];
  let top = 0;
  const addTime = (from, to) => {
    if (to <= from) return;
    const height = ((to - from) / 3600000) * hourPx;
    const last = segments.at(-1);
    // Short empty runs stay visible and join their neighbouring recorded time.
    if (last?.kind === "time" && last.to === from) {
      last.to = to;
      last.height += height;
    } else segments.push({ kind: "time", from, to, top, height });
    top += height;
  };
  const addGap = (from, to) => {
    const cuts = [...new Set(splitAt)].filter((at) => at > from && at < to).sort((a, b) => a - b);
    for (const [a, b] of [from, ...cuts].map((at, i, all) => [at, all[i + 1] ?? to])) {
      segments.push({ kind: "gap", from: a, to: b, top, height: gapPx });
      top += gapPx;
    }
  };
  const unrecorded = (from, to) => {
    if (to > from) (to - from >= minGapMs ? addGap : addTime)(from, to);
  };
  let cursor = start;
  for (const [from, to] of busy) {
    unrecorded(cursor, from);
    addTime(from, to);
    cursor = to;
  }
  unrecorded(cursor, end);
  const y = (ms) => {
    const seg = segments.find((x) => ms >= x.from && ms < x.to) || (ms < bounds[0] ? segments[0] : segments.at(-1));
    if (!seg) return 0;
    const at = Math.min(Math.max(ms, seg.from), seg.to);
    return seg.top + (seg.kind === "gap" ? 0 : ((at - seg.from) / (seg.to - seg.from)) * seg.height);
  };
  return { segments, height: top, y };
}
function pathFor(date) {
  const [from, to] = windowFor(date);
  return `/v1/timeline?from_ms=${from}&to_ms=${to}`;
}
function weekDates() {
  const d = new Date(day + "T12:00:00");
  const offset = (d.getDay() + 6) % 7;
  return Array.from({ length: 7 }, (_, i) => shift(day, i - offset));
}
function time(ms) {
  return new Date(ms).toLocaleTimeString("zh-TW", {
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  });
}
function duration(ms) {
  if (ms > 0 && ms < 60000) return "不到 1 分";
  const m = Math.round(Math.max(0, ms) / 60000);
  if (m < 60) return `${m} 分`;
  return m % 60
    ? `${Math.floor(m / 60)} 小時 ${m % 60} 分`
    : `${m / 60} 小時`;
}
const WEEKDAYS = "日一二三四五六";
/* zh-TW dates without locale data differences: 11月16日（週一）. */
function shortDate(date, weekday = true) {
  const d = new Date(date + "T12:00:00");
  return `${d.getMonth() + 1}月${d.getDate()}日${weekday ? `（週${WEEKDAYS[d.getDay()]}）` : ""}`;
}
/* 11月16日 – 22日, or 11月30日 – 12月6日 across months. */
function weekRange(first, last) {
  const a = new Date(first + "T12:00:00"), b = new Date(last + "T12:00:00");
  return a.getMonth() === b.getMonth()
    ? `${a.getMonth() + 1}月${a.getDate()}日 – ${b.getDate()}日`
    : `${shortDate(first, false)} – ${shortDate(last, false)}`;
}
/* Compact-row date: 12/10（四）, or 12/7–13 (11/30–12/6) for a week; split into
   tokens that never break inside themselves. */
function compactDate(dates) {
  const d = (date) => new Date(date + "T12:00:00");
  if (dates.length === 1) return [`${d(dates[0]).getMonth() + 1}/${d(dates[0]).getDate()}`, `（${WEEKDAYS[d(dates[0]).getDay()]}）`];
  const a = d(dates[0]), b = d(dates.at(-1));
  return [`${a.getMonth() + 1}/${a.getDate()}–${a.getMonth() === b.getMonth() ? b.getDate() : `${b.getMonth() + 1}/${b.getDate()}`}`];
}
function dayTitle(date) {
  const today = journalDate();
  const text = shortDate(date);
  if (date === today) return `今天 · ${text}`;
  if (date === shift(today, -1)) return `昨天 · ${text}`;
  return text;
}
function stamp(ms) {
  return `${shortDate(dateKey(new Date(ms)), false)} ${time(ms)}`;
}
/* A zero-length card reads 01:26 · 不到 1 分; a collapsed group reads 3 次 · 不到 1 分. */
function cardLength(c) {
  if (c.members) return `${c.members.length} 次 · ${duration(Math.max(1, mergedTime(c.members.flatMap(m => capturedIntervals(m))).total))}`;
  if (c.capture_gaps?.length) return `已擷取 ${captureLength(mergedTime(capturedIntervals(c)).total)}`;
  return duration(Math.max(1, c.end_ms - c.start_ms));
}
function captureLength(ms) {
  const seconds = Math.floor(ms / 1000);
  if (ms > 0 && !seconds) return "不到 1 秒";
  const minutes = Math.floor(seconds / 60);
  return [minutes ? `${minutes} 分` : "", seconds % 60 || !minutes ? `${seconds % 60} 秒` : ""].filter(Boolean).join(" ");
}
function sourceTime(ms) {
  const seconds = new Date(ms).getSeconds();
  return `${time(ms)}:${String(seconds).padStart(2, "0")}`;
}
function cardContinued(c) {
  return c.stored_start_ms < c.start_ms && fullDayBounds(dateKey(new Date(c.start_ms)))[0] === c.start_ms;
}
function cardRange(c) {
  const from = time(c.start_ms), to = time(c.end_ms);
  return c.end_ms > c.start_ms && from !== to ? `${from}–${to}` : from;
}
function cardTimes(c) {
  return (cardContinued(c) ? "接續前一天 · " : "") + cardRange(c);
}
function capturedIntervals(c, from = c.start_ms, to = c.end_ms) {
  let start = Math.max(from, c.start_ms);
  const end = Math.min(to, c.end_ms);
  const intervals = [];
  for (const gap of c.capture_gaps || []) {
    if (gap.end_ms <= start) continue;
    if (gap.start_ms >= end) break;
    if (gap.start_ms > start) intervals.push({ start_ms: start, end_ms: gap.start_ms });
    start = gap.end_ms;
  }
  if (start < end) intervals.push({ start_ms: start, end_ms: end });
  return intervals;
}
function styleFor(id) {
  return prefs.categories.find((c) => c.id === id) || prefs.categories.at(-1);
}
function providerHost(config = ai) {
  try {
    return new URL(config.endpoint).host;
  } catch {
    return "尚未設定";
  }
}
/* Side-by-side columns for overlapping spans in the chosen coordinate space. */
function layoutLanes(cards, minSpan = 0, coordinate = (at) => at) {
  const sorted = [...cards].sort(
    (a, b) => a.start_ms - b.start_ms || b.end_ms - a.end_ms,
  );
  const out = [];
  let cluster = [],
    ends = [],
    clusterEnd = -Infinity,
    group = 0;
  const flush = () => {
    cluster.forEach((item) => { item.lanes = ends.length; item.group = group; });
    group++;
    cluster = [];
    ends = [];
    clusterEnd = -Infinity;
  };
  for (const card of sorted) {
    const top = coordinate(card.start_ms);
    const end = Math.max(coordinate(card.end_ms), top + minSpan);
    if (cluster.length && top >= clusterEnd) flush();
    let lane = ends.findIndex((e) => e <= top);
    if (lane < 0) lane = ends.length;
    ends[lane] = end;
    const item = { card, lane, lanes: 1, top, bottom: end };
    cluster.push(item);
    out.push(item);
    clusterEnd = Math.max(clusterEnd, end);
  }
  flush();
  return out;
}
// Dense groups keep every record available through the existing readable list.
function timelineGroups(cards, minSpan, maxLanes, coordinate) {
  const groups = [];
  for (const item of layoutLanes(cards, minSpan, coordinate)) {
    let group = groups.at(-1);
    if (!group || group.id !== item.group) {
      group = { id: item.group, placed: [], start: item.card.start_ms, end: item.card.end_ms, bottom: item.bottom, collapsed: item.lanes > maxLanes };
      groups.push(group);
    }
    group.placed.push(item);
    group.end = Math.max(group.end, item.card.end_ms);
    group.bottom = Math.max(group.bottom, item.bottom);
  }
  return groups;
}
// Elapsed time is a union; category attribution may legitimately overlap.
function mergedTime(cards) {
  let total = 0, longest = 0, start, end;
  for (const c of [...cards].sort((a, b) => a.start_ms - b.start_ms)) {
    if (c.end_ms <= c.start_ms) continue;
    if (end === undefined || c.start_ms > end) {
      if (end !== undefined) total += end - start;
      start = c.start_ms;
      end = c.end_ms;
    } else end = Math.max(end, c.end_ms);
    longest = Math.max(longest, end - start);
  }
  if (end !== undefined) total += end - start;
  return { total, longest };
}
function metrics(cards, roleFor = (id) => styleFor(id).role) {
  const totals = {};
  for (const c of cards) {
    const ms = mergedTime(capturedIntervals(c)).total;
    totals[c.category] = (totals[c.category] || 0) + ms;
  }
  const intervalsFor = (role) => cards.filter(c => roleFor(c.category) === role).flatMap(c => capturedIntervals(c));
  const focus = mergedTime(intervalsFor("focus"));
  return {
    totals,
    focus: focus.total,
    distraction: mergedTime(intervalsFor("distraction")).total,
    longest: focus.longest,
    total: mergedTime(cards.flatMap(c => capturedIntervals(c))).total,
    categoryTotal: Object.values(totals).reduce((a, b) => a + b, 0),
  };
}
function weekActivityRows(days, today) {
  return days.map(({ date, cards, truncated, unavailable }) => {
    const [start, end] = fullDayBounds(date);
    const future = date > today;
    const total = future ? 0 : mergedTime(cards.flatMap(c => capturedIntervals(c, start, end))).total;
    const buckets = timelineTicks(date).map(({ at, label, offset }) => {
      const to = Math.min(end, at + 3600000);
      const intervals = cards.flatMap(c => capturedIntervals(c, at, to));
      return { label, offset, ms: future ? 0 : mergedTime(intervals).total, capacity: to - at };
    });
    const totals = attributedCategoryTotals(cards, start, end);
    const ranked = Object.entries(totals).filter(([, ms]) => ms > 0).sort((a, b) => b[1] - a[1]);
    const topCategories = ranked.filter(([, ms]) => ms === ranked[0]?.[1]).map(([id]) => id);
    return { date, total, future, truncated, unavailable, buckets, topCategories };
  });
}
/* One status line per week row, shared wording with Android (DESIGN §9). */
function weekRowStatus(row, today, nameFor = (id) => styleFor(id).name) {
  if (row.future) return "尚未到來";
  if (row.unavailable) return "暫時讀不到這天的記錄";
  if (row.truncated && !row.total) return "部分載入 · 時長未知";
  if (!row.total) return "沒有收到記錄（不代表沒有活動）";
  const amount = duration(row.total);
  if (row.truncated) return `部分載入 · 至少 ${amount}`;
  if (row.date === today) return `今天 · 累積中 ${amount}`;
  const top = weekTopText(row.topCategories, nameFor);
  return top ? `已記錄 ${amount} · ${top}` : `已記錄 ${amount}`;
}
/* The leading categories of a day (shared rule with Android): one → 主要為{分類};
   two tied → {A}、{B} 並列最多; three or more tied → {n} 類時間相同. */
function weekTopText(ids, nameFor = (id) => styleFor(id).name) {
  if (!ids?.length) return null;
  if (ids.length === 1) return `主要為${nameFor(ids[0])}`;
  if (ids.length === 2) return `${ids.map(nameFor).join("、")} 並列最多`;
  return `${ids.length} 類時間相同`;
}
/* The single status banner below the date bar, highest priority first (DESIGN §2).
   The Web keeps no offline journal, so its offline line names what it shows. */
const OFFLINE_BANNER = "目前離線：只顯示離線前已載入的記錄";
function bannerState({ error = null, offline = false, partial = false, loading = false, pendingSync = 0, label = "", scope = "這天", partialDays = 0 } = {}) {
  if (error) return { kind: "error", text: `無法載入 ${label}`, reason: error, action: "重試" };
  if (offline) return { kind: "offline", text: OFFLINE_BANNER, action: "重試連線" };
  if (partialDays) return { kind: "partial", text: `有 ${partialDays} 天未完整載入，每日時數是下限`, action: "重新載入" };
  if (partial) return { kind: "partial", text: `${scope}部分載入，統計為下限`, action: "重新載入" };
  if (loading) return { kind: "loading", text: `正在載入 ${label}…` };
  if (pendingSync > 0) return { kind: "pending", text: `${pendingSync} 項修改待同步` };
  return null;
}
/* Nearest earlier day known (from data this tab already read) to have cards. */
function nearestRecordedDay(date, known, oldest = JOURNAL_START) {
  let best = null;
  for (const [d, count] of known)
    if (d < date && d >= oldest && count > 0 && (!best || d > best)) best = d;
  return best;
}
/* Days before an empty day that one read inspects for 前往最近有記錄的一天. */
const NEAREST_LOOKBACK_DAYS = 7;
/* The one bounded read for the nearest recorded day: every card in the
   NEAREST_LOOKBACK_DAYS journal days before `date`, oldest first (GET /v1/activities,
   no keyword, one page). Returns null when the window is empty or before the journal. */
function nearestLookupPath(date, now = Date.now(), oldest = JOURNAL_START) {
  const first = shift(date, -NEAREST_LOOKBACK_DAYS);
  const from = fullDayBounds(first < oldest ? oldest : first)[0];
  const to = Math.min(fullDayBounds(date)[0], now);
  if (!(to > from) || from < 0) return null;
  return `/v1/activities?from_ms=${from}&to_ms=${to}&limit=500`;
}
/* Nearest earlier recorded day from that read. `complete` is false when the page
   stopped before the end of the window (a next cursor): days after the last card
   returned are then unknown, so only a found day directly before `date` is certain.
   The caller uses page completeness to distinguish absent from unknown. */
function nearestFromActivities(date, cards, complete, lookback = NEAREST_LOOKBACK_DAYS) {
  const earliest = shift(date, -lookback);
  const days = cards.map((c) => timelineDayOf(c.start_ms)).filter((d) => d < date && d >= earliest);
  if (!days.length) return null;
  const latest = days.reduce((a, b) => (b > a ? b : a));
  return complete || latest === shift(date, -1) ? latest : null;
}
/* Search summary: always the number loaded, and whether more remain unchecked. */
function searchHeading(n, done) {
  if (n) return done ? `找到 ${n} 張活動卡` : `已顯示 ${n} 張，還有更多`;
  return done ? "沒有找到符合的活動" : "還沒有找到符合的活動";
}
/* At most `max` characters (whole code points) of a long text, then 「…」. */
function clipText(text, max = 60) {
  const chars = Array.from(String(text || "").replace(/\s+/g, " ").trim());
  return chars.length > max ? chars.slice(0, max).join("").trimEnd() + "…" : chars.join("");
}
/* Week average over finished, fully loaded, recorded days. Today is still
   accumulating, so it is left out and the label says so when the week has it. */
function recordedWeekAverage(rows, today) {
  const counted = rows.filter((row) => !row.future && row.date !== today && row.total > 0 && !row.truncated);
  if (!counted.length) return null;
  const label = rows.some((row) => row.date === today) ? "平均（不含今天）" : "平均";
  const average = duration(counted.reduce((sum, row) => sum + row.total, 0) / counted.length);
  return { counted, average, label };
}
function weekAverageText(rows, today) {
  const data = recordedWeekAverage(rows, today);
  if (!data) return null;
  const { counted, average, label } = data;
  return `${label}：每天記錄 ${average}（納入 ${counted.length} 天；不含未記錄及部分載入的日子）`;
}
/* Splits text so dates and times never break inside themselves: 12月13日, 13日,
   （週二）, 2026/12/3 18:46, 08:00–08:12 become unbreakable tokens; lines break between them. */
const DATE_TOKEN = /第\s?\d+\s?\/\s?\d+\s?張|\d{4}\/\d{1,2}\/\d{1,2}(?: \d{1,2}:\d{2})?|\d{1,2}月\d{1,2}日|\d{1,2}日|[（(]週[日一二三四五六][）)]|\d{1,2}:\d{2}(?::\d{2})?(?:[–-]\d{1,2}:\d{2})?|\d+(?:\.\d+)?\s?(?:小時|分|秒|天|張)/g;
function dateTokens(text) {
  const parts = [];
  let last = 0;
  for (const match of String(text).matchAll(DATE_TOKEN)) {
    if (match.index > last) parts.push({ text: text.slice(last, match.index), token: false });
    parts.push({ text: match[0], token: true });
    last = match.index + match[0].length;
  }
  if (last < text.length) parts.push({ text: text.slice(last), token: false });
  return parts;
}
/* An element whose date/time tokens are wrapped in nowrap spans (text only, no markup). */
function tokenText(tag, text, cls) {
  const n = el(tag, null, cls);
  for (const part of dateTokens(text))
    n.append(part.token ? el("span", part.text, "nowrap") : document.createTextNode(part.text));
  return n;
}
/* The journal day (04:00 boundary) that holds a moment. */
function timelineDayOf(ms) {
  const d = new Date(ms);
  if (d.getHours() < 4) d.setDate(d.getDate() - 1);
  return dateKey(d);
}
/* Search results newest first (the API pages oldest first); ties keep a stable,
   reversed API order. Never mutates the loaded list, so counts and cursors stay as loaded. */
function searchOrder(cards) {
  return cards.map((c, i) => [c, i]).sort((a, b) => b[0].start_ms - a[0].start_ms || b[1] - a[1]).map(([c]) => c);
}
/* Server screenshots are kept 24 hours: a card can replay while part of it is inside that window. */
const REPLAY_WINDOW_MS = 24 * 3600000;
function replayAvailable(c, now = Date.now()) {
  return c.has_replay !== false && Math.min(c.end_ms, now) > Math.max(c.start_ms, now - REPLAY_WINDOW_MS);
}
// Size the inline stage around the actual controls, including wrapped captions and pan buttons.
// When even a small preview cannot fit, keep it legible and let the page scroll.
function fitReplayPanel(host) {
  const header = document.querySelector('.main-timeline .top');
  // The first scroll can reveal the compact date bar. Reserve its measured height
  // even while the full header is still visible, as syncCompactBar does.
  const compact = document.querySelector('main.compact-top .compact-bar');
  const safeTop = compact ? compact.getBoundingClientRect().bottom + 8
    : header && getComputedStyle(header).position === 'sticky' ? header.getBoundingClientRect().bottom + 8 : 0;
  const nav = document.querySelector('nav');
  // Match the focus scroll padding so focusing Pause cannot nudge a fitted panel.
  const navTop = nav?.getBoundingClientRect().top;
  const limit = navTop > innerHeight / 2 ? Math.floor(navTop) - 12 : innerHeight - 8;
  const stage = host.querySelector(".replay-stage");
  if (stage && !stage.closest(":fullscreen, .is-filling")) {
    const chrome = host.getBoundingClientRect().height - stage.getBoundingClientRect().height;
    const height = Math.max(160, Math.floor(limit - safeTop - chrome));
    stage.style.setProperty("--inline-room", height + "px");
  }
  return { safeTop, limit };
}
/* How far to scroll after a replay panel opens (positive = down), from viewport boxes.
   The whole card when it fits between the bars; else the whole panel; else at least
   the controls (the control row), while keeping an upper fixed bar clear. */
function replayScroll({ card, panel, controls }, safeTop, limit) {
  const room = limit - safeTop;
  // If even the controls cannot fit below the heading, keep them reachable.
  // The bottom margin reserved by fitReplayPanel can absorb a small overlap.
  if (controls && controls.bottom - panel.top > room + 12) {
    return Math.max(0, controls.bottom - limit);
  }
  // A taller date row can cover the heading after the first layout.
  if (panel.top < safeTop) return Math.floor(panel.top - safeTop);
  if (card.bottom <= limit) return 0;
  if (card.bottom - card.top <= room) return card.bottom - limit;
  if (panel.bottom - panel.top <= room) return panel.bottom - limit;
  // A short screen may fit the controls only by using the bottom margin.
  // Stop at the heading instead of alternating between the two edges.
  return Math.floor(Math.min(panel.top - safeTop, controls ? Math.max(0, controls.bottom - limit) : Infinity));
}
/* The day summary explains a missing 回放 only when the day has cards and none can replay. */
function pastDayReplayNote(cards, now = Date.now()) {
  return cards.length > 0 && cards.every(c => c.end_ms <= now - REPLAY_WINDOW_MS);
}
/* Search results grouped by actual calendar date, in result order. */
function searchGroups(cards) {
  const groups = [];
  for (const c of cards) {
    const date = dateKey(new Date(c.start_ms));
    const group = groups.find((g) => g.date === date);
    if (group) group.cards.push(c);
    else groups.push({ date, cards: [c] });
  }
  return groups;
}

/* Same correction / screen evidence / latest-start / stable-id precedence as the API. */
function attributedCategoryTotals(cards, from, to) {
  const ranked = cards.flatMap(c => capturedIntervals(c, from, to).map(range => ({
    ...range, category: c.category, id: c.id || "",
    priority: c.source === "user" ? 3 : c.screen_derived ? 2 : ["ai", "local_excerpt"].includes(c.source) ? 1 : 0,
  }))).sort((a,b) => b.priority-a.priority || b.start_ms-a.start_ms || (a.id < b.id ? 1 : a.id > b.id ? -1 : 0));
  const edges = ranked.flatMap((c,index) => [{ at:c.start_ms,index,starts:true },{ at:c.end_ms,index,starts:false }]).sort((a,b)=>a.at-b.at);
  const active = new Set(), totals = {};
  let previous = from, winner = Infinity;
  for (const edge of edges) {
    if (edge.at > previous && winner !== Infinity) {
      const category = ranked[winner].category;
      totals[category] = (totals[category] || 0) + edge.at-previous;
    }
    if (edge.starts) { active.add(edge.index); winner = Math.min(winner, edge.index); }
    else { active.delete(edge.index); if (winner === edge.index) winner = Math.min(...active); }
    previous = edge.at;
  }
  return totals;
}

/* Bounded search over GET /v1/activities. A page can hold few or no matches while
   more rows remain, so keep reading until enough matches, the end of the range,
   or the request budget; the returned cursor resumes exactly where this stopped. */
async function searchActivities(fetchPage, { q, category, fromMs, toMs, cursor = null, want = 50, maxRequests = 5 }) {
  const cards = [];
  let scanned = 0, requests = 0, next = cursor;
  do {
    const query = new URLSearchParams({ from_ms: String(fromMs), to_ms: String(toMs), limit: String(Math.min(200, want - cards.length)) });
    if (q) query.set("q", q);
    if (category) query.set("category", category);
    if (next) {
      query.set("after_start_ms", String(next.after_start_ms));
      query.set("after_id", next.after_id);
      query.set("epoch", String(next.epoch));
    }
    const page = await fetchPage(`/v1/activities?${query}`);
    requests++;
    scanned += page.scanned;
    cards.push(...page.cards);
    next = page.next_cursor ? { ...page.next_cursor, epoch: page.journal_epoch } : null;
  } while (next && cards.length < want && requests < maxRequests);
  return { cards, cursor: next, scanned, done: !next };
}

/* Only classification fields belong to this editor; unrelated settings stay current. */
function classificationRecovery(base, draft, latest, attemptedRevision = draft.revision) {
  const key = (w) => JSON.stringify([
    w.categories.map((c) => [c.id, c.name, c.color, c.role]),
    (w.rules || []).map((r) => [r.id, r.app ?? null, r.title_contains ?? null, r.category, r.enabled]),
  ]);
  return {
    // A previous save may have reached the server even if its response was lost.
    kind: latest.revision === attemptedRevision ? "used"
      : key(draft) === key(latest) ? "saved"
      : key(base) === key(latest) ? "other" : "classification",
    candidate: { ...structuredClone(latest), categories: structuredClone(draft.categories), rules: structuredClone(draft.rules || []) },
  };
}

/* ---------- dialogs ---------- */
let guardedKeys = null;
/* `guard` answers whether the dialog may close. It runs for the close button and Escape alike. */
function modal(title, build, { back = null, activityDetail = false, guard = null } = {}) {
  modalEpoch++;
  const dialog = $("#modal");
  dialog.classList.toggle("activity-detail", activityDetail);
  const dismiss = (back || activityDetail || guard) ? async (event) => {
    event.preventDefault();
    if (guard && !(await guard())) return;
    if (back) back();
    else close(true);
  } : null;
  dialog.oncancel = dismiss;
  // A browser lets a page refuse only one close request per user activation, and Escape does not count as one.
  // Handle the key itself, so pressing it again and again can never skip the question.
  // Listen on the document: disabling the pressed button moves focus to the body, outside the dialog.
  guardedKeys?.abort();
  guardedKeys = guard ? new AbortController() : null;
  if (guard) document.addEventListener("keydown", (event) => {
    if (event.key !== "Escape" || event.isComposing || !dialog.open || $("#confirm").open) return;
    event.preventDefault();
    if (!event.repeat) void dismiss(event);
  }, { capture: true, signal: guardedKeys.signal });
  dialog.querySelector('form[method="dialog"]').onsubmit = dismiss;
  dialog.querySelector('form[method="dialog"] #modal-title')?.remove();
  const p = $("#modal-body");
  const content = el("div");
  const heading = el("h2", title);
  heading.id = "modal-title";
  p.replaceChildren(content);
  dialog.querySelector('form[method="dialog"]').prepend(heading);
  // Late async builders retain a detached container after close, never a newer dialog.
  safe(() => build(content), content);
  if (!dialog.open) {
    // Async openers may still be disabled when showModal records native focus.
    dialog.dataset.returnKey = focusKey || document.activeElement?.dataset?.key || "";
    dialog.showModal();
  }
  // Announce the dialog by its title instead of landing on the close button.
  heading.tabIndex = -1;
  dialog.scrollTop = p.scrollTop = 0;
  heading.focus({ preventScroll: true });
}
function restoreModalFocus(restoreOrigin = false) {
  const key = $("#modal").dataset.returnKey;
  const active = document.activeElement;
  // Native dialog dismissal can restore a card's focus under the sticky header.
  if (restoreOrigin || active === document.body || (key?.startsWith("card-") && active?.dataset.key === key))
    restoreFocus(key, true);
}
function clearModalContent() {
  $("#modal-title")?.remove();
  $("#modal-body").replaceChildren();
}
function close(restoreOrigin = false) {
  $("#modal").close();
  clearModalContent();
  // Save handlers can rebuild the shell before the asynchronous close event.
  restoreModalFocus(restoreOrigin);
}
/* Specific confirmation; resolves false when dismissed with Escape or Cancel. */
function ask(title, lines, action, danger) {
  return new Promise((resolve) => {
    const d = $("#confirm");
    const body = $("#confirm-body");
    const heading = el("h2", title);
    heading.id = "confirm-title";
    body.replaceChildren(heading);
    [].concat(lines).forEach((line) =>
      add(body, typeof line === "string" ? el("p", line) : line),
    );
    const cancel = el("button", "取消");
    cancel.type = "button";
    const ok = el("button", action, danger ? "danger-fill" : "primary");
    ok.type = "button";
    let result = false;
    cancel.onclick = () => d.close();
    ok.onclick = () => {
      result = true;
      d.close();
    };
    add(body, add(el("div", null, "actions"), cancel, ok));
    d.onclose = () => {
      body.replaceChildren();
      resolve(result);
    };
    d.showModal();
    cancel.focus();
  });
}
function facts(items) {
  const dl = el("dl", null, "facts");
  items.forEach(([k, v]) => add(dl, el("dt", k), el("dd", v)));
  return dl;
}

/* ---------- sign-in ---------- */
function resetPrivateState() {
  renderSeq++;
  askEpoch++;
  activeAsk = refreshAsk = null;
  askState = null;
  if ($("#confirm").open) $("#confirm").close();
  if ($("#modal").open) $("#modal").close();
  clearModalContent();
  timelineInspector = inspectedCard = null;
  refreshOnClose = false;
  savedInDialog = false;
  search = null;
  searchReturn = null;
  readingPositions.clear(); displayedReadingKey = null;
  replayMemory.clear();
  lastPeriod = null;
  replaySpeed = "1×";
  clearInterval(timelineWatch);
}
function gate() {
  root.replaceChildren();
  const main = el("main", null, "gate");
  main.id = "main";
  add(root, main);
  window.scrollTo(0, 0);
  return main;
}
function keyHelp() {
  const box = el("section", null, "gate-help panel");
  add(box, el("h2", "第一次使用？"));
  const body = el("div", null, "help-body");
  body.id = "key-help-body";
  const guides = {
    deployer: () => [
      listOf(true, [
        [
          "在架設 PocketLog 的機器上，進入專案資料夾執行 ",
          code("./scripts/setup-status.sh production"),
          "（開發用實例改成 ",
          code("development"),
          "）。它只檢查狀態並列出下一步，不會讀取或顯示金鑰。",
        ],
        [
          "金鑰檔案是 ",
          code(".secrets/production_owner_token"),
          "（開發用為 ",
          code(".secrets/owner_token"),
          "）。還沒有這個檔案時，先執行 ",
          code("./scripts/init-secret.sh production"),
          "。",
        ],
        "在伺服器上私下開啟檔案，透過 SSH 終端機或密碼管理器把 64 個字元帶到這台裝置，貼進下方欄位。",
        "請勿把金鑰放進網址、截圖、聊天訊息、QR code 或 Git。",
      ]),
      rich(
        "p",
        "muted",
        "完整步驟請見 ",
        link("查看架設步驟", `${REPO}/blob/main/docs/SETUP.md`),
        "。",
      ),
    ],
    invited: () => [
      listOf(false, [
        "請直接向架設這個伺服器的人索取存取方式，並使用當面或加密的私人管道。這個頁面無法申請、重設或寄送金鑰。",
        "PocketLog 目前是單一擁有者的服務：持有 Owner 金鑰的人看到的是同一本日誌，也能管理裝置與刪除資料。",
        "想要只屬於自己的日誌，需要自己的 PocketLog 伺服器。",
        "裝置金鑰不能登入這個網站。「日誌」權限可供 Android app 或私人 API 工具使用；「僅收集」權限供上傳工具使用。",
      ]),
    ],
    phone: () => [
      listOf(true, [
        "先用 Owner 金鑰登入這個網站。",
        "到「設定 → 連線與裝置」建立一把日誌裝置金鑰；它只會顯示一次。",
        "在 Android app 填入這個網站的 HTTPS 網址與那把裝置金鑰。Owner 金鑰留作復原用，不必輸入到每支手機。",
      ]),
      el(
        "p",
        "連上之後，手機記錄仍需要你在手機上另外同意並授予系統權限；登入網站不會開始任何擷取。",
        "muted",
      ),
    ],
  };
  let chosen = null;
  const tabs = el("div");
  const render = () => {
    tabs.replaceChildren(
      segmented(
        "你的情況",
        [
          ["deployer", "自己架設"],
          ["invited", "受邀使用"],
          ["phone", "連接手機"],
        ],
        chosen,
        (id) => {
          const index = ["deployer", "invited", "phone"].indexOf(id);
          chosen = chosen === id ? null : id;
          render();
          tabs.querySelectorAll("button")[index].focus({ preventScroll: true });
        },
      ),
    );
    for (const button of tabs.querySelectorAll("button")) {
      button.setAttribute("aria-controls", body.id);
      button.setAttribute("aria-expanded", button.getAttribute("aria-pressed"));
    }
    body.hidden = !chosen;
    body.replaceChildren(...(chosen ? guides[chosen]() : []));
  };
  render();
  add(box, tabs, body);
  return box;
}
function login(reason) {
  resetPrivateState();
  const main = gate();
  const intro = el("div", null, "gate-intro");
  add(
    intro,
    brand(),
    el("h1", "生活中，值得收藏的小事。"),
    el(
      "p",
      `PocketLog 是放在你自己伺服器上的私人記錄。${PROMISE}`,
    ),
    listOf(
      false,
      [
        "日誌存放在你或你信任的人架設的伺服器，沒有公開頁面與使用分析。",
        "手機記錄、畫面內容與 AI 都是選用的，預設關閉、各自需要同意。",
        "Owner 金鑰只用於網站登入與復原。手機請使用獨立的裝置金鑰。",
      ],
      "points",
    ),
  );
  const card = panel("開啟你的私人日誌", "gate-card");
  if (reason) {
    const status = el(
      "p",
      {
        expired:
          "工作階段已結束（最長八小時，伺服器重新啟動也會登出）。請再輸入一次 Owner 金鑰。",
        signedout: "已登出，這個瀏覽器不再保有工作階段。",
        cookie:
          "金鑰正確，但瀏覽器沒有保存工作階段。請確認使用 HTTPS 網址，且沒有封鎖這個網站的 Cookie。",
      }[reason],
      "callout",
    );
    status.setAttribute("role", "status");
    add(card, status);
  }
  if (location.protocol === "http:" && isPrivateHost(location.hostname))
    add(card, httpNote("http-note"));
  else if (!window.isSecureContext)
    add(
      card,
      el(
        "p",
        "這個網址不是 HTTPS。瀏覽器不會保存安全工作階段，金鑰也可能在傳輸中外洩；請改用 HTTPS，或在你的 VPN／私人網路裡使用。",
        "callout warn",
      ),
    );
  add(card, el("p", "這個網站只有一本日誌。有登入金鑰的人都能讀取、修改和刪除全部內容。", "gate-scope"));
  const form = el("form");
  form.noValidate = true;
  const key = field(
    form,
    "登入金鑰（Owner）",
    "",
    "password",
    "向架設這個網站的人索取。手機用的裝置金鑰不能在這裡登入。",
  );
  key.autocomplete = "current-password";
  key.spellcheck = false;
  key.autocapitalize = "off";
  key.name = "owner-key";
  const error = el("p", null, "field-error");
  error.setAttribute("role", "alert");
  error.id = key.id + "-error";
  error.hidden = true;
  const fail = (text) => {
    error.textContent = text;
    error.hidden = false;
    key.setAttribute("aria-invalid", "true");
    key.setAttribute(
      "aria-describedby",
      `${key.id}-hint ${key.id}-error`,
    );
    key.focus();
  };
  const reveal = check(form, "顯示金鑰", false, "請先確認旁人看不到畫面，並停止螢幕分享。");
  reveal.onchange = () => (key.type = reveal.checked ? "text" : "password");
  const submit = el("button", "開啟我的日誌", "primary wide");
  submit.type = "submit";
  add(form, error, submit);
  add(
    card,
    form,
    el(
      "p",
      "登入最長維持 8 小時，可在「設定」登出。PocketLog 不會將金鑰寫入網址或瀏覽器儲存空間。",
      "muted",
    ),
  );
  form.onsubmit = (e) => {
    e.preventDefault();
    safe(async () => {
      const token = key.value.trim();
      error.hidden = true;
      key.removeAttribute("aria-invalid");
      if (!token) return fail("請貼上 Owner 金鑰。不知道金鑰在哪裡？請從上方選擇你的情況。");
      if (!/^[0-9a-f]{64}$/.test(token))
        return fail(
          "格式不符：Owner 金鑰是 64 個小寫十六進位字元（0–9、a–f）。請確認沒有漏字，或貼到別的密碼。",
        );
      key.value = "";
      reveal.checked = false;
      key.type = "password";
      submit.disabled = true;
      submit.textContent = "正在確認…";
      let r;
      try {
        r = await request("/session", { token });
      } catch (err) {
        return fail(err.message);
      } finally {
        submit.disabled = false;
        submit.textContent = "開啟我的日誌";
      }
      if (r.status === 401)
        return fail(
          "這把金鑰不正確。請重新從伺服器上的金鑰檔案複製；手機用的裝置金鑰無法登入網站。",
        );
      if (r.status === 429)
        return fail(
          "已有太多瀏覽器登入中（上限 32 個）。請在其他瀏覽器登出，或等待工作階段到期。",
        );
      if (r.status === 403)
        return fail(
          "瀏覽器把這次登入視為跨站請求。請直接在網址列開啟你的 PocketLog 網址再試。",
        );
      if (!r.ok) return fail(statusText[r.status] || `登入未完成 (${r.status})`);
      await boot(true);
    });
  };
  add(main, intro, add(el("div", null, "gate-side"), keyHelp(), card));
  if (reason) key.focus();
}
function unreachable(error) {
  resetPrivateState();
  const main = gate();
  const card = panel("暫時連不上你的日誌", "gate-card");
  add(
    card,
    el("p", error.message || "無法載入，請再試一次。"),
    listOf(false, [
      `確認這台裝置的網路，以及需要的${PRIVATE_NETWORKS}已連線。`,
      "受邀使用時，請向架設者確認網址和服務狀態，不必傳送金鑰。",
      "這個頁面沒有保存任何日誌內容；恢復連線後重新載入即可。",
    ]),
    btn("再試一次", start, "primary"),
    add(el("details", null, "topic"), el("summary", "自己架設？檢查伺服器"),
      rich("p", null, "在伺服器上執行 ", code("./scripts/setup-status.sh production"), " 檢查服務是否正在回應。")),
  );
  add(main, add(el("div", null, "gate-intro"), brand()), card);
}
async function boot(fresh) {
  const seq = ++renderSeq;
  const r = await request("/v1/workspace");
  if (r.status === 401) return login(fresh ? "cookie" : undefined);
  if (!r.ok)
    throw new ApiError(statusText[r.status] || `無法載入 (${r.status})`, r.status);
  prefs = await r.json();
  ai = await api("/v1/ai");
  live(seq);
  if (!prefs.onboarding_version) onboard(0);
  else await shell();
}
function start() {
  return boot().catch((error) => {
    if (error !== STALE && error.status !== 401) unreachable(error);
  });
}

/* ---------- first run: promise → AI → phone (three skippable steps) ---------- */
async function finishOnboarding() {
  if (!prefs.onboarding_version)
    prefs = await api("/v1/workspace", { ...prefs, onboarding_version: 1 }, "PUT");
  page = "timeline";
  await shell();
}
function onboard(step) {
  renderSeq++;
  clearInterval(timelineWatch);
  const names = ["PocketLog 會做什麼", "連接你的 AI", "連接 Android 手機"];
  const main = gate();
  const p = el("section", null, "gate-card onboarding");
  add(main, p);
  const progress = el("progress");
  progress.max = 3;
  progress.value = step + 1;
  progress.setAttribute("aria-label", `初始設定：第 ${step + 1} 步，共 3 步`);
  add(p, brand(), el("p", `第 ${step + 1}／3 步 · ${names[step]}`, "eyebrow"), progress);
  const heading = (text) => {
    const h = el("h1", text);
    h.tabIndex = -1;
    add(p, h);
    requestAnimationFrame(() => h.focus({ preventScroll: true }));
  };
  const actions = el("div", null, "actions");
  const skip = keyed(btn("略過設定", finishOnboarding, "quiet"), "onboard-skip");
  if (step === 0) {
    heading("在手機上決定記錄範圍");
    add(
      p,
      add(
        el("div", null, "two-lists"),
        add(el("div"), el("h2", "會記下"), listOf(false, [
          "未排除 app 的使用時段，即使沒有記錄畫面",
          "另行授權後，僅記下所選 app 的畫面文字與截圖（每 10 秒及切換 app 時）",
          "AI 整理出的活動卡：標題、一句摘要、分類",
        ])),
        add(el("div"), el("h2", "不會記下"), listOf(false, [
          "鎖定畫面和已辨識的輸入欄位畫面。圖片中的密碼等敏感內容可能無法辨識。",
          "你排除的 app。系統無法辨識所有敏感 app，請自行加入排除清單。",
          "受保護畫面的截圖。若允許記錄畫面，仍可能保留文字。",
          "這台電腦的畫面：網站不會擷取任何東西",
        ])),
      ),
      el("p", "這裡不會啟動記錄。手機需另行授權。開啟 AI 自動整理後，伺服器會把畫面內容傳給你選的服務。", "muted"),
    );
    add(actions, skip, keyed(btn("開始設定", () => onboard(1), "primary"), "onboard-next"));
  }
  if (step === 1) {
    heading("連接你的 AI");
    add(p, el("p", "選用功能。儲存後還要開啟自動整理，才會將畫面文字和適用的截圖傳給提供者。使用自己的 API 金鑰，費用由提供者計算。"));
    const holder = el("div", null, "ai-holder");
    add(p, holder);
    if (ai.enabled) {
      add(holder, el("p", `已連接：${aiLabel(ai)}`, "state-line ok"));
      aiSwitches(holder, () => onboard(1));
      add(holder, row(keyed(btn("更換 AI", () => providerDialog(() => onboard(1))), "onboard-ai-change")));
    } else aiForm(holder, () => onboard(1), () => {
      // Keep the warning and retry form, but the provider has already been saved.
      const next = p.querySelector('[data-key="onboard-next"]');
      next.textContent = "下一步";
      next.classList.add("primary");
    });
    add(
      actions,
      btn("上一步", () => onboard(0)),
      keyed(btn(ai.enabled ? "下一步" : "略過 AI，繼續連接手機", () => onboard(2), ai.enabled ? "primary" : ""), "onboard-next"),
    );
  }
  if (step === 2) {
    heading("安裝並連接 Android app");
    add(
      p,
      listOf(true, [
        ["在手機", link("下載 PocketLog Android app", `${REPO}/releases/latest`), " 並安裝。"],
        "在這裡建立一把手機金鑰；它只會顯示一次。",
        ["在 app 填入伺服器網址 ", code(location.origin), " 和那把金鑰，按「驗證並連線」。"],
        "在手機打開「自動記錄」，依照畫面一步步授予權限。",
      ]),
      row(keyed(btn("建立手機金鑰", devicesDialog, "primary"), "onboard-devices")),
      el("p", "之後可以在「設定 › 連線與裝置」管理或撤銷金鑰。", "muted"),
    );
    add(actions, btn("上一步", () => onboard(1)), keyed(btn("完成", finishOnboarding), "onboard-done"));
  }
  add(p, actions);
}
function deviceConnectionState(devices, now) {
  if (!devices) return { keys: null, authenticated: null, lastAuthenticatedMs: null };
  const active = devices.devices.filter((d) => d.scope === "journal" && d.expires_ms > now);
  const times = active.map((d) => d.last_authenticated_ms).filter((at) => Number.isFinite(at) && at > 0);
  return {
    keys: active.length,
    authenticated: times.length > 0 ? true : active.every((d) => Object.hasOwn(d, "last_authenticated_ms")) ? false : null,
    lastAuthenticatedMs: times.length ? Math.max(...times) : null,
  };
}
/* The single most important capture state for the timeline status line. Inputs
   are server facts: collection pause, device keys (with last authentication),
   AI settings and how many loaded cards still have evidence waiting for AI.
   null means "could not read". Never infer a recording session from authentication. */
function captureStatus({ paused, devices, ai: config, pending = 0, contextPending = false, now }) {
  if (paused === true) return { kind: "paused", text: "已暫停", target: "record" };
  let lastContact = 0;
  if (devices) {
    const journal = devices.filter((d) => d.scope === "journal");
    const active = journal.filter((d) => d.expires_ms > now);
    if (journal.length && !active.length)
      return { kind: "expired", text: "金鑰失效，請重新連線", target: "devices" };
    if (!active.length) return { kind: "not-started", text: "尚未開始記錄", target: "start" };
    const state = deviceConnectionState({ devices }, now);
    if (state.authenticated === false)
      return { kind: "not-started", text: "尚未開始記錄", target: "start" };
    lastContact = state.lastAuthenticatedMs;
    if (state.lastAuthenticatedMs && now - state.lastAuthenticatedMs > 86400000)
      return { kind: "stale", text: "手機超過一天沒有連線", target: "record" };
  }
  if (config && !config.enabled)
    return { kind: "no-ai", text: "AI 未設定，只顯示 app 名稱", target: "ai" };
  if (config && !config.auto_summarize)
    return { kind: "ai-off", text: "AI 自動整理已關閉", target: "ai" };
  if (pending > 0)
    return { kind: "processing", text: `AI 整理中（${pending} 張）`, target: "record" };
  if (contextPending)
    return { kind: "processing", text: "AI 整理中", target: "record" };
  // A journal key can authenticate without the phone recording or uploading.
  if (!devices || paused == null)
    return { kind: "unknown", text: "無法確認裝置狀態", target: "record" };
  return { kind: "ok", text: lastContact ? `裝置上次連線 ${shortStamp(lastContact)}` : "裝置金鑰有效，連線時間未知", target: "record" };
}
function openStatusTarget(target) {
  if (target === "start") return onboard(2);
  return go("settings", `settings-${target}`);
}
function statusLine(status) {
  const b = keyed(btn("", () => openStatusTarget(status.target), `status-line status-${status.kind}`), "status-line");
  const label = status.kind === "not-started" ? "尚未連接手機" : status.text;
  add(b, icon("phone"), el("span", label), el("span", "›", "status-go"));
  b.setAttribute("aria-label", `${label}。開啟${status.target === "start" ? "連接手機的步驟" : "設定"}`);
  return b;
}
/* ---------- application shell ---------- */
function clearActivityHeader(card) {
  const header = card.closest(".main-timeline")?.querySelector(".top");
  if (!header) return;
  // What covers the top of the page: the sticky bar, or the compact row once the tall bar scrolled away.
  const bar = header.parentElement.classList.contains("compact-top") ? header.parentElement.querySelector(".compact-bar") : null;
  let cover = getComputedStyle(header).position === "sticky" ? header.getBoundingClientRect().bottom
    : bar && header.getBoundingClientRect().bottom < 1 ? bar.getBoundingClientRect().bottom : null;
  const key = card.closest(".day-stream")?.querySelector(".schedule-key");
  if (key && getComputedStyle(key).position === "sticky") cover = Math.max(cover ?? 0, key.getBoundingClientRect().bottom);
  if (cover === null) return;
  const clearance = 5; // The focus outline extends beyond the card.
  const overlap = cover + clearance - card.getBoundingClientRect().top;
  if (overlap > 0) window.scrollBy(0, -Math.ceil(overlap));
}

function focusTarget(key) {
  const direct = root.querySelector(`[data-key="${CSS.escape(key)}"]`);
  if (direct || !key.startsWith("card-")) return direct;
  return [...root.querySelectorAll('[data-key^="period-"]')].find(node => node.visitKeys?.includes(key));
}
function restoreFocus(key, complete = false) {
  if (!key) return;
  let n = focusTarget(key);
  // The next/previous/today control can become disabled at the date boundary.
  if ((!n || n.disabled) && key.startsWith("day-"))
    n = root.querySelector('[data-key="day-date"]');
  // Only choose a fallback after activity cards have finished loading. A saved
  // category can remove the originating card from the active filter.
  if (!n && complete && key.startsWith("card-")) n = $("#main");
  if (n && !n.disabled) {
    n.focus({ preventScroll: true, focusVisible: document.documentElement.dataset.modality === "keyboard" });
    // Rebuilding the shell can reset document scrolling. Keep restored controls
    // visible, including horizontal chips and phone bottom-bar clearance.
    if (n === $("#main")) return;
    n.scrollIntoView({ block: "nearest", inline: "nearest" });
    if (n.matches(".activity")) clearActivityHeader(n);
  }
}
function go(next, key) {
  if (next !== "timeline") searchReturn = null;
  page = next;
  if (key) focusKey = key;
  if (next === "review") {
    // The timeline may have moved to a different day, even in another week.
    if (!key && weekReturnKey && reviewMode === "week") focusKey = `week-day-${day}`;
    if (focusKey?.startsWith("week-day-")) revealOnLoad = focusKey !== weekReturnKey;
    weekReturnKey = null;
  }
  return shell();
}
/* The selected day or week, as the date bar shows it. */
function periodLabel() {
  if (page === "review" && reviewMode === "week") {
    const week = weekDates();
    return weekRange(week[0], week[6]);
  }
  return shortDate(day);
}
function failureReason(error) {
  if (error.status === 0) return navigator.onLine === false ? "目前離線" : "伺服器沒有回應";
  if ([502, 503, 504].includes(error.status)) return "伺服器沒有回應";
  return error.message || "發生未預期的問題";
}
/* Component 7: the whole day/week failed and nothing is cached. */
function errorPanel(error, retrying) {
  const periodic = page !== "settings" && !(page === "timeline" && search);
  const box = el("section", null, "state error-page");
  box.setAttribute("role", "alert");
  const date = page === "review" && reviewMode === "week" ? weekDates() : [day];
  const label = window.innerWidth <= 480 ? compactDate(date)[0] : periodLabel();
  const title = periodic ? `無法載入 ${label}` : `無法載入${titles[page]}`;
  const retry = keyed(btn("重試", () => {
    focusKey = periodic ? "day-date" : null;
    return shell(true);
  }, "primary"), "retry");
  retry.id = "retry-load";
  const actions = row(retry);
  add(box, icon("warning"), tokenText("h2", retrying ? `重試後仍${title}` : title), el("p", failureReason(error), "error-reason"));
  if (periodic) add(box, el("p", retrying ? "檢查網路、VPN 與伺服器。" : "請檢查網路與伺服器連線。查看其他日期也需要連線。", "hint"));
  add(box, actions);
  if (periodic) {
    const steps = add(el("details", null, "connection-help"), el("summary", "連線檢查步驟"));
    const list = el("ol");
    for (const step of ["確認裝置已連上網路。", "若伺服器在私人網路，連上所需的 VPN 或 Wi‑Fi。", "確認 PocketLog 伺服器已啟動，再重試。"])
      add(list, el("li", step));
    add(steps, btn("收合並返回", () => {
      steps.open = false;
      retry.focus();
    }, "text-btn"), list, btn(`重新載入 ${label}`, () => retry.click(), "primary"));
    steps.addEventListener("toggle", () => {
      if (steps.open && steps.isConnected) steps.scrollIntoView({ block: "nearest" });
    });
    add(box, steps);
  }
  return box;
}
/* Component 2: exactly one status line directly below the date bar. */
function statusBanner(state) {
  const box = el("div", null, `status-banner${state ? ` status-${state.kind}` : ""}`);
  box.setAttribute("role", state?.kind === "error" ? "alert" : "status");
  if (state?.kind !== "error") box.setAttribute("aria-live", "polite");
  if (!state) {
    box.hidden = true;
    return box;
  }
  if (state.kind === "loading") {
    const spinner = el("span", null, "spinner");
    spinner.setAttribute("aria-hidden", "true");
    add(box, spinner);
  }
  add(box, add(el("span", null, "status-banner-text"), tokenText("strong", state.text),
    state.reason ? el("span", ` · ${state.reason}`, "status-reason") : null));
  if (state.action) add(box, keyed(btn(state.action, shell, "text-btn status-action"), "banner-action"));
  return box;
}
/* A page's banner slot follows the connection without another read. */
function bannerSlot(facts) {
  const n = statusBanner(bannerState({ ...facts, offline: navigator.onLine === false }));
  n.classList.add("status-banner-slot");
  n.bannerFacts = facts;
  return n;
}
function refreshBannerSlot() {
  const slot = root?.querySelector(".status-banner-slot");
  if (!slot) return false;
  const next = bannerSlot(slot.bannerFacts);
  if (slot.contains(document.activeElement)) next.querySelector("button")?.focus();
  slot.replaceWith(next);
  return true;
}
function loadingPanel() {
  const box = el("div", null, "loading-state");
  if (dated.includes(page) && !(page === "timeline" && search)) {
    box.classList.add("is-skeleton");
    const banner = statusBanner(bannerState({ loading: true, label: periodLabel() }));
    const dates = page === "review" && reviewMode === "week" ? weekDates() : [day];
    add(banner.querySelector(".status-banner-text"), el("strong", `正在載入 ${compactDate(dates)[0]}…`, "loading-short"));
    add(box, banner);
    const list = el("div", null, "skeleton-list");
    list.setAttribute("aria-hidden", "true");
    for (let i = 0; i < 3; i++) add(list, add(el("div", null, "skeleton-card"), el("i"), el("i"), el("i")));
    if (page === "timeline") {
      box.classList.add("loading-timeline");
      const requested = day;
      setTimeout(() => {
        if (page !== "timeline" || day !== requested || !box.isConnected) return;
        const message = banner.querySelector(".status-banner-text");
        const label = window.innerWidth <= 480 ? compactDate(dates)[0] : periodLabel();
        message.replaceChildren(add(el("strong", null, "slow-load"),
          el("span", `${label} 載入中`, "slow-date"), document.createTextNode(" "), el("span", "可切換日期", "slow-action")));
      }, 3500);
      const summary = add(el("div", null, "skeleton-summary"), el("i"), el("i"));
      summary.setAttribute("aria-hidden", "true");
      add(box, summary);
    }
    add(box, list);
    return box;
  }
  box.setAttribute("role", "status");
  add(box, el("span", `正在載入${titles[page]}…`), el("i"), el("i"), el("i"));
  return box;
}
function emptyState(title, text, ...actions) {
  const box = el("div", null, "empty");
  add(box, el("h2", title), el("p", text));
  if (actions.some(Boolean)) add(box, row(...actions));
  return box;
}
const dated = ["timeline", "review"];
// The journal is retained permanently; this only bounds the date picker.
const JOURNAL_START = "2020-01-01";
function setDay(next) {
  day = next;
  return shell();
}
async function shell(retry = false) {
  stickyHeaderObserver?.disconnect();
  rememberReadingPosition();
  displayedReadingKey = null;
  const positionKey = readingKey();
  const seq = ++renderSeq;
  timelineInspector = null;
  if (page !== "timeline") inspectedCard = null;
  clearInterval(timelineWatch);
  const key = focusKey || document.activeElement?.dataset?.key || null;
  const reveal = revealOnLoad;
  focusKey = null;
  revealOnLoad = false;
  mounted = [];
  refreshAsk = null;
  root.replaceChildren();
  const nav = el("nav");
  nav.setAttribute("aria-label", "主要導覽");
  const home = add(el("div", null, "nav-brand"), logo());
  add(nav, home);
  Object.keys(titles).forEach((id) => {
    const b = keyed(
      btn("", () => go(id), page === id ? "active" : ""),
      `nav-${id}`,
    );
    add(b, icon(id), el("span", titles[id]));
    b.setAttribute("aria-label", titles[id]);
    if (page === id) b.setAttribute("aria-current", "page");
    add(nav, b);
  });
  const main = el("main", null, `main-${page}`);
  main.id = "main";
  main.tabIndex = -1;
  add(root, nav, main);
  const head = el("header", null, "top");
  const searching = page === "timeline" && !!search;
  if (searching) head.classList.add("search-top");
  // Row 1: back (search only) · title · search and a quiet refresh.
  const topRow = el("div", null, "top-row");
  if (searching) {
    const back = keyed(btn("", closeSearch, "back-btn"), "search-close");
    back.id = "search-back";
    back.setAttribute("aria-label", "返回時間軸");
    add(back, icon("back"), el("span", "返回"));
    add(topRow, back);
  } else if (page === "timeline" && searchReturn) {
    const back = keyed(btn("", returnToSearch, "back-btn"), "search-return");
    back.id = "search-return";
    add(back, icon("back"), el("span", "返回搜尋結果"));
    add(topRow, back);
  }
  const heading = el("div", null, "top-title");
  add(heading, el("h1", searching ? "搜尋活動" : titles[page]));
  add(topRow, heading);
  const today = journalDate(),
    oldest = JOURNAL_START;
  const actions = el("div", null, "top-actions");
  if (page === "timeline" && !searching) {
    const open = keyed(iconBtn("search", "搜尋活動", openSearch, "search-open"), "search-toggle");
    open.id = "search-open";
    add(actions, open);
  }
  if (!searching)
    add(actions, keyed(iconBtn("refresh", "重新整理", async () => {
      const workspace = await api("/v1/workspace");
      const provider = await api("/v1/ai");
      live(seq);
      prefs = workspace;
      ai = provider;
      await shell();
    }, "refresh-btn quiet-icon"), "refresh"));
  if (actions.childElementCount) add(topRow, actions);
  add(head, topRow);
  // Row 2: ‹ 前一天 · date · 後一天 › · 今天 (no date pager on the search screen).
  const controls = el("div", null, "row top-controls");
  let compactBar = null;
  if (dated.includes(page) && !searching) {
    const weekly = page === "review" && reviewMode === "week";
    const step = weekly ? 7 : 1;
    const unit = weekly ? "週" : "天";
    const prev = keyed(btn("", () => setDay(shift(day, -step) < oldest ? oldest : shift(day, -step)), "day-step"), "day-prev");
    add(prev, icon("prev"), el("span", `前一${unit}`, "day-step-text"));
    prev.disabled = day <= oldest;
    const next = keyed(btn("", () => setDay(shift(day, step) > today ? today : shift(day, step)), "day-step"), "day-next");
    add(next, el("span", `後一${unit}`, "day-step-text"), icon("next"));
    next.disabled = weekly ? weekDates().at(-1) >= today : day >= today;
    // The native date input renders in the browser's locale (11/16/2026). Show a
    // zh-TW label and open the picker of a visually hidden input instead.
    const week = weekDates();
    const label = weekly ? weekRange(week[0], week[6]) : shortDate(day);
    const picker = el("span", null, "date-picker");
    const input = el("input");
    input.type = "date";
    input.value = day;
    input.min = oldest;
    input.max = today;
    input.tabIndex = -1;
    input.setAttribute("aria-hidden", "true");
    const date = keyed(btn(label, () => {
      try {
        input.showPicker();
      } catch {
        input.focus();
      }
    }, "date-button"), "day-date");
    date.setAttribute("aria-label", `${label}，選擇日期`);
    // 12月9日 and （週三） (or 12月7日 – 13日) each stay on one line; only the gaps can wrap.
    const match = weekly ? null : label.match(/^(.*?)(（[^）]+）)$/);
    if (match) date.replaceChildren(el("span", match[1], "date-day"), el("span", match[2], "date-weekday"),
      el("span", day.slice(5).replace("-", "/"), "date-short"));
    else if (weekly) date.replaceChildren(tokenText("span", label, "date-full"),
      el("span", compactDate(week).join(""), "date-short"));
    else date.replaceChildren(...tokenText("span", label).childNodes);
    input.onchange = () =>
      safe(async () => {
        if (input.value >= input.min && input.value <= input.max) {
          focusKey = "day-date";
          await setDay(input.value);
        }
      });
    add(picker, date, input);
    // 回顧: the 日/週 segment comes first, then the date navigation (same as Android).
    if (page === "review")
      add(controls, segmented("回顧範圍", [["day", "日"], ["week", "週"]], reviewMode, async (id) => {
        reviewMode = id;
        await shell();
      }, "review-mode"));
    add(controls, add(el("div", null, "date-nav"), prev, picker, next));
    // The compact row: same actions, short date, full accessible names.
    compactBar = el("div", null, "compact-bar");
    compactBar.setAttribute("role", "group");
    compactBar.setAttribute("aria-label", "日期與搜尋");
    const twin = (source, key, ...content) => {
      const b = keyed(btn("", () => source.click(), source.className), key);
      add(b, ...content);
      b.disabled = source.disabled;
      return b;
    };
    const cPrev = twin(prev, "compact-prev", icon("prev"));
    cPrev.setAttribute("aria-label", `前一${unit}`);
    const cNext = twin(next, "compact-next", icon("next"));
    cNext.setAttribute("aria-label", `後一${unit}`);
    const cDate = twin(date, "compact-date", ...compactDate(weekly ? week : [day]).map((t) => el("span", t, "nowrap")));
    cDate.classList.add("compact-date");
    cDate.setAttribute("aria-label", `${label}，選擇日期`);
    // After opening a search result, 返回搜尋結果 stays reachable from mid-page too.
    if (page === "timeline" && searchReturn) {
      const cBack = keyed(iconBtn("back", "返回搜尋結果", returnToSearch, "compact-back"), "compact-return");
      cBack.id = "compact-return";
      add(compactBar, cBack);
    }
    add(compactBar, cPrev, cDate, cNext);
    if (page === "timeline") {
      const cSearch = keyed(iconBtn("search", "搜尋活動", openSearch, "search-open"), "compact-search");
      cSearch.id = "compact-search";
      add(compactBar, cSearch);
    }
    if (day !== today && !(weekly && week.includes(today))) {
      add(controls, keyed(btn(weekly ? "本週" : "今天", () => setDay(today), "today-btn"), "day-today"));
      controls.classList.add("has-today");
    }
  }
  if (controls.childElementCount) add(head, controls);
  if (compactBar) add(head, compactBar);
  const body = el("div", null, "page");
  body.setAttribute("aria-busy", "true");
  add(body, loadingPanel());
  add(main, head, body);
  stickyHeaderObserver?.observe(head);
  stickyHeaderObserver?.observe(nav);
  fitChrome(head);
  fitChrome(nav);
  restoreFocus(key);
  // The placeholder has no matching card anchor. Show its status until the
  // requested day's own reading position can be restored from actual cards.
  if (page === "timeline" && !searching) window.scrollTo(0, 0);
  const content = el("div", null, `page page-${page}`);
  try {
    await pages[page](content, seq);
    live(seq);
    body.replaceWith(content);
    const offline = $("#offline");
    if (offline) offline.hidden = navigator.onLine !== false || !!root.querySelector(".status-banner-slot");
    mounted.forEach((fn) => fn());
    // #main only holds focus as a placeholder while a card was missing (restoreFocus fallback).
    if (!root.contains(document.activeElement) || document.activeElement === document.body || document.activeElement === main)
      restoreFocus(key, true);
    restoreReadingPosition(positionKey);
    syncCompactBar();
    settleChromeFocus(key);
    if (key === "search-q" || key === "search-results") restoreFocus(key, true);
    // The result summary is centred so neither the sticky bar nor the phone tab bar hides it.
    if (key === "search-results") root.querySelector('[data-key="search-results"]')?.scrollIntoView({ block: "center" });
    if (key?.startsWith("search-card-")) restoreFocus(key, true);
    if (reveal && key) {
      // Reveal a newly selected card or date unless focus moved during loading.
      const n = focusTarget(key);
      if (n && n === document.activeElement) {
        n.scrollIntoView({ block: "center" });
        if (n.matches(".activity")) clearActivityHeader(n);
      }
    }
    displayedReadingKey = positionKey;
  } catch (e) {
    if (e === STALE || seq !== renderSeq) return;
    body.replaceWith(errorPanel(e, retry === true));
    restoreFocus("retry");
  }
}
const EMPTY_DAY = {
  cards: [],
  activities: [],
  checkins: [],
  reflections: [],
  truncated: false,
};
/* Timeline reads for several journal days. Legacy review records are only read
   when a caller (the JSON export) needs them. */
async function loadDays(dates, seq, withReviews = true) {
  const today = journalDate();
  const days = await Promise.all(
    dates.map(async (date) => {
      if (date > today) return { date, ...EMPTY_DAY };
      // Only the on-screen comparison tolerates a missing response. Never export it as an empty day.
      const data = withReviews ? await api(pathFor(date)) : await soft(pathFor(date));
      if (!Array.isArray(data?.cards)) {
        if (withReviews) throw new Error("每日記錄不完整，無法匯出。");
        return { date, ...EMPTY_DAY, unavailable: true };
      }
      return { date, ...data };
    }),
  );
  if (!withReviews) {
    live(seq);
    return { days, cards: days.flatMap((d) => d.cards), reviews: [], reviewsTruncated: false };
  }
  const [from] = windowFor(dates[0]);
  const last = dates.filter((d) => d <= today).at(-1) || dates[0];
  const [, to] = windowFor(last);
  const reviewResponse = await api(`/v1/reviews?from_ms=${from}&to_ms=${to}`);
  const reviews = reviewResponse.records;
  live(seq);
  return { days, cards: days.flatMap((d) => d.cards), reviews, reviewsTruncated: reviewResponse.truncated === true };
}
function visibleDates() {
  return weekDates().filter((d) => d >= JOURNAL_START);
}

/* ---------- timeline ---------- */
function watchTimeline(parent, days, seq) {
  const date = day, watchToday = date === journalDate();
  const snapshot = days.find(d => d.date === date);
  if (!snapshot) return;
  const fingerprint = data => JSON.stringify([data.cards, data.truncated === true, data.context_pending === true]);
  const baseline = fingerprint(snapshot);
  const banner = el("div", null, "callout");
  banner.hidden = true;
  const status = el("p");
  status.id = "timeline-update-status";
  status.setAttribute("role", "status");
  let reading = false;
  const current = () => seq === renderSeq && page === "timeline" && banner.isConnected;
  const reload = keyed(btn("載入更新", async () => {
    if (!current()) return;
    const [nextPrefs, nextAi] = await Promise.all([
      api("/v1/workspace", null, undefined, current),
      api("/v1/ai", null, undefined, current),
    ]);
    if (!current()) return;
    prefs = nextPrefs; ai = nextAi;
    const sameDay = !watchToday || date === journalDate();
    const viewport = root.querySelector(".timeline-panel .timeline-window");
    const position = { x: scrollX, y: scrollY, top: viewport?.scrollTop, left: viewport?.scrollLeft };
    if (!sameDay) day = journalDate();
    focusKey = "timeline-content";
    const expectedRender = renderSeq + 1;
    await shell();
    if (renderSeq !== expectedRender || page !== "timeline" || !sameDay) return;
    const updated = root.querySelector(".timeline-panel .timeline-window");
    if (updated && position.top !== undefined) {
      updated.scrollTop = position.top; updated.scrollLeft = position.left;
    }
    window.scrollTo(position.x, position.y);
  }), "timeline-load-updates");
  const cadence = el("p", watchToday
    ? "保持連線並停留在今日時間軸，頁面會每 2 分鐘檢查一次。完成時間取決於伺服器。"
    : "完成時間取決於伺服器。過去的日期不會自動檢查，請稍後再試。", "hint");
  add(banner, add(el("div"), status, cadence), reload);
  add(parent, banner);
  const show = (message, warning = false) => {
    const waiting = !!message && message === pendingMessage;
    cadence.hidden = !waiting;
    const label = waiting || warning ? "重新檢查" : "載入更新";
    if (reload.textContent !== label) reload.textContent = label;
    if (status.textContent !== message) status.textContent = message;
    // Inserting a newly visible banner above the stream changes the scroll offset
    // and the reload anchor. Keep the action reachable at the end during a read.
    if (banner.hidden && message && scrollY > 0 && parent.querySelector(".dashboard")) parent.append(banner);
    banner.className = warning ? "callout update-notice warn" : "callout update-notice";
    banner.classList.toggle("waiting", waiting);
    reload.classList.toggle("primary", waiting);
    banner.hidden = !message;
    const refresh = parent.closest("main")?.querySelector(".refresh-btn");
    if (refresh) {
      if (message) refresh.setAttribute("aria-describedby", status.id);
      else refresh.removeAttribute("aria-describedby");
    }
  };
  const pendingMessage = snapshot.context_pending === true
    ? (snapshot.cards.length ? "還有畫面待整理。" : "畫面已收到，活動卡待整理") : "";
  show(pendingMessage);
  if (!watchToday) return;
  mounted.push(() => {
    timelineWatch = setInterval(async () => {
      if (!current() || reading || document.visibilityState !== "visible" ||
          navigator.onLine === false || $("dialog[open]") ||
          document.activeElement?.matches("input,textarea,select,[contenteditable=true]")) return;
      if (date !== journalDate()) {
        show("新的一天開始了；畫面仍是先前的日期。按「載入更新」前往今天。");
        return;
      }
      reading = true;
      try {
        const latest = await api(pathFor(date), null, undefined, current);
        if (!current()) return;
        show(fingerprint(latest) !== baseline
          ? "有新的活動卡或更新。準備好時按「載入更新」。" : pendingMessage);
      } catch (error) {
        if (current()) show("暫時無法檢查新的活動；畫面保留先前的內容。可稍後按「重新檢查」重試。", true);
      } finally { reading = false; }
    }, 120000);
  });
}
function openSearch() {
  search = { q: "", days: 7, category: "", cards: [], cursor: null, scanned: 0, done: false, error: "", ran: false, originDay: day, originFilter: filter, originView: view, originBreakdown: breakdownOpen };
  searchReturn = null;
  focusKey = "search-q";
  return shell();
}
function closeSearch() {
  if (search?.originDay) {
    day = search.originDay;
    filter = search.originFilter;
    view = search.originView;
    breakdownOpen = search.originBreakdown;
  }
  search = null;
  searchReturn = null;
  focusKey = "search-toggle";
  return shell();
}
/* A result opens its timeline day with that card focused; 返回搜尋結果 comes back. */
function openSearchResult(c) {
  searchReturn = { search, resultKey: "search-" + cardKey(c) };
  search = null;
  day = timelineDayOf(c.start_ms);
  if (filter && c.category !== filter) filter = null;
  focusKey = cardKey(c);
  revealOnLoad = true;
  return shell();
}
function returnToSearch() {
  if (!searchReturn) return shell();
  search = searchReturn.search;
  focusKey = searchReturn.resultKey;
  searchReturn = null;
  return shell();
}
async function timelinePage(parent, seq) {
  // The search screen is anchored to now and reads nothing for the selected day.
  if (search) { searchPanel(parent); return; }
  const [data, control, devices] = await Promise.all([
    api(pathFor(day)),
    soft("/v1/collection"),
    soft("/v1/devices"),
  ]);
  live(seq);
  const days = [{ date: day, ...data }];
  const cards = data.cards;
  if (day <= journalDate()) knownDays.set(day, cards.length);
  const pending = cards.filter((c) => c.pending_context === true).length;
  const status = captureStatus({
    paused: control ? control.paused : null,
    devices: devices ? devices.devices : null,
    ai,
    pending,
    contextPending: data.context_pending === true,
    now: Date.now(),
  });
  // An empty past day looks up its nearest recorded day before rendering (one read).
  const history = !cards.length && day < journalDate() && data.context_pending !== true ? await nearestRecorded(day) : null;
  live(seq);
  add(parent, bannerSlot({ partial: data.truncated === true, label: shortDate(day) }));
  // 「目前：…」 describes the phone now, so it only appears on today's timeline.
  const showStatus = day === journalDate();
  const stream = el("div", null, "day-stream");
  const shown = cards.filter((c) => !filter || c.category === filter);
  const displayCards = replayPeriods(shown);
  const tools = el("div", null, "timeline-tools");
  // One compact category filter; only categories present that day (plus an active one).
  const present = new Set(cards.map((c) => c.category));
  const filterSelect = keyed(el("select", null, "category-filter"), "category-filter");
  filterSelect.setAttribute("aria-label", "依分類篩選");
  [["", "全部分類"], ...prefs.categories.filter((c) => present.has(c.id) || c.id === filter).map((c) => [c.id, c.name])]
    .forEach(([id, name]) => {
      const o = el("option", name);
      o.value = id;
      add(filterSelect, o);
    });
  filterSelect.value = filter || "";
  filterSelect.onchange = () =>
    safe(async () => {
      filter = filterSelect.value || null;
      focusKey = "category-filter";
      await shell();
    });
  if (cards.length)
    add(stream, add(tools, add(
      el("div", null, "tool-buttons"),
      segmented("呈現方式", [["list", "清單"], ["grid", "時間表"]], currentView(), async (id) => {
        view = id;
        await shell();
        if (id === "grid" && !inspectorMedia.matches) {
          const viewport = root.querySelector(".timeline-window");
          if (viewport && viewport.getBoundingClientRect().top > innerHeight / 2) {
            viewport.scrollIntoView({ block: "start" });
            clearActivityHeader(viewport);
            viewport.querySelector(".event")?.focus({ preventScroll: true });
          }
        }
      }, "view"),
    ), filterSelect));
  if (cards.length && currentView() === "grid") add(stream, el("p", "左側色條為實際時長，卡片高度依文字調整。", "hint schedule-key"));
  let markNear = null;
  const grid = el("div", null, "dashboard"),
    left = el("section", null, "timeline-panel"),
    aside = el("aside");
  keyed(left, "timeline-content");
  left.tabIndex = -1;
  left.setAttribute("aria-label", "活動時間軸");
  aside.setAttribute("aria-label", "活動詳情");
  if (!cards.length && data.context_pending === true) {
    inspectedCard = null;
    watchTimeline(left, days, seq);
    left.classList.add("pending-day");
    if (showStatus) add(left, statusLine(status.kind === "processing"
      ? { ...status, text: "查看記錄設定" } : status));
    add(parent, left);
    return;
  }
  watchTimeline(parent, days, seq);
  if (cards.length) {
    grid.classList.add("with-overview");
    const summary = daySummary(cards, showStatus ? status : null);
    if (displayCards.length) add(summary.querySelector(".landscape"), el("span", `${displayCards.length}\u00a0張`, "landscape-count"));
    const jump = keyed(btn(displayCards.length ? "" : "到結果", () => {
      const target = left.querySelector(".activity, .event, button") || left;
      target.focus({ preventScroll: true });
      // Keep the complete summary controls in view when they fit above a full
      // first card. An expanded breakdown or a side inspector stays independent.
      const anchor = target.closest(".activity-item") || target;
      const summaryTop = holder.getBoundingClientRect().top;
      const first = anchor.getBoundingClientRect();
      const compact = !details?.open && summaryTop < tools.getBoundingClientRect().top
        && first.bottom - summaryTop < innerHeight / 2;
      const start = target.matches(".event") ? target : compact ? holder : tools.offsetHeight < innerHeight / 4 ? tools : anchor;
      start.scrollIntoView({ block: "start" });
      clearActivityHeader(start);
    }, "activity-jump"), "jump-activity");
    if (displayCards.length) {
      add(jump, el("span", "↓ ", "jump-arrow"), el("span", "跳至首張", "jump-label"),
        el("span", " · ", "jump-divider"), el("span", `${displayCards.length} 張`, "jump-count"));
      jump.title = "跳至第一張活動卡";
      jump.querySelector(".jump-arrow").setAttribute("aria-hidden", "true");
      jump.setAttribute("aria-label", `跳至首張 · ${displayCards.length} 張活動卡`);
    }
    const holder = el("div", null, "summary-actions");
    const details = summary.querySelector(".breakdown");
    markNear = () => {
      const first = left.querySelector(".activity, .event");
      if (!first || !jump.isConnected) return;
      const bar = $("nav")?.getBoundingClientRect();
      const limit = bar && bar.top > innerHeight / 2 ? bar.top : innerHeight;
      // Measured from the top of the page, so scrolling never makes the control come and go.
      jump.classList.toggle("is-near", first.getBoundingClientRect().bottom + scrollY <= limit);
    };
    if (details) {
      details.before(holder);
      add(holder, details, jump);
      const connected = summary.querySelector(".status-ok");
      if (connected) add(holder, connected);
    } else add(summary, jump);
    add(grid, summary);
  }
  add(grid, add(stream, left), aside);
  if (markNear && typeof ResizeObserver !== "undefined") {
    const observer = new ResizeObserver(() => left.isConnected ? markNear() : observer.disconnect());
    observer.observe(left);
    observer.observe(grid.firstElementChild);
    observer.observe(document.documentElement);
  }
  add(parent, grid);
  if (!cards.length) {
    add(left, day === journalDate() ? todayOnboarding(status) : emptyDay(history));
  } else if (!shown.length) {
    add(
      left,
      emptyState(
        `這一天沒有「${styleFor(filter).name}」的活動`,
        "其他分類仍有記錄。",
        btn(
          "顯示全部分類",
          async () => {
            filter = null;
            focusKey = "category-filter";
            await shell();
          },
          "primary",
        ),
      ),
    );
  } else if (currentView() === "list") {
    // Separate cards, not rows inside one panel.
    left.classList.add("list-mode");
    activityList(left, displayCards, cards);
    if (!filter) add(left, el("p", "空白時段沒有記錄，不代表沒有活動。", "hint gap-note"));
  } else {
    // The schedule grows with the page; the page scrolls, never a nested box.
    // Unrecorded hours are already collapsed, so the first card sits near the top.
    const viewport = el("div", null, "timeline-window");
    viewport.setAttribute("role", "group");
    viewport.setAttribute("aria-label", `${dayTitle(day)}的時間表`);
    add(viewport, track(days[0], displayCards));
    add(left, viewport);
  }
  installTimelineInspector(aside, left, displayCards, cards);
}
/* Today with nothing yet keeps the start-recording onboarding card. */
function todayOnboarding(status) {
  const action =
    status.target === "start"
      ? keyed(btn("連接手機開始記錄", () => onboard(2), "primary"), "empty-start")
      : status.kind === "no-ai"
        ? keyed(btn("設定 AI", () => go("settings", "settings-ai"), "primary"), "empty-ai")
        : null;
  const guidance = {
    start: "先建立裝置金鑰，再到手機授權記錄。連線本身不會啟動擷取。",
    devices: "請在「連線與裝置」建立新金鑰，並在手機上重新連線。",
    ai: "不使用 AI 也能記錄。請確認手機已開啟自動記錄並完成同步。",
    record: status.kind === "paused" ? "所有裝置已暫停上傳。可到設定恢復接收記錄。" : "請在手機確認自動記錄是否開啟，並查看「同步診斷」有沒有待傳時段。",
  };
  const box = emptyState("今天還沒有活動卡", guidance[status.target], action,
    day > JOURNAL_START ? btn("查看前一天", () => { focusKey = "day-date"; return setDay(shift(day, -1)); }, action ? "quiet" : "primary") : null);
  add(box, statusLine(status));
  return box;
}
/* The nearest earlier recorded day within NEAREST_LOOKBACK_DAYS. Data this tab already
   read answers it when every day in between is known; otherwise one bounded read.
   An incomplete or failed read must not be described as an empty week. */
async function nearestRecorded(date) {
  const known = nearestRecordedDay(date, knownDays, shift(date, -NEAREST_LOOKBACK_DAYS));
  if (known) {
    let between = shift(known, 1);
    while (between < date && knownDays.get(between) === 0) between = shift(between, 1);
    if (between === date) return { nearest: known };
  }
  const path = nearestLookupPath(date);
  if (!path) return null;
  const page = await soft(path);
  if (!page || !Array.isArray(page.cards)) return null;
  for (const c of page.cards) {
    const d = timelineDayOf(c.start_ms);
    if (d < date) knownDays.set(d, Math.max(1, knownDays.get(d) || 0));
  }
  return {
    nearest: nearestFromActivities(date, page.cards, !page.next_cursor),
    empty: !page.next_cursor && !page.cards.length,
  };
}
/* Component 6: a past day without records. Never implies zero activity. */
function emptyDay(history) {
  const nearest = history?.nearest;
  const primary = nearest
    ? keyed(btn(`查看前次記錄（${shortDate(nearest, false)}）`, () => { focusKey = "day-date"; return setDay(nearest); }, "primary"), "empty-nearest")
    : keyed(btn("選其他日期", () => root.querySelector('[data-key="day-date"]').click(), "primary"), "empty-date");
  primary.id = nearest ? "empty-nearest" : "empty-date";
  const week = keyed(btn("看這一週的回顧", () => { reviewMode = "week"; return go("review", `week-day-${day}`); }, "text-btn"), "empty-week");
  week.id = "empty-week";
  const box = emptyState("這天沒有記錄", "伺服器無記錄，不代表沒有活動。", primary, week);
  if (day > JOURNAL_START) {
    const first = shift(day, -NEAREST_LOOKBACK_DAYS);
    const range = [first < JOURNAL_START ? JOURNAL_START : first, shift(day, -1)];
    const note = nearest ? "前次記錄查找範圍" : history?.empty
      ? first < JOURNAL_START ? "先前也沒有記錄" : `前 ${NEAREST_LOOKBACK_DAYS} 天也沒有記錄`
      : "尚未確認前次記錄";
    const dates = range.map(d => compactDate([d])[0]).join("–");
    box.querySelector(".row").before(tokenText("p", `${note}（${dates}）`, "hint"));
  }
  if (nearest) {
    primary.setAttribute("aria-label", `前往最近有記錄的一天：${shortDate(nearest)}`);
  }
  return box;
}
// Preserve the disclosure on date/search round trips so the reading anchor stays stable.
let breakdownOpen;
function landscape(label, value) {
  return add(el("div", null, "landscape"), el("span", label),
    el("strong", value.replaceAll(" 小時", "\u00a0小時").replaceAll(" 分", "\u00a0分")),
    el("span", "04:00 起算"));
}
function daySummary(cards, status = null) {
  const m = metrics(cards);
  const box = el("section", null, "day-summary");
  box.setAttribute("aria-label", "這一天的摘要");
  const total = landscape("僅計記錄時段", duration(m.total));
  total.firstChild.className = "total-label-full";
  total.firstChild.after(el("span", "記錄", "total-label-short"));
  add(box, total);
  // Match the overview and Android: one winning category per instant.
  const attributed = attributedCategoryTotals(cards, 0, Number.MAX_SAFE_INTEGER);
  const entries = Object.entries(attributed).filter(([, ms]) => ms > 0).sort((a, b) => b[1] - a[1]);
  if (entries.length) {
    const parts = entries.map(([id, ms]) => ({ name: styleFor(id).name, color: styleFor(id).color, ms }));
    const bar = el("div", null, "stack day-stack");
    bar.setAttribute("aria-hidden", "true");
    const legend = el("ul", null, "stack-legend");

    for (const part of parts) {
      const seg = el("i");
      seg.style.setProperty("flex-grow", String(part.ms));
      seg.style.setProperty("--cat", part.color);
      add(bar, seg);
      const item = el("li");
      item.style.setProperty("--cat", part.color);
      add(item, el("i", null, "dot"), el("span", part.name), el("small", duration(part.ms)));
      add(legend, item);
    }
    const details = el("details", null, "breakdown");
    details.open = breakdownOpen ?? inspectorMedia.matches;
    details.ontoggle = () => {
      if (!details.isConnected) return;
      const expanded = details.open && !breakdownOpen;
      breakdownOpen = details.open;
      // Keep the toggle and its new content together on a tall, narrow summary.
      if (expanded && !inspectorMedia.matches && box.offsetHeight > innerHeight * .42) {
        const anchor = details.querySelector("summary");
        anchor.scrollIntoView({ block: "start" });
        clearActivityHeader(anchor);
      }
    };
    const leading = parts[0];
    const lead = el("span", `最多　${leading.name} · ${duration(leading.ms)}`, "leading-category");
    lead.title = lead.textContent;
    add(details, add(el("summary"), el("span", "分類明細", "summary-full"), el("span", "明細", "summary-short"), bar, lead), legend);
    if (m.categoryTotal > m.total) {
      const reduced = Object.keys(m.totals).filter(id => m.totals[id] > (attributed[id] || 0));
      const subject = reduced.length === 1 ? `${styleFor(reduced[0]).name}計入 ${duration(attributed[reduced[0]] || 0)}，` : "總計";
      add(box, tokenText("p", `${subject}已扣除重疊 ${duration(m.categoryTotal - m.total)}`, "day-footnote overlap-note"));
      for (const [id, ms] of Object.entries(m.totals)) {
        const kept = attributed[id] || 0;
        if (ms > kept) add(details, tokenText("p", `${styleFor(id).name} ${duration(ms)}，扣除重疊 ${duration(ms - kept)}，計入 ${duration(kept)}。`, "day-footnote"));
      }
      add(details, add(el("details", null, "overlap-rule"), el("summary", "如何計算重疊？"),
        el("p", "重疊時段只算一次，依序採用手動修正、畫面記錄、摘要、App 使用時段。同級時採用較晚開始的活動。", "day-footnote")));
    }
    const description = el("span", parts.length > 4 ? `共 ${parts.length} 個分類，展開查看各分類時長` : parts.map(p => `${p.name} ${duration(p.ms)}`).join("，"), "sr-only");
    description.id = "day-breakdown-description";
    details.querySelector("summary").setAttribute("aria-describedby", description.id);
    add(box, details, description);
  }
  if (pastDayReplayNote(cards)) add(box, tokenText("p", "回放副本最多保留 24 小時，這天的卡片沒有回放", "day-footnote day-replay-note"));
  if (status) add(box, statusLine(status));
  return box;
}
/* Consecutive app-only cards of one app with at most five minutes between them become
   one card `N 次 · 時長`; the detail lists every visit. Never mutates the input. */
function collapseAppOnly(cards, gapMs = 300000) {
  const out = [];
  for (const c of [...cards].sort((a, b) => a.start_ms - b.start_ms)) {
    const last = out.at(-1);
    const lastCard = last?.members ? last.members.at(-1) : last;
    const joinable = (x) => x && x.source === "app_only" && x.pending_context !== true;
    if (joinable(c) && joinable(lastCard) && lastCard.app === c.app && c.start_ms - Math.max(lastCard.end_ms, lastCard.start_ms) <= gapMs) {
      if (last.members) {
        last.members.push(c);
        last.end_ms = Math.max(last.end_ms, c.end_ms);
      } else {
        out[out.length - 1] = {
          ...last, members: [last, c], end_ms: Math.max(last.end_ms, c.end_ms),
          protected_screen: last.protected_screen === true || c.protected_screen === true,
        };
      }
      continue;
    }
    out.push(c);
  }
  return out;
}
// Same balanced 15–30 minute runs as Android TimelineMath.displayGroups. Details retain
// each original visit and editing stays on the individual cards for mixed periods.
function automaticPeriod(c) {
  return c.source !== "user" && !c.pending_edit && c.end_ms - c.start_ms <= 30 * 60000 &&
    !(c.capture_gaps || []).some(g => g.end_ms - g.start_ms >= 15 * 60000);
}
function replayPeriods(cards) {
  const minimum = 15 * 60000, maximum = 2 * minimum;
  const ordered = [...cards].sort((a, b) => a.start_ms - b.start_ms);
  const periods = [];
  let head = 0;
  while (head < ordered.length) {
    let stop = head + 1, end = ordered[head].end_ms;
    while (automaticPeriod(ordered[head]) && stop < ordered.length && automaticPeriod(ordered[stop]) && ordered[stop].start_ms - end < minimum) {
      end = Math.max(end, ordered[stop++].end_ms);
    }
    if (end - ordered[head].start_ms <= maximum || head + 1 === stop) {
      periods.push(stop === head + 1 ? ordered[head] : replayPeriod(ordered.slice(head, stop)));
      head = stop;
      continue;
    }
    // Optimize across the run: fewest short spans, fewest periods, then balanced lengths.
    const n = stop - head;
    const short = new Int32Array(n + 1), count = new Int32Array(n + 1), cost = new Float64Array(n + 1);
    const cut = new Int32Array(n);
    for (let i = n - 1; i >= 0; i--) {
      const from = ordered[head + i].start_ms;
      let until = from;
      for (let j = i + 1; j <= n; j++) {
        until = Math.max(until, ordered[head + j - 1].end_ms);
        const length = until - from;
        if (length > maximum && j > i + 1) break;
        const shorts = short[j] + Number(length < minimum), groups = count[j] + 1;
        const score = cost[j] + length * length;
        if (!cut[i] || shorts < short[i] || (shorts === short[i] &&
            (groups < count[i] || (groups === count[i] && score < cost[i])))) {
          short[i] = shorts;
          count[i] = groups;
          cost[i] = score;
          cut[i] = j;
        }
      }
    }
    for (let i = 0; i < n; i = cut[i]) {
      periods.push(cut[i] === i + 1 ? ordered[head + i] : replayPeriod(ordered.slice(head + i, head + cut[i])));
    }
    head = stop;
  }
  return periods;
}
function replayPeriod(members) {
  const first = members[0];
  const ranges = members.flatMap(c => capturedIntervals(c)).sort((a, b) => a.start_ms - b.start_ms);
  const gaps = [];
  let end = first.start_ms;
  for (const range of ranges) {
    if (end < range.start_ms) gaps.push({ start_ms: end, end_ms: range.start_ms });
    end = Math.max(end, range.end_ms);
  }
  const until = Math.max(...members.map(m => m.end_ms));
  if (end < until) gaps.push({ start_ms: end, end_ms: until });
  const apps = [...new Set(members.map(m => m.app))];
  const titles = [...new Set(members.map(cardTitle))];
  // Name the period after its longest activity. An app name repeats on every card of a busy day.
  const spent = c => capturedIntervals(c).reduce((ms, range) => ms + range.end_ms - range.start_ms, 0);
  const main = cardTitle(members.reduce((best, c) => spent(c) > spent(best) ? c : best));
  const others = titles.filter(title => title !== main);
  const sameAppVisits = collapseAppOnly(members).length === 1;
  return {
    id: first.id, start_ms: first.start_ms, end_ms: until, members,
    title: others.length ? `${main}，另\u00a0${others.length}\u00a0項` : main,
    app: apps.length === 1 ? first.app : "", summary: others.length ? `另有：${others.slice(0, 2).join("、")}${others.length > 2 ? `等 ${others.length} 項` : ""}` : "",
    category: members.every(m => m.category === first.category) ? first.category : null,
    screen_derived: true, capture_gaps: gaps, sameAppVisits,
    has_replay: members.some(m => m.has_replay !== false),
    pending_context: members.some(m => m.pending_context), protected_screen: members.some(m => m.protected_screen),
  };
}
function cardKey(c) {
  return c.members ? `period-${c.id}-${c.start_ms}-${c.end_ms}` : `card-${c.id}-${c.start_ms}`;
}
function openCard(c) {
  if (page === "timeline" && inspectorMedia.matches && timelineInspector) {
    if (timelineInspector.key === cardKey(c)) timelineInspector.reset(true);
    else timelineInspector.open(c, true);
  } else editCard(c);
}
function installTimelineInspector(aside, left, cards, dayCards) {
  const context = `${day}:${filter || ""}`;
  const seq = renderSeq;
  const mark = (key) => {
    left.querySelectorAll("button.activity, button.event").forEach((b) => {
      const selected = b.dataset.key === key;
      b.classList.toggle("is-selected", selected);
      if (inspectorMedia.matches && !b.hasAttribute("aria-expanded")) b.setAttribute("aria-pressed", String(selected));
      else b.removeAttribute("aria-pressed");
      if (selected) b.setAttribute("aria-controls", "activity-inspector");
      else b.removeAttribute("aria-controls");
    });
  };
  const reset = (focus) => {
    const origin = inspectedCard?.trigger || inspectedCard?.key;
    inspectedCard = null;
    mark(null);
    aside.classList.remove("inspecting");
    aside.parentElement?.classList.remove("has-inspection");
    aside.replaceChildren(
      add(el("div", null, "inspector-hint"),
        el("p", cards.length ? "選擇詳情，查看或修改活動。" : "有活動卡時，可在這裡查看與修改。", "muted")),
    );
    if (focus) restoreFocus(origin, true);
  };
  const open = (c, focus, group = null, returnKey = null) => {
    const key = cardKey(group ?? c);
    inspectedCard = { key, context, displayed: cardKey(c) };
    mark(key);
    aside.classList.add("inspecting");
    aside.parentElement?.classList.add("has-inspection");
    const box = el("section", null, "activity-inspector");
    box.id = "activity-inspector";
    box.style.setProperty("--cat", styleFor(c.category).color);
    const current = () => seq === renderSeq && box.isConnected;
    const closeDetail = () => {
      if (group) {
        open(group, false);
        restoreFocus(returnKey);
      } else reset(true);
    };
    box.addEventListener("keydown", (event) => {
      if (event.key !== "Escape" || event.defaultPrevented || event.isComposing) return;
      event.preventDefault();
      if (!event.repeat) closeDetail();
    });
    const closer = keyed(iconBtn("close", "關閉活動詳情", closeDetail, "quiet-icon"), "inspector-close");
    const title = el("h2", cardTitle(c), "detail-title");
    title.tabIndex = -1;
    const body = el("div", null, "inspector-body");
    cardDetail(body, c, {
      openVisit: (visit, visitKey) => open(visit, true, c, visitKey),
      current,
      saved: async (key) => {
        focusKey = key;
        await shell();
        announceSaved(document.querySelector("#activity-inspector"));
      },
    });
    const amount = aside.parentElement?.querySelector(".day-summary .landscape strong")?.textContent;
    const contextLine = el("div", null, "inspector-total");
    // Keep the identity of the selected activity together while its actions scroll.
    const meta = body.querySelector(":scope > .detail-meta");
    const attributed = attributedCategoryTotals(dayCards, 0, Number.MAX_SAFE_INTEGER);
    const subtotal = duration(attributed[c.category] || 0);
    add(contextLine, title, meta, el("span", c.category === null ? `全日 ${amount}` : `本日${styleFor(c.category).name}合計 ${subtotal} · 全日 ${amount}`));
    const legend = aside.parentElement?.querySelector(".day-summary .stack-legend");
    if (legend) {
      const distribution = el("details", null, "inspector-breakdown");
      add(contextLine, add(distribution, el("summary", "全日分類明細"), legend.cloneNode(true)));
    }
    const badges = body.querySelector(":scope > .badges");
    if (badges) add(contextLine, badges);
    add(box, add(el("div", null, "inspector-actions"), contextLine, closer), body);
    aside.replaceChildren(box);
    if (focus) {
      title.focus({ preventScroll: true });
      title.scrollIntoView({ block: "nearest", inline: "nearest" });
    }
  };
  timelineInspector = { open, reset, get key() { return inspectedCard?.key; }, get ownsFocus() { return aside.contains(document.activeElement); } };
  const retained = inspectedCard?.context === context && inspectorMedia.matches
    ? cards.find((c) => cardKey(c) === inspectedCard.key && (!filter || c.category === filter))
    : null;
  if (retained) open(retained, false);
  else reset(false);
}
/* Card source labels in plain words (spec: AI 整理 / 畫面文字 / 只有 app / 你改過). */
function contentSource(source) {
  switch (source) {
    case "user": return { label: "你改過", detail: "這是你改過的內容；之後的自動整理不會蓋掉它。" };
    case "ai": return { label: "AI 整理", detail: "AI 根據截圖和畫面文字整理，可能有誤，可以直接改。" };
    case "local_excerpt": return { label: "畫面文字", detail: "從畫面文字摘錄，沒有經過 AI。" };
    case "app_only": return { label: "只有應用程式", detail: "只知道用了哪個應用程式、用了多久。" };
    default: return { label: "來源不明", detail: "這張卡片沒有標示來源；請自行核對。" };
  }
}
const PENDING_LABEL = "AI 整理中";
const PENDING_HELP = "伺服器已收到這段活動的畫面，仍有資料待整理。稍後可載入時間軸更新。";
const PROTECTED_HELP = "這個 app 不允許截圖，所以只用 app 名稱和畫面文字整理。";
/* Only exceptions are labelled; the normal AI 整理 source has no label. Compact
   rows show at most one, by priority; AI 整理中 replaces 只有 app. */
function cardBadges(c, compact = true) {
  const pending = c.pending_context === true;
  const all = [
    pending ? PENDING_LABEL : null,
    compact && c.capture_gaps?.length ? "中間無擷取" : null,
    c.protected_screen === true ? (compact ? "受保護畫面" : "受保護畫面（無截圖）") : null,
    c.source && (!compact || c.source !== "ai") && !(pending && c.source === "app_only") ? contentSource(c.source).label : null,
  ].filter(Boolean);
  return compact ? all.slice(0, 1) : all;
}
function badgeClass(label) {
  return label === PENDING_LABEL ? "badge pending" : label.startsWith("受保護畫面") ? "badge protected" : "badge";
}
const APP_ONLY_SUMMARY = "只知道使用了這個應用程式";
function catChip(category) {
  const chip = add(el("span", null, "cat-chip"), el("i", null, "dot"), document.createTextNode(category.name));
  chip.style.setProperty("--cat", category.color);
  return chip;
}
function cardSummary(c) {
  if (c.summary) return c.summary;
  if (c.pending_context === true) return "正在整理這段活動…";
  return c.source === "app_only" ? APP_ONLY_SUMMARY : "";
}
/* The app name is not on the card face; it stays in the accessible label and detail. */
/* Title, time · length, app, category, exceptions and at most 60 characters of the
   summary; the full summary stays visible on the card and in the detail. */
function eventLabel(c, nameFor = (id) => styleFor(id).name) {
  const app = c.app && appName(c.app) !== cardTitle(c) ? appName(c.app) : null;
  const summary = cardSummary(c);
  return [cardTitle(c), cardTimes(c), cardLength(c), app, c.pending_context === true || c.category === null ? null : nameFor(c.category), ...cardBadges(c),
    summary ? clipText(summary) : null].filter(Boolean).join("，");
}
/* Card line 2: 08:00–08:12 · 12 分, the category chip and exception badges. */
function cardMeta(c, category = styleFor(c.category)) {
  return add(
    el("span", null, "activity-head"),
    tokenText("span", `${cardRange(c)} · ${cardLength(c)}`, "activity-time"),
    c.pending_context === true || c.category === null ? null : catChip(category),
    cardContinued(c) ? el("span", "接續前一天", "badge continued") : null,
    ...cardBadges(c).map((x) => el("span", x, badgeClass(x))),
  );
}
function track(data, visible) {
  const lane = el("div", null, "timeline");
  lane.addEventListener("focusin", ({ target }) => {
    if (target.matches(".event, .event-replay")) requestAnimationFrame(() => {
      if (document.activeElement === target) clearActivityHeader(target);
    });
  });
  const [start, end] = fullDayBounds(data.date);
  const ticks = timelineTicks(data.date);
  const today = data.date === journalDate();
  const midnight = new Date(data.date + "T12:00:00");
  midnight.setDate(midnight.getDate() + 1);
  midnight.setHours(0, 0, 0, 0);
  // Narrow columns need room for a wrapped title and two separate time/category lines.
  // Pack those visual spans, since nonoverlapping times can still overlap in pixels.
  const font = parseFloat(getComputedStyle(document.documentElement).fontSize);
  const narrow = innerWidth < font * 15;
  const minCardHeight = Math.max(52, Math.ceil(font * (narrow ? 10.5 : 3.5)));
  const hourPx = Math.max(HOUR_PX, minCardHeight * 3.8);
  // A short card's reserved height stays on the time scale, never over a collapsed gap.
  const reserve = (minCardHeight / hourPx) * 3600000;
  const spans = visible.map((c) => ({ start_ms: c.start_ms, end_ms: Math.max(c.end_ms, c.start_ms + reserve) }));
  const axis = timeAxis([...ticks.map((t) => t.at), end], spans, { now: today ? Date.now() : null, splitAt: [midnight.getTime()], hourPx, gapPx: Math.max(30, font * (narrow ? 3.5 : 2)) });
  const columns = Math.min(3, Math.max(1, Math.floor((innerWidth - 100) / (15 * font))));
  const groups = timelineGroups(visible, minCardHeight, columns, axis.y);
  if (narrow) lane.classList.add("narrow-scale");
  for (const c of visible) {
    for (const span of capturedIntervals(c, start, end)) {
      const marker = el("i", null, "recorded-span");
      marker.setAttribute("aria-hidden", "true");
      marker.style.setProperty("--cat", styleFor(c.category).color);
      marker.style.top = `${axis.y(span.start_ms)}px`;
      marker.style.height = `${Math.max(1, axis.y(span.end_ms) - axis.y(span.start_ms))}px`;
      marker.dataset.card = cardKey(c);
      add(lane, marker);
    }
  }
  lane.style.setProperty("height", `${Math.max(axis.height, groups.at(-1)?.bottom ?? 0)}px`);
  let midnightHour;
  for (const tick of ticks) {
    const seg = axis.segments.find((x) => x.kind === "time" && tick.at >= x.from && tick.at < x.to);
    if (!seg) continue;
    const y = axis.y(tick.at);
    const rule = el("span", null, "hour-rule");
    rule.style.setProperty("--y", `${y}px`);
    // A label right after a collapsed gap sits below the gap instead of over it.
    const hour = el("span", tick.label, seg.from === tick.at && seg.top > 0 ? "hour after-gap" : "hour");
    hour.style.setProperty("--y", `${y}px`);
    if (tick.offset) add(hour, el("small", tick.offset));
    if (tick.at === midnight.getTime()) midnightHour = hour;
    add(lane, rule, hour);
  }
  // Recorded time that resumes between hours (e.g. 03:55) is labelled where it starts.
  for (const seg of axis.segments.filter((x) => x.kind === "time" && x.top > 0 && !ticks.some((t) => t.at === x.from))) {
    // The gap already names its end. Leave room for the next visible tick,
    // including the day and DST offset lines, before repeating that time.
    const next = ticks.find((t) => t.at > seg.from && t.at < seg.to);
    if (next && axis.y(next.at) - seg.top < Math.max(44, font * 3)) continue;
    const hour = el("span", time(seg.from), "hour after-gap");
    hour.style.setProperty("--y", `${seg.top}px`);
    add(lane, hour);
  }
  axis.segments.forEach((seg, index) => {
    if (seg.kind !== "gap") return;
    const previous = axis.segments[index - 1];
    const gap = el("div", null, "axis-gap");
    gap.style.setProperty("--y", `${seg.top}px`);
    gap.style.setProperty("--h", `${seg.height}px`);
    // Name the whole unrecorded stretch, from the last real card end.
    const from = previous?.kind === "time"
      ? Math.max(previous.from, ...visible.filter((c) => c.end_ms <= seg.from).map((c) => c.end_ms))
      : seg.from;
    gap.title = `${time(from)}–${time(seg.to)} 未記錄（此空白區段已縮短）`;
    add(gap, el("span", `${time(from)}–${time(seg.to)} 未記錄 · 已縮短`));
    gap.setAttribute("role", "img");
    gap.setAttribute("aria-label", gap.title);
    add(lane, gap);
  });
  // Share the hour label when midnight is visible. A collapsed gap needs its own marker.
  if (midnightHour) midnightHour.prepend(el("small", "隔天"));
  else if (midnight.getTime() > start && midnight.getTime() < end) {
    const mark = el("div", null, "midnight");
    mark.style.setProperty("--y", `${axis.y(midnight.getTime())}px`);
    add(mark, el("span", "隔天凌晨"));
    add(lane, mark);
  }
  for (const group of groups) {
    if (group.collapsed) {
      const first = group.placed[0].card;
      const label = `${group.placed.length} 筆活動 · 改用清單`;
      const range = cardTimes({ start_ms: group.start, end_ms: group.end });
      const b = keyed(btn("", async () => {
        view = "list";
        focusKey = cardKey(first);
        await shell();
      }, "event compact"), `dense-${cardKey(first)}`);
      add(b, el("strong", label), el("small", range));
      b.style.setProperty("--top", `${axis.y(group.start)}px`);
      b.style.setProperty("--height", `${group.bottom - axis.y(group.start)}px`);
      b.style.setProperty("--cat", "var(--accent)");
      b.style.setProperty("--lane", 0);
      b.style.setProperty("--lanes", 1);
      b.setAttribute("aria-label", `${range}，${label}。活動密集，清單可逐筆查看與修改。`);
      b.title = b.getAttribute("aria-label");
      add(lane, b);
      continue;
    }
    for (const { card: c, lane: index, lanes, top, bottom } of group.placed) {
      // Opening the record must not start playback.
      const b = keyed(btn("", () => openCard(c), "event"), cardKey(c));
      const slot = el("div", null, "event-slot");
      add(slot, b);
      if (c.members) b.visitKeys = c.members.map(cardKey);
      const height = bottom - top;
      const category = styleFor(c.category);
      slot.style.setProperty("--top", `${top}px`);
      slot.style.setProperty("--height", `${height}px`);
      slot.style.setProperty("--cat", category.color);
      slot.style.setProperty("--lane", index);
      slot.style.setProperty("--lanes", lanes);
      const replay = replayAvailable(c);
      b.setAttribute("aria-label", `${eventLabel(c)}，查看詳情`);
      b.title = b.getAttribute("aria-label").replaceAll("，", " · ");
      // Leave room for a wrapped metadata row and a full title before showing a summary.
      if (!narrow && height >= Math.max(minCardHeight, 6 * font)) {
        if (lanes === 1 && height >= 8 * font) b.classList.add("roomy");
        add(b, add(el("span", null, "event-head"),
          el("span", `${cardTimes(c)} · ${cardLength(c)}`, "event-time"),
          c.pending_context === true || c.category === null ? null : catChip(category),
          ...cardBadges(c).map((x) => el("span", x, badgeClass(x)))));
        add(b, el("strong", cardTitle(c)));
        if (height >= 80 && cardSummary(c)) add(b, el("span", cardSummary(c), "event-summary"));
      } else {
        b.classList.add("compact");
        const badge = cardBadges(c)[0];
        const signal = badge === PENDING_LABEL ? "clock" : badge?.startsWith("受保護畫面") ? "shield" : null;
        add(b, add(el("span", null, "event-title"),
          el("strong", cardTitle(c)), signal ? icon(signal) : null));
        if (narrow) add(b, el("small", cardTimes(c)), el("small", `${c.category === null ? "" : category.name + " · "}${cardLength(c)}`));
        else add(b, el("small", `${c.category === null ? "" : category.name + " · "}${cardTimes(c)} · ${cardLength(c)}`));
      }
      if (replay) {
        const play = keyed(btn("", () => {
          if (inspectorMedia.matches && timelineInspector) {
            // A visit leaves its parent selected in the schedule, but has a different player.
            if (inspectedCard?.displayed !== cardKey(c)) timelineInspector.open(c, true);
            inspectedCard.trigger = play.dataset.key;
          } else openCard(c);
          const detail = inspectorMedia.matches ? $("#activity-inspector") : $("#modal-body");
          const movie = detail?.querySelector(".card-replay");
          if (movie) {
            movie.onready = () => detail.querySelector(".card-replay")?.scrollIntoView({ block: "nearest" });
            movie.playReplay();
          }
        }, "event-replay"), `play-${cardKey(c)}`);
        add(play, icon("play"), el("span", "回放"));
        play.setAttribute("aria-label", `回放，${cardTitle(c)}，${cardTimes(c)}`);
        add(slot, play);
      } else {
        const arrow = el("span", "›", "event-go");
        arrow.setAttribute("aria-hidden", "true");
        add(b, arrow);
      }
      const highlight = () => {
        const active = slot.matches(":focus-within") || (slot.matches(":hover") && !lane.querySelector(".event-slot:focus-within"));
        for (const marker of lane.querySelectorAll(`.recorded-span[data-card="${CSS.escape(cardKey(c))}"]`))
          marker.classList.toggle("is-active", active);
      };
      for (const event of ["pointerenter", "pointerleave", "focusin", "focusout"]) slot.addEventListener(event, highlight);
      add(lane, slot);
    }
  }
  if (today) {
    const now = el("div", null, "now");
    now.setAttribute("aria-hidden", "true");
    now.style.setProperty("--top", `${axis.y(Date.now())}px`);
    add(now, el("span", "現在"));
    add(lane, now);
  }
  lane.axis = axis;
  return lane;
}
/* Component 8: the dedicated search screen. Bounded to ≤ 30 days, anchored to now. */
function searchPanel(parent) {
  const box = el("section", null, "search-panel");
  box.setAttribute("aria-label", "搜尋條件與結果");
  const form = el("form", null, "search-form");
  form.setAttribute("role", "search");
  form.setAttribute("aria-label", "搜尋活動");
  const cell = (cls) => add(form, el("div", null, cls ? `search-field ${cls}` : "search-field")).lastChild;
  const queryCell = cell("search-query");
  const q = keyed(el("input"), "search-q");
  q.id = "search-query";
  q.type = "search";
  q.name = "q";
  q.autocomplete = "off";
  q.placeholder = "輸入關鍵字";
  // Words typed while an earlier search was still running. They outlive the redraw that shows its results.
  const typed = search.draft;
  q.value = typed?.q ?? search.q;
  q.maxLength = 100;
  q.required = true;
  const qLabel = el("label", "關鍵字");
  qLabel.htmlFor = q.id;
  const hint = el("p", "只搜尋應用程式、標題和摘要。結果按日期分組，時間軸以 04:00 換日。", "hint");
  hint.id = "search-query-hint";
  q.setAttribute("aria-describedby", hint.id);
  add(queryCell, qLabel, q);
  const rangeCell = cell("search-range");
  const days = keyed(select(rangeCell, "範圍", [["1", "最近 24 小時"], ["7", "最近 7 天"], ["30", "最近 30 天"]], String(typed?.days ?? search.days)), "search-days");
  const categoryCell = cell();
  const category = keyed(select(categoryCell, "分類（選填）", [["", "全部分類"], ...prefs.categories.map((c) => [c.id, c.name])], typed?.category ?? search.category), "search-category");
  if (category.selectedIndex < 0) category.value = "";
  const period = (from, to) => [from, to].map(ms => new Date(ms).toLocaleString("zh-TW", { year: "numeric", month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit", hour12: false })).join(" 至 ");
  const scope = el("p", null, "hint search-scope");
  scope.id = "search-scope";
  days.setAttribute("aria-describedby", scope.id);
  const used = search.ran ? tokenText("p", `本次範圍：${period(search.fromMs, search.toMs)}`, "hint search-range-used") : null;
  const updateScope = () => {
    const sameRange = used && Number(days.value) === search.days;
    const now = sameRange ? search.toMs : Date.now();
    const from = sameRange ? search.fromMs : now - Number(days.value) * 86_400_000;
    scope.replaceChildren(...tokenText("span", `以現在為準：${period(from, now)}`).childNodes);
    if (used) used.hidden = sameRange;
  };
  days.addEventListener("change", updateScope);
  updateScope();
  // The rolling range spans the whole form so its two endpoints are not squeezed into one column.
  scope.classList.add("search-scope-row");
  const progress = el("div", null, "hint");
  progress.setAttribute("role", "status");
  const run = async (more) => {
    if (!form.isConnected || !search || (more && (!search.cursor || search.draft))) return;
    // A newer submission must invalidate every page of the previous request,
    // including responses still parsing JSON or returning an error.
    search = { ...search, draft: null };
    const text = q.value.trim();
    const submitted = [q.value, days.value, category.value];
    if (!text) {
      search.error = "請輸入關鍵字。";
      focusKey = "search-q";
      return shell();
    }
    if (!more) {
      const toMs = Date.now();
      Object.assign(search, { q: text, ran: false, days: Number(days.value), category: category.value, cards: [], cursor: null, scanned: 0, done: false, toMs, fromMs: toMs - Number(days.value) * 86_400_000 });
    }
    progress.textContent = more ? "正在繼續搜尋…" : "搜尋中…";
    const previous = box.querySelector(".search-results");
    if (previous && !more) previous.hidden = true;
    const owner = search;
    const loaded = owner.cards.length;
    owner.error = "";
    try {
      const result = await searchActivities((path) => api(path, undefined, "GET", () => search === owner), {
        q: search.q, category: search.category, fromMs: search.fromMs, toMs: search.toMs, cursor: more ? search.cursor : null,
      });
      if (search !== owner) return;
      owner.cards.push(...result.cards);
      Object.assign(owner, { cursor: result.cursor, scanned: search.scanned + result.scanned, done: result.done, ran: true });
    } catch (e) {
      if (e === STALE) throw e;
      owner.error =
        e.status === 409 ? "搜尋期間活動已更新，先前結果已清除。請重新搜尋。"
        : e.status === 404 || e.status === 405 ? "這台伺服器版本還不支援搜尋；請更新 PocketLog 伺服器。"
        : e.message || "搜尋失敗，請重試。";
      if (e.status === 409) Object.assign(owner, { cards: [], cursor: null, scanned: 0, done: false, ran: false });
    }
    // Keep the answer for a return to search, without redrawing another page.
    if (search !== owner || page !== "timeline") return;
    // Focus the result summary 「找到 n 張活動卡」 (or the next unchecked result).
    // After 繼續搜尋, focus stays on it while more remain; otherwise on the first newly loaded result.
    // Results list newest first, so the newest newly loaded card is the first new one shown.
    const added = searchOrder(owner.cards.slice(loaded))[0];
    const editing = [q, days, category].find(control => control === document.activeElement);
    if (form.isConnected && [q.value, days.value, category.value].some((value, i) => value !== submitted[i]))
      owner.draft = { q: q.value, days: Number(days.value), category: category.value };
    focusKey = owner.draft && editing ? editing.dataset.key : !owner.ran ? "search-q" : !more ? "search-results" : !owner.done ? "search-more" : added ? "search-" + cardKey(added) : "search-results";
    await shell();
  };
  form.onsubmit = (event) => {
    event.preventDefault();
    safe(() => run(false));
  };
  const widen = search.ran && search.done && !search.cards.length && search.days < 30;
  // One filled button per screen: 改搜最近 30 天 takes the primary role when shown.
  const submit = keyed(el("button", "搜尋", widen ? "" : "primary"), "search-submit");
  submit.type = "submit";
  submit.id = "search-submit";
  rangeCell.after(scope);
  add(form, submit);
  let describeFilters;
  if (search.ran) {
    // Keep the keyword and submit action available while browsing results.
    // Scope controls still belong to the same form, even when collapsed.
    form.classList.add("search-again");
    qLabel.classList.add("sr-only");
    const refine = el("details", null, "search-refine");
    const summary = el("summary");
    const filters = add(el("div", null, "search-filters"), rangeCell, categoryCell);
    add(form, add(refine, summary, filters, hint));
    add(box, form, scope);
    const interval = innerWidth < parseFloat(getComputedStyle(document.documentElement).fontSize) * 16
      ? add(el("details", null, "query-interval"), el("summary", "查看範圍"), scope) : null;
    if (interval) add(box, interval);
    const draft = el("p", "條件已修改，按「搜尋」更新結果。", "hint search-draft");
    add(box, draft);
    describeFilters = () => {
      const choice = [days.selectedOptions[0].textContent, category.selectedOptions[0].textContent];
      summary.textContent = choice.join(" · ");
      const changed = Number(days.value) !== search.days || category.value !== search.category;
      const edited = changed || q.value.trim() !== search.q;
      // Returning from a result shows what was last in the form, not words that were taken back.
      search.draft = edited ? { q: q.value, days: Number(days.value), category: category.value } : null;
      draft.hidden = !edited;
      for (const action of box.querySelectorAll(".search-more, #search-widen")) action.disabled = edited;
      used.hidden = !changed;
      if (changed) {
        const original = search.category ? styleFor(search.category).name : "全部分類";
        used.textContent = `目前結果：${original} · ${period(search.fromMs, search.toMs)}`;
      }
    };
    q.addEventListener("input", describeFilters);
    days.addEventListener("change", describeFilters);
    category.addEventListener("change", describeFilters);
    refine.ontoggle = () => {
      if (refine.open) filters.after(scope);
      else if (interval) interval.querySelector("summary").after(scope);
      else form.after(scope);
      if (interval) interval.hidden = refine.open;
    };
    refine.open = !!search.error || (!!typed && (typed.days !== search.days || typed.category !== search.category));
  } else add(box, form, hint);
  add(box, progress);
  if (search.error) {
    const error = el("p", search.error, "error");
    error.setAttribute("role", "alert");
    add(box, error);
  }
  if (search.ran) {
    const results = el("div", null, "search-results");
    const n = search.cards.length;
    const heading = keyed(el("h2", searchHeading(n, search.done), "search-summary"), "search-results");
    heading.id = "search-results-heading";
    heading.tabIndex = -1;
    const interval = box.querySelector(".query-interval");
    if (interval) {
      interval.querySelector("summary").textContent = search.done ? "已查完 · 看範圍" : "尚未查完 · 看範圍";
      add(interval, tokenText("p", `檢查 ${search.scanned} 筆`, "hint"));
    }
    const scanned = search.done && !interval ? tokenText("p", `已查完 · 檢查 ${search.scanned} 筆`, "hint search-checked") : null;
    add(results, add(el("div", null, "query-overview"), heading, el("p", `「${search.q}」`, "query-used"), scanned), used);
    if (!n && search.done) {
      add(results, el("p", search.category ? "可以移除分類條件，或改用標題、摘要中的短詞。" : "試試較短的關鍵字，例如 app 名稱。搜尋不含截圖或原始畫面文字。", "muted"));
      if (widen) {
        const wider = keyed(btn("改搜最近 30 天", async () => {
          if (search.draft) return;
          search.days = 30;
          days.value = "30";
          await run(false);
        }, "primary"), "search-widen");
        wider.id = "search-widen";
        add(results, row(wider));
      }
    } else if (!search.done) {
      // Pages are read oldest first, so what remains is later; it will appear above.
      add(results, el("p", n ? "期間內較晚的記錄還沒檢查，可以繼續搜尋；新找到的會排在最上面。" : `已檢查 ${search.scanned} 筆記錄，尚未找到符合的活動；可以繼續搜尋。`, "muted"));
      add(results, keyed(btn("繼續搜尋", () => run(true), "search-more"), "search-more"));
    }
    const match = new RegExp(search.q.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"), "iu");
    for (const group of searchGroups(searchOrder(search.cards))) {
      add(results, tokenText("h3", shortDate(group.date), "search-date"));
      const list = el("ol", null, "activity-list search-list");
      for (const c of group.cards) {
        const style = styleFor(c.category);
        const b = keyed(btn("", () => openSearchResult(c), "activity search-result"), "search-" + cardKey(c));
        b.style.setProperty("--cat", style.color);
        const timelineDay = timelineDayOf(c.start_ms);
        const elsewhere = timelineDay !== group.date ? `在 ${shortDate(timelineDay, false)} 的時間軸` : null;
        // Same order as a timeline card: title, time · length + chips, summary, then the 04:00 note.
        cardFace(b, c, style);
        function highlight(node, excerpt) {
          if (!node) return;
          const text = node.textContent, hit = match.exec(text);
          if (!hit) return;
          const before = text.slice(0, hit.index);
          const prefix = excerpt && before.length > 12 ? "…" + Array.from(before).slice(-6).join("") : before;
          node.replaceChildren(document.createTextNode(prefix), el("mark", hit[0]), document.createTextNode(text.slice(hit.index + hit[0].length)));
        }
        highlight(b.querySelector(".activity-title"), false);
        highlight(b.querySelector(".activity-summary"), true);
        if (c.app && match.test(c.app) && c.app !== cardTitle(c)) {
          const app = el("span", c.app, "matched-app");
          highlight(app, true);
          add(b, app);
        }
        if (elsewhere) add(b, tokenText("span", elsewhere, "search-timeline-day"));
        b.setAttribute("aria-label", `${faceLabel(b, c)}，${shortDate(group.date)}，開啟這天的時間軸`);
        add(list, add(el("li", null, "activity-item search-item"), b));
      }
      add(results, list);
    }
    add(box, results);
    describeFilters();
  }
  add(parent, box);
}
/* Package names are what the phone reports; show a readable name instead. */
const APP_NAMES = {
  "com.android.chrome": "Chrome",
  "org.mozilla.firefox": "Firefox",
  "com.google.android.youtube": "YouTube",
  "com.google.android.gm": "Gmail",
  "com.google.android.apps.maps": "Google 地圖",
  "com.google.android.apps.docs": "Google 雲端硬碟",
  "com.google.android.apps.photos": "Google 相簿",
  "com.google.android.calendar": "Google 日曆",
  "com.google.android.keep": "Keep",
  "com.instagram.android": "Instagram",
  "com.facebook.katana": "Facebook",
  "com.facebook.orca": "Messenger",
  "com.whatsapp": "WhatsApp",
  "jp.naver.line.android": "LINE",
  "org.telegram.messenger": "Telegram",
  "com.discord": "Discord",
  "com.Slack": "Slack",
  "com.twitter.android": "X",
  "com.reddit.frontpage": "Reddit",
  "com.zhiliaoapp.musically": "TikTok",
  "com.ss.android.ugc.trill": "TikTok",
  "com.spotify.music": "Spotify",
  "com.netflix.mediaclient": "Netflix",
  "com.microsoft.teams": "Teams",
  "com.notion.id": "Notion",
  "md.obsidian": "Obsidian",
};
const PACKAGE_NOISE = new Set(["com", "org", "net", "io", "tw", "jp", "app", "apps", "android", "mobile", "client", "www"]);
function appName(pkg) {
  if (!pkg) return "未知的 app";
  if (APP_NAMES[pkg]) return APP_NAMES[pkg];
  const parts = pkg.split(".").filter((p) => p && !PACKAGE_NOISE.has(p.toLowerCase()));
  const last = parts.at(-1) || pkg;
  return last.charAt(0).toUpperCase() + last.slice(1);
}
/* An app-only card's stored title is the package name; show the app's name. */
function cardTitle(c) {
  return !c.title || c.title === c.app ? appName(c.app) : c.title;
}
/* Shared card structure (DESIGN §4): line 1 title; line 2 時間 · 時長 + category +
   exception badges; line 3 a two-line summary; playable periods have a separate replay action. */
function cardFace(b, c, category = styleFor(c.category)) {
  const summary = cardSummary(c);
  return add(b, el("strong", cardTitle(c), "activity-title"), cardMeta(c, category),
    summary ? el("span", summary, "activity-summary") : null);
}
// Keep visible words in order for voice control, including highlighted search excerpts.
// Read only the start of a long summary. The complete text remains in the detail view.
function faceLabel(button, card) {
  const words = [...button.children].map(node => {
    if (node.classList.contains("activity-summary")) return clipText(node.textContent);
    if (node.classList.contains("activity-head"))
      return [...node.children].map(field => field.textContent).join(" ");
    return node.textContent;
  });
  const app = appName(card.app);
  if (card.app && app !== cardTitle(card) && !button.querySelector(".matched-app")) words.push(app);
  return words.filter(Boolean).join(" ");
}
// Keep the activity intact when choosing a shorter playback range.
function replayParts(c, now = Date.now()) {
  const length = c.end_ms - c.start_ms;
  const count = Math.ceil(length / 1800000);
  if (count <= 1 || count > 50 || !Array.isArray(c.replay_parts)) return [];
  const edge = n => c.start_ms + Math.floor(length * n / count);
  return c.replay_parts.filter(n => Number.isInteger(n) && n >= 0 && n < count)
    .map(n => ({ ...c, start_ms: edge(n), end_ms: edge(n + 1), replay_part: true, replay_part_index: n, replay_part_origin: c.start_ms }))
    .filter(part => replayAvailable(part, now));
}
// Only a default opening may try other advertised ranges. Bound this
// to three scoped lists per activation, including the first selection.
function replayRecovery(parts, selected, open) {
  const now = Date.now();
  const remaining = parts.filter(part => part !== selected && replayAvailable(part, now));
  let attempts = 1, imageRanges = 3;
  return remaining.length ? function recover(empty = false, fill = false) {
    if (!empty) imageRanges--;
    while (remaining.length && !replayAvailable(remaining[0])) remaining.shift();
    const next = remaining.shift();
    if (!next) return false;
    // Spend the last lookup on metadata for the remaining advertised
    // ranges. The player still receives only one range of this visit.
    if (++attempts === 3 && remaining.length) {
      open(next, null, { parts: [next, ...remaining.splice(0)], open, imageRanges, fill });
    } else open(next, remaining.length ? recover : null, { fill });
    return true;
  } : null;
}
// Empty ranges cost a lookup but no picture reads. Only an uninterrupted
// opening may reuse the last list, up to three nonempty ranges in total.
function replayListedRecovery({ parts, imageRanges, open }, listed, hasImages) {
  let left = imageRanges - (hasImages ? 1 : 0);
  const rest = parts.slice(1);
  return left && rest.length ? function nextListed(_empty, fill) {
    while (rest.length) {
      const part = rest.shift();
      const now = Date.now();
      if (!replayAvailable(part, now)) continue;
      const images = listed.filter(item => item.at_ms >= part.start_ms && item.at_ms < part.end_ms &&
        item.at_ms > now - REPLAY_WINDOW_MS);
      if (!images.length) continue;
      left--;
      open(part, null, { images, fill, recover: left && rest.length ? nextListed : null });
      return true;
    }
    return false;
  } : null;
}
// Keep a long visit's current range and the picture near the top of
// the card. A native picker reaches every range and the entire visit.
function replayPartPicker(card, parts, choose) {
  const picker = keyed(el("select"), `choose-${cardKey(card)}`);
  picker.setAttribute("aria-label", "選擇時段");
  const prompt = new Option("選擇時段", "");
  prompt.disabled = true;
  picker.append(prompt);
  for (const [i, part] of parts.entries()) picker.append(new Option(cardTimes(part), String(i)));
  picker.append(new Option("完整回放", "whole"));
  picker.selectedIndex = 0;
  const update = () => {
    const now = Date.now();
    parts.forEach((part, i) => { picker.options[i + 1].disabled = !replayAvailable(part, now); });
    picker.options[parts.length + 1].disabled = !replayAvailable(card, now);
  };
  picker.onfocus = picker.onpointerdown = update;
  picker.onchange = () => {
    const clip = picker.value === "whole" ? card : parts[picker.selectedIndex - 1];
    // An option can expire while the native picker is open. Keep
    // showing the playing range until a new selection is accepted.
    picker.value = picker.dataset.current ?? "";
    if (clip && replayAvailable(clip)) choose(clip, picker);
    else update();
  };
  return picker;
}
function activityList(parent, cards, dayCards = cards) {
  // Use the unfiltered day for attribution. Only a sole card can claim its entire category total.
  const counts = new Map();
  for (const c of dayCards) counts.set(c.category, (counts.get(c.category) || 0) + 1);
  const allocated = attributedCategoryTotals(dayCards, 0, Number.MAX_SAFE_INTEGER);
  const list = el("ol", null, "activity-list");
  let closeReplay = null;
  list.addEventListener("focusin", ({ target }) => {
    if (!target.matches(".activity:focus-visible, .activity-replay-toggle:focus-visible")) return;
    requestAnimationFrame(() => {
      // Tab may scroll the page after the focus event. Preserve the native
      // position unless it leaves the card under the sticky date header.
      if (document.activeElement === target) clearActivityHeader(target);
    });
  });
  let divided = false;
  let previousEnd = null;
  cards.forEach((c) => {
    if (!filter && previousEnd !== null && c.start_ms - previousEnd >= (cards.length <= 5 ? 60000 : 1800000)) {
      const gap = el("span", null, "gap-range");
      add(gap, el("span", `${time(previousEnd)}–${time(c.start_ms)}`), tokenText("span", `未記錄 ${duration(c.start_ms - previousEnd)}`));
      add(list, add(el("li", null, "list-divider"), gap));
    }
    previousEnd = Math.max(previousEnd ?? 0, c.end_ms);
    // A journal day runs 04:00–04:00; mark where the next calendar day begins.
    if (!divided && dateKey(new Date(c.start_ms)) > day) {
      divided = true;
      const divider = el("li", null, "list-divider");
      add(divider, el("span", "隔天凌晨"));
      add(list, divider);
    }
    const category = styleFor(c.category);
    const b = keyed(btn("", () => {
      closeReplay?.(false);
      openCard(c);
    }, "activity"), cardKey(c));
    if (c.members) b.visitKeys = c.members.map(cardKey);
    b.style.setProperty("--cat", category.color);
    b.title = "查看活動詳情";
    cardFace(b, c, category);
    if (!c.members && counts.get(c.category) === 1) {
      const credited = allocated[c.category] || 0;
      const raw = capturedIntervals(c).reduce((ms, interval) => ms + interval.end_ms - interval.start_ms, 0);
      if (credited < raw) {
        const note = `扣除重疊 ${duration(raw - credited)}，計入 ${duration(credited)}`;
        const deduction = el("span", null, "activity-deduction");
        for (const part of note.split("，")) add(deduction, tokenText("span", part + " "));
        add(b.querySelector(".activity-time"), document.createTextNode(" "), deduction);
      }
    }
    const face = faceLabel(b, c);
    b.setAttribute("aria-label", `${face}，查看詳情`);
    const item = el("li", null, "activity-item");
    const kinds = [...new Set((c.members ?? []).map(m => m.category))];
    // One sector per category. The card itself names them.
    if (kinds.length > 1) item.style.setProperty("--dot", `conic-gradient(${kinds.map((id, i) =>
      `${styleFor(id).color} ${100 * i / kinds.length}% ${100 * (i + 1) / kinds.length}%`).join(", ")})`);
    item.dataset.cardId = c.id;
    item.style.setProperty("--cat", category.color);
    add(item, b);
    if (replayAvailable(c)) {
      const host = el("div", null, "inline-card-replay");
      host.id = `replay-panel-${c.id}`;
      host.hidden = true;
      const toggle = keyed(el("button", null, "activity-replay-toggle"), `play-${cardKey(c)}`);
      toggle.type = "button";
      toggle.id = `replay-toggle-${c.id}`;
      const actionText = el("span", "回放");
      add(toggle, icon("play"), actionText);
      let collapse = () => {};
      const portions = replayParts(c);
      let primary, picker;
      function showResume() {
        // An open list can outlive a segment. Recheck at activation as well as render.
        const now = Date.now();
        const current = portions.filter(part => replayAvailable(part, now));
        const last = rememberedReplayPart(current, now);
        const target = last ?? current[0];
        const action = last ? "續播" : "播放";
        const label = target ? `${action} ${cardTimes(target)}` : null;
        let description = label ? `${label} 時段回放` : "播放時段回放";
        if (!portions.length) {
          // The saved capture minute needs no index fetch or speed conversion.
          b.querySelector(".replay-resume")?.remove();
          b.setAttribute("aria-label", `${face}，查看詳情`);
          const point = replayMemory.get(replayBookmarkKey(c));
          if (point && point.at > now - REPLAY_WINDOW_MS && point.at >= c.start_ms && point.at < c.end_ms) {
            const minute = time(point.at);
            const played = point.playedPercent != null;
            const cue = el("span", played ? `本頁續播 · 上次 ${minute}` : `本頁從 ${minute} 續播`, "replay-resume");
            description = played ? `時段回放，已播 ${point.playedPercent}%` : "時段回放";
            if (played) {
              cue.classList.add("has-progress");
              cue.style.setProperty("--played", point.playedPercent + "%");
            }
            b.append(cue);
            b.setAttribute("aria-label", `${faceLabel(b, c)}，查看詳情`);
          }
        }
        if (primary) {
          primary.hidden = !target;
          primary.querySelector("span").textContent = label;
          primary.setAttribute("aria-label", description);
          delete picker.dataset.current;
          picker.selectedIndex = 0;
        }
        actionText.textContent = last || b.querySelector(".replay-resume") ? "續播" : "回放";
        toggle.title = description;
        toggle.setAttribute("aria-label", `${actionText.textContent}，${faceLabel(b, c)}，${description}`);
        return target ?? c;
      }
      // This local disclosure must stay enabled so collapse can restore focus to it.
      const openRange = (clip, trigger, recover = null, lookup = null) => safe(() => {
        focusKey = trigger.dataset.key;
        closeReplay?.(false);
        if (timelineInspector?.key) timelineInspector.reset(false);
        const returnTop = item.getBoundingClientRect().top, seq = renderSeq;
        const returnHeaderHeight = document.querySelector('.main-timeline .top')?.getBoundingClientRect().height || 0;
        let replay = null;
        collapse = (restore) => {
          replay?.stop?.();
          showResume();
          item.classList.remove("is-replaying");
          host.replaceChildren(); host.hidden = true;
          toggle.setAttribute("aria-expanded", "false");
          if (trigger.matches("button")) trigger.setAttribute("aria-expanded", "false");
          if (closeReplay === collapse) closeReplay = null;
          if (restore) {
            (trigger.hidden ? toggle : trigger).focus({ preventScroll: true });
            const header = document.querySelector('.main-timeline .top');
            const safeTop = header && getComputedStyle(header).position === 'sticky' ? header.getBoundingClientRect().bottom + 8 : 0;
            const reflowed = Math.abs((header?.getBoundingClientRect().height || 0) - returnHeaderHeight) > 1;
            window.scrollBy(0, item.getBoundingClientRect().top - (reflowed ? Math.max(returnTop, safeTop) : returnTop));
          }
        };
        closeReplay = collapse;
        // Keep the header actions away from the seek track.
        const close = keyed(iconBtn("close", "收合時段回放", () => collapse(true), "quiet-icon replay-collapse"), `collapse-${cardKey(c)}`);
        close.id = `replay-collapse-${c.id}`;
        if (picker) {
          primary.hidden = true;
          picker.dataset.current = clip === c ? "whole" : String(portions.indexOf(clip));
          picker.value = picker.dataset.current;
        }
        const heading = add(el("div", null, "replay-heading replay-period-heading"), close,
          el("span", "時段回放", "replay-source"));
        replay = cardReplay(clip, () => seq === renderSeq && !host.hidden && host.isConnected && host.contains(replay), heading, lookup);
        replay.recoverOpening = recover;
        host.hidden = false;
        item.classList.add("is-replaying");
        add(host, heading, replay);
        host.tabIndex = -1;
        host.setAttribute("role", "region");
        host.setAttribute("aria-label", `${cardTitle(c)}，時段回放`);
        host.focus({ preventScroll: true });
        replay.playReplay();
        toggle.setAttribute("aria-expanded", "true");
        if (trigger.matches("button")) trigger.setAttribute("aria-expanded", "true");
        actionText.textContent = "收合";
        toggle.title = "收合時段回放";
        toggle.setAttribute("aria-label", `${face}，收合時段回放`);
        // Follow changes in the bars only until the reader scrolls away.
        let alignedAt = window.scrollY;
        const alignReplay = () => {
          if (host.hidden || !host.isConnected) return;
          const { safeTop, limit } = fitReplayPanel(host);
          // Once the reader has moved away, a later viewport or font reflow
          // must not pull the page back to the open player. A bar resize that
          // happens in place still has the last aligned scroll position.
          if (Math.abs(window.scrollY - alignedAt) > 1) return;
          const panel = host.getBoundingClientRect();
          const delta = replayScroll({
            card: item.getBoundingClientRect(), panel,
            controls: host.querySelector(".replay-actions")?.getBoundingClientRect() || null,
          }, safeTop, limit);
          if (delta) window.scrollBy(0, delta);
          alignedAt = window.scrollY;
        };
        replay.onready = alignReplay;
      }, trigger);
      function openDefault(trigger) {
        const clip = showResume();
        openRange(clip, trigger, replayRecovery(portions, clip, (next, recover, lookup) => openRange(next, trigger, recover, lookup)));
      }
      toggle.onclick = () => host.hidden ? openDefault(toggle) : collapse(true);
      if (portions.length) {
        const row = el("div", null, "activity-replay-parts");
        primary = keyed(add(el("button"), icon("play"), el("span")), `primary-${cardKey(c)}`);
        primary.type = "button";
        primary.onclick = () => openDefault(primary);
        primary.setAttribute("aria-controls", host.id);
        primary.setAttribute("aria-expanded", "false");
        picker = replayPartPicker(c, portions, openRange);
        picker.setAttribute("aria-controls", host.id);
        row.append(primary, picker);
        item.append(toggle, row);
      } else item.append(toggle);
      host.addEventListener("keydown", event => {
        if (event.key !== "Escape" || event.defaultPrevented || event.isComposing) return;
        event.preventDefault();
        if (!event.repeat) collapse(true);
      });
      showResume();
      toggle.setAttribute("aria-controls", host.id);
      toggle.setAttribute("aria-expanded", "false");
      item.append(host);
    }
    add(list, item);
  });
  add(parent, list);
}
/* One write per card; manual edits always win over later automatic processing. */
async function saveCard(c, changes, current) {
  if (cardSaves.has(c.id))
    throw Error("這張卡片的上一次修改還在儲存，請稍候再試。");
  const submitted = { id: c.id, title: c.title, summary: c.summary, category: c.category, ...changes };
  cardSaves.add(c.id);
  try {
    await api("/v1/cards", submitted, undefined, current);
  } catch (error) {
    if (current()) throw error;
    return false;
  } finally {
    cardSaves.delete(c.id);
  }
  Object.assign(c, submitted, { source: "user" });
  // Saved user edits always win, so open search results can reflect them directly.
  for (const open of [search, searchReturn?.search])
    if (open) open.cards = open.cards.map((x) => (x.id === c.id ? { ...x, ...submitted, source: "user" } : x));
  return true;
}
/* 「已儲存修改」 in the re-rendered detail's status line. The line is already in the
   page, so filling it a moment later is announced politely; focus stays where it is. */
const SAVED_TEXT = "已儲存修改";
function announceSaved(scope) {
  const line = scope?.querySelector(".save-status");
  if (!line) return;
  setTimeout(() => { if (line.isConnected) line.textContent = SAVED_TEXT; }, 60);
}
// A schedule cell opens the editable visit. Scope only its player to
// the same segment as the list, leaving edits attached to the full visit.
function detailReplay(c, current) {
  const parts = page === "timeline" && !search && currentView() === "grid" ? replayParts(c) : [];
  if (!parts.length) return cardReplay(c, current);
  const host = el("div");
  const choices = el("div", null, "activity-replay-parts");
  let movie, selected;
  function recoverPart(clip, recover, lookup) {
    const focused = movie.querySelector("summary") === document.activeElement;
    const ready = movie.onready;
    playClip(clip, recover, lookup);
    movie.onready = ready;
    if (focused) movie.querySelector("summary").focus({ preventScroll: true });
  }
  function choose(clip, recover, lookup) {
    if (clip === selected) {
      movie.recoverOpening = recover;
      return;
    }
    selected = clip;
    const previous = movie;
    const next = cardReplay(clip, () => current() && movie === next, null, lookup);
    movie = next;
    movie.recoverOpening = recover;
    if (previous) {
      previous.stop();
      previous.replaceWith(movie);
    } else host.append(movie);
    primary.textContent = clip === c ? "完整回放" : cardTimes(clip);
    primary.setAttribute("aria-label", clip === c ? "播放完整回放" : `播放 ${primary.textContent} 時段回放`);
  }
  function playClip(clip, recover, lookup) {
    choose(clip, recover, lookup);
    if (!movie.open) movie.playReplay();
    else movie.querySelector('.replay-play:not([data-state="pause"])')?.click();
  }
  // A schedule can stay open past a range's expiry. Recheck both
  // ways to start the current selection without changing an explicit
  // choice that still has time left.
  function currentClip() {
    const now = Date.now();
    if (replayAvailable(selected, now)) return selected;
    const available = parts.filter(part => replayAvailable(part, now));
    return rememberedReplayPart(available, now) ?? available[0] ?? c;
  }
  host.addEventListener("click", event => {
    if (movie.open || !event.target.closest(".card-replay > summary")) return;
    const target = currentClip();
    if (target === selected) return;
    event.preventDefault();
    playClip(target, replayRecovery(parts, target, recoverPart));
    movie.querySelector("summary").focus({ preventScroll: true });
  });
  const primary = btn("", () => {
    const target = currentClip();
    playClip(target, target === selected ? movie.recoverOpening : replayRecovery(parts, target, recoverPart));
  });
  choices.append(primary, replayPartPicker(c, parts, clip => playClip(clip)));
  host.append(choices);
  const initial = rememberedReplayPart(parts) ?? parts[0];
  choose(initial, replayRecovery(parts, initial, recoverPart));
  return host;
}
// The fields are bounded to 1,000 UTF-16 units. Compare Unicode code points
// so a shared surrogate never splits an emoji in the change description.
function summaryChange(original, draft) {
  const a = Array.from(original), b = Array.from(draft);
  let start = 0, tail = 0;
  while (start < a.length && a[start] === b[start]) start++;
  while (tail < Math.min(a.length, b.length) - start && a.at(-tail - 1) === b.at(-tail - 1)) tail++;
  return { offset: start, removed: a.slice(start, a.length - tail).join(""), added: b.slice(start, b.length - tail).join("") };
}
// Only the differing middle needs a longest-common-subsequence table.
function splitSummaryChanges(original, draft) {
  const { offset, removed, added } = summaryChange(original, draft);
  if (!removed && !added) return [];
  if (!removed || !added || removed.length > 1000 || added.length > 1000)
    return [{ offset, draftOffset: offset, removed, added }];
  const a = Array.from(removed), b = Array.from(added);
  const lengths = Array.from({ length: a.length + 1 }, () => new Uint16Array(b.length + 1));
  for (let i = a.length - 1; i >= 0; i--)
    for (let j = b.length - 1; j >= 0; j--)
      lengths[i][j] = a[i] === b[j] ? 1 + lengths[i+1][j+1] : Math.max(lengths[i+1][j], lengths[i][j+1]);
  const edits = [];
  let i = 0, j = 0;
  while (i < a.length || j < b.length) {
    if (a[i] === b[j]) { i++; j++; continue; }
    const start = i, dest = j;
    while (a[i] !== b[j]) {
      if (j === b.length || (i < a.length && lengths[i+1][j] >= lengths[i][j+1])) i++;
      else j++;
    }
    edits.push({ offset: offset + start, draftOffset: offset + dest,
      removed: a.slice(start, i).join(""), added: b.slice(dest, j).join("") });
  }
  return edits;
}
/* Card content shared by the desktop inspector and the card dialog. */
const DISCLAIMER = "AI 整理，可能有誤，請核對。";
function cardDetail(box, c, { current, saved, openVisit }) {
  // The date is already in the page header, so the meta line keeps time and length together.
  const meta = el("p", null, "detail-meta");
  add(meta, c.app && document.createTextNode(`${appName(c.app)} · `), tokenText("span", cardTimes(c)),
    document.createTextNode(" · "), tokenText("span", cardLength(c)));
  // Polite save confirmation near the top, where it is seen without moving focus.
  const saveStatus = el("p", "", "save-status");
  saveStatus.setAttribute("role", "status");
  add(box, meta, saveStatus);
  if (c.capture_gaps?.length) {
    const gaps = el("details", null, "card-gaps");
    const list = el("ul", null, "hint");
    for (const gap of c.capture_gaps) {
      add(list, el("li", `${sourceTime(gap.start_ms)}–${sourceTime(gap.end_ms)}（${captureLength(gap.end_ms - gap.start_ms)}）`));
    }
    add(box, add(gaps, el("summary", `無擷取時段（${c.capture_gaps.length} 段）`), list));
  }
  const badges = cardBadges(c, false).map(x => x === "AI 整理" ? DISCLAIMER : x);
  if (badges.length) add(box, add(el("div", null, "badges"), ...badges.map((x) => el("span", x, badgeClass(x)))));
  if (c.members) {
    add(box, cardReplay(c, current));
    // A collapsed group lists every visit; each opens its own detail.
    const visits = el("ol", null, "visit-list");
    visits.setAttribute("aria-label", "每一次使用");
    c.members.forEach((m) => {
      const key = `visit-${m.id}`;
      const v = keyed(btn(`${cardTimes(m)} · ${cardTitle(m)} · ${cardLength(m)}`, () => openVisit(m, key), "visit"), key);
      add(visits, add(el("li"), v));
    });
    add(box, visits);
    if (!c.sameAppVisits) return;
  }
  const original = el("p", cardSummary(c) || "這張卡片還沒有摘要。", c.summary ? "detail-summary" : "detail-summary muted");
  add(box, original);
  if (c.protected_screen === true) add(box, el("p", PROTECTED_HELP, "hint"));
  if (c.pending_context === true) add(box, el("p", PENDING_HELP, "hint"));
  if (!c.members) add(box, detailReplay(c, current));
  const picker = el("div", null, "category-picker");
  picker.setAttribute("role", "group");
  picker.setAttribute("aria-label", "分類，點一下就會儲存");
  prefs.categories.forEach((cat) => {
    const chosen = cat.id === c.category;
    const b = keyed(btn(cat.name, async () => {
      if (cat.id === c.category || toggle.disabled) return;
      // Saving a category rebuilds the detail. Do not let a draft open mid-save.
      toggle.disabled = true;
      try {
        for (const target of c.members || [c])
          if (!(await saveCard(target, { category: cat.id }, current)) || !current()) return;
        if (c.members) c.category = cat.id;
        await saved(`pick-${cat.id}`);
      } finally {
        toggle.disabled = false;
      }
    }, chosen ? "chip active" : "chip"), `pick-${cat.id}`);
    b.setAttribute("aria-pressed", String(chosen));
    b.prepend(chosen ? add(el("span", null, "chip-check"), icon("check")) : el("i", null, "dot"));
    b.style.setProperty("--cat", cat.color);
    add(picker, b);
  });
  const pickerTitle = el("h3", "分類", "picker-title");
  const categoryHelp = "點選分類會立即儲存，優先於自動分類。";
  const pickerHelp = el("p", categoryHelp, "hint picker-help");
  add(box, pickerTitle, pickerHelp, picker);
  function setEditing(active) {
    toggle.hidden = active;
    picker.hidden = pickerTitle.hidden = active;
    pickerHelp.textContent = active ? "儲存或取消文字修改後，就能變更分類。" : categoryHelp;
    for (const chip of picker.querySelectorAll("button")) chip.disabled = active;
  }
  // A detail action must never scroll the underlying journal out of view.
  function revealInDetail(node, clearance = 12) {
    const view = node.closest(".inspector-body, #modal-body");
    if (view) view.scrollTop += node.getBoundingClientRect().top - view.getBoundingClientRect().top - clearance;
  }
  const editor = el("div", null, "text-editor");
  const toggle = keyed(btn("", () => {
    setEditing(true);
    const t = field(editor, "標題", cardTitle(c), "textarea");
    t.rows = 1;
    t.className = "edit-title";
    t.addEventListener("input", () => {
      if (t.value.includes("\n")) t.value = t.value.replace(/\n+/g, " ");
    });
    const s = field(editor, "摘要", c.summary, "textarea");
    s.className = "edit-summary";
    const resize = btn("展開摘要欄", () => {
      const expanded = s.classList.toggle("expanded");
      resize.textContent = expanded ? "縮小摘要欄" : "展開摘要欄";
      resize.setAttribute("aria-expanded", String(expanded));
      s.focus({ preventScroll: true });
      revealInDetail(s, 48);
    }, "text-btn");
    resize.setAttribute("aria-controls", s.id);
    resize.setAttribute("aria-expanded", "false");
    const summaryLabel = s.previousElementSibling;
    const summaryTools = el("div", null, "summary-tools");
    summaryLabel.before(summaryTools);
    add(summaryTools, summaryLabel, resize);
    const compare = add(el("details", null, "compare-original"), el("summary", "對照原文"));
    const changes = el("details", null, "summary-changes");
    changes.hidden = true;
    const changeLabel = el("summary");
    const excerpt = el("div");
    add(changes, changeLabel, excerpt);
    function describeChange() {
      if (!compare.open) return;
      const edits = splitSummaryChanges(c.summary || "", s.value);
      changes.hidden = !edits.length;
      excerpt.replaceChildren();
      if (changes.hidden) { changes.open = false; return; }
      const first = edits[0];
      const action = first.removed && first.added ? "修改" : first.added ? "新增" : "刪除";
      changeLabel.textContent = edits.length > 1 ? `${edits.length} 處變更` : `${action} · 第 ${first.offset + 1} 字起`;
      const draftChars = Array.from(s.value);
      let currentEdit = 0, nextEdit;
      function locate(index) {
        currentEdit = index;
        if (nextEdit) {
          nextEdit.textContent = currentEdit === edits.length - 1 ? "回首處" : "下一處";
          changeLabel.textContent = `變更 ${currentEdit + 1} / ${edits.length}`;
        }
        const { offset, draftOffset } = edits[index];
        const at = draftChars.slice(0, draftOffset).join("").length;
        s.focus({ preventScroll: true });
        s.setSelectionRange(at, at);
        positionComparison(at, Array.from(c.summary || "").slice(0, offset).join("").length);
      }
      if (edits.length > 1) {
        nextEdit = btn("下一處", () => locate((currentEdit + 1) % edits.length), "text-btn");
        add(excerpt, nextEdit);
      }
      for (const [index, { draftOffset, removed, added }] of edits.slice(0, 20).entries()) {
        const group = el("div", null, "change-part");
        const end = draftOffset + Array.from(added).length;
        const before = draftChars.slice(Math.max(0, draftOffset - 5), draftOffset).join("");
        const after = draftChars.slice(end, end + 5).join("");
        function passage(label, tag, value) {
          add(group, add(el("p"), el("strong", label), document.createTextNode(before), el(tag, value), document.createTextNode(after)));
        }
        if (removed) passage("刪除", "del", removed);
        if (added) passage("新增", "ins", added);
        add(group, btn(`定位第 ${draftOffset + 1} 字`, () => locate(index), "text-btn"));
        add(excerpt, group);
      }
      if (edits.length > 20) add(excerpt, el("p", "列出前 20 處，上方可查閱完整原文。"));
    }
    changes.ontoggle = () => {
      if (compare.open && changes.isConnected && !changes.hidden)
        revealInDetail(changes.open ? changes : summaryTools, 4);
    };
    s.addEventListener("input", describeChange);
    const savedCopy = original.cloneNode(true);
    savedCopy.tabIndex = 0;
    savedCopy.setAttribute("role", "region");
    savedCopy.setAttribute("aria-label", "修改前的摘要");
    original.hidden = true;
    add(compare, savedCopy, changes);
    add(editor, compare);
    compare.ontoggle = () => {
      if (!compare.open || !compare.isConnected) return;
      describeChange();
      positionComparison(s.selectionEnd);
    };
    function positionComparison(selection, sourceOffset) {
      if (s.classList.contains("expanded")) {
        s.classList.remove("expanded");
        resize.textContent = "展開摘要欄";
        resize.setAttribute("aria-expanded", "false");
      }
      const line = parseFloat(getComputedStyle(savedCopy).lineHeight);
      const snap = offset => Math.round(offset / line) * line;
      const before = c.summary || "";
      const after = s.value;
      if (after === before) {
        s.scrollTop = snap(s.scrollTop);
        savedCopy.scrollTop = s.scrollTop;
      } else {
        // Measure the edited line with the same font and width as the textarea.
        // Keep selection untouched so further typing cannot replace the edit.
        let start = 0, tail = 0;
        while (start < before.length && before[start] === after[start]) start++;
        while (tail < Math.min(before.length, after.length) - start && before.at(-1 - tail) === after.at(-1 - tail)) tail++;
        const caret = Math.min(after.length - tail, Math.max(start, selection));
        const anchor = sourceOffset ?? Math.min(before.length - tail, caret);
        function lineOffset(node, offset) {
          if (!node.firstChild || offset === 0) return 0;
          const range = document.createRange();
          range.setStart(node.firstChild, offset - 1);
          range.setEnd(node.firstChild, offset);
          const top = range.getBoundingClientRect().top - node.getBoundingClientRect().top + node.scrollTop;
          return snap(top) - line;
        }
        const mirror = savedCopy.cloneNode(false);
        mirror.setAttribute("aria-hidden", "true");
        mirror.removeAttribute("tabindex");
        mirror.style.cssText = "position:absolute;visibility:hidden";
        mirror.style.width = s.offsetWidth + "px";
        mirror.textContent = after;
        compare.append(mirror);
        const draftY = lineOffset(mirror, caret);
        mirror.remove();
        s.scrollTop = draftY;
        savedCopy.scrollTop = lineOffset(savedCopy, anchor);
      }
      revealInDetail(summaryTools, 4);
    }
    t.maxLength = 200;
    s.maxLength = 1000;
    for (const input of [t, s]) {
      const count = el("small", "", "edit-count");
      count.id = `${input.id}-count`;
      input.setAttribute("aria-describedby", count.id);
      input.after(count);
      const update = () => { count.textContent = `${input.value.length} / ${input.maxLength} 字`; };
      input.addEventListener("input", update);
      update();
    }
    add(
      editor,
      add(
        el("div", null, "actions"),
        btn("取消", () => {
          original.hidden = false;
          editor.replaceChildren();
          setEditing(false);
          toggle.focus();
        }),
        keyed(btn("儲存文字", async () => {
          const submitted = { title: t.value.trim(), summary: s.value };
          if (!submitted.title) throw Error("標題不能空白。");
          if (!(await saveCard(c, submitted, current)) || !current()) return;
          if (t.value.trim() !== submitted.title || s.value !== submitted.summary) {
            notice("先前的文字已儲存。之後輸入的修改還沒儲存；確認後再按一次「儲存文字」。", false, t);
            return;
          }
          await saved("edit-text");
        }, "primary"), "save-text"),
      ),
    );
    t.setSelectionRange(0, 0);
    t.focus();
  }, "icon-text"), "edit-text");
  add(toggle, icon("edit"), el("span", "修改文字"));
  // A collapsed group has no single text to edit; each visit opens its own detail.
  if (!c.members) {
    // Keep the summary next to its metadata. Long notes retain a shortcut above the fold.
    if (original.textContent.length <= 160) original.after(toggle, editor);
    else {
      original.before(toggle, editor);
      const jump = btn("前往分類 ↓", () => {
        const selected = picker.querySelector('[aria-pressed="true"]') || picker.querySelector("button");
        if (!selected) return;
        selected.focus({ preventScroll: true });
        revealInDetail(pickerTitle);
        const viewport = selected.closest(".inspector-body, #modal-body");
        if (viewport && selected.getBoundingClientRect().bottom > viewport.getBoundingClientRect().bottom) revealInDetail(selected);
      }, "text-btn go-category");
      toggle.after(jump);
    }
  }
}
/* Replay images are the server's 24-hour copies. They play as one continuous video, the same
   player as Android: the stage, a continuous
   progress bar with elapsed / total time, rewind · play · forward · speed · full screen.
   Pictures load a few ahead of the playhead; the last one stays until the next is decoded and
   then cross-fades in, so playback never flashes. */
let replaySpeed = "1×";
const REPLAY_SPEEDS = ["慢讀", "0.5×", "1×", "2×", "4×"];
// Keep the bookmark as the same visit grows. A different source, member list or
// capture scope must still get its own position even when it starts at the same time.
function replayBookmarkKey(c) {
  const origin = c.replay_part ? c.replay_part_origin : c.start_ms;
  const range = c.replay_part ? `part-${c.replay_part_index}` : (c.id ? null : c.end_ms);
  return JSON.stringify([c.id, origin, range, c.app, !!c.screen_derived,
    !!c.replay_linked, c.members?.map(m => m.id), c.capture_gaps || []]);
}
// Read only journal copy that the user can already see. A visit summary
// describes the activity, not the pixels or private analysis text.
function replayActivityDescription(card, image) {
  const matches = (card.members || [card]).filter(member => member.app === image.app &&
    capturedIntervals(member).some(range => image.at_ms >= range.start_ms && image.at_ms < range.end_ms));
  if (matches.length !== 1 || matches[0].source === "app_only") return "";
  const { title, summary, app } = matches[0];
  const name = title === app || title === appName(app) ? "" : title;
  const text = clipText([...new Set([name, summary].filter(Boolean))].join("，"));
  return text ? `活動說明，${text}` : "";
}
function cardReplay(c, current, inlineHeading = null, opening = null) {
  const holder = el("details", null, "card-replay");
  const memoryKey = replayBookmarkKey(c);
  const previous = replayMemory.get(memoryKey)?.at;
  if (c.replay_part && (previous < c.start_ms || previous >= c.end_ms)) replayMemory.delete(memoryKey);
  const poster = el("span", null, "replay-poster");
  poster.setAttribute("aria-hidden", "true");
  add(poster, icon("play"));
  const length = el("small", "準備中…");
  // The same position is called 續播 on the card and here.
  const playLabel = () => {
    const at = replayMemory.get(memoryKey)?.at;
    return at >= c.start_ms && at < c.end_ms ? `續播回放 · 上次 ${time(at)}` : "播放回放";
  };
  const action = el("span", playLabel());
  const summary = add(el("summary"), poster, add(el("span"), action, length));
  const status = el("p", "", "hint replay-status");
  status.setAttribute("role", "status");
  const error = el("p", "", "replay-error");
  error.setAttribute("role", "alert"); error.hidden = true;
  const results = el("div", null, "replay-body");
  const retry = el("button", "重新檢查回放", "quiet");
  retry.type = "button";
  retry.onclick = () => load(false);
  retry.hidden = true;
  // A Play control is an explicit request, including keyboard and assistive
  // activation. Revealing a details element (e.g. Find) is only a preview.
  let playOnOpen = false, recheck = false;
  function setRecheck(value) {
    recheck = value;
    action.textContent = value ? "重新檢查回放" : playLabel();
  }
  holder.playReplay = () => {
    if (holder.open && results.childElementCount) {
      // Already open: the same button resumes a paused movie or starts a finished one again.
      results.querySelector('.replay-play:not([data-state="pause"])')?.click();
      holder.onready?.();
      return;
    }
    if (holder.open) {
      // Another open assignment would not fire toggle after an empty or failed lookup.
      if (!playOnOpen) void load(true);
      return;
    }
    playOnOpen = true;
    holder.open = true;
  };
  summary.onclick = () => { playOnOpen = !holder.open && (!recheck || !!holder.recoverOpening); };
  add(holder, summary, status, error, retry, results);
  let reading = null, stop = () => {}, index = null, expires = 0, coverRevision = 0;
  let lookup = null;
  holder.stop = () => {
    reading?.abort();
    reading = null;
    lookup?.abort();
    index = null;
    stop();
    results.replaceChildren();
  };
  async function listImages(range = c) {
    const now = Date.now();
    const from = Math.max(range.start_ms, now - REPLAY_WINDOW_MS), to = Math.min(range.end_ms, now);
    if (to <= from) return [];
    const scope = c.replay_linked ? `&card_id=${encodeURIComponent(c.id)}` : "";
    // A stalled list must not leave a card preparing forever or block
    // the next reconnect check. Include reading the response body.
    lookup?.abort();
    const controller = lookup = new AbortController();
    const timer = setTimeout(() => controller.abort(), 10000);
    let list;
    try {
      list = await api(`/v1/replay?from_ms=${from}&to_ms=${to}${scope}`, null, undefined,
        () => !controller.signal.aborted && current(), controller.signal);
    } finally {
      clearTimeout(timer);
      if (lookup === controller) lookup = null;
    }
    const ranges = capturedIntervals(range);
    return (list.images || []).filter(i => c.replay_linked ||
      ((c.screen_derived || i.app === c.app) && ranges.some(r => i.at_ms >= r.start_ms && i.at_ms < r.end_ms)))
      .sort((a, b) => a.at_ms - b.at_ms);
  }
  let coverTimer;
  const watchPoster = new MutationObserver(() => {
    if (!holder.isConnected) clearCover();
  });
  function clearCover() {
    coverRevision++;
    clearTimeout(coverTimer);
    watchPoster.disconnect();
    poster.querySelector("img")?.remove();
  }
  function cover(images) {
    clearCover();
    if (!holder.isConnected) return;
    const revision = coverRevision;
    images = images.filter(item => item.at_ms > Date.now() - REPLAY_WINDOW_MS);
    if (!images.length) {
      index = null;
      setRecheck(true);
      length.textContent = "這段時間沒有可回放的畫面";
      return;
    }
    if (holder.open) return;
    setRecheck(false);
    const timeline = replayTimeline(images.map(item => item.at_ms), replaySpeed === "慢讀");
    const { index: start, position: resume } = replayResume(images, timeline, replayMemory.get(memoryKey));
    length.textContent = replayClock(timeline.duration) + (resume >= 1000 ? ` · 本頁續播 ${replayClock(resume)}` : "");
    const img = new Image();
    img.alt = "";
    const until = images[start].at_ms + REPLAY_WINDOW_MS;
    // Do not fetch replacement pictures in the background when a detail is left open.
    watchPoster.observe(document.body, { childList: true, subtree: true });
    coverTimer = setTimeout(() => {
      if (revision !== coverRevision) return;
      clearCover();
      index = null;
      setRecheck(true);
      length.textContent = "預覽畫面已到期";
    }, Math.max(1, until - Date.now()));
    img.onload = () => {
      if (revision === coverRevision && current() && !holder.open && Date.now() < until) poster.prepend(img);
    };
    img.src = `/v1/replay/${encodeURIComponent(images[start].id)}/image`;
  }
  // Only the selected activity detail reads a poster. The timeline list stays lazy.
  if (!inlineHeading) queueMicrotask(() => {
    if (!current() || !holder.isConnected || holder.open) return;
    index = listImages();
    expires = Date.now() + 5000;
    index.then(images => {
      if (current() && !holder.open) cover(images);
    }, () => { index = null; setRecheck(true); length.textContent = "暫時無法讀取回放"; });
  });
  async function load(startPlaying) {
    if (reading || !current()) return;
    const attempt = reading = new AbortController();
    // A new range replaces the old full-screen element. Only carry its
    // window size through an uninterrupted automatic lookup.
    let fill = startPlaying && opening?.fill;
    const { signal } = attempt;
    if (fill) for (const event of ["pointerdown", "keydown", "wheel", "focusin"]) {
      document.addEventListener(event, () => { fill = false; }, { capture: true, once: true, signal });
    }
    const cancelStart = () => {
      if (document.hidden) {
        startPlaying = false;
        fill = false;
      }
    };
    cancelStart();
    document.addEventListener("visibilitychange", cancelStart, { signal });
    clearCover();
    // A detail may already be loading this same list for its poster.
    stop();
    results.replaceChildren();
    retry.setAttribute("aria-disabled", "true");
    if (inlineHeading) holder.before(inlineHeading);
    for (const node of [status, error, retry]) holder.insertBefore(node, results);
    error.hidden = true;
    status.hidden = false;
    status.textContent = "正在準備回放…";
    const now = Date.now();
    const from = Math.max(c.start_ms, now - 24 * 3600000), to = Math.min(c.end_ms, now);
    try {
      if (to <= from) {
        status.textContent = c.end_ms <= now - 24 * 3600000
          ? "這段活動已超過回放保存期限。" : "這段活動沒有可回放的時間範圍。";
        hideRetry();
        return;
      }
      const discovery = opening;
      opening = null;
      const parts = discovery?.parts;
      const range = parts ? { ...c, end_ms: Math.max(...parts.map(part => part.end_ms)) } : c;
      const pending = discovery?.images ?? (index && now < expires ? index : listImages(range));
      index = null;
      const listed = (await pending).filter(item => item.at_ms > Date.now() - REPLAY_WINDOW_MS);
      if (reading !== attempt || !current() || !holder.open) return;
      const images = listed.filter(item => item.at_ms >= c.start_ms && item.at_ms < c.end_ms);
      const recover = parts && startPlaying ? replayListedRecovery(discovery, listed, images.length > 0)
        : discovery?.recover ?? holder.recoverOpening;
      results.replaceChildren();
      if (!images.length) {
        if (startPlaying && recover?.(true, fill)) return;
        if (!inlineHeading) cover(images);
        status.textContent = c.pending_context ? "目前沒有可回放的畫面。剛保存的畫面可能仍在處理。" : "這段時間沒有可回放的畫面。";
        retry.hidden = false;
      } else {
        status.textContent = "";
        status.hidden = true;
        add(results, ...replayPlayer(images, {
          current: () => current() && holder.open, inlineHeading, refreshIndex: listImages,
          recoverOpening: recover, restoreWindow: fill,
          onReady: () => holder.onready?.(), setStop: (fn) => {
            stop = () => {
              fn();
              stop = () => {};
              if (!inlineHeading && current()) cover(images);
            };
          }, startPlaying, memoryKey, heading: cardTitle(c),
          periodDay: inlineHeading && !c.replay_part && automaticPeriod(c) ? timelineDayOf(c.start_ms) : null,
          activityDescription: item => replayActivityDescription(c, item),
          onDelete: (item) => api(`/v1/replay/${encodeURIComponent(item.id)}`, null, "DELETE", current),
          onEmpty: () => {
            holder.stop();
            status.hidden = false;
            status.textContent = "這段時間沒有可回放的畫面。";
            status.tabIndex = -1;
            status.focus();
          },
        }));
        hideRetry();
      }
    } catch {
      if (reading === attempt && current() && holder.open) {
        status.hidden = true;
        status.textContent = "";
        error.textContent = "暫時無法讀取回放。請稍後重試。";
        error.hidden = false;
        retry.hidden = false;
      }
    } finally {
      attempt.abort();
      if (reading === attempt) {
        reading = null;
        retry.removeAttribute("aria-disabled");
      }
    }
  }
  function hideRetry() {
    if (document.activeElement === retry) (results.querySelector("input:not(:disabled), button:not(:disabled)") || holder.closest('.inline-card-replay')?.querySelector('.replay-collapse') || holder.querySelector("summary")).focus();
    retry.hidden = true;
  }
  holder.ontoggle = () => {
    const requested = playOnOpen;
    playOnOpen = false;
    if (holder.open) load(requested);
    else holder.stop();
  };
  return holder;
}

/* The video player itself. Returns its nodes: the stage, progress, controls and footer. */
let fineHintSeen = false;
const replayMemory = new Map(); // Page lifetime only. An ID distinguishes simultaneous captures.
let lastPeriod = null;
// Use the most recently watched part after a list rebuild. The time
// must still be inside that part after a growing visit is rebalanced.
function rememberedReplayPart(parts, now = Date.now()) {
  if (!parts.length) return null;
  const keys = new Map(parts.map(part => [replayBookmarkKey(part), part]));
  for (const [key, point] of [...replayMemory].reverse()) {
    const part = keys.get(key);
    if (part && point.at > now - REPLAY_WINDOW_MS && point.at >= part.start_ms && point.at < part.end_ms) return part;
  }
  return null;
}
// Only the last displayed capture may follow a change of grouping. Require
// an exact match in the new scoped index, never a nearby time or a late jump.
function regroupedBookmark(images, day) {
  if (!day || lastPeriod?.day !== day) return null;
  const { key, app, point } = lastPeriod;
  if (replayMemory.get(key) !== point) return null;
  return images.some(i => i.id === point.id && i.at_ms === point.at && i.app === app) ? point : null;
}
function replayResume(images, timeline, bookmark) {
  if (!bookmark) return { index: 0, position: 0 };
  const exact = images.findIndex(item => item.at_ms === bookmark.at && item.id === bookmark.id);
  if (exact >= 0) {
    const hold = timeline.holdAt(exact);
    const offset = Math.min(hold - 1, Math.round(bookmark.fraction * hold));
    return { index: exact, position: timeline.startOf(exact) + offset };
  }
  const next = images.findIndex(item => item.at_ms >= bookmark.at);
  const index = next < 0 ? images.length - 1 : next;
  return { index, position: timeline.startOf(index) };
}
function replayPlayer(images, { current, refreshIndex = null, recoverOpening = null, restoreWindow = false, inlineHeading = null, startId, onSelect, onReady, setStop, startPlaying = false, memoryKey = null, periodDay = null, onDelete = null, onEmpty = null, heading = "", activityDescription = () => "" }) {
  let timeline = replayTimeline(images.map(i => i.at_ms), replaySpeed === "慢讀");
  // Only this open player holds compressed responses. No browser storage, object
  // URLs or HTTP caching. Retain a full typical period without keeping hundreds
  // of decoded phone screens in graphics memory.
  const encoded = new Map();
  let bufferedBytes = 0;
  const forget = (id) => {
    const bytes = encoded.get(id);
    if (bytes) {
      bufferedBytes -= bytes.byteLength;
      encoded.delete(id);
    }
  };
  const pictures = new Map(); // id -> rendered canvas
  const decoded = new Map(); // id -> ok, failed or disconnected
  const loading = new Map(); // id -> abort controller
  const reduceMotion = matchMedia?.("(prefers-reduced-motion: reduce)");
  // Reopening the same picture also counts as a visit, even without
  // advancing far enough to change its ID.
  const prior = replayMemory.get(memoryKey);
  if (prior) {
    replayMemory.delete(memoryKey);
    replayMemory.set(memoryKey, prior);
  }
  let position = startId ? timeline.startOf(Math.max(0, images.findIndex(item => item.id === startId)))
    : replayResume(images, timeline, prior ?? regroupedBookmark(images, periodDay)).position;
  // Only an uninterrupted automatic start may revisit pictures before
  // the bookmark. Explicit navigation always owns the new position.
  let openingStart = startPlaying && !startId ? timeline.frameAt(position) : null;
  let playing = false, speed = replaySpeed === "慢讀" ? 1 : parseFloat(replaySpeed), shown = -1, wanted = -1, onStage = null;
  let last = 0, frameId = 0, bufferingSince = 0, readyOnce = false, resumeAfterDrag = false, dragging = false, screenLock = null;
  // 1. Stage: the picture and the capture moment as a quiet caption. No play mark over the
  //    picture: captured screens often show a video app's own play button.
  const stage = el("div", null, "replay-frame replay-stage");
  // Enter or Space on the picture plays and pauses, like a tap.
  stage.setAttribute("role", "button");
  stage.setAttribute("aria-roledescription", "回放畫面");
  stage.setAttribute("aria-label", "正在載入回放");
  stage.tabIndex = 0;
  const stamp = el("span", "", "replay-stamp");
  if (inlineHeading && heading) stamp.dataset.heading = heading;
  stamp.setAttribute("aria-hidden", "true");
  const frameError = el("div", null, "replay-frame-error");
  frameError.hidden = true;
  const frameMessage = el("p", "");
  frameMessage.setAttribute("role", "alert");
  const reload = el("button", "重試");
  const buffered = el("button", "");
  reload.type = buffered.type = "button";
  add(frameError, frameMessage, buffered, reload);
  // Shown until the first picture is decoded, so the stage is never an unexplained dark box.
  const spinner = el("span", null, "replay-spinner");
  spinner.setAttribute("aria-hidden", "true");
  add(stage, spinner);
  const gapHint = el("span", "", "replay-gap");
  const zoom = add(el("button", null, "replay-zoom"), icon("zoomIn"));
  zoom.type = "button";
  zoom.title = "放大畫面";
  zoom.setAttribute("aria-label", zoom.title);
  const readPicture = add(el("button", null, "replay-read-picture"), icon("info"));
  readPicture.type = "button";
  readPicture.title = "顯示並朗讀畫面資訊";
  readPicture.setAttribute("aria-label", "朗讀畫面資訊");
  readPicture.setAttribute("aria-keyshortcuts", "I");
  readPicture.setAttribute("aria-expanded", "false");
  let announcedReady = false;
  const gapSummary = () => {
    const i = timeline.longestGap;
    if (i == null) return "";
    return `${timeline.gapCount} 處沒有記錄，最長約 ${duration(images[i].at_ms - images[i - 1].at_ms)}`;
  };
  const gapDetails = () => {
    const i = timeline.longestGap;
    if (i == null) return "";
    return `。進度條下的三角形標示相隔至少一分鐘的畫面。共${gapSummary()}（${sourceTime(images[i - 1].at_ms)}–${sourceTime(images[i].at_ms)}）`;
  };
  const pictureInfo = item => [`回放畫面，${sourceTime(item.at_ms)}，${appName(item.app)}`, activityDescription(item)].filter(Boolean).join("。");
  const caption = (item, expanded = false) => {
    stamp.classList.toggle("is-expanded", expanded);
    stamp.setAttribute("aria-hidden", String(!expanded));
    readPicture.setAttribute("aria-expanded", String(expanded));
    remove.hidden = !expanded || !onDelete || !ask.hidden;
    if (expanded) stamp.textContent = pictureInfo(item) + gapDetails() +
      (replaySpeed === "慢讀" ? "。慢讀時每張停留 2 秒。" : "。縮時播放會跳過空檔。點倍速選「慢讀」，每張可看 2 秒。") +
      "快轉和倒退以播放時間計算。在畫面上橫拖可找時間，手指往上移再橫拖可微調。" +
      (memoryKey === null ? "" : "收合後可在本頁續播。重新整理或關閉網頁會清除位置。");
    else {
      const time = "擷取 " + sourceTime(item.at_ms).slice(0, 5);
      const selectable = minutes.length > 2;
      if (selectable && minutes.options[0].text !== time) minutes.options[0].text = time;
      stamp.replaceChildren(...tokenText("span", `${selectable ? "" : time} · ${appName(item.app)}`).childNodes);
    }
  };
  readPicture.onclick = () => {
    const item = images[shown];
    if (!item) return;
    const expand = !stamp.classList.contains("is-expanded");
    if (expand && (playing || waiting)) pause(false);
    caption(item, expand);
    if (expand) say(stamp.textContent);
  };
  const retryList = el("button", "重試載入", "replay-retry-list");
  retryList.type = "button";
  retryList.hidden = true;
  retryList.title = "重試載入其他回放畫面";
  retryList.setAttribute("aria-label", retryList.title);
  retryList.onclick = () => {
    if (!checking && failedCheck && refreshIndex && !disposed) {
      clearGap();
      refresh(true, true);
    }
  };
  const info = add(el("div", null, "replay-info"), stamp, readPicture, zoom, retryList);
  const directions = el("div", null, "replay-pan");
  directions.hidden = true;
  for (const [arrow, label, dx, dy] of [["←", "向左", -1, 0], ["↑", "向上", 0, -1], ["↓", "向下", 0, 1], ["→", "向右", 1, 0]]) {
    const move = el("button", arrow);
    move.type = "button";
    move.setAttribute("aria-label", label + "查看");
    move.onclick = () => {
      if (move.getAttribute("aria-disabled") !== "true") moveZoom(dx, dy);
    };
    directions.append(move);
  }
  const panToggle = el("button", "平移 ▾", "replay-pan-toggle");
  panToggle.type = "button";
  const expandPan = expanded => {
    panToggle.setAttribute("aria-expanded", String(expanded));
    panToggle.setAttribute("aria-label", expanded ? "收合平移按鈕" : "展開平移按鈕");
    panToggle.textContent = expanded ? "平移 ▴" : "平移 ▾";
  };
  expandPan(false);
  panToggle.onclick = event => {
    const expand = panToggle.getAttribute("aria-expanded") !== "true";
    expandPan(expand);
    if (expand && !event.detail) directions.querySelector('button:not([aria-disabled="true"])')?.focus();
  };
  let jumpTimer;
  const clearJump = () => {
    clearTimeout(jumpTimer);
    jumpTimer = undefined;
  };
  const scrubTime = el("span", "", "replay-scrub-time");
  scrubTime.setAttribute("aria-hidden", "true");
  scrubTime.hidden = true;
  // With a chapter or pan control in the clock row, show status on
  // the picture without changing the control's visible name.
  const stageNotice = el("span", "", "replay-notice");
  const stageWrap = add(el("div", null, "replay-stage-wrap"), stage, stageNotice, scrubTime, frameError);
  const minutes = el("select", null, "replay-minutes");
  minutes.setAttribute("aria-label", "跳至時間");
  const chapters = el("select", null, "replay-chapters");
  chapters.setAttribute("aria-label", "跳至時段");
  function labelChapters() {
    chapters.hidden = timeline.chapters.length < 2;
    gapHint.hidden = !chapters.hidden;
    const prompt = new Option("跳至時段", "");
    prompt.disabled = true;
    chapters.replaceChildren(prompt);
    timeline.chapters.forEach((first, n) => {
      const end = (timeline.chapters[n + 1] ?? images.length) - 1;
      const from = sourceTime(images[first].at_ms);
      chapters.add(new Option(first === end ? from : from + "–" + sourceTime(images[end].at_ms), images[first].id));
    });
    chapters.selectedIndex = 0;
    // The closed selector shows the visible picture's time. Each selectable
    // row jumps to the first capture in that minute, even in the current minute.
    const choose = new Option("跳至時間", "");
    choose.disabled = choose.hidden = true;
    minutes.replaceChildren(choose);
    if (chapters.hidden) {
      let previous;
      for (const image of images) {
        const minute = Math.floor(image.at_ms / 60000);
        if (minute !== previous) minutes.add(new Option(sourceTime(image.at_ms), image.id));
        previous = minute;
      }
    }
    minutes.selectedIndex = 0;
    minutes.hidden = minutes.length <= 2;
  }
  labelChapters();
  minutes.title = "跳至時間";
  minutes.onpointerdown = minutes.onkeydown = event => {
    if (event.key !== "Tab" && (playing || waiting)) pause(false);
  };
  chapters.onchange = minutes.onchange = event => {
    const menu = event.currentTarget;
    const index = images.findIndex(item => item.id === menu.value);
    menu.selectedIndex = 0;
    if (index < 0) return;
    if (menu === minutes) {
      if (!images[shown] || !ask.hidden) return;
      pause(false);
      caption(images[shown]);
      minutes.focus({ preventScroll: true });
    }
    seek(timeline.startOf(index), true);
    last = 0;
    say("跳至 " + sourceTime(images[index].at_ms));
  };
  let gapTimer;
  const showGap = text => {
    gapHint.textContent = text;
    gapHint.removeAttribute("data-gaps");
    stageNotice.removeAttribute("data-continuation");
    stageNotice.textContent = text;
    clearTimeout(gapTimer);
    gapTimer = setTimeout(clearGap, 1100);
  };
  // Say what the time-lapse does with this period, for example 45 分縮成 10 秒.
  const condensed = () => {
    if (images.length < 2) return "縮時播放";
    const span = images.at(-1).at_ms - images[0].at_ms;
    return span < 60000 ? "縮時播放" : `${duration(span)}縮成 ${replayPlaybackTime(timeline.duration)}`;
  };
  const clearGap = () => {
    gapHint.textContent = waiting ? "確認後續" : hasContinuation ? "可續播"
      : timeline.gapCount ? `${timeline.gapCount} 處沒有記錄，已跳過` : speedBtn.value === "慢讀" ? "每張 2 秒" : condensed();
    // The mark before the words is the legend for the marks under the track.
    gapHint.toggleAttribute("data-gaps", !waiting && !hasContinuation && timeline.gapCount > 0);
    stageNotice.toggleAttribute("data-continuation", hasContinuation && !waiting);
    stageNotice.textContent = waiting || hasContinuation ? gapHint.textContent : "";
  };
  const announcer = el("p", "", "sr-only");
  announcer.setAttribute("role", "status");
  // 2. Continuous progress with elapsed and total time under its ends.
  const progress = el("input");
  progress.type = "range"; progress.min = "0"; progress.max = String(timeline.duration); progress.step = "1";
  progress.setAttribute("aria-label", "回放進度");
  progress.setAttribute("aria-description", "縮時回放會跳過空檔。快轉和倒退使用播放秒數，擷取時間是手機記錄當下的時間。");
  progress.className = "replay-slider-input";
  progress.replayStarts = images.map((_, i) => timeline.startOf(i));
  const elapsed = el("span", "0 秒"), total = el("span", replayPlaybackTime(timeline.duration));
  elapsed.setAttribute("aria-hidden", "true"); total.setAttribute("aria-hidden", "true");
  const pictureStep = (label, delta) => {
    const button = el("button", label, "replay-picture-step");
    button.type = "button";
    button.onclick = () => {
      if (button.getAttribute("aria-disabled") !== "true") stepPicture(delta);
    };
    return button;
  };
  const previousPicture = pictureStep("上一張", -1);
  const nextPicture = pictureStep("下一張", 1);
  const marks = el("div", null, "replay-capture-marks");
  marks.setAttribute("aria-hidden", "true");
  const gapMarks = el("div", null, "replay-gap-marks");
  gapMarks.setAttribute("aria-hidden", "true");
  function labelCaptures() {
    gapMarks.replaceChildren(...timeline.gapMarkers.map(i => {
      const mark = el("span");
      mark.style.left = (100 * timeline.startOf(i) / timeline.duration) + "%";
      return mark;
    }));
    marks.replaceChildren(...timeline.captureQuarters.map(i => el("span", time(images[i].at_ms))));
  }
  labelCaptures();
  const slider = add(el("div", null, "replay-progress"), progress, marks, gapMarks,
    add(el("div", null, "replay-ends"), elapsed, gapHint, panToggle, chapters, total));
  // Short clips use one-second jumps so the controls don't skip the whole movie.
  const back = btn("", () => jump(-timeline.jumpMs), "replay-step");
  const play = el("button", null, "replay-play");
  play.type = "button";
  const ahead = btn("", () => jump(timeline.jumpMs), "replay-step");
  let lastJumps;
  function labelSteps() {
    lastJumps = null;
    for (const [button, action] of [[back, "倒退"], [ahead, "快轉"]]) {
      button.textContent = `${button === back ? "−" : "+"}${timeline.jumpMs / 1000} 秒`;
      button.title = `回放${action} ${timeline.jumpMs / 1000} 秒`;
      button.setAttribute("aria-label", button.title);
    }
  }
  // Show the destination while playing without changing the accessible
  // description on every tick. Format times only when a target changes.
  function jumpHints(paused) {
    // The playhead can leave an endpoint without changing either target
    // picture. Keep keyboard focus when a jump reaches the boundary.
    const before = images[timeline.frameAt(position - timeline.jumpMs)];
    const after = images[timeline.frameAt(position + timeline.jumpMs)];
    const edge = position <= 0 ? back : position >= timeline.duration ? ahead : null;
    if (lastJumps?.before === before && lastJumps.after === after && lastJumps.paused === paused && lastJumps.edge === edge) return;
    lastJumps = { before, after, paused, edge };
    const showMinutes = after.at_ms - before.at_ms >= 60000;
    for (const [button, item, action, sign] of [[back, before, "倒退", "−"], [ahead, after, "快轉", "+"]]) {
      if ((button.getAttribute("aria-disabled") === "true") !== (button === edge))
        button.setAttribute("aria-disabled", String(button === edge));
      const name = button.getAttribute("aria-label");
      // Keep the visible action in playback-time units. The destination
      // capture time is a secondary label so it cannot be mistaken for
      // the amount of time the movie moves.
      const label = `${sign}${timeline.jumpMs / 1000} 秒`;
      if (button.textContent !== label) button.textContent = label;
      if (showMinutes) {
        const minute = `擷取 ${time(item.at_ms)}`;
        if (button.dataset.minute !== minute) button.dataset.minute = minute;
      } else if (button.hasAttribute("data-minute")) delete button.dataset.minute;
      if (!paused || button === edge) {
        if (button.hasAttribute("aria-description")) button.removeAttribute("aria-description");
        if (button.title !== name) button.title = name;
        continue;
      }
      const hint = `目標擷取時間 ${sourceTime(item.at_ms)}`;
      if (button.getAttribute("aria-description") !== hint) button.setAttribute("aria-description", hint);
      const title = `${name}，${hint}`;
      if (button.title !== title) button.title = title;
    }
  }
  labelSteps();
  const speedBtn = el("select", null, "replay-speed");
  speedBtn.setAttribute("aria-label", "播放速度");
  const timeLapse = el("optgroup");
  timeLapse.label = "縮時播放";
  for (const label of REPLAY_SPEEDS) {
    if (label === "慢讀") speedBtn.add(new Option("慢讀 · 每張 2 秒", label));
    else timeLapse.append(new Option("縮時 " + label, label));
  }
  speedBtn.append(timeLapse);
  speedBtn.value = replaySpeed;
  stage.style.setProperty("--replay-fade", `${Math.round(90 / speed)}ms`);
  const full = iconBtn("fullscreen", "全螢幕", () => toggleFullscreen(), "replay-full");
  // Keep destructive actions with the expanded picture information.
  const remove = btn("刪除這張", askRemoval, "replay-delete");
  remove.setAttribute("aria-label", "刪除這張回放畫面");
  remove.hidden = true;
  const closeFull = iconBtn("close", "結束全螢幕", () => toggleFullscreen(), "replay-close");
  // Deleting asks inside the player, so full screen is never interrupted by a browser dialog.
  const ask = el("span", null, "replay-confirm");
  ask.hidden = true;
  const askText = el("span", "");
  const confirmDelete = el("button", "刪除", "replay-confirm-yes");
  const cancelDelete = el("button", "取消");
  confirmDelete.type = cancelDelete.type = "button";
  add(ask, askText, confirmDelete, cancelDelete);
  info.prepend(minutes);
  info.append(remove, ask);
  const top = add(el("div", null, "replay-top"), closeFull, el("strong", heading, "replay-title"));
  // Keep segment times visible. For an ordinary period the card already
  // names the clip, so the caption and actions can share a single row.
  const collapse = inlineHeading?.querySelector(".replay-period-heading > .replay-collapse");
  const placeHeader = (fullScreen) => {
    if (collapse) {
      inlineHeading.hidden = !fullScreen;
      info.classList.toggle("replay-toolbar", !fullScreen);
      if (fullScreen) inlineHeading.prepend(collapse);
      else info.prepend(collapse);
    }
  };
  const actions = add(el("div", null, "replay-actions"),
    add(el("span", null, "replay-actions-start"), speedBtn), previousPicture, back, play, ahead, nextPicture,
    add(el("span", null, "replay-actions-end"), full));
  const header = add(el("div", null, "replay-header"), top, info);
  header.classList.toggle("period-header", !!inlineHeading);
  const player = add(el("div", null, "replay-player"), header, stageWrap, directions, slider, actions, announcer);
  placeHeader(false);
  stage.setAttribute("aria-keyshortcuts", "Space K J L Z I");

  const ready = (i) => i < 0 || i >= images.length || decoded.has(images[i].id);
  const trim = () => {
    for (const [id, node] of pictures) {
      const i = images.findIndex(item => item.id === id);
      if ((i < wanted - 1 || i > wanted + 3) && node !== onStage) {
        pictures.delete(id);
        decoded.delete(id);
      }
    }
    for (const [id, controller] of loading) {
      const i = images.findIndex(item => item.id === id);
      if (i < wanted - 1 || i > wanted + 8) {
        controller.abort();
        loading.delete(id);
      }
    }
  };
  async function preload(item, render) {
    const id = item.id;
    const controller = new AbortController();
    loading.set(id, controller);
    let state = "failed", timeout;
    const alive = () => loading.get(id) === controller && current() && player.isConnected && images.some(image => image.id === id);
    try {
      let bytes = encoded.get(id);
      if (!bytes) {
        state = "disconnected";
        timeout = setTimeout(() => controller.abort(), 10000);
        const response = await fetch(`/v1/replay/${encodeURIComponent(id)}/image`, {
          cache: "no-store", credentials: "same-origin", redirect: "error", signal: controller.signal,
        });
        if (response.status === 401) {
          if (alive()) login("expired");
          return;
        }
        if (!response.ok) {
          if (response.status === 404) state = "failed";
          throw new Error("Unavailable");
        }
        bytes = await response.arrayBuffer();
        clearTimeout(timeout);
        if (!alive()) return;
        state = "failed";
        if (!bytes.byteLength || bytes.byteLength > 300000) throw new Error("Invalid image size");
      }
      forget(id);
      encoded.set(id, bytes);
      bufferedBytes += bytes.byteLength;
      while (bufferedBytes > 24 * 1024 * 1024) forget(encoded.keys().next().value);
      if (!render) return;
      state = "failed";
      const bitmap = await createImageBitmap(new Blob([bytes]));
      try {
        if (!alive()) return;
        const node = el("canvas");
        node.width = bitmap.width;
        node.height = bitmap.height;
        node.setAttribute("aria-hidden", "true");
        const renderer = node.getContext("bitmaprenderer");
        if (renderer) renderer.transferFromImageBitmap(bitmap);
        else node.getContext("2d").drawImage(bitmap, 0, 0);
        pictures.set(id, node);
        decoded.set(id, "ok");
      } finally { bitmap.close(); }
    } catch {
      if (!alive()) return;
      forget(id);
      decoded.set(id, state);
    } finally {
      clearTimeout(timeout);
      const active = alive();
      if (loading.get(id) === controller) loading.delete(id);
      if (active) {
        if (images[wanted]?.id === id && decoded.has(id)) show(wanted);
        else offerWhileWaiting();
        pump();
      }
    }
  }
  // Read further ahead at higher speeds, but decode only the next three.
  const pump = () => {
    trim();
    const ahead = playing ? Math.min(8, Math.ceil(3 * speed)) : 1;
    for (let i = wanted; loading.size < 3 && i <= Math.min(images.length - 1, wanted + ahead); i++) {
      const item = images[i];
      if (!item || decoded.has(item.id) || loading.has(item.id)) continue;
      const render = i <= wanted + 3;
      if (render || !encoded.has(item.id)) preload(item, render);
    }
  };
  // A blocked preload must not take the last slot for the whole fetch
  // timeout. Trade one speculative request for one later picture per stall.
  let probed = null;
  function probeBeyondStall(i) {
    const id = images[i].id;
    if (probed === id || loading.size !== 3 || !loading.has(id)) return;
    const later = images.slice(i + 1, i + 4);
    const probe = later.find(item => !decoded.has(item.id) && !loading.has(item.id));
    const victim = later.findLast(item => loading.has(item.id) && !encoded.has(item.id));
    if (!probe || !victim || probe.at_ms <= Date.now() - REPLAY_WINDOW_MS) return;
    probed = id;
    loading.get(victim.id).abort();
    loading.delete(victim.id);
    preload(probe, true);
  }
  let hintTimer, hintDue = false;
  function cancelHint() {
    clearTimeout(hintTimer);
    hintDue = false;
  }
  const hideError = () => {
    cancelHint();
    if (frameError.contains(document.activeElement)) stage.focus({ preventScroll: true });
    frameError.hidden = true;
  };
  const want = (i) => {
    if (wanted !== i) probed = null;
    wanted = i;
    if (ready(i)) show(i);
    else {
      remove.disabled = true;
      hideError();
      if (!playing) {
        spinner.hidden = false;
        hintTimer = setTimeout(() => { hintDue = true; offerWhileWaiting(); }, 400);
      }
    }
    pump();
  };
  const place = (node) => {
    if (node === onStage) return;
    const old = onStage;
    onStage = node;
    node.classList.remove("is-leaving");
    stage.insertBefore(node, spinner);
    if (!old) return;
    if (playing && !reduceMotion?.matches) {
      // The outgoing picture fades over the incoming one, so playback reads as motion, not slides.
      stage.insertBefore(old, spinner);
      old.classList.add("is-leaving");
      setTimeout(() => { if (old !== onStage) old.remove(); old.classList.remove("is-leaving"); }, 100 / speed);
    } else old.remove();
  };
  const available = image => pictures.has(image.id) || encoded.has(image.id);
  const nextBuffered = i => images.findIndex((image, j) => j > i && available(image));
  // Prefer a route forward. A paused seek never advances unless the reader chooses it.
  function offerBuffered(i, keep, pending) {
    const next = nextBuffered(i);
    const fallback = keep ? shown : next >= 0 ? next : images.slice(0, i).findLastIndex(available);
    buffered.hidden = fallback < 0;
    if (fallback < 0) return false;
    const item = images[fallback];
    buffered.textContent = `${pending ? "跳至" : "查看已載入的"} ${sourceTime(item.at_ms)}`;
    buffered.onclick = () => {
      expireImages();
      const index = images.findIndex(image => image.id === item.id);
      if (!current() || disposed || playing || frameError.hidden) return;
      if (index >= 0 && available(item)) return seek(timeline.startOf(index), true);
      // An expired or evicted choice must not silently jump to a different time.
      if (!offerBuffered(wanted, false, pending)) {
        stage.focus({ preventScroll: true });
        if (pending) {
          frameError.hidden = true;
          spinner.hidden = false;
        }
      }
    };
    return true;
  }
  function offerWhileWaiting() {
    if (!hintDue || disposed || !current() || !player.isConnected || playing || waiting || ready(wanted) ||
        dragging || contacts.size || !frameError.hidden || !offerBuffered(wanted, false, true)) return;
    frameMessage.setAttribute("role", "status");
    frameMessage.textContent = `${sourceTime(images[wanted].at_ms)} 載入中`;
    reload.hidden = true;
    frameError.hidden = false;
    spinner.hidden = true;
    wake();
    sync();
  }
  let interruptedId = null;
  const show = (i) => {
    const item = images[i];
    const state = decoded.get(item.id);
    if (state === "failed" || state === "disconnected") {
      if (state === "disconnected" && playing) {
        // Let the clock cross a hole in the buffer. Explicit paused seeks still name the missing frame.
        if (nextBuffered(i) >= 0) return;
        interruptedId = item.id;
        pause(false);
        describe();
      }
      if (playing) return; // dropped frame: keep the last picture while playing
      // Hold the last visible picture through a network interruption and retries.
      // Explicit seeks and removals must not display stale pixels at a new time.
      const keep = interruptedId === item.id && shown >= 0 && shown !== i && onStage;
      if (!keep) {
        shown = -1;
        onStage?.remove(); onStage = null; stamp.hidden = true;
      }
      cancelHint();
      offerBuffered(i, keep, false);
      reload.hidden = false;
      frameMessage.setAttribute("role", "alert");
      frameMessage.textContent = state === "disconnected"
        ? "暫時連不上伺服器。請稍後重試。" : "這段畫面暫時無法載入";
      if (keep) frameMessage.textContent = `${sourceTime(item.at_ms)} 暫時無法載入，畫面停在 ${sourceTime(images[shown].at_ms)}`;
      stage.setAttribute("aria-label", frameMessage.textContent);
      remove.disabled = true;
      frameError.hidden = false; spinner.hidden = true;
      if (!readyOnce) { readyOnce = true; onReady?.(); }
      sync();
      return;
    }
    if (state !== "ok") return;
    openingStart = null;
    interruptedId = null;
    const gap = item.at_ms - images[i - 1]?.at_ms;
    if (i !== shown) {
      if (gap >= 60000 && i === shown + 1 && playing) {
        showGap(`跳過 ${duration(gap)}`);
      } else if (!playing) clearGap();
    }
    shown = i;
    onSelect?.(item.id);
    pictures.get(item.id).dataset.position = String(i);
    place(pictures.get(item.id));
    if (scale > 1) placeZoom();
    hideError(); spinner.hidden = true; bufferingSince = 0;
    stamp.hidden = false;
    caption(item);
    // Not refreshed every second while playing, so screen readers do not keep re-reading it.
    // The label says what pressing it does, like Android's click-action name.
    stage.setAttribute("aria-label", playing ? "播放中，按下暫停" : `${sourceTime(item.at_ms)}，${appName(item.app)}，按下播放`);
    remove.disabled = false;
    if (!readyOnce) { readyOnce = true; onReady?.(); }
    sync();
    if (!announcedReady) {
      announcedReady = true;
      say(`回放已就緒，長度 ${replaySpoken(timeline.duration)}`);
    }
  };
  const describe = () => {
    const item = images[timeline.frameAt(position)];
    if (!item) return;
    const gaps = !playing && timeline.gapCount ? "，" + gapSummary() : "";
    progress.setAttribute("aria-valuetext", `${replaySpoken(position)}，共 ${replaySpoken(timeline.duration)}，擷取 ${sourceTime(item.at_ms)}，${appName(item.app)}${gaps}`);
  };
  let waiting = false, waitTimer, timedOutTail = null, hasContinuation = false, disposed = false;
  clearGap();
  const sync = () => {
    if (!images.length) return;
    const seeking = dragging || (pan?.moved && !pan.zoomed);
    jumpHints(!playing && !waiting && !seeking);
    // A temporary pause for dragging must not change the stage under the pointer.
    slider.classList.toggle("is-seeking", !!seeking);
    if (!seeking) {
      slider.classList.toggle("is-playing", playing);
      updateListRetry();
    }
    if (jumpTimer !== undefined && (seeking || !frameError.hidden)) clearJump();
    scrubTime.hidden = (!seeking && jumpTimer === undefined) || !frameError.hidden;
    stamp.hidden = shown < 0;
    readPicture.disabled = shown < 0;
    if (shown < 0 && stamp.classList.contains("is-expanded")) {
      remove.hidden = true;
      stamp.replaceChildren();
      stamp.classList.remove("is-expanded");
      stamp.setAttribute("aria-hidden", "true");
      readPicture.setAttribute("aria-expanded", "false");
    }
    zoom.disabled = shown < 0 || shown !== wanted;
    if (seeking && !scrubTime.hidden) {
      const target = timeline.frameAt(position);
      const time = sourceTime(images[target].at_ms);
      const targetTime = shown === target && onStage ? `擷取 ${time}` : `尋找擷取畫面 ${time}…`;
      const label = pan?.fine ? `微調 · ${targetTime}` : pan?.hint ? `${targetTime}\n上移可微調` : targetTime;
      if (pan?.hint) fineHintSeen = true;
      if (scrubTime.textContent !== label) scrubTime.textContent = label;
    }
    if (!disposed && memoryKey !== null && current()) {
      const index = timeline.frameAt(position);
      const { id, at_ms: at } = images[index];
      const displayed = shown === index && onStage;
      const atEnd = position >= timeline.duration;
      if (atEnd && displayed) {
        replayMemory.delete(memoryKey);
        if (periodDay) lastPeriod = null;
      } else {
        let point = replayMemory.get(memoryKey);
        // Reopen an unseen end seek at the start of the last picture.
        const fraction = atEnd ? 0 : (position - timeline.startOf(index)) / timeline.holdAt(index);
        if (!point || point.id !== id || point.at !== at) {
          point = { id, at };
          replayMemory.delete(memoryKey);
          replayMemory.set(memoryKey, point);
          if (replayMemory.size > 32) replayMemory.delete(replayMemory.keys().next().value);
        }
        point.fraction = fraction;
        // A seek can outlive its request. Keep the target, but only show
        // progress on the card after its picture has reached the stage.
        point.playedPercent = displayed
          ? Math.min(99, Math.floor(position * 100 / timeline.duration)) : null;
        if (periodDay) {
          if (!displayed || !id || !images[index].app) lastPeriod = null;
          else if (lastPeriod?.point !== point) lastPeriod = { day: periodDay, key: memoryKey, app: images[index].app, point };
        }
      }
    }
    if (!dragging) progress.value = String(Math.round(position));
    progress.style.setProperty("--played", (100 * progress.valueAsNumber / timeline.duration) + "%");
    const index = timeline.frameAt(position);
    // Keep keyboard focus on the button that stepped to the first or last picture.
    if ((previousPicture.getAttribute("aria-disabled") === "true") !== (index <= 0))
      previousPicture.setAttribute("aria-disabled", String(index <= 0));
    if ((nextPicture.getAttribute("aria-disabled") === "true") !== (index >= images.length - 1))
      nextPicture.setAttribute("aria-disabled", String(index >= images.length - 1));
    const clock = replayPlaybackTime(position);
    if (elapsed.textContent !== clock) {
      elapsed.textContent = clock;
      // Keep the focused slider in step with the visible clock without
      // rewriting its accessible value on every animation frame.
      if (playing && document.activeElement === progress) describe();
    }
    const length = replayPlaybackTime(timeline.duration);
    if (total.textContent !== length) total.textContent = length;
    const state = playing || waiting ? "pause" : position >= timeline.duration ? "restart" : "play";
    if (play.dataset.state !== state) {
      play.dataset.state = state;
      if (playing) stage.setAttribute("aria-label", "播放中，按下暫停");
      play.replaceChildren(icon(state));
    }
    const label = waiting ? "取消續播" : playing ? "暫停" : state === "restart" ? "重新播放"
      : hasContinuation ? "播放後續畫面" : "播放";
    if (play.title !== label) {
      play.setAttribute("aria-label", label);
      play.title = label;
    }
  };
  const tick = (now) => {
    if (!playing || !current() || !player.isConnected) { pause(); return; }
    // Capped, so returning to a background tab does not jump ahead by the time spent away.
    const dt = last ? Math.min(250, now - last) : 0; // same cap as Android
    last = now;
    let next = Math.min(timeline.duration, position + dt * speed);
    const requested = timeline.frameAt(next);
    let target = requested;
    while (target < images.length - 1 && decoded.get(images[target].id) === "failed" && target !== shown) target++;
    if (target !== requested) next = Math.max(next, timeline.startOf(target));
    if (target === images.length - 1 && target !== shown && decoded.get(images[target].id) === "failed") {
      const exhausted = openingStart !== null && !document.hidden &&
        images.slice(openingStart).every(item => decoded.get(item.id) === "failed");
      if (exhausted && openingStart > 0) {
        // The bookmarked suffix is unreadable. Try the same scoped list
        // from the beginning once, without retrying failed image requests.
        openingStart = 0;
        target = 0;
        position = next = 0;
        bufferingSince = 0;
        showGap("從頭播放");
        say("續播位置無法讀取，從頭播放");
      } else {
        if (exhausted && recoverOpening?.(false, filling())) return;
        // Keep the previous picture labelled for retry after playback began.
        interruptedId = images[target].id;
        position = timeline.startOf(target);
        wanted = target;
        pause();
        return;
      }
    }
    // As on Android, a stalled response must not hold up decoded pictures.
    // A paused seek still waits for the exact frame the reader selected.
    const disconnected = decoded.get(images[target].id) === "disconnected";
    if (target !== shown && (disconnected || (!ready(target) && bufferingSince && now - bufferingSince >= timeline.stallMs(target, speed)))) {
      const following = nextBuffered(target);
      if (following >= 0) {
        target = following;
        next = timeline.startOf(target);
        bufferingSince = 0;
      } else if (!disconnected) probeBeyondStall(target);
    }
    if (target > requested) {
      showGap(`略過 ${target - requested} 張`);
      say(`略過 ${target - requested} 張尚未載入的畫面`);
    }
    if (target !== shown && !ready(target)) {
      next = Math.max(position, Math.min(next, timeline.startOf(target)));
      if (!bufferingSince) bufferingSince = now;
      else if (now - bufferingSince > 400) spinner.hidden = false;
    }
    position = next;
    if (target !== wanted || (target !== shown && ready(target))) want(target);
    if (!playing) return;
    // A skipped picture can change the target within the same displayed second.
    if (target > requested && document.activeElement === progress && elapsed.textContent === replayPlaybackTime(position)) describe();
    if (position >= timeline.duration) {
      position = timeline.duration;
      pause();
      if (refreshPending) {
        waiting = true;
        clearGap();
        stage.setAttribute("aria-label", "已播完，正在確認是否有後續畫面，按下取消續播");
        sync();
        say("已播完，正在確認是否有後續畫面");
        // A very short or accelerated clip can reach the end before the scheduled check.
        if (refreshTimer != null) { clearTimeout(refreshTimer); refresh(); }
        waitTimer = setTimeout(() => stopWaiting(true), Math.max(1000, Math.min(4000, timeline.duration)));
      } else say("播放結束");
      return;
    }
    sync();
    frameId = requestAnimationFrame(tick);
  };
  const resume = () => {
    if (!current() || document.hidden || !images.length) return;
    timedOutTail = null;
    hasContinuation = false;
    clearGap();
    if (position >= timeline.duration) position = 0;
    playing = true; last = 0;
    wake();
    // The screen stays on while a replay plays, like a video.
    navigator.wakeLock?.request("screen").then((lock) => { if (playing && !screenLock) screenLock = lock; else lock.release(); }, () => {});
    cancelAnimationFrame(frameId);
    frameId = requestAnimationFrame(tick);
    want(timeline.frameAt(position));
    sync();
  };
  const pause = (announce = true) => {
    openingStart = null;
    const was = playing || waiting;
    timedOutTail = null;
    if (waiting) {
      waiting = false;
      clearGap();
    }
    clearTimeout(waitTimer);
    playing = false; bufferingSince = 0; spinner.hidden = true;
    stage.querySelectorAll(".is-leaving").forEach(node => node.remove());
    wake();
    screenLock?.release().catch(() => {}); screenLock = null;
    cancelAnimationFrame(frameId); frameId = 0;
    if (was && !disposed && (!ready(wanted) || decoded.get(images[wanted]?.id) === "failed")) want(wanted);
    // Paused, the caption shows the real capture time of the picture on screen.
    const item = images[shown];
    if (item) stage.setAttribute("aria-label", `${sourceTime(item.at_ms)}，${appName(item.app)}，按下播放`);
    sync();
    if (was && announce) describe();
  };
  // Collapsing the card also leaves the window-filling mode, so the page never stays locked.
  let windowDialog = null;
  const exitFilling = (restoreFocus = true) => {
    if (!windowDialog) return;
    const dialog = windowDialog;
    windowDialog = null;
    dialog.close();
    if (player.parentNode === dialog) dialog.replaceWith(player);
    else dialog.remove();
    player.classList.remove("is-filling");
    document.documentElement.classList.remove("replay-filling");
    showFull(false);
    wake();
    if (restoreFocus && player.isConnected) full.focus({ preventScroll: true });
  };
  const listeners = new AbortController();
  const detach = new MutationObserver(() => { if (!player.isConnected) dispose(); });
  const dispose = () => {
    // Teardown clears the stage before pausing. Keep the last displayed
    // position rather than treating cleanup as an unreadable capture.
    disposed = true;
    cancelHint();
    detach.disconnect();
    stageSize.disconnect();
    cancelAnimationFrame(resizePanel);
    for (const controller of loading.values()) controller.abort();
    loading.clear();
    encoded.clear();
    bufferedBytes = 0;
    pictures.clear();
    decoded.clear();
    stage.querySelectorAll("canvas").forEach(node => node.remove());
    onStage = null;
    pause(false);
    exitFilling(false);
    if (collapse) {
      inlineHeading.prepend(collapse);
      inlineHeading.hidden = false;
    }
    remove.remove();
    ask.remove();
    listeners.abort();
    clearTimeout(idle);
    clearTimeout(gapTimer);
    clearTimeout(jumpTimer);
    clearTimeout(refreshTimer);
    clearTimeout(expiryTimer);
  };
  const stageSize = new ResizeObserver(() => {
    if (scale > 1) placeZoom();
  });
  let resizePanel = 0;
  stageSize.observe(stage);
  if (inlineHeading) {
    const fit = () => {
      cancelAnimationFrame(resizePanel);
      resizePanel = requestAnimationFrame(() => {
        const host = inlineHeading.closest(".inline-card-replay");
        if (!host || !current() || !host.contains(player) || player.matches(":fullscreen, .is-filling")) return;
        if (readyOnce) onReady?.();
        else fitReplayPanel(host);
      });
    };
    const observer = new ResizeObserver(fit);
    document.querySelectorAll(".main-timeline .top, main .compact-bar, nav").forEach(bar => observer.observe(bar));
    observer.observe(inlineHeading);
    observer.observe(player);
    listeners.signal.addEventListener("abort", () => observer.disconnect(), { once: true });
    window.addEventListener("resize", fit, { signal: listeners.signal });
  }
  detach.observe(document.body, { childList: true, subtree: true });
  setStop(dispose);
  const toggle = () => {
    if (playing || waiting) return pause();
    resume();
    checkOnReturn();
  };
  const seek = (to, announce, keepContinuation = false) => {
    openingStart = null;
    clearJump();
    const changed = hasContinuation !== keepContinuation;
    hasContinuation = keepContinuation;
    if (changed || stageNotice.textContent) clearGap();
    timedOutTail = null;
    interruptedId = null;
    if (waiting) pause(false);
    bufferingSince = 0;
    position = Math.max(0, Math.min(timeline.duration, to));
    want(timeline.frameAt(position));
    sync();
    if (announce) describe();
  };
  const jump = (delta) => {
    if (!images.length || (delta < 0 ? position <= 0 : position >= timeline.duration)) return;
    seek(position + delta, !playing);
    last = 0;
    if (dragging || pan?.moved || !frameError.hidden) return;
    // A playback second can span many capture seconds. Keep the requested
    // instant distinct from the caption of the picture currently on screen.
    const time = sourceTime(images[timeline.frameAt(position)].at_ms);
    scrubTime.textContent = `目標擷取時間 ${time}`;
    scrubTime.hidden = false;
    say(`目標擷取時間 ${time}`);
    jumpTimer = setTimeout(() => {
      jumpTimer = undefined;
      scrubTime.hidden = true;
    }, 1300);
  };
  // Double-click zooms into the clicked point, like the Android pinch/double-tap.
  let scale = 1;
  // Offset of the chosen reading point from the center, in picture
  // percentages. A temporary change of aspect ratio need not erase it.
  const readingPoint = { x: 0, y: 0 };
  const setZoom = (on, x = 50, y = 50, amount = 2.5) => {
    scale = on ? Math.max(1, Math.min(6, amount)) : 1;
    if (directions.hidden === (scale > 1)) {
      directions.hidden = scale <= 1;
      if (directions.hidden) expandPan(false);
      zoom.replaceChildren(icon(scale > 1 ? "zoomOut" : "zoomIn"));
      zoom.title = scale > 1 ? "縮回全圖" : "放大畫面";
      zoom.setAttribute("aria-label", zoom.title);
    }
    stage.classList.toggle("is-zoomed", scale > 1);
    wake();
    stage.style.setProperty("--zoom-scale", scale);
    placeZoom(x, y);
  };
  // The image is contained inside the stage. Clamp against its actual painted area
  // so a portrait picture cannot be panned entirely off a landscape screen.
  function placeZoom(x, y) {
    const width = stage.clientWidth, height = stage.clientHeight;
    if (!onStage || !width || !height) return;
    const fit = Math.min(width / onStage.width, height / onStage.height);
    function limit(axis, origin, size, viewport, before, after) {
      if (scale <= 1) { readingPoint[axis] = 0; return 50; }
      // CSS scales the whole stage around an origin. Convert the painted
      // picture offset to a stage origin, accounting for the empty bands.
      const extent = size * fit * scale / viewport;
      const room = Math.max(0, (extent - 1) * 50 / (scale - 1));
      const requested = origin ?? 50 + readingPoint[axis] * extent / (scale - 1);
      const value = Math.min(50 + room, Math.max(50 - room, requested));
      // A fitted axis has no user-selectable offset. Panning the other
      // axis in landscape must not replace the portrait reading point.
      if (origin !== undefined && room > 0) readingPoint[axis] = (value - 50) * (scale - 1) / extent;
      // Keep keyboard focus on the button when reaching an edge.
      before.setAttribute("aria-disabled", String(value <= 50 - room));
      after.setAttribute("aria-disabled", String(value >= 50 + room));
      return value;
    }
    const [left, up, down, right] = directions.children;
    stage.style.setProperty("--zoom-x", `${limit("x", x, onStage.width, width, left, right)}%`);
    stage.style.setProperty("--zoom-y", `${limit("y", y, onStage.height, height, up, down)}%`);
  }
  function moveZoom(dx, dy) {
    if (scale <= 1) return;
    const step = 50 / (scale - 1);
    placeZoom(dx ? parseFloat(stage.style.getPropertyValue("--zoom-x")) + dx * step : undefined,
      dy ? parseFloat(stage.style.getPropertyValue("--zoom-y")) + dy * step : undefined);
  }
  function toggleZoom() {
    const on = scale === 1;
    setZoom(on);
    wake();
    say(on ? "放大 250%，可用方向鍵移動" : "符合畫面");
  }
  zoom.onclick = toggleZoom;
  let tapUndo = null; // the first click of a double-click already toggled playback
  stage.addEventListener("dblclick", (event) => {
    const box = stage.getBoundingClientRect();
    const on = !stage.classList.contains("is-zoomed");
    if (tapUndo && performance.now() - tapUndo.t < 400) {
      pause(false);
      seek(tapUndo.position, false);
      if (tapUndo.playing) resume();
    }
    tapUndo = null;
    setZoom(on, ((event.clientX - box.left) / box.width) * 100, ((event.clientY - box.top) / box.height) * 100);
  });
  // A horizontal drag scrubs the clip. When enlarged, it pans the picture instead.
  let pan = null, pinch = null, pinched = false;
  const contacts = new Map();
  const distance = ([a, b]) => Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY);
  stage.addEventListener("pointerdown", (event) => {
    if (event.button !== 0 || contacts.size >= 2) return;
    stage.setPointerCapture(event.pointerId);
    contacts.set(event.pointerId, event);
    pinched = contacts.size === 2;
    const box = stage.getBoundingClientRect();
    if (contacts.size === 2) {
      const points = [...contacts.values()];
      const [a, b] = points;
      // Invert the current transform at the fingertips. On a second
      // pinch the picture may already be scaled and panned.
      const anchor = (axis, midpoint) => {
        const origin = parseFloat(stage.style.getPropertyValue("--zoom-" + axis) || "50");
        return origin + (midpoint - origin) / scale;
      };
      pinch = { scale, span: Math.max(1, distance(points)),
        x: anchor("x", ((a.clientX + b.clientX) / 2 - box.left) * 100 / box.width),
        y: anchor("y", ((a.clientY + b.clientY) / 2 - box.top) * 100 / box.height) };
      // A second contact commits a one-finger scrub. Restore only the
      // playback it interrupted, as on Android. Pinching itself never pauses.
      const continuePlaying = pan?.resume && position < timeline.duration;
      pan = null;
      tapUndo = null;
      stage.classList.add("is-pinching");
      if (continuePlaying) resume();
      else sync();
      return;
    }
    pan = { x: event.clientX, y: event.clientY, w: box.width, h: box.height, moved: false,
      zoomed: stage.classList.contains("is-zoomed"), origin: position, pointer: event.pointerId, fine: false, anchor: 0,
      zx: parseFloat(stage.style.getPropertyValue("--zoom-x") || "50"), zy: parseFloat(stage.style.getPropertyValue("--zoom-y") || "50") };
  });
  stage.addEventListener("pointermove", (event) => {
    if (!contacts.has(event.pointerId)) return;
    contacts.set(event.pointerId, event);
    if (pinch && contacts.size === 2) {
      const points = [...contacts.values()];
      const [a, b] = points;
      const box = stage.getBoundingClientRect();
      const next = Math.max(1, Math.min(6, pinch.scale * distance(points) / pinch.span));
      const origin = (anchor, midpoint) => next > 1 ? (next * anchor - midpoint) / (next - 1) : 50;
      setZoom(true,
        origin(pinch.x, ((a.clientX + b.clientX) / 2 - box.left) * 100 / box.width),
        origin(pinch.y, ((a.clientY + b.clientY) / 2 - box.top) * 100 / box.height), next);
      return;
    }
    if (!pan || event.pointerId !== pan.pointer || !(event.buttons & 1)) return;
    const dx = event.clientX - pan.x, dy = event.clientY - pan.y;
    if (!pan.zoomed) {
      if (!pan.moved) {
        if (pan.scrolling || Math.max(Math.abs(dx), Math.abs(dy)) < 8) return;
        if (Math.abs(dy) >= Math.abs(dx)) {
          pan.scrolling = true;
          return;
        }
        pan.moved = true;
        pan.hint = !fineHintSeen && timeline.duration >= 15000 && pan.y >= 64 && pan.h >= 160 && pan.w >= 200;
        pan.resume = playing;
        pause(false);
      } else {
        // Shift the origin at each transition so lifting a finger higher
        // never moves the playhead. The two thresholds avoid jitter.
        const fine = -dy >= (pan.fine ? 40 : 64);
        if (fine !== pan.fine) {
          pan.anchor = dx;
          pan.origin = position;
          pan.fine = fine;
          if (fine) {
            fineHintSeen = true;
            pan.hint = false;
          }
        }
      }
      const span = pan.fine ? Math.min(6000, timeline.duration / 4) : timeline.duration;
      seek(pan.origin + (dx - pan.anchor) / pan.w * span, false);
      return;
    }
    if (Math.abs(dx) + Math.abs(dy) > 4) pan.moved = true;
    // Compensate for the extra scaled width/height so the image follows the finger.
    placeZoom(pan.zx - dx * 100 / ((scale - 1) * pan.w), pan.zy - dy * 100 / ((scale - 1) * pan.h));
  });
  // Once the picture owns a horizontal drag, stop the browser from
  // starting a fling that consumes the next tap. Leave vertical swipes
  // and taps to the browser, including native select activation.
  stage.addEventListener("touchmove", event => {
    if (pan?.moved && event.cancelable) event.preventDefault();
  }, { passive: false });
  const endPan = (event) => {
    contacts.delete(event.pointerId);
    if (!pan?.resume) offerWhileWaiting();
    if (pinch) {
      stage.classList.remove("is-pinching");
      if (scale < 1.06) setZoom(false);
      if (!contacts.size) {
        pinch = null;
        applyRefresh();
        say(scale === 1 ? "符合畫面" : `放大 ${Math.round(scale * 100)}%`);
      }
      return;
    }
    if (pan?.pointer !== event.pointerId) return;
    const ending = pan;
    if (ending.resume && position < timeline.duration && event.type === "pointerup") resume();
    else if (ending.moved) describe();
    // Keep the click guard until the synthetic click following pointerup has fired.
    setTimeout(() => {
      if (pan === ending) pan = null;
      if (current() && player.isConnected) { sync(); applyRefresh(); }
    }, 0);
  };
  stage.addEventListener("pointerup", endPan);
  stage.addEventListener("pointercancel", endPan);
  // Full screen: controls fade after three seconds of playback and come back on any touch or key.
  let idle = 0;
  // A direct activation can come from a screen reader without moving
  // DOM focus. Keep controls reachable until the next physical press.
  let directActivation = false;
  const filling = () => document.fullscreenElement === player || player.classList.contains("is-filling");
  const wake = () => {
    player.classList.remove("is-idle");
    clearTimeout(idle);
    // Never while a keyboard user is on a control: hiding it would drop their focus.
    const onControl = () => player.contains(document.activeElement) && document.activeElement !== stage &&
      document.activeElement.matches(":focus-visible");
    if (!directActivation && (playing || scale > 1) && filling()) idle = setTimeout(() => {
      // Expand the reading area only after the last contact, in either orientation.
      const reading = scale > 1 && onStage && shown === wanted && !waiting && frameError.hidden;
      if (filling() && (scale <= 1 ? playing : reading) && !contacts.size && !dragging && !onControl() &&
          !stamp.classList.contains("is-expanded")) player.classList.add("is-idle");
    }, 3000);
  };
  player.addEventListener("pointermove", (event) => { if (event.pointerType === "mouse") wake(); });
  // A tap only wakes hidden controls. Let the picture capture the
  // original contact so the same gesture can still scrub, pinch or pan.
  let swallow = false;
  player.addEventListener("pointerdown", (event) => {
    if (event.isPrimary) {
      swallow = false;
      directActivation = false;
    }
    if (!player.classList.contains("is-idle")) { wake(); return; }
    event.preventDefault();
    if (!stage.contains(event.target)) event.stopPropagation();
    swallow = true;
    wake();
  }, true);
  player.addEventListener("click", (event) => {
    if (event.detail === 0) {
      directActivation = true;
      wake();
      return;
    }
    if (!swallow) return;
    swallow = false;
    event.stopPropagation(); event.preventDefault();
  }, true);
  player.addEventListener("pointerup", wake);
  player.addEventListener("pointercancel", wake);
  player.addEventListener("focusin", wake);
  const say = (text) => {
    announcer.textContent = "";
    setTimeout(() => { announcer.textContent = text; }, 50);
    // Cleared afterwards, so a screen reader moving through the page does not find an old message.
    setTimeout(() => { if (announcer.textContent === text) announcer.textContent = ""; }, 4000);
  };
  document.addEventListener("visibilitychange", function onVisible() {
    if (!player.isConnected) { document.removeEventListener("visibilitychange", onVisible); return; }
    last = 0;
    // Like Android leaving the app: another tab pauses the replay.
    if (document.hidden) { timedOutTail = null; resumeAfterDrag = false; if (playing || waiting) pause(false); }
    else { expireImages(); applyRefresh(); }
  }, { signal: listeners.signal });
  const fullscreenSupported = document.fullscreenEnabled && player.requestFullscreen;
  const fullName = heading ? `全螢幕回放，${heading}` : "全螢幕回放";
  const showFull = (on) => {
    placeHeader(on);
    // The native fullscreen element has no enclosing replay dialog.
    // Expose the complete title even when portrait hides the visual heading.
    if (on && !windowDialog) {
      player.setAttribute("role", "group");
      player.setAttribute("aria-label", fullName);
    } else {
      player.removeAttribute("role");
      player.removeAttribute("aria-label");
    }
    full.replaceChildren(icon(on ? "fullscreenExit" : "fullscreen"));
    full.setAttribute("aria-label", on ? "結束全螢幕" : "全螢幕");
    full.title = on ? "結束全螢幕" : "全螢幕";
  };
  const toggleFullscreen = () => {
    // Changing the viewport keeps the opening target and its recovery.
    // Pausing or seeking still cancels the automatic start.
    if (player.classList.contains("is-filling")) return exitFilling();
    if (fullscreenSupported) {
      if (document.fullscreenElement === player) document.exitFullscreen?.();
      else player.requestFullscreen().catch(() => { if (current() && player.isConnected) fillWindow(); });
      return;
    }
    fillWindow();
  };
  function fillWindow() {
    if (windowDialog || !player.isConnected) return;
    // Keep the player in its original card. The modal makes even newly inserted
    // background controls inert for touch exploration as well as keyboard focus.
    const dialog = el("dialog", null, "replay-window");
    dialog.setAttribute("aria-label", fullName);
    dialog.addEventListener("cancel", event => { event.preventDefault(); exitFilling(); });
    dialog.addEventListener("keydown", event => {
      // Escape on a select belongs to the picker or dialog, never the enclosing card.
      if (event.key === "Escape") event.stopPropagation();
    });
    windowDialog = dialog;
    player.before(dialog);
    dialog.append(player);
    player.classList.add("is-filling");
    document.documentElement.classList.add("replay-filling");
    showFull(true);
    dialog.showModal();
    wake();
  }
  document.addEventListener("fullscreenchange", function onFull() {
    if (!player.isConnected) { document.removeEventListener("fullscreenchange", onFull); return; }
    showFull(filling());
    wake();
  }, { signal: listeners.signal });
  play.onclick = toggle;
  stage.addEventListener("click", (event) => {
    // Chromium reports isPrimary=false even on the click from a single
    // touch. The pointer sequence already distinguishes a pinch or drag.
    if (event.detail >= 2 || pinch) return;
    if (event.detail && (pinched || pan?.moved || pan?.scrolling)) return;
    // A physical tap reveals the controls. A direct assistive activation
    // has no pointer sequence and must perform the labelled action.
    if (player.classList.contains("is-idle")) {
      wake();
      if (event.detail) return;
    }
    tapUndo = { t: performance.now(), position, playing };
    toggle();
  });
  let asked = null; // the moment the open confirmation names, fixed when it opens
  function askRemoval() {
    const item = images[shown];
    if (!item || !onDelete) return;
    pause();
    asked = item;
    askText.textContent = `刪除 ${sourceTime(item.at_ms)} 的回放畫面，無法復原？`;
    remove.hidden = true; ask.hidden = false;
    cancelDelete.focus();
  }
  let expiryTimer;
  function scheduleExpiry() {
    clearTimeout(expiryTimer);
    if (!images.length) return;
    const until = images[0].at_ms + 86400000 - Date.now();
    expiryTimer = setTimeout(expireImages, Math.max(1, until));
  }
  function expireImages() {
    if (!current() || !player.isConnected) return;
    const cutoff = Date.now() - 86400000;
    const retained = images.filter(item => item.at_ms > cutoff);
    if (retained.length !== images.length) replaceIndex(retained);
    else scheduleExpiry();
  }
  function resetRange() {
    clearJump();
    scheduleExpiry();
    timeline = replayTimeline(images.map(i => i.at_ms), speedBtn.value === "慢讀");
    labelSteps();
    labelChapters();
    labelCaptures();
    clearGap();
    progress.max = String(timeline.duration);
    progress.replayStarts = images.map((_, i) => timeline.startOf(i));
    total.textContent = replayPlaybackTime(timeline.duration);
  }
  // An early check catches uploads during startup. One later check
  // catches slower validation without extending the end-of-clip wait.
  // A stale list can still contain an ID deleted in this player. Exclude
  // only those IDs, including from responses held during confirmation.
  const removedIds = new Set();
  let refreshPending = !!refreshIndex, deferredImages = null;
  function stopWaiting(timedOut = false) {
    if (!waiting) return;
    pause();
    if (timedOut) timedOutTail = images.at(-1)?.id;
    say("播放結束");
  }
  function applyRefresh() {
    if (!deferredImages || !current() || !player.isConnected || document.hidden ||
        asked || dragging || contacts.size || pan?.moved) return;
    const next = deferredImages.filter(item => !removedIds.has(item.id) && item.at_ms > Date.now() - 86400000);
    deferredImages = null;
    replaceIndex(next);
  }
  function replaceIndex(next) {
    if (!images.length || (next.length === images.length && next.every((item, i) => item.id === images[i].id))) return stopWaiting();
    const oldIndex = timeline.frameAt(position);
    const anchor = images[oldIndex];
    const found = next.findIndex(item => item.id === anchor.id);
    const later = next.findIndex(item => item.at_ms >= anchor.at_ms);
    const target = found >= 0 ? found : later >= 0 ? later : next.length - 1;
    const shownId = images[shown]?.id;
    const fraction = found < 0 ? 0 : (position - timeline.startOf(oldIndex)) / timeline.holdAt(oldIndex);
    const continuing = waiting && (found < 0 ? later >= 0 : target < next.length - 1);
    const retained = new Set(next.map(item => item.id));
    for (const item of images) if (!retained.has(item.id)) {
      forget(item.id);
      loading.get(item.id)?.abort();
      loading.delete(item.id);
      pictures.get(item.id)?.remove();
      pictures.delete(item.id);
      decoded.delete(item.id);
    }
    if (asked && !retained.has(asked.id)) closeAsk();
    if (!retained.has(shownId)) {
      onStage?.remove();
      onStage = null;
      stamp.hidden = true;
    }
    images.splice(0, images.length, ...next);
    if (!images.length) {
      if (memoryKey !== null) replayMemory.delete(memoryKey);
      pause(false);
      exitFilling(false);
      if (document.fullscreenElement === player) document.exitFullscreen?.();
      onEmpty?.();
      return;
    }
    if (found < 0) say("原畫面已到期或移除");

    resetRange();
    shown = images.findIndex(item => item.id === shownId);
    if (images[shown] && stamp.classList.contains("is-expanded")) caption(images[shown], true);
    // Dragging to the old end or cancelling the wait must preserve that picture.
    const offset = fraction >= 1 && target < next.length - 1 && !continuing
      ? timeline.holdAt(target) - 1 : Math.floor(fraction * timeline.holdAt(target));
    const offerContinuation = timedOutTail === anchor.id && found >= 0 && fraction >= 1 && target < next.length - 1;
    const keepContinuation = hasContinuation && found >= 0 && target < next.length - 1;
    seek(timeline.startOf(target) + offset, !playing, offerContinuation || keepContinuation);
    if (continuing) resume();
    else if (offerContinuation) {
      say("已新增後續畫面，按播放可繼續");
    } else if (fraction >= 1 && target === next.length - 1) say("播放結束");
  }
  // A long pause or reconnect can outlive both startup checks. Only a
  // viewer action or a network transition can trigger further requests.
  let checking = false, failedCheck = false, lastCheck = -Infinity, lastReturn = -Infinity;
  function updateListRetry() {
    const hide = !failedCheck || (playing && shown >= 0);
    if (hide && document.activeElement === retryList) play.focus({ preventScroll: true });
    if (retryList.hidden !== hide) retryList.hidden = hide;
  }
  function checkOnReturn(reconnected = false) {
    const now = performance.now();
    if (!refreshIndex || refreshTimer != null || checking || deferredImages || listeners.signal.aborted ||
        document.hidden || now - lastReturn < 15000) return;
    if (now - lastCheck < 15000 && !(reconnected && failedCheck)) return;
    lastReturn = now;
    refresh(true);
  }
  async function refresh(late = false, manual = false) {
    refreshTimer = null;
    if (!current() || !player.isConnected || !images.length || document.hidden) { refreshPending = false; return; }
    checking = true;
    retryList.setAttribute("aria-disabled", "true");
    try { deferredImages = await refreshIndex(); failedCheck = false; }
    catch {
      failedCheck = true;
      if (current() && player.isConnected) {
        stopWaiting();
        if (manual) {
          showGap("重試失敗");
          say("暫時無法載入其他畫面，可繼續播放已載入的部分。");
        }
      }
      return;
    } finally {
      lastCheck = performance.now();
      checking = false;
      refreshPending = false;
      retryList.removeAttribute("aria-disabled");
      if (!disposed && current() && player.isConnected) updateListRetry();
    }
    applyRefresh();
    if (!late && current() && player.isConnected && images.length && !listeners.signal.aborted) {
      refreshTimer = setTimeout(() => refresh(true), 12000);
    }
  }
  let refreshTimer = refreshIndex ? setTimeout(refresh, Math.min(4000, timeline.duration * 0.65)) : null;
  const closeAsk = () => {
    ask.hidden = true;
    remove.hidden = !onDelete || !stamp.classList.contains("is-expanded");
    asked = null;
  };
  cancelDelete.onclick = () => { closeAsk(); applyRefresh(); (remove.hidden ? readPicture : remove).focus(); };
  confirmDelete.onclick = async () => {
    // Deletes the moment the question named, even if the slider moved meanwhile.
    const item = asked;
    if (!item) return closeAsk();
    confirmDelete.disabled = true;
    try { await onDelete(item); }
    catch { confirmDelete.disabled = false; say("刪除未完成，請稍後再試。"); return; }
    confirmDelete.disabled = false;
    if (!current() || !player.isConnected) return;
    removedIds.add(item.id);
    closeAsk();
    const index = images.findIndex((i) => i.id === item.id);
    if (index < 0) return applyRefresh();
    // Removed in place: full screen and the moment around it stay.
    images.splice(index, 1);
    const node = pictures.get(item.id);
    forget(item.id);
    pictures.delete(item.id); decoded.delete(item.id);
    if (onStage === node || !images.length) { onStage?.remove(); onStage = null; }
    if (!images.length) {
      // Nothing left to play: leave full screen and replace the player with the empty message.
      exitFilling(false);
      if (document.fullscreenElement === player) document.exitFullscreen?.();
      if (memoryKey !== null) replayMemory.delete(memoryKey);
      onEmpty?.();
      return;
    }
    resetRange();
    shown = -1;
    seek(timeline.startOf(Math.min(index, images.length - 1)), true);
    progress.focus({ preventScroll: true });
    say("已刪除");
    applyRefresh();
  };
  speedBtn.onchange = () => {
    const index = timeline.frameAt(position);
    const fraction = (position - timeline.startOf(index)) / timeline.holdAt(index);
    replaySpeed = speedBtn.value;
    const reading = speedBtn.value === "慢讀";
    speed = reading ? 1 : parseFloat(speedBtn.value);
    resetRange();
    // A speed change rebuilds the selectors without redrawing the picture.
    if (images[shown]) caption(images[shown], stamp.classList.contains("is-expanded"));
    clearGap();
    position = timeline.startOf(index) + fraction * timeline.holdAt(index);
    last = 0;
    sync();
    describe();
    stage.style.setProperty("--replay-fade", `${Math.round(90 / speed)}ms`);
    say(reading ? "慢讀，每個畫面 2 秒" : `縮時播放速度 ${speedBtn.value}`);
  };
  reload.onclick = (event) => {
    event.stopPropagation();
    const item = images[wanted];
    for (const [id, state] of decoded) if (state === "disconnected") decoded.delete(id);
    if (item) decoded.delete(item.id);
    want(wanted);
  };
  window.addEventListener("online", () => {
    const retry = decoded.get(images[wanted]?.id) === "disconnected";
    for (const [id, state] of decoded) if (state === "disconnected") decoded.delete(id);
    if (retry && current() && player.isConnected) want(wanted);
    checkOnReturn(true);
  }, { signal: listeners.signal });
  progress.addEventListener("pointerdown", () => { dragging = true; resumeAfterDrag = playing; pause(false); });
  // While playing the spoken position is not refreshed every frame; refresh it when focus arrives.
  progress.addEventListener("focus", describe);
  progress.addEventListener("input", () => seek(Number(progress.value), !dragging));
  const release = () => {
    if (!dragging) return;
    dragging = false;
    const restart = resumeAfterDrag && position < timeline.duration;
    applyRefresh();
    sync();
    if (restart) resume();
    else { describe(); offerWhileWaiting(); }
  };
  progress.addEventListener("pointerup", release);
  progress.addEventListener("pointercancel", release);
  progress.addEventListener("change", release);
  function stepPicture(delta) {
    const index = timeline.frameAt(position);
    const target = index + delta;
    pause(false);
    seek(target >= images.length ? timeline.duration : timeline.startOf(target), true);
    if (images[target]) say(`第 ${target + 1} 張，${sourceTime(images[target].at_ms)}`);
  }
  // Step picture by picture with the same controls as the Android D-pad.
  progress.setAttribute("aria-keyshortcuts", "ArrowLeft ArrowRight");
  progress.addEventListener("keydown", (event) => {
    if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
    if (event.key === "ArrowLeft" || event.key === "ArrowRight") {
      event.preventDefault();
      stepPicture(event.key === "ArrowLeft" ? -1 : 1);
    } else if (event.key === "ArrowDown" || event.key === "ArrowUp") {
      event.preventDefault();
      jump(event.key === "ArrowDown" ? -1000 : 1000);
    }
  });
  player.addEventListener("keydown", (event) => {
    if (event.altKey || event.ctrlKey || event.metaKey) return;
    if (event.target instanceof HTMLSelectElement && event.key !== "Tab") return;
    const onControl = event.target instanceof HTMLButtonElement || event.target instanceof HTMLAnchorElement;
    if ((event.key === " " && !onControl) || event.key === "k" || (event.key === "Enter" && event.target === stage)) { event.preventDefault(); toggle(); }
    else if (event.key === "j") { event.preventDefault(); jump(-timeline.jumpMs); }
    else if (event.key === "l") { event.preventDefault(); jump(timeline.jumpMs); }
    else if (event.key === "z") { event.preventDefault(); toggleZoom(); }
    else if (event.key === "i" && images[shown]) {
      event.preventDefault();
      say(pictureInfo(images[shown]));
    }
    else if (scale > 1 && event.target !== progress && ["ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown"].includes(event.key)) {
      event.preventDefault();
      moveZoom(Number(event.key === "ArrowRight") - Number(event.key === "ArrowLeft"),
        Number(event.key === "ArrowDown") - Number(event.key === "ArrowUp"));
    }
    else if (event.key === "Escape" && player.classList.contains("is-filling")) { event.preventDefault(); event.stopPropagation(); toggleFullscreen(); }
    else if (event.key === "Tab" && player.classList.contains("is-filling")) {
      // Keep keyboard focus inside the window-filling player.
      const stops = [...player.querySelectorAll('[tabindex="0"], button:not([hidden]):not(:disabled), input, select')]
        .filter((node) => !node.closest("[hidden]"));
      const first = stops[0], end = stops.at(-1);
      if (event.shiftKey && document.activeElement === first) { event.preventDefault(); end.focus(); }
      else if (!event.shiftKey && document.activeElement === end) { event.preventDefault(); first.focus(); }
    }
    wake();
  });
  want(timeline.frameAt(position));
  sync();
  describe();
  scheduleExpiry();
  if (startPlaying) resume();
  // Native fullscreen needs a fresh user gesture. The existing dialog
  // can continue at window size after the replacement player is attached.
  if (restoreWindow) queueMicrotask(() => {
    if (!disposed && current() && !document.hidden && playing) fillWindow();
  });
  return [player];
}

/* Same time-lapse clock as Android's ReplayTimeline. Short clips slow down for readability. */
function replayTimeline(ats, reading = false) {
  const starts = [];
  const openingMs = [500, 300, 150, 50];
  let clock = 0;
  ats.forEach((at, i) => {
    starts.push(clock);
    // Match ReplayTimeline. Appending captures cannot retime earlier
    // pictures. Round up so inserting one cannot shorten the total.
    const gap = i ? at - ats[i - 1] : 0;
    const interval = Math.ceil(Math.max(5000, Math.min(40000, gap)) / 40);
    clock += reading ? 2000 : i === 0 ? 1000 : Math.min(1000, interval + (openingMs[i - 1] ?? 0));
  });
  // Match Android. Only actual captures are jump targets, including across idle gaps.
  const chapters = [];
  const minimum = 15 * 60000, maximum = 2 * minimum;
  if (ats.at(-1) - ats[0] > maximum) {
    let first = 0;
    for (let end = 1; end <= ats.length; end++) {
      if (end < ats.length && ats[end] - ats[end - 1] < minimum) continue;
      const span = ats[end - 1] - ats[first];
      const parts = Math.max(1, Math.ceil(span / maximum));
      chapters.push(first);
      let part = 1;
      for (let i = first + 1; i < end; i++) {
        if (part < parts && (ats[i] - ats[first]) * parts >= span * part) {
          chapters.push(i);
          part++;
        }
      }
      first = end;
    }
  }
  // Keep the largest gap in each 5% of the playback rail. Count all
  // intervals in the description, even when markers share a bucket.
  const markers = new Map();
  const gapAt = i => ats[i] - ats[i - 1];
  let gapCount = 0, longestGap = null;
  for (let i = 1; i < ats.length; i++) {
    if (gapAt(i) < 60000) continue;
    gapCount++;
    if (longestGap == null || gapAt(i) > gapAt(longestGap)) longestGap = i;
    const bucket = Math.floor(20 * starts[i] / clock);
    if (!markers.has(bucket) || gapAt(i) > gapAt(markers.get(bucket))) markers.set(bucket, i);
  }
  const holdAt = i => (starts[i + 1] ?? clock) - starts[i];
  return {
    chapters, gapCount, longestGap, gapMarkers: [...markers.values()],
    // Label actual captures, even when a long idle gap was compressed.
    get captureQuarters() {
      if (ats.length < 3) return [];
      const indices = [1, 2, 3].map(q => this.frameAt(Math.floor(clock * q / 4)));
      return new Set(indices.map(i => Math.floor(ats[i] / 60000))).size === 3 ? indices : [];
    },
    duration: clock,
    jumpMs: clock < 15000 ? 1000 : 5000,
    holdAt,
    stallMs: (i, speed) => Math.max(250, Math.min(900, Math.floor(holdAt(i) / speed))),
    startOf: (i) => starts[Math.max(0, Math.min(starts.length - 1, i))] ?? 0,
    frameAt(position) {
      if (!starts.length) return -1;
      let low = 0, high = starts.length - 1;
      while (low < high) { const mid = (low + high + 1) >> 1; if (starts[mid] <= position) low = mid; else high = mid - 1; }
      return low;
    },
  };
}
/* Spoken form for screen readers, the same as Android's ReplayTimeline.spoken: 「1 分 5 秒」. */
function replaySpoken(ms) {
  const t = Math.floor(Math.max(0, ms) / 1000), h = Math.floor(t / 3600), m = Math.floor((t % 3600) / 60), s = t % 60;
  return `${h ? `${h} 小時 ` : ""}${h || m ? `${m} 分 ` : ""}${s} 秒`;
}
// Duration units keep playback seconds distinct from capture times near midnight.
function replayPlaybackTime(ms) {
  const seconds = Math.floor(Math.max(0, ms) / 1000);
  if (seconds < 60) return `${seconds} 秒`;
  if (seconds < 3600) return `${Math.floor(seconds / 60)}分${String(seconds % 60).padStart(2, "0")}秒`;
  return replayClock(ms);
}
/* 0:07, 12:30, 1:02:03. */
function replayClock(ms) {
  const t = Math.floor(Math.max(0, ms) / 1000), h = Math.floor(t / 3600), m = Math.floor((t % 3600) / 60), s = t % 60;
  return h ? `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}` : `${m}:${String(s).padStart(2, "0")}`;
}
function editCard(c, back = null) {
  modal(cardTitle(c), (p) => {
    const seq = renderSeq;
    const current = () => seq === renderSeq && p.isConnected && $("#modal").open;
    const render = () => {
      p.replaceChildren();
      $("#modal-title").textContent = cardTitle(c);
      cardDetail(p, c, {
        current,
        openVisit: (visit, visitKey) => editCard(visit, () => {
          editCard(c);
          $("#modal-body").querySelector(`[data-key="${CSS.escape(visitKey)}"]`)?.focus();
        }),
        saved: async (key) => {
          // The timeline behind the dialog refreshes once the dialog closes.
          refreshOnClose = true;
          savedInDialog = true;
          render();
          p.querySelector(`[data-key="${CSS.escape(key)}"]`)?.focus();
          announceSaved(p);
        },
      });
    };
    render();
  }, { back, activityDetail: true });
}

/* ---------- 回顧: day / week overview, AI recap and asking the AI ---------- */
function reviewRange() {
  const today = journalDate();
  const dates = reviewMode === "week" ? visibleDates().filter((d) => d <= today) : [day];
  return { dates, from: windowFor(dates[0])[0], to: windowFor(dates.at(-1))[1] };
}
async function reviewPage(parent, seq) {
  const { from, to } = reviewRange();
  const [week, overview, saved] = await Promise.all([
    reviewMode === "week" ? loadDays(visibleDates(), seq, false) : null,
    soft(`/v1/overview?from_ms=${from}&to_ms=${to}`),
    soft(`/v1/briefs?from_ms=${from}&to_ms=${to}`),
  ]);
  live(seq);
  const today = journalDate();
  week?.days.forEach((d) => {
    if (d.date <= today && !d.unavailable && (!d.truncated || d.cards.length)) knownDays.set(d.date, d.cards.length);
  });
  const partialDays = week?.days.filter((d) => d.truncated || d.unavailable).length ?? 0;
  add(parent, bannerSlot({ partialDays, label: periodLabel() }));
  // Weekly evidence comes first; configured AI remains available below it.
  const layout = el("div", null, "review-layout");
  const main = el("div", null, "review-col"), side = el("div", null, "review-col");
  add(layout, main, side);
  add(parent, layout);
  if (week) add(main, weeklyActivityPanel(week.days));
  timeSplit(week ? side : main, overview, partialDays > 0);
  briefCard(main, saved, from, to);
  if (week) add(side, weeklyAppsPanel(overview?.apps));
  else topApps(side, overview);
  topics(side, overview);
  if (ai.enabled) askPanel(main, from, to);
}
function askDisclosure(host) {
  return `會把問題和這段時間的活動卡送到 ${host}（不含截圖）。`;
}
function askExamples(mode) {
  return mode === "week"
    ? ["這週花最多時間在哪？", "這週學了什麼？", "這週有哪些分心的時段？"]
    : ["今天花最多時間在哪？", "今天學了什麼？", "有哪些分心的時段？"];
}
function periodWord() {
  if (reviewMode === "week") return "這週";
  return day === journalDate() ? "今天" : "這天";
}
function briefCard(parent, saved, from, to) {
  const kind = reviewMode === "week" ? "weekly" : "daily";
  const box = panel(null, "brief-card");
  add(parent, box);
  const head = keyed(el("h2", "AI 回顧"), "brief-title");
  head.tabIndex = -1;
  add(box, head);
  const brief = saved?.briefs.find((b) => b.kind === kind && b.from_ms < to && b.to_ms > from);
  if (!ai.enabled) {
    if (!brief) box.classList.add("brief-setup");
    add(
      box,
      el("p", brief ? brief.text : "尚未設定 AI", brief ? "brief-text" : "muted"),
      row(keyed(btn("設定 AI", () => go("settings", "settings-ai")), "brief-setup")),
    );
    return;
  }
  const generate = async () => {
    try {
      await api("/v1/briefs", {
        id: crypto.randomUUID(),
        from_ms: from,
        to_ms: to,
        kind,
        provider_id: ai.provider_id,
        consent: true,
      });
    } catch (error) {
      if (error.status !== 409) throw error;
      // The saved AI changed elsewhere; nothing was sent. Show the new destination.
      ai = await api("/v1/ai");
      focusKey = "brief-generate";
      await shell();
      notice("AI 設定剛被更改，回顧沒有產生。請確認後再按一次。", true);
      return;
    }
    focusKey = "brief-title";
    await shell();
  };
  const destination = el("p", `產生回顧會把這段時間的活動卡送到 ${aiLabel(ai)}（${providerHost()}），不含截圖。`, "disclosure");
  if (!saved) add(box, el("p", "暫時讀不到已保存的回顧；請重新整理。", "callout warn"));
  if (brief) {
    add(
      box,
      el("p", brief.text, "brief-text"),
      el("p", "AI 產生，可能有誤，請對照時間軸。", "hint"),
      destination,
      row(
        keyed(btn("重新產生", generate), "brief-generate"),
        keyed(btn("刪除", async () => {
          if (!(await ask("刪除這份 AI 回顧？無法復原", "只會刪除這一份 AI 回顧；活動卡和其他回顧不受影響。", "刪除", true))) return;
          await api(`/v1/briefs/${encodeURIComponent(brief.id)}`, null, "DELETE");
          focusKey = "brief-generate";
          await shell();
        }, "text-btn"), "brief-delete"),
      ),
    );
  } else {
    add(
      box,
      el("p", `還沒有${periodWord()}的回顧。`, "muted"),
      destination,
      row(keyed(btn("產生 AI 回顧", generate, "primary generate"), "brief-generate")),
    );
  }
}
function timeSplit(parent, overview, partial = false) {
  const box = panel("時間分配", "split-card");
  add(parent, box);
  add(box, el("p", "僅計算收到的活動卡，未記錄時段不在比例中。", "hint"));
  if (partial) add(box, el("p", "分類與 App 時數來自整週統計，可能高於已載入的每日合計。", "hint"));
  if (!overview) return failed(box, "時間分配");
  const rows = overview.categories.filter((c) => c.duration_ms > 0).sort((a, b) => b.duration_ms - a.duration_ms);
  const total = rows.reduce((n, c) => n + c.duration_ms, 0);
  if (!rows.length) return add(box, el("p", "這段時間沒有活動卡；空白不會被猜測或填補。", "muted"));
  add(box.querySelector("h2"), tokenText("span", duration(total), "review-total"));
  const chart = el("ul", null, "bars");
  rows.forEach((c) => {
    const style = styleFor(c.category);
    const bar = add(el("div", null, "bar"), el("i"));
    bar.style.setProperty("--progress", `${(c.duration_ms / total) * 100}%`);
    bar.style.setProperty("--cat", style.color);
    add(chart, add(
      el("li", null, "chart-row"),
      catChip(style),
      bar,
      tokenText("small", `${duration(c.duration_ms)} · ${Math.round((c.duration_ms / total) * 100)}%`),
    ));
  });
  add(box, chart);
}
/* Apps share one color. Category colors keep a single meaning on this page. */
function appBars(apps) {
  const total = apps.reduce((sum, item) => sum + item.duration_ms, 0);
  const chart = el("ul", null, "bars app-bars");
  for (const item of apps) {
    const bar = add(el("div", null, "bar"), el("i"));
    bar.style.setProperty("--progress", `${100 * item.duration_ms / apps[0].duration_ms}%`);
    bar.style.setProperty("--cat", "var(--accent)");
    add(chart, add(el("li", null, "chart-row"), el("span", appName(item.app), "app-bar-name"), bar,
      tokenText("small", duration(item.duration_ms))));
  }
  return add(el("div"), chart, tokenText("p", `前 ${apps.length} 項合計 ${duration(total)}`, "hint"));
}
function weeklyAppsPanel(apps) {
  const top = panel("常用應用程式", "apps-card");

  if (!apps) {
    add(top, el("p", "目前無法載入 App 使用統計。", "muted"));
    return top;
  }
  const ranked = apps.filter(item => item.duration_ms > 0).slice(0, 5);
  if (!ranked.length) {
    add(top, el("p", "這週沒有 App 使用時間。", "muted"));
    return top;
  }
  if (ranked.length === 1) {
    const [only] = ranked;
    return add(top, add(el("div", null, "single-app"), el("strong", appName(only.app)),
      tokenText("span", `${duration(only.duration_ms)} · 100%`)));
  }
  add(top, appBars(ranked));
  return top;
}

function topApps(parent, overview) {
  const box = panel("常用應用程式", "apps-card");
  add(parent, box);
  if (!overview) return failed(box, "常用應用程式");
  const apps = overview.apps.filter((a) => a.duration_ms > 0).slice(0, 5);
  if (!apps.length) return add(box, el("p", "這段時間沒有 app 記錄。", "muted"));
  add(box, appBars(apps));
}
/* Topics only when the server labelled them with the model; local keywords are just card titles. */
function topicsVisible(overview) {
  return ["model", "mixed"].includes(overview?.keyword_mode) && (overview.title_keywords || []).length > 0;
}
function topics(parent, overview) {
  if (!topicsVisible(overview)) return;
  const words = overview.title_keywords;
  const box = panel("主題", "topics-card");
  const chips = el("div", null, "chips topic-chips");
  words.slice(0, 12).forEach(([word]) => add(chips, el("span", word, "chip")));
  add(box, chips);
  add(parent, box);
}
function weeklyActivityPanel(days) {
  const today = journalDate();
  const rows = weekActivityRows(days, today);
  const scale = Math.max(3600000, ...rows.map(row => Math.ceil(row.total / 3600000) * 3600000));
  const box = panel("每日記錄比較", "weekly-activity");
  box.querySelector("h2").replaceChildren(el("span", "每日記錄比較", "week-heading-full"), el("span", "比較", "week-heading-short"));
  add(box, tokenText("p", `滿格 ${duration(scale)}${rows.some(r => r.truncated) ? " · 斜線為部分載入" : ""}`, "hint week-legend"));
  const list = el("ol", null, "week-day-list week-comparison-list");
  for (const row of rows) {
    const status = weekRowStatus(row, today);
    const key = `week-day-${row.date}`;
    // Every past/today row is one button: date, bar, status text and ›.
    const detail = row.future ? el("div") : keyed(btn("", async () => {
      // Choosing a day explicitly leaves any search kept open across tabs.
      search = null;
      weekReturnKey = key;
      day = row.date;
      await go("timeline", "timeline-content");
    }), key);
    detail.className = `week-day-link week-comparison-row${row.future ? " is-future" : ""}${row.truncated ? " is-partial" : ""}`;
    if (!row.future) detail.id = key;
    const track = el("span", null, "week-horizontal-track");
    track.setAttribute("aria-hidden", "true");
    if (row.total && !row.future) {
      const fill = el("i", null, row.truncated ? "is-partial" : "");
      fill.style.width = `${row.total / scale * 100}%`;
      add(track, fill);
    }
    const chevron = row.future ? null : el("span", "›", "week-row-chevron");
    chevron?.setAttribute("aria-hidden", "true");
    const dateLabel = add(el("strong", null, "week-row-date"), tokenText("span", shortDate(row.date), "week-full"));
    add(dateLabel, el("span", compactDate([row.date]).join(""), "week-short"));
    const brief = row.unavailable ? "暫時讀不到" : row.future || row.truncated ? status
      : !row.total ? "無記錄" : row.date === today ? status : duration(row.total);
    const amount = text => text.replaceAll(" 小時", "\u00a0小\u2060時").replaceAll(" 分", "\u00a0分");
    // Compound durations need the whole row at large text sizes.
    if (/小時.*分/.test(brief)) detail.classList.add("is-compound");
    const ongoing = row.date === today && !row.truncated && row.total > 0;
    const dateOnly = el("span", compactDate([row.date]).join(""), "week-date-only");
    const shortStatus = el("span", amount(brief), "week-status-brief");
    if (ongoing || (row.truncated && row.total)) {
      if (ongoing) detail.classList.add("is-today");
      add(dateOnly, el("span", ongoing ? "今天 · 累積中" : "部分載入", "week-date-note"));
      shortStatus.textContent = (ongoing ? "" : "至少 ") + amount(duration(row.total));
    }
    add(dateLabel, dateOnly);
    add(detail, dateLabel, track, add(el("span", null, "week-row-status"),
      el("span", amount(status), "week-status-full"), shortStatus), chevron);
    if (!row.future) {
      // The visible date and duration form the name at every width. Supply only
      // the information absent from the compact row for screen readers.
      if (brief !== status) {
        const extra = row.unavailable ? null : row.total ? weekTopText(row.topCategories) : "不代表沒有活動";
        if (extra) add(detail.querySelector(".week-row-status"), el("span", `，${extra}`, "week-brief-extra sr-only"));
      }
      add(detail, el("span", "開啟這天的時間軸", "sr-only"));
    }
    add(list, add(el("li"), detail));
  }
  const toggle = btn("", () => {
    showWeekDetails = !showWeekDetails;
    syncWeekMode();
    toggle.scrollIntoView({ block: "nearest" });
  }, "text-btn week-toggle");
  function syncWeekMode() {
    box.classList.toggle("week-expanded", showWeekDetails);
    toggle.textContent = showWeekDetails ? "精簡" : "每日詳情";
    toggle.setAttribute("aria-label", showWeekDetails ? "精簡每日比較" : "每日詳情，展開每日分類、時長與記錄狀態");
    toggle.setAttribute("aria-expanded", String(showWeekDetails));
  }
  syncWeekMode();
  box.querySelector(".week-legend").before(toggle);
  add(box, list);
  const mean = recordedWeekAverage(rows, today);
  if (mean) {
    const info = el("details", null, "week-average");
    const dates = mean.counted.map(row => shortDate(row.date, false)).join("、");
    add(box, add(info, tokenText("summary", `日均 ${mean.average}，僅計完整且有記錄的 ${mean.counted.length} 天，不含今天`),
      tokenText("p", `計入 ${dates}。不含今天、未記錄和部分載入的日子。`, "hint")));
  }
  const more = el("details", null, "week-hours-disclosure");
  add(more, el("summary", "查看一週活動時段"));
  const heatmap = el("div", null, "week-hours");
  heatmap.style.setProperty("--week-hours", Math.max(...rows.map(row => row.buckets.length), 24));
  const summaries = el("ul", null, "week-hour-details");
  for (const row of rows) {
    const strip = el("div", null, "week-hours-row");
    strip.setAttribute("aria-hidden", "true");
    add(strip, el("span", row.date.slice(5).replace("-", "/"), "week-hours-day"));
    for (const bucket of row.buckets) {
      const cell = el("span", null, row.future ? "week-hours-cell is-future" : "week-hours-cell");
      cell.style.setProperty("--week-intensity", `${bucket.ms ? 18 + Math.round(72 * bucket.ms / bucket.capacity) : 0}%`);
      add(strip, cell);
    }
    add(heatmap, strip);
    const hours = row.buckets.filter(bucket => bucket.ms > 0)
      .map(bucket => `${bucket.label}${bucket.offset ? " " + bucket.offset : ""}（${duration(bucket.ms)}）`).join("、");
    const text = hours ? (row.truncated ? "部分載入 · " : "") + hours : weekRowStatus(row, today);
    add(summaries, el("li", `${shortDate(row.date)}：${text}`));
  }
  add(more, heatmap, summaries);
  add(box, more);
  return box;
}

function weekAverage(sum, elapsed) {
  return `平均每天 ${duration(sum / elapsed)}（已過 ${elapsed} 天）`;
}
/* Week bar values: one decimal hour, e.g. 4.1 時. */
function weekHours(ms) {
  return `${(Math.max(0, ms) / 3600000).toFixed(1)} 時`;
}
function askPanel(parent, from, to) {
  const box = panel(null, "ask-card");
  add(parent, box);
  add(box, el("h2", "問 AI"));
  if (!ai.enabled) {
    add(
      box,
      el("p", "設定 AI 之後，就能問它關於這段時間的問題。", "muted"),
      row(keyed(btn("先設定 AI", () => go("settings", "settings-ai")), "ask-setup")),
    );
    return;
  }
  // The period identity, not its end: today's range grows on every render.
  const key = `${reviewMode}:${reviewMode === "week" ? weekDates()[0] : day}`;
  if (!askState || askState.key !== key)
    askState = { key, conversationId: crypto.randomUUID(), messages: [], pending: null, error: "", draft: askState?.draft || "" };
  const state = askState;
  const log = el("div", null, "ask-log");
  log.setAttribute("role", "log");
  log.setAttribute("aria-label", "問答");
  const form = el("form", null, "ask-form");
  const label = el("label", "問問這段時間", "sr");
  const input = keyed(el("input"), "ask-input");
  input.id = "ask-input";
  label.htmlFor = input.id;
  input.type = "text";
  input.maxLength = 1000;
  input.placeholder = "問問這段時間…";
  input.autocomplete = "off";
  input.value = state.draft;
  input.oninput = () => (state.draft = input.value);
  const send = keyed(el("button", null, "send-btn"), "ask-send");
  send.setAttribute("aria-label", "送出");
  send.title = "送出";
  add(send, icon("send"));
  send.type = "submit";
  add(form, label, input, send);
  const ideas = el("div", null, "chips ask-ideas");
  ideas.setAttribute("role", "group");
  ideas.setAttribute("aria-label", "範例問題（只會填入輸入框）");
  askExamples(reviewMode).forEach((text) =>
    add(ideas, btn(text, () => {
      input.value = state.draft = text;
      input.focus();
    }, "chip")),
  );
  const waiting = () => activeAsk?.state === state;
  const renderLog = () => {
    log.replaceChildren();
    log.setAttribute("aria-busy", String(waiting()));
    state.messages.forEach((m) => {
      const bubble = el("div", null, `message ${m.role}`);
      add(bubble, el("small", m.role === "user" ? "你" : "AI"), el("p", m.text));
      add(log, bubble);
    });
    if (waiting()) {
      const wait = el("div", null, "message assistant pending");
      wait.setAttribute("role", "status");
      add(wait, el("small", "AI"), el("p", "正在回答…"));
      add(log, wait);
    }
    if (state.error) {
      const fail = el("p", state.error, "callout warn");
      fail.setAttribute("role", "alert");
      add(log, fail);
    }
    if (!log.childElementCount) add(log, el("p", "問題和回答會出現在這裡", "ask-empty"));
  };
  const refresh = refreshAsk = () => {
    if (!box.isConnected) return;
    send.disabled = !!activeAsk;
    send.setAttribute("aria-busy", String(waiting()));
    if (input.value !== state.draft) input.value = state.draft;
    renderLog();
  };
  form.onsubmit = (event) => {
    event.preventDefault();
    safe(async () => {
      if (activeAsk) throw Error("上一個問題還在等回答，完成後才能再問。");
      const q = input.value.trim();
      if (!q) throw Error("請先輸入問題。");
      // The question is sent only now, after an explicit send, to the saved provider.
      const requestKey = JSON.stringify([state.conversationId, q, from, to, ai.provider_id]);
      if (state.pending?.key !== requestKey)
        state.pending = {
          key: requestKey,
          body: {
            conversation_id: state.conversationId,
            request_id: crypto.randomUUID(),
            question: q,
            from_ms: from,
            to_ms: to,
            provider_id: ai.provider_id,
            consent: true,
          },
        };
      const message = { role: "user", text: q };
      const op = activeAsk = { state, epoch: askEpoch, retry: state.pending, message };
      const owns = () => op.epoch === askEpoch && askState === state;
      state.error = "";
      state.messages.push(message);
      state.draft = "";
      refresh();
      let conflict = false;
      try {
        const result = await api("/v1/ask", op.retry.body, undefined, owns);
        if (!owns()) return;
        if (state.pending === op.retry) state.pending = null;
        state.messages.push({ role: "assistant", text: result.answer });
        state.messages = state.messages.slice(-20);
      } catch (e) {
        if (!owns()) return;
        // Remove exactly this optimistic turn and give the question back.
        state.messages = state.messages.filter((m) => m !== message);
        if (!state.draft) state.draft = q;
        if (e.status === 409) {
          // Changed AI settings or a reused request: never retry automatically.
          conflict = true;
          state.pending = null;
          state.conversationId = crypto.randomUUID();
          state.messages = [];
          state.error = "AI 設定剛被更改，這個問題沒有送出。確認後再送一次。";
        } else state.error = `這次沒有問成功：${e.message}。問題已放回輸入框，可以再送一次。`;
      } finally {
        if (activeAsk === op) activeAsk = null;
        refreshAsk?.();
      }
      if (conflict && owns() && page === "review") {
        ai = await api("/v1/ai");
        focusKey = "ask-input";
        await shell();
      }
    }, send);
  };
  add(
    box,
    log,
    form,
    ideas,
    add(el("p", null, "disclosure"),
      document.createTextNode(askDisclosure(providerHost()).replace("（不含截圖）。", "")),
      el("span", "（不含截圖）。", "nowrap")),
  );
  // The page is built off-screen, so render the retained conversation directly.
  send.disabled = !!activeAsk;
  renderLog();
}

/* ---------- devices, settings and support ---------- */
function deviceAuthenticationLabel(device) {
  if (!Object.hasOwn(device, "last_authenticated_ms")) return "伺服器尚未提供連線驗證狀態。";
  return Number.isFinite(device.last_authenticated_ms) && device.last_authenticated_ms > 0
    ? `最近通過驗證：${stamp(device.last_authenticated_ms)}（約到分鐘；不代表同步或錄製成功）`
    : "尚無連線驗證記錄。";
}
async function devicesDialog() {
  const seq = renderSeq, openingEpoch = modalEpoch;
  const priorContent = $("#modal").open ? $("#modal-body").lastElementChild : null;
  const openingCurrent = () => seq === renderSeq && openingEpoch === modalEpoch &&
    (!priorContent || ($("#modal").open && priorContent.isConnected));
  let data;
  try { data = await api("/v1/devices", undefined, undefined, openingCurrent); }
  catch (error) { if (openingCurrent()) throw error; else return; }
  if (!openingCurrent()) return;
  modal("裝置金鑰", (p) => {
    const current = () => p.isConnected && seq === renderSeq;
    const pendingHint = el("p", "金鑰變更處理中時，不能同時送出另一筆變更；請稍後再試。這裡的草稿會保留。", "callout");
    pendingHint.setAttribute("role", "status");
    pendingHint.hidden = !deviceChangePending;
    add(p, pendingHint);
    async function changeDevice(action) {
      if (!current()) return;
      if (deviceChangePending) {
        pendingHint.hidden = false;
        notice("先前的金鑰變更仍在處理，請稍後再試；目前草稿已保留。", false, p);
        return;
      }
      deviceChangePending = true;
      pendingHint.hidden = false;
      const controls = [...p.querySelectorAll("input,select,button")].map(n => [n, n.disabled]);
      controls.forEach(([n]) => { n.disabled = true; });
      try { await action(); }
      catch (error) { if (current()) throw error; }
      finally {
        deviceChangePending = false;
        controls.forEach(([n, disabled]) => { if (n.isConnected) n.disabled = disabled; });
        if (current()) pendingHint.hidden = true;
      }
    }
    add(
      p,
      el(
        "p",
        "為每支手機或每個私人 API 工具建立獨立金鑰（最多 32 把，有效 1–90 天）。Owner 金鑰留作網站登入與復原，不必交給手機或整合工具。",
      ),
    );
    topic(p, "了解權限與撤銷", [
      "日誌權限：手機 app 或私人 API 工具使用，可讀寫私人日誌與 AI 設定，但不能管理裝置或登入這個網站。",
      "僅收集權限：只能上傳活動／情境，並讀取暫停與模型資訊。",
      "撤銷後新的請求立即失效；離線中的手機要到下次同步才會知道。",
    ]);
    const issued = el("details", null, "topic device-issued");
    add(issued, el("summary", `管理已發出的金鑰（${data.devices.length}）`));
    if (!data.devices.length)
      add(issued, el("p", "還沒有裝置金鑰。", "muted"));
    data.devices.forEach((d) =>
      add(
        issued,
        add(
          el("article", null, "card"),
          el("h3", d.label),
          el(
            "p",
            `${d.scope === "journal" ? "日誌" : "僅收集"} · ${d.expires_ms < Date.now() ? "已到期" : "到期"} ${stamp(d.expires_ms)}`,
          ),
          el("p", deviceAuthenticationLabel(d), "muted"),
          btn("撤銷這把金鑰", async () => {
            if (
              !(await ask(
                `撤銷「${d.label}」？`,
                "這支裝置將無法再連線；已存入的日誌仍然保留。需要時可以重新建立金鑰。",
                "撤銷金鑰",
                true,
              ))
            )
              return;
            if (!current()) return;
            await changeDevice(async () => {
              await api(`/v1/devices/${d.id}`, null, "DELETE", current);
              if (!current()) return;
              refreshOnClose = true;
              await devicesDialog();
            });
          }),
        ),
      ),
    );
    add(p, el("h3", "建立新的金鑰"), el("p", "建立請求送出後，關閉視窗不會取消。若沒有看到一次性金鑰，請重新開啟清單，撤銷那把金鑰後再建立。", "muted"));
    const label = field(p, "裝置或工具名稱", "", "text", "例如「我的 Pixel」或「私人時間軸工具」，方便之後辨識與撤銷。"),
      scope = select(
        p,
        "權限",
        [
          ["journal", "日誌（手機 app）"],
          ["collector", "僅收集（上傳工具）"],
        ],
        "journal",
      ),
      days = field(p, "有效天數（1–90）", 30, "number");
    label.maxLength = 80;
    days.min = "1";
    days.max = "90";
    days.inputMode = "numeric";
    add(
      p,
      add(el("div", null, "actions"), btn(
        "建立裝置金鑰",
        async () => {
          if (!label.value.trim()) throw Error("請填寫裝置名稱");
          if (!Number.isInteger(+days.value) || +days.value < 1 || +days.value > 90)
            throw Error("有效天數需為 1–90 的整數");
          const payload = { label: label.value.trim(), scope: scope.value, days: +days.value };
          await changeDevice(async () => {
            const result = await api("/v1/devices", payload, "POST", current);
            if (!current()) return;
            refreshOnClose = true;
            modal("這把金鑰只顯示這一次", (body) => {
              const journal = payload.scope === "journal";
              add(body,
                el("p", journal ? "日誌金鑰 · 手機 app 或私人 API 工具" : "僅收集金鑰 · 私人上傳工具"),
                el("p", "關閉後無法再次讀取這把金鑰；請先私下保存。遺失時從金鑰清單撤銷並重建。", "muted"),
                rich("p", "", "伺服器網址：", code(location.origin)),
              );
              const secret = field(body, "裝置金鑰", result.token, "password");
              secret.readOnly = true;
              const show = check(body, "顯示金鑰");
              show.onchange = () => (secret.type = show.checked ? "text" : "password");
              add(
                body,
                el(
                  "p",
                  "請用私人方式帶到手機或工具（例如密碼管理器）；不要放進網址、截圖或聊天訊息。",
                  "muted",
                ),
              );
              if (journal) topic(body, "連接 Android 手機", [
                "安裝並開啟 PocketLog app，填入上方伺服器網址與這把日誌金鑰，按「驗證並連線」。",
                "回到網站的時間軸，最上面的狀態列會顯示手機是否已連線。記錄與截圖需在手機授權。AI 自動整理由伺服器設定控制。",
              ]);
              topic(body, journal ? "連接私人 API 工具" : "設定私人上傳工具", [
                ["以 HTTPS 連線至上方伺服器，透過 ", code("Authorization: Bearer <裝置金鑰>"), " 請求標頭帶入金鑰；不要放進網址。"],
                journal
                  ? "這把金鑰可讀寫私人日誌與 AI 設定；不能管理金鑰或登入網站。若要讀取時間軸，請遵守 API 文件中的時間範圍與讀取上限。"
                  : "只可 POST /v1/activities、POST /v1/observations，及 GET /v1/collection、GET /v1/ai。不能讀取日誌、用於 Android app 或登入網站。",
                "金鑰本身不代表同意擷取或模型處理；上傳活動與情境前仍須有使用者的明確同意。",
              ], link("API 文件與安全連線範例", `${REPO}/blob/main/docs/API.md`));
              add(body,
                add(
                  el("div", null, "actions"),
                  btn("複製金鑰", async () => {
                    await navigator.clipboard.writeText(secret.value);
                    notice("已複製裝置金鑰；用完請清除剪貼簿");
                  }),
                  btn("我已保存，關閉", () => close(), "primary"),
                ),
              );
            });
          });
        },
        "primary",
      )),
    );
    add(p, issued);
  });
}
function failed(parent, what) {
  add(parent, el("p", `暫時讀不到${what}；請重新整理。`, "callout warn"));
}
function settingsSection(parent, id, title, state, stateClass = "", open = null) {
  const s = el("section", null, open ? "settings-section linked" : "settings-section");
  s.dataset.section = id;
  s.setAttribute("aria-labelledby", `settings-${id}-title`);
  const h = keyed(el("h2", open ? null : title), `settings-${id}`);
  h.id = `settings-${id}-title`;
  h.tabIndex = -1;
  if (open) add(h, add(keyed(btn("", open.action, "section-link"), open.key), el("span", title), el("span", "›", "chevron")));
  add(s, h);
  if (state) add(s, el("p", state, `state-line ${stateClass}`.trim()));
  add(parent, s);
  return s;
}
/* Last contact in compact form, e.g. 11/17 03:17. */
function shortStamp(ms) {
  const d = new Date(ms);
  return `${d.getMonth() + 1}/${d.getDate()} ${time(ms)}`;
}
function latestContact(phones) {
  return Math.max(0, ...phones.map((d) => (Number.isFinite(d.last_authenticated_ms) ? d.last_authenticated_ms : 0)));
}
function phoneStale(phones, now) {
  const last = latestContact(phones);
  return last > 0 && now - last > 86400000;
}
/* The web never claims 記錄中 from last-seen alone. */
/* The section line only covers what is not a device's own status. */
function recordState(control, phones) {
  if (!control) return "暫時讀不到記錄狀態";
  if (control.paused) return "已暫停：伺服器不接受新的記錄";
  if (!phones) return "暫時讀不到手機狀態";
  if (!phones.length) return "還沒有連接手機";
  return "";
}
/* Each device's own status: 最後連線 11/17 03:17, stale or never connected. */
function deviceStatus(device, now) {
  if (!Object.hasOwn(device, "last_authenticated_ms")) return "伺服器沒有提供連線時間";
  const last = device.last_authenticated_ms;
  if (!(Number.isFinite(last) && last > 0)) return "還沒連線過";
  return now - last > 86400000 ? `超過一天沒有連線（最後 ${shortStamp(last)}）` : `最後連線 ${shortStamp(last)}`;
}
/* A navigation row: one line of state, a chevron, opens a dialog. */
function navRow(text, key, open, primary = false) {
  const b = keyed(btn("", open, primary ? "nav-row primary" : "nav-row"), key);
  add(b, el("span", text), el("span", "›", "chevron"));
  return b;
}
const SETTINGS_SECTIONS = [["record", "記錄"], ["ai", "AI"], ["categories", "分類"], ["devices", "連線與裝置"], ["data", "資料"], ["help", "說明"]];
async function settingsPage(parent, seq) {
  const [devices, control, status, schedule] = await Promise.all([
    soft("/v1/devices"),
    soft("/v1/collection"),
    soft("/v1/status"),
    ai.enabled ? soft("/v1/briefs/schedule") : null,
  ]);
  live(seq);
  const now = Date.now();
  const phones = devices ? devices.devices.filter((d) => d.scope === "journal") : [];
  const activePhones = phones.filter((d) => d.expires_ms > now);

  // Every section, including 說明, is one tap away.
  const jump = el("div", null, "section-jump");
  jump.setAttribute("role", "navigation");
  jump.setAttribute("aria-label", "設定的段落");
  const mark = (id) => jump.querySelectorAll("button").forEach((b) => {
    const on = b.dataset.key === `jump-${id}`;
    b.classList.toggle("current", on);
    if (on) {
      b.setAttribute("aria-current", "location");
      // Scroll only the chip row sideways; never move the page.
      if (jump.scrollWidth > jump.clientWidth)
        jump.scrollLeft = Math.max(0, b.offsetLeft - jump.offsetLeft - 14);
    } else b.removeAttribute("aria-current");
  });
  let jumpY = null;
  SETTINGS_SECTIONS.forEach(([id, name]) =>
    add(jump, keyed(btn(name, () => {
      mark(id);
      const heading = focusTarget(`settings-${id}`);
      heading?.focus({ preventScroll: true });
      heading?.closest("section").scrollIntoView({ block: "start" });
      jumpY = window.scrollY;
    }, "chip"), `jump-${id}`)));
  add(parent, jump);
  // A jump may land short of the heading at the bottom of the page.
  // Honor the chosen destination until the reader scrolls again.
  jump.syncPosition = () => {
    const docked = innerWidth < 1100 && getComputedStyle(jump).position === "sticky";
    const covered = docked ? jump.offsetHeight : 0;
    const clearance = covered + "px";
    if (parent.style.getPropertyValue("--section-clear") !== clearance)
      parent.style.setProperty("--section-clear", clearance);
    if (jumpY === window.scrollY) return;
    jumpY = null;
    const end = window.scrollY + innerHeight >= document.documentElement.scrollHeight - 2;
    const visible = [...parent.querySelectorAll(".settings-section")]
      .find((section) => section.getBoundingClientRect().bottom > Math.max(covered + 14, innerHeight * 0.2));
    if (end) mark("help");
    else if (visible) mark(visible.dataset.section);
  };
  mounted.push(() => {
    jump.syncPosition();
    const observer = new ResizeObserver(() => {
      if (!jump.isConnected) observer.disconnect();
      else jump.syncPosition();
    });
    observer.observe(jump);
  });

  /* 1. 記錄 — the web shows each phone's last contact instead of capture switches. */
  const record = settingsSection(
    parent,
    "record",
    "記錄",
    recordState(control, devices ? activePhones : null),
    control?.paused || (activePhones.length && phoneStale(activePhones, now)) ? "warn" : "",
  );
  if (!devices) failed(record, "裝置");
  else if (!activePhones.length) {
    if (phones.length) add(record, el("p", "手機金鑰都已過期，請在「連線與裝置」建立新的。", "muted"));
  } else {
    const list = el("ul", null, "device-list");
    // With one phone the state line already says 最後連線; repeat it per phone only when there are several.
    activePhones.forEach((d) => {
      const stale = now - (d.last_authenticated_ms || 0) > 86400000 && d.last_authenticated_ms > 0;
      add(list, add(el("li"), el("strong", d.label), el("small", deviceStatus(d, now), stale ? "stale" : "")));
    });
    add(record, list);
  }
  add(record, el("p", "記錄開關、截圖和排除的應用程式在 Android 手機上調整。", "hint"));
  if (control)
    add(record, toggleSwitch(
      "暫停所有裝置",
      control.paused ? "伺服器已拒收新記錄。各手機下次同步才會停止。" : "暫停後伺服器會拒絕新的記錄。",
      control.paused,
      "settings-collection",
      async (pause) => {
        if (
          !(await ask(
            pause ? "暫停所有裝置？" : "恢復接收手機記錄？",
            pause
              ? ["伺服器會立刻拒收新記錄，刪除未整理的截圖和畫面文字，保留已整理的活動卡。",
                "手機要到下次同步才會停止。如果手機離線直到恢復後才連線，這段期間的記錄可能會補傳。要立即停止，請在手機關閉自動記錄。"]
              : ["手機下次同步時會依原本授權繼續記錄及上傳。恢復不會替手機打開任何權限。",
                "若手機一直離線而沒有收到暫停通知，可能會補傳暫停期間的記錄。"],
            pause ? "暫停" : "恢復記錄",
            pause,
          ))
        )
          return;
        await api("/v1/collection", { ...control, paused: pause }, "PUT");
        focusKey = "settings-collection";
        await shell();
      },
    ));

  /* 2. AI — the card header opens the AI page; title = provider, subtitle = model and automation. */
  const model = settingsSection(
    parent,
    "ai",
    "AI",
    ai.enabled
      ? null
      : ai.available === false
        ? "這台伺服器還沒有地方保存 AI 設定"
        : "尚未設定 · 活動卡只顯示應用程式名稱和畫面文字",
    "",
    { key: "settings-ai-setup", action: () => providerDialog(shell) },
  );
  if (ai.enabled) {
    const brief = schedule ? schedule.enabled && schedule.provider_id === ai.provider_id : null;
    add(
      model,
      el("p", providerName(ai), "row-title"),
      el("p", aiSummary(ai.model, !!ai.auto_summarize, brief), "row-subtitle"),
    );
  } else add(model, row(keyed(btn("設定 AI", () => providerDialog(shell), "primary"), "settings-ai-start")));
  add(
    model,
    add(
      el("div", null, "switch-row"),
      add(el("div", null, "switch-text"), el("span", "輸出語言", "switch-label"), el("small", languageLabel(prefs.output_language))),
      keyed(btn("變更語言", languageDialog, "quiet"), "settings-language"),
    ),
  );

  /* 3. 分類 */
  const sorting = settingsSection(
    parent,
    "categories",
    "分類與規則",
    `${prefs.categories.length} 個分類 · ${(prefs.rules || []).length} 條自動規則`,
    "",
    { key: "settings-categories-edit", action: categoriesDialog },
  );
  const swatches = el("ul", null, "swatches");
  swatches.setAttribute("aria-label", "目前的分類");
  prefs.categories.forEach((c) => {
    const item = el("li");
    item.style.setProperty("--cat", c.color);
    add(item, el("i", null, "dot"), el("span", c.name));
    add(swatches, item);
  });
  add(sorting, swatches);

  /* 4. 連線與裝置 */
  const link1 = settingsSection(
    parent,
    "devices",
    "連線與裝置",
    devices ? `${activePhones.length} 支手機 · ${devices.devices.filter((d) => d.expires_ms > now).length} 把有效的裝置金鑰` : "暫時讀不到裝置金鑰",
  );
  add(
    link1,
    el("p", "手機要填的伺服器網址", "field-label"),
    add(
      el("div", null, "copy-row"),
      el("span", location.origin, "server-url"),
      keyed(btn("複製", async () => {
        await navigator.clipboard.writeText(location.origin);
        notice("已複製伺服器網址");
      }), "settings-copy-origin"),
    ),
    ...originHints(location).map((text) => text === HTTP_NOTE ? httpNote("http-note") : el("p", text, "hint")),
    navRow("管理裝置金鑰", "settings-devices-manage", devicesDialog, !!devices && !devices.devices.length),
    row(keyed(btn("登出這個瀏覽器", async () => {
      await api("/session", null, "DELETE");
      login("signedout");
    }, "link-btn"), "settings-logout")),
  );

  /* 5. 資料 */
  const storage = status?.storage;
  const data = settingsSection(
    parent,
    "data",
    "資料",
    storage ? storageLine(storage) : "暫時讀不到儲存空間",
  );
  if (storage) {
    const used = el("progress");
    used.max = storage.limit_bytes;
    used.value = Math.min(storage.limit_bytes, storage.used_bytes);
    used.setAttribute("aria-label", `儲存空間：已使用 ${gib(storage.used_bytes)}，上限 ${gib(storage.limit_bytes)}`);
    add(
      data,
      used,
      el("p", `截圖 ${storage.image_count.toLocaleString()} 張；超過上限時先刪最舊的截圖，文字永久保留。`, "hint"),
    );
    if (storage.text_only_before_ms)
      add(data, el("p", `${stamp(storage.text_only_before_ms)} 以前只剩文字。`, "hint"));
    add(data, navRow("空間上限", "settings-storage", () => storageDialog(storage)));
  }
  const range = el("select");
  range.id = "export-range";
  keyed(range, "settings-export-range");
  [["1", "今天"], ["7", "最近 7 天"], ["30", "最近 30 天"]].forEach(([v, t]) => {
    const o = el("option", t);
    o.value = v;
    add(range, o);
  });
  range.value = "7";
  const rangeLabel = el("label", "匯出", "field-label");
  rangeLabel.htmlFor = range.id;
  add(
    data,
    rangeLabel,
    add(
      el("div", null, "export-row"),
      range,
      keyed(btn("匯出", async () => {
        const today = journalDate();
        const count = Number(range.value);
        const dates = Array.from({ length: count }, (_, i) => shift(today, i - count + 1)).filter((d) => d >= JOURNAL_START);
        const snapshot = await loadDays(dates, renderSeq);
        await exportData(snapshot.days, snapshot.reviews, snapshot.reviewsTruncated, `${dates[0]}_${today}`);
      }), "settings-export"),
    ),
    el("p", "檔案含私人內容，不含截圖；請自行保管。", "hint"),
    // Destructive actions stay last, low emphasis, behind a 無法復原 confirmation.
    add(el("div", null, "danger-zone"), keyed(btn("刪除全部記錄…", async () => {
      if (
        !(await ask(
          "刪除伺服器上的全部記錄？無法復原",
          [
            "會刪除所有活動卡、截圖、畫面文字、AI 回顧和問答，無法復原。",
            "分類、裝置金鑰和 AI 設定會保留。已匯出的檔案、備份和已送到 AI 提供者的內容不會一起刪除。",
            "請先在手機停止記錄，否則仍連線的手機會繼續上傳。",
          ],
          "刪除全部記錄",
          true,
        ))
      )
        return;
      await api("/v1/journal", null, "DELETE");
      askEpoch++;
      askState = null;
      notice("伺服器上的記錄已刪除");
      await shell();
    }, "text-btn danger-text"), "settings-delete")),
  );

  /* 6. 說明 */
  const help = settingsSection(parent, "help", "說明");
  add(help, el("p", PROMISE, "hint"));
  topic(help, "時間軸沒有活動卡", [
    "確認手機填的是這個網址和一把有效的金鑰（「記錄」會顯示最後連線時間）。",
    "在手機開啟「自動記錄」並允許「使用情況存取」。想記錄畫面才需要允許「輔助使用」並選擇 app。",
    "使用時段約每 15 分鐘整理。請查看手機「同步診斷」與充電、網路限制，也可從時間軸手動上傳。",
  ]);
  topic(help, "手機連不上或金鑰失效", [
    `手機要用和這個網站相同的網址：HTTPS 可以在任何地方使用；http:// 只限${PRIVATE_NETWORKS}裡的位址。`,
    "金鑰有效 1–90 天，過期或撤銷後請建立新的。",
    "更換 Owner 金鑰後，所有手機金鑰都會失效。",
  ]);
  topic(help, "AI 沒有整理", [
    "在「AI 設定」打開「自動整理活動」；更換 AI 後它會自動關閉。",
    "「測試並儲存」只會送一段固定的測試文字。",
  ]);
  topic(help, "找不到 Owner 金鑰", [
    ["在伺服器執行 ", code("./scripts/setup-status.sh production"), " 檢查狀態（不會顯示金鑰）。"],
    "這個網站無法顯示、寄送或重設 Owner 金鑰。",
  ]);
  topic(help, "用自己的程式讀取記錄", [
    "在「管理裝置金鑰」建立一把「日誌」權限的金鑰。",
    ["以 HTTPS 連線，金鑰放在 ", code("Authorization: Bearer"), " 標頭，不要放進網址。"],
    ["用 ", code("GET /v1/activities"), " 分頁讀取活動卡。"],
  ], link("API 文件", `${REPO}/blob/main/docs/API.md`));
  if (status) {
    const tech = el("details", null, "topic");
    add(tech, el("summary", "技術資訊"), el("pre", JSON.stringify(status, null, 2)));
    add(help, tech);
  }
  add(
    help,
    add(
      el("ul", null, "plain links"),
      add(el("li"), link("原始碼與說明", REPO)),
      add(el("li"), link("安裝與第一次使用", `${REPO}/blob/main/docs/SETUP.md`)),
      add(el("li"), link("安全與隱私邊界", `${REPO}/blob/main/docs/SECURITY.md`)),
    ),
    row(keyed(btn("重新看一次介紹", () => onboard(0), "text-btn"), "settings-onboarding")),
  );
}

/* ---------- networks ---------- */
/* Hosts that may use plain http: loopback, RFC 1918, 100.64/10, IPv6 ULA and
   link-local, localhost, *.local/.lan/.internal/.home.arpa and single-label names. */
function isPrivateHost(hostname) {
  const host = String(hostname || "").toLowerCase().replace(/^\[|\]$/g, "").replace(/\.$/, "");
  if (!host) return false;
  const v4 = host.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (v4) {
    const [a, b] = [Number(v4[1]), Number(v4[2])];
    if (v4.slice(1).some((x) => Number(x) > 255)) return false;
    return a === 127 || a === 10 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168) || (a === 100 && b >= 64 && b <= 127);
  }
  if (host.includes(":")) return host === "::1" || /^f[cd][0-9a-f]{0,2}:/.test(host) || /^fe[89ab][0-9a-f]?:/.test(host);
  if (host === "localhost" || !host.includes(".")) return true;
  return [".local", ".lan", ".internal", ".home.arpa", ".localhost"].some((suffix) => host.endsWith(suffix));
}
function isLoopbackHost(hostname) {
  const host = String(hostname || "").toLowerCase().replace(/^\[|\]$/g, "");
  return host === "localhost" || host === "::1" || /^127\./.test(host);
}
/* One line under the phone address: loopback cannot be reached from the phone;
   plain http relies on the VPN／private network. */
function originHints(loc) {
  const hints = [];
  if (isLoopbackHost(loc.hostname)) hints.push("這是本機位址；手機請用 VPN／區網位址");
  if (loc.protocol === "http:") hints.push(HTTP_NOTE);
  return hints;
}
const HTTP_NOTE = "這個連線沒有 HTTPS，資料保護依賴你的 VPN／私人網路";
/* The warning row, kept from breaking inside VPN／私人網路. */
function httpNote(cls) {
  const row = add(el("p", null, `${cls} notice-row`), icon("info"));
  add(row, add(el("span"), document.createTextNode("這個連線沒有 HTTPS，資料保護依賴你的 "), el("span", "VPN／私人網路", "nowrap")));
  return row;
}
const PRIVATE_NETWORKS = "VPN／私人網路（例如 Tailscale、ZeroTier、Headscale、WireGuard、區網）";

/* ---------- AI connection (AI 服務 → 金鑰 → 模型 → 測試並儲存 → 自動化) ---------- */
const AI_PROVIDERS = [
  { id: "openai", name: "OpenAI", protocol: "openai", endpoint: "https://api.openai.com/v1/chat/completions", model: "gpt-5-mini", format: "json_schema", keyUrl: "https://platform.openai.com/api-keys" },
  { id: "anthropic", name: "Anthropic", protocol: "anthropic", endpoint: "https://api.anthropic.com/v1/messages", model: "claude-haiku-4-5", format: "json_schema", keyUrl: "https://console.anthropic.com/settings/keys" },
  { id: "gemini", name: "Google Gemini", protocol: "gemini", endpoint: "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", model: "gemini-2.5-flash", format: "json_schema", keyUrl: "https://aistudio.google.com/apikey" },
  { id: "openrouter", name: "OpenRouter", protocol: "openai", endpoint: "https://openrouter.ai/api/v1/chat/completions", model: "openai/gpt-5-mini", format: "json_object", keyUrl: "https://openrouter.ai/keys" },
  { id: "deepseek", name: "DeepSeek", protocol: "openai", endpoint: "https://api.deepseek.com/chat/completions", model: "deepseek-chat", format: "json_object", images: false, keyUrl: "https://platform.deepseek.com/api_keys" },
  { id: "custom", name: "自訂", note: "OpenAI 相容（CLIProxyAPI、LiteLLM、Ollama…）", protocol: "openai", endpoint: "", model: "", format: "json_object" },
];
/* Turns a provider choice into the saved protocol/endpoint. Endpoints are fixed
   per provider and only typed for 自訂. Throws a user-facing Error when invalid. */
function providerSettings(id, modelInput, customEndpoint = "") {
  const preset = AI_PROVIDERS.find((p) => p.id === id);
  if (!preset) throw Error("請先選擇 AI 提供者。");
  const model = String(modelInput || "").trim();
  if (!model) throw Error("請填寫模型名稱。");
  let endpoint = preset.endpoint;
  if (preset.protocol === "gemini") {
    if (!/^[A-Za-z0-9._-]+$/.test(model)) throw Error("Gemini 模型名稱只能包含英文字母、數字、點、底線或連字號。");
    endpoint = endpoint.replace("{model}", model);
  }
  if (id === "custom") {
    endpoint = String(customEndpoint || "").trim();
    let url;
    try {
      url = new URL(endpoint);
    } catch {
      throw Error("請填寫完整的 API 網址，例如 https://example.com/v1/chat/completions。");
    }
    if (url.protocol !== "https:" && !(url.protocol === "http:" && isPrivateHost(url.hostname)))
      throw Error("API 網址要用 HTTPS；http:// 只接受本機或私人網路裡的位址。");
    if (url.username || url.password) throw Error("API 網址不能包含帳號或密碼；金鑰請填在金鑰欄位。");
  }
  return { protocol: preset.protocol, endpoint, model, response_format: preset.format };
}
/* The base URL shown for a saved OpenAI-compatible endpoint (the server appends /chat/completions). */
function proxyBase(endpoint) {
  return String(endpoint || "").replace(/\/chat\/completions\/?$/, "");
}
/* Body for POST /v1/ai/models. Gemini needs a model in its path, so the typed
   or suggested model is used; an empty key reuses the saved one server-side. */
function modelsRequest(id, modelInput, customEndpoint, key) {
  const preset = AI_PROVIDERS.find((p) => p.id === id);
  if (!preset) throw Error("請先選擇 AI 服務。");
  const model = /^[A-Za-z0-9._-]+$/.test(String(modelInput || "").trim()) ? String(modelInput).trim() : preset.model || "model";
  const settings = providerSettings(id, model, customEndpoint);
  const body = { protocol: settings.protocol, endpoint: settings.endpoint };
  if (key) body.api_key = key;
  return body;
}
/* Model IDs from the server: unique, without Gemini's models/ prefix, at most 300. */
function parseModels(response) {
  const seen = new Set();
  for (const raw of Array.isArray(response?.models) ? response.models : []) {
    const id = typeof raw === "string" ? raw.trim().replace(/^models\//, "") : "";
    if (id && id.length <= 200) seen.add(id);
  }
  return [...seen].slice(0, 300);
}
/* Which provider a saved configuration corresponds to (null when unknown). */
function presetFor(config) {
  if (!config?.endpoint) return null;
  const protocol = config.protocol || "openai";
  for (const p of AI_PROVIDERS) {
    if (p.id === "custom" || p.protocol !== protocol) continue;
    const expected = p.protocol === "gemini" ? p.endpoint.replace("{model}", config.model || "") : p.endpoint;
    if (config.endpoint === expected) return p.id;
  }
  return protocol === "openai" ? "custom" : null;
}
function providerName(config) {
  const preset = AI_PROVIDERS.find((p) => p.id === presetFor(config));
  return preset ? preset.name : providerHost(config);
}
/* claude-haiku-4-5 · 自動整理開啟 · 每日回顧關閉 */
function aiSummary(model, auto, brief) {
  return `${model} · 自動整理${auto ? "開啟" : "關閉"} · 每日回顧${brief === null ? "—" : brief ? "開啟" : "關閉"}`;
}
function aiLabel(config) {
  const preset = AI_PROVIDERS.find((p) => p.id === presetFor(config));
  const name = preset ? preset.name : providerHost(config);
  return `${name} · ${config.model}`;
}
/* Only one AI settings change at a time, across dialogs and pages. */
async function changeProvider(p, current, action) {
  if (!current()) return;
  if (providerChangePending) {
    notice("先前的 AI 設定變更還在處理，請稍候再試；表單內容會保留。", false, p);
    return;
  }
  providerChangePending = true;
  const controls = [...p.querySelectorAll("input,select,button")].map((n) => [n, n.disabled]);
  controls.forEach(([n]) => { n.disabled = true; });
  try { await action(); }
  catch (error) { if (current()) throw error; }
  finally {
    providerChangePending = false;
    controls.forEach(([n, disabled]) => { if (n.isConnected) n.disabled = disabled; });
  }
}
function aiForm(p, saved, probeFailed) {
  const seq = renderSeq;
  const current = () => p.isConnected && seq === renderSeq;
  const initial = presetFor(ai);
  let chosen = ai.enabled ? initial : null;
  if (ai.available === false)
    add(p, el("p", "這台伺服器還沒有地方保存 AI 設定，儲存會失敗。請依安裝文件掛載設定資料夾後再試。", "callout warn"));
  if (ai.enabled && !initial)
    add(p, el("p", `目前使用 ${providerHost()} 的自訂位址。選擇 AI 服務後會取代它。`, "hint"));
  const picker = el("div", null, "provider-list");
  picker.setAttribute("role", "group");
  picker.setAttribute("aria-labelledby", "ai-service-title");
  const form = el("div", null, "ai-form");
  const title = el("h3", "AI 服務");
  title.id = "ai-service-title";
  add(p, title, picker, form);
  const renderPicker = () => {
    picker.replaceChildren(...AI_PROVIDERS.map((preset) => {
      const b = keyed(btn("", () => {
        chosen = preset.id;
        renderPicker();
        renderForm();
        picker.querySelector(`[data-key="provider-${preset.id}"]`)?.focus({ focusVisible: false });
      }, chosen === preset.id ? "provider active" : "provider"), `provider-${preset.id}`);
      add(b, add(el("span", null, "provider-name"), chosen === preset.id ? add(el("span", null, "chip-check"), icon("check")) : null, el("span", preset.name)),
        preset.note ? el("small", preset.note) : null);
      if (preset.note) b.classList.add("wide-tile");
      b.setAttribute("aria-pressed", String(chosen === preset.id));
      return b;
    }));
  };
  const renderForm = () => {
    form.replaceChildren();
    if (!chosen) return;
    const preset = AI_PROVIDERS.find((x) => x.id === chosen);
    const same = chosen === initial && ai.enabled;
    const custom = chosen === "custom";
    let endpoint = null;
    if (custom) {
      endpoint = field(form, "API 網址", same ? proxyBase(ai.endpoint) : "", "url",
        "OpenAI 相容的網址（到 /v1 即可）；http:// 只限本機或私人網路。");
      endpoint.placeholder = "http://127.0.0.1:8317/v1";
      endpoint.inputMode = "url";
      endpoint.spellcheck = false;
    }
    const key = field(
      form,
      "API 金鑰",
      "",
      "password",
      custom ? "代理不需要金鑰可留白。" : same && ai.has_key ? undefined : "只存在你的伺服器，不會再顯示。",
    );
    key.autocomplete = "new-password";
    key.spellcheck = false;
    if (same && ai.has_key) key.placeholder = "已儲存金鑰 ••••，貼上新的會取代";
    if (preset.keyUrl) {
      const keyLink = link(`取得 ${preset.name} API 金鑰`, preset.keyUrl);
      keyLink.className = "external-link";
      add(keyLink, icon("external"));
      add(form, add(el("p", null, "key-link"), keyLink));
    }
    const model = field(form, "模型", same ? ai.model : preset.model, "text", custom ? "例如 gpt-5-mini 或 llama3.2-vision；也可以載入清單選擇。" : "已填入建議的模型，可以改，或載入清單選擇。");
    model.spellcheck = false;
    model.autocapitalize = "off";
    // 載入模型清單: a pickable list; free text stays as the fallback.
    const listBox = el("div", null, "model-list");
    const loadModels = keyed(btn("載入模型清單", async () => {
      loadModels.textContent = "正在載入…";
      try {
        await readModels();
      } finally {
        loadModels.textContent = "載入模型清單";
      }
    }, "secondary"), "ai-load-models");
    const readModels = async () => {
      listBox.replaceChildren();
      let body;
      try {
        body = modelsRequest(chosen, model.value, endpoint?.value, key.value.trim());
      } catch (error) {
        listBox.replaceChildren(el("p", error.message, "field-error"));
        return;
      }
      let models;
      try {
        models = parseModels(await api("/v1/ai/models", body, "POST", current));
      } catch (error) {
        if (!current()) return;
        const text = error.status === 429 ? "伺服器正忙，請稍後再試。"
          : error.status === 502 ? "讀不到模型清單，請確認網址和金鑰；也可以直接輸入模型名稱。"
          : error.message;
        const fail = el("p", text, "field-error");
        fail.setAttribute("role", "alert");
        listBox.replaceChildren(fail);
        return;
      }
      if (!current()) return;
      if (!models.length) {
        listBox.replaceChildren(el("p", "這個服務沒有回傳模型；請直接輸入模型名稱。", "hint"));
        return;
      }
      const choose = select(listBox, `選擇模型（${models.length} 個）`, [["", "請選擇"], ...models.map((m) => [m, m])], models.includes(model.value.trim()) ? model.value.trim() : "");
      keyed(choose, "model-choice");
      listBox.replaceChildren(choose.previousElementSibling, choose);
      choose.onchange = () => {
        if (choose.value) model.value = choose.value;
      };
      choose.focus({ focusVisible: false });
    };
    add(form, row(loadModels), listBox);
    const images = check(form, "讓 AI 看截圖", same ? ai.image_support : preset.images !== false,
      "開啟後，若另行同意自動整理，畫面文字與截圖都可能傳給這項服務。只想傳文字可關閉。");
    const savedImages = images.checked;
    const unsaved = el("p", "", "hint unsaved-note");
    unsaved.setAttribute("role", "status");
    images.addEventListener("change", () => { unsaved.textContent = images.checked === savedImages ? "" : "尚未儲存。按「測試並儲存」後才會生效。"; });
    add(form, unsaved);
    let format = null;
    if (custom) {
      const advanced = el("details", null, "topic");
      add(advanced, el("summary", "進階"));
      format = select(advanced, "結構化輸出", [["json_object", "JSON Object（相容性較好）"], ["json_schema", "JSON Schema"]], same ? ai.response_format || "json_object" : "json_object");
      add(form, advanced);
    }
    const disclosure = el("p", "", "disclosure");
    const describe = () => {
      let host = "";
      try { host = new URL(custom ? endpoint.value.trim() : preset.endpoint.replace("{model}", "m")).host; } catch { host = "你填的網址"; }
      disclosure.textContent = `先儲存，再送一段固定測試文字到 ${host}（不含記錄，可能有極少費用）。${ai.enabled ? "只要重新儲存，已開啟的自動整理和每日回顧就會先關閉，要再開啟一次。" : ""}`;
    };
    describe();
    if (endpoint) endpoint.oninput = describe;
    const feedback = el("div", null, "ai-feedback");
    const submit = keyed(btn("測試並儲存", async () => {
      feedback.replaceChildren();
      const settings = providerSettings(chosen, model.value, endpoint?.value);
      if (!custom && !(same && ai.has_key) && !key.value.trim()) throw Error("請貼上金鑰。");
      const wasAutomatic = ai.enabled && !!ai.auto_summarize;
      const body = { ...settings, image_support: images.checked };
      if (format) body.response_format = format.value;
      if (key.value.trim()) body.api_key = key.value.trim();
      await changeProvider(p, current, async () => {
        key.value = "";
        const next = await api("/v1/ai", body, "PUT", current);
        if (!current()) return;
        ai = next;
        let failure = null;
        // The bound probe tests exactly the configuration just saved.
        if (next.enabled && next.probe_provider_binding) {
          try {
            await api("/v1/ai/test", { provider_id: next.provider_id }, "POST", current);
          } catch (error) {
            if (!current()) return;
            failure = error.status === 409
              ? "設定剛在別處被更改，沒有送出測試。請重新開啟後再試。"
              : error.message || "測試沒有成功。";
          }
        }
        if (!current()) return;
        if (failure) {
          const box = el("div", null, "callout warn");
          box.setAttribute("role", "alert");
          add(box, el("p", `設定已儲存，但測試沒有成功：${failure}`), el("p", "請檢查金鑰和模型名稱，修改後再按一次「測試並儲存」。", "hint"));
          const destination = probeFailed?.() || feedback;
          destination.replaceChildren(box);
          box.tabIndex = -1;
          box.focus();
          return;
        }
        await saved();
        notice(`已連接：${aiLabel(ai)}${wasAutomatic ? "。自動整理已關閉，需要時請到「AI」重新開啟。" : ""}`);
      });
    }, "primary large"), "ai-save");
    add(form, row(submit), disclosure, feedback);
  };
  renderPicker();
  renderForm();
}
/* The AI page: AI 服務 → 金鑰 → 模型 → 讓 AI 看截圖 → 測試並儲存 → 自動化 → 停用. */
function providerDialog(done) {
  modal("AI", (p) => {
    const rerender = (key) => {
      // The settings summary behind the dialog refreshes when it closes.
      refreshOnClose = true;
      providerDialog(done);
      const target = key && $(`#modal [data-key="${key}"]`);
      // The recap switch renders after its schedule read; focus it once it exists.
      if (target) target.focus();
      else switchFocus = key || null;
    };
    const finish = async () => {
      close();
      await done();
    };
    if (!ai.enabled) add(p, el("p", "可選擇是否傳送截圖。自動整理會用畫面文字和允許的截圖產生標題與摘要。", "hint"));
    const formBox = el("div", null, "provider-editor");
    add(p, formBox);
    if (ai.enabled) add(formBox, el("p", "修改服務、金鑰或模型後，請按「測試並儲存」。", "hint"));
    aiForm(formBox, finish, () => {
      // The save succeeded. The form and both switches must reflect that provider even if its probe failed.
      if (root.querySelector(".onboarding")) onboard(1);
      else refreshOnClose = true;
      providerDialog(done);
      return $("#modal .ai-feedback") || add($("#modal-body"), el("div")).lastChild;
    });
    if (!ai.enabled) return;
    const auto = el("section", null, "ai-automation");
    add(auto, el("h3", "自動化"), el("p",
      "使用已儲存的服務。開關各自生效，不需再按儲存。", "hint"));
    aiSwitches(auto, rerender);
    add(p, auto, add(el("div", null, "danger-zone"), keyed(btn("停用並刪除金鑰", async () => {
      if (await removeProvider()) await finish();
    }, "text-btn danger-text"), "ai-remove")));
  });
}
async function removeProvider() {
  if (
    !(await ask(
      "停用 AI 並刪除伺服器上的金鑰？無法復原",
      "會刪除伺服器上這把 API 金鑰（之後要重新貼上），並停止自動整理和每天的回顧。已保存的活動卡、回顧和問答不會被刪除。",
      "停用並刪除",
      true,
    ))
  )
    return false;
  if (providerChangePending) throw Error("先前的 AI 設定變更還在處理，請稍候再試。");
  providerChangePending = true;
  try {
    await api("/v1/ai", null, "DELETE");
    ai = await api("/v1/ai");
  } finally {
    providerChangePending = false;
  }
  focusKey = "settings-ai";
  return true;
}
/* Accessible on/off switch with a 44 px target; changes only on explicit activation. */
function toggleSwitch(label, hint, on, key, change) {
  const wrap = el("div", null, "switch-row");
  const id = "switch-" + crypto.randomUUID();
  const b = keyed(btn("", () => change(!on), on ? "switch on" : "switch"), key);
  b.setAttribute("role", "switch");
  b.setAttribute("aria-checked", String(on));
  b.setAttribute("aria-labelledby", id + "-label");
  b.setAttribute("aria-describedby", id + "-hint");
  add(b, add(el("span", null, "track"), el("i")));
  const text = el("div", null, "switch-text");
  const name = el("span", label, "switch-label");
  name.id = id + "-label";
  const help = el("small", hint);
  help.id = id + "-hint";
  add(text, name, help);
  add(wrap, text, b);
  return wrap;
}
/* 自動整理活動 (provider-bound auto switch) and 每天自動產生回顧 (brief schedule). */
function aiSwitches(parent, rerender, schedule) {
  const box = el("div", null, "switches");
  const config = ai;
  const scope = config.image_support ? "畫面文字與截圖" : "畫面文字，不含截圖";
  const disclosure = `所有裝置新上傳及待整理的內容會送到 ${aiLabel(config)}（${providerHost(config)}）。範圍為${scope}。`;
  add(parent, box);
  add(box, toggleSwitch(
    "自動整理活動",
    config.auto_summarize ? disclosure : "關閉中：活動卡只顯示 app 名稱和畫面文字。",
    !!config.auto_summarize,
    "switch-auto",
    async (enable) => {
      if (
        enable &&
        !(await ask(
          "讓 AI 自動整理活動？",
          [
            disclosure,
            "也會傳送活動標題以整理主題。不再逐筆詢問，會持續產生 API 費用。已送出的內容無法撤回。",
            "更換 AI 後會自動關閉，需要重新打開。",
          ],
          "開啟",
        ))
      )
        return;
      await changeProvider(box, () => box.isConnected, async () => {
        ai = await api("/v1/ai/auto", { provider_id: config.provider_id, enabled: enable }, "PUT");
        focusKey = "switch-auto";
        await rerender("switch-auto");
        notice(enable ? "已開啟自動整理" : "已關閉自動整理");
      });
    },
  ));
  const scheduleRow = el("div");
  add(box, scheduleRow);
  const renderSchedule = (current) => {
    if (!current) {
      scheduleRow.replaceChildren(el("p", "暫時讀不到每天回顧的設定。", "muted"));
      return;
    }
    const on = current.enabled && current.provider_id === config.provider_id;
    const at = `${String(Math.floor(current.minute_of_day / 60)).padStart(2, "0")}:${String(current.minute_of_day % 60).padStart(2, "0")}`;
    scheduleRow.replaceChildren(toggleSwitch(
      "每天自動產生回顧",
      on ? `每天 ${at} 整理前一天，週一另外整理上一週。` : "關閉中：需要時可在「回顧」手動產生。",
      on,
      "switch-brief",
      async (enable) => {
        if (
          enable &&
          !(await ask(
            "每天自動產生回顧？",
            [
              `每天 ${at} 把前一天最多 100 張活動卡（標題、摘要、app、時間）送到 ${aiLabel(config)}（${providerHost(config)}）；週一另外整理上一週。`,
              "不會送截圖或畫面原文。回顧在你的伺服器保存 30 天，會產生 API 費用。",
            ],
            "開啟",
          ))
        )
          return;
        if (scheduleChangePending) throw Error("先前的變更還在處理，請稍候再試。");
        scheduleChangePending = true;
        try {
          const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone || current.timezone;
          await api("/v1/briefs/schedule", {
            ...current,
            enabled: enable,
            provider_id: enable ? config.provider_id : current.provider_id,
            timezone: enable ? timezone : current.timezone,
            daily: enable ? true : current.daily,
            weekly: enable ? true : current.weekly,
          }, "PUT");
        } catch (error) {
          if (error.status === 409) throw Error("設定剛在別處被更改，請重新整理後再試。");
          throw error;
        } finally {
          scheduleChangePending = false;
        }
        focusKey = "switch-brief";
        await rerender("switch-brief");
        notice(enable ? "已開啟每天回顧" : "已關閉每天回顧");
      },
    ));
  };
  if (schedule !== undefined) renderSchedule(schedule);
  else soft("/v1/briefs/schedule").then((s) => {
    if (!box.isConnected) return;
    renderSchedule(s);
    if (switchFocus === "switch-brief") box.querySelector('[data-key="switch-brief"]')?.focus();
    switchFocus = null;
  }).catch(() => {});
}
/* The languages Dayflow offers by default; the server accepts any name up to 40 characters. */
const OUTPUT_LANGUAGES = [
  ["Traditional Chinese", "繁體中文"],
  ["Simplified Chinese", "简体中文"],
  ["English", "English"],
  ["Japanese", "日本語"],
  ["Korean", "한국어"],
  ["German", "Deutsch"],
  ["French", "Français"],
  ["Russian", "Русский"],
];
function languageLabel(value) {
  return OUTPUT_LANGUAGES.find(([name]) => name === value)?.[1] || value || "繁體中文";
}
function customOutputLanguage(input) {
  const value = input.trim();
  if (!value) throw Error("請輸入語言名稱");
  if ([...value].length > 40) throw Error("語言名稱最多 40 個字元");
  if (/\p{Cc}/u.test(value)) throw Error("語言名稱不能包含控制字元");
  return value;
}
function languageDialog() {
  modal("AI 輸出語言", (container) => {
    const p = el("div");
    add(container, p);
    add(p, el("p", "AI 寫活動卡標題、摘要和回答時使用的語言。設定存在伺服器上，手機和網站共用；已經產生的活動卡不會被改寫。"));
    const known = OUTPUT_LANGUAGES.some(([name]) => name === prefs.output_language);
    const choice = select(p, "語言", [...OUTPUT_LANGUAGES, ["", "其他（自己輸入）"]], known ? prefs.output_language : "");
    const other = el("div");
    const custom = field(other, "語言名稱", known ? "" : prefs.output_language || "", "text", "最多 40 個字元，用英文寫語言名稱最穩定，例如 Spanish 或 Thai。");
    add(p, other);
    const sync = () => { other.hidden = choice.value !== ""; };
    choice.addEventListener("change", () => { sync(); if (!other.hidden) custom.focus(); });
    sync();
    let saving = false;
    async function save() {
      if (saving) return;
      const value = choice.value || customOutputLanguage(custom.value);
      saving = true;
      try {
        try {
          prefs = await api("/v1/workspace", { ...prefs, output_language: value }, "PUT");
        } catch (error) {
          if (error.status !== 409) throw error;
          // Another page saved first. Language is independent of the rest, so keep their changes.
          const latest = await api("/v1/workspace");
          prefs = await api("/v1/workspace", { ...latest, output_language: value }, "PUT");
        }
        close();
        await shell();
      } finally {
        saving = false;
      }
    }
    add(p, add(el("div", null, "actions"), btn("取消", () => close()), btn("儲存語言", save, "primary")));
  });
}
function categoriesDialog() {
  let dirty = () => false;
  let pending = () => false;
  const mayLeave = async () => {
    // The request is already on its way, so 放棄 would promise something this page cannot do.
    if (pending()) {
      notice("正在儲存或核對最新設定，請稍候。");
      return false;
    }
    return !dirty() || await ask("放棄還沒儲存的修改？", "分類與規則的修改還沒儲存，離開後不會保留。", "放棄修改", true);
  };
  modal("分類與自動規則", (container) => {
    const p = el("div");
    add(container, p);
    const editorSeq = renderSeq;
    const current = () => editorSeq === renderSeq && p.isConnected && $("#modal").open;
    add(
      p,
      el(
        "p",
        "分類的名稱和顏色在手機和網站共用。已經有活動卡使用的分類，要先把那些卡片改成別的分類才能移除。",
      ),
    );
    add(p, btn("試算規則（不儲存）", () => {
      preview.scrollIntoView({ block: "start", inline: "nearest" });
      sampleApp.focus({ preventScroll: true });
    }, "quiet"));
    const workspaceBaseline = structuredClone(prefs);
    const draft = structuredClone(workspaceBaseline);
    let invalidatePreview = () => {};
    draft.rules ||= [];
    const edited = value => JSON.stringify([value.categories, value.rules || []]);
    const untouched = edited(draft);
    dirty = () => p.isConnected && edited(draft) !== untouched;
    const categoryList = el("div");
    add(p, categoryList);
    function renderCategory(c) {
      const r = el("div", null, "category-row"),
        color = el("input");
      color.type = "color";
      color.value = c.color;
      color.setAttribute("aria-label", `${c.name}的顏色`);
      const name = el("input");
      name.value = c.name;
      name.maxLength = 40;
      name.setAttribute("aria-label", "分類名稱");
      name.dataset.categoryId = c.id;
      // Roles stay stored for compatibility; the simplified UI has no focus goals.
      color.oninput = () => (c.color = color.value);
      name.oninput = () => (c.name = name.value);
      const wrapper = el("div");
      add(wrapper, r);
      add(categoryList, wrapper);
      add(r, color, name);
      if (c.id.startsWith("custom_"))
        add(
          wrapper,
          btn(
            "移除此分類",
            () => {
              const index = draft.categories.indexOf(c);
              const neighbor = draft.categories[index + 1] || draft.categories[index - 1];
              draft.categories = draft.categories.filter((x) => x.id !== c.id);
              draft.rules = draft.rules.filter((x) => x.category !== c.id);
              wrapper.remove();
              renderRules();
              (categoryList.querySelector(`[data-category-id="${neighbor?.id}"]`) || addCategory).focus();
            },
            "quiet",
          ),
        );
    }
    draft.categories.forEach(renderCategory);
    const addCategory = btn("新增分類", () => {
      if (draft.categories.length >= 40) throw Error("最多 40 個分類");
      const c = {
        id: "custom_" + crypto.randomUUID().replaceAll("-", ""),
        name: "新分類",
        color: "#9bbce1",
        role: "neutral",
      };
      draft.categories.push(c);
      renderCategory(c);
      renderRules();
      categoryList.querySelector(`[data-category-id="${c.id}"]`).focus();
    });
    addCategory.classList.add("add-category");
    add(p, addCategory);
    add(
      p,
      el("h3", "自動分類規則"),
      el(
        "p",
        "由上到下，第一條符合的規則生效。同時指定 app 和標題關鍵字時，兩者都要符合。你手動改過的卡片不會被規則改掉。",
      ),
    );
    const ruleList = el("div");
    const ruleStatus = el("p", "", "muted");
    ruleStatus.setAttribute("role", "status");
    add(p, ruleStatus, ruleList);
    function renderRules(focusId, focusApp = false) {
      invalidatePreview();
      ruleList.replaceChildren();
      if (!draft.rules.length)
        add(ruleList, el("p", "還沒有自動規則。", "muted"));
      draft.rules.forEach((r, i) => {
        const block = el("div", null, "card");
        add(ruleList, block);
        block.setAttribute("role", "group");
        block.setAttribute("aria-label", `規則 ${i + 1}`);
        const enabled = check(block, `規則 ${i + 1}：啟用`, r.enabled);
        enabled.onchange = () => (r.enabled = enabled.checked);
        const app = field(block, "完整 app 套件名稱（留白不限）", r.app || "");
        app.oninput = () => (r.app = app.value.trim() || null);
        const choices = el("div");
        choices.hidden = true;
        choices.id = "rule-apps-" + crypto.randomUUID();
        const pick = btn("從最近活動選擇 app", async () => {
          const seq = renderSeq;
          const current = () => seq === renderSeq && block.isConnected && $("#modal").open;
          if (choices.childElementCount && !choices.dataset.failed) {
            choices.hidden = !choices.hidden;
            pick.setAttribute("aria-expanded", String(!choices.hidden));
            return;
          }
          choices.hidden = false;
          pick.setAttribute("aria-expanded", "true");
          const state = el("p", "正在讀取最近活動中的 app…", "muted");
          state.setAttribute("role", "status");
          choices.replaceChildren(state);
          const to = Date.now(), from = to - 29 * 86400000;
          try {
            const overview = await api(`/v1/overview?from_ms=${from}&to_ms=${to}`, null, undefined, current);
            if (!current()) return;
            delete choices.dataset.failed;
            choices.replaceChildren();
            add(choices, el("p", "只列出私人日誌近 29 天活動時間最多的 20 個 app 套件，不是手機安裝清單；未列出的 app 仍可手動輸入。選擇後只填入這條尚未儲存的規則。", "hint"));
            if (!overview.apps.length) {
              add(choices, el("p", "目前沒有已記錄的 app。你可以手動輸入，或收到手機活動後重新開啟這個表單。", "muted"));
              return;
            }
            const choose = select(choices, "選擇已記錄的 app", [["", "請選擇（不會清除手動輸入）"], ...overview.apps.slice(0, 20).map(a => [a.app, a.app])], "");
            const filled = el("p", "", "muted");
            filled.setAttribute("role", "status");
            add(choices, filled);
            choose.onchange = () => {
              if (!choose.value || !current()) return;
              app.value = choose.value;
              app.dispatchEvent(new Event("input", { bubbles: true }));
              filled.textContent = "已填入這條規則；按表單的儲存才會套用。";
            };
            // A slow read must not interrupt typing in another draft field.
            if (document.activeElement === pick || document.activeElement === document.body) {
              choose.focus();
              choose.scrollIntoView({ block: "nearest" });
            }
          } catch (error) {
            if (!current()) return;
            choices.dataset.failed = "true";
            state.textContent = error.status === 404
              ? "伺服器暫時無法提供最近 app；請更新伺服器或手動輸入。再按選擇按鈕可重試。"
              : "暫時讀不到最近 app；手動輸入與草稿仍保留。再按選擇按鈕可重試。";
          }
        });
        pick.setAttribute("aria-controls", choices.id);
        pick.setAttribute("aria-expanded", "false");
        add(block, pick, choices);
        const title = field(
          block,
          "標題包含（留白不限，忽略大小寫）",
          r.title_contains || "",
        );
        title.maxLength = 80;
        title.oninput = () => (r.title_contains = title.value.trim() || null);
        const category = select(
          block,
          "套用分類",
          draft.categories.map((c) => [c.id, c.name]),
          r.category,
        );
        category.onchange = () => (r.category = category.value);
        const moveUp = btn("上移", () => {
          if (i) {
            [draft.rules[i - 1], draft.rules[i]] = [
              draft.rules[i],
              draft.rules[i - 1],
            ];
            ruleStatus.textContent = `規則已移到第 ${i} 條；由上到下採第一個符合的規則。`;
            renderRules(r.id);
          }
        });
        moveUp.disabled = i === 0;
        moveUp.setAttribute("aria-label", `上移規則 ${i + 1}`);
        const remove = btn("刪除規則", () => {
          draft.rules.splice(i, 1);
          const neighbor = draft.rules[i] || draft.rules[i - 1];
          ruleStatus.textContent = `已刪除規則，剩下 ${draft.rules.length} 條。尚未儲存。`;
          renderRules(neighbor?.id);
          if (!neighbor) addRule.focus();
        });
        remove.setAttribute("aria-label", `刪除規則 ${i + 1}`);
        add(block, row(moveUp, remove));
        if (r.id === focusId) (focusApp ? app : enabled).focus();
      });
    }
    renderRules();
    const addRule = btn("新增規則", () => {
      if (draft.rules.length >= 32) throw Error("最多 32 條規則");
      const id = crypto.randomUUID();
      draft.rules.push({
        id,
        category: draft.categories[0].id,
        app: null,
        title_contains: null,
        enabled: true,
      });
      ruleStatus.textContent = `已新增第 ${draft.rules.length} 條規則，請填入 app 或標題條件。尚未儲存。`;
      renderRules(id, true);
    });
    add(p, addRule);
    const preview = panel("先試算，再儲存", "rule-preview");
    add(p, preview);
    add(preview, el("p", "輸入一個範例，看看目前規則會如何分類。不會加入日誌、儲存設定或呼叫 AI；手動修改的活動永遠保留原分類。", "muted"));
    const sampleApp = field(preview, "範例 app 套件名稱", "", "text", "例如 org.mozilla.firefox；需與規則完全相同，區分大小寫。");
    sampleApp.maxLength = 200;
    const sampleTitle = field(preview, "範例活動標題", "", "text", "標題關鍵字忽略大小寫；可留白。");
    sampleTitle.maxLength = 200;
    const baseline = select(preview, "沒有命中規則時的分類", draft.categories.map((c) => [c.id, c.name]), "unsorted");
    const result = el("div", null, "rule-preview-result");
    result.setAttribute("role", "status");
    let epoch = 0;
    invalidatePreview = () => {
      epoch++;
      if (result.textContent) result.replaceChildren(el("p", "設定或範例已變更，請重新試算。", "muted"));
      const selected = baseline.value;
      baseline.replaceChildren(...draft.categories.map((c) => { const option = el("option", c.name); option.value = c.id; return option; }));
      baseline.value = draft.categories.some((c) => c.id === selected) ? selected : "unsorted";
    };
    p.addEventListener("input", invalidatePreview);
    p.addEventListener("change", invalidatePreview);
    add(preview, btn("試算規則", async () => {
      if (!/^[A-Za-z0-9._-]{1,200}$/.test(sampleApp.value.trim())) {
        sampleApp.setCustomValidity("請填完整 app 套件名稱，只含英數字、點、底線或連字號。");
        sampleApp.reportValidity();
        sampleApp.oninput = () => sampleApp.setCustomValidity("");
        return;
      }
      const token = ++epoch;
      const payload = { workspace: structuredClone(draft), sample: { app: sampleApp.value.trim(), title: sampleTitle.value, category: baseline.value, edited: false } };
      result.replaceChildren(el("p", "正在試算目前規則…", "muted"));
      try {
        const response = await api("/v1/workspace/preview", payload, undefined, () => current() && token === epoch);
        if (!current() || token !== epoch) return;
        const name = draft.categories.find((c) => c.id === response.category)?.name || response.category;
        const index = draft.rules.findIndex((r) => r.id === response.matched_rule_id);
        result.replaceChildren(
          el("p", `範例將分類為「${name}」`, "preview-outcome"),
          el("p", index >= 0 ? `命中第 ${index + 1} 條規則；後面的規則不再套用。` : "沒有命中已啟用的規則，使用範例原分類。"),
          el("p", "這是尚未儲存的試算；請按「儲存分類」才會同步設定。", "muted"),
        );
        result.scrollIntoView({ block: "nearest", inline: "nearest" });
      } catch (error) {
        if (!current() || token !== epoch) return;
        result.replaceChildren(el("p", error.status === 404 ? "伺服器尚未支援規則試算，請更新伺服器。分類仍可照常儲存。" : error.status === 400 ? "規則或範例尚未完整，請檢查 app、關鍵字與分類後重試。" : error.message || "試算未完成，請重試。", "callout warn"));
      }
    }), result);
    const recovery = el("section", null, "callout warn");
    recovery.hidden = true;
    recovery.setAttribute("aria-label", "分類儲存復原");
    add(p, recovery);
    let saving = false, recoverySeq = 0;
    pending = () => saving && p.isConnected;
    function announceRecovery(title, message) {
      recovery.hidden = false;
      const heading = el("h3", title);
      heading.tabIndex = -1;
      recovery.replaceChildren(heading, el("p", message));
      heading.focus({ preventScroll: true });
      requestAnimationFrame(() => {
        if (heading.isConnected && document.activeElement === heading)
          heading.scrollIntoView({ block: "start", inline: "nearest" });
      });
    }
    async function recover(attemptedRevision) {
      const seq = ++recoverySeq;
      // Clear the pending message before reporting the recovery result.
      $("#modal").querySelectorAll(".dialog-feedback").forEach(node => node.remove());
      announceRecovery("分類草稿已保留", "正在核對私人伺服器的最新設定，尚未重試儲存。");
      let latest;
      try { latest = await api("/v1/workspace", null, undefined, () => current() && seq === recoverySeq); }
      catch {
        if (!current() || seq !== recoverySeq) return;
        announceRecovery("暫時讀不到最新設定", "分類與規則草稿仍在這個表單中。恢復連線後可重新核對；不需要重新整理整個頁面。");
        add(recovery, btn("重新核對最新設定", () => recover(attemptedRevision)));
        return;
      }
      if (!current() || seq !== recoverySeq) return;
      $("#modal").querySelectorAll(".dialog-feedback").forEach(node => node.remove());
      const plan = classificationRecovery(workspaceBaseline, draft, latest, attemptedRevision);
      if (plan.kind === "saved") {
        prefs = latest;
        close();
        await shell();
        notice("分類與規則已儲存。");
        return;
      }
      if (plan.kind === "used") {
        announceRecovery("分類仍被活動使用", "這次不是設定版本衝突。移除的分類仍被已儲存活動使用；請取消移除或先重新分類。其他草稿修改已保留。");
        if (latest.categories.some((c) => !draft.categories.some((d) => d.id === c.id)))
          add(recovery, btn("還原移除的分類，保留其他草稿", () => {
            const removed = latest.categories.filter((c) => !draft.categories.some((d) => d.id === c.id));
            if (draft.categories.length + removed.length > 40) throw Error("還原後會超過 40 個分類；請先移除未使用的新分類，再試一次。");
            removed.forEach((c) => { const restored = structuredClone(c); draft.categories.push(restored); renderCategory(restored); });
            renderRules();
            recovery.hidden = true;
            notice("已還原移除的分類；其他草稿保留。請檢查規則後再儲存。", false, p);
            categoryList.lastElementChild?.querySelector("input")?.focus();
          }));
      } else if (plan.kind === "other") {
        announceRecovery("其他設定已更新，分類草稿仍在", "伺服器上的分類與規則沒有變；可以保留其他最新設定，再儲存你的分類草稿。");
        add(recovery, btn("保留其他最新設定，重試儲存分類", () => saveCategories(classificationRecovery(workspaceBaseline, draft, latest, attemptedRevision).candidate), "primary"));
      } else {
        announceRecovery("遠端分類與規則也已變更", "你的草稿尚未覆蓋遠端版本。請先比較，再決定保留草稿繼續編輯，或明確取代剛讀取的遠端分類與規則。其他設定會保留最新值。");
        const compare = el("details", null, "topic");
        add(compare, el("summary", "查看剛讀取的遠端分類與規則"),
          listOf(false, latest.categories.map((c) => `${c.name} · ${c.color}`)),
          listOf(false, (latest.rules || []).map((r) => `${r.enabled ? "啟用" : "停用"} · ${r.app || "所有 app"} · ${r.title_contains || "所有標題"} → ${latest.categories.find((c) => c.id === r.category)?.name || r.category}`)));
        add(recovery, compare, btn("確認以我的草稿取代遠端分類", async () => {
          if (!(await ask("取代剛讀取的遠端分類與規則？", [
            "會用這個表單中的全部分類與規則取代遠端版本；其他裝置的分類修改可能被取代。",
            "保留剛讀取的其他設定。不會刪除活動；使用中的分類仍不能移除。",
            "如果遠端又有變更，會重新核對，不會自動改向更新的版本儲存。",
          ], "取代分類與規則", true))) return;
          if (p.isConnected) await saveCategories(classificationRecovery(workspaceBaseline, draft, latest, attemptedRevision).candidate);
        }, "danger"));
      }
      add(recovery, btn("繼續編輯草稿", () => {
        recoverySeq++;
        recovery.hidden = true;
        p.querySelector("input")?.focus();
      }), btn("重新核對最新設定", () => recover(attemptedRevision)));
    }
    async function saveCategories(candidate = draft) {
      if (saving) return;
      saving = true;
      recoverySeq++;
      const payload = structuredClone(candidate);
      const controls = [...p.querySelectorAll("input,select,button")].map((n) => [n, n.disabled]);
      controls.forEach(([n]) => { n.disabled = true; });
      try {
        const saved = await api("/v1/workspace", payload, "PUT", current);
        if (!current()) return;
        prefs = saved;
        close();
        await shell();
      } catch (error) {
        if (!current()) return;
        if (error.status !== 409) throw error;
        await recover(payload.revision);
      } finally {
        saving = false;
        controls.forEach(([n, disabled]) => { if (n.isConnected) n.disabled = disabled; });
      }
    }
    add(
      p,
      add(
        el("div", null, "actions sticky-actions"),
        btn("取消", async () => { if (await mayLeave()) close(true); }),
        btn(
          "儲存分類",
          () => saveCategories(),
          "primary",
        ),
      ),
    );
  }, { guard: mayLeave });
}
function storageLine(storage) {
  return `已用 ${gib(storage.used_bytes)} / ${gib(storage.limit_bytes)}`;
}
/* Storage: MB without decimals under 1 GB, otherwise GB with one decimal. */
function gib(bytes) {
  return bytes < 1024 ** 3 ? `${Math.round(Math.max(0, bytes) / 1024 ** 2)} MB` : `${(bytes / 1024 ** 3).toFixed(1)} GB`;
}
function storageDialog(storage) {
  const seq = renderSeq;
  modal("空間上限", (p) => {
    const current = () => p.isConnected && seq === renderSeq;
    add(
      p,
      el(
        "p",
        "活動卡與畫面文字永久保存。一般截圖沒有 24 小時的期限。空間超過上限時，伺服器會從最舊、已整理過的截圖開始刪除。",
      ),
      el("p", "只有另外保存的回放副本最多保留 24 小時。回放到期不會刪除一般截圖。", "hint"),
      facts([
        ["目前使用", gib(storage.used_bytes)],
        ["截圖", `${storage.image_count.toLocaleString()} 張（${gib(storage.image_bytes)}）`],
        ["文字、活動卡與其他", gib(storage.used_bytes - storage.image_bytes)],
      ]),
      el("p", "調低上限只會刪除截圖。文字、活動卡與其他資料不會因此減少。", "hint"),
    );
    const min = storage.min_limit_bytes / 1024 ** 3, max = storage.max_limit_bytes / 1024 ** 3;
    const size = field(p, `上限（GB，${min}–${max}）`, String(Math.round(storage.limit_bytes / 1024 ** 3)), "number");
    size.min = String(min);
    size.max = String(max);
    size.step = "1";
    size.classList.add("storage-limit");
    add(
      p,
      row(
        btn(
          "儲存",
          async () => {
            const gb = Number(size.value);
            if (!Number.isInteger(gb) || gb < min || gb > max) throw Error(`請輸入 ${min}–${max} 之間的整數`);
            if (gb * 1024 ** 3 < storage.used_bytes && !(await ask("立即刪除較舊的截圖？", "新的上限低於目前使用量，背景工作會刪除最舊的截圖直到低於上限；文字會保留。", "儲存上限", true)))
              return;
            if (!current()) return;
            try {
              await api("/v1/storage", { revision: storage.revision, limit_bytes: gb * 1024 ** 3 }, "PUT", current);
            } catch (error) {
              if (error.status === 409) throw Error("容量設定已在其他裝置變更；請關閉後重新開啟");
              throw error;
            }
            if (!current()) return;
            close();
            notice("空間上限已儲存");
            await shell();
          },
          "primary",
        ),
      ),
    );
  });
}
function topic(parent, title, items, ...actions) {
  const d = el("details", null, "topic");
  add(d, el("summary", title), listOf(true, items));
  if (actions.length) add(d, row(...actions));
  add(parent, d);
  return d;
}
function link(text, url) {
  const a = el("a", text);
  a.href = url;
  a.target = "_blank";
  a.rel = "noopener noreferrer";
  add(a, el("span", "（在新分頁開啟）", "sr"));
  return a;
}
function exportSnapshot(days, reviews, reviewsTruncated = false) {
  return { version: 1, days, reviews,
    truncated: reviewsTruncated || days.some(d => d.truncated),
    reviews_truncated: reviewsTruncated };
}
async function exportData(days, reviews, reviewsTruncated = false, name = day) {
  const snapshot = exportSnapshot(days, reviews, reviewsTruncated);
  if (
    !(await ask(
      "匯出這段時間的私人記錄？",
      [
        `會下載一個 JSON 檔，內含 ${days.length} 天的活動卡與舊版回顧記錄（不含截圖）。檔案離開 PocketLog 後不受保存與刪除規則保護，請存放在信任的位置。`,
        ...(snapshot.truncated ? ["這份匯出不完整：有些天的記錄超過單次讀取上限，只包含讀到的部分。請勿把它當作完整備份；可縮小範圍或使用私人 API 分段讀取。"] : []),
      ],
      "下載 JSON",
    ))
  )
    return;
  const blob = new Blob(
    [JSON.stringify(snapshot, null, 2)],
    { type: "application/json" },
  );
  const url = URL.createObjectURL(blob);
  const a = el("a");
  a.href = url;
  a.download = `pocketlog-${name}.json`;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
const pages = {
  timeline: timelinePage,
  review: reviewPage,
  settings: settingsPage,
};
if (typeof module !== "undefined")
  module.exports = {
    searchActivities, timelineGroups, metrics, layoutLanes, duration, shift, dateKey, fullDayBounds,
    timelineTicks, deviceConnectionState, loadDays, classificationRecovery, exportSnapshot,
    captureStatus, providerSettings, presetFor, aiLabel, appName, cardTitle, AI_PROVIDERS,
    timeAxis, isPrivateHost, originHints, proxyBase, collapseAppOnly, replayPeriods, aiSummary, providerName, recordState, deviceStatus, storageLine, weekAverage, askDisclosure, badgeClass, modelsRequest, parseModels, topicsVisible,
    askExamples, weekHours, weekActivityRows, gib, cardSummary,
    shortDate, weekRange, cardLength, cardTimes, cardBadges,
    summaryChange, splitSummaryChanges, attributedCategoryTotals, weekRowStatus, weekTopText, searchOrder, replayAvailable, pastDayReplayNote, replayScroll, bannerState, nearestRecordedDay, timelineDayOf, searchGroups, replayParts, replayActivityDescription, replayBookmarkKey, replayTimeline, replayClock, replayPlaybackTime, replaySpoken, cardRange, cardContinued, eventLabel,
    nearestLookupPath, nearestFromActivities, searchHeading, clipText, weekAverageText, dateTokens, compactDate,
    customOutputLanguage,
  };
if (inBrowser) {
  const modality = (value) => () => { document.documentElement.dataset.modality = value; };
  addEventListener("pointerdown", modality("pointer"), true);
  addEventListener("keydown", modality("keyboard"), true);
  inspectorMedia.addEventListener("change", (event) => {
    if (timelineInspector)
      timelineInspector.reset(!event.matches && timelineInspector.ownsFocus && !$("#modal").open);
  });
  $("#modal").addEventListener("close", (event) => {
    const dialog = event.currentTarget;
    if (!dialog.open) {
      dialog.oncancel = null;
      guardedKeys?.abort();
      dialog.querySelector('form[method="dialog"]').onsubmit = null;
      clearModalContent();
      restoreModalFocus();
    }
    if (refreshOnClose && root.querySelector("nav")) {
      refreshOnClose = false;
      // The refreshed page returns focus to the control the dialog was opened from
      // (e.g. the edited card), not to a key left by a button inside the closed dialog.
      if (dialog.dataset.returnKey && (!focusKey || !root.querySelector(`[data-key="${CSS.escape(focusKey)}"]`)))
        focusKey = dialog.dataset.returnKey;
      // The edit is confirmed again on the page the reader returns to (polite, no focus move).
      const savedEdit = savedInDialog;
      savedInDialog = false;
      safe(async () => {
        await shell();
        if (savedEdit) notice(SAVED_TEXT);
      });
    }
  });
  addEventListener("scroll", () => {
    syncCompactBar();
    root.querySelector(".section-jump")?.syncPosition?.();
  }, { passive: true });
  // <details> toggle does not bubble; capture it to keep each summary's aria-expanded current.
  addEventListener("toggle", ({ target }) => {
    if (target instanceof HTMLDetailsElement)
      target.querySelector(":scope > summary")?.setAttribute("aria-expanded", String(target.open));
  }, true);
  addEventListener("resize", () => {
    fitChrome(root.querySelector("main > .top"));
    fitChrome(root.querySelector("nav"));
    root.querySelector(".section-jump")?.syncPosition?.();
  });
  const offline = $("#offline");
  // Timeline and 回顧 show the connection in their own status banner instead.
  const connection = () => (offline.hidden = navigator.onLine !== false || refreshBannerSlot());
  addEventListener("online", connection);
  addEventListener("offline", connection);
  connection();
  start();
}
