# Timeline reading · third evidence set

Base remains fetched origin/main `25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35`.
The fixed synthetic dates, cards, corrected target, screenshot image, tasks, ten
state groups and six equal review dimensions remain unchanged. Previous evidence
and [review history](../reviews/README.md) are retained rather than overwritten.
All samples are synthetic; the production installation and its data were untouched.

## Search rule visible in the product

Search is global and independent of the selected timeline date. Both clients now
say this in the form and show actual start/end times in the form and results.
Android defaults to seven days, matching Web's default choice. Existing boundaries
are retained: Android uses recording days beginning at 04:00 through now; Web uses
the preceding N×24 hours through now (its one-day choice now says 最近 24 小時).
This difference is visible in the actual timestamps; it is not a claim that the
two windows have identical boundaries. Existing 30-day request limits, category,
app/title/summary search and cursor pagination are unchanged.

The four named cases on **each client** genuinely submit queries from today
(12/9) and an older selected date (12/7): 核對出貨 finds the 12/9 corrected card;
沒有這項合成活動 finds none. Every case retains the selected date and original
reading position on return. This is separate from locating a card in the timeline.
The previous large-text test note about Dec7 described a timeline-location setup
error, not search's anchor; this set corrects that ambiguity with real submissions.

## Operations and accessibility evidence

[Web task results](web-tasks.json) and [Android task results](android-tasks.json)
include actual coordinates, query/range facts, recovery results and limitations.

| Task | Web | Android |
| --- | --- | --- |
| Inline replay, all images, collapse | 12/12 decoded; position and control focus restored at every width/text size below | 7/12 selected; preview enlarged/restored; card Y 1617→1617 |
| Date / search return, ordinary text | 1280: 1173.5→1173.5; 390: 1506→1506; 320: 1756.5→1756.5 scroll px | Date Y 1756→1756; search anchors 1142→1142 today, 1206→1206 older date |
| Week → day → week | 1280: 283→283; 390: 595.5→595.5; 320: 721.5→721.5 | Partial-day row Y 1339→1339 |
| Persistent 200% text | Full core tasks at 390 and 320 px; 3930→3930 and 4490→4490 timeline positions | System accessibility-large: date/search Y 452→452 and replay 7/12 |
| Long corrected content | Complete 362-character summary matches fixture | Complete 362-character summary exposed in the detail sheet |
| Failure/retry | 503→focused Retry→24 cards; selected screenshot failure→recheck keeps index 6 (7/12) and enlargement | Loading never prematurely says empty; offline→retry→final result; failed screenshot→retry→visible frame |

The text test doubles CSS font-size rules, which remain active for dynamically
created elements. Before/after a week switch: body 30px, weekly heading 38px, date
rows 28px. It is text-only reflow, not browser zoom. Today's disabled-next and a
past date's enabled-next were measured without overlapping Refresh or horizontal
document overflow. A physical pointer click on the enlarged inline close control
restored 3930→3930 and focus to the replay toggle.

The 200% keyboard route uses actual Tab/Enter/type/ArrowRight/Escape/Shift+Tab:
skip link → main controls → search → result → detail replay → range index 0→1 →
Escape to the result → return to timeline. Position 7→7 and search-toggle focus
were retained. [Skip-link focus](after/web-keyboard-skip.png) and
[range focus](after/web-keyboard-replay.png) are captured. This is a tested route,
not a claim to have audited every possible keyboard or screen-reader operation.

Seven current Web text samples have measured contrast ratios 6.0441–11.5688:1.
Native snapshots record accessible control names, enabled states and physical
pixel rectangles; decorative app initials remain excluded from spoken card groups
and visible metadata identifies Notes. No new TalkBack speech recording, full WCAG
audit, physical-device study, or full-day battery/Doze acceptance is claimed.

## Fixed states

| Group | Current screenshots |
| --- | --- |
| S1 desktop timeline | [retained time table](after/web-desktop.png), [new default list](after/web-desktop-list.png) |
| S2 dense / long content | [Web](after/web-phone-long-title.png), [Android](after/android-dense.png) |
| S3 sparse | [Web](after/web-sparse.png), [Android](after/android-sparse.png) |
| S4 inline replay | [Web](after/web-replay-phone.png), [Android](after/android-replay.png), [Android enlargement](after/android-replay-enlarged.png) |
| S5 weekly comparison | [desktop](after/web-week-desktop.png), [phone](after/web-week-phone.png), [Android](after/android-week.png) |
| S6 large text | [Web](after/web-week-large.png), [previous week](after/web-previous-week-large.png), [Android](after/android-week-large.png), [Web rows](after/web-week-rows-large.png) |
| S7 empty | [Web](after/web-empty.png), [Android](after/android-empty.png) |
| S8 loading | [Web](after/web-loading.png), [Android](after/android-loading.png) |
| S9 failure / recovery | [Web](after/web-error.png), [Android offline](after/android-offline.png), [image error](after/android-replay-error.png), [image recovered](after/android-image-recovered.png) |
| S10 search | [Web results](after/web-search.png), [Android results](after/android-search.png), [native scope form](after/android-search-form.png), [no match](after/android-search-empty.png) |

Additional coverage: [Web replay large](after/web-replay-large.png),
[Android replay large](after/android-replay-large.png), [Web search large](after/web-search-large.png),
[Android search large](after/android-search-large.png), [Web error large](after/web-error-large.png),
[Web image error large](after/web-replay-error-large.png), [Web full summary](after/web-long-content-detail.png),
[Android full summary](after/android-long-content-detail.png).
The inherited long-title filename covers the fixed long summary; this dataset does
not include an extremely long title. No sample was silently changed to improve a score.

## Changes and checks

Web lists now expose replay inside the activity card, retaining full-detail editing.
Replay context, count, progress, adjacent-image controls and collapse stay together;
retry retains the selected image and preview size. Activity disclosures stay enabled
so collapse restores focus. Both clients lead weekly review with recorded-day
comparison; setup is secondary, partial bars have a visible explanation, values
keep units together, and the average explicitly names its included days.

Android 123 unit tests, assembleDebug, lintDebug, assembleSandbox and lintSandbox
passed. Web checks and five browser viewport/text-size runs passed. Rust fmt,
clippy with warnings denied, locked tests and cargo audit passed. Six existing
allowed dependency warnings remain (see original acceptance); no dependency or
deployment changes were made.

Failures were retained and corrected, not counted as passes: a native exact-text
selector did not match the progress's actual 回放進度 label; another did not match
the composed weekly status. The temporary fixture process expired during one
return. After inspecting snapshots/restarting the fixture, those routes were rerun.
The first keyboard probe tabbed before its async range existed; the loaded route
then passed. A focus assertion exposed a real disclosure bug, fixed before all five
final browser runs. A fresh synthetic image URL was used to inject 503 because an
earlier image was cached; the fixture now returns no-store. Production cache/TTL
policy did not change. Raw local operation logs remain in the task scratch area.

Model review scores are opinions, not user research. Historical scores do not apply
to this revised UI; new independent reviews are required.
