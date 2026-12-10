# Round 6 redesign: one reading model for Web and Android

Scope stays P1: timeline, day/week review, in-card replay and activity search on
Android and Web. Three destinations (時間軸／回顧／設定) stay. No mood, goals,
Flow, manual journaling, raw screen-content search, backup/restore, collector
rewrite, capture frequency or retention changes. Never invent activity for gaps;
"not recorded" is never "zero activity". User edits stay. Search keeps its
existing bounds (≤30 days per request, cursor pages, app/title/summary/category).

## Mental model

```
週回顧 ──選一天──▶ 時間軸（某一天） ──選一張卡──▶ 卡內回放 ／ 活動詳情
                         │
                         └──搜尋──▶ 搜尋結果（以現在為準）──選一張卡──▶ 時間軸該日該卡
```

Every screen has exactly one primary piece of information and one primary action:

| Screen | Primary information | Primary action |
| --- | --- | --- |
| 時間軸 | the selected day's activity cards | open a card (detail) or its 回放 |
| 卡內回放 | the current screenshot + "時間 · 第 n / N 張" | move through screenshots (slider/上一張/下一張) |
| 搜尋 | the result list (with its actual time range) | open a result |
| 週回顧 | the seven day rows | open a day |
| 空白日 | "這天沒有記錄" | 前往最近有記錄的一天 |
| 錯誤 | what could not load | 重試 |

Secondary actions are visually quieter (text buttons, icons), never a second
filled button on the same screen.

## Shared components (same structure, order and wording on both platforms)

### 1. Top bar (時間軸)
- Row 1: title 「時間軸」 + search icon button (label 「搜尋活動」). The search entry
  is always reachable: on Web phone it must be in the sticky bar (today it is not).
- Row 2 (date bar): 「‹ 前一天」 · date button (opens picker; label "12月10日（週四），選擇日期")
  · 「後一天 ›」 · 「今天」 (hidden when already today).
- Refresh is not a primary control. Keep it as an icon in the top bar or inside
  the status banner's action; do not give it equal weight with date navigation.

### 2. Status banner (single slot, directly below the date bar)
Exactly one state at a time, priority order. Same wording both platforms.
Web: `role="status"`/`aria-live="polite"` (error uses `role="alert"`).
Android: `accessibilityLiveRegion = POLITE` (error ASSERTIVE).

| State | Text | Action |
| --- | --- | --- |
| error | 「無法載入 {日期}」 + short reason | 「重試」 (button) |
| offline | Android 「目前離線：只顯示手機上已保存的記錄」；Web 「目前離線：只顯示離線前已載入的記錄」（Web 沒有本機日誌副本，用語依實際能力） | 「重試連線」 |
| partial | 「這天只載入了一部分，統計是下限」（週：「這週有 N 天只載入了一部分…」） | 「重新載入」 |
| loading | progress indicator + 「正在載入 {日期}…」 | — |
| pending sync | 「{n} 項修改待同步」 | — |

When the whole day failed, the banner becomes the page (component 7) instead of
a banner on top of nothing.

### 3. Day summary
「已記錄 X 小時 Y 分」 + category bar + legend, then one muted footnote line:
「一天從 04:00 開始 · 空白時段是未記錄，不代表沒有活動」. The capture status line
(「目前：…」) moves into this card as one small muted tappable line; it is no
longer a separate full-width card above the summary.

### 4. Activity card
- Line 1: title (bold, max 2 lines).
- Line 2: 「08:00–08:12 · 12 分」 + category chip + exception badges only
  (「你改過」, 「待同步」 as a visible warning-colored chip, 「接續前一天」).
- Line 3: summary, 2 lines max with ellipsis.
- Trailing: 「回放」 text button with a play icon, only when replay is available.
- Tapping the card body opens the detail (full summary, edit).
- App name stays in the detail and the accessibility label, not on line 2
  (reduces noise); keep the app avatar/initial if the platform already has one.

### 5. In-card replay panel (identical order on both platforms)
Card lines 1–3 stay visible above the panel (Web must not replace them).
1. Header row: 「伺服器截圖 · 保留 24 小時」 (or 「手機已保存的截圖」, add 「 · 離線」
   when offline) on the left, 「收合」 button on the right
   (accessible name 「收合時段回放」).
2. Screenshot frame first (the primary information), bounded height so the
   controls below are visible in the first viewport at normal text size on a
   phone. Double-tap/double-click toggles zoom.
