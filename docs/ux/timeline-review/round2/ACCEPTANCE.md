# Timeline reading · second evidence set

The fixed dates, synthetic data, target activity, ten state groups and three tasks
are unchanged from [the original acceptance](../ACCEPTANCE.md). Original evidence
is retained. These images replace none of that record and cover the revised UI.
Base remains origin/main `25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35`.

## Observed operations

Actual browser results are in [web-tasks.json](web-tasks.json); native device
results are in [android-tasks.json](android-tasks.json). Values compare the same
viewport and state before and after each operation, rather than comparing pixels
between platforms or runs.

| Task | Web | Android |
| --- | --- | --- |
| Date away and back | 1280: 1144→1144; 390: 1455.5→1455.5; 320: 1507.5→1507.5 scroll px | Target card Y 1474→1474 |
| Search corrected title, return | Named query 核對出貨 found 核對出貨清單與下週排程 at all three widths; each retained the same scroll values above | Named query found the same title; Y 1474→1474 |
| Replay and return | All 12 screenshot positions decoded at each width | Selected 7/12, zoomed content, restored full image and collapsed; Y 1474→1474 |
| Week → day → week | 1280: 439.5→439.5; 390: 667→667; 320: 783.5→783.5 | Partial-day row Y 1617→1617 |
| Large text | 390 px text-only 200% search, replay, error/retry and week reflow; no horizontal overflow | System accessibility-large: date/search return Y 452→452 and screenshot 7/12 selected |
| Load and recover | Loading→24 cards; 503→focused Retry→24 cards | Loading→records; loading→final empty; loading→503 offline→Retry→final empty; image 503→Retry→visible image |

Android provisional loading never displayed the final empty-day heading in these
transitions. Its offline fixture has no local captures, so this does not prove
cached record preservation. The raw native run had an offscreen-text wait timeout
and an initial target search on the wrong date; the final checks used the visible
target and fixed December 9 date. Both corrections are disclosed in the JSON.

Web keyboard progress moved from index 0 to 1 with ArrowRight; Escape closed the
detail and restored the activity focus. The 200% text test doubles computed font
sizes once; it is not browser zoom. Native font setting was restored after checks.
Six sampled Web text contrast ratios are included (minimum sample 6.0441:1);
this is not a full WCAG audit or a new physical-device TalkBack study.

## Fixed state screenshots

| Group | Revised evidence |
| --- | --- |
| S1 desktop timeline | [Web](after/web-desktop.png) |
| S2 dense / long content | [Web phone](after/web-phone-long-title.png), [Android](after/android-dense.png) |
| S3 sparse | [Web](after/web-sparse.png), [Android](after/android-sparse.png) |
| S4 replay | [Web](after/web-replay-phone.png), [Android](after/android-replay.png), [enlarged](after/android-replay-enlarged.png) |
| S5 week | [desktop](after/web-week-desktop.png), [phone](after/web-week-phone.png), [Android](after/android-week.png) |
| S6 large text | [Web week](after/web-week-large.png), [previous week](after/web-previous-week-large.png), [Android week](after/android-week-large.png) |
| S7 empty | [Web](after/web-empty.png), [Android](after/android-empty.png) |
| S8 loading | [Web](after/web-loading.png), [Android](after/android-loading.png) |
| S9 failure / recovery | [Web](after/web-error.png), [Android offline](after/android-offline.png), [image failure](after/android-replay-error.png) |
| S10 search | [Web](after/web-search.png), [Android](after/android-search.png), named task JSON above |

Supplemental large-text coverage retains all fixed groups: [Web date rows](after/web-week-rows-large.png),
[Web search](after/web-search-large.png), [Web replay](after/web-replay-large.png),
[Web error](after/web-error-large.png), [Android search](after/android-search-large.png),
[Android replay](after/android-replay-large.png).

## Changes and verification

Provisional, offline and final empty states now have separate text and retry.
Idle upload panels are hidden, media remains in the labelled header menu, replay
keeps previous/next and progress accessible while zooming inside a fixed-height
canvas. Partial bars use stripes on both clients; recorded category proportions
say what is excluded. Current recording status is labelled separately from the
selected date. Desktop shortened empty intervals are visibly labelled. AI setup
uses a compact row and activity summaries retain two lines across clients.

Android: 123 unit tests, assembleDebug, lintDebug, assembleSandbox and lintSandbox
passed. Web syntax/timeline checks passed. Rust fmt, clippy with warnings denied,
locked tests and cargo audit passed; six existing allowed dependency warnings
remain as documented in the original acceptance. No deployment files changed.
This synthetic/emulator UI run does not establish battery/Doze acceptance.
Model review scores are opinions, not user research.
