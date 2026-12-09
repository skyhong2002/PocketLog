# Timeline and review reading acceptance · 2026-12-10

Base: `origin/main` `25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35`, fetched before previews.
This is an isolated development build, not a release or deployment. All activity,
text and images here are synthetic. No capture, AI, analytics, retention or upload
policy changed. Only 時間軸／回顧／設定 remain in navigation.

## Fixed evidence

The fixture freezes its data clock in an output directory. The recorded run used
Asia/Taipei journal dates: dense 2026-12-09 (24 cards), sparse 12-08 (3), partially
loaded 12-07 (12), and empty 12-05. A long, manually corrected card is titled
「核對出貨清單與下週排程」, 11:24–11:36, with 12 screenshot positions ten seconds
apart. Empty intervals have no invented events. `truncated=false` means the API
response was loaded, not proof of an entire day of capture.

```sh
python3 scripts/fixtures/timeline-review.py \
  --output /path/to/disposable-fixture \
  --image docs/ux/timeline-review/sample.jpg
```

The fixture binds only 127.0.0.1:18790. It has no authentication and no writes or
provider calls. Never put owner data in it or expose it publicly. An isolated
Android sandbox can reach it through an emulator port reverse. Its synthetic API
is a UI fixture, not a replacement for the real service tests.

Web task automation is [check-web-reading-position.js](../../../scripts/check-web-reading-position.js).
Evaluate it in the fixture's T3 preview after explicitly setting
`POCKETLOG_SYNTHETIC_READING_CHECK=true`. It refuses other origins/ports. This run
used T3 preview tools, not a separate browser automation session.

Android UI used `device_list` / `device_open`, then the returned bound
`agent-device` command for every launch, tap, text entry, scroll, screenshot and
font change. Only the sandbox package was installed. No recording permission was
granted and no production app/data was modified.

## Fixed tasks and results

| Task | Observed result |
| --- | --- |
| Find the corrected activity → expand replay → locate an image → return | Web decoded all 12 positions; Android selected position 7/12, enlarged and shrank the preview, then collapsed back to the original card position. |
| Switch date and return | Web retained 1134.5 px at 1280 px, 1228 px at 390 px, and 1280 px at 320 px. Android's target card retained its 714 px screen Y in the date round trip. |
| Search for the activity and return | Existing bounded card search found the corrected title; closing search returned to the timeline reading position. Raw screen text and image contents are not searched. |
| Understand a week → select a day → return | Day rows name the leading category (including ties) and loaded/partial/current status. Web retained 530.5 px (desktop), 575 px (390 px), 649.5 px (320 px); Android's partial-day row retained its 1358 px screen Y. |
| Empty / loading / failure and recovery | Empty dates state that missing records do not mean no activity. Web loading is announced; a synthetic 503 focused Retry and recovered. Android provides a local/offline fallback and image retry; this fixture has no captured local records, so its offline fallback is empty. No server record is removed. |

The Web progress input also moved from screenshot 1 to 2 with ArrowRight; Escape
closed the phone detail and returned keyboard focus to the originating activity.

The base Web reproduced the position loss with the same fixture: date round trip
1228 → 0 px. The new values above are actual UI observations, not unit-test
predictions. Pixel positions are run-specific; assertions compare before/after
within one viewport and data state.

## Screens and reading states

| State | Before | Current |
| --- | --- | --- |
| Desktop timeline, 1280 px | [baseline](before/web-desktop.png) | [current](after/web-desktop.png) |
| Phone timeline, long corrected card, 390 px | [baseline](before/web-phone-long-title.png) | [current](after/web-phone-long-title.png) |
| Phone screenshot navigation | [baseline](before/web-replay-phone.png) | [current](after/web-replay-phone.png) |
| Desktop week | [baseline](before/web-week-desktop.png) | [current](after/web-week-desktop.png) |
| Phone week | [baseline](before/web-week-phone.png) | [current](after/web-week-phone.png) |
| Phone week, 200% text | — | [current](after/web-week-large.png), [previous week](after/web-previous-week-large.png) |
| Sparse day | — | [Web](after/web-sparse.png), [Android](after/android-sparse.png) |
| Empty / loading / failure | — | [empty](after/web-empty.png), [loading](after/web-loading.png), [error](after/web-error.png), [Android empty](after/android-empty.png), [loading](after/android-loading.png), [offline](after/android-offline.png) |
| Android timeline | [baseline](before/android-dense.png) | [current](after/android-dense.png) |
| Android replay | — | [current](after/android-replay.png), [enlarged](after/android-replay-enlarged.png) |
| Android week | [baseline](before/android-week.png) | [current](after/android-week.png), [large text](after/android-week-large.png) |
| Android search / image failure | — | [search](after/android-search.png), [retry](after/android-replay-error.png) |

Web text enlargement doubles computed text sizes while retaining the 390 px
layout width; it is a text-only reflow stress test, not browser zoom. A duration
column, week row and previous-week date header squeezed before the repair; the final tested layout has no
horizontal document overflow. The 320 px task run also has no document overflow.
Android used the system accessibility-large text setting on an Android 16 emulator.
Both clients currently use their existing light theme.

## Implementation boundaries

Android defaults to a chronological list with hour headings and retains the
proportional time table as a selectable presentation. App-only periods may stay
grouped; individual AI/manual cards remain readable. Each presentation keeps its
own bounded, in-memory date position. Web keeps its existing desktop grid and
phone list, with positions for the date, view/filter, search and review period.
Private content and reading positions are not written to browser storage.

Week rows say 已載入記錄, 部分載入 or 持續累積; none claims full-day recording.
Equal leading category durations are labelled as ties. Averages explicitly cover only days with records and no truncated API response.
Days without records and partially loaded responses are excluded. Category totals
retain the existing attribution behavior, including overlap rules. Manual titles,
summaries and classifications are not rewritten by these reading changes.

## Checks and limits

- Android: 123 unit tests, zero failures; assembleDebug, lintDebug, assembleSandbox
  and lintSandbox passed.
- Web syntax and timeline regression suite passed; fixed browser tasks passed at
  1280, 390 and 320 px.
- Rust fmt, clippy with warnings denied, locked tests and cargo audit passed.
  Audit reports six existing allowed warnings: unmaintained chrono/chrono-tz and
  yanked pin-project-lite/serde/serde_core/serde_derive. This change does not update
  dependencies.
- No deployment files changed; no production deployment or merge was performed.
- This is emulator/synthetic UI acceptance. It does not establish full-day battery,
  Doze, real-device capture reliability, or a new TalkBack physical-device study.
  Existing screenshot ownership/consent/TTL and user edits remain in place.
- Screen review scores, when available, are model opinions, not user research.