3. Position line, centered: 「11:25:00 · 第 7 / 12 張」.
4. Slider (accessible name 「回放進度」) with the start and end times directly
   under its two ends.
5. Control row, same four on both platforms: 「上一張」 「播放」/「暫停」 「下一張」
   「放大」/「顯示全圖」.
6. Footer text link: source switch (「改看手機截圖」/「改看伺服器截圖」/
   「伺服器截圖（需連線）」).
- Image error lives inside the screenshot frame: 「這張截圖暫時無法載入」 + a
  real button 「重試」. Slider, position and controls stay usable; index is kept.
- Collapse (button, Android Back, Web Escape) returns to the same card position
  and moves focus to that card's 「回放」 button.

### 6. Empty day
Title 「這天沒有記錄」, text 「沒有收到這天的記錄，不代表沒有活動。」 Primary
button 「前往最近有記錄的一天」 (the nearest earlier day with cards within 7 days:
Android reads the saved copy; Web uses already-loaded data or one bounded
/v1/activities read of the previous 7 journal days; if unknown, 「看前一天」).
Secondary text button 「看本週回顧」. Today with nothing yet keeps the existing
start-recording onboarding card.

### 7. Full-page loading / error
- Loading: 3 skeleton cards + banner loading state; Android must show a
  progress indicator (today it shows static text only).
- Error (whole day failed, nothing cached): centered block 「無法載入 {日期}」,
  one-line reason (伺服器沒有回應／目前離線), primary 「重試」, secondary
  「看前一天」. Android must have this page (today it has only an offline banner).

### 8. Search (dedicated screen on both platforms)
- Header: back button 「返回」 + title 「搜尋活動」; no date pager on this screen
  (Web currently keeps it; remove it here).
- Form: keyword, range (最近 24 小時／7 天／30 天), optional category, 「搜尋」.
  Under the range: 「以現在為準：{起} 至 {訖}」.
- Results: summary heading 「找到 n 張活動卡」 (Web moves focus to this heading
  after submit; Android announces it), grouped by actual calendar date.
  A result whose timeline day differs from its calendar date (04:00 boundary)
  shows 「在 12月8日 的時間軸」.
- No results: 「沒有找到符合的活動」 + if range < 30 days a primary
  「改搜最近 30 天」 button; text 「只搜尋應用程式名稱、標題和摘要」.
- Opening a result goes to that day's timeline with that card focused; Back
  returns to the same results scroll position.

### 9. Week review
- Header: 「‹ 前一週」 「12月7日 – 13日」 「後一週 ›」.
- One line legend: 「斜線＝部分載入（顯示下限）· 未記錄不等於零活動」.
- Seven rows with identical structure: date, bar, status text, chevron 「›」.
  Status wording (both platforms, exactly):
  - 「已記錄 X · 主要為{分類}」
  - 「部分載入 · 至少 X」
  - 「今天 · 累積中 X」
  - 「沒有收到記錄（不代表沒有活動）」
  - 「尚未到來」 (not clickable, no chevron)
- Every past/today row is one button. Opening a day and coming back restores
  the scroll position and focuses the originating row (Web keyboard and Android).

### 10. Wording glossary (use exactly)
未記錄／沒有收到記錄（不代表沒有活動）; 部分載入（下限）; 待同步; 回放; 收合;
放大／顯示全圖; 重試; 重試連線; 搜尋活動; 以現在為準; 前往最近有記錄的一天; 看本週回顧.

## Accessibility requirements
- Web: axe-core 0 violations on timeline, replay open, search results, no
  results, week, empty, loading, error at 1280×900 and 390×844; all icons sized
  in `em`/`rem` so they scale with 200% text; touch targets ≥ 44×44 CSS px;
  visible focus ring everywhere; search field has a programmatic label.
- Android: every control has a text or contentDescription; status banner is a
  live region; touch targets ≥ 48dp; D-pad/keyboard focus order follows
  visual order; collapse/back restore focus.
- Evidence must say it is an accessibility-tree/label inspection, not a real
  TalkBack voice run.

## Non-goals / guardrails
- Keep existing API calls, cache, TTL, quotas and consent; no new requests per
  second beyond what a screen already made (the "nearest recorded day" uses
  already-loaded week/overview data or walks back at most 7 day reads already
  allowed by the cache).
- Keep existing tests green; update string-based tests to the new wording only
  where the wording intentionally changed.
