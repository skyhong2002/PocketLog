# UI acceptance evidence

See the [0.4.52 replay checklist](REPLAY_ACCEPTANCE.md) for current results and open questions.

For a concise capability/gap map, see [Dayflow parity](../DAYFLOW_PARITY.md).
The latest first-run/capture recovery evidence is in [known rejected credentials](#known-rejected-phone-credentials-87),
[first device creation](#first-device-creation-before-optional-guidance-89) and
[scope-specific issued-key setup](#issued-key-guidance-follows-its-scope-90).
Earlier sections below are chronological acceptance records, including superseded
UI states; they are not a statement that every Dayflow feature is implemented.


## Native first iteration, 2026-11-15

The screenshots below render the actual Activity View hierarchy on an Android34
AOSP emulator, using the production Kotlin Views and synthetic data. The test
runner draws Views to PNG; these are **not compositor/system-bar screenshots**.
`FLAG_SECURE` remained enabled and is asserted by the runner before every capture.
No owner credentials, real journals, cloud provider or phone capture were used.

| Configuration | Evidence | Observed |
| --- | --- | --- |
| 360dp phone, font1.0 | [First run](screenshots/native-first-run.png) | Connection form visible before the expandable detailed help; key remains a password field |
| 360dp phone, font1.0 | [Timeline](screenshots/native-timeline.png) | Separate overlap lanes, proportional cards, labelled navigation and explicit recording-off state |
| 360dp phone, font2.0 | [Large text](screenshots/native-large-text.png) | Compact date avoids header wrapping; text wraps and page scrolls; navigation scrolls horizontally |
| 1067dp tablet, font1.0 | [Tablet](screenshots/native-tablet.png) | Readable centered column; all eight nav destinations fit |

The first captures exposed overly long setup instructions and a large-text date
that occupied most of the header. Both were changed and these captures repeated.
A total of30 captures were made locally, including settings, list mode and all
other navigation pages in their unconnected/recovery state. Connected API actions were subsequently checked below.
TalkBack speech/gestures, device permission behavior and nested-scroll feel have
not yet been validated. Do not interpret an error-state capture as
proof of the successful data path.

`UiSnapshotInstrumentation` is androidTest-only and is not part of the shipped APK.
It requires `synthetic=yes`, refuses any installation with saved credentials and
uses no server. Run only on a disposable emulator:

```sh
# Set JAVA_HOME/ANDROID_HOME to your local toolchains first.
./android/gradlew -p android --max-workers=2 assembleDebug assembleDebugAndroidTest
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e synthetic yes -e variant phone \
  tw.skyhong.pocketlog.test/tw.skyhong.pocketlog.UiSnapshotInstrumentation
adb pull /sdcard/Android/data/tw.skyhong.pocketlog/files/ux-snapshots
```

Unit tests/build/lint passed after integration (22 tests). Additional arithmetic
coverage verifies complete23/25-hour04:00 windows. Flow UI refresh stops onStop and
recomputes onStart; it performs no added network polling. Physical battery and
permission acceptance remain separate work.

## Web

Root verified the embedded files in a rebuilt `pocketlog:ux-check` container,
using an isolated synthetic journal on loopback18751 and a local fake model on18752.
No production data or external model was involved.

| Configuration / flow | Evidence / observed result |
| --- | --- |
| Desktop1440×1000 first run | [Welcome and key help](screenshots/web-first-run.png), [shared onboarding](screenshots/web-onboarding.png) |
| Desktop1440×1000 populated day | [Timeline](screenshots/web-desktop-timeline.png): overlapping cards remain separate; merged total120min, focus75min; category attribution145min is labelled |
| Mobile390×844 populated day | [Timeline](screenshots/web-mobile-timeline.png): labelled bottom navigation, separate overlap lanes, no document overflow |
| Explicit AI brief consent | [Destination and scope](screenshots/web-ai-consent.png); local fake model answer saved after confirmation |

Root walked the four onboarding steps, skipped AI, saved a first check-in, and
confirmed that manual journaling completes setup without a phone. Reflection save
and reload, successful Chat and saved daily brief using the local fake model,
session expiry after server restart and re-login were exercised. Flow start, leave/return, live countdown and finish/save were exercised. All eight pages
loaded at390px without document overflow. The fake model checks UI/request flow,
not real model quality or vendor interoperability.

A CSS200% zoom stress check at390px exposed fixed date-control/chart widths (#15).
The repair was checked through individual DOM style properties, preserving CSP;
rebuilt-image confirmation passed for all eight pages with no document overflow. CSS zoom is not browser text zoom.
The screenshots predate that responsive repair. Layout arithmetic and overlap/DST
regressions run in CI. Docker smoke passed again on the final rebuilt image.

Still pending: real browser zoom, screen readers, Firefox/Safari, reduced motion,
clipboard/download actions,
and broader keyboard/reduced-motion acceptance. Goals and a custom category/rule
were saved and confirmed through API reads. A device key was created with64
characters, one-time guidance and cleared dialog contents on close. Worker dev-proxy
checks are recorded separately in WEB_IMPLEMENTATION.md. The first-answer Chat picker issue (#16) was fixed in c318cf3 and verified against
the rebuilt image: the new conversation is selected, deletion is available and
focus returns to the question. No external model was used.

## Native connected and offline acceptance, 0.4.2-dev

A disposable Android34 emulator connected over system-verified tailnet HTTPS to an
isolated synthetic server. The fixture uses a deliberately fixed synthetic key;
production credentials/data were never loaded. `ConnectedUiChecks` invokes actual
View actions and renders Views with `FLAG_SECURE` asserted. This checks View/API
behavior, not physical gestures, system screenshots, real TalkBack speech or battery.

- Invalid short key, rejected 64-character key, corrected connection and all eight
  destinations passed. Shared setup remained complete; all capture/model consents
  remained off. [Connected timeline](screenshots/native-connected-timeline.png).
- Unsaved reflection survives tab navigation and Activity recreation. Intentionally
  clearing it stays empty after a server read. Chat drafts survive navigation and
  stay separate between day/week scopes. Drafts are bounded in memory, not written
  into Android saved-state Bundles, and clear on reset/deletion or Activity finish.
- A daily rating saves, remains selected after leaving/returning, and retains its
  previous selection when a replacement fails authentication.
  [Saved rating](screenshots/native-saved-rating.png). Selected state also has an
  accessibility description; screen-reader speech itself was not tested.
- Flow starts, remains active across navigation, and saves/ends.
  [Running Flow](screenshots/native-connected-flow.png). Check-in encrypted queue
  and manual sync passed.
- After an online read, the test enables airplane mode and disables emulator Wi-Fi,
  verifies there is no active network, then reopens a later current-day range.
  The encrypted snapshot remains readable. Directly queued reflection replacement
  and blank deletion override the old snapshot in sequence. Connectivity is restored
  in `finally`; these writes are cleared locally, not uploaded.

Run the connected runner only on a disposable emulator with an isolated fixture
on its explicitly restricted HTTPS port18447, passing `synthetic=yes`,
`connected=yes`, `offline=yes` and `endpoint=<fixture origin>`. It refuses an
already connected installation and accepts only its hardcoded synthetic key.
The runner clears local test credentials/queue in `finally`.

Android unit tests:33 passed; `assembleDebug`, `assembleDebugAndroidTest`,
`lintDebug` passed (no lint errors). Rust fmt, clippy with warnings denied, tests
and dependency audit passed against the unchanged service source. The audit loaded
1509 advisories/185 crates; the standalone audit tool warned that its crates.io
index update was unavailable. No new Docker/service deployment was needed for this
native-only runtime change; previous built-image smoke still applies.

Pending reflection precedence follows the existing queue filename/upload order,
including UUID ordering for writes in the same millisecond; it does not promise
insertion ordering within that millisecond. Cache identities now share exact native
04:00 day scopes, including DST, while arbitrary/overview queries remain separate.
Old exact-key current-day snapshots are not migrated: an online read populates the
new identity before the improved offline reopening works.

## Web dialog and import follow-up

Issue #21: with the final rebuilt image, an invalid03:59 schedule time now produces
a persistent, focused alert inside the modal and preserves the entered value.
A server-rejected timezone also stays in the dialog. Correcting to09:15 and
explicitly consenting saved a schedule; API read confirmed enabled/minute555 and
Asia/Taipei. The test disabled it again.
[Dialog feedback screenshot](screenshots/web-dialog-feedback.png). A deliberately
held synthetic request was failed after Escape and opening the goals dialog; its
late error did not enter the new dialog or global notice. This used a temporary
fixture-only browser fetch stub, restored immediately. Native Escape worked.

Agent import was exercised through the browser file-upload tool with a synthetic
Codex JSONL containing two text turns, metadata, a tool output and an image. Both
preview checkboxes began unchecked. Approving only one turn stored exactly that
turn; the unselected text and excluded payloads were absent from the API record.
Replay opened successfully. No real session files or external model were used.

Web syntax, timeline/import regressions, Rust fmt/clippy/tests and final-image
Docker smoke passed; unchanged Android checks remain the33-test build above.

## Web reflection save race (#22)

Reproduced before the fix: a held save of A completed after typing B, incorrectly
marked B saved and erased it after navigation. With the rebuilt image at390px,
A saves while B stays marked unsaved, then B survives leaving and reopening Daily.
A second held save was completed after leaving/rebuilding the page and deliberately
clearing its editor; the empty newer draft stayed empty after another navigation.
The server retained the submitted version, not the unsent newer edit.
[Unsaved newer draft](screenshots/web-newer-reflection-draft.png). The temporary
fixture-only fetch delay was restored before subsequent actions. No external AI
or browser journal storage was used. Web regressions, Rust fmt/clippy/tests and
final-image Docker smoke passed; native code/APK were unchanged.

## Native Daily reading/writing loop (#23), 0.4.3-dev

Daily now uses the same reflection editor, day-keyed in-memory draft and encrypted
queue as Timeline. Current-day check-ins can be recorded there; historical dates
show recorded feelings plus a return-to-today action instead of an entry form.
This follows the official Daily source's editable draft workflow; PocketLog keeps
its explicit save and never generates or sends reflection text to AI.

Connected synthetic emulator checks passed at normal and2× font scale:
Daily→Timeline draft continuity, Daily save→Timeline→Daily reload, historical
reflection editing, absence of the current check-in form on past days, and return
to today preserving the correct day's editor. Prior pairing/rating/Chat/Flow and
queue checks also passed. The normal-font run additionally repeated real offline
cache/queued update/deletion checks. All capture/model consents stayed off.

- [Current Daily editor](screenshots/native-daily-editor.png)
- [Historical-day guidance](screenshots/native-daily-historical.png)
- [2× text, scrolled save action](screenshots/native-daily-large-actions.png)

These are secure emulator View snapshots, not compositor captures. The runner
uses View actions and programmatic scrolling, not physical touch or TalkBack.
Astra independently reviewed the native diff and found no concrete issue; that
review was source-only. Android33 unit tests, assembleDebug, instrumentation build
and lintDebug passed (0 lint errors/8 existing warnings). Service source/APK
network/collection logic are unchanged; Rust/web/Docker checks passed earlier in
this wave. Physical device/keyboard/permission/battery validation remains pending.

## Native AI brief destination consent (#24), 0.4.4-dev

The separate confirmation page names endpoint, model, exact half-open date range
and timezone, evidence limits and exclusions before any model request. Schedule
consent also identifies the endpoint/model. No provider means disabled consent.
Connected synthetic normal/2× font checks verified cancel leaves brief count
unchanged, explicit consent creates one brief through a local fake model, and
schedule destination is readable. Android33 unit tests, assembleDebug,
assembleDebugAndroidTest and lintDebug passed. The test runner now accepts empty
new days after the04:00 rollover rather than requiring populated-day text.

- [Destination and scope](screenshots/native-brief-consent.png)
- [Schedule destination](screenshots/native-brief-schedule.png)
- [2× text consent actions](screenshots/native-brief-large-actions.png)

Secure emulator View snapshots; physical touch and TalkBack remain unverified.

## Owner scope correction: remove manual mood entry (#25)

Supersedes the check-in portions of #23 and earlier acceptance: Android Timeline
and Daily no longer render mood/energy forms or historical feeling cards. Web
Daily, empty states, welcome and checklist no longer ask for a mood entry. Setup
now tracks a journal device key and first activity, with capture consent separate.
Existing check-ins remain in storage and private export/API for compatibility;
no journal migration or deletion was performed. Optional reflection and Dayflow's
focus/distraction review remain separate from mood entry.

Android33 unit tests/build/instrumentation build/lint passed. Connected synthetic
normal and2× font runs passed all pages, absent current/historical mood actions,
shared reflection drafts/save, queue sync, brief consent, Chat and Flow. Normal
run repeated actual offline queued update/delete/cache checks. The first run
stopped because an old test still clicked the deleted mood button; corrected to
sync a reflection and reran on the disposable emulator.

- [Daily without mood form](screenshots/native-daily-without-mood.png)
- [2× text reflection action](screenshots/native-daily-without-mood-large.png)

Secure View snapshots only; no physical gesture/TalkBack validation claimed.

Final rebuilt-image web verification: 390px Daily has no mood/energy entry or
feeling-record prompt and no document overflow. Desktop1440px Support checklist
tracks phone pairing/first activity, with no mood step and no overflow.
[Daily](screenshots/web-daily-without-mood.png) ·
[Activity setup](screenshots/web-activity-setup-checklist.png).
The built JS hash matches source. Rust fmt/clippy-Dwarnings/tests, cargo audit
(1509 advisories/185 dependencies; local index warning), web regressions and
final Docker smoke passed. No external model or real journal used for captures.

## Native category visibility (#26), 0.4.5-dev

Official Dayflow TabFilterBar.swift and the supplied actual screenshots show
category visibility chips. Native now provides horizontally scrollable48dp
category actions with visible/hidden state, reset and filtered-card count.
Timeline/list share the same selection, retained with the day and view mode on
Activity recreation. All-hidden state offers reset; goals and totals explicitly
remain full-day statistics. This does not change stored categories or collection.

Connected synthetic normal/2× text runs passed hide→list exclusion, retained
selection/list on recreation, hide-all and reset, then timeline mode. Existing
all-page/brief/Chat/Flow/reflection checks passed; normal also repeated actual
offline/cache/queue checks. Android33 unit tests/build/instrumentation build/lint
passed. A test selector initially used the wrong segmented-control accessibility
label; corrected to the real label before final successful runs.

- [Filtered list](screenshots/native-category-filter-list.png)
- [All hidden](screenshots/native-category-filter-empty.png)
- [2× text timeline controls](screenshots/native-category-filter-large.png)

Secure emulator View snapshots and programmatic actions; physical horizontal
swipe/TalkBack focus remain unverified. The web/server UI is unchanged.

## Stable summaries after late context (#27)

Source audit found a late local-only observation could replace an existing AI
summary/category after earlier raw evidence was consumed. The atomic notes UPSERT
now protects AI notes from local fallback, while allowing valid model refreshes,
local-to-local refreshes and preserving user edits. No schema, consent or retention
change; processed raw observations and jobs are still removed.

In-memory synthetic pipeline tests cover existing local/user/AI notes with missing
consent or mismatched provider identity, cleanup/receipt preservation and repeat
processing. A local stub verifies valid model output can replace an older AI note.
Rust fmt/clippy-Dwarnings and all14 unit/31 integration tests passed. Standalone
cargo audit passed1509 advisories/185 dependencies with the local index warning;
no external model or real journal used. This is classification consistency work,
not proof of Android screenshot capture on a physical device.

## Content-free capture diagnostics (#28), 0.4.6-dev

Settings and Support now link to a native capture status page with a manual
refresh action. It distinguishes privacy/system/encoding/processing failures from
successful local queue writes; queue success never means server receipt. One
in-memory result and last queue time contain no app names, content or exception
strings, are never uploaded/persisted, and reset on process/connection reset.
Attempt identities ignore stale callbacks. All existing capture gates and the
five-minute event-driven cap remain unchanged. The page explicitly describes
whole-window input-field exclusion and the lack of periodic same-app capture.

Four new unit tests cover failure versus queue success, preserving last success
when a later attempt fails, stale/reset callbacks and partial-success states.
Android37 unit tests, build/instrumentation build and lint passed. Connected
normal/2× text checks verified Settings/Support navigation, manual refresh,
whole-window guidance and failure preserving previous queue time. Normal also
repeated actual offline/cache/queue checks and previous category/brief/Chat/Flow
checks; recording consents remained off. Diagnostic outcomes were injected
synthetic fixtures: this verifies presentation/state, not actual OS screenshot
callbacks or physical capture. Those still require a separate capture fixture.

- [Whole-window exclusion](screenshots/native-capture-exclusion-status.png)
- [Failure with prior local queue success](screenshots/native-capture-failure-status.png)
- [2× text failure explanation](screenshots/native-capture-failure-large.png)

Secure emulator View snapshots; no physical gestures/TalkBack/battery claim.

## Actual synthetic OS capture and classification

The separate [capture acceptance](CAPTURE_ACCEPTANCE.md) verifies the actual OS
screenshot path, input exclusion, journal-device upload/revocation, isolated
worker/local excerpt/private replay and explicitly consented loopback-model
classification. This adds runtime evidence beyond injected diagnostic states in
#28. Only fixed synthetic content was used; no production data or external AI.
Physical-device and full-day battery checks remain open.

## Web content provenance (#29)

Dayflow's actual supplied timeline screenshots and official `ActivityCard.swift`
(at reference2c79e161) establish the selected-card review/edit hierarchy. PocketLog
also needs to distinguish its local excerpts and app-only fallback from model
output: the web previously omitted source, unlike native. Timeline accessible
labels/tooltips, list/Daily metadata and the inspector now show fixed readable
source labels. The inspector explains AI uncertainty, excerpt context limits,
app-only limits and user precedence. Missing/unrecognized source stays unknown.
No source text is interpreted as markup and no processing request is added.

Built-image390px list and inspector, and1440px desktop list checked with actual
synthetic capture/local+AI cards plus synthetic app-only/user cards. All four
source explanations were opened and cancelled; labels include the source for
assistive technology. No document/dialog horizontal overflow. Rust fmt/clippy
with warnings denied,14unit/31integration tests, web regressions, cargo audit
(1509advisories/185dependencies, local-index warning) and final Docker smoke passed.
Android37unit/build/lint+fixture checks passed for the preceding test-only change;
no native production source changed in this web fix.

- [Phone source labels](screenshots/web-content-source-mobile.png)
- [AI inspector](screenshots/web-content-source-inspector.png)
- [Desktop source labels](screenshots/web-content-source-desktop.png)

## Pending server context (#30), 0.4.7-dev

Official Dayflow `CanvasTimelineDataView.swift` and `ActivityCard.swift` expose
generation/failure visibility (source observations at2c79e161). PocketLog now
exposes its own narrower fact: `pending_context` means matching raw context remains
on the server. It is separate from provenance and does not promise active AI.
The indexed query matches full stored activity bounds even when the displayed
card is clipped. No schema, collection, consent, retry controls or polling changes.
Native list/canvas metadata, aggregate count and secure inspector, plus web
list/Daily/timeline labels and inspector, explain waiting and manual refresh.
Older servers without the field continue to render normally. README no longer
introduces the product as remembering feelings; the focus review label now says
focus level. Historical records/API/export are preserved.

Sol backend tests: matching app, inclusive start/exclusive end, missing/mismatched
evidence, clipped windows, late evidence on AI/user/local notes, partial12-of13
consumption and final clearing. Rustfmt/clippy-Dwarnings,17unit/31integration pass;
standalone audit1509advisories/185dependencies passes with local-index warning.
Android37unit/build/instrumentationbuild/lint, normal+2× connected checks pass;
normal also checks actual offline cache/queued reflection. A targeted secure
inspector check reads the synthetic accessibility tree; screenshots remain View
snapshots, not compositor/TalkBack/physical gesture verification. Screenshot
scrolling initially exposed only the heading; runner now reveals the entire row.

Built image390px list/inspector and1440px list were visually checked; no horizontal
overflow. All content is synthetic. API first showed app_only+pending=true; the
isolated worker consumed the local-only observation, producing local_excerpt
and pending=false. Web manual refresh removed both card and aggregate markers.
Missing/false web fields show no marker. Final Docker smoke and web regressions pass.

- [Native pending card](screenshots/native-pending-context.png)
- [Native2× text](screenshots/native-pending-context-large.png)
- [Web pending card](screenshots/web-pending-context.png)
- [Web explanation](screenshots/web-pending-context-inspector.png)
- [Desktop](screenshots/web-pending-context-desktop.png)

No external AI or real journal used. False does not prove capture or processing
success: phone-local queues/exclusions/expired evidence remain outside this flag.

## Device pairing readiness (#31)

Dayflow official source at2c79e161 separates onboarding progress
(`OnboardingFlow.swift`) from screen permission rows
(`ScreenRecordingPermissionView.swift:214–235`). This is a source observation;
macOS Dayflow cannot run on this Linux host. PocketLog separates issued journal
keys, a past permitted authentication and first activity arrival. Past validation
never means online now, uploaded successfully or recording consent granted.
The manual refresh action introduces no polling or automatic collection.

Owner-only device reads expose nullable minute-coarsened `last_authenticated_ms`.
Absent older-server fields remain unknown. Collector/expired keys do not establish
journal pairing. The diagnostic write is best-effort and cannot deny an otherwise
permitted request. No IP, request path, content or event history is retained.
The separate metadata table keeps the released six-column credential schema;
a DELETE trigger cleans it even when a rollback binary revokes/prunes a key.
An actual previous production image created/authenticated/revoked keys on the
migrated disposable DB, and metadata cleanup was verified. No production schema
was changed for this test, and no journal restore is needed for binary rollback.

Rust fmt/clippy-Dwarnings,20unit/31integration and cargo audit pass (1509
advisories/185dependencies; local registry-index warning). Web regression tests
cover absent/null/valid metadata, expiry, scope and newest timestamp. Final built
Docker smoke passes. Android37unit/build/lint/instrumentationbuild pass; the
emulator-only pairing runner then issued a journal key, recovered from malformed
and rejected keys, connected the actual MainActivity over HTTPS, verified the
minute timestamp and empty timeline, and asserted all collection consents off.
It cleared local credentials/queue afterward. Native image is a secure View
snapshot, not a compositor capture or physical-device acceptance.

Built-image390px and1440px web captures show validated connection with first
activity still incomplete. The initial mobile completed-row CSS hid the new
status explanation; corrected and recaptured with timestamp and limits visible.
No document overflow. Issuing a masked once-only key was also checked: no token
in URL/browser storage and dialog secret removed from DOM after closing. All
fixtures and images are synthetic; the successful test key is revoked afterward.

- [Issued, not yet validated](screenshots/web-pairing-issued.png)
- [Validated mobile, waiting for activity](screenshots/web-pairing-validated.png)
- [Desktop checklist](screenshots/web-pairing-desktop.png)
- [Per-key status](screenshots/web-pairing-device-status.png)
- [Actual native empty journal after pairing](screenshots/native-pairing-empty.png)

No Android production source change or new APK required for this issue. Physical
phone, TalkBack and full-day battery validation remain outstanding.

## Keyboard classification and date boundaries (#32)

Read-only Astra source review identified focus loss after saving a card and at
date-navigation boundaries. Reproduced on the previous built image: focus a real
synthetic timeline card, Enter, save, and `document.activeElement` becomes BODY.
PocketLog's Dayflow-style timeline needs browser keyboard support as well as its
pointer-based card inspector; this change does not claim Dayflow runtime parity.

Stable card keys now include ID and clipped start time, avoiding duplicate keys
for a card spanning multiple week days. Save restores the originating key only
after the new cards render. A card removed by the category filter/top-five list
falls back to the focusable main region. When Previous/Next/Today becomes disabled,
focus moves to the date input. Restored cards scroll into view on both axes.
Actual week screenshot verification caught a horizontally hidden focused card;
the final build now reveals it rather than only restoring an invisible focus.

Shared browser acceptance used synthetic fixture only: actual Enter activation
and save passed day timeline, list, Daily and week; Escape returns to the card.
Changing a learning card to work while filtering learning removed the card and
focused main. Next→today and Today→today focused the date input. Final390px list
and1440px week focus rings were inspected; focused week card bounds are inside
the viewport, with no document overflow or duplicate data keys. Screen-reader
acceptance is still outstanding. Existing22px short grid cards remain small touch
targets; the larger list view is available and further mobile refinement remains.

Rust fmt/clippy-Dwarnings,20unit/31integration, cargo audit and final rebuilt Docker
smoke pass; JS syntax and web regressions pass. Android production/test sources
are unchanged from #31's37unit/build/lint and connected pairing acceptance.

- [Mobile focus after save](screenshots/web-classification-focus-mobile.png)
- [Week focus scrolled into view](screenshots/web-classification-focus-week.png)

## Initial web presentation on phones (#33)

The previous grid opens with22px-high short-event targets; dense week columns
can make them narrower than20px. This was observed in the synthetic browser
captures for #32, consistent with Astra's source review. Dayflow's desktop
proportional grid remains the hierarchy reference, but those dense targets are
not a good initial phone reading experience.

At initial viewport widths860px or less, PocketLog now selects the existing
activity list. Desktop defaults to the grid. No resize listener, browser storage,
automatic collection or additional API calls are added. A user's explicit view
selection persists through page navigation and viewport resizing within the tab.
A new page load chooses its initial view from the current width again.

Final rebuilt-image shared browser checks: fresh390px→list,8synthetic cards,
minimum102px height/328px width and no document overflow; week retained list with
12cards; explicit grid survived Support→Timeline and resizing to1440px; fresh
1440px→grid; explicit list survived resizing back to390px. Both initial layouts
were visually inspected. Classification/focus uses the same cards already
verified in #32. Existing opt-in dense grid targets remain small, and this change
does not claim to resize or solve them. Physical-device/screen-reader checks remain.

JS syntax/web regressions and rebuilt Docker smoke pass. Rust fmt/clippy-Dwarnings,
20unit/31integration and audit passed in this wave with unchanged Rust/dependencies;
Android unchanged from #31's37unit/build/lint and connected acceptance.

- [Phone initial list](screenshots/web-phone-default-list.png)
- [Desktop initial grid](screenshots/web-desktop-default-grid.png)

## Native capture app selection (#34)

Official Dayflow source2c79e161's `SettingsRecordingPrivacyTabView.swift` implements
installed-app search, visible count, bounded grid and no-match guidance;
`RecordingPrivacySettingsViewModel.swift:85–93` matches app names/package IDs.
The separate permission rows remain in `ScreenRecordingPermissionView.swift`.
These are source observations, not a macOS runtime claim. The supplied actual
Dayflow screenshots show timeline hierarchy, not this settings interaction.

PocketLog's previous native picker was an unsearchable multi-choice list. Sol6.1
implemented local label/package search, selected/visible counts, scrollable empty
and no-match states, wrapping recycled rows and a secure bounded dialog. Manual
package entries outside launcher results survive. Invalid manual input now marks
the field before any background lookup; Views are read only on the UI thread.
Limits remain2000launcher results/80-character labels; query is capped160chars.
No permission, installed-app upload, logging, storage, sampling or consent changes.
Fill modifies the form only; Save remains explicit and separate.

Root's emulator-only instrumentation opens the actual MainActivity app-list page
and actual picker. It selects Settings from the disposable AOSP image, filters to
no match and back with whitespace/uppercase, checks retained selection, fills
while preserving synthetic `org.example.manual`, cancels a changed selection and
verifies invalid input feedback. Persisted lists and all collection consents stay
unchanged. An explicitly empty app result list separately exercises the same
production dialog's no-app explanation. No real phone/app inventory was used.

Normal and2×font runs pass. Actual IME visibility was verified from window insets;
both action buttons remained fully visible in the keyboard-adjusted display frame.
Captures use public `WindowInspector` dialog Views with FLAG_SECURE asserted. They
are View snapshots, including the shrunken keyboard-state dialog, not compositor
screenshots of the keyboard or TalkBack verification. Final large-font pictures
were inspected; search/count/results/actions remain readable and scrollable.

Android37unit tests,assembleDebug,assembleDebugAndroidTest,lintDebug pass; full
connected8page/realHTTPS/offlinequeue/cache/brief-consent regression passes after
integration. Rustfmt/clippy-Dwarnings20unit/31integration,audit1509/185,web regression
and Docker smoke of unchanged production image pass. Version13/0.4.8-dev uses the
same signing certificate as earlier APKs. No server source/deployment change is
needed; production remains7603f9a. Physical phone/TalkBack/battery remain gaps.

- [Searchable app list](screenshots/native-app-picker.png)
- [Selection retained across searches](screenshots/native-app-picker-selected.png)
- [No search match](screenshots/native-app-picker-no-match.png)
- [2×text](screenshots/native-app-picker-large.png)
- [Dialog adjusted for visible keyboard](screenshots/native-app-picker-keyboard.png)
- [Explicit empty app result](screenshots/native-app-picker-empty.png)

## Desktop activity inspector (#35)

Official Dayflow source SHA2c79e1619d7039c476e06e4b85b0246e50bc34fa,
`Dayflow/Views/UI/MainView/Layout+Panels.swift:327` selects activity details in the
right inspector and otherwise shows the summary. The owner's actual wide screenshot
establishes the timeline/right-summary hierarchy, not the selected-card state.
Linux cannot execute the macOS SwiftUI app; this is source-based interaction alignment.

At widths >=1100px, PocketLog Timeline now selects a read-only activity inspector
beside the timeline. Explicit Edit opens the existing validated dialog. Narrower
layouts and Daily keep their dialogs. Selection, full title, time, category, app,
source explanation and pending-context explanation are visible without editing.
Return restores focus to the originating card. The toolbar remains visible when
scrolling long content. No extra requests, polling, browser storage or AI consent.

Root verified the rebuilt image in the shared browser with synthetic data only:
1440px day grid, week list, selection changes, refresh retention with fresh saved
content, return-to-card focus, Save focus, filter/date/mode/page clearing, and
390px dialog/no document overflow. Desktop Edit -> resize390px -> Escape returns
the original card and removes desktop pressed semantics; Enter then opens the
mobile dialog. Long154-character title, long package and900-character summary
wrap without document overflow; toolbar and pending explanation remain reachable
inside the scrollable sidebar. Initial long-content capture revealed actions
below the fold; final implementation moves a sticky toolbar above the title.
A bounded independent Astra source review found resize-cancel focus and stale
pressed-state issues; both were corrected and verified against the final build.

Rustfmt/clippy-Dwarnings,20unit/31integration tests, cargo audit1509/185, Node
syntax/timeline regression and final Docker smoke pass. Android unchanged from
#34's37unit/build/lint/connected acceptance; no APK republish needed.
This is a read-only inspector plus edit dialog, not full Dayflow feature parity.
Screen-reader behavior beyond semantic DOM/focus checks remains unverified.

- [Desktop selected activity](screenshots/web-desktop-activity-inspector.png)
- [Long title and summary](screenshots/web-desktop-inspector-long.png)
- [Mobile retains activity dialog](screenshots/web-mobile-activity-dialog.png)

## Independent day and week request ranges (#36)

Built-image synthetic reproduction delayed the weekly reviews response400ms. An
empty selected day lost its empty explanation; Copy copied1260characters from
other days, and one-day JSON export contained27reviews from the week. This was
a shared mutable snapshot race, not absent phone data. The official Dayflow
`TimelineActivityLoader.swift:50–68` (SHA2c79e161) returns a selected-day payload
and separately loads week activities. The supplied screenshot's date and weekly
footer hierarchy is consistent with keeping these scopes separate; it cannot
prove asynchronous behavior.

PocketLog loaders now return independent `{days,cards,reviews}` snapshots.
Timeline copy/export/empty states/sidebar use the primary displayed range; the
weekly footer only uses its separate range. Daily and Weekly metrics/exports
receive their own snapshots. The unused shared journal globals are removed. No
API/schema/capture/AI consent/retention changes or additional requests.

Final built-image browser verification passed both delayed response orders:
empty day keeps its explanation, Copy reports no activity without writing, and
one-day export has zero out-of-day reviews. A populated day copied exactly the
matching API's9cards and exported its19reviews. Week exported7days/13cards with
matching27reviews; Daily exported1day with matching reviews; Weekly exported7days.
Rapid navigation to Support while delayed requests finished remained on Support.
390px empty state has no horizontal document overflow. Real download-confirmation
buttons were used; captured synthetic Blobs were inspected for range equality.
No owner journal was used.

The CI timeline script now exercises independent ranges in both completion orders
with explicit response gates and stale-render rejection. Rustfmt/clippy-Dwarnings,
20unit/31integration, audit1509/185, web regression and final Docker smoke pass.
Android production unchanged from #34's validated build; no APK republish.

- [Empty day beside independent weekly footer](screenshots/web-independent-day-empty.png)
- [390px empty day](screenshots/web-independent-day-mobile.png)

## Recoverable thumbnail replay (#37)

Old built image reproduced delayed replay results opening a modal after navigation
to Support. Official Dayflow `TimelineReviewMediaViews.swift:6–58` at SHA2c79e161
distinguishes ready media from preview/fallback content. These are source findings;
the supplied actual Timeline screenshots do not establish replay interaction and
Linux cannot run the macOS application. PocketLog retains bounded static thumbnail
review, not desktop video playback.

Replay now opens immediately with the selected date and a list-loading state.
List failures have a retry; failed image requests show an explanation plus retry
image/reload list actions. Loaded media is bounded to the viewport, with controls
above it and wrapped metadata. Responses belong to the originating render, modal
and load attempt. Closing/navigating prevents late display. Previous/Next remain
disabled at boundaries; explicit deletion names the confirmed timestamp/app, locks
navigation while pending and removes only the captured ID. Retry/boundary/delete
focus stays within the dialog. No new API, image retention, capture cadence, AI
consent, automatic playback or polling.

Root created two replay-consented observations using the existing synthetic capture
fixture JPEG (read-only Kotlin sample, no account/network/private journal). A third
image had analysis-only consent; real worker validation excluded it from replay.
Only the isolated fixture archive was reset for this test. No production content.

Final built-image shared-browser checks: immediate loading/date, close+Support
while list delayed700ms (no late modal); simulated network rejection and real
list retry; actual authenticated image loads; first/last control disabled state;
390px no horizontal document overflow; image request redirected to a nonexistent
synthetic ID yielded a real404 and visible recovery, then restoring the original
image URL + actual Retry loaded successfully. Retry and boundary actions retained
focus. Cancel deletion preserved both images. A delayed real DELETE locked all
controls, removed only the confirmed ID (GET404), retained the other, and deleting
the final image produced the empty state with hidden controls and focused status.
The prototype first exposed the shared button helper undoing boundary disabling;
replay now owns these controls' busy/boundary state and final-build checks passed.

Rustfmt/clippy-Dwarnings,20unit/31integration tests,cargo audit1509/185, web
regression and final Docker smoke pass. Android source unchanged from #34's
validated37unit/build/lint/connected checks; APK unchanged. Screen reader and
physical-device behavior remain unverified. Parity matrix updated to reflect
compact native week layout and the removed manual mood/energy UI.

- [Phone replay, final-item boundary](screenshots/web-replay-mobile.png)
- [Recoverable image failure](screenshots/web-replay-image-error.png)
- [Desktop synthetic thumbnail](screenshots/web-replay-desktop.png)

## Native replay recovery and media ownership (#38)

Astra's bounded read-only review found that resource404 used generic "update the
server" guidance and left a stale thumbnail row, while successful decoded bitmaps
were dropped without disposal after Activity destruction. Displayed dialogs also
lacked explicit Activity ownership. These were source findings; root then executed
the synthetic acceptance below. Dayflow's media-ready/fallback source remains the
reference described for #37, not an executed macOS/Android parity claim.

An unavailable native thumbnail now refreshes its list and explains expiry/deletion.
Replay dialogs are explicitly owned and dismissed on Activity destruction. Their
bitmap is released on dismissal and display failure; task results may provide a
disposal callback for successful results delivered after finishing/destruction.
Only replay opts into this callback. Image accessibility text now includes the
timestamp. No image disk cache, capture cadence, credentials, consent or server
API/retention changes.

The emulator-only ownership harness calls the actual production media presentation
method with a generated bitmap labelled synthetic/no personal data, checks secure
window flags and release after dismissal, then recreates the Activity while open
and verifies dismissal/release. A gated task returns a bitmap after finish; the
production task delivery path disposes it and never invokes its UI callback. This
is deterministic callback ownership verification, not a delayed real-network
decode or garbage-collector/heap measurement claim.

The separate connected harness uses real trusted HTTPS and two worker-validated
synthetic JPEGs. After loading the list it deletes one through a second API client,
taps the stale row, verifies accurate feedback/no upgrade instruction and exactly
one remaining row, then opens the surviving real image in a secure dialog and
deletes it. Its displayed bitmap is recycled and the empty state is shown. No
capture consent is enabled. Normal and2×font runs of both harnesses pass; their
View snapshots were inspected. FLAG_SECURE stays enabled throughout; these are
View captures rather than compositor/keyboard or TalkBack evidence.

Android37unit tests,assembleDebug,assembleDebugAndroidTest,lintDebug and full
connected eight-page/HTTPS/offline queue/cache/brief-consent regression pass.
Rustfmt/clippy-Dwarnings20unit/31integration,audit1509/185,web regression and
Docker smoke of the unchanged server image pass. Version14/0.4.9-dev retains the
existing signing certificate. Physical device/TalkBack/battery remain unverified.

- [Secure native viewer](screenshots/native-replay-viewer.png)
- [2×text viewer](screenshots/native-replay-viewer-large.png)
- [Unavailable image recovery](screenshots/native-replay-unavailable.png)
- [2×text recovery](screenshots/native-replay-unavailable-large.png)
- [Empty archive](screenshots/native-replay-empty.png)

## Draft classification preview (#39)

Web and native category editors now offer an explicit unsaved rule trial. The
private `POST /v1/workspace/preview` validates the proposed workspace with the
same structural validator used by Save and evaluates the production matcher.
It requires no database or provider access and does not store samples or change
journal cards. Normal authentication metadata still applies. Exact app matching
remains case-sensitive; title substrings ignore case; the first enabled AND rule
wins. Manually edited activities keep their category.

Official Dayflow `DayCategorySelectionEditor.swift` at source2c79e161 informed
the shared category editing reference. The supplied actual timeline screenshots
inform the surrounding hierarchy. This trial tool is a PocketLog extension,
not a claim that Dayflow ships this exact UI; macOS was not executed here.

Built-image browser checks used only the disposable synthetic fixture: disabled
first rule, case-insensitive title match, exact app match, uppercase app fallback,
empty app validity, and unsaved rule reordering. Settings reads remained unchanged.
Editing a sample invalidated the displayed result; a held response could not
replace newer input or populate a reopened modal. Injected offline and old-server
404 responses showed useful guidance and a successful retry. The top shortcut
focuses the sample field. At1440px and390px, the form/result are readable with no
document or modal horizontal overflow. These are Chromium checks, not screen
reader or mobile Safari verification.

Native connected normal and2×font checks use the real editor and trusted HTTPS
fixture endpoint, verifying matching, priority, case, invalid input, draft return,
and unchanged saved workspace/consent. Inspected View snapshots retain
FLAG_SECURE; they are not compositor, physical-device or TalkBack evidence.
Full connected eight-page/offline queue/cache/brief-consent regression passes.

Required checks: Rustfmt/clippy-Dwarnings,20unit+31existingAPI+6preview integration
tests, cargo audit1509advisories/185crates, web syntax/import/timeline regressions,
Android37unit/assembleDebug/assembleDebugAndroidTest/lintDebug, and final Docker
smoke. Audit reports its existing local crates.io-index warning. Preview API tests
cover authentication/scope, strict bounds, production matching parity, unchanged
table snapshots including expired rows, and operation without database tables.

- [Desktop draft result](screenshots/web-rule-preview-desktop.png)
- [Phone web result](screenshots/web-rule-preview-mobile.png)
- [Native result](screenshots/native-rule-preview.png)
- [Native2×text result](screenshots/native-rule-preview-large.png)

## Capture consent versus eligible apps (#40)

Astra's read-only review identified a misleading native state: a nonempty allowlist
could consist entirely of excluded packages while Settings/Support still presented
screen context as enabled. The capture service correctly rejected these events
before beginning diagnostics, leaving any past success unchanged.

Settings, Support and capture diagnostics now show actionable zero-eligible
guidance when context consent is on. The count uses the existing production
`contextAllowed` predicate, including custom exclusions, known sensitive packages,
name patterns and PocketLog itself. Support places the warning above the status
card. Positive counts describe package eligibility, not permission or capture
success. Diagnostics and its entry rows explicitly describe historical checks.
The app-list banner and setup/security documents now explain the finite sensitive
app matching coverage and the need to explicitly exclude private apps. No capture
gate, consent, permissions, sampling, queue or API behavior changes.

The dedicated emulator harness uses no credentials or network. It temporarily
sets only synthetic package lists/context consent on an initially consent-off
fixture, tests empty/explicitly excluded/built-in-blocked/own-package lists and
recovery to one eligible package, and restores original lists/consent in finally.
A synthetic in-memory past queued result remains explicitly historical. It opens
the actual recovery action and app-list page. Normal and2×font runs pass, including
an assertion that the recovery action is fully visible; final View captures were
inspected. The first screenshots exposed the Support warning below its long card;
it was moved above the card and both final runs repeated. FLAG_SECURE remains on.
These checks do not exercise OS capture, compositor screenshots or TalkBack.

Reference: official `ScreenRecordingPermissionView.swift` and privacy settings
view/model at2c79e161 separate permissions and blocked-app state; supplied actual
Dayflow screenshots inform overall shell hierarchy. Linux did not execute macOS.
Required Android37unit/build/lint and full connected eight-page/HTTPS/offline
queue/cache/brief-consent regression checks pass; unchanged server/web dependencies
retain #39's verified fmt/clippy/57tests/audit/web/Docker checks and successful CI.

- [Actionable capture warning](screenshots/native-capture-no-eligible.png)
- [2×text warning and visible action](screenshots/native-capture-no-eligible-large.png)
- [Accurate privacy guidance at2×text](screenshots/native-capture-privacy-large.png)

## First-run copy after mood-entry removal (#41)

The optional-AI onboarding step no longer advertises the removed manual mood
feature. It names timeline, activity classification, focus statistics and optional
reflection instead. Legacy-record export/deletion and AI-exclusion explanations
remain accurate and retained. This follows the owner's feature correction; it
adds no Dayflow parity claim or collection/provider behavior.

On the final built image, the disposable workspace was temporarily reset to
onboarding0. All four real steps were traversed. The fourth step was inspected at
1280px and390px with no horizontal overflow, then completed through its real
button; shared onboarding1, goals and rules were restored/preserved. No external
provider call or phone capture was made. Web syntax/import/timeline checks and
Docker smoke pass; Rust/native source and dependencies are unchanged from #39/#40.

- [Desktop final step](screenshots/web-onboarding-current-desktop.png)
- [Phone final step](screenshots/web-onboarding-current-mobile.png)

## Approved provider for connection tests (#42)

Astra's source review found that the fixed connection test loaded the latest
saved provider without the confirmed identity. Another client could change A to B
while A's confirmation remained visible, causing an unintended synthetic request
and possible charge to B. This did not leak journals or forward A's key to B.
Native confirmation also omitted the saved destination/model.

The API now requires a strict64-hex `provider_id`, compares it to the same loaded
Provider used for the fixed test, and rejects stale/disabled/unconfigured identities
before networking. Existing current-provider checks, limits and no-journal payload
remain. Clients capture saved settings for confirmation/request, explain that
unsaved edits are excluded, and offer explicit refresh/reconfirmation after409
without automatically testing a new provider. Native dialogs retain FLAG_SECURE.
Both clients require `probe_provider_binding` capability; old bodyless clients
receive400 and must update. API compatibility is documented.

Bounded Rust mock tests verify missing/malformed/unknown fields/authentication,
zero calls after stale or disabled identity, exactly one accepted synthetic call
using keyB, and absence of keyA/owner token/private card content. Native OpenAI,
Anthropic and Gemini transport tests use confirmed IDs. Requiredfmt/clippy-Dwarnings,
20unit+32API+6preview tests and audit1509advisories/185dependencies pass (existing
local crates.io-index warning). Web syntax/import/timeline checks and final image
Docker smoke pass.

Actual Chromium tests on the final image show savedA despite unsavedB fields,
Cancel retains the draft, A-to-B change rejects the old confirmation with no mock
call, and explicit reload updates both editor/background summary. Reconfirmation
succeeds with exactly one fixed test. Missing capability was injected only into
the disposable GET response and blocked confirmation/networking.390px consent and
1440px recovery were inspected with no horizontal overflow.

Real native HTTPS tests at normal/2×font exercise the same saved-versus-unsaved,
cancel, stale409, keep-editing, reload and fresh-confirmation path. Captures of the
secure dialog Views were inspected; they are not compositor/TalkBack evidence.
A production-form render with a synthetic missing-capability response verifies
that old-server testing is blocked. The initial test harness threw while polling
for an absent dialog on the main thread; that harness error was fixed and the
disposable emulator data cleared before successful reruns. No product crash claim.
Android37unit/assembleDebug/assembleDebugAndroidTest/lintDebug and full connected
eight-page/HTTPS/offline queue/cache/brief-consent regression pass. The synthetic
provider configuration was restored through the API before full regression.

Dayflow `TestConnectionView.swift`/provider helper source at2c79e161 informs the
selected-provider reference; macOS was not executed and its credential URL/fallback
behavior was not copied. Physical-device, screen-reader and battery limits remain.

- [Phone web confirmation](screenshots/web-probe-consent.png)
- [Desktop stale-provider recovery](screenshots/web-probe-changed.png)
- [Native saved-provider confirmation](screenshots/native-probe-consent.png)
- [Native2×text confirmation](screenshots/native-probe-consent-large.png)
- [Native2×text stale-provider recovery](screenshots/native-probe-changed-large.png)


## Activity-edit draft preservation (#43)

Native activity editing now checks a nonblank title, Unicode-scalar limits of
200/1000 and NUL rejection before queueing. It displays live counts and retains
all text instead of silently truncating. Choice labels/IDs are captured together.
Busy and real enqueue failures keep the secure editor open with inline feedback;
fields/cancel are locked during persistence and it dismisses only on success.
The summary field has a bounded height. Feedback scrolls after layout; the first
2× capture exposed clipping, fixed before final evidence and verified with full
visible-bounds assertions at both font scales.

The actual emulator editor at normal/2× font rejects 201-character titles,
whitespace-only titles and 1001-character summaries without adding a queue item.
A busy-state check retains both fields. Missing credentials force the production
enqueue failure path; drafts remain and Retry persists exactly 200 emoji in the
title and 1000 in the summary through the real Keystore/encrypted queue without
UTF-16 truncation. Synthetic credentials target loopback port 1 and future worker
backoff prevents networking; original backoff and empty credential/queue state
are restored. Capture consent stays off. No claim about rotation persistence,
physical gestures or TalkBack. The screenshot remains blocked at OS level; these
are secure View bitmap captures.

Android37unit/assembleDebug/assembleDebugAndroidTest/lintDebug, full connected
HTTPS eight-page/offline queue/cache/brief-consent regression, Rust fmt/clippy
warnings-denied/20unit32API6preview and audit pass. Web import/timeline regressions
also pass; the server image and API contract are unchanged by this native fix.
Dayflow's reference screenshot and Swift DayCategorySelectionEditor at2c79e161
inform correction-in-context and explicit completion; this does not claim a
matching macOS text editor or full feature parity.

- [Title validation](screenshots/native-card-title-limit.png)
- [Persistence failure retains draft](screenshots/native-card-save-failure.png)
- [2× font complete recovery feedback](screenshots/native-card-save-failure-large.png)

## Keyboard focus survives confirmation and shell updates (#44)

Fable5.2's read-only synthetic review found that async buttons disable their
opener during native-dialog restoration, and unkeyed controls disappear on a
shell rebuild. Root reproduced export cancellation and a real no-op goals save
on the original built image: both landed on BODY. The fix restores surviving
async openers only when focus remains on BODY, records keyed modal return targets
for asynchronous device/schedule loads, and restores them synchronously before a
Save handler rebuilds the shell as well as after native close/Escape. Stable
Settings/Support/summary keys and explicit week-to-day/filter-reset targets cover
the affected re-renders. Existing intentional focus is respected.

Additional actual checks exposed async device/schedule cancellation losing focus
and, at390px, a correctly focused goals button below the viewport after a save
(top1043px, viewport844px). These were fixed before final acceptance. Restored
controls now scroll into view with phone bottom-bar/safe-area clearance.

Final rebuilt-image browser acceptance at1280×800 and390×844 verifies focus
identity and fully visible bounds for export/pause cancellation, week→day,
empty-category reset, actual no-op goals/category saves, async schedule/device
close and Support connection refresh. Phone setup device/AI close also pass.
Desktop provider confirmation was dismissed with a real Escape key; real
Tab/Shift-Tab remain in the provider dialog with a visible2px focus ring. Most
other actions use scripted focus/click; this is not a full keyboard-only or
screen-reader audit. An intentional date-field focus claim after cancellation is
not overwritten. No horizontal overflow, zero model-test calls, no schedule or
pause changes, and workspace content identical apart from normal revisions.

The two final screenshots were inspected. Web syntax/import/timeline regressions
and final Docker smoke pass. Native649a840 and Rust checks from the same wave
remain valid: no native, API, collection or consent change in this web fix.
Reduced-motion handling was reviewed in source only; no media emulation claim.
Dayflow's actual supplied screenshot and Swift TimelineFeedbackModal's explicit
editor focus at2c79e161 inform retaining context across dialogs; this is browser
accessibility work, not a claim about matching macOS focus behavior.

- [Provider test focus after Escape](screenshots/web-focus-provider-cancel.png)
- [Phone category-save focus above bottom navigation](screenshots/web-focus-phone-category-save.png)


## Pending activity corrections remain visible (#45)

Native timeline reads now overlay pending encrypted card edits on a copy of the
returned cards. Existing IDs only: no missing/deleted/truncated activity is
invented, and intervals/order/count/pending-context remain unchanged. A single
bounded4096-entry read supplies card/reflection overlays with existing destination,
expiry and quarantine filtering; filename order matches the uploader. Strict
edit fields, title/summary Unicode bounds, category syntax and NUL checks apply.
Custom membership can have changed remotely, so every overlaid card explicitly
remains pending. Source is user, with a separate pending marker and page banner;
Timeline/List/Daily/Week totals use the local category. Encrypted server snapshots
remain untouched. Server overview/AI evidence still uses uploaded values, and an
offline snapshot cannot prove a later remote deletion.

Four focused tests bring Android to41: immutable snapshots/intervals, no card
resurrection or overview overlay, latest-valid filename order/emoji bounds, and
full retained queue destination/rejection/expiry/acknowledgement isolation beyond
the256-item upload read. Astra's bounded read-only contract review informed these
constraints. Dayflow's supplied timeline/category reference and DayCategorySelectionEditor
at2c79e161 inform correction-in-context; this is an Android sync behavior improvement.

Actual secure emulator tests at normal/2× font enable airplane mode and disable Wi-Fi,
use the real editor to save a new title/Rest category, and verify immediate offline
Timeline/List/Daily data plus intact original snapshot. Restoring an unmetered
network and syncing preserves the correction on the server, removes pending flags
and removes the banner on refresh. Capture consent remains off. An initial harness
checked acknowledgement before unmetered connectivity was ready; its wait was
fixed. Initial screenshot selection matched an earlier same-title fixture card;
unique titles and a whole-row pending-provenance/visible-bounds assertion now
prevent that evidence mistake. Final screenshots were inspected.

Android41unit/assembleDebug/assembleDebugAndroidTest/lintDebug, full connected
HTTPS/eight-page/offline reflection-cache regression, and the prior activity-editor
validation/failure/Unicode encryption regression pass. Rust58/fmt/clippy/audit,
web regressions and Docker checks from this wave remain valid; server code/image
is unchanged by this native fix. Physical-device/TalkBack/battery not claimed.

- [Local correction awaiting upload](screenshots/native-pending-card-list.png)
- [2× text pending provenance and complete card](screenshots/native-pending-card-list-large.png)

## Short native cards remain distinct (#46)

The native day canvas now reserves each card's rendered vertical size when
assigning lanes. Adjacent short activities can share the same few pixels of
actual time without covering each other's minimum-height rectangles. Minimum
height grows with text size; end-of-day rectangles stay inside the canvas and
dense lane gaps shrink to preserve positive width. This only changes display
geometry: original intervals, order, callback indices and API values are intact.
Narrow cards keep a title/ellipsis cue when it fits; the List view provides the
complete text and accessible actions for short/dense clusters.

Actual secure Android View tests at normal/2× font check 320/360/800dp measured
widths, adjacent one-minute cards, a longer overlapping interval, a final-minute
card, an out-of-window card and100 adjacent one-second intervals. No pairwise
rectangle intersections, positive in-canvas bounds, all six original click targets,
movement cancellation and immutable source items pass. The inspected captures
are cropped native View bitmaps around08:00, not full device/compositor or
physical-tablet screenshots. Initial2× inspection found blank narrow cards:
adaptive padding plus an explicit ellipsis for Android's empty ellipsize result
fixed it; pixel-ink checks now guard all four narrow fixture cards.

The supplied private Dayflow timeline and official CanvasTimelineDataView.swift
at2c79e161 (`TimelineActivityLoader.resolveDisplaySegments`) informed separating
visual overlap resolution from stored activity data. PocketLog reserves rendered
lanes rather than copying Dayflow's segment trimming. Android41unit/build/lint,
normal/2× instrumentation and full eight-page HTTPS/offline regression pass.
Rust fmt/clippy-Dwarnings/58tests and audit1509advisories/185dependencies pass
(audit retains the local crates-index warning); web timeline/import regressions
pass. No server code/image changed, so no deployment is needed for this fix.
Physical-device, TalkBack traversal and full-day battery remain unverified.

- [Short cards at normal font](screenshots/native-short-cards.png)
- [Short cards at2× font](screenshots/native-short-cards-large.png)

## Future-capture AI consent follows remote configuration (#47)

A phone now checks an existing future-capture grant against current enabled AI
configuration during the existing sync cadence and when opening capture/AI
settings. Confirmed identity changes or disablement invalidate only that future
AI grant and explain how to renew it. Failed/offline or incomplete reads show
unverified readiness and retain only the previously approved identity. A current
identity is the only green state; a paused local context recorder shows a saved
grant rather than claiming active capture. No automatic grant, new sampling,
provider rebinding or queue rewrite is introduced. Already sent requests cannot
be recalled. The worker's independent identity check remains authoritative.

Astra's read-only source review identified the missing remote refresh. Dayflow's
FlowView.swift at2c79e161 observes provider-routing changes to recompute readiness;
this informs reactive state, not copying its hosted Flow integration.

Three policy tests bring Android to44unit tests. Real secure synthetic HTTPS
emulator tests at normal/2× font rotate the server configuration through a second
client, reconcile it via native sync, inspect the recovery state, cancel renewal,
and explicitly bind a new grant to the new identity. Unchanged identity does not
rewrite the capture revision. A real encrypted queued old-provider payload remains
byte-for-byte unchanged through reconciliation; the intentionally incomplete test
payload is cleared before sync and never uploaded. Read failure, actual airplane
mode/Wi-Fi-off status and confirmed disabled configuration are covered. All test
capture consents are cleared afterward; no capture or model-test endpoint is used.
The synthetic provider model is restored after each run.

The first harness cleanup raced DNS after network restoration; it now waits for a
validated unmetered network. Initial2× captures showed recovery text squeezed beside
a large badge; final full-width guidance below the action is substantially easier
to read. Final captures were inspected and the complete consent block must fit in
the visible content area. These are Android View/dialog snapshots with FLAG_SECURE
retained, not compositor or physical-device screenshots.

Android44unit/build/lint and final normal/2× HTTPS checks pass. Full eight-page
HTTPS/offline reflection/cache/brief-consent regression also passes. Required
Rust58/fmt/clippy-Dwarnings/audit1509/185 and web regressions passed this same wave;
server sources/image remain unchanged. Physical capture/TalkBack/battery and full
Dayflow parity remain unverified.

- [Remote provider change recovery](screenshots/native-capture-ai-renewal.png)
- [2× recovery guidance](screenshots/native-capture-ai-renewal-large.png)
- [2× offline unverified state with revoke action](screenshots/native-capture-ai-unverified-large.png)

## Local recording survives private-server outages (#48)

Native sync now treats transient collection-control failures as offline for local
UsageStats collection, under the existing consent and last-known pause state.
Server backoff also preserves this local cadence. Neither path uploads before a
successful control read. Status explains that encrypted records remain local.
Confirmed401 still stops and clears capture; confirmed remote pause still clears
queued capture. Permanent control rejection is not treated as an offline capture
permission. No retention, sampling rate or endpoint-auth policy changed.

Astra's read-only audit identified the earlier control GET aborting before the
local scan. Dayflow's FrameStore.swift and StorageManager+Screenshots.swift
at2c79e161 persist capture locally, separate from analysis; this informs local
capture continuity rather than copying its desktop sampling frequency.

Actual secure emulator checks at normal/2× font use a disposable HTTPS failure
proxy:503, dropped transport, future retry deadline, last-known pause,403,401,
and restored forwarding. An aged21-minute encrypted usage checkpoint advances
through actual UsageStats scans without drop-count changes during transient
failures and backoff. Queued data stays destination-bound with zero upload
requests on failed/backoff paths. With last-known pause the checkpoint stays
unchanged. Restoring the endpoint drains the bounded queue and the unique
synthetic activity is read back from the API. Successful server pause and401
still clear captured records and stop as specified. Test permission/consent is
restored/cleared. Full eight-page HTTPS/offline reflection/cache/brief regression
passes. No full-day outage/battery or physical-device claim.

Reproduction helper: `scripts/fixture-control-outage.py` binds loopback18754 and
forwards only to the separate synthetic API on18751 using its public dummy owner
key. Temporarily map HTTPS18448 to18754 and the existing fixture18447 to18751;
run instrumentation with `synthetic=yes connected=yes controlFailureOnly=yes`
and the18447 fixture endpoint. Stop the helper and remove both temporary mappings
when done. No such test routes exist in the production Rust service.

Android44unit/build/instrumentationbuild/lint pass. Final normal/2× captures were
inspected, with full-row visible-bounds assertions. Required Rust58/fmt/clippy/
audit1509/185 and web checks passed this same wave; server/image unchanged.

- [Private server unavailable](screenshots/native-server-outage.png)
- [2× text recovery status](screenshots/native-server-outage-large.png)

## Classification saves preserve freshly saved native goals (#49)

The native shared-settings screen now replaces its local workspace snapshot with
the complete successful goal-save response. Previously it changed only revision;
opening the category editor afterward cloned old goal values under the new
revision, and a classification save silently reverted those goals.

Real synthetic HTTPS emulator tests at normal/2× font use the visible goal form,
save two new targets, open the classification editor, rename a category and save.
API readback and reloaded native fields retain both new targets and the category
change. Original synthetic workspace is restored after each run. Inspected secure
View snapshots show the saved goals and renamed category; no real journals.
The supplied Dayflow targets/category reference and separate DayGoalPlan persistence
in StorageManager+DayGoals.swift at2c79e161 inform maintaining independent intent.
Android44unit/build/lint and full eight-page HTTPS/offline regression pass, as do
Rust58/fmt/clippy-Dwarnings/audit1509/185 and web regressions. Server unchanged;
physical-device/TalkBack/battery validation remains separate.

- [Goals retained after category save](screenshots/native-goals-after-classification.png)
- [2× text goals and category](screenshots/native-goals-after-classification-large.png)

## Web classification draft recovery (#50)

Built embedded web assets, synthetic loopback fixture, 1280×800 and390×844.
Old image reproduced repeated409 plus refresh advice. New dialog retains category
and rule drafts, distinguishes goals-only versus classification changes, and
requires explicit retry/replacement. Actual second-client goal update, draft edit
after metadata read, classification/rule update, replacement cancel and confirm,
and another remote update during confirmation all pass API readback. No automatic
write follows a conflict. Used-category409 was exercised with a newly uploaded
synthetic activity: restoring the removed category retains other edits and saves.
Simulated fetch rejection on metadata refresh preserves the form and retry works.
Held refresh and held successful-save responses cannot alter/dismiss a newer modal.
Focused recovery heading and all actions fit at390px; screenshot inspected below.
The final embedded image passed retry/readback and Docker private smoke. Node
policy tests run in existing web CI. Same-wave required Rust58/fmt/clippy/audit and
Android44unit/build/lint/full HTTPS/offline regression passed; native unchanged.
Official Dayflow category/goal separation at2c79e161 plus supplied private screenshot
informs this editor; conflict recovery is PocketLog-specific. CSSzoom200% exposed
pre-existing category-row/modal overflow, tracked separately in #51; do not treat
this as a pass for browser zoom, screen readers, or full Dayflow parity.

- [390px classification recovery](screenshots/web-classification-conflict-mobile.png)

## Scaled classification editor and dialogs (#51)

Final embedded Docker image, synthetic browser fixture. At390×844, normal and
CSSzoom2, category roles stay inside the modal and can receive focus fully inside
the viewport. Category controls stack the role below colour/name at narrow widths;
the modal height uses its containing viewport percentage rather than an unscaled
vh limit. All modal edges remain visible and internal horizontal overflow is zero.
Actual goals-conflict recovery at2× retains its retry action; focusing it scrolls
it fully into view. Goals, provider and confirmation dialogs also pass bounds and
horizontal-overflow checks. At1280×800 normal/2×, classification dialog bounds pass
and normal desktop rows retain three columns. Synthetic workspace restored; no
provider test or inference was called. Screenshots below were inspected. CSS zoom
is not native browser zoom or a screen-reader test. Node regressions and final
Docker private smoke pass; unchanged Rust/native checks are recorded in #50 above.

- [Scaled category role](screenshots/web-classification-scaled-role.png)
- [Scaled conflict retry](screenshots/web-classification-scaled-recovery.png)

## Native classification draft recovery (#52)

Old0.4.18 APK reproduced repeated409 after another client updates goals; server
classification remains unchanged, draft has no recovery action. New0.4.19 actual
HTTPS emulator/View tests pass at normal and2× system font scale: add-category
recursive editor, rule-preview return, goals-only conflict, return to edit with
original draft, explicit retry preserving new category and remote goals, remote
category change, replacement cancel, another remote update during confirmation,
guarded refusal/reload and explicit successful replacement. Real synthetic activity
makes category removal return used409; restore retains other edits and saves.
Actual airplane/WiFi-off metadata refresh fails; returning to edit retains draft,
reconnect and retry succeed. Synthetic workspace restored after each run, capture
consent off. Four policy unit tests include independent snapshots, current unrelated
fields, category/rule changes, revision guard and null/key-order normalization.
48native unit tests, assembleDebug, instrumentation build, lint and full eight-page
HTTPS/offline regression pass. Rust58/fmt/clippy-Dwarnings/audit1509/185 and web
regressions pass. Audit retains the local crates.io-index update warning; advisory
scan succeeds. Secure View and secure-dialog captures below were inspected; these
are not compositor, physical-device, gesture or TalkBack evidence. Draft recovery
is scoped to the current editing flow, not process-death persistence.
Official Dayflow target/category separation and DayCategorySelectionEditor.swift
at2c79e161 inform explicit category intent; multi-client recovery is PocketLog-specific.

- [Retained draft and current goals](screenshots/native-classification-conflict.png)
- [2× retry action](screenshots/native-classification-conflict-large.png)
- [2× explicit replacement confirmation](screenshots/native-classification-replace-large.png)

## Native retained goal drafts (#53)

Old0.4.19 APK reproduced repeated goal409 after a second client renamed a category;
entered minutes remain in the form but cannot recover without reloading. Sol6.1
implementation reviewed and exercised against the synthetic HTTPS fixture at
normal/2× system font: preserve entered focus/budget, return to edit and retry,
retain remote classifications on successful goal save, remote-goal cancel/confirm,
remote classification update during confirmation guarded by revision, and actual
airplane/WiFi-off refresh failure followed by return/edit/reconnect/save. API
readback and original workspace restoration pass after each run. Policy tests
also cover remote rules/other fields, independent nested snapshots, either goal
changing and valid request bounds. Drafts are scoped to the current editing flow.
52unit tests, assembleDebug, instrumentation build and lint pass. Final full
8-page HTTPS/offline regression plus goal-save→classification-save regression pass.
Same-wave Rust58/fmt/clippy/audit1509/185 and web regressions pass; server unchanged.
Private backup restore, prior-row preservation and production assets/auth checks pass.
The actual supplied Dayflow target/category hierarchy and DayGoalPlan persistence
at2c79e161 inform preserving separate edit intent. Captures below are inspected
secure View/dialog renders, not compositor/physical-device/TalkBack evidence.

- [Retained goals and explicit retry](screenshots/native-goal-conflict.png)
- [2× goal retry](screenshots/native-goal-conflict-large.png)
- [2× goal replacement confirmation](screenshots/native-goal-replace-large.png)

## Native readable local app names (#54)

Old0.4.20 APK reproduced package identifiers in usage-only list cards. Final
0.4.21 normal/2× system-font checks exercise real synthetic HTTPS activities:
installed Settings label in list/day card models and overview; unknown packages
retain their identifier, user titles remain unchanged. The editor shows local
name plus original package while its editable title stays canonical. Loaded JSON
and API readback remain unchanged; actual airplane/WiFi-off cached cards retain
labels. Only packages present in the viewed journal are resolved locally, off the
UI thread, with 256 lookup/cache bounds; no enumeration, upload or persistence.
Android package visibility can prevent resolution; unresolved apps fall back.
This changes native presentation, not server/API/export titles or web labels.

Four policy tests cover substitution, no JSON mutation, failures, dedup/work/cache
bounds, normalization and surrogate-safe length. 56 native unit tests, debug APK,
instrumentation build and lint pass; exact Unicode card edit/queue and full
eight-page HTTPS/offline regressions pass. Same-wave unchanged Rust58/fmt/clippy
with warnings denied/audit1509/185 and web regressions pass. Audit retains the
local crates.io-index update warning; advisory scan succeeds. Fresh private
backup restore, prior-row preservation and production HTTPS assets/auth pass.
Official ActivityCard.swift title hierarchy at2c79e161 and the supplied actual
Dayflow screenshots inform readable cards; local naming is not semantic AI
summary parity. Inspected synthetic secure View/dialog renders below are not
compositor, physical-device or TalkBack evidence.

- [Local identity and canonical editable title](screenshots/native-local-app-identity.png)
- [2× readable usage card with unknown-package fallback](screenshots/native-local-app-list-large.png)

## Native deliberate thumbnail deletion (#55)

Old0.4.21 actual HTTPS replay check reproduced immediate deletion on a single
viewer action. The final viewer first opens a secure confirmation showing app,
time and exact deletion scope. Opening/cancelling preserves the same viewer and
bitmap and leaves the API image list unchanged; keyboard-mode cancellation
returns focus to the delete action. Confirmation removes only that thumbnail;
API readback, empty list and bitmap disposal pass at normal/2× system font.
The lifecycle harness opens both dialogs, recreates the Activity and confirms
both windows close and media is recycled. Existing dismissal and undelivered
bitmap disposal checks also pass. Synthetic images were validated by the real
worker; analysis-only images remain excluded. Capture/AI consent stays off in
the phone; no capture cadence, retention, server API or permissions changed.

Initial harness selection read the underlying dialog instead of the topmost one;
that selector was corrected. The focus test explicitly enters keyboard mode
before activation; touch mode alone does not establish keyboard focus. This is
scripted View focus evidence, not physical-keyboard or TalkBack verification.
56 native unit tests, assembleDebug, instrumentation build, lint and full
eight-page HTTPS/offline regression pass. The unchanged Rust/web required checks
passed in this wave; server remains9928655.
Fresh private backup/restore, prior-row preservation and production HTTPS
assets/private authentication pass. Dayflow TimelineRateSummaryView.swift
(at2c79e161) uses a confirming state for destructive activity actions. That is
a source reference; supplied actual screenshots do not establish replay deletion
interaction. The inspected synthetic captures are secure View/dialog renders,
not compositor, physical-device or macOS runtime evidence.

- [Deletion identity and scope](screenshots/native-replay-delete-confirm.png)
- [2× confirmation and actions](screenshots/native-replay-delete-confirm-large.png)

## Native transparent weekly response limits (#56)

Old0.4.22 actual HTTPS fixture reproduction submitted 1,001 idempotent synthetic
activities on the prior day. The real bounded timeline response returned1,000
cards and truncated=true; native Weekly displayed totals without any warning.
Final normal/2× font checks verify one affected day, a warning before the totals,
a loaded-records label and partial-data text in that day's row. Actual airplane/
WiFi-off cached week retains those distinctions; switching to an ordinary
complete earlier week removes them. All requested warning/row text fits its
visible rectangle after scrolling. At2× the duration value wraps, without loss
of its units. Default touch mode is established for these phone captures.

56 unit tests, debug APK, instrumentation build, lint and full eight-page
HTTPS/offline regression pass. The navigation regression waits for the loaded
week grid rather than a totals label that intentionally changes for partial data.
Same-wave unchanged Rust58/fmt/clippy with warnings denied/audit1509/185 and web regressions pass.
Fresh private backup restore, prior-row preservation and HTTPS assets/private
authentication checks pass; no server deployment/API/quota change. Synthetic
fixture activity remains in the isolated instance only, with existing retention.
The supplied actual Dayflow screenshot and official WeekTimelineGridView.swift
hierarchy at2c79e161 inform clear scope of factual summaries; neither establishes
Dayflow's response-limit behavior. These inspected synthetic secure View renders
are not compositor, physical-device or TalkBack evidence. Initial extended test
waited for the optional category chart on an empty week; it now waits for the
always-present week grid. No product failure was inferred from that test error.

- [Partial-week warning before totals](screenshots/native-week-partial-warning.png)
- [2× warning and loaded totals](screenshots/native-week-partial-warning-large.png)
- [2× affected-day detail](screenshots/native-week-partial-day-large.png)

## Native export snapshot ownership and recovery (#57)

Old0.4.23 lifecycle harness reproduced a pending export snapshot being wiped on
actual Activity recreation, with no bytes in the new instance. Final normal/2×
system-font harness verifies transfer of the same exact Unicode byte snapshot,
then invokes the production result callback and ContentResolver file-URI writer:
output bytes match, and the consumed buffer is zeroed. Cancellation, busy-result
rejection, reset and final Activity destruction also wipe pending bytes. A real
write to a missing parent directory fails with export-specific retry feedback;
a successful result with no retained snapshot writes nothing and explains retry.
No journal bytes enter saved-state Bundles or new disk caches. Content lost on
process restart is intentionally not reconstructed from changed journal data.

This is deterministic lifecycle/callback/file-output evidence using injected
synthetic pending state, not interaction with the real document picker or an
actual OS process kill. The unconnected emulator displays recovery feedback on
its setup screen in the captures; normal exports originate on Timeline. Initial
destruction assertion ran before onDestroy completed; it now waits for actual
destruction. One2× command had a runner-name typo before launch, corrected before
the successful run. 56 unit tests, assembleDebug, instrumentation build, lint and
full eight-page trusted-HTTPS/offline regression pass. Same-wave unchanged Rust
fmt/clippy-Dwarnings/tests/audit and web checks pass. Fresh private backup restore,
prior-row preservation and production HTTPS assets/auth pass; server unchanged.
Official SettingsDataTabView.swift at2c79e161 provides deliberate export range/
actions; this Android ownership fix is not a macOS lifecycle/parity claim.
The inspected captures are synthetic secure View renders, not compositor,
physical-device or TalkBack evidence.

- [Lost snapshot retry guidance](screenshots/native-export-lost-state.png)
- [2× lost snapshot guidance](screenshots/native-export-lost-state-large.png)
- [2× failed write guidance](screenshots/native-export-write-failure-large.png)


## Week entry anchor (#58)

The rebuilt synthetic fixture now opens the selected week column fully in view
and scrolls to its first matching activity with leading context. At1280×800
selected Saturday is fully visible (scrollLeft245, scrollTop464); at390×844
it is fully visible (643,464), with the dense synthetic activity band below the
sticky date header. No document overflow. Switching to Sunday keeps that column
visible; manually changing both scroll offsets stays unchanged while idle.
Scripted DOM focus/click navigation preserves the week control and the disabled
today button falls back to the date input. Cancelling a mobile card dialog
returns focus to the visible originating card. These are Chromium scripted-focus
checks, not real Tab/TalkBack or physical-device evidence.

Official WeekTimelineGridView.swift at2c79e161 calls scrollToRelevantHour and
prefers selected-day content; PocketLog uses actual elapsed day bounds. Empty
past selected days retain04:00 and today without matching content uses now.
The separate missing hour-axis finding remains #59.
Node syntax/timeline/agent-import checks, Rust fmt/clippy-Dwarnings/58tests/audit
and disposable Docker privacy/API/worker smoke pass. Android unchanged from
#57's passing56unit/build/lint and connected/offline checks.

- [Desktop selected Saturday](screenshots/web-week-anchor-desktop.png)
- [Phone selected Saturday](screenshots/web-week-anchor-phone.png)


## Visible week clocks (#59)

Normal weeks now have one44px sticky hour gutter. Date headers and the clock
share60px headers, keeping all track origins aligned. Selected-column entry
accounts for the gutter. The scroller isolates its stacking context so the gutter
cannot paint over the phone navigation, and scroll padding keeps restored cards
clear of sticky dates/hours. Official WeekTimelineGridView.swift at2c79e161
renders a dedicated timeColumn; no copied artwork or macOS runtime claim.

Final rebuilt-image Chromium synthetic checks at1280×800 and390×844 verify
24clock labels, matching track origins, selected Saturday fully visible, no
document overflow, horizontal gutter stickiness and unobscured phone navigation.
A Sunday card restored after shell reload remains focused and visible below the
header and beyond the gutter (phone top526px, header bottom510px). Captures below
were saved and inspected. The first capture iteration exposed gutter paint over
the bottom bar; final isolation fixes it. Initial automation waited for a grid
while the narrow-screen default was list; explicitly selecting grid fixed the
harness, not product code.

DST weeks use individual day clocks rather than a misleading shared clock over
unequal elapsed-day lengths, and explain this in the UI. Node regressions verify
the branch policy for New York23/25h and Lord Howe23.5h transitions; existing
tick/offset tests retain repeated-hour distinction and04:00 boundaries. The
shared preview has no timezone override, so transition-week browser layout is
not visually verified; these captures use the normal Taipei week. No real Tab,
TalkBack or physical-device claim. Web regressions and final-image Docker smoke
pass. Same-wave unchanged Rust fmt/clippy-Dwarnings/58tests/audit and Android
56unit/build/lint/connected-offline checks remain valid.

- [Desktop clock gutter](screenshots/web-week-axis-desktop.png)
- [Phone clock gutter and navigation](screenshots/web-week-axis-phone.png)


## Dense timeline groups (#60)

The1000one-second synthetic activities exceeded the grid's useful target width:
114cards painted outside a130px week track, and padding forced15px cards over
near-zero lane widths. Groups over4week lanes or8day lanes now show one neutral
count/list action, using the group's true first/last activity times. Ordinary
groups keep individual cards. This is view-only aggregation, not journal merging
or classification, and does not raise query quotas or fill empty time.

Final-image Chromium at1280×800 and390×844 shows one1000-record action wholly
inside its day,24px high, with the short visible label fitting in full; no
document overflow. Activating it produces1000unique original list cards and
focuses the first, retaining selected date/week and learning filter. Day view
also aggregates the dense range; clicking through opens the original editor and
Cancel returns focus to its list card. Captures below were saved and inspected.
Pure regressions verify complete record coverage, true bounds, immutability,
separated dense/ordinary groups and ordinary overlaps. Astra6 independently
reviewed the diff and found no substantive issue (no browser/API actions).

Web syntax/timeline/import regressions and final-image Docker privacy/API/worker
smoke pass. Same-wave unchanged Rust fmt/clippy-Dwarnings/58tests/audit and
Android56unit/build/lint/connected-offline results remain valid. This is a
bounded stress fixture, not a statement about the owner's private data, physical
phone input or TalkBack. Official Dayflow's readable timeline hierarchy is the
reference; dense-group rendering is PocketLog's adaptation, not feature parity.

- [Desktop dense group](screenshots/web-density-desktop.png)
- [Phone dense group](screenshots/web-density-phone.png)


## Brief activity durations (#61)

Positive durations below30seconds now read「不到1分鐘」on the website, matching
the native formatter's distinction from zero. Zero stays0; minute/hour rounding
and stored interval/merged-total arithmetic are unchanged. Negative display input
is clamped to zero, as on Android. Official DailyWorkflowComputation.swift
at2c79e161 delegates duration presentation to LocalizedDuration; PocketLog's
wording is its own implementation, not an exact Dayflow format claim.

The rebuilt synthetic390px list shows the new duration in both visible text and
accessible name for a one-second card, without overflow. The1280px read-only
inspector also shows it and focuses its heading. Both captures were saved and
inspected. Node checks cover zero/negative,1ms/29999ms/30000ms, minute rounding
and exact/remainder-hour boundaries. Web regressions and final-image Docker
privacy/API/worker smoke pass. Same-wave unchanged Rust fmt/clippy-Dwarnings/
58tests/audit and native56unit/build/lint/HTTPSoffline checks remain valid.
No browser mutation, provider call or native production change was needed.

- [Phone brief durations](screenshots/web-short-duration-phone.png)
- [Desktop inspector duration](screenshots/web-short-duration-inspector.png)


## API first-read guidance (#62)

API.md now starts with the actual owner/session/journal/collector scope matrix,
separates64KiB request bodies from route-specific response limits, and provides
a read-only Bash/curl example. The64-hex key is entered without echo, sent via
curl config stdin rather than arguments/URL, and unset afterwards. HTTPS uses
normal certificate validation and follows no redirects. No auth implementation,
route, permission or runtime artifact changes.

Cross-checked lib.rs authenticate, web.rs authorized and devices.rs authorized.
A trusted-HTTPS disposable fixture verified journal status/timeline200, collector
status/timeline401, both device-management401, both collection/AI200, missing/
wrong/revoked key401, no-store and authorized schema rejection. The exact
documented snippet passed bash-n and executed successfully against that origin
with a temporary journal key, without the key in stdout/stderr. All temporary
credentials were revoked; no journal/provider writes. TLS18447 was removed.
Initial harness assumed schema400 and revoke200; actual extractor422 and
revoke204 were correctly accepted in the final successful run. No product change
was needed for these harness assertions. Documentation-only; prior required
checks remain valid and there is no new server/APK deployment.


## Native week axis across unequal days (#63)

WeekTimelineView previously positioned every day by its actual elapsed fraction
but retained one fixed04/08/12/16/20/00clock gutter. A25h journal day's midpoint
is12.5elapsed hours after04:00, not the16:00label shown at50%. Transition weeks
now explicitly show0/25/50/75/100%progress and explain the interpretation;
ordinary weeks retain clocks. Length badges have a separate header row, with
full23/25/23.5h-equivalent duration in readable daily rows. Compact date text
and selected circles fit their columns; day rows keep the full system font.
This is PocketLog's compact-mobile adaptation of the official Dayflow week
time-column/selection hierarchy at2c79e161, not a macOS runtime/parity claim.

Sol6.1 implemented the view/policy and four pure policy/quarter-geometry tests;
root integrated explanatory text, full day lengths, visual fixes and acceptance.
The old0.4.24APK with the new testAPK reproduced fixed clocks on unequal days.
Final actual Android Canvas/View tests cover NY23/25h, LordHowe23.5h and normal
Taipei/NewYork at320/360/800dp with normal/2×font sizes: correct labels, unclipped
percent gutter/bottom, true halfway activity geometry, bounded date text/circles
and all seven original day callbacks. A2×capture exposed circle/header crowding;
final column bounds fix it. Narrow length badges may ellipsize; readable rows
retain the full duration.

Actual trusted-HTTPS page checks with a fixed synthetic October31activity and
process-local NewYork timezone verify the explanation, full25h day row, and
removal of progress explanation on the next normal week, at both font sizes.
Timezone restored in finally; emulator consent stays off. Final eight-page
HTTPS/offline regression passes. Captures below were inspected; these are
synthetic secure View/Canvas renders, not compositor, physical-phone or TalkBack
evidence. Production FLAG_SECURE is unchanged.

60Android unit tests, assembleDebug/instrumentation build/lint pass. Fresh Rust
fmt/clippy-Dwarnings/58tests/audit1509advisories/185crates and web regressions
pass (audit has the existing local crates.io-index warning, scan succeeds).
Fresh private production backup/restore, prior rows and HTTPS assets/auth pass;
server remains51e9a1c. APK0.4.25-dev uses the existing signing certificate.

- [Normal-size progress axis](screenshots/native-week-progress-axis.png)
- [2× progress axis](screenshots/native-week-progress-axis-large.png)
- [Half-hour transition](screenshots/native-week-half-hour-axis.png)
- [2× readable full day length](screenshots/native-week-day-length-large.png)

## Classification editor focus (#64)

Built-image Chromium reproduced focus falling to BODY after moving the second
unsaved rule. Replacing its DOM removed the focused button. Rule moves now focus
the same rule's enabled checkbox at its new position; deletion chooses the next
or previous rule, falling back to Add rule for an empty list. New rules focus the
app condition. Category additions focus their name, and removals focus a neighbor.
Rule groups and action labels identify their position; a status region announces
moves/additions/deletions. First-rule Move up is disabled. Drafts remain local
until the explicit save.

Official Dayflow's supplied private screenshot and TimelineCardColorPicker.swift
at2c79e161 were reviewed for the category editing context. This is a correction
to PocketLog's own ordered-rule editor, not a claim that Dayflow uses this rule UI.

Final embedded-image checks at1280×800 and390×844 used synthetic data only:
add/move/delete, first-rule disabled, next/previous/empty focus fallback, preserved
app/title drafts, category neighbor focus, focused control within dialog bounds,
and no document/dialog horizontal overflow passed. Cancel left the complete
workspace response unchanged. Focus was driven by DOM focus/click and inspected
through activeElement; this is not screen-reader or physical-keyboard evidence.
Both saved captures below were inspected. No API/classifier/Android change.

Web syntax, timeline/import regression checks and final Docker auth/persistence/
worker/replay/correction/deletion smoke passed. The same-wave Rust fmt/clippy with
warnings denied/58tests/audit and Android60unit/build/lint/HTTPSoffline checks
remain valid for unchanged source. Fresh private production backup/restore passed.

- [Phone focused moved rule](screenshots/web-rule-focus-phone.png)
- [Desktop focused moved rule](screenshots/web-rule-focus-desktop.png)

Follow-up saved-state check on the same built synthetic fixture: two rules for
one synthetic package were reordered in the UI and saved. GET workspace retained
both selected categories in the new order; the authenticated classifier preview
selected the first rule and retained a manually edited sample's original category.
Save closed the dialog and returned focus to chip-edit. Fixture preferences were
restored with the current revision in finally; no activities/model calls were made.

## Discoverable private API setup (#66)

Settings now has a Private API card with the actual origin and an explicit copy
button, plus optional expanded setup steps. It explains journal versus collector
scope, keeps owner recovery separate, links the existing device manager and API
reference, and names the status/timeline routes, Unix milliseconds,26h range and
truncation. No key is created or displayed by the guide. Phone capture guidance
now matches the native Settings / phone recording / screen context sections.

The final embedded image was inspected at1280×800 and390×844 with expanded help:
no document/panel horizontal overflow, scope/range/partial-result text readable,
no64hex key in the guide, and API reference rel=noopener+noreferrer. The actual
copy button completed successfully; an observer wrapping the original clipboard
write confirmed its sole payload was location.origin. Browser clipboard reading
was denied (NotAllowedError), so clipboard readback is not claimed. Device-manager
open and Escape-close restored focus to settings-api-devices without writes.
No extra API/model requests, credential creation or collection consent are added.
Final web regressions and Docker smoke pass; unchanged source retains the prior
required Rust/native checks. Both synthetic captures below were inspected.

- [Desktop API setup](screenshots/web-api-guide-desktop.png)
- [Phone API setup](screenshots/web-api-guide-phone.png)

## Native classification continuation (#65)

On the installed0.4.25APK, moving the last of eight synthetic rules retained the
order/draft but reset the actual ScrollView to0, above five category forms. Each
organizing action rebuilt screen() without an editing continuation. The editor
now uses stable category/rule identities to focus and reveal the next action after
layout, guarded by render generation and attachment. Add opens the new app/name
field; moves follow the same rule; deletion chooses the nearest survivor or Add.
Existing first-match logic, remembered drafts, conflict baseline and save stay intact.

Sol6.1 reproduced the old APK and implemented/checked actual secure Android Views.
Normal and2×font tests passed: add/move/delete rule/category; unsaved field values
and order; visible focused bounds; second-to-first move; final-rule→Add fallback;
last-custom-category→built-in-name fallback. Root inspected the three curated
captures below and reran the checks on the integrated0.4.26APK. This is a bounded
PocketLog editor correction in the Dayflow category editing context, not a new
classifier or desktop-parity claim. No API, provider or production data was used
by the disconnected editing checks. Production FLAG_SECURE is preserved.

The integrated release passed60Android unit tests, debug/instrumentation builds
and lint. Fresh Rust fmt/clippy-Dwarnings/58tests/audit1509advisories/185crates
passed; the known local crates.io-index audit warning did not prevent its scan.
Physical-device, TalkBack and keyboard-open interaction remain unverified.

- [Focused moved rule](screenshots/native-classification-continuation.png)
- [2× focused moved rule](screenshots/native-classification-continuation-large.png)
- [2× new category name](screenshots/native-classification-new-name-large.png)

The final eight-page trusted-HTTPS/offline regression passed on0.4.26; its cleanup
cleared credentials/queue and kept all capture consent off. Fixture TLS18447 was
removed. Fresh production backup/restored integrity, prior rows and HTTPS assets/
auth checks passed. The native-only release leaves serverb74723f unchanged and
uses the existing APK signing certificate.

## Meaningful category labels and keyboard acceptance (#67)

The inspected2×#65new-category capture showed the internal custom UUID consuming
two lines above the name. Native editing now labels categories as built-in/custom;
IDs remain unchanged in drafts, rule targets and API payloads. The existing fixture
locator now finds its category by its synthetic name instead of requiring visible
implementation IDs. No classifier, collection, sync or auth behavior changes.

Actual0.4.27normal/2×disconnected-emulator organization/focus checks passed with
the new labels, including all existing rule/category add/move/delete/edge/draft
checks. This wave also resolves the emulator IME acceptance gap for new fields:
the actual keyboard was opened, WindowInsets confirmed it visible, and global
field bounds remained fully visible above the visible frame boundary for both
new-rule app and new-category name. Keyboard was hidden between checks; original
hardware-keyboard policy, font1and cleared local state restored in finally.
These secure View renders show the application layout, not compositor keyboard
pixels. Physical-device/TalkBack behavior remains unverified.

60unit tests, debug/instrumentation builds and lint passed. Same-wave unchanged
Rust58/fmt/clippy-Dwarnings/audit and preceding final eight-page HTTPS/offline
checks remain valid; only a category label changed in production code. Three
captures below were inspected. Existing signing certificate is retained.

- [Readable2×category label](screenshots/native-category-label-large.png)
- [2×name above actual IME boundary](screenshots/native-category-keyboard-large.png)
- [Rule input above actual IME boundary](screenshots/native-rule-keyboard.png)

## Conversation-read ownership (#68)

The built website reproduced a real UI race with controlled synthetic responses:
A's response was held, B selected/read, then late A replaced the transcript while
the picker still said B. Reads now capture the selected ID and request/render
ownership; stale successes/errors after another selection, new chat or navigation
are ignored. Older-history reads have the same guard. Switching shows a busy
status and blocks send/delete against the prior thread until it resolves; a latest
failure restores the prior selection and usable transcript for retry.

The guarded browser-only scripts/check-web-chat-reads.js exercises the actual
built UI, controlling conversation read responses only. It requires explicit
synthetic opt-in and localhost:18751; it restores fetch in finally and calls no
providers or conversation writes. Final1280/390checks passed: out-of-order A/B,
stale failure, new-chat/nav during a held read, pagination during selection,
latest-error recovery/retry and successful pagination without duplication. No
implicit ask calls occurred; loading disables prior-thread send/delete and names
its busy state. These are injected fixture responses and DOM actions, not claims
of real-provider latency or physical keyboard/screen-reader verification.

Web syntax/timeline/import regressions and final Docker smoke passed; unchanged
Rust/native sources retain this wave's required checks. Fresh private production
backup/restore passed. The two synthetic captures below were inspected.

- [Phone switching state](screenshots/web-chat-loading-phone.png)
- [Selected thread and matching transcript](screenshots/web-chat-selected-thread.png)

## First-run and private API key wording (#69)

The signed-out invited-user help now distinguishes website Owner login from
journal-scoped Android/private API access and collector upload access. The key
manager names phones and private API tools, with a tool-name example; scope
option labels stay consistent with docs/API.md. No permission behavior changed.

Actual rebuilt-image checks at 1280/390 confirmed readable invited-user help,
selected-tab focus and no document overflow. At 390 the API key manager opened
with heading focus, showed the new intro/name hint and existing scope options,
and closed without creating or revoking a key. The synthetic captures were
inspected. JS/timeline/import checks and disposable Docker smoke passed; unchanged
Rust/native code retains the preceding same-wave checks.

- [Invited-user help](screenshots/web-api-invited-help-phone.png)
- [Phone/API key manager](screenshots/web-api-key-manager-phone.png)

## Pending Chat send/delete ownership (#70)

The old rebuilt UI reproduced a late answer from A appearing in a new conversation
after a scope change. Send operations now capture their conversation generation,
retry body and exact optimistic message. A late success/failure cannot mutate a
new transcript, draft or retry candidate. Same-conversation scope/navigation
rerenders keep the waiting state; one explicit call remains pending at a time,
with an explanation when writing a different conversation's draft. New drafts
remain editable and survive failures. Delete captures its target before asking
for confirmation and only resets that same active conversation on completion.
Stale ask/delete/history 401 responses cannot replace newer private-state reset.

Astra source review found and prompted fixes for returning to active A while B's
history read waits, the second-delete test helper, and stale history authentication
responses. Actual built-image acceptance then caught initial busy controls being
updated before attachment; their initial refresh now runs after mounting.

scripts/check-web-chat-writes.js requires explicit synthetic opt-in and loopback
18751. It controls all ask/delete responses, never contacting a provider or
writing a conversation to the service, and restores fetch in finally. Final
1280/390 runs passed (11 controlled asks each): stale success/failure, new/B
transcript and draft preservation, scope/navigation busy state, a single answer,
stored-answer refresh with draft/focus retained, return-to-active during a held
history read, unchanged retry IDs, changed question/scope IDs, current failure
with a newer draft, delayed delete A while B is active, delete during an ask with
no resurrection, per-request consent reset, and logout with a late 401. The
logout response in this test is controlled too; the final manual capture cleanup
performed a real synthetic-session logout. Existing read-race acceptance passed
at both widths. These are controlled-response browser tests, not real-provider,
physical keyboard, screen-reader or device claims.

Official ChatView+Actions.swift guards submission/open-history with isProcessing;
this informed the pending-state comparison. No actual Dayflow Chat runtime image
was available on Linux. The inspected PocketLog captures contain synthetic text
only. Web syntax/timeline/import regressions and final Docker smoke passed;
unchanged Rust/native sources retain preceding same-wave required checks.

- [Pending request on desktop](screenshots/web-chat-pending-request.png)
- [Different conversation can keep a draft](screenshots/web-chat-pending-other-thread-phone.png)

## Consolidated first-run and responsive-web milestones (#8 / #10)

This checkpoint maps the original issue criteria to the evidence above; it does
not assert full Dayflow parity or erase the limits of each test.

| Issue criterion | Evidence |
| --- | --- |
| #8 explain purpose and Owner key before login | Web first iteration; #41 current onboarding wording; #69 invited-user and private API key wording, actual rebuilt 1280/390 captures |
| #8 deployer/invited-user recovery | Labelled login/help branches and malformed/rejected/session-expiry recovery; #69 correct device-key scope and Owner recovery wording |
| #8 connected-phone checklist, optional AI, separate consent | #31 actual issued journal key, malformed/rejected key recovery and MainActivity HTTPS pairing; last authentication and first activity separately visible at 1440/390; all capture/model grants stayed off; #41 four shared onboarding steps with optional AI skipped |
| #8 no credential URL/log/browser-storage leak | One-time device key removed from closed DOM; fixture key revoked; #31 and security/smoke checks; #69 captures contain no credential |
| #10 Dayflow hierarchy, day/week/categories/summary | Private actual Timeline screenshots plus official Swift source audit; initial 1440/390 captures; #35 inspector, #58 week anchor, #59 visible clocks, #60 dense groups and #63 unequal-day axes |
| #10 narrow layout, empty/loading/error/offline recovery | Eight-page 390px checks; #33 readable phone default; #37 replay recovery; #43/#50 draft retention; #51 scaled editor; #68/#70 held-response, navigation and failure acceptance at 1280/390 |
| #10 text/category colour and keyboard focus | Labelled categories and legends; #32/#44/#64 focus checks and #68/#70 ownership/draft/focus regressions; Fable independent keyboard review findings fixed |
| #10 reduced motion preserved | Source review: all CSS transitions/animations are gated by prefers-reduced-motion: no-preference; no smooth scrolling in web JS/CSS. Runtime preference emulation was not available in the shared browser, so this is a source check |

Closing #8 and #10 means these scoped product/interface criteria are implemented
and have the listed evidence. It does not mean production mobile capture/battery,
physical gestures, TalkBack/VoiceOver, Firefox/Safari, browser-native zoom or all
Dayflow features have passed. #9/#11 retain broader native/accessibility and
iterative acceptance work. The owner's manual mood-entry removal remains in force;
old check-in references earlier in this chronological document are historical.

## Review API and export completeness (#71)

On the old rebuilt UI, a controlled `reviews` response with truncated=true caused
no page/confirmation warning and produced a Blob containing only version/days/
reviews, losing the review completeness flag. loadDays now retains that flag
independently for each range. Timeline, Daily/Weekly and legacy Flow/Agents lists
explain that only loaded records are shown; empty subsets no longer claim there
are no earlier Flow/agent records. Manual mood entry remains removed.

The existing version1 export keeps days/reviews and adds explicit truncated and
reviews_truncated booleans, preserving days[].truncated. Confirmation warns when
either bound is reached. API.md explains scope and that no reported limit does
not guarantee unsynced/out-of-range data is included. No server quota, retention,
read result, consent, underlying record or raw-context export behavior changed.

Final actual rebuilt-image checks passed at1280/390 using the opt-in loopback-only
scripts/check-web-export-completeness.js: complete, activity-only, review-only and
both flags; page/confirmation messages; captured actual Blob contents and old
shape; individual day markers; Daily/Weekly/Flow/Agents propagation; recovery to
complete; cancel and no overflow. Read flags are controlled and the download click
is intercepted before writing a file; this is not native browser download-manager
verification. It performs no service writes/provider calls/clipboard changes and
restores hooks. Node regressions also assert independent day/week flags and
export-data immutability. Web regressions/final Docker smoke passed. Unchanged
Rust/native code retains preceding same-wave required checks. Both synthetic
captures were inspected; fixture hooks/session were cleaned up.

- [Loaded-subset explanation](screenshots/web-review-limit-warning.png)
- [Incomplete export confirmation on phone](screenshots/web-export-incomplete-phone.png)

## Additional native first-run OS accessibility evidence (#9, still open)

Sol6.1 inspected actual Android34 uiautomator OS trees for0.4.27-dev at font1/2,
with no credentials, journals or collection/model consent. The key exposes
password=true; URL/key are named focusable EditTexts; connect/help are named
focusable/clickable Buttons; ScrollView exposes scrollable=true. Actual adb
input tap/swipe expanded help and reached its full explanation; empty submit
showed persistent URL validation in the OS tree without networking. SECURE window
flag remained set. Root inspected the report and password-node evidence.

No new blocker was established. This was OS tree and adb touch/swipe verification,
not accessibility performAction, TalkBack speech/gestures, compositor capture or
full navigation/list/Settings acceptance. The existing synthetic runner exits its
fixture Activity after rendering; those OS-level checks require a future held
UiAutomation checkpoint. Font1 and app-clear cleanup completed; keyboard/network
policy stayed unchanged. #9 remains open for broader accessibility acceptance.

## Native OS accessibility actions (#72)

The androidTest-only AccessibilityChecks checkpoint keeps the production Activity
alive for real UiAutomation node traversal/actions. It refuses non-emulators,
existing credentials, capture consents, usage-access permission or an enabled
PocketLog capture accessibility service. It temporarily requests automation touch
exploration and restores the previous serviceInfo. No production route/auth bypass
or capture permission is added. Run with synthetic=yes accessibility=yes and a
safe variant label through UiSnapshotInstrumentation.

Final normal/2×Android34 runs passed: touch exploration defaults to list mode;
OS accessibility focus and click select the real list alternative; a real list
card exposes title/time/category/provenance and accepts focus/click. Its synthetic
callback is intercepted to avoid server-backed editing, so this proves reachable
activation, not an authenticated edit. Exact named native navigation nodes are
found; successful OS scroll actions expose Settings, its destination click opens
the actual Settings page, and OS click opens/cancels connection recovery while
retaining the page. Initial broad matching hit a separate legitimate setup action;
the final harness/reruns require the exact navigation description. No production
defect was established by this test work.

Root reviewed source, final action logs and the three secure Canvas images below.
These are View draws with FLAG_SECURE asserted, not compositor screenshots.
Actual node action results are stronger than View-only introspection but are not
TalkBack speech/gesture, whole-app accessibility, server-backed editing or physical
battery acceptance. Android unit/debug/test APK/lint checks passed on final files.
No server/native production code changed; no new user APK is required. Emulator
font1, keyboard/network policy and disabled capture grants were restored; app
credentials/queue were cleared. Original #9 remains scoped separately from these
precise checks.

- [Accessible native list](screenshots/native-os-accessibility-list.png)
- [2× list](screenshots/native-os-accessibility-list-large.png)
- [2× Settings after OS navigation](screenshots/native-os-accessibility-settings-large.png)

## Consolidated native interface milestone (#9)

The original native shell/readability criteria now have implementation and scoped
evidence: Kotlin Views keep the PocketLog brand, labelled eight-destination
navigation, header/cards/spacing and recoverable loading/error/empty states;
normal/2× phone and tablet captures; proportional day and readable week/list
alternatives; bounded touch targets and short/dense-card repairs; draft/focus/
keyboard continuity fixes; and #72 actual OS accessibility list/navigation actions.
Official private Timeline screenshots and Swift source informed this work, without
copying private journal text or adding a WebView.

Closing #9 records that interface milestone, not comprehensive accessibility or
full Dayflow parity. TalkBack speech/gestures, physical permission/Doze/Keystore
behavior, nested-scroll feel and full-day battery still require broader acceptance
under #11 and the documented security checklist. The shipped native version stays
0.4.27-dev; the last addition was test-only. Earlier sections remain chronological
evidence, including their narrower limits and later fixes.

## Incoming activity update indication (#73)

Official CanvasTimelineDataView.swift793 and WeekTimelineGridView.swift684 at the
recorded reference use60-second refresh timers. PocketLog now performs one bounded
timeline read per120seconds only for a visible/online web view containing today.
Hidden/offline views, dialogs and input editing skip checks; a pending check blocks
overlap. Snapshot comparison covers actual cards and truncation, without provider
requests, collection/native cadence changes, analytics or new API routes.

Changed activity/classification produces a status message and explicit load action;
no automatic rebuild/scroll/focus replacement occurs. Failure keeps the readable
snapshot and offers retry; a04:00 date rollover offers today's view without reading
a future window. Shell/onboarding/private reset clear the timer, and request/render
ownership rejects late responses including401 after logout. Explicit reload reads
current workspace/model metadata without inference, retains same-day document and
day/week vertical/horizontal position, restores logical timeline focus and keeps
surviving inspector selection. Rollover deliberately navigates to today's range.

Final actual built-image controlled-scheduler/response tests passed at1280/390 via
scripts/check-web-timeline-updates.js:120s cadence, unchanged response, all skip
conditions, no overlap, changed banner with old snapshot/focus/scroll retained,
explicit day/week reload and positions, failure/recovery, stale navigation, date
rollover and logout with late401. Visibility/network/clock are explicitly controlled
in that regression, not real offline/battery emulation. A separate real visible-tab
timer run made exactly one additional timeline read during a120-second interval
and showed the changed-activity banner. The final explicit-scroll fix came after
that timer run; its final built day/week paths were separately rechecked. No
service write, provider or capture occurred. Final synthetic desktop/390 captures
were inspected. Hook/session cleanup completed.

Astra source review found no privacy/timer-lifecycle blocker and flagged explicit
reload's previous scroll reset, which prompted the final repair/test. Node web
regressions/final Docker smoke pass; fresh Rustfmt/clippy-Dwarnings/58tests and
cargo audit pass (1509advisories/185dependencies, existing local index warning).
Android's unchanged production code retains the final #72unit/build/lint checks.
This is an update indication, not streaming or proof of phone capture success.

- [Desktop update action](screenshots/web-timeline-update-desktop.png)
- [390px update action, user-selected grid](screenshots/web-timeline-update-phone.png)


## Classification app selection (#74 / #75)

Native rules now offer a local single-app chooser with label/package search,
bounded to 2,000 visible launcher entries. It changes only the selected unsaved
rule field. Normal and 2× text on Android 34 passed actual IME checks with visible
results and Cancel; search by name/package, no match, empty list, unknown manual
entry, category/keyword/second-rule draft retention and stale-page query rejection
passed. Every View capture asserts FLAG_SECURE; these are secure Canvas snapshots,
not compositor/physical-device/TalkBack evidence. No capture permission, installed
list upload, provider request or workspace write occurs.

Web rules use the existing authenticated 29-day overview only after an explicit
action and show at most the top 20 recorded packages. The copy distinguishes
recorded apps from installed apps. Built-image Chromium at 1280×800 and 390×844
passed the opt-in loopback `scripts/check-web-rule-app-picker.js`: bounded reads,
selection/placeholder/manual draft, category draft, collapse/reopen without a new
read, 503 and 404 retry, empty response, typing while a read completes, detached
dialog completion and zero workspace writes. A slow response cannot steal focus
from a different field. Initial script selector matched the category selector; it
was corrected to target the app chooser and both sizes re-run successfully.
Actual fixture read includes a long package; desktop dialog/document do not overflow.

Dayflow's supplied private screenshot retains the category-strip/editor hierarchy;
`DayCategorySelectionEditor.swift` separates the chooser and helper text. This
package chooser is a PocketLog authoring improvement, not a claim that Dayflow
implements the same Android rules. Existing AND/first-match/manual-override/save
semantics remain in place. The four synthetic captures below were inspected.

![Web phone rule chooser](screenshots/web-rule-app-picker-phone.png)
![Web desktop rule chooser](screenshots/web-rule-app-picker-desktop.png)
![Native large-font chooser with IME](screenshots/native-rule-app-picker-large.png)
![Native selected rule and retained draft](screenshots/native-rule-app-picker-filled.png)


## Activity correction save ownership (#78)

Old built0dc5c39 reproduced on390px: hold a synthetic cards POST, Cancel, reopen
an activity editor and type a new draft, then release the old200 response. The
new editor closed and lost that draft. No service correction was submitted.

Each save now captures its fields and originating dialog/render. Detached
success/failure/401 cannot close/rebuild a new editor or expire a newer UI. A
per-card pending guard prevents a reopened editor submitting the same activity
while its previous save is still outstanding. New title/summary/category values
typed after Save stay in the editor with explicit saved-versus-unsaved feedback;
ordinary unchanged success still closes and refreshes. Manual correction API
semantics are unchanged.

Final built-image Chromium1280×800 and390×844 passed the opt-in loopback
`scripts/check-web-card-save.js`: eight controlled writes per run, no service
write/provider call, cancel/reopen, pending duplicate guard, stale200/503/401,
newer fields/focus/feedback, current503 and retry, ordinary success, different
page ownership and late401 after logout. Fetch hooks are restored in finally;
logout is locally controlled during the check and the fixture session is
explicitly logged out afterwards. A separate manual controlled save retained
newer summary/focus; these two synthetic captures were inspected.

![Desktop newer draft retained](screenshots/web-card-save-newer-desktop.png)
![Phone newer draft and save feedback](screenshots/web-card-save-newer-phone.png)


## Classification asynchronous ownership (#80)

Old builtb446818 reproduced: hold the read-only classification preview response,
close/reopen the editor, type a category draft, then release an old401. Global
session expiry closed the newer editor and discarded its draft before the old
preview checked its attachment.

Preview, revision-conflict recovery reads and classification saves now provide
editor/render ownership before authentication handling. Preview also checks the
sample/draft epoch. A detached save cannot install a stale workspace globally.
Current401 still expires the current UI; current503 and retry still work.
No change to classifier/manual-override/revision/confirmation semantics.

Final built-image Chromium1280×800 and390×844 passed
`scripts/check-web-classification-ownership.js`: seven controlled previews, three
controlled writes and two controlled recovery reads per size; stale200/503/401,
changed-sample401, current error/retry/success, old save/global prefs, old recovery
and current401. No workspace write, preview or model call reached the service.
The ordinary fixture baseline read remained authenticated. Fetch hooks restored;
fixture logout explicit at cleanup. Separate manual late401 retained the new
category draft and focus; both synthetic captures below were inspected.

![Phone classification draft survives old failure](screenshots/web-classification-stale-phone.png)
![Desktop classification draft survives old failure](screenshots/web-classification-stale-desktop.png)

## Native activity update indication (#77)

Native Timeline now checks only the visible current-day activity snapshot, at most
one timeline read per120seconds, without overlap. It skips focused editing, busy
operations, dialogs/window focus loss, unavailable network and disallowed metered
network under the existing Wi-Fi-only preference. Stop/navigation/destroy cancel
queued work and invalidate in-flight completions. Retry-After is honored. It does
not call sync/capture/model or cache an unsolicited response. Pending local card
or reflection overlays retain the existing explicit sync path.

Updates, failures and day rollover are truthful notices with explicit actions;
current cards stay until the owner loads new activity. Fingerprints compare cards
and truncation, not moving range endpoints or unrelated reviews/reflections.
Reflection drafts, list reading anchor/focus and nested canvas scroll were checked.
The former published0.4.28 APK lacks watcher lifecycle state; this is a verified
snapshot-only architecture comparison, not proof of a live incoming backend event.

Sol6.1 implemented; Astra6 read-only review found no blocking privacy/lifecycle or
correctness issue. Final63unit tests/debug/testAPK/lint pass. Normal and2× Android34
controlled actual-View checks pass:120s cadence, no overlap, queued/started stale
requests, pause epoch, actual Activity Stop, busy/edit/dialog skips, unchanged/
updated/failure/recovery/rollover, retained draft/anchor/focus and explicit reload.
A real120-second Handler/worker run made zero reads at50seconds and one synthetic
read/update by120seconds; later fingerprint/eligibility-copy changes did not change
the timer. No real API/provider/capture writes. The captures below retain
FLAG_SECURE and are Canvas View snapshots, not compositor/physical/TalkBack evidence.
Physical battery/network and full Dayflow parity remain unverified.

![Native update notice retaining original cards](screenshots/native-timeline-update-phone.png)
![Native update notice at2× font](screenshots/native-timeline-update-large.png)
![Explicit reload retains canvas viewport](screenshots/native-timeline-update-reloaded.png)


## Native first-run website path (#79)

Expanded setup help now names the actual website section/action:
「設定 → 連線與裝置 → 管理裝置金鑰」. Journal scope, owner recovery, once-only
display and separate capture consent remain unchanged. Integrated0.4.29 normal
and2× secure View captures show the complete instruction; the opt-in synthetic
setupHelp capture checks the current path, without credentials/server calls. Both
were inspected. Integrated watcher normal/2× acceptance also passed after the
version/copy-only integration;63unit/debug/testAPK/lint passed.

![Normal first-run key instructions](screenshots/native-setup-key-path-phone.png)
![Large first-run key instructions](screenshots/native-setup-key-path-large.png)

## AI provider editor response ownership (#82)

On the former built image, a held AI-settings PUT followed by close/reopen and
new model text caused the old successful response to close the new editor.
All responses are now owned by their originating dialog and page, including
probe401, provider-conflict reload and disable's follow-up read. Provider changes
are serialized even after closing an editor. Origin controls pause during a write;
a blocked second save retains its draft and unsent key. Explicit saved-provider
probe confirmation and provider_id binding remain required. No capture/AI consent
or server authentication behavior was relaxed.

Built-image Chromium1280×800 and390×844 acceptance passed via opt-in
`scripts/check-web-provider-ownership.js`:9controlled writes,5probes and3recovery
reads per size, all held locally with zero provider/configuration service writes.
Checks cover stale200/503/401, current failure/retry/success, duplicate writes,
key preservation, provider-bound consent, conflict/delete read ownership and genuine
current401 expiry. Both inspected synthetic captures retain the new focused model
draft after an old401. No screen-reader or physical-device claim. Node syntax,
existing web timeline/import regressions and final Docker smoke pass. Unchanged
Rust checks from #73 and Android63unit/build/lint from #77 remain applicable.

Reference: official2c79e161 ProvidersSettingsViewModel.swift `saveRouting` retains
prior routing on failure and changes selection only after successful persistence.
PocketLog's additional remote-write lifecycle is tested independently.

![Provider draft retained on phone](screenshots/web-provider-draft-phone.png)
![Provider draft retained on desktop](screenshots/web-provider-draft-desktop.png)

## AI provider completion refresh (#83)

A separate9ce826f reproduction held the redundant GET after successful provider
save, opened a new Categories draft, then released401: the draft closed. All six
provider openers now use the already authoritative saved/deleted/reloaded result
instead of fetching again in completion callbacks. Conflict reload closes its old
editor before refresh and reopens only while that refresh still owns the page.

Built-image1280/390 `scripts/check-web-provider-completion.js` passed:1controlled
write,2provider-bound probes,2explicit reload reads and zero redundant reads per
size. Normal save displays its authoritative result; current conflict reload
reopens correctly; a delayed refresh never replaces a newer focused Categories
draft. All AI writes/probes were local controlled responses, no model/configuration
service writes. #82's full desktop ownership suite also passed on this final image.
Node syntax/timeline/import regressions and final Docker smoke pass. Both captures
below were inspected; they show the newer category editor surviving the delayed
provider refresh. Unchanged required Rust/Android checks remain applicable.

![New category draft survives provider refresh on phone](screenshots/web-provider-refresh-phone.png)
![New category draft survives provider refresh on desktop](screenshots/web-provider-refresh-desktop.png)

## Summary schedule asynchronous ownership (#84)

The former4ccfb60 image opened a late-loading schedule over Timeline after the
owner left Settings. Schedule loading now belongs to its page and modal generation;
saving belongs to its originating editor. Detached responses, including401, do
not change a newer screen. One schedule mutation may run at a time, fields pause
while saving and a blocked second editor retains its draft. Ongoing consent is
bound to the displayed saved provider snapshot. The server's revision/provider
conflict checks remain authoritative; no implicit model or capture consent.

Built1280/390 opt-in `scripts/check-web-schedule-ownership.js` passed14controlled
reads and7controlled writes per run, with no schedule mutation/model call reaching
the service. Coverage: late read200/503/401 after navigation or another modal;
late write200/409/503/401; duplicate writes; time validation; current error/retry/
success; displayed provider and submitted provider_id; genuine current401 expiry.
Both inspected synthetic screenshots show the new timezone draft/focus surviving
an old401. Node/web timeline/import regressions and final Docker smoke pass;
unchanged required Rust/Android checks remain applicable. This is a private mobile/
web scheduled-summary feature, not Dayflow's separate cloud Flow backend.

![Schedule draft retained on phone](screenshots/web-schedule-draft-phone.png)
![Schedule draft retained on desktop](screenshots/web-schedule-draft-desktop.png)

## Saved capture consent while paused (#85)

Astra6 source audit and Sol6.1 guarded legacy emulator reproduction confirmed
that retained text/image/replay consent was displayed as Off and could not be
revoked while upstream recording was paused. Usage resume also incorrectly
promised no text/screenshots although downstream grants resumed.

Saved grants are now separate readable properties; capture still uses the same
effective gated getters. Settings and Support identify retained paused consent,
and each grant can be revoked before prerequisite checks, even during local or
server pause. Resume disclosures name retained independent text/images/replay and
provider-bound model choices; cancel changes nothing. A remote pause arriving
during confirmation still fails closed. Revocation clears queued context under
the existing lock, preserving unrelated choices and provider identity.

Legacy reproduction and final guarded Android34 normal/2× actual-View matrix pass:
local/remote/immediate-parent pauses, independent revocations, queue clearing,
usage revocation during remote pause, all cancel paths and late remote pause.
The helper refuses existing credentials/private files/preferences or OS capture
grants, and makes no server/model call. Root inspected paused settings and2×
resume start/end captures. Integrated0.4.30 passes63unit tests/debug/testAPK/lint,
and its normal actual-View acceptance also passes. FLAG_SECURE remains on; these
are Canvas View snapshots, not compositor/physical-device/TalkBack/battery evidence.

![Retained paused consent remains revocable](screenshots/native-saved-consent-paused.png)
![Large resume disclosure names retained choices](screenshots/native-saved-consent-resume-large.png)
![Large resume dialog retains both actions](screenshots/native-saved-consent-resume-large-end.png)

## Ordinary page API response ownership (#86)

Built e3d0858 reproduced a held Settings status401 expiring the newer successful
Timeline. The common API helper now owns ordinary reads/errors by dispatch render,
checks ownership again after asynchronous JSON parsing and propagates optional
STALE cancellation. Explicit dialog/draft/conversation owners still govern their
own responses. Successful default mutations retain their existing completion
bookkeeping across navigation; this is essential for logout and journal deletion.
Astra6 review identified those exceptions before integration, so default success
cancellation was deliberately narrowed to reads. Same-page dialogs still need
explicit owners; no claim that every mutation race is solved by this helper.

Built1280/390 opt-in `scripts/check-web-api-render-ownership.js` passed4controlled
status reads,1slow JSON body and4local Flow write responses per size: stale
GET200/503/401, no stale workspace assignment/follow-up read, stale write503/401,
normal Flow start/finish and genuine currentGET401 expiry. Separate
`scripts/check-web-api-bookkeeping.js` passed2localDELETE responses per size:
retained chat clears on journal deletion after navigation, and successful logout
still resets private UI after opening onboarding. No service deletion, journal
mutation, configuration change or model call occurred.

Final phone #82/#83/#84 dialog suites also pass on this helper; Node/web timeline/
import regressions and final Docker smoke pass. Root inspected both synthetic
captures: a new focused activity-title draft survives the old page401. Unchanged
Rust checks and integrated Android63unit/build/lint remain applicable.

![Current activity editor survives old page response on phone](screenshots/web-api-page-owner-phone.png)
![Current activity editor survives old page response on desktop](screenshots/web-api-page-owner-desktop.png)

## Device-key editor ownership (#88)

Built f886899 reproduced a held synthetic creation response replacing a newer
Goals draft with the once-only credential dialog. Initial device-list loading,
creation, revocation and post-revocation refresh now belong to their originating
page/editor. Mutations are serialized across close/reopen, current fields pause
during writes, and late responses never expose a credential in another editor.
Before creation, copy explains that closing cannot cancel a request already sent;
an issued credential remains revocable and can be recreated. Existing scopes,
limits, once-only display, no browser storage and explicit copy remain unchanged.

Built1280/390 `scripts/check-web-device-ownership.js` passed21controlled reads and
11controlled writes per size, with zero real credential mutations/clipboard writes.
Coverage includes stale list200/503/401/page/other-modal, create200/503/401,
serialization, revoke and its follow-up read, current failure/retry, masked
read-only once-key/current revoke, DOM clearing on close and genuine current401.
Both inspected captures show a newer focused tool-name draft after an old401 and
contain no key. Node/web timeline/import regressions and final Docker smoke pass;
unchanged Rust checks remain valid. No physical pairing claim.

![Device tool draft retained on phone](screenshots/web-device-draft-phone.png)
![Device tool draft retained on desktop](screenshots/web-device-draft-desktop.png)

## Known rejected phone credentials (#87)

Only an explicit collection-control HTTP401 marks the exact host/key destination
as rejected. A persisted hash, with no endpoint or credential, stops all saved
capture grants and presents actionable recovery on Timeline, Settings, Support
and capture diagnostics. Offline/transient503/403 failures are not this state.
A confirmed connection clears the marker without restoring capture consent.
Existing encrypted journal cache and explicit reflection queue survive rejection;
collected data is cleared under the existing sync lock. The explicit recovery
confirmation accurately warns that resetting deletes local unsynced data/cache;
cancel preserves them. Server journals are unaffected.

65 unit tests, debug/test APK and lint pass. Guarded synthetic actual-View tests
passed at normal and2× font size, including root's integrated version36 build:
all4 capture toggles, rejection banner/recovery/cancel, exact destination binding,
retained journal/reflection, collected queue clearing, late401 consent stop and
confirmed collection leaving grants off. Root inspected normal Settings and2×
Timeline/recovery captures below. No real revoked-key HTTP/physical-device claim.

![Rejected connection settings](screenshots/native-rejected-settings.png)
![Recovery confirmation at twice normal font size](screenshots/native-rejected-recovery-2x.png)
![Rejected connection timeline at twice normal font size](screenshots/native-rejected-timeline-2x.png)

## First device creation before optional guidance (#89)

Built d861e95 at390×844 placed the Create button at y847–892 outside
the modal bottom828. The name field was visible; the button needed scrolling.
The dialog now keeps a short purpose/owner-key distinction and labelled native
details for scope/revocation help, then the complete creation form, with counted
issued-key management after it. No permissions or credential lifecycle changed.
This follows the official APIKeyInputView's title/subtitle/field/help hierarchy,
without borrowing its platform-specific storage claims.

Final rebuilt390×844 puts Create at y684–728 inside the modal y42–802, at
scroll0;1280×800 also shows the complete form. Both inspected synthetic captures
have no document overflow. Actual Enter/Space toggles keep focus on the help
summary. Final1280/390 device ownership suite passes21local reads/11local writes
each, including current creation/revoke and all #88 stale response paths. Revoke
acceptance explicitly opens the new issued-key disclosure. Zero real credential
mutations or clipboard writes. Node/timeline/import and Docker smoke pass.

![First device creation on phone](screenshots/web-device-first-form-phone.png)
![First device creation on desktop](screenshots/web-device-first-form-desktop.png)

## Issued key guidance follows its scope (#90)

Built7cc7083 synthetic collector issuance incorrectly instructed Android app
pairing, though the client needs journal read access. The once-only dialog now
puts scope, loss/revocation warning, server origin and masked read-only key first.
Journal keys offer labelled phone and private API disclosures; collector keys
offer uploader guidance only, with exactly the four permitted method/routes.
Both explain separate capture/model consent and bearer-header use without
credential URLs. The API documentation link opens safely in a new tab.

Final1280/390 suite passes22controlled reads/12controlled writes per size, now
including journal/collector-specific paths, expanded collector limits/consent,
no overflow and key removal from DOM on close, plus all #88 races. Zero service
credential mutations/model calls/clipboard writes. In normal phone layout both
scopes show their key and closing action without initial scrolling. Actual Enter
opens the collector guide with retained summary focus and no horizontal overflow.
Root inspected all three synthetic captures below; values remained masked.
Node/timeline/import, final Docker smoke and private backup/restore pass.

![Journal key setup](screenshots/web-issued-journal-desktop.png)
![Collector key setup](screenshots/web-issued-collector-phone.png)
![Collector API guidance](screenshots/web-issued-collector-guide-phone.png)

## Agent JSONL import owns its completion (#91)

Built2968b4a reproduced a locally held PUT200 closing a newer focused import
draft. Import responses/errors now belong to their originating page/editor. One
import may be pending across closed/reopened editors; active fields pause during
the write. Pre-submit copy explains that closing cannot cancel a sent request and
asks readers to refresh approved sessions before retrying an uncertain result.
Local parsing, default-unchecked per-turn approval, quotas and API are unchanged.

Final built1280/390 acceptance used actual file-input upload of a synthetic
Codex response_item/message JSONL with one recent assistant output_text. For each
size, hold a locally intercepted PUT, close/reopen, upload/preview/approve the
fixture again, fill a newer title and attempt import. No second request is sent;
the draft remains. Resolve the original response as200,503 or401 and check the
new title, checked turn and active focus remain. Then the new import can proceed:
current503 retains and unlocks the draft, explicit retry200 closes only its own
editor. Separately, a genuinely current401 expires the session normally.

All cases pass with10controlled writes per size, zero service mutations/model
calls. Both inspected captures show the focused synthetic approved draft after
the obsolete response, with no horizontal overflow. Node syntax, timeline/import
regressions and Docker smoke pass. Unchanged Rust/Android checks remain applicable.

![Approved import draft preserved on phone](screenshots/web-agent-import-draft-phone.png)
![Approved import draft preserved on desktop](screenshots/web-agent-import-draft-desktop.png)

## Web timeline search, 2026-11-17 (#97)

The timeline toolbar has a **搜尋** toggle that opens one bounded search form
(keyword, last 1/7/30 days, optional category) above the timeline. It uses
`GET /v1/activities` with `q`/`category` and matches app, card title and summary
only; raw observation text and screenshots are never searched. Each submit reads
at most five pages (≤10,000 inspected rows) or 50 matches; when rows remain it
says so and offers **繼續搜尋** from the exact cursor, so "no results" is shown
only after the whole range was inspected. 409 (journal deleted mid-search),
missing server support (404/405) and other failures each get their own message.
Saving a card edited from a result updates that result in place.

Checked on a disposable local container with 60 synthetic activities and three
synthetic corrected cards, at 1280×800 and 390×844: "report" found the two
matching cards (and not a Chinese-only title), focus moved to the results with a
`role=status` summary, an unmatched keyword showed "這段期間沒有符合的活動。",
the 390px page had no horizontal overflow, and editing a result's title updated
the open result list. Node checks cover the paging loop, request budget and
cursor/epoch hand-off. Android now has the same bounded search entry on the
native timeline: keyword, 1/7/30-day range, optional category and exact-cursor
continuation. The native implementation has unit coverage for query bounds and
encoding; physical TalkBack/VoiceOver, 200% zoom and reduced-motion acceptance
remain outstanding.

### Android offline media preview · 2026-12-06

An Android 16 emulator used three synthetic captures, a PNG and a five-second
MP4. The first pass exposed two friction points. Enabling preview from an
activity returned to the timeline, and the video player lacked seeking. The
second pass kept the initiating view and added elapsed time, duration and a
seek bar. Both an unpaired installation and a saved, unreachable loopback
server displayed the captures in airplane mode.

The implementer's acceptance score is 9.5/10, using four equally weighted
groups and two points per verified check in each group.

| Group | Checks | Score |
| --- | --- | --- |
| Finding screenshots | Unpaired timeline cover, unreachable-server cover, activity-specific preview, previous day's empty state, return to populated day | 10 |
| Reviewing captures | Latest frame on open, previous frame, chronological playback, per-frame app and timestamp, disabled forward control at the last frame | 10 |
| Album media | Selected photo, video poster before play, play/pause, seek with elapsed time, replay after completion | 10 |
| Privacy and accessibility | Destination isolation, expiry/count limits, exclusion of protected captures, playback controls at enlarged system text size. Physical-device TalkBack remains untested. | 8 |

The archive checks use unit fixtures. The UI checks used the normal timeline
and system picker. The score covers these scenarios only.

![Android timeline screenshot sequence and local video preview, both in airplane mode](screenshots/native-offline-media.png)

## Android 0.4.47 screenshot browsing

A physical Pixel 7 running Android 16 used an isolated installation with three
on-device captures and 33 distinct images served by the PocketLog Rust API.
An initial grid cropped portrait screenshots into squares, making different
pages look alike. The revised tiles fit the whole page and show the app and
capture time. Selecting a tile opens that image at reader resolution.

The earlier timeline grouped within fixed ten-minute buckets. The revised
timeline balances contiguous runs around 15–30 minutes, shows recorded
coverage and opens the original activities. In the synthetic run, the first
21-minute card opened a gallery of 17 frames from its recorded intervals.

The implementer's task score is **9.5/10**. Each row has five equally weighted
checks. The physical pinch gesture is the one unverified check. The score is
specific to these tasks and does not measure user satisfaction.

| Area | Checks | Verified |
| --- | --- | --- |
| Find a screenshot | Enter from the day, distinguish phone and server, scroll beyond the initial viewport, pick a nonadjacent timestamp, open a period-specific set | 5/5 |
| Read a screenshot | Fit the whole image, identify app and position, zoom with the button, navigate with a horizontal swipe, zoom with two fingers | 4/5 |
| Review a sequence | Go to the previous frame, go to the next frame, play chronologically, pause on the current frame, finish on the newest frame | 5/5 |
| Recover and navigate | Read locally with the server unreachable, recover the online grid with Retry, use Android Back to return to the grid, reach reader controls with extra-extra-large text, open original activities from a period | 5/5 |

Enlarged text and the secure-window dismissal/recreation regression used an
Android 16 emulator. Physical TalkBack speech and gestures remain unverified.
The images below are synthetic captures from the Pixel test installation.

![Pixel 7 screenshot grid and selected full-page screenshot](screenshots/android-screenshot-browser.png)

## Android 0.4.48 physical pinch and TalkBack verification

On a physical Pixel 7 running Android 16, the 0.4.47 reader opened the
selected thumbnail but TalkBack lost its position. The same swipe and
double-tap sequence in 0.4.48 focused the reader's caption, which includes
the capture time, app and position. Returning to the grid restored
accessibility focus to the thumbnail that opened the reader.

| Exercise | Observed result |
| --- | --- |
| Two-contact spread and pinch | The image matrix reached 1.80× its fitted scale. Pinching inward restored the original scale and translation on the same decoded image. This passed through the server gallery and again through encrypted phone replay with the test server disconnected. |
| TalkBack navigation | With TalkBack 17.2 and Android touch exploration active, swiping right moved accessibility focus from the first tile to the second. A double tap opened it and focused the caption for image 2. Returning to the grid focused the same tile. |
| TalkBack controls and speech | TalkBack double taps activated zoom, fit, previous, next, play and pause. Android recorded successful speech output from TalkBack through Google TTS. These checks cover navigation and speech delivery. Pronunciation quality was not rated. |

The device tests used three images already saved for replay on the owner's
server, copied into an isolated loopback fixture with replacement app labels
and timestamps. The tests opened the normal gallery, kept the reader window
protected and recorded only pass conditions. Temporary copies were removed
after testing. No production pixels or journal metadata are included here.

This closes the remaining pinch check in the 0.4.47 **20-task browsing rubric**.
The TalkBack results above are additional checks on this device and version.

To repeat with synthetic data, build the debug app and androidTest with the
debug application ID suffix set to `.sandbox.gallery`. Pair that disposable
installation with a loopback fixture containing at least three same-day replay
images. Run `UiSnapshotInstrumentation` with `-e galleryPinch yes`, or enable
TalkBack and run with `-e galleryTalkBack yes`. The default source is the
server. Add `-e gallerySource phone` to exercise a populated phone gallery.
Release the device driver's own snapshot helper before running TalkBack
instrumentation so Android can keep the screen reader bound. The test routes
swipes and double taps through Android's accessibility input filter.

## Android 0.4.49 period replay

A collapsed timeline period has a replay action beside its title. Opening it
loads that period's captures in the card. Drag the progress bar left for older
captures or right for newer ones. The labels show capture times. The playback
sequence skips unrecorded intervals. Only one period loads media at a time.
Day-wide replay remains available from the timeline toolbar.

On an Android 16 emulator, 0.4.48 and 0.4.49 read the same isolated copy of
12 production activities and 31 replay images spanning 24.5 minutes.
The copy retained the original times and app associations and used a separate
development credential. The 0.4.48 day grid opened an image but had no scrubber.
In 0.4.49 the timeline rendered two replayable periods. The test opened both
from their own cards, selected and decoded every one of the 31 positions,
played the sequence, and collapsed each card. The private test window used
Android screen protection. No production images or activity labels are published.

A separate unpaired installation opened three local captures through the normal
timeline consent flow. A synthetic missing middle frame exercised touch-down,
drag through the missing frame, drag to the oldest frame before lifting, and tap
to return to the newest frame. Missing pixels collapsed the image area and the
next valid position displayed its image.

![A timeline period with the scrubber on the middle of three synthetic captures](screenshots/android-period-replay.png)

## One replay player for phone and server copies

### Current behavior in 0.4.52

| Question | Behavior and evidence |
| --- | --- |
| What plays offline? | Android plays [eligible queued pictures](#queued-picture-storage) and opted-in saved copies. [Offline labels](#offline-availability-on-a-period-card) use the phone index. A [failed playback](#when-an-offline-card-cannot-read-any-pictures) can replace the hint with a retry action. A [sparse period](#sparse-pictures-on-an-offline-card) has its own label. [Collapsed card example](screenshots/android-offline-card.png) Saved copies share 256 slots with reservations and expire within 24 hours. At ten-second intervals those slots cover about 43 minutes. [Availability and settings](#finding-offline-playback-and-measuring-the-first-two-pictures) |
| How soon can I see a picture? | The [Android 16 emulator trial](#playback-duration-labels-and-retention-shortcut) with only pending pictures measured 333–418 ms from release to frame submission. In six earlier [Pixel 7 trials](#offline-startup-from-touch-to-frame-submission), 181–218 ms from injected tap release to frame submission. The [emulator backlog trial](#sparse-local-days-and-queued-captures) used 2,169 queued pictures. |
| How do I find a particular minute? | Drag or focus the slider with the keyboard to see [capture times above the track](#capture-times-above-the-track). Tap the capture time beside the app name to choose a minute. Longer replays offer 跳至時段. [Move up during a horizontal drag](#fine-seeking-on-the-picture) to make small adjustments. [Check the destination minute](#jump-destinations-during-playback) under the jump size in playback seconds (for example, +5 秒 above 擷取 01:15). Nearby jumps show playback seconds alone. [Time and offline selection tests](#choosing-a-minute-from-the-caption) |
| Where does the recording skip time? | [Triangles below the track](#gaps-on-the-playback-track) show intervals of a minute or more between listed captures. Open 畫面資訊 for the longest interval. A [completed offline playback index](#resume-targets-and-displayed-pictures) can also refine the closed card. |
| What if a picture stalls? | [Playback can continue past a gap](#crossing-a-gap-in-a-mixed-replay), including [a slow phone read while offline](#when-a-phone-read-stalls-offline), [unreadable neighbours at startup](#opening-a-period-with-many-unreadable-pictures), [a delayed first picture or a full request queue](#a-delayed-first-picture-and-three-blocked-requests). Entering full screen before or during a [phone preview](#previewing-before-the-opening-deadline) keeps the original read and deadline. [Jumping past broken pictures in full screen](#when-an-offline-card-cannot-read-any-pictures) uses the same search budget. After 400 ms a [paused seek can offer another capture](#reading-and-seeking-while-paused). It stays at the requested time until the reader chooses to move. |
| Does 4× keep up? | Two [full 256-picture trials](#finding-offline-playback-and-measuring-the-first-two-pictures) ran 65.75 playback seconds in 16.467 and 16.474 seconds on Pixel 7, about 3.99×. Earlier two-second samples used an older build. Battery impact remains unmeasured. |
| What survives reopening? | Android can persist one encrypted position bound to a retained picture. Web positions last for the current page. A [pending seek](#resume-targets-and-displayed-pictures) shows the target minute without a progress line, including [the end of the track](#seeking-to-the-end-before-the-last-picture-loads). [Position rules](../SECURITY.md) and [segment selection](#choosing-where-to-resume-a-long-activity) |
| Where will a tap on a long visit start? | [One range picker](#one-range-picker-for-long-visits) keeps other ranges and the full activity available. Web can [skip empty or unreadable opening ranges](#empty-opening-ranges-on-web). The time button with 播放 or 續播 and the [main card's accessible name](#the-range-behind-a-tap-on-a-long-visit) identify the same choice. [Checking for a readable phone picture](#checking-for-a-readable-phone-picture) and [late continuations](#late-continuations-with-pan-or-chapter-controls) |
| How much of a busy day appears in the first preview? | A [tap during the lookup](#opening-a-period-while-android-is-checking-the-day) starts a scoped search. Use 選擇時段 to [search another part](#searching-one-part-before-the-day-scan-finishes) even after a first hit. Android checks [up to twelve period starts](#previewing-several-periods-in-one-batch) and [additional periods and misses](#finding-more-periods-before-the-full-scan) within 48 candidate checks in total. |
| What fits on a phone? | [Centered playback controls](#centered-playback-controls), [full-screen dimensions](#more-room-for-the-picture-in-full-screen), [landscape pan controls](#landscape-pan-controls-and-full-screen-titles) and the [earlier synthetic examples](#0451-period-player-validation-android-16-and-chromium). |
| What happens after a fast scrub? | The [next tap uses native browser activation](#native-taps-after-a-fast-scrub). Vertical swipes on an unzoomed inline picture still scroll the page. |
| What has been tested? | [Keyboard and accessibility checks](#retrying-a-list-without-interrupting-playback) and [landscape reading](#reading-a-paused-picture-in-landscape). Human listening and mobile Safari with VoiceOver remain unverified. |

The sections below record successive builds. Earlier timings and layouts
describe the build tested at the time.

Android combines eligible phone and server pictures in one player.
Web uses the same controls for authorized server pictures. Tap a
period card to play it, including with touch exploration or reduced
motion enabled. Details opens the individual visits and editing tools.

- Drag on the picture or use the progress bar to seek. The elapsed and
  total times use the playback clock. The buttons beside Play jump five
  playback seconds, or one second for clips shorter than 15 seconds.
- Choose 0.5×, 1×, 2× or 4× for time-lapse playback, or 慢讀 to hold each
  picture for two seconds. In the 24-picture garden example, switching
  to 慢讀 at 12 秒 of 24 秒 kept the picture at 24 秒 of 48 秒.
- Full screen keeps the position, speed and playing state.

Android matches saved, pending and server copies by capture ID, app and
time. It prefers the phone when both copies match, reads the server
list in parallel and starts playback as soon as the phone index is
ready. Late arrivals extend the playing index at its current capture
and offset. A failed request leaves local playback available. Pause
and tap 重試載入 to check for more pictures. In Android period full
screen, a [list refresh button](#offline-playback-and-list-refresh) appears
on pause after a failed server request. When the phone has no network,
畫面資訊 offers the same action for use after reconnecting.
The entry and the caption row show a quiet
「N 個尚未上傳」 when uploads are pending, including during playback. Deleting an identified
moment removes its matching copies. For an old phone copy without a capture
ID the confirmation specifies that deletion applies only to the phone. The phone setting that keeps copies for offline
use is called 「離線回放」.

Earlier clock measurements, before the move to time-lapse playback, used a Pixel 7
with 107 real captures split three ways (40 only on the phone, 60 on
both, 7 only on the server), the day entry read 「播放回放 · 1:36」; playback started
on a phone-only moment and scrubbing to the end showed the last server-only moment.
With the server unreachable the same entry read 1:30 (the phone's 100 moments)
within 0.6 s, without an error. Captures still waiting to upload are always part
of the replay, whether or not 離線回放 keeps saved copies; with five such captures
queued, the entry read 「播放回放 · 1:41 · 5 個畫面尚未上傳」, their caption read
a time and app followed by 「尚未上傳」 and 刪除 stayed in place but disabled for them. An identified moment
deleted while the server cannot be reached is remembered and its server copy is
hidden until automatic sync retries deletion on the original destination.

On the new time-lapse clock a typical 10-second interval plays in 250 ms.
Short clips slow down and long gaps are capped. Pinching keeps the current
play or pause state. A tap also plays or pauses while zoomed. When
controls are hidden the first tap only reveals them. Returning
to fit restores horizontal scrubbing. 資訊 shows the current picture
details and, where available, 刪除這張 with a separate confirmation.
Android `ReplayTimeline` and web `replayTimeline` share these rules and their
unit tests. Pictures load a few ahead of the playhead, the outgoing picture
cross-fades over the next one (not with reduced motion), and an unreadable
picture is skipped during playback. Pausing exposes 上一張 and 下一張 for
precise positioning. Left and Right on the progress control also pause and
step one picture. Pan arrows appear only when enlarged. There is no thumbnail
grid, persistent picture counter or video encoding on the phone.

Each saved phone copy now also stores a small encrypted time/app sidecar, so the
phone index does not decrypt every picture. Copies saved before this change
still work through the slower full read until they expire within 24 hours.

### Evidence

For 0.4.51, the Pixel 7 sandbox played the private mixed-source day in 25.435 s
of player time, with the first picture ready 1.55 s after starting the activity.
After stopping the loopback server the same flow reached the first picture in
1.267 s and offered 23.810 s of local playback. On both paths a two-pointer pinch
reached 1.91×, returned to fit, and a horizontal drag moved the playhead.
The list grouped 153 records into four periods. With the server running and
again with it stopped, the period test verified playback, tap to pause, a 1.62×
pinch, return to fit, horizontal scrubbing and the full-screen handoff. TalkBack
was left off at the owner's request during these runs.

A read-only copy of 140 real captures (8 apps, 87 minutes, gaps included) was
loaded, time-shifted, into a disposable loopback server and into the sandbox
app's encrypted phone archive on a Pixel 7, so both sources replayed the same
moments. Nothing from it is published here.

Earlier per-source measurements (before the merge):

| Check | Phone copy | Server copy |
|---|---|---|
| Entry length | 2:06 | 2:06 |
| Player ready (140 captures) | 0.8 s (4 s before the sidecar) | 0.2 s |
| 4× for 6.3 s of wall time | +25 s | +25 s |
| Same 20-minute card offline / online | 0:34, same controls | 0:34 |
| Drag to the middle / end / tap to start | picture follows | picture follows |
| Delete one saved moment | 2:06 → 2:05 | (server delete) |

Before the time-lapse change the web player on the same data opened playing, showed 49 cross-fade animation
frames and no empty frame in 3 s, advanced 4.0 s in 4 s of playback, moved one
second per arrow key and fitted its control row at 412 px. The emulator replay
ownership check (secure dialog, a missing middle frame while dragging, delete,
recreation and bitmap disposal) passed on the new player.

Real data exposed one problem that synthetic fixtures had not: a play mark over
the picture coincided with a captured app’s own play button inside captured frames, so
the overlay was removed; the play control and a tap on the picture remain.

### Period playback and delayed delivery, 0.4.51

The Android and web lists and schedules group visits across apps into the same
balanced 15–30 minute periods. Long gaps, manual edits and long visits retain
their boundaries. Opening a period preserves access to individual visits. Both
players now use up to 64% of the viewport for the inline stage, label the time
scale 「縮時播放」 and briefly mark jumps across gaps of a minute or more.

- Pixel 7, Android 16 sandbox with the private sample above, loopback replay
  index deliberately delayed four seconds. With `galleryPinch`, `dayReplay`
  and `delayedReplay` set to `yes`, first pixels appeared 1.370 s after activity
  startup, while five uploads were marked pending during playback. The test
  paused the player. The delayed index extended 23.810 s to 25.435 s with the
  same bitmap still on screen and playback still paused. Playback, two-contact
  zoom, fit and scrubbing then passed. With the server stopped entirely the
  first picture appeared at 1.198 s and playback lasted 23.810 s.
- Online and stopped-server period checks exercised the larger stage, verified
  visible play and full-screen controls, performed accessibility zoom and fit
  actions, checked the seek node's spoken elapsed/total text, then tested the
  physical display with two injected touch contacts, drag and full-screen handoff.
  TalkBack remained off. These are action and node checks. The earlier 0.4.48
  speech results concern the old gallery only.
- Headless Chromium with the private dev API at 320, 390 and 1280 CSS pixels
  showed the same four periods. An 18-moment period decoded, played, paused,
  zoomed to 3.4× and back with two touch contacts, sought by keyboard, entered
  and exited full screen, restored focus after closing and resumed on reopening.
  In that build, reduced motion at 320 px suppressed playback even on an
  explicit Play action. The later explicit playback check below supersedes
  this behavior. No horizontal overflow occurred.
  After moving the time caption outside the interactive surface, axe reported
  zero WCAG 2.0 A/AA and 2.1 A/AA violations in the open inline panel at all
  three widths. This scan covers the panel only.
- Android 16 emulator replay ownership checks passed with a missing middle
  picture, secure confirmation, recreation and cancellation. The Web grouping
  regression uses 88 one-minute visits split 29/29/30 and checks overlaps,
  retained internal and trailing gaps, edit boundaries and input immutability.

### Direct period playback, 0.4.51

In 0.4.51, tapping a period card started playback and 「詳情」 opened its visits.
The current list and schedule open details from the card face. The adjacent
「回放」 button starts playback in one tap.
The header provides collapse and 資訊 opens the deletion action, leaving
the entire progress bar for seeking. Android shows pending uploads in
the caption and gaps on the clock strip. An unavailable remote index leaves a compact retry
control in the header. Day-list refreshes wait for collapse while the player
accepts late moments in place.

- Pixel 7 opened the card itself on the private development copy, both online
  and with the server stopped. Both runs found four periods, advanced playback,
  paused, enlarged the same bitmap 1.62×, returned to fit, scrubbed horizontally
  and retained position through full screen. The final full-screen edge inset
  was checked separately on the emulator.
- Android 16 emulator, `replayOwnership` with synthetic data. At a 200% app font
  scale and 260 dp available width, all five controls retained at least 48 dp
  width within the panel. A gated index appended a later moment after a
  one-second movie ended and playback continued. Adding only an earlier moment
  left it at the end. Appending while manually paused preserved the playhead.
- Chromium at 320, 390, 960 and 1280 CSS pixels exercised direct playback, detail
  access, focus return, zoom, seek, resume, full screen and cancellation of
  deletion. Scoped axe WCAG 2.0 and 2.1 A/AA scans of the player with its
  confirmation open in both layouts reported zero violations. At 960 and
  1280 px selecting the same period from the schedule also played it.

![Android 0.4.51 full-screen replay of the synthetic garden period](screenshots/android-replay-player-051.png)

## Screenshot storage efficiency

Measured on the same 140 real captures (mostly 1080×2424; SSIM against the stored
image):

| Format | 140 captures | Per capture | SSIM |
|---|---|---|---|
| Stored today (96 % JPEG q88) | 29.7 MB | 207 KB | reference |
| WebP lossy q80 | 15.0 MB | 105 KB | 0.985 |
| AVIF (avifenc q60) | 12.4 MB | 86 KB | 0.984 |
| AVIF, production FFmpeg 5.1 libaom 4:4:4 crf 26 (20-capture sample) | 41 % of stored | — | 0.984 |
| AV1 video of the sequence | 5.9 MB | 41 KB | ~0.99 |

On a Pixel 7, lossy WebP halved each capture (204 → 101 KB) but took 229 ms
instead of 162 ms to encode. The owner chose to keep the faster phone encoder
and let the server do the compression: the worker converts analyzed screenshots
older than a day to AVIF, four per batch (about one core-second each), replacing
a row only when the result is at least 10 % smaller. Run inside the production
image against real captures, the first pass stored four of them in 22 % of their
previous size, and the model path read an AVIF back as a 720 px JPEG. Freed
SQLite pages are reused by later captures; the database file does not shrink
without a separate `VACUUM`. Uploaded WebP replay images now keep their image
data (only metadata chunks are dropped) instead of being re-encoded to JPEG.

## 0.4.51 period player validation, Android 16 and Chromium

The same 20-minute garden note appears below in the two players. Both examples
are synthetic. The phone clip combines 22 saved and two queued moments. The web
fixture starts with 20 and receives four more while paused at twelve seconds.
The inline screenshots show playback in progress. Android is at the start
and Web has resumed at 0:12. The pause icon is the available action.

| Android inline | Web inline at 390 CSS px |
| --- | --- |
| ![Android synthetic period with pending count](screenshots/android-period-player-051.png) | ![Web synthetic period after the index update](screenshots/web-period-player-051.png) |

- Pixel 7 sandbox, time-shifted private sample, previous journal day. With the
  loopback development service available, the day player showed its first
  picture in 1.275 s and ran for 25.435 s of playback time. With the service
  stopped and forwarding removed, the corresponding figures were 1.139 s and
  23.810 s. Timing starts after Activity launch and day selection. Each run
  passed play, pause, two-contact zoom (1.91×), fit and horizontal scrub.
  Both period runs passed direct entry, zoom (1.62×) and full-screen position.
  TalkBack remained off on the phone.
- The Android 16 emulator ran with audio output disabled. In the sandbox,
  `-e synthetic yes -e periodFixture yes -e spoken yes` checked TalkBack
  binding and touch exploration before and after the interaction. The runner
  focused controls, requested visibility and sent double taps through Android's
  touch exploration filter for play, pause and collapse. It checked accessibility
  focus on the original card and its restored label. Scroll and custom zoom
  actions changed the progress, spoken position, zoom and fit. Google TTS
  recorded successful output for the TalkBack process during testing. No human
  listened to or rated the speech. TalkBack was turned off after the runs.
- The gated emulator suite checked natural continuation, earlier-only insertion,
  manual pause, cancelling the wait at the local end, and reopening at a
  bookmark beyond the initial local index. The waiting player shows 載入中…
  and accepts pause. The missing-picture test uses a multi-move drag after an
  intermittent failure with a single synthetic move. Three consecutive runs
  and a final run with availability hints passed.
- Both platforms jump one playback second for clips shorter than 15 s and five
  otherwise. Chromium verified a single index refresh from 5 to 6 seconds,
  preserving the selected picture and paused 3-second position. The private
  sample initially opened two empty periods before the first playable one.
  With availability hints the first play affordance opened an 18-moment period
  at all four widths (320, 390, 960, 1280). Both inline and full-screen
  confirmation panels passed the scoped axe scans again.
- Availability uses retained time ranges, excluding gaps. A candidate may still
  fail validation, expire, be deleted or fail an app or card-specific check.
  Offline replay can include queued captures up to 72 hours old. Saved copies
  remain bounded to 256 and 24 hours. A continuous ten-second cadence fills
  256 slots in about 43 minutes. The web player requires the server.
- A 200,000-byte synthetic image used less than 201,000 bytes for the phone
  archive and index before encryption, compared with 266,668 Base64 characters
  alone. The test checked byte identity, missing-index fallback, legacy JSON,
  destination isolation and retry through quarantine. New records decode from
  the authenticated buffer directly. Existing copies remain readable until
  expiry. The phone capture encoder and sampling cadence are unchanged.

### Reading speed, offline coverage and conversion throughput

The playback speed menu now offers 慢讀, 0.5×, 1×, 2× and 4×. Reading speed
gives every available moment two seconds. A 20-minute period with 24 captures
initially took six seconds at 1× and 48 seconds at reading speed. The
sparse-capture adjustment below increases the former to 24 seconds. A denser 20-minute
period with 120 evenly spaced ten-second captures takes 30 seconds at 1×.
Both clocks preserve capture identity when switching.

- Android 16 emulator and Chromium switched the synthetic period to reading
  speed at its midpoint, retaining the same picture at 0:24 of 0:48, then
  returned to the original playhead. Chromium also verified this on the
  private sample at 320, 390, 960 and 1280 CSS px. The scoped inline and
  full-screen confirmation scans still passed at all four widths.
- Pixel 7 passed the same paused-picture and position checks on both a period
  and the day player with the development service running and stopped. After
  dismissing the speed menu the runner waits for the popup input window to
  detach before pinching. Period zoom reached 1.62× and day zoom 1.91×.
  Full-screen position and horizontal scrubbing passed. Day readiness was
  1.291 s connected and 1.203 s offline. TalkBack stayed off for these runs.
- A unit test generated two hours of ten-second samples, pruned 720 saved
  copies to the newest 256 and checked four half-hour periods. Only the last
  two remained playable. The third period began 17 minutes 20 seconds before
  the first retained capture. Offline cards show the first and last
  matching times for such a clipped period after the lookup completes.
  Expiry clears that range.
- An isolated development worker processed a disposable copy containing 12
  time-shifted, already analyzed images with no provider configured. Four AVIF
  conversions completed in 5.43 s and eight by 34.97 s, with zero skipped.
  The second batch runs at 30 s if the first saves space before then. Eight
  conversions per 60-second maintenance window can cover six captures per
  minute when other work takes at most 20 s per cycle. App switches, slower
  encodes and analysis load can create a backlog. This is a single development
  cycle, with sustained production throughput still unmeasured.

![Web reading speed at the midpoint of the synthetic garden period](screenshots/web-reading-051.png)

### Scrubbing, short clips and unavailable previews

Both players show the target capture time to the second while dragging, even
if the decoder is still loading the picture. A detail entry reserves space for
a thumbnail only after a successful read. An empty result offers a fresh check.

- On Pixel 7 the sandbox checked the time cue during a horizontal drag and its
  dismissal on release. Both the period and day player passed online and with
  the development service stopped and port forwarding removed. Day readiness
  was 1.309 s and 1.150 s respectively on the final build. The same private
  sample and four periods were used before the grouping change below. Pixel 7 TalkBack stayed off.
- The Android emulator verified that cancelling a wait at the end kept the
  same capture after new footage arrived. A failed request followed by a
  retry restored the bookmarked capture without starting playback.
- Run `node scripts/fixtures/replay-continuation.cjs` with Playwright Core
  and Chromium (optional PLAYWRIGHT_MODULE and CHROMIUM_EXECUTABLE paths).
  The synthetic Chromium fixture verified automatic continuation, cancelling
  at the end, and an index arriving while the pointer held the slider.
  Web checks once per opening and waits up to four seconds at a natural end.
  Later responses may extend the timeline but cannot restart a paused clip.
- The four-width Chromium private sample regression passed again, including
  inline and full-screen confirmation, scoped accessibility checks, zoom,
  slow reading, resume, keyboard controls and details. Only synthetic data
  is used in the reproducible fixture.


### Balanced periods and reading controls on the latest build

The Web inline example shows 0:12 of 0:24 at 1×. The paused Web
reading example shows the same picture at 0:24 of 0:48. A typical ten-second interval
still takes 250 ms. Sparse moments in longer clips now stay up to one
second each. The 20-minute synthetic example uses 50-second intervals.
Neither capture cadence nor retention changed.

- Android and Web optimize cuts across each eligible run. The 15, 4, 12 and
  19 minute regression now yields 15, 16 and 19 minutes instead of stranding
  a 12-minute period. Original visits remain whole, so edits, large gaps and
  unsplittable records can still fall outside the target range.
- Pixel 7 sandbox, private development sample, saved copies enabled. The runner
  found three playable periods on the phone. From clicking the selected card
  to observing its first drawable took 204 ms with the loopback server and
  180 ms with that server stopped and forwarding removed. These are individual
  observations sampled every 75 ms, not frame presentation times. The separate
  day entry was ready in 1.273 s and 1.262 s respectively. The day replay ran
  for 50.442 s connected and 47.997 s offline on the adjusted clock.
- All four Pixel runs checked a paused 1080 × 2424 picture, switching reading
  speed without moving, two-contact pinch and fit, and horizontal seeking.
  Both period runs checked full-screen handoff. Decoder bounds still apply
  on smaller heaps and larger captures. TalkBack remained off. The earlier
  muted TalkBack test predates the caption row and explicit zoom button.
  The later emulator run below covers both.
- The emulator held two simulated server reads open at once. The player
  reached the following saved picture within three seconds while both gates
  remained closed. After 900 ms of buffering the player can skip to a ready
  picture, leaving the requests available for a later seek. This synthetic
  stall test does not measure cellular network performance.
- Android and Web place the app and capture time below the image and offer a
  focusable zoom control. Android also puts the pending count there. The
  synthetic Android test clicked the time row without collapsing the player
  and activated zoom and fit. The Chromium continuation fixture now also
  verifies keyboard and button panning, fit and an equal-size index rotation
  from A/B/C to B/C/D while paused on B. The private four-width Chromium
  regression passed again, including scoped axe checks in both layouts.

### Revisiting loaded pictures after a connection loss

The Android settings and opt-in prompt now explain how quickly continuous
capture can fill the saved-copy limit. At one picture every ten seconds the
256 slots cover about 43 minutes. Additional app switches can shorten this.
The retention policy and default-off switch are unchanged.

The web player still needs a server to open a period. While that player
remains open it reuses up to 24 MiB of compressed responses in memory.
Decoded pictures around the playhead use additional graphics memory.
When playback encounters an unavailable picture, it can now jump to a
later buffered picture. With none ahead, playback pauses and a button
returns to an already loaded picture when one is available. The browser's
online event retries a disconnected picture and keeps playback paused.

- In a 390 px Chromium viewport with the isolated private sample, the test
  delayed each image request by 150 ms. An 18-picture, nine-second period
  reached the replay button in 9.191 seconds from the first image request.
  With subsequent image requests blocked, all 18 pictures could then be
  viewed in reverse order. The request count stayed at 18. This measures
  one loopback run with added latency, without a bandwidth limit.
- The synthetic Chromium fixture now covers disconnected seeks, keyboard
  focus after returning to a buffered picture, retry on reconnect, and
  clearing the stage on close. At 90 responses padded to 300,000 bytes each
  the first picture required a new request while picture 13 was still
  available offline. A separate clock test crossed the 24-hour limit with
  the player open, verified advancement to the next picture, and removed
  the player when the last picture expired.
- Chromium also passed the four-width regression including the inline and
  full-screen scoped axe checks. This run did not cover mobile Safari or
  Android speech output.

### Full-screen reading, expiry and availability

- Android now transfers the magnification and the image point at the center
  of the viewport in both directions, clamping at the picture edges. The
  emulator opened the synthetic period, zoomed to 250%, scrolled down, went
  full screen, scrolled up and returned. Both transfers kept the center
  within two percent of each image dimension. When playback hid the controls,
  the stage grew to at least 90% of the window height. The full-screen
  image above shows the paused player with controls visible.
- Both players say 刪除這張 and ask for confirmation with the capture time.
  An initial axe run flagged a mismatch with the accessible name. After
  aligning the names, all four Chromium widths passed the scoped checks.
- The Chromium fixture held B open while A and C were available. Playback
  advanced to C after the 900 ms stall allowance. Seeking back while paused
  still showed B when released. The fixture also checked removal of the
  paused A during an A/B/C to B/C/D rotation, access to D, and expansion
  of the stage when full-screen controls hide.
- Android checks the app, destination, capture time and gaps before showing
  local availability. Unit tests cover differing apps in the same interval,
  a cross-app scope and a legacy file with an enqueue time in another
  interval. Playback rechecks permissions and contents. If a picture has
  disappeared, the empty inline player can recheck without collapsing.
- The Android emulator expired two pictures in sequence while paused,
  checked that the last drawable was cleared, and reloaded a new picture
  with the retry action. Production supplies a 24-hour expiry for saved and
  server pictures and a 72-hour expiry for queue-only captures. The day
  bookmark test checked identical keys across two changing request ends
  within one journal day and distinct keys for fixed ranges. At this point
  positions were in memory only. See the Android restoration test below.
- Pixel 7 sandbox, same adjusted private sample, three playable periods.
  The selected card produced its first drawable at the 180 ms observation
  in both runs (75 ms polling). Day readiness took 1.096 s connected and
  1.244 s after stopping the service and removing forwarding. All four runs
  passed reading speed, pinch, fit and horizontal seeking. Both period runs
  passed full-screen position checks. TalkBack stayed off. The name change
  after this device run was checked on the emulator and in Chromium.

### Reading the current picture and crossing gaps in an open replay

- With focus in the player, press I to request the capture time to the
  second and the app on screen. Android also offers 朗讀擷取時間與 App
  in the picture's accessibility actions. The progress control gives the
  time and app at the selected position. The two can differ during loading.
  The synthetic Chromium test held the second request open, requested the
  description of the first picture and focused the slider. It found
  09:00:00 and 09:00:10 respectively, both with the synthetic app name.
  Playback continued. A separate check activated the zoomed picture via
  a non-pointer click. The later zoom test below now keeps magnification
  while playback advances.
- On the muted Android 16 emulator, the synthetic period test ran with
  TalkBack and touch exploration enabled. Double taps played, paused,
  zoomed in from the caption row, returned to fit and collapsed the player.
  The test checked the focused name 刪除這張回放畫面 and the restored
  card focus. It invoked the picture description, progress and zoom actions
  through Android's accessibility API and checked the live region during
  playback. The emulator's accessibility settings were restored afterward.
  Pixel 7 TalkBack stayed off. No human listened to or rated the speech.
- When a network request stalls, both players briefly show how many
  pictures they skip. The Android emulator verified 略過 2 張 while two
  simulated requests remained blocked. In a 12-picture Chromium fixture
  the test loaded pictures near the end, sought to the start and blocked
  further image requests. Playback crossed the unbuffered stretch and
  reached picture 11. A paused seek into the gap stayed at the requested
  two-second position and exposed the error controls. Web still requires
  a connection to open a period. No new browser storage is used.
- All 12 synthetic Chromium continuation cases passed, as did the scoped
  axe checks at 320, 390, 960 and 1280 CSS pixels. These tests do not
  measure cellular throughput or mobile Safari behavior.

### Queue handoff, interrupted playback and resuming near the end

- Android reads pending screenshots directly, including captures marked for
  offline replay. For a synthetic 200,000-byte JPEG payload the upload envelope,
  lookup record and reservation together took under 268,000 bytes before
  encryption. There is no second copy of the pixels while waiting. After
  acknowledgement the saved image and header took under 201,000 bytes.
  The queue and archive coexist briefly while the new record is committed.
  These figures exclude filesystem allocation and encryption overhead.
- Unit tests follow a queue reference through rejection, retry and acknowledgement,
  verify that disabling or clearing retention prevents a later save, and check
  that a still-queued legacy picture survives the loss of its saved copy.
  The same 256 slots and 24-hour cutoff apply to reservations and copies.
  The queue retains its independent 72-hour limit and quotas.
- The server hint test checks app identity, the exclusive end time, gaps,
  cross-app cards and explicit image links. Validation in progress can still
  expose an entry before the worker finishes. Android's first local preview
  requires evidence on the phone. Closing a detail cancels its pending index
  wait and network poster work uses a separate executor. This cancellation
  was verified by code review only.
- The Android emulator blocked two remote reads with the next local picture
  available. A second case started with two local files that disappeared
  during playback and stalled both network fallbacks. In both runs the next
  phone picture appeared within three seconds, while both gates remained
  closed. A short synthetic expiry rechecked a paused queued picture when
  its shorter archive window ended. The queue still supplied that picture.
- Both players keep the selected speed for the next card. Magnifying pauses
  for reading. Pressing play keeps the zoom and pan on same-size captures.
  Normal playback still starts fitted on a new card. The Android emulator
  checked a zoomed and panned view across a picture change and reopened at
  2× speed. The Chromium test played through a picture change while zoomed,
  switched cards and changed from 2× to reading mode.
- Android paused at 23.7 s of 24 s in the synthetic test, saved the navigation
  bundle, cleared memory, restored it and reopened the last picture. Reaching
  the natural end cleared the bookmark. This exercises task state restoration
  without killing the process. Android can restore the speed and 32 relative
  positions if the system returns that task state. A fresh task has no such
  guarantee. Web resumed the same capture from 5.7 s of 6 s at 44 s in the
  48-second reading mode. Reloading the page still clears the in-memory marks.
- Pixel 7 sandbox with the isolated sample, three playable periods. The first
  drawable after the selected card click was observed at 182 ms connected and
  198 ms with the service stopped and forwarding removed. Day readiness was
  1.127 s and 1.073 s. These were single observations with 75 ms polling.
  Both paths checked pinch, fit, horizontal seeking and reading mode. Period
  runs checked full screen. TalkBack stayed off. The four Chromium widths
  passed scoped axe checks and all 13 synthetic continuation cases passed.

### Opening a saved day, uploads during playback and long recordings

- Android checks the existing encrypted day snapshot before requesting a
  fresh timeline. It verifies the current destination, snapshot scope and
  age, checks for a previously rejected key and overlays queued edits. The
  interim list identifies the saved timeline and only offers playback when
  it finds matching phone captures. A permanent request failure dismisses
  the cached preview. On the Android 16 emulator a synthetic saved card was
  available from the preview read without any HTTP request. The same read
  for a different destination returned nothing. This test exercises the
  preview reader, not the wall time from app launch.
- The emulator paused on the last queued picture at 23.7 s of 24 s. After
  a synthetic upload acknowledgement the saved picture remained selected,
  the pending count went from two to one and deletion became available.
  The other upload had no replay copy. Its acknowledgement removed that
  moment, shortened the clip to 23 s and cleared the pending message.
  A separate short expiry cleared the drawable of a mounted detail poster.
- A unit test recorded text at the first instant and the only screenshot
  ten seconds later, with no app session. The grouped local card's exclusive
  end was one millisecond after the picture. Both the hint and the player
  index included that last capture.
- A long activity still has one original record for editing. When the
  available captures span more than 30 minutes, choose 跳至時段 between
  the two clocks. Breaks of 15 minutes or more start a new run. Each run
  is divided into balanced spans of at most about half an hour, with each
  jump landing on the first actual capture in that span. Sparse runs can
  be shorter. Playback continues across the divisions.
- In the same synthetic 45-minute case on Android and Chromium the second
  choice sought to the capture at 09:22:30 and remained paused. Chromium
  repeated the jump in reading mode at 320 CSS pixels without horizontal
  overflow. All 14 synthetic Chromium continuation cases passed.
- Pixel 7 sandbox, isolated sample and TalkBack off. Polling every 75 ms
  found the first drawable 185 ms after a card click while connected and
  187 ms with the service stopped and port forwarding removed. Day readiness
  took 1.164 s and 1.174 s. The 4× check then sampled the day player after
  a seek. In 2,002 ms connected, the clock advanced 7,948 ms with 15 bitmap
  changes at draw time. In 2,001 ms disconnected it advanced 7,448 ms with
  14 changes. These are single samples from different available timelines.
  Capture spacing varies. This measures neither display refresh rate nor
  sustained throughput with dense captures. The offline clock ran below
  the requested 4× in this sample.
- Chromium at 320, 390, 960 and 1280 CSS pixels passed the scoped axe checks
  on the isolated sample. Those results do not cover the entire journal,
  mobile Safari or a human assessment of screen reader speech.

### Direct playback of long activities and mixed-source startup

- The list now offers direct playback ranges below a long activity on both
  platforms. Tapping the main card still opens the whole recording. Editing
  stays on the one original record. The number of parts is the duration
  divided by 30 minutes, rounded up. Half-open intervals share boundaries
  without duplicating the picture at the cut. The server supplies the
  nonempty part indices with its existing availability hint. Validating a
  capture can still delay playback. The phone computes its own availability
  for matching local pictures and ignores server hints in offline previews.
- A synthetic 45-minute card on the Android emulator had phone pictures
  only in the second half. Only that shortcut appeared. It was at least
  48 dp high, opened directly to a drawable and left the record unchanged.
  The Rust and Android tests include an image on the exact midpoint, a
  different app and a gap. Chromium at 320 CSS pixels showed both available
  choices with no image fetch before selection, requested only the second
  interval and kept the original card ID for explicit links. Collapse
  returned focus to that choice. The in-player jump menu is still available
  on the full recording.
- The paused Android player was given a mixed index with a remote first
  capture and local second capture. It drew the second as a preview while
  the first request was blocked. In one run the server responded before
  900 ms and the original start appeared. In another the player moved to
  the phone capture after the stall threshold. Releasing the request then
  left that picture paused. This simulates a service disappearing between
  viewing a detail and opening it. It does not simulate a cellular network.
- For an identified card extended from 20 to 22 minutes, both platforms
  tested that the bookmark key stays stable. A different ID or explicit
  part has a different key. A change of scope or grouping can still start
  a new position. The Android task and Web page lifetime limits still apply.
- The Web detail thumbnail now clears at its capture deadline without
  fetching a replacement. The synthetic Chromium test advanced the clock
  across expiry, checked the retry label and counted one image request.
  All 16 Chromium continuation cases passed.
- The Pixel 7 sandbox repeat saw the first drawable at 189 ms connected and
  187 ms with forwarding removed and the development service stopped. Day
  readiness was 1.161 s and 1.097 s. The connected 4× sample advanced
  7,530 ms in 2,002 ms with 15 draw-time changes. Offline it advanced
  7,632 ms in 2,003 ms with 14 changes. Both were below 4×. These are
  individual 75 ms readiness polls and two short playback samples. TalkBack
  stayed off. Scoped Chromium axe checks passed at the same four widths.

### Recovering a phone picture and measuring dense playback

- Android's synthetic period fixture opened a detail with a queued first
  picture and a saved second one. Acknowledging the first without retaining
  a copy replaced the cover bitmap and removed the pending label. The
  replacement uses the existing local index and does not issue a request.
  The detail now recalculates its duration at the earliest remaining
  deadline. A separate emulator check exercised the expiry callback,
  thumbnail removal and retry label.
- The Android emulator also held the first remote read open after a phone
  file went missing. The second phone picture appeared while paused. In a
  separate run, entering full screen during the opening preview selected
  that visible picture and kept it on return. At a disconnected final
  picture, playback stopped with the previous picture still visible. A
  failed retry kept it visible, then 查看已載入的 returned to its position.
  An early version incorrectly kept stale pixels during a manual drag to
  a missing capture. The original ownership test caught that regression.
  It now passes alongside the new automatic playback checks.
- A part bookmark uses the original start and part number, with the capture
  offset relative to the original activity on Android. It is used only
  inside the current part. Android checked the same key for the second
  part of a 45-minute activity extended to 46 minutes. Chromium reopened
  that part on the 09:30 picture even though its start moved from 09:22:30
  to 09:23. The full recording keeps an independent bookmark. All 16
  Chromium cases passed. The 2× zoomed playback check now observes canvas
  advancement on animation frames after a polling timeout on a 125 ms
  picture. Web bookmarks still end with the page.
- On the Pixel 7 sandbox, with TalkBack off, the instrumentation option
  `-e synthetic yes -e denseReplay yes` ran 256 distinct frame keys at
  ten-second capture intervals. Each read decrypted the same 249,633-byte
  synthetic 1080 × 2424 JPEG from app-private storage and decoded it again.
  A 64-second replay at 4× took 17.213 seconds in the first run. The player
  now ticks every 16 ms at 4× and recovers at most 16 ms of wall time after
  a brief local wait. It discards the rest of a stall. Two repeats took
  16.068 and 16.433 seconds. All three runs observed 255 bitmap changes at
  draw time. The longest observed gaps were 111, 82 and 89 ms respectively.
  Time to completion was polled every 20 ms. These are individual runs
  with one reusable input file, excluding indexing, network and real
  screenshot diversity. They do not measure display presentation or battery.

### Restoring a missing middle capture and reading activity context

- Android emulator, paused start. A saved position at 09:10 lay between
  the two phone captures at 09:00 and 09:20. The phone picture at 09:20
  appeared first. Releasing the delayed index restored the picture and
  accessible description at 09:10. In a second run, seeking back to 09:00
  before releasing the response kept the new position. Automatic restoration
  only targets an exact capture time. If its pixels cannot be loaded, the
  existing opening preview can still use a phone picture.
- Chromium, three synthetic pictures. The last request failed during
  playback. The player paused with 09:00:10 still visible and the progress
  control identified the unavailable 09:00:20 target. A failed retry kept
  the visible picture. Pressing I read its time, and 查看已載入的 returned
  to it. Explicitly seeking to 09:00:20 removed the old picture.
- On both clients the user can request the visible capture's time and app
  plus an activity description from the journal card. Only a single
  matching visit qualifies. The label 活動說明 introduces up to 60 code
  points of title and summary. Tests cover overlap, gaps, a different app
  and app-only records. This uses existing card text. It does not transcribe
  the screenshot, access analysis-only text, or send a new request.
- The Android period fixture checked the synthetic garden activity text
  in the polite live region. On the muted Android 16 emulator, TalkBack
  exercised the description action, play/pause, seek, zoom, delete focus
  and return to the card. Accessibility was restored to off. TalkBack
  stayed off on Pixel 7. No human evaluated speech.
- All 17 Chromium continuation cases passed. The long-visit case activated
  朗讀畫面資訊 by keyboard. With AXE_PATH set to axe-core 4.10.2, the
  fixture also scanned the player with that control focused and with the
  disconnected tail message present at 320, 390, 960 and 1280 CSS pixels.
  No violations were reported in those scopes. Mobile Safari and VoiceOver
  remain untested.

### A stalled index at the local end and window-filling Web playback

- On the Android emulator at 200% font size and 260 dp, a one-second phone
  replay reached its end while the next index was blocked. The test switched
  to full screen for 1.5 seconds and back. The four-second wait uses one
  deadline across both views. Before five seconds had elapsed from the
  first wait, both clocks showed 0:01 and 重新播放 was enabled. The later
  response extended the timeline without starting playback or leaving the
  phone picture. The network request keeps its own timeout.
- A separate forced index failure verified the existing control refresh.
  載入中… and 暫停 disappeared, both clocks showed 0:01 and 重新播放 was
  enabled before retry. Retry recovered the server-only bookmark.
- All 18 synthetic Chromium continuation cases passed. The fallback uses a
  modal dialog around the same player when the Fullscreen API is unavailable
  or rejects the request. Chromium's accessibility tree exposed the dialog
  and progress control and excluded two background buttons, including one
  added after opening. Both returned after Escape. Programmatic focus could
  not reach the background. Tab and Shift+Tab wrapped inside the player.
- Escape returned focus to the full-screen button on the same long-visit
  picture. Dismissing the player from the speed control left the underlying
  detail dialog open. Disposal and last-frame expiry released the page scroll
  lock. Scoped axe checks of the fallback player reported no violations at
  320, 390, 960 and 1280 CSS pixels. These checks do not cover Safari,
  VoiceOver or human speech evaluation.

### Preview order on resume and validated availability

- A local Android unit test queued 121 synthetic observations ten seconds
  apart. Only the bookmark at 19:40 in the 20-minute period retained its
  small index record. After listing filenames, the first record read was
  that index. The preview callback ran before any older envelope was read.
  The completed list was chronological. Marking the bookmark deleted skipped
  both that picture and the following capture for a different destination.
  The preview then selected the final eligible picture. Older filenames
  without capture times can still require scanning. This test measures read
  order, without timing Android storage or display.
- The Android emulator repeated the 20-minute period, long-visit shortcut,
  upload handoff, reading speed, zoomed playback and full-screen checks.
- Rust tests covered a 45-minute activity with a picture in each part.
  While the second picture awaited validation, only the first part was
  advertised. A card linked solely to the pending picture had no play hint.
  Validation restored the second part on the next timeline query. Android
  still checks for matching phone captures independently. A picture can
  expire or be removed between loading a card and opening its replay.
- The resumed-tail emulator check once failed on ACTION_SET_PROGRESS
  because the paused player's index was ready while its first picture
  was still decoding. The player now enables seeking when the index arrives.
  With the first read deliberately blocked, the accessibility action reached
  23.7 seconds in a 24-second clip. Restoring the task state selected the
  last capture, and playing to the natural end cleared the bookmark.

### Preview before a missing bookmark and short playback endings

- In the 121-observation Android unit test, another bookmark fell 30 seconds
  after the final phone capture. With its sidecar missing, the first two
  reads checked the absent metadata and then read that last envelope. The
  preview arrived before scanning the earlier captures. Deleting that
  candidate also skipped the next one for a different destination. The
  completed index retained chronological order. This tests record order,
  without measuring hardware latency or the cost of listing filenames.
- On the emulator, the player displayed an earlier phone picture while the
  local index was deliberately held back. A later full index could still
  restore the exact bookmark, including after a failed request and retry.
- Both clients now keep the elapsed and total clocks visible at the end
  and show 確認後續 between them while checking for more footage. The
  pause action becomes 取消續播. The wait now follows the clip duration,
  with a one-second minimum and a four-second maximum. This supersedes the
  fixed four-second wait above. The one-second Android case switched to
  full screen for half a second and back, then offered replay within
  1.45 seconds of observing the wait. In Chromium, replay was available
  within 1.8 seconds. Releasing a late index extended both paused timelines.
  All 19 Chromium cases passed.
- For an explicitly linked activity, the Android merge checks simultaneous
  captures against the IDs in the scoped server response. A different
  saved image with the same app and millisecond was excluded. The exact
  match, pending upload and phone-only instant remained available.
  A gated emulator check cleared the provisional picture before the linked
  image finished decoding. Before a response, or offline, the phone can
  only infer membership from the available time, app and gap information.
  No new list of server capture IDs is persisted.

### Playback during local indexing and cached card membership

- The Android player now receives the first five eligible phone captures,
  then thirteen, then batches growing by a factor of four. Each update
  contains the timeline so far. The full phone list can arrive before the
  server answers. A 121-observation unit test checked delivery after 5, 13
  and 52 records while older envelopes lacked lookup headers. In an emulator
  run the first two bitmaps appeared while the scan was held at five.
  Pausing there kept the selected capture as the seek range grew from
  2.5 seconds to 30.25 seconds with the server response still blocked.
- On Pixel 7, the sandbox fixture used 121 separate encrypted queue envelopes
  without sidecars, a single synthetic 249,633-byte JPEG repeated at ten-second
  intervals, and no replay network requests. A random test prefix kept the
  envelopes out of normal sync. Each comparison used the same records in
  both modes. Timing started at mounting the in-card player. The first two
  distinct bitmap objects and the enabled, visible seek bar were observed
  in draw callbacks. The scan time came from the index worker. These
  measurements exclude opening the day, fixture setup and display presentation.
  TalkBack stayed off.
- The initial full-scan comparison exceeded the original 10-second fixture
  timeout. With a 30-second limit, the first version that started at thirteen
  records drew the second picture at 1,353 ms. Starting at five drew the
  second picture at 904 ms in a subsequent development run. The final
  fixture also measures when the progress bar becomes usable.

| Trial and run order | First draw (ms) | Seek enabled (ms) | Second draw (ms) | Full scan (ms) |
| --- | ---: | ---: | ---: | ---: |
| A1, wait for all records | 237 | 11,925 | 12,203 | 11,904 |
| A2, start at five | 183 | 283 | 727 | 8,368 |
| B1, start at five | 236 | 336 | 847 | 8,492 |
| B2, wait for all records | 283 | 12,302 | 12,583 | 12,279 |

- These are individual observations with warm files and one repeated image.
  The full scan still costs seconds in this deliberately old format. A
  provisional slider covers only indexed captures. Its range grows during
  playback. Neither energy use nor performance with diverse screenshots
  was measured.
- The authenticated Android timeline now asks for card-specific exclusions
  for validated replay images known to be outside an explicit link set.
  Rust tests cover same-time collisions, other times and apps, two linked
  pictures, an unverified picture and the exclusive end. Android tests
  applied the hint to offline card availability, index, preview and full
  record reads. Another activity and whole-day playback retained the image.
  The export test checked removal of the digest without altering the cached
  day. This supersedes the previous limitation for known conflicts on
  refreshed days. Older snapshots, omitted hints and phone-only pictures
  still rely on local scope checks. The two client/server tests used
  synthetic inputs separately.

### First usable card, short clips and zoom during playback

- One verified capture now enables the Android playback controls. The next
  updates arrive at 2, 3, 4, 5, 13, 52 and then four times the preceding
  batch size, followed by the complete index. This supersedes the five-picture
  start above. A provisional clock says 目前可播. The progress node reports
  the available duration. The emulator held the scan at one picture, checked
  that seeking and pause were enabled, released the second picture, paused
  there and extended the range to 30.25 seconds without moving the selected
  capture. The provisional label cleared when the final index arrived.
- The initial Android day read checks the small indexes and one older
  envelope first. If necessary it tries larger groups until a playable card
  is found. That snapshot omits coverage times until the full pass verifies
  both ends. Refreshing the day waits for an open inline player to close.
  Unit tests cover zero through four eligible pictures among 121 legacy
  records, including two unrelated envelopes before the first match.
- Pixel 7 sandbox, TalkBack off. Each trial used a 20-minute synthetic day
  card and 121 encrypted envelopes without sidecars, with capture times in
  their names and the same 249,633-byte JPEG as above. In the sparse trials
  only the first two belonged to the card's app. The harness began timing
  at LocalTimeline.render and mounted the player automatically on receiving
  a playable day. The control run waited for both the complete day and the
  complete local playback index to enable playback. The first picture could
  still draw before playback. All values below are cumulative milliseconds
  from the start of the day read. The last column measures the player index.

| Eligible pictures and order | Mount | Seek enabled | First draw | Second draw | Index complete |
| --- | ---: | ---: | ---: | ---: | ---: |
| 121, full scan first | 334 | 12,341 | 558 | 12,619 | 12,316 |
| 121, progressive second | 175 | 295 | 372 | 951 | 8,712 |
| 2, progressive first | 142 | 277 | 388 | 1,344 | 8,423 |
| 2, full scan second | 12,064 | 24,054 | 12,290 | 25,066 | 24,040 |

- This includes the local day reader and player. It excludes app launch,
  server snapshot retrieval, usage collection, list layout, a human tap
  and physical screen presentation. Each row is one warm observation.
  The video clock holds each picture for a second in a two-picture clip.
  Opening an older day and playing immediately can still run two scans
  concurrently. Until indexing finishes, seeking reaches only verified
  captures. A match near the end of many unrelated legacy envelopes can
  take longer to discover. These trials do not measure battery impact.
- On the emulator, playback at 2.5× magnification kept the panned reading
  position across 160×320 and 80×160 pictures, then retained magnification
  and bounded the position on a 320×160 landscape picture. The accessible
  zoom state remained 放大至 250% and the fit button restored the full image.
  The separate period test also passed full-screen pan and zoom, two upload
  handoffs and direct playback of the second part of a long activity.
- The Rust HTTP route and Android unit tests now share a synthetic day
  response with relative timestamps. Two verified images share one app
  and millisecond. Only one is linked to the card. An authenticated
  in-process request with the Android header produced the fixture after
  adjusting timestamps. Without that header the response omitted the
  exclusion. Android stored the fixture through JournalSnapshotCache,
  reopened it and excluded the other picture from the card while retaining
  it for the whole day. The Android test uses an in-memory file substitute.
  A live network and the Android keystore are outside this contract test.
  Old snapshots and phone-only images still have the limitations above.

### Sparse tail, verified handoff, simultaneous captures and touch information

- Reversed the sparse fixture so the first 119 envelopes belong to a
  different app. With missing lookup headers Android now checks both ends,
  expanding the search if needed. An early day snapshot gives the player
  a provisional starting time. A bookmark has priority. The player still
  checks the destination, app, gaps, exclusions, deletion marks and expiry.
  The full day drops the hint and reports actual coverage. In the unit
  cases with only the last one or two pictures eligible, the day found a
  playable card within three envelope reads. Two matching pictures at
  the end produced two playable updates on the first two player reads.
- The following Pixel 7 trials use the synthetic setup above with
  `-e synthetic yes -e denseReplay yes -e legacy yes -e sparse yes -e tail yes`.
  Trial B also sets `-e progressiveFirst yes`. All columns are cumulative
  milliseconds from the start of the local day read. The comparison mode
  waits for full scans and begins the player scan at the range start.

| Last two of 121 eligible | Mount | Seek enabled | First draw | Second draw | Index complete |
| --- | ---: | ---: | ---: | ---: | ---: |
| A1, full scans | 12,355 | 22,153 | 22,185 | 23,187 | 22,145 |
| A2, progressive | 302 | 487 | 620 | 1,588 | 8,477 |
| B1, progressive | 281 | 462 | 540 | 1,551 | 8,218 |
| B2, full scans | 12,214 | 22,959 | 22,992 | 23,984 | 22,950 |

- An earlier probe that waited for the four-record step to check the tail
  drew the second picture at 2,058 ms. The table uses the first-step probe.
  These are warm, automatically mounted trials with a repeated JPEG.
  TalkBack stayed off. A match in the middle of a large unindexed range
  can still take longer. An early picture at the tail can precede discovery
  of older matching pictures. Those become seekable when verified. The
  player keeps the current picture as the range grows.
- Upload consent and an acknowledgement cannot supply a readable server
  image ID. The scoped index must list it. In the emulator, acknowledging
  a consented upload with no retained copy or validated replacement removed
  that moment, updated the count and replaced the detail cover with the
  remaining phone picture. A separate test blocked the queue read during
  acknowledgement. With no verified replacement the player made zero
  remote reads before a manual refresh. Once listed, the replacement was
  read once. With verification already known it was read once without a
  refresh. These are controlled index and reader callbacks. Actual worker
  delay and mobile network transfer time were outside this test.
- With two pictures at the same millisecond, the Android test selected
  the second, round-tripped task state, checked the reversed list and
  removal of that ID, then delivered only the first picture before the
  complete index. The paused position moved to 500 ms on the second
  picture. Only tied positions need an extra digest in task state.
  Chromium reopened on the second picture and fell back to the first
  when the second was removed. Web navigation remains in page memory.
- The updated Web samples show 資訊 beside 放大. At 320 px a simulated
  touch opened the visible capture time, app and matching journal activity
  description. The button met 44 by 44 CSS pixels. Enter collapsed and
  reopened the text, and changing pictures cleared it. The expanded text
  is available to accessibility services. Opening it pauses playback so
  the viewer can read it. I still requests an announcement without pausing.
  All 20 Chromium continuation cases passed, including the player-scoped
  axe checks at 320, 390, 960 and 1280 px. Mobile Safari and real speech
  quality remain unverified.

### Sparse middle, automatic return after validation and Android picture information

- The day reader uses local observations for the same app to prioritize
  candidate times with files. It checks the edges and then bisects the
  unindexed range. The observations and filenames only influence read
  order. A conflicting app in the encrypted envelope still fails the check.
  With one matching picture at offset 60 of 121, the day test needed at
  most six envelope reads to offer playback. With an earlier text-only
  observation and a matching observation at offset 17, 77 or 103, it
  needed at most two. A false hint yielded no playback action.
- Pixel 7 sandbox, same warm setup as the preceding tail test, using
  `-e synthetic yes -e denseReplay yes -e legacy yes -e sparse yes -e middle yes`.
  Only records 61 and 62 matched. Times below are cumulative milliseconds
  from the local day read through automatic player mounting and drawing.
  B and C set `-e progressiveFirst yes`. C followed the additional
  filtering of text-only observation times. This fixture had no observation
  hints, so all three pairs exercise the search without those hints.

| Middle two of 121 eligible | Mount | Seek enabled | First draw | Second draw | Player index complete |
| --- | ---: | ---: | ---: | ---: | ---: |
| A1, full scans | 12,224 | 22,582 | 16,818 | 23,603 | 22,570 |
| A2, progressive | 764 | 902 | 1,012 | 1,992 | 8,857 |
| B1, progressive | 759 | 1,017 | 1,127 | 2,141 | 9,903 |
| B2, full scans | 12,346 | 23,635 | 17,864 | 24,659 | 23,625 |
| C1, progressive | 620 | 848 | 958 | 1,937 | 9,209 |
| C2, full scans | 12,221 | 23,590 | 17,538 | 24,624 | 23,581 |

- The comparison waits for the complete day before mounting and the
  complete player index before enabling controls. Its poster can appear
  before controls. The same 249,633-byte JPEG was repeated in encrypted
  envelopes. These observations exclude cold launch, usage collection,
  actual list layout, human interaction and display presentation. Pixel 7
  TalkBack stayed off. An arbitrary isolated match with no sidecar or hint
  may still require a full scan. Seeking covers the verified range so far.
- When a consented upload leaves no retained or validated copy, Android
  removes the pixels immediately and keeps the paused target. The open
  player checks the scoped index after 750 ms and, if needed, after another
  2.25 s and 6 s. One lookup serves the batch. A new receipt can start a
  new retry budget. Errors stop automatic retries. Manual refresh remains
  available for slower validation. The emulator's first successful lookup
  listed a different ID at the same time and app. No image read followed.
  The second listed the correct ID, which restored the picture once while
  paused. Backgrounding before the first lookup produced zero requests
  over one second. The test also covered manual refresh and an already
  verified replacement. These controlled callbacks do not measure worker
  lag, mobile connectivity or a real server transfer.
- The Android samples now show 資訊 beside 放大. The emulator opened and
  closed the protected app's picture information dialog and checked the
  visible capture's app and matching activity title and summary. Opening
  pauses playback. The original accessibility action still works during
  playback. At 260 dp and 200% font scale the five transport controls
  and both picture actions were at least 48 dp wide within the panel.
  The dialog uses the app's screen protection setting. The description
  comes from the journal activity, without OCR. Human speech quality
  and mobile Safari with VoiceOver remain unverified.

### Grouped cards, reading speed and returning to the player

- A grouped period now passes the earliest verified member time to the
  phone reader. In the Android unit test, a 20-minute period had two
  activities with 59 unrelated legacy queue files in the gap and one
  eligible capture in the second activity. Both the preliminary day and
  the completed day located the poster on the first envelope read after
  opening the group. This counts reads in memory. The Pixel 7 timings in
  the preceding section measured a single activity.
- The Android emulator restored 23,700 ms of a 24,000 ms replay from
  saved task state. Another test paused 700 ms into the second of two
  simultaneous captures in reading mode, saved and restored task state,
  then opened at normal speed. The first picture arrived alone. The
  completed index moved to the second picture at 850 ms, preserving 35%
  of its hold. Chromium reopened a 5,700 ms position at 45,600 ms in
  reading mode, then returned to 5,700 ms at 1×. Fractions apply only
  to matching captures. No additional browser storage or phone database
  is used. A page reload or new Android task can still lose the position.
- Both clients show 每張 2 秒 in reading mode, with priority given to
  status feedback and chapter selection. That build used separate
  delete and collapse controls. At 320 CSS pixels the
  Chromium test activated the named delete icon by touch, cancelled
  and verified focus return. All 20 Chromium cases passed, including the
  player-scoped axe checks. Android retained the confirmation dialog and
  the accessible name for a single picture. The period test checked
  both speed labels without changing the paused picture.
- The emulator backgrounded the player before the first scheduled
  validation. After one second with zero lookups, returning to the
  foreground restarted the check. The first result contained a different
  ID and triggered no pixel read. The second restored the verified picture
  once and kept the player paused. This exercises the player callbacks
  with a controlled index, without a live worker or process termination.
- The worker has a one-minute maintenance interval and validates up to six
  pending images per pass. For an open foreground replay, two additional
  checks after 20 and 36 seconds extend the original three checks to
  65 seconds of total scheduled delay per batch. The unit test checks
  the initial delay, total budget and five-attempt cap. Request time and
  background time can extend elapsed time. Backlogs, errors or slower
  worker runs can still require manual retry. Credentials, card membership,
  expiry and consent remain mandatory.
- The Android emulator opened the second part of a synthetic 45-minute
  activity, paused at 2,350 ms, zoomed in and opened full screen. A
  requested landscape rotation recreated the Activity. The test rebound
  the same synthetic card and loopback credentials in memory. The player
  reopened full screen, enlarged and paused at 2,350 ms. The picture
  occupied at least 80% of the window height with transport controls to
  its right. This run also exercised an index failure during dialog
  setup. The player now defers control updates until those views exist.
  Reopening requires a matching playable period or part on the returning
  timeline within 30 seconds. It does not cover standalone detail or
  day players. The test did not rotate a playing video, kill the process,
  contact a live service or use a physical phone.
- In Chromium at 844 × 390 CSS pixels, the fallback full-screen player
  kept the picture at least 312 pixels high, with the transport row inside
  the viewport on its right. Both landscape samples use synthetic data.
  The web sample uses a simulated index and the CSS full-screen fallback.
  One Chromium suite run timed out waiting for the visible picture's
  description during a simulated stall. The full rerun and three further
  isolated runs of that case passed with unchanged timeouts.
- On the muted emulator, TalkBack exercised play and pause, elapsed-time
  updates, zoom, the single-picture delete control's focus and focus
  return. Accessibility settings were restored afterward. This checked
  actions and focus, without a listening assessment. Pixel 7 TalkBack
  remained off.

The Android example shows a paused, enlarged picture after rotation.
The simulated server could not answer the index request, so 重試載入
is available under 畫面資訊 to check for other pictures. The two
pending uploads have a separate count.

![Android landscape after restoring a zoomed period with two queued pictures](screenshots/android-landscape-051.png)

The Web example shows an enlarged picture paused at the midpoint.
The simulated index loaded successfully, so there is no retry action.

![Web landscape playback with side controls](screenshots/web-landscape-051.png)

### Sharing legacy lookups and moving around a magnified picture

- The Android day reader and the player on that screen now share a
  bounded in-memory index for up to 512 verified records missing their
  encrypted lookup files. Cached metadata includes the destination scope,
  file reference, time, app and capture ID. Another screen starts fresh.
  Concurrent first reads can still overlap. Every pixel read authenticates
  the source again. Tests cover destination changes, time windows,
  expiration, missing files and changed consent. With zero to four
  matches among 121 old records, indexing again after one complete
  player scan needed zero further full envelope reads. This count
  excludes image decoding and the search for lookup files.
- Repeated the Pixel 7 middle-pair experiment with a fresh metadata
  index for each run. Both modes shared verified lookups within that
  run. A ran progressive first, B ran full scans first. As above, these
  are cumulative milliseconds from the local day read with automatic
  mounting. The captures were 121 encrypted copies of the same synthetic
  249,633-byte JPEG, with matches at offsets 60 and 61. The phone run
  preceded the final styling and edge states for the pan buttons.

| Middle two eligible | Mount | Seek enabled | First draw | Second draw | Player index complete |
| --- | ---: | ---: | ---: | ---: | ---: |
| A1, progressive | 591 | 704 | 839 | 1,806 | 4,057 |
| A2, full scans | 11,866 | 12,074 | 12,163 | 13,157 | 12,063 |
| B1, full scans | 12,168 | 12,353 | 12,441 | 13,434 | 12,340 |
| B2, progressive | 690 | 799 | 910 | 1,901 | 4,799 |

- The progressive runs started drawing before the full player index
  arrived. The two full-scan controls still waited for the day scan.
  A first lookup with no observation hint can still require reading
  every older file. These warm samples exclude app startup, physical
  taps, display presentation, mobile networking and battery use.
- The Android speed control now shows a menu arrow including in reading
  mode. When zoomed, both clients show four named pan buttons. The
  emulator moved down twice, verified the bottom edge disabled further
  downward movement, checked the opposite direction and hid the row
  on returning to fit. Chromium kept keyboard focus at the edge and
  re-enabled movement after going back up. The muted TalkBack check
  passed play, pause, progress, zoom, delete focus and focus return.
  Pixel 7 TalkBack stayed off.
- The earlier Chromium stall timeout recurred under load. The test now
  advances a controlled clock into the interval between the 400 ms
  spinner and the 900 ms skip. It checks that the visible picture
  description names 09:00:00 while the playhead targets 09:00:10,
  advances through the skip, then seeks back and releases the delayed
  response. Three isolated runs passed. The production delays are
  unchanged.
- A second Android day preview can now expose more playable visits
  before the final range pass. After the first preview the reader adds
  up to 12 candidate files near the middle and edges of missing visits.
  The list skips this intermediate redraw if a player is already open.
  In a two-visit unit test, the first of 240 legacy records matched
  the first visit and only record 181 matched the second. Both visits
  were marked playable within six envelope reads. An isolated match
  outside those probes can still wait for the final scan.
- The emulator seeded a bookmark at 09:10 between two phone pictures
  at 09:00 and 09:20. When a restored player received the phone index
  followed by a connection failure, it showed the 09:20 picture zoomed
  and paused in full screen. After leaving full screen, retry restored
  09:10. This test injects recreation state and a connection failure.
  The separate orientation test above recreates the Activity.
- An interrupted lookup after upload can now use the remaining attempts
  in the same five-check budget. In the emulator a simulated socket
  timeout produced zero image reads. The second lookup returned a
  matching validated picture, which appeared once, still paused.
  The policy test excludes HTTP 401 and 429, TLS handshake errors and
  malformed data from this retry path. This does not measure real worker
  delays or connectivity.
- A grouped cross-app period still covers the union of recorded times,
  omitting gaps. An individual linked activity in Details still uses
  its specific capture links. A picture inside a grouped time range may
  therefore appear in the period but not in an individual activity.
  Reopening after rotation is limited to periods and their shortcuts.
  Standalone day and detail players still require reopening manually.

### Stable playback as pictures arrive and rotation outside a period

- Reproduced two duration jumps in the earlier web clock with ten-second
  captures. Appending a fifth picture shortened the clip from 4 to 2.5
  seconds. Appending a thirteenth shortened it from 6 to 3.25 seconds.
  Both clients now hold each of the first four pictures for one second.
  Each later picture uses the preceding capture interval divided by 40,
  rounded up to a whole millisecond and bounded to 125–1,000 ms. This
  makes the opening slower on dense clips. Reading mode still holds
  every picture for two seconds.
- Android and web tests append one through 256 ten-second captures and
  check all earlier start times. The two transitions now extend playback
  from 4 to 4.25 seconds and 6 to 6.25 seconds. Inserting a picture into
  the mixed burst, simultaneous and long-gap sample never shortened the
  total. Insertions can still shift later start times. Expiry, removal
  and corrections to membership can shorten a clip.
- In Chromium, reopening at 8,700 ms, switching to reading mode and
  switching back gave 45,600 ms and 8,700 ms on the same picture.
  Android restored the second of two simultaneous captures at 1,350 ms,
  35% into its hold. The web samples above now use the same 07:40
  capture time as the Android example. The 24 pictures spaced 50 seconds
  apart still play in 24 seconds, or 48 seconds in reading mode.
- Two warm Pixel 7 sandbox runs at 4× took 17,302 and 17,342 ms for the
  new 67-second clock (ideal 16,750 ms). Both observed 255 bitmap changes
  across 256 frames that reread one encrypted 249,633-byte synthetic JPEG.
  Longest observed draw gaps were 268 and 258 ms. The opening holds are
  250 ms each at this speed. These runs preceded the standalone rotation
  change. They measure draw callbacks, exclude startup and cannot establish
  presentation timing, diverse-image performance or battery cost. Pixel 7
  TalkBack stayed off.
- Android can now reopen a standalone day or activity player on rotation
  in addition to periods and segments. It rebuilds the day range or
  matches an activity from the new list. The short-lived request carries
  navigation state only, expires after 30 seconds and is discarded on
  user interaction or navigation away. The destination and scope must
  match. Closing the restored standalone player returns to the timeline.
  The underlying details sheet does not reopen. A new task or web reload
  can still lose the bookmark.
- The emulator recreated the Activity on orientation changes. The
  45-minute activity's segment reopened paused at 2,350 ms in zoomed full
  screen. The standalone activity and day cases both reopened paused at
  5,350 ms with zoom. The fixture rebound an in-memory loopback connection
  and invoked the restore path with synthetic scopes after recreation.
  It rejected both a different destination and a different scope. This
  leaves automatic lookup against a real journal, rotation during active
  playback and process death unverified.
- Passed 199 Android unit tests, assembly, lint, the emulator ownership
  and period checks, web timeline tests and 20 Chromium cases. The
  Chromium gap case initially missed the 250 ms picture after a skip.
  It now observes the canvas on animation frames. Rust formatting,
  clippy with warnings denied, tests (115 passed, one ignored) and audit
  (six allowed warnings) passed. Human speech comprehension, mobile
  Safari and VoiceOver, cellular connections and cold startup remain
  outside these checks.

### Reading the progress bar and stepping through dense captures

- Sampled the center of the remaining track against the surrounding
  background in the synthetic PNGs. In the earlier inline samples the
  Android and Chromium ratios were 1.08:1 and 1.13:1. Android full screen
  measured 1.35:1. The replacement opaque track measures 3.60:1 against
  the light panel and 4.50:1 against the dark stage. Played and remaining
  portions measure 3.41:1 against each other inline and 3.67:1 in full
  screen. Both use a 4 dp or 4 CSS pixel line inside the existing 48 dp
  or 44 CSS pixel control. Web retains the platform slider in forced
  colors. The samples cover Android and Chromium in ordinary colors.
- In this earlier build both clients put collapse on the left and deletion
  on the right, with the title between them. Android used 重試載入 for a
  failed lookup. The current controls are documented under Picture information,
  zoom and playback below.
  At 260 dp and 200% text the Android fixture checks the pending count
  fits on one line and the capture time survives truncation of a long
  app name. The full name is available from 資訊. Chromium checked the
  separation of the actions at 320 CSS pixels and cancellation of a
  deletion. The speed menu now explains 慢讀 as two seconds per picture.
- With the progress control focused, Left and Right pause and move one
  picture at a time. The jump buttons and J and L still move by one or
  five seconds. On the 10-second capture sequence, both fixtures stepped
  forward to index eight, then back to index seven at 3,500 ms. The
  Android fixture dispatches D-pad key events to the progress control.
  Chromium sends arrow presses to the focused slider.
- The opening now eases into dense playback. At a ten-second capture
  interval, successive holds are 1,000, 750, 550, 400, 300 and then
  250 ms. This replaces the abrupt change from 1,000 to 250 ms at
  picture five. Appending the fifth and thirteenth pictures extends
  2.70 to 3.00 seconds and 4.75 to 5.00 seconds respectively. Tests
  retain the one-through-256 prefix checks. A separate deterministic
  Node run inserted a picture into each of 11 gaps in 10,000 generated
  sequences without shortening any clip. The web resume case now maps
  7,450 ms to 45,600 ms in reading mode and back. Android resumed 35%
  into the second simultaneous picture at 1,219 ms.
- Repeated the Pixel 7 sandbox test with the 65,750 ms clock. At 4×,
  two runs took 17,046 and 16,490 ms against an ideal 16,437.5 ms.
  Both observed all 255 bitmap changes. Longest draw gaps were 262
  and 260 ms. As above, the fixture rereads one encrypted synthetic
  JPEG. These runs preceded the D-pad and retry label changes.
- A successful web index check now schedules one more check 12 seconds
  later while the player stays open. This does not extend the wait at
  the end of playback. A controlled Chromium clock returned the same
  two pictures on the first check and a third picture on the second.
  The paused 1,000 ms position remained intact as the duration grew
  from 1,750 to 2,300 ms. Right selected the new picture. Advancing
  another minute produced no third check. Validation after the second
  check can still require reopening. This fixture uses simulated
  responses and does not measure worker delay.
- Passed 200 Android unit tests, assembly, lint, the emulator ownership
  and rotation fixtures, web timeline tests and 21 Chromium cases. The
  replacement case now seeks to the midpoint of the revised second hold.
  The initial attempt at the D-pad fixture failed to compile and an older
  instrumentation run was interrupted by reinstalling. Both fixtures
  passed with the corrected build. The muted emulator TalkBack run passed
  playback, progress, zoom and focus checks. Accessibility settings were
  restored. Pixel 7 TalkBack remained off. Rust formatting, clippy with
  warnings denied, tests (115 passed, one ignored) and audit (six allowed
  warnings) passed. Cold startup, battery use, mobile Safari and VoiceOver,
  human speech comprehension and cellular performance remain unverified.

### Finding offline playback and measuring the first two pictures

- 回放與相簿 on the Android timeline now shows whether 離線回放 is on.
  Selecting that entry goes through the same confirmation as the
  advanced settings switch. Canceling on the unpaired emulator left
  both recording and offline retention unchanged. Enabling retention
  applies to future captures. It leaves recording permissions alone and
  cannot recover an earlier upload. Eligible queued pictures can play
  with either setting. Saving remains opt-in with the same 24-hour and
  256-picture limits. At ten-second intervals, 256 pictures cover about
  43 minutes. App switches can shorten that span. A recent offline day
  with cards but no playable picture now points to this setting.
- The Android heading and 重試載入 move onto separate rows when space
  runs out. With a late lookup failure at 260 dp and 200% text, the
  emulator checked that both labels occupied one line each, without
  ellipses or horizontal clipping. The retry button was at least 48 dp
  wide and the retry completed. This covers the inline heading, not
  arbitrary activity names in full screen.
- Android and Web label the selected rate as 縮時 1×, 縮時 2× and so
  on when the progress row is free. The rates apply to the time-lapse
  clock. They do not imply a fixed ratio to wall time. The reading
  mode shows 每張 2 秒. Waiting, gap and chapter cues keep priority.
- In the Pixel 7 sandbox, a 256-picture playback test cycled eight
  times through 32 distinct synthetic light and dark images. Portrait
  and landscape sizes were 810 × 1818, 1080 × 2424 and 1920 × 1080.
  Alternating lossless WebP and quality-88 JPEG files ranged from
  54,070 to 217,921 bytes. Each frame read, decrypted and decoded its
  input. Two 4× runs took 16,467 and 16,474 ms for 65,750 ms of playback
  (ideal 16,437.5 ms). Both observed all 255 changes. The longest
  intervals between observed changes were 266 and 258 ms. This
  measures a programmatic Play through the end of the clock with
  draw callbacks. It excludes indexing, startup and physical display
  latency. These runs preceded the heading and menu changes. Pixel 7
  TalkBack stayed off.
- A clean, unpaired Android 16 emulator sandbox seeded 121 different
  encrypted synthetic captures with their indexes and a single
  20-minute activity. Two separate instrumentation processes launched
  the normal timeline, checked for the playable card every 75 ms and
  activated it programmatically. Times below are in milliseconds from
  Android process start, except for the final column. Each run also
  required the complete 32-second seek range. The fixture removed its
  records after each pair of runs.

  | Build and run | Activity launch requested | Card clicked | First draw | Second distinct draw | Click to first draw |
  | --- | ---: | ---: | ---: | ---: | ---: |
  | Before speed labels and day note, 1 | 94 | 1,804 | 2,072 | 3,014 | 268 |
  | Before speed labels and day note, 2 | 131 | 1,409 | 1,546 | 2,555 | 137 |
  | With both changes, 1 | 104 | 1,610 | 1,883 | 2,847 | 273 |
  | With both changes, 2 | 209 | 1,572 | 2,010 | 3,011 | 438 |

  These observations include instrumentation startup, safety checks
  and a read of the encrypted fixture marker before launching the
  activity. Each process was new. The OS and filesystem caches were
  warm. The sample is too small for a comparison between builds. It
  does not cover a cold phone boot, a user's touch, a missing legacy
  index or cellular conditions.
- Passed 201 Android unit tests, assembly, lint, emulator ownership
  and period fixtures, Web timeline tests and all 21 Chromium cases
  including player-scoped axe checks. The emulator became unavailable
  on an earlier installation attempt. Reopening the same AVD and
  reinstalling succeeded. The muted emulator TalkBack run covered
  play and pause, progress, zoom and focus return. Accessibility was
  restored to off. Rust formatting, clippy with warnings denied,
  tests (115 passed, one ignored) and audit (six allowed warnings)
  passed. Human evaluation of speech, mobile Safari and VoiceOver,
  real-device cold startup and battery cost remain unverified.

### Reopening a saved picture in another process

- With 離線回放 enabled, Android keeps a single encrypted resume
  position for a saved picture. Leaving the player or moving it to
  the background queues a write off the main thread. The saved file
  must still exist when the write runs. The point identifies the
  destination and scope by digest and carries the capture offset,
  fraction through its hold, optional tie digest, local archive
  filename and expiry. It grants no access to pixels. Reopening the
  same card still runs the ordinary index and picture checks.
- The unpaired emulator seeded 121 indexed encrypted synthetic
  pictures on a 20-minute card. One process paused at 16,125 ms,
  halfway through the 58th picture captured 570 seconds into the
  period. It closed the card and waited for the write to finish.
  In another process, the in-memory bookmark was absent before
  startup. Launch restored the offset and fraction. The first draw
  with a bitmap on the reopened card had the playhead on picture 58.
  Deleting the synthetic copies also removed the encrypted point.
  The fixture restored the original off setting. Two runs passed.
- Unit tests cover replacement of that single position, tied captures,
  shorter expiry, the 256-copy limit, removal, clearing, missing files,
  stale writes and rejection of queue paths. A synthetic resume record
  occupied under 512 bytes before encryption. Enabling this option
  neither starts capture nor extends the 24-hour archive lifetime.
  Queue-only and server-only positions still depend on the original
  Android task. Web positions stay in page memory. A changed group of
  activities can have a different scope. Terminating a process before
  the asynchronous write finishes can still lose a position.
- When paused, both clients put one-picture controls next to the elapsed and total
  clocks. They pause on the selected picture. The jump buttons now show
  how many seconds they move. The clock row reads 縮時播放 or
  每張 2 秒 while the rate selector gives the multiplier. The inline
  Play button now has a solid dark background. Android offers 更新回放
  when local pictures are available but the additional lookup failed.
  The accessible label explains that this rechecks missing pictures.
- On a dense 10-second sequence, both fixtures advanced from 3,500
  to 3,750 ms and returned. Chromium also used touch at 320 CSS pixels
  and kept keyboard focus on the previous-picture button when it
  reached the start. The two targets each measured at least 44 × 44
  CSS pixels. Android used programmatic clicks and checked widths of
  at least 48 dp at 260 dp and 200% text. The paused synthetic
  images show these controls. The inline samples show the complete
  cards, which can be taller than the visible viewport.
- Web can check again when connectivity returns or the viewer presses
  Play after a pause. A controlled clock simulated an initial lookup
  failure followed by an online event within two seconds. The paused
  position stayed at 1,000 ms as the range grew from 1,750 to 2,300 ms.
  A duplicate event and another idle minute caused no further request.
  With both startup checks already successful, a later reconnect
  extended the range to 2,700 ms with the same 1,750 ms position.
  A manual Play 16 seconds later triggered another check. Return
  events are limited to one request per 15 seconds. The checks are
  event-driven after the two startup checks. They do not measure
  actual network recovery or guarantee immediate discovery of an
  upload validated while the player sits idle.
- Passed 203 Android unit tests, assembly and lint, emulator ownership
  and period checks, Web timeline tests and 22 Chromium cases including
  player-scoped axe checks. The Java test constructor initially lacked
  the new callback argument. The corrected build passed. The muted
  emulator TalkBack run passed play, pause, progress, zoom and focus
  return. Accessibility was restored to off. Pixel 7 TalkBack stayed
  off. The new buttons were tested directly, without human speech
  evaluation. Rust formatting, clippy with warnings denied, tests
  (115 passed, one ignored) and audit (six allowed warnings) passed.
  Mobile Safari and VoiceOver, cellular conditions, battery impact
  and a physical-device cold start remain unverified.


### Exact deletion targets, held previews and short screens

- Two old phone pictures A and B can have the same time and app while
  a scoped server index lists only B. Previously A could acquire B’s
  remote ID and deletion target. The merge now needs a matching ID as
  well as time and app. Legacy A and B stay playable, even if that
  means seeing B twice. Confirmation on an unidentified local copy
  explicitly offers to delete only that copy. Its removal never queues
  a server request. Existing marks without valid string IDs cannot
  suppress pictures or trigger a lookup or deletion. Unit cases cover
  both local orders with an identified B, one or two unidentified
  copies, a single server candidate, malformed IDs and marker expiry.
  No real pictures were deleted as part of this check.
- Android and Web use the main picture for the preview while a finger
  is down. The capture time reads 尋找 … until the requested picture
  occupies the stage. An error replaces the hint when a frame is
  unavailable. This uses the same picture read and decode as playback.
  In Chromium a simulated touch dragged across three moments with the
  last response held back. The old picture remained during 尋找 09:00:20…
  and the target pixel turned blue before release. The server fixture
  received one request for that image. On the emulator, the seek bar
  crossed an unavailable middle picture (no old pixels), reached the
  blue third picture before release and returned to the first on tap.
- A drag locks its initial direction. In the Android period fixture a
  vertical move followed by sideways drift scrolled the surrounding
  list with the clock still at 12 seconds. A horizontal drag followed
  by vertical drift moved it to 18 seconds without scrolling. Chromium
  tested vertical-first pointer motion and horizontal touch. These
  scripted events cannot measure how a gesture feels in the hand.
- Since the December 2026 layout, 上一張, −5 秒, play, +5 秒 and 下一張 form one row and stay
  visible during playback. A panel too narrow for five moves both picture steps to the row above.
  The capture time of a jump is in its tooltip and accessible description, not on the button.
  Earlier layout:
- The two buttons shown on pause read 上一張 and 下一張. They move together below the
  clocks on narrow panels. At 260 dp with 200% text the Android check
  required each label on one line without ellipsis and at least 48 dp
  of button width. Both clients size the inline picture around the
  actual control rows, using a 57% ceiling in this earlier trial and allowing
  scrolling when there is too little room. The Android fixture checked
  the full visible height of collapse, picture and transport in the
  list. Chromium checked the panel inside a 320 × 568 CSS pixel window
  before and after zoom, including the pan controls. The six synthetic
  images show the updated controls. The portrait card images show the
  whole item, which includes the activity above the player.
- Passed 205 Android unit tests, debug and sandbox assembly and lint,
  emulator ownership and period fixtures, Web timeline tests, 23
  Chromium cases with player-scoped axe checks, Rust formatting,
  clippy with warnings denied, tests (115 passed, one ignored) and
  audit (six allowed warnings). The new browser test initially tried
  to sample a bitmap-renderer canvas as a 2D canvas. It now samples a
  pixel through a separate test-only 2D context. The muted emulator
  passed TalkBack actions and focus return and was restored to off.
  Pixel 7 TalkBack remained off. Human listening, mobile Safari,
  VoiceOver, cellular service, battery impact and cold starts on
  physical phones remain unverified.

### Offline coverage, playback controls and recovery after deletion

- An offline Android card now reports the earliest and latest phone
  pictures even when both fall within a minute of the activity edges.
  A single time includes seconds, as do two distinct times in the same
  minute. The range does not guarantee uninterrupted capture. The
  provisional lookup still enables Play without claiming final bounds.
  The period fixture checked the card’s accessible label. On a recent
  offline day with activities and no playable pictures, the summary
  now offers 設定離線回放 when retention is off. This opens the existing
  confirmation for future captures. If retention is already enabled,
  the summary explains the limits instead. The wording has unit tests.
  The shortcut was tested in the next round below.
- The two inline samples show playback. The paused Android full-screen
  and Web reading samples show the single-picture actions. During
  ordinary playback the clock strip contracts. Touch exploration on
  Android keeps the buttons available, and Web preserves focus on an
  active step control. Scrubbing does not expand the controls during
  the temporary pause. Android checked the visibility change on pause,
  and Chromium checked the smaller height and keyboard stepping from
  playback. The landscape samples show panning while zoomed.
- Chromium started a list request for A and B, deleted A, then released
  a delayed response listing A, B and C. Before the fix the player kept
  B alone at 1,000 ms. With a set of removed IDs scoped to this player,
  it kept B paused at zero and grew to 1,750 ms. The next response
  included A again plus D. The player reached 2,300 ms, End showed D,
  Home showed B and only one image request for A occurred in total.
  No deletion list is stored in the browser.
- With local pictures available and an active network, Android can
  recheck an interrupted index on foreground return or Play. The
  inline and full-screen players share a 15-second cooldown. HTTP,
  TLS and validation failures do not trigger this path. In the emulator
  two simulated timeouts left the first picture paused. Returning again
  and pressing Play during the cooldown caused no third request. Manual
  retry succeeded and kept the original picture paused. In a separate
  case the first lookup reported offline. Pressing Play in full screen
  extended both timelines from 1,000 to 1,750 ms in two requests total.
  These callbacks simulated failures without switching real networks.
- Passed 206 Android unit tests, debug and sandbox assembly and lint,
  emulator ownership and period fixtures, Web timeline tests, 24
  Chromium cases, Rust formatting, clippy with warnings denied, tests
  (115 passed, one ignored) and audit (six allowed warnings). The
  muted emulator passed TalkBack actions and focus return. Accessibility
  was restored to off. Pixel 7 TalkBack stayed off. Human listening,
  mobile Safari, VoiceOver, cellular service, battery impact and cold
  starts on physical phones remain unverified.

### A larger inline picture, visible skip times and bounded Web lookup

- On a normal period card, the capture time, app, picture actions and
  collapse button share a row above the picture. Android stacks a small
  pending count under the time. It reserves room for 更新 when the server
  lookup fails. Narrow or large-type Android panels keep the separate
  caption, and Web segments keep their explicit time range. The stage
  can use up to 64% of the viewport and still accounts for the measured
  controls. Comparing the synthetic inline PNGs with 34ed409 at the same
  widths, the Android stage grew from 1,017 to 1,143 pixels in a 1,942
  pixel card. In Chromium it grew from 490 to 550 CSS pixels while the
  card shortened from 854 to 838. These are measurements of the entire
  rendered items. The surrounding list may still need to scroll.
- Android exercised the new 設定離線回放 shortcut on a synthetic recent
  day without playable pictures. It opened the prompt for future
  captures. Cancelling preserved the recording and retention settings.
  Both clients now explain the lifetime of a position on demand in
  資訊. The emulator checked the session-only explanation. Chromium
  checked the reload warning. No storage or consent rules changed.
- The two jump buttons show the signed number of seconds. Both clients
  checked short and long jumps, including 200% Android text in a 260 dp
  host. Chromium checked the toolbar height at 320 and 390 CSS pixels,
  button bounds of at least 44 × 44, cancellation of deletion, a round
  trip through fallback full screen and focus return on collapse.
- A controlled Chromium clock held the initial Web index request.
  Retry stayed hidden at 9,999 ms and became available at 10 seconds.
  Retrying opened a one-second replay. The next list stalled while
  reading its body. After the same timeout, an online event extended
  the replay to 1,750 ms. Collapsing during a new request cancelled it
  immediately. The timeout applies to replay lists only. This exercise
  used a synthetic fetch handler and did not disconnect a real network.

### Earlier day preview for indexed phone captures

- A day with at most one missing lookup file previously skipped the
  early preview path. In the new unit test a 60-visit day produced no
  preview before the fix. Now, when the range check needs a thirteenth
  read, a separate snapshot recomputes play actions using only the
  first twelve checked records. Eleven of the twelve matched in this
  test. The record for another destination and the unchecked visits
  stayed unavailable despite stale positive flags in the input.
  Completing the day took 60 metadata reads in total. A four-visit day
  needed just four reads and produced no extra snapshot.
- This measures read order in an in-memory test. It does not establish
  a startup time. If the first batch has no eligible picture, the day
  can still need the entire pass. Multiple missing lookup files use
  the existing observation and interval probes. Every picture is
  rechecked at playback.
- Passed 207 Android unit tests, debug and sandbox assembly and lint,
  Web timeline checks, 26 Chromium cases including player-scoped axe,
  Rust formatting, clippy with warnings denied, tests (115 passed,
  one ignored) and audit (six allowed warnings). Reinstalling during
  an earlier emulator check interrupted that run. The ownership and
  period checks passed on separate reruns. The muted emulator passed
  TalkBack actions and focus return and was restored to off. Pixel 7
  TalkBack stayed off. Human listening, mobile Safari, VoiceOver,
  physical cold starts, cellular performance and battery impact
  remain unverified.

### Keeping inline controls visible as the date bar appears

- In a synthetic Chromium day, a card midway down the list opened at
  390 × 844 CSS pixels. When the compact date row appeared after the
  first layout, its bottom was at 53 px and the collapse button started
  at 12.6 px. The playback row already cleared the bottom tabs. The
  player now reserves the measured date row before opening and responds
  to changes in the heights of both navigation bars.
- The fixture checked the collapse button, the playback row and a
  picture area at least 160 px high at heights 844, 700, 740 and 568.
  The date button grew from 44 to 72 px and the collapse button stayed
  clear. After scrolling 380 px away, resizing the viewport left the
  scroll position unchanged. This uses the app's CSS with synthetic
  bars and a Chromium viewport. It does not exercise Safari toolbars.

### From pending capture to saved playback position

- In a clean unpaired Android emulator, a synthetic 121-picture period
  included one pending capture at position 58 with a reservation. The
  card closed at 16,125 ms, halfway through that picture. The test waited
  for the writer, checked that there was no position on disk, then
  acknowledged that capture and checked that its saved copy existed.
  Before the change there was still no position. After the change a new
  process restored the 570,000 ms capture offset and 0.5 fraction and
  drew picture 58 first. The original already-saved case also passed.
- The handoff lives only in memory until the corresponding saved copy is
  eligible. The phone still keeps one encrypted position. Killing the
  process before acknowledgement or before the write completes can lose
  this position. Queue-only and server-only playback has no new disk
  state. Web positions still end with the page. No retention limit,
  capture format, default setting or consent requirement changed.
- In-memory tests covered acknowledgement before and after the writer,
  quarantine and retry, two files with the same capture time, an
  unreserved capture, clearing, completion, replacement, expiry, queue
  discard and a missing archive. The upload and bookmark tests simulate
  acknowledgement locally. No worker or cellular network was involved.

### A later first match and a newer index on return

- On the indexed Android day, the early preview used to be skipped when
  all twelve initial reads were out of scope. Two synthetic 60-visit
  unit cases first matched on read 13 and read 48. Each published one
  preview at that point, before the next read. Neither an unchecked
  visit nor an earlier visit for another destination was shown as
  playable. The full check still took 60 reads. A first match on the
  final read still takes the whole pass. These are read counts, not
  latency measurements.
- This build used 離線畫面首末 for the first and last available times.
  See the [current offline card](#offline-coverage-before-opening-and-retry-in-portrait)
  for the shorter wording. The Android emulator checked the range label and measured
  full visibility of the collapse button, picture and playback controls
  together on the expanded period.
- On a connected Android player, returning to the foreground or pressing
  Play can refresh an already successful index after 15 seconds. There
  is no timer polling the server. The emulator started with one picture,
  returned during the cooldown and did not refetch. The test then set
  the cooldown deadline to zero and returned again. A controlled index
  inserted one picture before and one after the original. The paused
  player stayed on the original picture at 1,000 of 2,300 ms. An
  immediate further return made no third request. As before, a refresh
  can require another phone index pass and a scoped server request.
- Passed 209 Android unit tests, debug and sandbox assembly and lint,
  emulator ownership and period checks, Web timeline checks, 27
  Chromium cases including player-scoped axe, Rust fmt, clippy with
  warnings denied, 115 Rust tests (one ignored) and audit (six allowed
  warnings). During an earlier run lint crashed in the Kotlin parser
  while the test source was changing, and the muted TalkBack fixture
  timed out waiting for picture focus. Separate reruns passed, including
  TalkBack actions and focus return. Emulator accessibility was restored
  to off. Pixel 7 TalkBack stayed off. Human listening, VoiceOver,
  mobile Safari, physical cold starts, cellular performance and battery
  impact remain unverified.

### Picture information, zoom and playback

- Both clients put the capture time, app and 資訊 above the picture in
  portrait, including full screen. Android retry reads 更新回放 in both
  layouts. 資訊 explains that the jump controls use playback seconds.
  It pauses the picture and exposes 刪除這張. This adds one tap to
  deletion and removes the adjacent retry and trash controls. A
  separate confirmation still identifies the picture by capture time.
- On Android the secure-window fixture checked the information dialog
  and the confirmation. Recreating the activity closed the confirmation.
  In the synthetic period, the delete action was disabled for a pending
  capture. With the dialog still open, saving the corresponding copy on
  acknowledgement enabled deletion and preserved the 23,700 ms position.
  The muted TalkBack run opened information, focused the delete action,
  closed information and returned to the card. Emulator accessibility
  was restored to off. Pixel 7 TalkBack stayed off.
- Chromium checked the expanded action, cancellation and focus return,
  cancellation in fallback full screen and deletion during a delayed
  refresh. The toolbar check now reads both rectangles together after a
  run with separate measurements failed during viewport changes.
- Previously, zooming paused playback and a touch click could be ignored
  even on the unzoomed Web stage. Chromium reported a primary pointer
  down and up, then a click with isPrimary=false. The player now uses
  the gesture sequence to filter drags and pinches. A Chromium fixture
  checked double clicks while paused and playing, two separate single
  taps on the enlarged picture, button zoom and a two-contact gesture
  followed by over 250 ms of playhead movement. The Android emulator
  exercised the button while playing and paused and resumed the enlarged
  picture between two changes of image dimensions. These are scripted
  interactions. Android pinch during active playback was not timed.

### Identity on refresh and an indexed day with only one match

- On Android, the queue, quarantine and saved file use a common suffix
  as the local playback key. Two different files with the same capture
  time stay distinct. A synthetic player paused on queued B at 1,250 ms
  with A at the same millisecond. A receipt reported a saved copy of B.
  A later foreground refresh returned A, saved B and a third picture.
  The player stayed paused on B's bitmap at 1,250 of 2,175 ms. This test
  used a simulated receipt and list. The separate encrypted file test
  above covers actual file conversion.
- After twelve misses, the indexed day checks the next candidate and
  the newest one together. Both undergo the normal eligibility checks.
  The 60-visit unit test with only the last picture eligible now offered
  preview after 14 metadata reads. The case first matching on visit 13
  also took 14 reads. With only visit 48 eligible it took 49. The extra
  tail check trades one read in those cases for earlier access to recent
  captures. Each complete pass still took 60 reads. A match at an
  arbitrary interior position can still require the whole scan.
- All 209 Android unit tests passed, along with debug and sandbox
  assembly and lint, emulator ownership and period checks, Web timeline
  tests and 28 Chromium cases including player-scoped axe checks.
  Rust formatting, clippy with warnings denied, 115 tests (one ignored)
  and audit (six allowed warnings) passed. Human listening, mobile
  Safari and VoiceOver, physical cold starts, cellular performance and
  battery impact remain unverified.

### Explicit playback with reduced motion and touch exploration

- Activating a Play control starts the clip once the first eligible
  picture is available. Android cancels a pending start on backgrounding
  or opening details. Web cancels it when the tab goes into the background.
  Expanding a Web disclosure without a Play action or retrying an empty
  list leaves the player paused. Reduced motion still skips cross-fades.
- On the muted Android 16 emulator the fixture focused the period card
  and invoked its accessibility click action. With TalkBack and touch
  exploration active, progress advanced at least 500 ms without pressing
  Play again. Pause and 下一張 were available. Injected double taps paused,
  resumed, zoomed, opened 資訊 and returned to the card. Accessibility
  was restored to off. Pixel 7 TalkBack stayed off. A separate gated
  first list returned after background and foreground callbacks. The
  picture appeared paused at zero and Play still worked.
- At 320 CSS pixels with reduced motion, Chromium activated the period
  with Enter, advanced to picture two without a fade, and paused with
  Space. Programmatic disclosure opened paused. Enter on 播放回放 started
  playback. A controlled visibility change during the list request
  prevented a late start. The test simulates the visibility event.
- At 320 × 568, focusing Pause moved the viewport by three pixels when
  the single-picture controls appeared. This placed the panel top 2.33
  CSS pixels above the viewport. The player now tolerates up to eight
  pixels of drift when focus is inside it and rounds the upward correction
  to include the top edge. The full panel fit after pause and zoom.
  After a 380-pixel scroll away, changing the viewport left the reader
  in place. Reopening a lengthened segment restored 1,000 ms before the
  first animation frame.

### Changing sources during pause and stepping back from the end

- The Android test with two captures at one millisecond now removes B's
  saved file from the simulated list and supplies a server-only B. The
  player stayed paused at 1,250 ms and displayed the replacement bitmap.
  It had to read B again through the new key. Capture ID, timestamp and
  app must all agree to follow a change of source. A unit test checks
  each mismatch and anonymous files. The fixture uses a scoped list and
  synthetic bitmaps, without exercising an actual eviction or network.
- Both clients now count the visible last picture as the current picture
  at the end. A single step back via the button or the left arrow reached
  picture 120 of 121 at 31,500 ms on the emulator, and picture 23 of 24
  at 7,250 ms in Chromium. Previously the first press returned to the
  beginning of the same picture.
- The encrypted resume point remains limited to one eligible saved
  picture on Android. A different card or a regrouped period can still
  have a different resume key. A new Web page has no previous position.
  The full-screen picture can grow when the controls hide. A long
  activity's main card still plays the entire recording, with individual
  period shortcuts below it. Sparse matches can still require a full scan.
- Passed 210 Android unit tests, debug and sandbox assembly and lint,
  the emulator ownership, period and muted TalkBack checks, Web timeline
  tests and 29 Chromium cases with player-scoped axe. Rust formatting,
  clippy with warnings denied, tests (115 passed, one ignored) and audit
  (six allowed warnings) passed. Android with system animations disabled
  was reviewed in code. Physical process startup was measured in
  the subsequent Pixel 7 trial below.

### Same picture after an automatic period changes

A phone-only visit can become part of a larger period when the journal
refreshes. The new card can have a different start, ID or member list.
Both players still use a bookmark for that exact card first. If it has
none, the last automatic period can supply the fraction watched within
a picture. The same journal day, capture ID, app and millisecond must
match in the new opening list. Android also binds the hint to the
destination. It prioritizes an exact local candidate for preview and
retains the original order of simultaneous captures in the complete list.

This fallback is limited to the current Android process or Web page.
It does not apply to manual edits, separate day or detail viewers or
shortcuts within a long visit. Anonymous legacy captures cannot supply
it. A picture that arrives only in a later list will not interrupt play
to apply this hint. The one encrypted Android position still requires
an eligible saved copy and the original scope. Web reload clears positions.

- Android unit tests exercised a saved copy matching the previously
  viewed server picture, including an earlier unrelated capture and
  a tie. The correct picture came first in preview and the complete
  index preserved the original order. Tests covered priority of an
  explicit bookmark, a pending deletion, changes of app, ID, time,
  day or destination, a range ending at the capture and a legacy file.
- On the emulator a new range with two pictures at one millisecond
  reopened the second at 2,700 ms in reading mode. After saving and
  restoring task state with process memory cleared, a third range
  started at zero. The test supplies scoped lists to the player.
- Chromium reopened the second simultaneous picture at 1,250 ms in
  a renamed period. A different day and a changed app each started
  at zero. Reopening the original period used its own position.
  The first run exposed a cleanup issue. Clearing the stage before
  pausing discarded the hint. Disposal now leaves the position intact.
- These checks change the supplied period and list directly. They do
  not time an actual background sync or predict future grouping.

### Opening offline in a new process on Pixel 7

The Android 16 phone used the separate, unpaired
`tw.skyhong.pocketlog.sandbox.startup` package built with
`-PpocketlogStartupFixture=true`. It used no journal service. Recording
and TalkBack stayed off. The test seeded 121 distinct synthetic JPEG and
WebP pictures in the encrypted local store for a 20-minute activity.
These are preloaded test copies. Production retention still requires
opt-in. Each run launched a new process after seeding. System and file
caches could stay warm.

Times below are milliseconds from `Process.getStartUptimeMillis()` except
for the last column. The launch column marks the instrumentation request
to open the activity. The test checked for an actionable period card
every 75 ms, called `performClick()` and observed the first two distinct
bitmaps in a view draw callback.

| Run | Launch | Card click | First draw | Second draw | Click to first draw |
| --- | ---: | ---: | ---: | ---: | ---: |
| Before regrouping 1 | 211 | 916 | 1,102 | 2,080 | 186 |
| Before regrouping 2 | 236 | 898 | 1,102 | 2,105 | 204 |
| Before regrouping 3 | 235 | 923 | 1,118 | 2,142 | 195 |
| With regrouping 1 | 190 | 856 | 1,056 | 2,046 | 200 |
| With regrouping 2 | 208 | 876 | 1,071 | 2,040 | 195 |
| With regrouping 3 | 206 | 879 | 1,053 | 2,066 | 174 |

The first set used the previous playback implementation with the startup
test added. The second included the new resume fallback. Both used the
same short activity before the long-visit change below. These six trials
do not establish a performance difference between versions.

In each third run the test injected a two-contact pinch during playback.
Including the wait for UI idle, the gestures took 592 and 603 ms while
the clock advanced 606 and 610 ms respectively. The view remained zoomed
for at least another 250 ms of playback. In both sets, a separate process
enabled retention, closed the card at 16,125 ms and waited for the
encrypted position write. The next process restored the half-hold offset
and drew capture 58 of 121 first. Cleanup removed the synthetic records
and both temporary packages. Phone accessibility stayed off.

The measurements include instrumentation startup. They do not measure
cold caches after reboot, human touch latency, display presentation time,
or a process killed before its position write finishes.

### One tap on a long visit in the list

When a visit over 30 minutes has known playable parts, tapping its main
card opens a 15–30 minute part. Android initially prefers the earliest
part with phone pictures, even if an earlier part is available only on
the server. Web opens the first available part. Both remember the selected
part while that card stays mounted. Android can fall back to a phone part
if a previously selected part requires a connection and the device is
offline. The time buttons open specific parts and 完整回放 opens the whole
visit. Details, editing and the original visit stay intact. Without
part hints the main card still uses the full scope. The Web schedule
grid opens a detail viewer as before.

- An emulator fixture with phone pictures only in the latter half of
  a 45-minute visit opened the last 22½ minutes from the card and all
  45 minutes from 完整回放. Each path checked the player range and a
  displayed picture. The second-part button still opened the player
  and rotation restored its paused, zoomed position at 2,350 ms.
- At 320 CSS pixels Chromium checked the server request windows for the
  first 22½ minutes, the full 45 minutes and the last 22½ minutes.
  The original card regained focus after collapse. In this earlier build,
  a full list rebuild could reset which part the main card opened.
  The updated behavior and tests are described below.

The combined build passed 211 Android unit tests, debug and sandbox
assembly and lint, the emulator ownership and period checks, Web timeline
tests and 30 Chromium scenarios with player-scoped axe. Rust formatting,
clippy with warnings denied, tests (115 passed, one ignored) and audit
(six allowed warnings) passed. The muted emulator exercised TalkBack
playback, progress, picture information, zoom and focus return. It ended
with accessibility restored to off. Human listening, mobile Safari and
VoiceOver, cellular performance, battery impact and startup after reboot
remain unverified. The quotas and opt-in rules are unchanged.

### A phone part remains playable when only the server is unreachable

Network availability does not establish that a private journal is
reachable. The main Android list card now always chooses among known
phone parts if present. This also applies after explicitly choosing a
server-only part and closing it. The time buttons can still request any
advertised part and 完整回放 uses the whole visit. A phone part can
still become unavailable after the list was built, for example through
expiry. Reads always recheck eligibility.

On a rebuilt list both clients look for the most recently used bookmark
among eligible parts. The capture must still lie inside the part after
rebalancing. If none qualifies, the main card opens the first available
choice. This uses existing bookmarks and adds no storage. Recency is
local to the current process or page. Android task restoration does not
guarantee recency order among several restored positions.

- On the emulator an injected server list offered the first half of a
  45-minute visit. Only the second half had phone pictures. After opening
  and closing the first half, the main card opened the latter 22½ minutes
  and displayed a local picture. Adding a local picture to the first
  half and rebuilding the list still opened the second half. This test
  uses an unreachable loopback endpoint and injected availability.
  It does not cycle Wi-Fi or require a real remote outage. The first
  fixture attempt lacked the server listing in the current day state.
  A second attempt left the extra picture in the subsequent day test.
  The fixture now restores the original 23-picture day before testing
  the standalone players.
- Chromium opened part two, closed it at 1,000 ms, rebuilt a 45-minute
  visit as a 46-minute visit and activated the main card. It requested
  the second 23 minutes and restored 1,000 ms before the first animation
  frame. Selecting the first part and rebuilding again changed the
  main card's request to the first 23 minutes.

### Sparse offline startup on Pixel 7

The indexed unit fixture with only capture 48 of 60 eligible needed 49
metadata reads to publish a preview. To measure this case separately
from the dense 121-picture test, the unpaired startup package on Android
16 received 60 synthetic ten-second visits and 60 encrypted pictures.
Only picture 48 matched the local destination. Each new process had to
discover the card, open it and draw the expected capture. The player
reported one second of footage. No journal service was configured.

| Run | Launch (ms) | Card click (ms) | First draw (ms) | Click to draw (ms) |
| --- | ---: | ---: | ---: | ---: |
| 1 | 201 | 887 | 1,061 | 174 |
| 2 | 213 | 888 | 1,072 | 184 |
| 3 | 214 | 875 | 1,059 | 184 |

The first three columns are relative to process start. The same 75 ms
polling, programmatic click and view draw callback limitations apply.
The phone test measured timings. The read count comes from the unit
fixture. Arbitrary isolated matches can still require a full search and
legacy files without sidecars may be substantially slower. Cleanup
removed the synthetic records and both temporary packages. TalkBack
remained off on the phone.

### Retrying a list without interrupting playback

The earlier 更新回放 label could look like an upload action next to the
pending count. After an interrupted list lookup, both clients now show
重試載入 when paused, with the accessible name 重試載入其他回放畫面.
It requests the list again and does not submit pictures. During ordinary
playback with a picture visible this action stays out of the header.
Android keeps it available with touch exploration. A failed picture
and a failed initial list still have their own recovery controls.
Picture information distinguishes time-lapse playback from two-second
reading mode. The six synthetic examples cover the same 20-minute
period. The examples show different playback positions.

- With a controlled clock at 320 × 568, Chromium failed a background
  lookup while playing. Pausing exposed a retry target at least 44 CSS
  pixels in each dimension. Enter loaded another picture, retained the
  paused offset and moved focus to Play. The total increased from 1,750
  to 2,300 ms. After 60 more simulated seconds the request count was
  still two. The separate online-event recovery case also passed.
- At 260 dp and 200% text, the emulator checked the late retry, title,
  information and zoom buttons and pending count for wrapping, clipping
  and ellipsis. It checked that the capture clock survived truncation
  of a long app name. The retry target measured at least 48 dp each way.

The final run passed 211 Android unit tests, debug and sandbox builds
and lint, emulator ownership and period checks, Web timeline tests and
31 Chromium cases with player-scoped axe. Muted emulator TalkBack
playback, progress, zoom, information and focus checks passed and
accessibility returned to off. Rust fmt, clippy with warnings denied,
tests (115 passed, one ignored) and audit (six allowed warnings) passed.
Human listening, mobile Safari with VoiceOver, cellular performance,
battery use and rebooted cold caches remain unverified.

### Opening a period and returning to the same control

An expanded period keeps its title, time, category, exception badges and
Details button. On Android and Web it hides the Play icon and summary
until collapse. Android also hides the offline bounds while the player
shows its own clock. The pending count stays beside the current capture.
An offline card without a phone picture still opens Details. The Android
fixture supplies a stale positive server hint and checks that both a
provisional list and a disconnected list omit the Play action.

The Android speed button now identifies itself to accessibility services
as a popup and includes the selected speed in its name. The full-screen
exit callback runs before the dialog window goes away. An initial muted
TalkBack run failed to confirm focus and position together on return.
The inline player now waits for window focus before restoring keyboard
or accessibility focus, for up to one second. Closing the player or
opening a new full-screen window cancels that attempt.

The new Chromium case boots the actual page, stylesheet and script
against intercepted synthetic responses. It runs axe on the document
with the day list visible, with picture information open in the paused
player, and with the fallback full-screen dialog active. All 12 scans
(320, 390, 960 and 1280 CSS pixels per state) reported zero violations.
Keyboard checks opened the period, paused it, selected 慢讀 from the
five options under 播放速度, wrapped focus both ways in the dialog and
returned via Escape to full screen's trigger and then the period card.
The 32 Chromium cases and Web timeline tests passed. The replay-only
scans remain in place for the other layouts.

On the muted emulator, early attempts to double tap the exit control
sometimes left the dialog open. The fixture now waits for the picture
and focused window, allows TalkBack to set its initial focus and checks
the target again after the double-tap interval before injecting either
tap. Two consecutive runs passed with this change. Starting with the
card's accessibility action, the test paused, stepped to the next
picture, opened the five-item speed menu and chose 慢讀 · 每張 2 秒.
It checked the popup attribute, updated name and doubled time offset,
entered full screen and verified the unchanged offset and speed there.
It checked focus on the full-screen button after exit and on the
original card after collapse. It also tested zoom, fit
and picture information. Accessibility was restored to off. This is
service interaction with synthetic content. No human listened to speech
and TalkBack stayed off on the Pixel 7.

### Switching between the Web list and schedule, and from scrubbing to zoom

Two Chromium cases reproduced these problems before the fixes.

- A 45-minute linked visit played the second half in the list, but
  switching to the schedule requested the full 45 minutes. The inspector
  and dialog now use the list's segment selection and bookmark. At 1280
  and 960 CSS pixels the player opened the
  last 22½ minutes with the original card ID. The 27-second replay resumed
  at or after five seconds. Selecting 完整回放 requested the original
  interval and played the 54-second timeline. The activity editor still
  uses the complete visit.
- Adding a second finger after a horizontal scrub left the Web player
  paused. The second contact now completes the seek and resumes a
  previously running clock. The touch fixture performed this transition
  from both states, checked the zoom controls and verified that the
  clock advanced only when playback had been running.

The six synthetic images show the same 20-minute visit at
different positions. Only Android has a phone upload queue. Its paused
full-screen example includes an interrupted list lookup and its retry
action. The Web examples use an available synthetic service.

The final local run passed 33 Chromium cases, Web timeline tests,
211 Android unit tests, debug and sandbox builds and lint, and the
emulator ownership and period fixtures. Rust formatting, clippy with
warnings denied, tests (115 passed and one ignored) and audit (six
allowed warnings) passed. No new phone measurements were made.
Human listening, mobile Safari and VoiceOver, cellular performance,
power use and cold caches after reboot remain unverified.

### Keeping controls still on pause and reading in landscape

At 260 dp and 200% text, pausing moved Android's playback row down
126 physical pixels in the emulator. With the clock row reserved, the
same check measured zero movement. The ordinary embedded period also
kept the same visible Play button rectangle. When the two picture steps
need their own row, both clients leave them usable during playback.
Otherwise they appear on pause, with Android also exposing them during
touch exploration or keyboard navigation. Android uses the primary
text color for the retry action.

In Chromium at 390 × 844, the picture used to lose 22 CSS pixels of
height on pause. The clock row now reserves at least 44 CSS pixels and
panel fitting leaves the same bottom clearance as focus scrolling. The
extra eight-pixel scroll tolerance has been removed. At 390 × 844 and
320 × 568 the test taps Pause and Play at the same screen coordinates
with the date and navigation bars present. It requires identical bounds
for the picture, seek track, Play and full-screen buttons at each step.
On a height-constrained panel the tradeoff is less picture height while
playing, about 22 CSS pixels in that first Web example. The Android
clock row likewise reserves the height of its 48 dp touch targets.

The landscape screenshots show paused, enlarged pictures. During
enlarged playback the side controls now hide after inactivity on both
clients. A pan or pinch keeps the controls in place until release.
Keyboard focus on a control and Android touch exploration keep them
available. The emulator rotation fixture and Chromium's 844 × 390
fallback dialog both checked that the enlarged picture area reached
at least 90% of the window width. The first tap brought the controls
back with zoom and playback intact. Android used a programmatic click
and Chromium used touch input. The muted TalkBack sequence passed
and the emulator's accessibility settings were restored.

The final run passed all 33 Chromium cases including the 12 document
scans, Web timeline tests, 211 Android unit tests, assembly and lint.
Rust formatting, clippy with warnings denied, tests (115 passed, one
ignored) and audit (six allowed warnings) passed. No retention settings
or capture behavior changed. The device and browser limitations above
still apply.

### Choosing where to resume a long activity

The Android and Web lists mark the most recently watched available
segment with 續播 on its time button and in its accessible name. This
is a shortcut to the existing position. It adds no browser or phone
storage. The marker follows the part's current bounds only while the
bookmark remains inside them. The whole-activity button is independent.

The Android fixture started with only the second half of a 45-minute
activity on the phone. Requesting the unreachable first part and closing
it without playback left both parts unmarked. After playing the second
half, it carried the marker. The test added and played the first part,
removed its local copy and rebuilt the list with a synthetic server hint.
The first part still carried the marker. The main card played the local
second half without waiting for a connection. A marked part can still
require a connection and the main card still prioritizes phone pictures.

Chromium checked that only one time button carried 續播, including
after the visit grew from 45 to 46 minutes. Tapping 續播 09:23–09:46
restored the second picture. Playing the first part moved the label to
續播 09:00–09:23. The schedule still shows the selected part as pressed.

### Offline startup from touch to frame submission

The dedicated unpaired startup package used 121 synthetic pictures on
Pixel 7. Each process observed a visible playable card before drawing,
waited for its frame commit and sent a touchscreen down and up through
Android instrumentation. The test alternated a short and a longer hold.
It observed the first visible drawable in a pre-draw callback and timed
Android's frame commit callback for that draw. The last column measures
the first pre-draw with the enabled slider covering all 32 replay seconds.
The 75 ms poll only checked that playback eventually advanced.

| Run | Process to card (ms) | Down to up (ms) | Release to picture commit (ms) | Release to full slider (ms) |
| --- | ---: | ---: | ---: | ---: |
| 1 | 896 | 67 | 202 | 639 |
| 2 | 893 | 340 | 181 | 553 |
| 3 | 907 | 68 | 191 | 539 |
| 4 | 875 | 337 | 208 | 543 |
| 5 | 905 | 62 | 182 | 551 |
| 6 | 879 | 342 | 218 | 553 |

These are synthetic inputs and submitted frames. Human taps, physical
display latency and cold caches after a reboot remain unmeasured. The
phone build included the file lookup and segment label changes, before
the paused landscape adjustment below. Another process opened the saved
position at capture 58 of 121. Three sparse trials with only capture 48
of 60 eligible used the earlier programmatic click fixture. They reached
the card at 878–894 ms and drew the picture 162–195 ms after clicking.
The sparse search still needed 49 metadata reads in the unit fixture.
Both temporary phone packages and synthetic records were removed.
TalkBack stayed off on the phone.

Each Android private file reader now reuses its non-exportable
AndroidKeyStore handle and checks filename prefixes before inspecting
file types. Every read and write still initializes a separate AES-GCM
cipher with the filename as authenticated data. In six emulator runs
before and six after this change, median release to full slider was
281.5 and 257.5 ms respectively. Median release to picture submission
was 443.5 and 384.5 ms. Median process to visible card rose from 1,585
to 1,638 ms. The small samples overlap and do not establish a speedup.

### Reading a paused picture in landscape

During enlarged, paused full-screen viewing on a short landscape
display the side panel now hides after inactivity. The clock stays
paused. Tapping once brings the controls back. A focused keyboard
control, Android touch exploration and open picture information
keep the controls visible. An ordinary paused picture at its original
scale keeps its controls. The landscape examples show the controls
while visible.

On the emulator and in the 844 × 390 Chromium fallback, the enlarged
paused stage expanded to at least 90% of the window width. The first
tap restored the panel with the same paused offset and zoom. The
emulator used a programmatic click and Chromium used a touch event.
The emulator ownership, period and muted TalkBack checks passed and
accessibility was restored to off. Android assembly, lint, 211 unit
tests, Web timeline tests, all 33 Chromium cases, Rust fmt, clippy
with warnings denied, tests (115 passed, one ignored) and audit (six
allowed warnings) passed. Human listening, Safari and VoiceOver on
a phone, cellular service and battery impact remain unverified.

### Jumping on the playback clock

Both players now show the requested capture time for 1.3 seconds
after a jump and announce it as 目標擷取時間. The time is a target.
The ordinary caption still describes the picture on screen. A drag
replaces the temporary label, and failed loads clear it. The control
still advances one playback second on short clips and five otherwise.

- On Android, the paused 20-minute example jumped from 12 to 17
  seconds and back. The requested capture changed by 250 seconds in
  each direction. The 24 example pictures were 50 seconds apart.
- Chromium checked the short jump to 09:00:10 and the J shortcut
  back to 09:00:00. In reading mode a five-second step back from
  45.6 seconds showed 09:03:20. The reverse step showed 09:03:40.
  When a touch drag followed a jump and the image response was held,
  尋找 09:00:20… remained visible past the first timer. The decoded
  blue picture replaced it before the finger lifted.

### Connection hints and pending pictures

Each Android segment without a known phone picture shows 需連線
beside its time range and in its accessible name. The 45-minute
fixture checked this before any playback, with both parts saved,
and after evicting the bookmarked first part's only phone picture.
In that build the first part carried both 續播 and 需連線. A tap on the
main card still played the second part immediately. [The revised
labels](#the-range-behind-a-tap-on-a-long-visit) make this choice visible
before the tap.

An unpaired phone now counts queued pictures in the preview and player.
The emulator displayed 1 個尚未上傳 with a synthetic queued picture at
position 58 of 121. After acknowledgement, a new process restored the
saved picture without a pending count. In an earlier landscape test
both simulated uploads had already finished. The current [landscape
example](#pending-pictures-in-landscape) includes two fresh queued
pictures. Pairing, consent, upload and retention rules are unchanged.

### Sparse local days and queued captures

After twelve indexed misses the day lookup now pairs each forward
probe with one from the recent end, for at most 24 additional probes.
It reuses the verified results in the range pass. The existing
destination, deletion, app, exclusion and interval checks still apply
before a card becomes playable.

In the 60-visit unit fixture, a single eligible picture at visit 48
took 38 metadata reads to preview, down from 49. Visits 14 and 59
each took 16 reads. The complete pass still read all 60 once. In a
100-picture example with only the first 40 in scope, a readable final
picture did not enable the card. With no readable pictures the lookup
stopped after 40 in-range and 24 additional checks. Middle matches can
still require a linear scan, and extra probes can delay some matches.

Three unpaired Pixel 7 processes with only visit 48 eligible reached
the card at 876, 883 and 885 ms. Programmatic click to first draw was
206, 195 and 195 ms. The fixture polled readiness every 75 ms. This
does not establish a latency improvement. These runs preceded the
directory change below. TalkBack stayed off on the phone. The two
dedicated test packages and synthetic records were removed.

Android now lists queue, retry and saved replay candidates in one
directory pass. It filters out unrelated names before checking file
types, preferring queued and retry records over saved duplicates.
The unit fixture checks the pass count, duplicate precedence, equal
timestamps and exclusion of text-only records and metadata.

The unpaired emulator startup package held 2,169 encrypted queue
records with individual encrypted indexes. The 2,048 older records
reused one synthetic image. The selected 20-minute visit used 121
varied samples. Each row used a new app process on the same emulator
with warm filesystem caches, touch events sent through instrumentation
and TalkBack off. The change between builds was the directory lookup
and a test assertion for a programmatic click outside these trials.

| Candidate lookup | Process to card (ms) | Release to picture commit (ms) | Release to full slider (ms) |
| --- | ---: | ---: | ---: |
| Three listings | 1556 | 454 | 359 |
| Three listings | 1301 | 400 | 261 |
| Three listings | 1603 | 456 | 296 |
| One listing | 1581 | 429 | 253 |
| One listing | 1495 | 429 | 272 |
| One listing | 1530 | 436 | 268 |

A separate programmatic click confirmed the player reported exactly
121 pending pictures. These small overlapping samples do not prove a
speedup. The test covers an accumulated queue with a single displayed
visit. It does not measure thousands of distinct visible visits, the
storage quota at capacity or a reboot. Both temporary packages were
uninstalled after removing the synthetic records.

The final Android run passed 213 unit tests, debug and sandbox builds,
lint, unpaired position handoff, player ownership and period fixtures.
Muted TalkBack on the emulator passed playback, progress, single-step,
reading speed, full-screen return, zoom and picture information checks.
Accessibility was restored to off. Web timeline tests, all 33 Chromium
cases, Rust fmt, clippy with warnings denied, tests (115 passed, one
ignored) and audit (six allowed warnings) passed. Human listening,
mobile Safari with VoiceOver, cellular performance and battery impact
remain unverified.

### Finding a capture minute and keeping the reading position

The first version of the minute menu opened through 資訊 → 跳至時間.
The menu lists the first available capture in each minute with pictures.
Choosing one pauses there. A longer replay with chapters keeps its
existing 跳至時段 control. Neither choice requests a new capture.

- On the Android emulator, 24 captures at 50-second intervals yielded
  20 choices. Selecting the second minute landed at capture offset
  01:40, two playback seconds into the clip. The 00:50 picture belongs
  to the first minute. The speed and paused state were preserved.
- Chromium listed four choices for 24 captures spaced ten seconds
  apart. Choosing 09:02:00 displayed picture 13, collapsed the information
  panel and returned focus to 資訊. Choosing 09:00:00 restored the start.
- The Android player remembered a panned portrait position across
  a smaller portrait picture, a wide picture and a return to portrait.
  The wide picture can temporarily center an axis that fits in full.
  Chromium previously reset the horizontal transform origin from 75.43%
  to 50% after a 390 × 860 to 1280 × 390 round trip. It now restores
  the original value. A separate touch test panned down and pinched
  a second time. The selected line stayed within 0.2 percentage points
  of its previous position at the center. Both Web tests failed before
  the changes. These checks do not measure the feel of a physical pinch.

Android passed 213 unit tests, both builds and lint. The emulator
passed the four-picture sequence, period menu, segment labels and
muted TalkBack regression checks. TalkBack did not select a minute.
Accessibility was restored to off. Web timeline tests and all 33
Chromium cases passed, including the expanded information axe scans.
Rust fmt, clippy with warnings denied, tests (115 passed, one ignored)
and audit (six allowed warnings) passed. No physical phone was used
for the minute menu or reading position changes.

### Choosing a minute from the caption

In both players, the capture time beside the app name now opens
跳至時間 directly. A small arrow appears when a short clip has pictures
in at least two different minutes. A single minute needs no menu.
Longer replays keep 跳至時段 on the playback clock. The two clocks serve
different purposes. Choose the capture time to find a particular
minute of the day. Use ± to move one or five seconds along the movie.

- On the muted Android emulator, TalkBack double taps opened the
  20-choice menu and selected the second minute. The slider read 2,000 ms
  and the accessible time matched the first picture in that minute,
  100 seconds after the start. The test explicitly focused the caption
  again to read its popup state. It did not assess spoken audio.
- Chromium opened the time control without expanding 資訊. The test
  dispatched pointer down during playback, verified the pause, selected
  09:02:00 and checked focus and picture 13. A screenshot exposed a
  reset to a clipped prompt when switching speeds. The test now checks
  the displayed minute and picture again at 慢讀 and 1×.

### A long visit changes while the card is open

The Android main card prefers the last watched part available on the
phone. If its local index comes back empty, it can check the other
advertised phone parts before waiting for the server. The extra lookup
runs once on the index worker and stops at the first eligible match.
The new player checks the chosen part again within its own time window.
An explicit time button, a restored player or a later refresh cannot
trigger this automatic switch. No extra pictures or positions are saved.

On the emulator, both halves of a 45-minute visit had phone pictures.
After watching the first part, the fixture deleted its only picture
while leaving the card on screen. Tapping the main card played the
second part. The first still advertised server pictures and changed
to 需連線. The loopback service was unavailable. The test then restored
the file, opened part one explicitly and repeated the eviction with
a rebuilt list. A separate unit test excluded other destinations,
other apps, capture gaps and a pending deletion.

The first Android caption layout moved the play button up 46 pixels
when a retry button appeared and the pending count wrapped. The time
and pending count now share one target at least 48 dp high. The emulator
checked identical play button bounds before and after pausing.
A programmatic click also left keyboard focus on the new menu, keeping
the side panel visible. The test verified that keyboard focus stayed
on the visible time menu after 3.6 seconds. It then injected a touch on
Play and verified the zoomed picture regained at least 90% of the width.
That build used an 11:00–11:20 garden visit. The current examples use 23:00–23:20.

Android passed 214 unit tests, debug and sandbox builds and lint.
The emulator passed ownership, period and muted TalkBack checks.
Accessibility was restored to off. Chromium passed all 33 scenarios
including the 12 full-page axe scans, and Web timeline tests passed.
Rust fmt, clippy with warnings denied, tests (115 passed, one ignored)
and audit (six allowed warnings) passed. These checks did not measure
human speech comprehension, mobile Safari with VoiceOver, battery use,
cellular performance, or cold caches after a reboot.

### More room for the picture in full screen

In a portrait period, Close, the capture time, picture information and
zoom now fit on one row when there is space. The Android pane title
still names the period. The [current portrait view](#the-period-title-in-portrait) also shows it above the capture time. The circled i opens picture information and
the magnifying glass switches between zoom and fit. Both players give
these controls accessible names and tooltips. An interrupted list
request in this build used the text 重試其他畫面. The [current control](#reading-and-seeking-while-paused) says 重試載入.

- The Android 16 emulator reported a 136 px camera cutout inset and
  zero visible system bar inset on a 1080 × 2400 display. The close
  button started at y = 136 in both builds. With two pending captures
  and the retry action, the picture started at y = 262 instead of 388.
  The stage grew from 1,571 to 1,697 px high. The fixture checks the
  close button against the reported insets and the caption against
  the measured button height. An earlier screenshot had a darker patch
  behind the caption. The refreshed sample shows one continuous background
  with no keyboard focus on the time selector.
- In landscape, both players now target a third of the width for the
  controls, bounded to 280–336 dp or CSS pixels. With controls visible,
  the emulator measured a 1,465 px stage and a 798 px panel on a 2,400 px
  display. The remaining 137 px include the cutout and an announcement
  view. Chromium verified at least 60% stage width at 844 × 390.
  With controls hidden, enlarged pictures still get at least 90%.
- Chromium verified that Close and Zoom share the same top edge in
  full screen at 390 CSS pixels. The emulator repeated the 260 dp,
  200% text checks with the longer retry label. Muted TalkBack selected
  a minute, enlarged the picture, returned to fit, opened information
  and focused the delete control. Accessibility was restored to off.

All 214 Android unit tests, debug and sandbox builds and lint passed.
Web timeline tests and all 33 Chromium cases passed. Rust fmt, clippy
with warnings denied, tests (115 passed, one ignored) and audit (six
allowed warnings) passed. These layout checks used synthetic data.
Human listening, mobile Safari with VoiceOver, battery use and cellular
performance remain unverified.

### The range behind a tap on a long visit

On a collapsed card, 播放 or 續播 marks the time button that the main
card will open. The card's accessible name includes that action and
range. Opening the player changes the card action to 收合時段回放.

Both clients prefer the most recently watched eligible part and otherwise
start with the first eligible one. Android considers parts with phone
pictures first so a tap does not wait for a server. If the most recently
watched part requires a connection and another part is on the phone,
上次 … · 需連線 keeps the earlier choice visible. Its button still requests
that part and can resume it. Each part has its own position. A stale
list can still require a fallback if a picture disappears before opening.

The Android emulator checked that the main card's spoken action and
range matched its primary time button, and that the actual playback
window matched the chosen range. In the 45-minute fixture the first
part was watched and then evicted. With the old list, a tap recovered
to the second part. With a rebuilt list, the first button indicated
上次 and 需連線 while the second showed 續播. A direct selection still
opened the requested part. The loopback journal was unreachable.

The Web list and schedule already used the most recent valid position.
Chromium checked the list button labels against the requested intervals
in a 45-minute visit, after it grew to 46 minutes, and after the first
23 minutes expired with the list still open. The main card rechecked
the window, opened the second part and removed the expired shortcut.

### Previewing several periods in one batch

For indexed phone pictures spanning over 30 minutes, Android tries
the first candidate in each display group or long-visit part. If more
than twelve starts are available, it samples across them including the
first and last. The full pass reuses verified metadata. Missing indexes
keep their existing lookup path. A missing or rejected candidate can
leave a period unavailable until the full pass.

A unit test built six hours of ten-second observations as 2,160 queued
records and 2,160 matching visit intervals. The first preview read twelve
metadata records. Ten of the twelve half-hour periods were immediately
playable, including the last one. A different destination and an app
mismatch disqualified the other two proposed starts. The completed pass
read each metadata record once in total and enabled the later valid
visits in both periods. The fixture used memory-backed storage and read
no picture bodies. These counts do not measure encryption, rendering
or elapsed time on a device.

A separate Android 16 emulator check used the dedicated startup package
with 2,169 encrypted queued pictures from `seedBacklog`. The `periods`
action supplied twelve 30-minute visits over the last 2,160 pictures.
An initial test window ended a millisecond before the seeded visit
finished and failed its check. Moving the window forward one sample
covered the full visit. In three new instrumentation processes:

| From entering the day lookup | First | Second | Third |
| --- | ---: | ---: | ---: |
| All twelve starts verified, 12 metadata reads | 124 ms | 129 ms | 90 ms |
| All twelve ranges complete, 24 reads total | 137 ms | 143 ms | 100 ms |

The older entries reuse one compressed synthetic picture in distinct
encrypted envelopes. All starts matched. Unlike the unit case there
were only twelve visits to check, so each needed just its first and
last picture. These are warm-cache lookup measurements. After a stall
under memory pressure, emulator executable files had been read into
the host cache. The timer excludes process startup, app lookup, UI
layout, image decoding and display. The test removed its records and
both dedicated packages afterward.

The emulator passed replay ownership, period and muted TalkBack checks
with accessibility restored to off. The two longer-range checks used
synthetic data. The six example images still illustrate a short visit
where there is no segment choice. Physical cold-cache timing, cellular
performance, power use, human listening and mobile Safari with VoiceOver
remain unverified.

### Crossing a gap in a mixed replay

The 900 ms wait in earlier playback checks now applies as an upper
bound. During playback Android and Web allow one picture's duration at
the chosen speed, bounded to 250–900 ms, for a stalled request. Once
that time passes, Android can continue with a later phone picture or
a decoded picture. Web can continue within its in-memory buffer. Both
announce skipped pictures. The original request can still finish.
The separate allowance for the initial Android preview is unchanged.

For a dense sequence of ten-second captures, both timeline tests check
750 ms for the second picture at 1× and 250 ms after the opening ramp.
At that point 0.5× waits 500 ms and 4× waits 250 ms. Slow reading waits
900 ms. These are thresholds. A later picture can still take time to
decode and playback can still stop when nothing else is available.

In Chromium's virtual clock test the middle of three pictures remained
blocked. The first was still visible at 1,600 ms. By 1,840 ms playback
had reached the third. An explicit seek back to 1,100 ms waited for
the requested picture and stayed paused when the request completed.

On Android a paused seek can offer a jump after the 400 ms loading
hint, even if the next phone picture has not been decoded. The user
must choose it. The player checks expiry and resolves the selected
picture again when tapped. The existing return to the last displayed
picture at an interrupted tail remains available.

The emulator blocked both network readers at 09:00:20 and 09:00:30.
A paused step stayed at 09:00:20 until the test tapped 跳至 09:00:40.
The position remained at 09:00:40 and paused after both requests
completed. The playback cases also covered local files disappearing
after upload and a return to the last loaded picture at an offline tail.

Android passed 215 unit tests, debug and sandbox assembly and lint,
the emulator ownership and period checks, and the muted TalkBack run.
The emulator ended with accessibility off. Web timeline checks and
all 33 Chromium scenarios passed, including the twelve full-page axe
scans. Rust formatting, clippy with warnings denied, tests (115 passed,
one ignored) and audit (six allowed warnings) passed.

### Reading and seeking while paused

Tap 重試載入 to retry a failed list request on either platform.
In Android full screen with a readable period picture,
the action is under 畫面資訊. Touch exploration keeps a direct action.
The direct button's tooltip and accessible name are 重試載入其他回放畫面. The retry
target measured at least 48 dp on Android at 260 dp width and 200%
text size, and at least 44 CSS pixels on Web. The Android inline and
portrait examples show two pending uploads. Both were acknowledged
before the fixture added two more for the landscape check. A failed
manual list retry briefly shows 重試失敗 and announces that the loaded
part can still play. Background checks stay quiet. Both tests exercised
another manual retry that extended the paused timeline in place.

In full screen, zooming and pausing now lets the controls retract in
portrait as well as landscape. The first tap brings them back without
playing. Keyboard focus on a control keeps it visible. Android also
keeps controls visible under touch exploration. In the emulator test,
a programmatic click initially held focus and prevented hiding. With
an injected tap on the up arrow, the enlarged portrait stage grew from
1,571 to 2,263 pixels high on a 2,400-pixel display. After another tap
the pan arrows returned. The test checked the paused position, zoom
and pan across the return to the card. Chromium checked the paused
320 × 740 fallback window, where the stage occupied at least 90% of the
height after the controls retracted.

When a paused seek takes 400 ms, Web offers another picture already
in memory if one is available. It prefers a later picture and checks
expiry and availability on activation. In the virtual clock case there
was no option at 399 ms. At 400 ms the player still requested 09:00:10
and offered 跳至 09:00:20. Pressing Enter returned focus to the picture.
The late response left the selection paused at 09:00:20. Stepping
back used the original 09:00:10 response without another request. A
second case failed the request after the hint appeared and used 重試
to recover the original picture.

The Android emulator held the phone reader at 09:00:20 while the
network reader decoded 09:00:30. Playback advanced with a one-picture
skip notice. A paused step stayed at 09:00:20 until the test chose
查看已載入的 09:00:30. Releasing the phone read kept the selected
picture paused. While that reader is busy the player offers only
decoded alternatives. Automatic skips for a slow phone read search
within the playback prefetch distance (one to twelve pictures depending
on speed). That build used one phone reader. See the later
[offline checks](#when-a-phone-read-stalls-offline) for the current limit.

A separate Chromium case returned HTTP 404 for the final picture.
The clock paused at 1,750 ms, with the current page's bookmark on that
missing 09:00:20 picture. The error identified the prior picture still
on screen as 09:00:10. Retry kept that picture labelled. An explicit
seek to the missing picture cleared the old pixels. This also covers
the distinction between an unavailable ending and a completed clip.
This build could wait for a request timeout if all three network
requests were blocked. The [later test](#a-delayed-first-picture-and-three-blocked-requests)
covers a fourth request in that situation.

### A second candidate for an unavailable period

On a long, fully indexed Android day the player still offers the first
set of verified periods immediately. In any of the sampled periods
whose first candidate did not match, it checks one more candidate if
present. It can publish one further preview before the full pass.
The second preview does not replace an open player.

In the six-hour unit fixture with 2,160 visits, ten half-hour periods
were available after twelve metadata reads. The other two had a
destination mismatch and an app mismatch at their respective starts.
After fourteen reads all twelve periods had a playable picture. Visits
181 and 361 were offered in place of 180 and 360 (zero-based).
Neither rejected visit became playable. The full scan still made
2,160 metadata reads in total and read no image bodies. Two consecutive
misses or a period outside the sample can still require the full pass.
These are read counts from a memory-backed test. The earlier emulator
timings covered twelve successful starts with no second pass.

The Android checks passed 215 unit tests, debug and sandbox builds,
lint and the emulator ownership suite. The emulator period and muted
TalkBack checks ran before the second-candidate and manual retry
changes. One TalkBack run timed out waiting for window focus during
a concurrent build. The isolated rerun passed, including selection
of a minute and reading speed, full-screen focus return and zoom.
The emulator ended with accessibility off. Pixel 7 was untouched.

Web timeline tests and 36 Chromium scenarios passed, including twelve
full-page axe checks. Rust formatting, clippy with warnings denied,
tests (115 passed, one ignored) and audit (six allowed warnings)
passed. These runs do not establish speech quality, mobile Safari
with VoiceOver support, battery cost, cellular performance or latency
after a reboot.

### Finding more periods before the full scan

On a long day with indexes for every candidate, Android still checks
up to twelve starts distributed over the day first. It can then check
starts outside that sample, followed by the second, third and last
candidates of periods still missing a match. If there is room left,
the player checks the fourth and fifth candidates, then the middle,
quarters and smaller intervals in turn. Each unresolved period gets
one turn per round. These early passes together consider at most
48 distinct references and publish at most two previews. The full
scan reuses earlier checks. File timestamps alone never enable playback.

The six-hour fixture still offered ten periods at twelve reads and
all twelve at fourteen. A separate test used thirteen half-hour
periods. Twelve had ten candidates each and one had 180. Three
of the shorter lists had a single match at the third, last or fifth
position. Only picture 91 matched in the longest list. One period
had no match. The second preview offered all twelve valid periods,
including the one outside the initial sample. It rejected every mismatched destination and read
each metadata record at most once across the previews and full pass.
These in-memory tests count reads. They do not measure display latency.
An isolated match deeper in a period or outside the budget may still
require the full scan.

### A delayed first picture and three blocked requests

- The Android 16 emulator held the first phone read at 09:00:00. A
  separate reader decoded 09:00:10. At the opening deadline (900 ms)
  the paused player could use that picture. The test verified the
  visible bitmap, capture time and slider at 1,000 ms, then released
  the first read and checked that it did not displace the picture.
  An explicit seek cancels opening recovery. In this test the second
  picture came from the server. The [offline checks](#when-a-phone-read-stalls-offline)
  cover the case where both pictures are on the phone.
- A Chromium test blocked requests two through four in a five-picture
  clip. At virtual time 1,600 ms the first picture was visible with
  no request for the fifth. After the stall threshold, Web cancelled
  one speculative fetch and requested the fifth picture. It retained
  the current request and allowed at most three simultaneous reads.
  The fixture paused on the fifth picture and stepped back to the
  fourth after releasing the gate. The player tries this once per
  stalled target. If that additional request also stalls it can
  still wait for the network timeout.

### When a phone read stalls offline

The Android 16 emulator ran synthetic tests with all pictures on
the phone. The test deliberately blocked a read. No server response
or previously decoded next picture was available.

- With the first read blocked, the next local read started no sooner
  than 400 ms after loading started. The paused player used to wait
  at least 900 ms before showing the second. It now displays the
  decoded phone picture as a preview while keeping the original
  position. See the [two release timings](#previewing-before-the-opening-deadline).
- With the second read blocked, playback skipped one picture and
  continued on the third. A separate paused step stayed at the second.
  The option to return to the first remained stable as the third
  loaded. Tapping 下一張 reached the third before the second was
  released. The delayed result did not move the paused position.
- Initially, blocking two phone reads left the third worker idle.
  The updated Android 16 test held 09:00:10 and 09:00:20 until the
  player displayed 09:00:30. The third read started no earlier than
  900 ms after opening. The test paused there, checked that the fourth
  read had not started, released both reads and verified that prefetch
  resumed without moving the picture or playhead.
- With just two workers, the test held both reads for a further
  750 ms and checked that the third began only after release. Local
  reads normally run one at a time. Only the initial fallback can
  use a third worker, within the next three pictures, when available.

If all workers stall or no nearby picture can be decoded, the
player can still wait. The 900 ms grace period does
not guarantee a time to first picture. These tests exercise scheduling
and navigation with synthetic bitmaps. They do not measure flash
storage or decryption latency.

### Centered playback controls

Speed sits to the left of the transport and full screen to the right.
The Android period test checked the play button within one pixel of
center and the same bounds after pausing. At 260 dp width and 200%
text size the separate rows kept every main action at least 48 dp
wide. The top-left button in an expanded period now announces
結束全螢幕，返回卡片. Standalone playback retains 關閉回放.

At 320 and 390 CSS pixels Chromium checked all five targets at
0.5×, 1×, 2×, 4× and 慢讀. In all ten combinations Play measured
52 × 52 CSS pixels with zero horizontal offset from the center of
the row. The other four controls were at least 44 × 44 CSS pixels.
The regression test allows one pixel of rounding. When the row has
room, extra space separates each clock from the adjacent step label.
The chapter test measures the outer touch target including its border.
The six synthetic screenshots use the same 23:00–23:20 garden visit.

Android passed 216 unit tests, debug and sandbox assembly, lint, the
emulator ownership and period scenarios, and muted TalkBack actions
including minute and speed selection, zoom and full-screen return.
Accessibility was restored to off before shutdown. The emulator
checks preceded the change to the order of long-day lookups. Unit
tests covered that change. Web timeline checks and all 37 Chromium
scenarios passed, including twelve full-page
axe scans. Rust formatting, clippy with warnings denied, tests (115
passed, one ignored) and audit (six allowed warnings) passed. No
physical phone was used in this round. Human listening, Safari with
VoiceOver, cellular service, cold caches after reboot and battery
impact remain unverified.

### Fine seeking on the picture

Start dragging sideways on a picture at its original scale. Move
the finger up by 64 dp on Android or 64 CSS pixels on Web and keep
dragging sideways. 微調 appears beside the capture time. A full
width now covers a quarter of the clip or six playback seconds,
whichever is shorter. Return to within 40 dp or CSS pixels of the
starting height to resume ordinary seeking. Each change of scale
keeps the playhead at the point already reached. The picture
information panel explains the gesture. A vertical gesture still
scrolls the list. A magnified picture still pans.

The Android period test moved from 12 to 18 seconds, entered fine
seeking, dragged back a quarter width to 16.5 seconds and exited fine
seeking. Dragging back another quarter width reached 10.5 seconds.
Chromium used a 256-picture clip. A quarter width at fine precision
moved playback by 1.5 seconds. Moving up and down at a fixed horizontal
position left the playhead in place on both platforms.

### Pending pictures in landscape

The Android 16 emulator added two queued captures to 23 saved ones
before rotating a paused, zoomed period at 2,350 ms. The [landscape
picture](screenshots/android-landscape-051.png) shows 2 個尚未上傳 on
one line without truncation. The stage occupied 1,465 of 2,400 pixels
of width. The count remained visible on Play. After the two simulated
acknowledgements the caption and accessible time menu both went from
two to one to no pending count. The remaining 23 saved pictures played
on the original 23-second timeline.

An initial fixture backdated queue insertion by 70 seconds relative
to the last saved picture. The existing 60-second future timestamp
check removed that picture, leaving 22 seconds after both receipts.
The fixture now uses the same insertion clock as the capture service
and verifies that all 25 pictures are present before opening. The
retention rules and the 2.5-second test timeout are unchanged.

### Progress queries during playback

The Android progress control supplies the current time, total,
capture time and app directly to each accessibility node query.
Polling the node no longer writes back to the control. On the muted
emulator with TalkBack active, twelve queries 120 ms apart returned
multiple positions while the stored description stayed unchanged
and the canvas retained 回放畫面，播放中. Explicit progress changes
still updated the spoken position. The test also passed on-demand
description, pause, minute selection, slow reading, full-screen
return and zoom. Accessibility returned to off. These checks cannot
establish how often a person hears speech or how clear it sounds.

### Overlapping cards and a delayed bookmark

The Android day reader now checks matches per displayed group or
long-visit part. A match on another card at the same instant cannot
stop that search. A unit test used three user cards from the same
20 minutes. The first preview offered only Notes. The second also
offered Calendar. The third app had no qualifying capture and stayed
unavailable. The 48-candidate limit and the two-preview limit still
apply, so a sparse match can still wait for the full pass.

In a 24-picture emulator test the saved position was 23.7 seconds.
The last local read was blocked. In that build, after the 900 ms
opening grace period the previous picture appeared as a preview. The slider
remained at 23,700 ms and the live region had no ready message.
Releasing the read showed the final picture and triggered readiness.
The test resumed to the natural end and verified that the bookmark
was cleared. The preview needs a readable previous picture and a free
worker or a cached copy. It only applies to opening the replay.
[The latest test](#holding-the-bookmark-in-full-screen) also covers
an unreadable neighbour and a full-screen round trip.

### Readiness and direct activation on Web

Chromium held back the first picture for 750 ms of virtual time.
There was no ready message. After the first canvas appeared the
status region contained 回放已就緒. In full screen, with controls
hidden, direct activation of the stage without a pointer event
paused playback and restored the controls in one action. An ordinary
touch still only reveals the controls on the first tap. The direct
activation test uses a DOM click and does not establish VoiceOver
behavior on iOS.

All 39 Chromium scenarios passed, including twelve full-page axe
scans. Android passed 217 unit tests, the debug and sandbox builds,
lint and the emulator ownership and period scenarios. Rust formatting,
clippy with warnings denied, tests (115 passed, one ignored) and audit
(six allowed warnings) passed. The physical phone was untouched.

### Offline availability on a period card

Android can start a replay as soon as it finds one eligible phone
picture. Only the completed lookup can add 離線無畫面 to a period
in an offline timeline. The period must have no playable phone
picture and the cached timeline must explicitly identify a replay
within the server lookup window. The card still opens details. The
label makes no promise that connecting will recover the pictures.

The first two previews of a 2,160-visit test discarded a previous
scan's completion flag. The final result restored it. The label
does not require an extra read or a network request. The emulator
checked both the visible label and the accessible name with an
explicit match, a partial lookup, an absent or false server flag
and an expired visit. The label appeared only for the completed
match. In this build an unverified card still opened details until
the lookup finished. [The current handling of a tap during a scan](#opening-a-period-while-android-is-checking-the-day)
keeps details separate.

### Discovering fine seeking

On the first horizontal picture drag in a clip of at least 15 playback
seconds, 上移可微調 appears under the target time. The gesture needs
64 dp or CSS pixels of space above the starting point and a picture
area at least 200 wide and 160 high for the hint to appear. Fine
seeking itself works on shorter clips too. Entering fine mode or
ending the drag dismisses the hint. The flag lasts for one Android
process or Web page and never goes to disk. The progress slider,
vertical list scrolling and dragging a magnified picture do not
trigger it.

Android and Chromium tests saw the hint on the first drag, changed
precision in both directions and checked that a second drag left the
hint hidden. That build paired a short list with a refresh
arrow on both platforms. Its label remains 重試載入其他回放畫面.

### Holding the bookmark in full screen

The Android emulator repeated the 23.7-second test twice. The last
picture was blocked in both cases. In the second case the preceding
picture also failed to decode. The player can try up to three earlier
phone pictures, one at a time, within the existing worker limit.
The first run showed picture 23 and the second showed picture 22
of 24. The preview stayed visible in full screen and on return.
The slider stayed at 23,700 ms throughout. Releasing the final read
displayed picture 24 and announced readiness. Playing to the end
cleared the bookmark. A delayed server opening with a following
phone picture still selects that picture on full-screen entry.

### Web progress with keyboard focus

While the slider has focus, its accessible text updates with each
displayed playback second and when playback skips a stalled picture.
Chromium kept focus on the slider as playback skipped from 09:00:10
to 09:00:20 within the same displayed second. The accessible value
changed to 09:00:20 and then advanced from one to two elapsed seconds.
This avoids rewriting the description on every animation frame.
Ordinary captures within a second can still share a spoken update.

Android passed 217 unit tests, debug and sandbox assembly, lint,
the ownership and period fixtures and muted TalkBack actions.
Accessibility was restored to off. The two updated Android examples
use synthetic data from the first test run. The second run also
covered the delayed bookmark in full screen. Chromium passed all 39
scenarios including twelve full-page axe scans. Rust formatting,
clippy with warnings denied, tests (115 passed, one ignored) and audit
(six allowed warnings) passed. The physical phone was untouched.
Human listening, mobile Safari with VoiceOver, battery consumption,
cellular service and cold caches after reboot remain unverified.

### Opening a period while Android is checking the day

An early day snapshot explicitly marks its phone lookup as incomplete.
A recent period without a verified picture shows 確認回放中 and keeps a
separate 回放 button. Tapping 回放 opens the inline player and
looks up that range immediately. The player can display the first
eligible picture without waiting for the day scan. A card with only
protected activities or entirely outside the 72-hour queue window
does not get this provisional action. An absent scan flag, including
a cached server hint by itself, cannot enable it either.

The action is a search. It does not assert that the phone has any
pictures. It uses the regular checks for destination, time, eligibility
and deletion before showing a picture. A search can come up empty
or take time on a sparse day. A server-only result still requires a
connection. The completed day replaces the list after the player closes.

The Android 16 emulator opened a 20-minute period without any starting
picture hint, local time bounds or server replay flag. One tap started
playback of 22 saved and two queued synthetic captures. The completed
day arrived while the player was open. It left the player in place
and replaced the checking label with the offline time range on collapse.
The original fixture supplied only the provisional card and failed
its assertion about the final range. It now delivers both snapshots.

### The period title in portrait

[Android full screen](screenshots/android-replay-player-051.png) puts
the period title above the capture time in the same touch target. In
the emulator both 整理花園筆記 and 2 個尚未上傳 fit without truncation
with the list retry under 畫面資訊. The stage still started at pixel 262 and
measured 1,697 pixels high below the 136-pixel camera cutout. Longer
titles can truncate. The pane name keeps the full title. The six
player examples use the same synthetic 23:00–23:20 period.

Web also displays the period title with the app in portrait full
screen. Chromium at 320 and 390 CSS pixels wide showed the complete
synthetic title alongside the minute selector. The toolbar test
checks the title and the alignment of Close and Zoom. The expanded
information view uses the available width for its description.

### Distinguishing a preview from a blocked target

Android now keeps 預覽 visible while a previous picture stands in
for a blocked bookmark. Progress queries distinguish the target time
and app from the visible time and app. The test holds a preview for
another 1,300 ms, beyond the 1,100 ms duration of ordinary gap
messages, then opens full screen and returns. The preview must
still be labelled at 23,700 ms. Once the requested picture appears,
the preview label must disappear and readiness must be announced.

### Touching a full-screen picture with hidden controls

Web passes the first contact through to the picture so a horizontal
drag can seek immediately. A tap still wakes controls without
pausing. The Chromium test uses a 200 CSS pixel drag in landscape
during slow reading and checks for more than eight playback seconds
of movement before release. After release, playback resumes.

In an additional trial the drag covered 200 CSS pixels in one move
and ended roughly 50 ms after touch-down. Chromium delivered a new
pointer-down and pointer-up on Pause about 65 ms later without
dispatching a click. Removing the player's call to preventDefault
did not change the result. The regression test holds the contact
at the selected position for 180 ms and moves one more pixel before
release. This allowed a subsequent tap to generate a click. The
[later quick pause test](#pausing-immediately-after-a-fling) also
covers releasing without that hold.

Android passed 217 unit tests, debug and sandbox builds, lint, both
emulator fixtures and muted TalkBack actions. The progress node
distinguished the two synthetic app names at a held bookmark.
Accessibility was restored to off before shutdown. Chromium passed
39 scenarios including 12 full-page axe scans. Rust formatting,
clippy with warnings denied, tests (115 passed, one ignored) and
audit (six allowed warnings) passed. No physical phone was used in
this round. Human listening, mobile Safari with VoiceOver, cellular
service, battery use and cold caches after reboot remain unverified.

### Capture times above the track

Drag or focus the slider with the keyboard to see three
labels at a quarter, half and three quarters of the playback duration.
Each label shows the capture minute at that position. Elapsed and total
playback times stay below. Dragging shows the exact target second.
The slider keeps its existing touch area and accessible value. The
labels have no separate tab stops or live announcements.

The labels come from the picture the slider would select, so a gap
in real time cannot produce a label for a missing minute. When two
positions share a minute, both players omit the set. Android also
omits it if the text would crowd the thumb or the next label. Web
keeps the native track in forced colors and hides the labels on
narrow tracks.

The Kotlin and JavaScript tests use 121 pictures ten seconds apart.
Counting from zero, the labels refer to pictures 25, 57 and 89 in
time-lapse playback and 30, 60 and 90 in slow reading. A second test
with long gaps reaches pictures 1, 3 and 4. Chromium at 320 and 390
CSS pixels checked each center within one pixel of the thumb position
and verified that the range input receives touches over the text.

### Searchable cards on a sparse day

When no verified preview has been published by the twelfth candidate
read and another read is needed, Android publishes a copy of the day
with all earlier phone availability hints removed. A reader can tap
確認回放中 while the rest of the scan runs. This adds at most one
provisional snapshot. A verified hit within the first batch or a
short scan avoids that extra render.

In the 60-visit test with only visit 48 eligible, the provisional
list appeared after 12 metadata reads, the verified preview after
38 and the final result after 60. The tests also passed with the
first match at positions 13, 14, 59 and 60. These are read counts.
Opening the directory, preparing app names, UI scheduling and the
scoped player lookup can still delay the first picture.

A provisional long card now starts with the remembered segment or
first recent segment. On a local miss the automatic choice can
switch to a verified sibling. The emulator checked a 45-minute
visit with only the second half on the phone. Without hints or a
bookmark the first window covered the first 22½ minutes. The
picture and resulting bookmark came from the second segment.
Opening another provisional card for the same visit with that
bookmark started directly in the second half. The separate whole
activity action still opened all 45 minutes.

### Pausing immediately after a fling

The following timing rules describe an earlier workaround. The
[current gesture handler](#native-taps-after-a-fast-scrub) removes
the 350 ms window and the list of individual controls.

After a touch scrub resumes playback, Web accepts the first touch on
Pause within 350 ms if it ends on the button within 350 ms and moves
less than eight CSS pixels. A following physical click from that touch
is consumed. Keyboard activation and direct assistive clicks still
use the normal button action.

In a separate Chromium event trace a 200 CSS pixel drag took 67 ms.
The next touch on Pause came 105 ms after release. Chromium sent
pointer-down and pointer-up without a click. Playback paused and
stayed paused. A second drag with a hold took 251 ms. A tap 66 ms
later included a click. Playback again paused once. This initial test
covered Pause. [Later tests](#jumping-immediately-after-a-fling)
also exercise time jumps and single-picture steps.

The first ordinary Android period test found TalkBack enabled on the
muted emulator and failed because the retry action remained available.
The ordinary and touch exploration cases passed separately with their
intended settings. Accessibility was off before shutdown. In the current garden
example, dragging reveals 23:05, 23:10 and 23:15 above the track.

Android passed 218 unit tests, debug and sandbox builds and lint.
Chromium passed 39 scenarios including 12 full-page axe scans.
This round used no physical phone. Human listening, mobile Safari
with VoiceOver, battery use, cellular performance and cold caches
after reboot remain unverified.

### Jumping immediately after a fling

A Chromium touch trace reproduced a missed −5 秒 action during
playback. A 200 CSS pixel drag took 51 ms. The tap began 83 ms
after release. Chromium delivered pointer down and up without a
click. The clock advanced 63 ms. With the fix the clock moved back
4,936 ms while playback continued.

Web now accepts the first stationary touch on Play or Pause, either
time jump or either single-picture step after a touch scrub. The
tap must begin within 350 ms, end within another 350 ms on the same
button and move less than eight CSS pixels. A second contact or a
cancel event drops the pending action. A matching browser click
cannot repeat it. Chromium also checked both directions while paused,
with a fast release and a release after a 180 ms hold. Time jumps
moved exactly five seconds. Picture steps landed at the adjacent
two-second boundary in reading mode. Other buttons use normal clicks.

### Landscape pan controls and full-screen titles

When a magnified picture has no chapter selector, the landscape
panel offers 平移 in the clock row. It reveals the four direction
buttons. Dragging the picture still works immediately. Android keeps
the directions visible when the same space carries a preview or
index message. A chapter selector keeps its original place.

On the Android 16 emulator the picture occupied 1,465 of 2,400 px.
Expanding and collapsing the arrows kept the reading point. The toggle
and the tested direction each measured at least 48 dp on both axes.
The visible and accessible pending counts went from two to one to
none. One run timed out before rotation while checking full-screen
state. An unchanged rerun passed. A poster can appear before the
controls are usable, so the fixture now checks the viewport, enabled
slider and both queued entries before seeking. It checks the position
and zoom anchor again before opening full screen.

Chromium at 844 × 390 CSS pixels checked a 44 px minimum target.
Enter on 平移 moved focus to an available direction. Panning down
and closing the controls preserved the paused time. The full-screen
group or fallback dialog now includes the complete period title in
its accessible name. Chromium checked the name on full-screen entry
and in the accessibility tree of a 320 px fallback dialog.

### Waiting for the offline day scan

The day summary now waits for a completed phone scan before reporting
that the phone has no playable pictures or offering the offline
settings shortcut. With offline replay disabled, the message explains
that queued pictures can still play offline. The Android fixture
rendered the same empty offline day with the scan flag absent, false
and true. Only the last state showed the message and shortcut.
The provisional card still offered 確認回放中. Cancelling setup left
recording and offline replay unchanged.

The updated period fixture passed, including the 2,350 ms pause,
zoom and rotation checks. On the muted emulator TalkBack selected
the second minute, moved along the timeline, changed speed, zoomed
and returned from full screen. Accessibility settings were restored
before shutdown. All 218 Android unit tests, debug and sandbox builds,
lint and 39 Chromium scenarios including 12 full-page axe scans
passed. This round used synthetic pictures. It did not measure
battery use, cellular playback or cold caches after reboot. A
physical phone, human listening and Safari with VoiceOver remain
outside this round.

### Stable control labels during playback

The 平移 button and 跳至時段 selector keep their action labels while
a message is visible. If a control occupies the middle of the clock
row, a non-interactive label at the top of the picture shows the
message. The bottom of the picture remains available for seek times.
With the clock row free, the message still appears between the clocks.

In landscape on Android 16, the synthetic loopback retry failed while
the picture was enlarged. The fixture found 重試失敗 on a separate
non-clickable view and tapped 平移 ▾ while it was still labelled
展開平移按鈕. In Chromium at 844 × 390 CSS pixels, two pictures were
two minutes apart in the pan test and 45 minutes apart in the chapter
test. Both controls retained their visible and accessible names across
the gap, while waiting for a later index and after cancelling the wait.

### Zoom, full screen and speed after a fling

Separate Chromium traces reproduced the suppressed click on three
more controls. A 200 CSS pixel drag lasted 50–51 ms. The next touch
started 66 ms later on zoom and 83 ms later on the full-screen or
speed control. Each sent pointer down and up without a click. Zoom
stayed off, the full-screen dialog stayed open and the speed picker
stayed closed.

The same timing and movement checks used for playback buttons now
cover zoom, full screen and speed. The speed selector uses the
browser's native showPicker when available. A browser that declines
the request can still handle its ordinary click. Chromium verified
the zoom label changed to 縮回全圖, the fallback dialog closed and the
native speed selector opened. The retry, deletion and confirmation
controls remain outside this handling.

### Searching one part before the day scan finishes

A verified start in a long activity can arrive before the scan finds
pictures in another part. Android now offers 查找 for the remaining
recent ranges. These choices depend only on the activity times and
the scan state. They expose no candidate filenames or counts. An
explicit search stays in the selected range and runs the same checks
as opening any other part. Three or more unresolved ranges share a
picker to bound the number of buttons.

The Android 16 emulator opened the second half of a synthetic
45-minute activity from a provisional card that advertised only
the first half. A separate 90-minute activity offered three choices.
A completed day update arrived while the picker was open. Selecting
the third range still showed a picture from that range, and closing
the player applied the deferred day update.

### Retaining a picture after a temporary write failure

A synthetic storage test injected a failed write and a missing
destination file after a write returned. Each recovered on the
second local attempt with the original compressed bytes. Removing the
reservation on failure prevented the second write. A missing optional
lookup header still allowed the authenticated image record to supply
metadata and pixels. Each retained copy rejected a different destination.

A persistent failure made exactly two image write attempts and counted
one drop. The queue entry remained present during the attempts and
was released after acknowledgement in every case. This protects
against a temporary error. It cannot make a full disk writable. The
test used an in-memory file adapter and did not simulate a power loss.

The period and ownership fixtures passed on the Android 16 emulator,
including the gated index, stalled reads, full-screen return, dismissal
and recreation. The local end waits one to four seconds for additional
pictures. This limit applies after playback starts. A request with
no local match can still take the network timeout. The tests did not
use a captive portal or a cellular network.

All 219 Android unit tests, debug and sandbox builds, lint and 41
Chromium scenarios including 12 full-page axe scans passed. The
earlier Pixel 7 and muted TalkBack measurements remain historical.
This round used no physical phone and did not test human listening,
mobile Safari with VoiceOver, battery use or cold caches after reboot.

### When the phone has no picture and the server has not replied

Android can reach a private journal over a LAN or VPN even if the
network has no public internet access. The player starts with any
eligible phone pictures. If the scoped phone search finishes empty,
the day and detail entries explain that the server lookup is still
underway. After 400 ms of waiting on that lookup, the player shrinks
the empty inline stage, hides the playback controls and shows
手機上沒有這段畫面，正在查詢伺服器… with a 取消等候 button. The delay
starts after the phone search. The network timeout stays the same.

Two synthetic cases on the Android 16 emulator held back the server
list at 260 dp width. The message had a polite live region and the
cancel button was at least 48 dp tall. Cancelling dismissed the player,
interrupted the test loader and produced zero picture reads. Releasing
the list instead started playback, removed the wait message and brought
back the seek bar. The test controls when the loader returns. It does
not measure socket cancellation or a real captive portal.

A separate inline test at 260 dp with 200% text verified that 時段回放
and 1 個尚未上傳 each fit on one line when the retry action appeared.
The long app name could truncate after the capture time. Information,
zoom and retry each measured at least 48 dp in both dimensions. This
test does not establish how arbitrary titles fit in full screen.

### When the only advertised part disappears during a scan

A provisional 45-minute card advertised a phone picture in the first
half and offered 查找 for the second. On the Android 16 emulator the
explicit second-half button opened that range. The fixture then
removed the first half's only saved picture without rebuilding the
card. Tapping the main card still selected the advertised first range
initially, then found and displayed a picture from the second half.

During a scan the main card can search other recent parts on a local
miss, including parts the day view has yet to verify. The player
checks eligibility before switching. Explicit choices stay in the
requested part. After the scan finishes the main card restricts this
fallback to parts that had phone matches. Searching a sparse range
can still take a full pass through its candidates.

### Native taps after a fast scrub

Chromium dropped the click on the information button and the list
retry button in two attempts each after a quick horizontal drag.
A touch can start on a canvas that disappears during a seek. In the
inline test the stage received pointer events through release, but
the touch move did not reach it when that canvas was removed.

The stage now receives the touch directly. Once the drag has become
a seek or pan, it cancels the browser's default touch move. This
replaces the per-button click workaround, including the special
speed picker path. The browser handles the next tap normally.

The new synthetic test failed on the previous build and passed in
five consecutive runs on the revised build. Information expanded
and retry issued one more lookup, each from exactly one trusted
click. A vertical swipe scrolled the page without changing the
paused position. The full-screen test also checked Pause, both
jumps and steps, zoom, full screen and the native speed selector.

### Filtering the phone directory before file checks

Android lists the directory once and tests the filename time range
and expiry before checking file types and sorting. In a synthetic
six-hour queue with 2,160 timestamped entries and three additional
cases, 91 names passed the predicate for a 15-minute window. These
were 90 captures at ten-second intervals and one later legacy enqueue
whose capture time still needed verification. The listing read no
record bodies. The encrypted lookup headers and all eligibility
checks still apply. A sparse match within the selected window can
still require a linear search, including the earlier 38-read example.

These counts measure candidate filtering. This round used no phone
or emulator and measured no cold-start latency or battery impact.
The touch results cover Chromium emulation. Mobile Safari, VoiceOver
and human listening remain unverified.

All 220 Android unit tests, debug and sandbox builds, lint and 42
Chromium scenarios passed, including 12 full-page axe scans.

### Choosing among many ranges

On a card with more than two ranges and at least one known match,
Android and Web keep the main play or resume range visible. 選擇時段
opens the list including 完整回放. The card itself still plays the
indicated range directly. Shorter lists keep the separate buttons.

A four-hour synthetic activity had eight half-hour ranges. In Chromium
the row above the inline player went from nine controls to two. Its
height fell from 252 to 52 CSS pixels at 320 px width and from 202 to
52 at 390 px. At 320 × 568, choosing 08:30–09:00 requested exactly
that interval. Collapsing returned focus to the picker. Both the
primary button and card then offered to resume 08:30–09:00. The
schedule detail at 960 px also played a specific range and the whole
visit. After advancing the clock, refocusing the picker disabled the
expired first range and kept the next one available.

On the Android 16 emulator the first seven ranges had server hints.
Only the eighth had local pictures. The secure picker marked the first
seven 需連線 and offered the eighth without that label. The picker
button was at least 48 dp tall. Choosing the eighth showed a picture
and collapsing brought back the 續播 range. The first run stopped on
an unset view tag in the new test. The corrected test skips untagged
views and passed.

### When a header survives a failed picture read

A separate 45-minute Android case kept the authenticated index for
the only picture in the first half but replaced its synthetic image
record with unreadable data. The main card offered 改播 with the
other phone range alongside the existing retry. No picture appeared
before the tester chose the alternative. The second half then showed
a picture and became the resume target. This action requires a known
phone alternative and runs the normal scoped lookup again. An
explicit time button stays within its chosen range.

### More touch moves before the next tap

Chromium's full-screen fixture now sends five moves along a 200 CSS
pixel horizontal drag before tapping Pause, zoom, full screen or the
native speed selector. The single-move inline case still verifies
trusted clicks on information and retry and page scrolling on a
vertical swipe. These are emulated gestures. They do not measure a
physical finger's speed, Android Chrome or mobile Safari.

### Announcing removal after an upload

With two synthetic pictures captured at the same instant, Android
paused on the queued picture. After upload with no retained copy
and no server replay requested, the polite live region said
畫面已上傳，已從回放移除. The remaining picture appeared and
playback stayed paused. Actual expiry and an upload awaiting
verification have separate messages. This checks the live-region
text on the emulator. No human rated the speech.

The period fixture passed before the announcement change. The
ownership fixture, including upload checks and stalled reads,
passed after it. A lint run overlapped source edits and reported
indentation errors at mismatched lines. Debug and sandbox lint
passed on the final files without suppressions. All 220 Android
unit tests, both builds and 43 Chromium scenarios passed, including
12 full-page axe checks. No physical phone, reboot, battery test,
cellular network or mobile Safari with VoiceOver was used here.


### Recovering a long visit and showing a late continuation

On the Android 16 emulator, the 45-minute card again had one
unreadable picture in the first half and playable pictures in the
second. Tapping the card once opened the first range, then showed
the second and made it the resume target. The same code now chooses
the range for the primary button on cards with a picker.

Automatic recovery requires a known alternative on the phone, failure
of every picture in the current phone list before any picture was
shown, and no intervening pause or seek. Each alternative goes
through the normal lookup. Choosing the
first half explicitly in the same fixture kept the retry and 改播
actions visible. Only tapping 改播 opened the second half.

A second emulator case used a 90-minute visit with three ranges.
The first two each had an authenticated header and an unreadable
picture. Before the fix there was no picture after five seconds.
Afterward one tap on the primary range reached the third half hour
and collapsing offered resume. The card and its compact primary
button share the same selection path. To limit server requests, each
tap opens at most three ranges automatically, including the initial
one. 改播 excludes ranges already tried in that sequence. In that build
reaching a playable fourth range required a further action. The
[phone picture check](#checking-for-a-readable-phone-picture) below
now skips damaged ranges before opening another player.

On Web, a list with eight half-hour ranges stayed open as the first
range expired. Before the fix the primary button produced no picture
within five seconds. After the fix the same click requested
05:30–06:00 instead of the expired 05:00–05:30. Collapsing the
player returned focus to the primary button. The same idle expiry
also reproduced in the schedule detail after the list fix. Chromium
now checks both the detail's primary button and its poster. Each
opened 05:30–06:00 and retained keyboard focus on the corresponding
control after replacement.

On both platforms a one-picture replay reached its natural end while
the rest of the list was held back. After the wait timed out, adding
later pictures kept the old picture paused. Both players put 已新增後續畫面，按播放可繼續
in their polite status regions. Cancelling the wait or pausing earlier
did not trigger that message. The Android check included entering and
leaving full screen during the wait.

The earlier four-second message could be missed. The clock row now
keeps 可續播 and the play button is named 播放後續畫面 until playback
or a seek. If a chapter or pan control occupies the clock row, the
notice over the picture used to clear after four seconds. Both tests
checked the clock row and play button after 4.2 seconds and checked
that pressing Play cleared the hint.

The period and ownership fixtures passed on the emulator. All 220
Android unit tests, debug and sandbox builds and lint passed, along
with 43 Chromium scenarios including 12 full-page axe checks. These
checks used synthetic inputs. They do not cover human listening,
mobile Safari with VoiceOver, battery use, cellular networks or
cold storage after a reboot.

### Previewing a jump before moving

The ± controls use the playback clock. When paused they also expose
the destination capture time, calculated from the current timeline
including gaps, the opening holds and the reading pace. If the two
destinations are at least a minute apart, each button shows its target
minute under the playback seconds. Android keeps the single-line
button when the second line would exceed the available space. A long
press on Android or a press on Web gives the exact target. The accessible
description also includes seconds. During playback and scrubbing the
time is omitted to avoid changing the accessible description on every
frame. Picture information explains
how to choose 慢讀 for two seconds per picture.

- On the Android 16 emulator the native long-click action displayed
  the forward button's tooltip while the slider stayed at 0:12.
  Activating the button moved to 0:17, a capture 250 seconds later.
  The fixture checked the tooltip and accessibility node against both
  jump destinations and rechecked the forward target in reading mode.
- At 320 CSS pixels Chromium reported 目標擷取時間 09:00:10 on the
  pressed forward button before mouse release. The slider stayed at
  zero until release. The reading-mode test checked the backward
  destination 09:03:20 before jumping. These checks do not measure
  physical touch or human comprehension of screen-reader speech.
- The schedule detail test also advanced beyond all eight ranges.
  Opening the expired visit showed the message 「這段活動已超過回放保存期限。」
  There was no new list or picture request and no remaining image.

### Checking for a readable phone picture

A two-hour synthetic Android activity had four half-hour ranges.
The first three had valid encrypted metadata and unreadable picture
files. On the previous build, tapping the primary time button failed
to show a picture within five seconds. The Android 16 emulator now
reaches the fourth range with one tap and offers 續播 after collapse.

The extra work starts only after every picture in an automatically
selected phone range has failed before the first frame. A background
worker checks candidates from different ranges first. It verifies
the destination, time, app, gaps, excluded captures and deletion
marks, then tries a small decode and discards the result. A match
selects a range. The new player checks it again before displaying
anything. The search makes no server request. Each tap still opens
at most three players including the first one.

- A unit test put 90 candidates in the second range and a deleted
  picture in the third. The search reached the fourth after three
  metadata checks and two decode callbacks. The callbacks simulated
  decode results. The emulator exercised the actual decoder.
- Each search stops at 48 candidate checks or 12 decode attempts.
  A match beyond the budget can still require manual selection.
  A file without a metadata index may require reading the full record.
  These limits bound work, without guaranteeing a response time.
- Explicit selection keeps the chosen range and its retry action.
  The separate 改播 action only switches ranges on request.
  In a separate emulator check, opening details interrupted an
  in-flight search. Returning a match after cancellation did not
  move the player to that range.

### Late continuations with pan or chapter controls

If a delayed list adds pictures after the player has given up
waiting at the end, the picture stays paused. The clock row shows
可續播. When a chapter or pan control needs that space, the same
cue appears above the picture while controls are visible. It goes
away with the controls for unobstructed zoomed reading and comes
back when they return. Playing or seeking clears it.

- At 844 by 390 CSS pixels, Chromium previously lost the cue after
  four seconds with the pan control visible. The test now zooms in,
  lets the controls hide, checks that the picture is unobstructed,
  and wakes the controls after the old timeout. It found both 可續播
  and 平移 ▾. Pressing Play cleared the cue and reached the next image.
- At 260 dp and 200% font size, the Android 16 emulator received an
  additional picture 45 capture minutes later. Both 跳至時段 ▾ and
  可續播 were visible after 4.2 seconds. Pressing 播放後續畫面 started
  playback and cleared the cue. The same test passed without chapters.

The Android checks used synthetic data. All 221 unit tests, debug
and sandbox builds and lint passed. The Chromium suite passed all
43 scenarios including 12 full-page axe checks. This run did not
measure physical device performance, battery use, cellular networks,
storage after reboot, human screen reader comprehension or mobile
Safari with VoiceOver.

### One range picker for long visits

A 45-minute visit now uses the same controls as a four-hour visit.
Tap 播放 or 續播 to start. The time on the
button is the default range. 選擇時段 contains the other ranges and
完整回放. Selecting a different range or the whole activity takes one
extra tap on a two-part card. A normal 15–30 minute visit still opens
directly with no picker.

During inline playback, the picker displays the current range.
It stays available for switching while the redundant play button
is hidden. A provisional Android card with no verified picture has
only the picker and its existing card action. The individual 查找
actions, 上次 marker and 需連線 labels for alternatives are in the
menu. The primary button can still say 需連線 when necessary.

For a synthetic 45-minute list card in Chromium, the previous build
showed two time buttons and a complete replay button. The new build
shows two controls when collapsed and one while playing. At both
320 and 390 CSS pixels wide and 740 high, the selection row shrank
from 102 to 52 pixels. Moving the close button into the player
toolbar also saved a separate heading. The picture began 126 pixels
closer to the top of the card, and its height grew from 436 to about
474 pixels. The measurements used the isolated fixture and the same
paused picture. They exclude the full timeline's sticky headers.

Chromium checked focus return after selecting the second half and
verified that an expired menu choice kept the active range without
requesting a new list. The schedule inspector and dialog reused the
remembered segment. All 43 scenarios passed, including 12 full-page
axe checks.

The Android 16 emulator checked a two-part visit, including switching
from the current range to 完整回放 while open, an unresolved part
during a day scan, and an explicit choice of a damaged first half.
The test checks the displayed and spoken range against the actual
player window. The provisional three-part menu stayed open across
a deferred timeline update, and the eight-part menu still marked
seven server-only choices 需連線.

A separate two-part card had only server pictures. We opened its
Android picker before the first range reached 24 hours and chose
that range just after the cutoff. The first test reproduced the
bug by opening a player for the expired range. With the fix, the
same test found the expiry message, no new player and a primary
button for the second range.

An Android picker opened during the phone scan can outlive that
scan. In a separate fixture, the first range ended 24 hours and two
minutes ago. We delivered an intermediate preview and the completed
day while the menu was open. Previously, choosing 查找 opened an
empty player. The updated picker checks the completed scan for the
same visit ID, app and exact bounds. With no phone match it rejected
the expired choice. With a queued picture captured one minute before
that range ended, it displayed the picture. In both cases the final
day replaced the provisional list after closing the menu or player.
The test injected the timeline updates directly. It did not time a
live scan or measure network traffic. Android normally skips the
server lookup more than a minute past the 24-hour cutoff.

When the scan is incomplete or the visit bounds have changed, the
normal scoped phone lookup remains available within 72 hours. The
player checks the eligibility of each picture before displaying it.

Two runs during development reported an assertion failure. One
lacked a line number. The other failed the resume check after
selecting a single-picture range at 2×. The test previously waited
for an idle queue after selection and could close on a poster or
after the half-second clip ended. It now checks for an enabled
picture and a playhead short of the end before closing in the same
UI turn. The original failure did not record which state it saw.
Two consecutive runs passed after this change, including a run
alongside the Android build. All 221 unit tests, debug and sandbox
builds and lint passed. These synthetic checks do not measure
real-world selection speed, physical touch, human screen reader
comprehension, battery use, cold storage or cellular performance.

### Empty opening ranges on Web

In Chromium a four-hour visit contained pictures at 05:01 and 05:35.
At 05:15 the next day the first range still had 15 minutes left
inside retention. Its only picture had expired. Before the fix,
the test timed out waiting for a canvas. The card, main button,
schedule button and schedule poster now reached 05:30–06:00.
The list checked two scoped indexes and restored focus on close.
The schedule poster alone did not start a search.

At 05:45 the test received three empty lists and stopped. At 05:00
the first picture was still indexed. Before the second fix, a 404
left the list waiting for a canvas until the test timed out. The
list now opened 05:30–06:00 on a 404 and the schedule did the same
on undecodable bytes. Both retained the original focus target.
Adding a readable picture at 05:02 kept playback in the first range.

With a 404 followed by two empty ranges, the original test timed
out before reaching a picture at 06:35. Automatic opening still
uses at most three index requests. After two misses the last request
can check metadata across the remaining parts of the same visit.
In both the list and the schedule the requests covered 05:00–05:30,
05:30–06:00 and 06:00–09:00. Only 06:30–07:00 entered the player.
It fetched 06:35 and skipped the picture at 07:05. A separate test
without a card ID excluded a capture gap at 06:05 and a part missing
from the advertised list at 06:35. Only 07:05 was fetched after the
initial 404. [A later test](#reusing-the-last-web-list-after-an-unreadable-picture)
covers another missing or corrupt picture in the last list.

A disconnected fetch, an explicit range choice, a pause followed
by play, a keyboard seek and closing during a delayed 404 did not
start another range. Displaying any image ends opening recovery.

A second test resumed at 05:02 with one earlier picture at 05:01.
The saved picture returned 404. The player originally stopped there.
It now tries the same list from the start once if all pictures from
the bookmark onward are missing or unreadable. It signals 從頭播放.
A delayed response exposed a stale 1,000 ms slider value during
development. The test held the earlier response across two animation
frames and verified zero progress, then paused on 05:01 and checked
the saved ID. With both pictures missing, it reached 05:35. Neither
case fetched a failed picture twice. A schedule preview displayed
0:02 · 本頁續播 0:01 to identify the current page as the scope of the
saved position. Refreshing or closing the page still clears it.

### Queued picture storage

A new encrypted observation holds a short versioned header and
the original JPEG or WebP bytes. Local playback decodes from the
decrypted buffer. Upload restores the Base64 field. The phone
still accepts older JSON entries and imposes the same limits
on the upload body and the stored queue. Older builds cannot
read the new records. Downgrading with unsent data risks losing it.

Unit tests used synthetic byte sequences of 200,000 and 300,000
bytes. The queued record and lookup together added at most 1,024
bytes before encryption. A 200,000-byte picture alone previously
needed 266,668 Base64 characters. With a reservation the new
200,000-byte case stayed under 201,000 bytes in total. The tests
compared raw bytes during playback and the complete serialized
upload body before and after quarantine and retry. They also
checked the original destination, expiry and legacy JSON path.
These are storage checks. They do not establish a latency or
battery improvement.

The Android 16 emulator played the pending pictures and exercised
upload, rotation, secure dialog dismissal and recreation. All 222
Android unit tests, both builds and lint passed. Chromium passed
44 scenarios including 12 full-page axe checks. Rust formatting,
clippy with warnings denied, tests (115 passed, one ignored) and
audit (six allowed warnings) passed. Physical touch, listening
with a screen reader, mobile Safari, battery impact, cellular
performance and cold storage after reboot remain unverified.

### Visible labels for playback actions

The Android full-screen examples use an unreachable loopback
destination. 重試載入 checks the list of available pictures. The
two pending uploads have their own count. A working connection
does not require a manual refresh. In ordinary playback the button
stays hidden while pictures advance. Pausing after a failure makes
it available in one tap in the card. In either full-screen
orientation it is under 畫面資訊. The tooltip and spoken name
remain 重試載入其他回放畫面. 上一張 and 下一張 have a filled
background to distinguish the two actions from the adjacent clocks.

The Android 16 emulator checked the retry label on one line at
260 dp and 200% text size, with a target at least 48 dp each way.
The portrait stage still measured 1,697 pixels high. In landscape,
a failed retry left 平移 available. Chromium checked the text and
44-pixel target at 320 CSS pixels, focus after success and the tap
after a fast scrub. All six player examples use synthetic 23:00–23:20
activity. This round passed both emulator suites, 222 unit tests,
debug and sandbox builds and lint, 44 Chromium scenarios including
12 full-page axe scans, Rust formatting, clippy, tests (115 passed,
one ignored) and audit (six allowed warnings). These checks do not
measure human recognition or spoken clarity on a physical phone.

### Resume labels on short cards

After collapse, a short card with a displayed bookmark picture shows
續播 · 上次 on Android and 本頁續播 · 上次 on Web, followed by the
capture minute below the summary. A thin line shows
how far the playhead had moved through the previous timeline. The
card announces the minute and percentage as one action. The line has
no separate control or focus stop. Its percentage stays in memory.
Android positions restored from disk or task state show the minute
alone, like [pending seeks](#resume-targets-and-displayed-pictures).
Rendering the card does not fetch a picture list. On opening,
the player checks the current list and seeks by capture identity
and time. Long activities keep their range selector.

The Android 16 emulator checked the visible and spoken labels after
two uploads and a deferred day refresh replaced a provisional card.
Chromium checked the initial play action, paused and collapsed at
09:00, then stepped forward two pictures in reading mode. The label
changed to 本頁續播 · 上次 09:01. The test simulated deletion of the
bookmarked picture by another device. The closed card kept the last
viewed minute. The line and accessible name both indicated 8% and
the line fit beside the text at 320 CSS pixels. Playback resumed
at the next available picture, 09:02:30. Reaching the end cleared
the label. The label stayed
hidden while the player was open. The list retry now reads 重試載入
on both platforms to distinguish it from retrying an upload.

### Offline coverage before opening and retry in portrait

![Collapsed synthetic period with offline availability and progress near the end](screenshots/android-offline-card.png)

The Android 16 test captured this 23:00–23:20 card after both uploads
and a completed day refresh. Pictures were available in the first and
last minutes of the period, so the card showed 有離線畫面. The accessible
name kept both times to the second. The previous viewing position at
23:19 appeared once with a nearly full line. In another case the first
picture started two minutes late. The card showed 離線畫面 with the
range. A single capture keeps its time. There may be gaps between
pictures in any of these periods. Retention is unchanged.

In full screen, open 畫面資訊 then tap 重試載入 to check
for other pictures when a period already displays the requested
picture. This takes one extra tap and frees space for the title
and pending count. A blocked opening, touch exploration and keyboard
focus on a control retain the direct action. Inline playback
keeps the paused retry in the header.
Playing again can still check for more pictures automatically.

The first test searched every window for the retry and failed during
the dialog check. The revised test selects the dialog action by its
Android button ID and accessible name. It verified the portrait
header had no visible retry, retried through the dialog, saw 重試失敗
with the position unchanged and resumed playback. The stage measured
1,697 pixels high. These checks used a synthetic loopback failure.

### Previewing before the opening deadline

With 09:00:00 blocked, a spare worker began reading the next phone
picture after the 400 ms delay. The Android 16 emulator checked
the 09:00:10 bitmap, 預覽, zero slider progress and an accessible
description naming both the target and preview. Releasing the first
read then replaced the preview and cleared that description without
moving the slider. In another run the first read remained blocked.
After at least 900 ms the player moved to 09:00:10 and stayed there
when the late read returned. The test used a paused player and
synthetic bitmaps. These thresholds do not measure device latency.
If every worker stalls there may still be no preview.

Opening full screen during that preview used to jump immediately to
09:00:10. The regression test failed on the original build. In the
fixed build the full-screen slider stayed at zero and still identified
both pictures. The dialog reused the phone read and the card's deadline.
Releasing the read early restored 09:00:00. Keeping it blocked let the
dialog advance to 09:00:10 after at least 900 ms from the initial load.
Both positions survived returning to the card, with a single read of
the original picture in each run.

A second case expanded the card as soon as the first phone read
started, before the preview appeared. This used to start a second
read of the blocked picture. The dialog now shares the card's
opening target and deadline. The card still schedules the preview
and the dialog uses the shared cache. Choosing another position
ends this handoff. Starting again at the same bookmark creates
a new target so callbacks for the old attempt cannot shorten
the wait. A decoded preview also suppresses the loading spinner.

A separate test moved the full-screen slider from zero to one second
and back using Android's accessibility action while the card read was
blocked. Before the fix, no second read began within two seconds. Now
returning to the original target explicitly starts one independent
read in the dialog. The requested bitmap appeared at zero before the
card read was released. It stayed visible past the opening deadline
and after the late result. Closing full screen kept the card at zero.
This test used a responsive second read. A storage failure affecting
both reads can still prevent that picture from loading.

### Reusing the last Web list after an unreadable picture

The first Chromium run timed out after five seconds waiting for the
picture. The first part had returned 404, the second list was empty
and the combined third list contained a missing 06:05 picture before
a readable one at 07:05. The list now reached 07:05. The schedule
also reached it after receiving corrupt bytes for 06:35. Both made
three list requests and left 07:35 unfetched. Pausing before the
06:35 failure stopped recovery. The player only uses these results
during the initial automatic opening. An explicit choice keeps its
own scope. With three nonempty ranges failing in succession, the
test verified that the fourth still needs manual selection.

### Jump destinations during playback

The [Web landscape example](screenshots/web-landscape-051.png)
is paused on 23:10. A five-second jump reaches 23:05 or 23:14.
In the [reading example](screenshots/web-reading-051.png) the same
picture has destinations of 23:07 and 23:11. Both players show 倒退 and
快轉 with their destination minutes when those targets are at least
one minute apart and the labels fit. The times update during
playback. The track stays in place when the marks appear. For nearby
targets the buttons keep their signed playback seconds. The spoken
button names always include playback seconds. Pausing adds the
exact target time to the accessible description.

The [Android portrait example](screenshots/android-replay-player-051.png)
was paused one playback second later. Android and Web timeline tests
check both examples using the same 24 captures at 50-second intervals.
The caption shows the minute. The picture information includes seconds.

| Playback | Capture | −5 playback seconds | +5 playback seconds |
| --- | --- | --- | --- |
| 0:12 | 23:10:00 | 23:05:50 | 23:14:10 |
| 0:13 | 23:10:50 | 23:06:40 | 23:15:00 |

At 320 CSS pixels Chromium checked both minutes at normal and reading
speed, the horizontal center of Play across pause and the 44-pixel
minimum height. A separate one-second jump kept a single line for
nearby pictures. The Android emulator checked the two visible targets
against the actual jumps, the full target time in the accessibility
node and the updated forward minute in reading mode.

### Sparse pictures on an offline card

When the completed scan finds no pictures on a recent offline day
and retention is on, the summary now explains how long 256 pictures
can last. At one every ten seconds that is about 43 minutes.
App switches can shorten it. With retention off, the summary still
explains pending pictures and offers the setting for future captures.

An offline card says 離線畫面較少 when even the upper bound on the
picture count implies an average gap of at least one minute between
the earliest and latest verified captures. This matches the player's
gap cue. Grouped cards count candidates from all apps within the
member intervals. Overlaps can count twice. The player still checks
each picture at opening time.

In the 20-minute unit fixture, the first and last minutes had one
eligible entry each. Adding a middle entry for another destination
kept the sparse cue with two metadata reads. Adding 19 entries at
50-second intervals cleared it with three reads. Switching destinations
left only one eligible picture and cleared the cue. Provisional
scans cleared stale hints.

A second fixture reproduced a missing hint with 20 intervening
captures from another app. For a single visit near the threshold,
Android can now check interior metadata after finding both endpoints.
In this case two additional reads proved the gap. At most twelve
extra lookups are shared across the entire offline day. The check
stops at a matching app or an unknown record. A missing lookup file
did not cause a full picture read. A larger unrelated backlog can
still hide the sparse hint. A separate check now covers a gap in
the central minute. The Android 16 fixture checked the visible cue
and accessible time range for single and grouped activities.

### Full screen during opening recovery

An Android emulator run failed to resolve the opening preview during
concurrent builds. The first failure did not identify which picture
won. A controlled test reproduced a race by releasing the original
read and then keeping the UI thread busy for 550 ms. The card received
the result before the deadline callback, but a second queued callback
let the full-screen timeout advance to the next picture first. The
card now notifies the dialog in the same UI turn after the usual
checks. The test verified zero progress, the original bitmap in place
of the preview and one read. The normal 900 ms deadline is unchanged.

In Chromium, entering native full screen before a delayed 05:02
bookmark returned 404 prevented recovery. The original test timed
out after five seconds. Entering full screen now preserves automatic
opening. Native full screen and the fallback dialog both showed
05:01 and kept the new bookmark, with one list and one request for
each picture. Leaving full screen before the failure also recovered.
Pausing instead stopped the search. When both pictures failed,
the next range opened at 05:35. Replacing the player ends native
full screen, so the new player filled the window with a modal dialog
in both cases. Browser chrome can remain visible. A separate test
held the second list and moved focus to the range picker. Playback
then continued inline without taking focus. Closing each expanded
player cleared the modal and the document's scroll lock.

Both Android 16 emulator suites passed, along with 224 unit tests,
debug and sandbox builds and lint. All 44 Chromium scenarios passed,
including 16 full-page axe scans. Rust formatting, clippy with warnings
denied, tests (115 passed, one ignored) and audit (six allowed warnings)
passed. These checks used synthetic fixtures. Physical touch, spoken
feedback, mobile Safari with VoiceOver, cold reads after a reboot,
cellular latency and battery impact remain unmeasured in this round.

### Expanding before the preview appears

The Android 16 regression test held the first phone read and expanded
the card before the second read started. With the original code it
detected a second read of the first picture. The updated build read
it once, showed the adjacent picture with the playhead at zero, and
advanced only after the original 900 ms deadline. The blocked tail
test also checked that the loading spinner stayed off the preview.

Two intermediate runs could not find the slider in the tail test.
Two others missed the preview in the inline test. One recorded the
second read starting after 401 ms. The cause of those intermittent
failures is unconfirmed. The fixture now reports host detachment
and unexpected slider movement. The next two complete runs passed
with those diagnostics and unchanged time limits. The separate
period fixture passed with 22 saved and two pending pictures.
All 227 Android unit tests, debug and sandbox builds and lint passed.

### Recovering an older phone copy

On upgrade a capture can have a queued file and a separate saved
copy. A test with a bad authentication tag in the queue failed to
find the only picture in a period. The reader now checks the other
queue location and the saved copy after a read or format failure.
It checks each file independently, including its destination, card
scope and expiry. A fallback record never enters the queue's legacy
metadata cache. A cancellation stops the read. When no file can
recover the picture, the original error survives.

Tests covered an authentication error, a second I/O failure, a
malformed envelope, a different destination and app, saved-copy
expiry and clearing the saved copy while the damaged file remained.
The Android 16 period fixture encrypted a malformed queue entry
beside a valid saved image. It found one entry and decoded the saved
picture. The entry remained pending with deletion disabled. The test
removed its synthetic damaged file before running the rest of the
20-minute period checks. This change only affects reading a replay.
It cannot repair or upload damaged data.

Both Android 16 emulator suites passed, along with all 231 Android
unit tests, debug and sandbox builds and lint. Rust formatting, clippy
with warnings denied, tests (115 passed, one ignored) and audit
(six allowed warnings) passed. The Web code and screenshots are
unchanged. This round used synthetic Android data and did not
measure physical touch, cold reads after reboot, battery impact,
cellular latency or spoken feedback.

### Checking the target while the movie is playing

The Android 16 fixture compared both button times to the current
slider value during playback. The playing controls had no changing
spoken target. After pausing, the fixture checked the full target
times, actual jumps and slow reading. At 320 CSS pixels Chromium
checked the two visible directions and minutes during playback,
the stable accessible name and the absence of a changing description.
It also checked the exact paused destinations and unchanged center
of Play. See [the jump examples](#jump-destinations-during-playback)
for the 23:00–23:20 garden activity.

Both emulator suites, 231 Android unit tests, builds and lint passed.
The Web checks and all 44 Chromium scenarios passed, including 16
full-page axe scans. Rust formatting, clippy, tests (115 passed, one
ignored) and audit (six allowed warnings) passed. Human listening,
physical touch, mobile Safari and battery impact remain unverified.

### Incomplete phone indexes and offline gaps

An optional encrypted lookup can decrypt successfully but contain
incomplete JSON. For both queued and saved pictures, tests replaced
the lookup with malformed JSON, a missing time and a nonnumeric time.
The replay recovered the only picture by checking the original
record. A different destination could not use it. A valid lookup
for another destination still stopped the search before the full
read. Metadata-only checks did not open the picture.

In a 20-minute offline activity, 40 unrelated captures between two
eligible pictures hid the sparse hint. When checking the whole span
would exceed the extra read budget, a single-app short card with at
least three minutes between eligible endpoints can show 離線有空檔.
The central minute must be empty or every candidate there must be
confirmed to belong to another app. One matching picture or one
missing lookup prevented the hint in the test. Both density checks
share at most twelve extra metadata lookups across the day. This
does not detect every gap. Other minutes, grouped visits and
intervals over budget can still have unmarked gaps.

On the Android 16 emulator the fixture replaced the encrypted index
of a saved picture with a header missing the time. It recovered and
decoded the picture, then restored the original header. It also
checked the visible gap label and the accessible time range.
One later check timed out waiting for a long card to display a
picture, an enabled seek bar and the pending count together. The
cause is unknown. With individual diagnostics added at the same
five-second deadline, two complete period runs passed.

Three attempts at the separate continuation and ownership suite
failed at different points. One assertion lacked a line number,
one run did not observe the first portrait bitmap at a positive
height and one could not find a matching view. The fixture now
reports more detail on assertion failures and timeouts. The next
two full runs passed with unchanged time limits and assertions.
The intermittent failures remain unexplained.

The 233 Android unit tests, debug and sandbox builds and lint
passed with Kotlin incremental compilation disabled after a local
cache read error. Web timeline checks and 44 Chromium scenarios
passed, including 16 full-page axe scans. Rust formatting, clippy
with warnings denied, tests (115 passed, one ignored) and audit
(six allowed warnings) passed. This round used synthetic data.
Human listening, physical touch, mobile Safari with VoiceOver,
cold reads after reboot, cellular latency and battery impact
remain unverified.

### Playback boundaries

At the exact start, 倒退 is dimmed and unavailable. At the exact end
the same applies to 快轉. Playback can still move within the first
and last pictures, including when the elapsed time rounds down to
0:00 in the inline example. A jump of less than a full step can
still reach either endpoint.

The Chromium regression failed on the previously active back button.
It now checks both endpoints, the opposite direction, Enter, J and L
and reactivation after moving away. An ignored jump displays no
target. The drag test now jumps back from 500 ms to the start before
dragging. The Android 16 emulator verified the initial button state,
J at the start and a single-picture partial index at the end. Pressing
L while 確認後續 was visible kept the pending continuation intact.
Both emulator suites passed on this build. The earlier intermittent
failures remain under investigation.

### Opening past unreadable pictures and decoding larger screens

In a five-picture Android 16 test the first local read was blocked,
the next three returned no image and the fifth could be decoded.
Originally the read counts after three seconds were 1, 1, 1, 1, 0.
After the 900 ms opening deadline the player can now check the next
twelve positions for a phone picture, using a free worker in the
existing pool. The test reached the fifth picture before releasing
the first read, with one read per picture. A second test put the
only readable alternative thirteen positions ahead. The next twelve
were tried once each and the player did not start a thirteenth
read during the observation window. The wider search adds no server
requests. A fully occupied pool or a picture beyond the window can
still require waiting or a manual seek.

The player still limits the long edge to 2,560 pixels. The decoded
pixel budget depends on heap size and stays between one and three
million pixels. The previous power-of-two sample turned a synthetic
1,440×3,200 JPEG into 720×1,600. With an exact target size both JPEG
and WebP produced 971×2,158 software bitmaps on the emulator. Each
used 8,381,672 bytes within the 2,097,152-pixel budget. The WebP test
included a header before the image bytes. The period fixture also
checked 96- and 160-pixel covers, which still use sampled decoding.
These are output sizes. Peak decoder memory, energy use and the
legibility of small text on a physical screen remain unmeasured.

One intermediate run timed out on the first portrait after a
full-screen test. The drawable was present on an attached 0×0
canvas. The activity window was hidden and lacked focus. A later
run failed a continuation label assertion. Both tests now require
the activity to be visible and focused again on leaving full screen
within the original deadlines. These observations do not explain
every previous intermittent failure.

The final period and continuation checks each passed twice on
Android 16. All 233 unit tests, debug and sandbox builds and lint
passed, as did Rust formatting, clippy with warnings denied, tests
(115 passed, one ignored) and audit (six allowed warnings). The
Web player and seven synthetic examples are unchanged. This round
did not test physical gestures, human listening, mobile Safari,
cellular latency, cold reads after reboot or battery consumption.

### Reading the timeline and preloading mixed resolutions

During playback the inline examples show the time at the top and
the destination minutes under the jump controls. In this earlier
build, pausing or dragging revealed the three capture minutes above
the track. Keyboard focus
on the slider also reveals them. The slider keeps its original touch
area and spoken value. Chromium checked that the marks appeared on
pointer down, disappeared on release as playback resumed and returned
on pause. The 320 and 390 CSS pixel layouts still directed taps on
the labels to the slider.

The Android 16 test plays twelve synthetic pictures at 4×. Every
fourth picture starting with the first is 160×320. The others are
1,440×3,200 JPEG or lossless WebP files decoded by the player.
Previously a small picture could expand the prefetch window beyond
the number of large pictures the cache could hold. In one run the
sixth, seventh and ninth pictures were each decoded twice. The
card and full-screen player now use the largest bitmap seen in
their shared cache to estimate how many pictures to read ahead.
This can reduce prefetch after returning to smaller pictures.
The cache limit and worker pool are unchanged.

In two runs after the change each of the twelve pictures was read
once. At the end the test enlarged the paused picture and verified
that closing the player emptied its cache. The highest cache sample
was 25,145,016 of 25,165,824 bytes. Process PSS went from 84,291
to a sampled maximum of 125,375 KiB in one run and from 76,382 to
139,661 KiB in the other. These are whole-process observations
roughly 50 ms apart, including test overhead. They can miss peaks
and cannot establish a memory or energy saving.

The period and continuation suites each passed on Android 16.
Earlier attempts lost the initial activity window, timed out opening
a long card, missed the preview after starting the next read at
402 ms, or failed a visibility check on a tail or upload handoff.
Other instrumentation used the emulator during some attempts.
This does not establish the cause of every failure. The final runs
started without another application test running. A separate UI
automation helper was present, with no enabled accessibility service
and touch exploration off. The tests kept their timing limits.
The period fixture also compared pixels above the track before and
after pause and checked that the Play button stayed in place.

Chromium once timed out opening picture information after Home.
The fixture now waits for the requested picture to be displayed
before opening its details. Web checks and 44 Chromium scenarios
passed, including keyboard focus on the slider and 16 full-page
axe scans. All 233 Android unit tests, debug and sandbox builds
and lint passed. Rust formatting, clippy with warnings denied, tests
(115 passed, one ignored) and audit (six allowed warnings) passed.
This round used synthetic pictures. It did not test physical touch,
human listening, Safari with VoiceOver, cold reads after reboot,
cellular performance or battery use.

### Finding a later phone picture when the opening read stalls

In this earlier build, after 900 ms a spare worker could check up to twelve alternative
positions in the current index. For more than twelve remaining
pictures, the player checks the next ten positions and samples
the middle and end of the rest. This favors nearby pictures while
still reaching the end after a long gap. It can skip a readable
picture at an unsampled position. If the samples fail and another
phone picture is available, 跳至 offers an explicit paused seek.
A busy worker pool can still delay the result. The algorithm adds
no server requests and does not change the limits on checking
other segments.

One unit test covers all remaining lengths from zero through 256.
The Android 16 fixture held the first read open in all three cases.

- The fifth picture played past three unreadable neighbours.
- In a fourteen-picture clip the last picture played after twelve
  alternative reads. The previous search did not reach that picture.
- In a 25-picture clip the only readable alternative was the twelfth
  picture. The fixture checked the twelve-read limit before selecting
  跳至. The picture appeared and the late first response did not
  displace it.

The seven screenshots above are from the preceding layout check.
On this build both Android 16 suites, 234 unit tests, debug and
sandbox builds and lint passed. Earlier continuation attempts
overlapped with unrelated emulator tests and failed during gallery
navigation or tail playback. One failure showed a hidden, unfocused
activity window. The passing run followed a quiet interval without
another application test. No assertion or deadline was relaxed.
The Web and Rust results in the preceding section still apply.
This build did not add physical-device, voice, battery, mobile
network or cold-start measurements.

### Retrying from a landscape period

A failed list refresh can leave the current picture fully readable.
In Android period full screen, touch users can open 畫面資訊 and tap
重試載入 in either orientation. This adds a tap in landscape and
keeps the header clear while reading. The paused inline player still
has a direct action. A blocked opening, touch exploration or keyboard
focus on a control also keeps retry available directly.

An initial landscape check saw a direct retry after earlier keyboard
interaction. The fixture now enters touch mode before rotation and
checks keyboard focus separately. On Android 16 it rotated a paused
enlarged picture at 2,350 ms, verified the touch header had no retry
and opened the information dialog. Retrying against an unreachable
loopback address left the position and viewport unchanged. The failure
notice appeared separately from 平移. Focusing 跳至時間 with keyboard
navigation exposed the direct action. Resuming by touch hid it again.
The header now responds to focus even when a paused picture never
changes.

Both Android 16 suites passed. All 234 unit tests passed. The first
Gradle process exited during lint. Repeating the same tasks with
one worker and a 1,200 MiB heap completed both builds and lint.
The Web screenshots were regenerated with the synthetic fixture.
Web and Rust code were unchanged and their full suites were not
repeated in this round. No physical device or speech output was
tested.

### Offline gaps and full-screen retry status

The current examples use a synthetic 23:00–23:20 visit. In
[portrait](screenshots/android-replay-player-051.png) and
[landscape](screenshots/android-landscape-051.png), the current paused
controls offer [one-tap refresh](#offline-playback-and-list-refresh).
During playback a dot on the information button indicates a failed
server request. 畫面資訊 explains this and offers 重試載入. A successful
refresh clears the retry state.

When the opening phone read stalls, Android still tries nearby
positions and samples the middle and end after 900 ms. If those
positions yield no picture, a spare worker can try up to twelve
skipped phone pictures in chronological order. The search does not
request more server pictures. With the first read held open, the
25-picture test now reached the twelfth picture automatically.
In a 40-picture test the only readable alternative was picture 24.
The test counted 24 alternatives before using 跳至 to reach it.
The original read did not displace either result. A longer run of
unreadable pictures or a busy worker pool can still delay playback.

Offline cards also use the sorted candidate times already in memory.
A gap of at least one minute between candidates inside a visit's verified
bounds can show 離線有空檔, even away from the middle or on a grouped
card. Another app's candidates can mask such a gap. The app-specific
middle check still shares twelve extra metadata reads across the day.
The [combined playback scope](#gaps-on-the-playback-track) now
identifies gaps between visits. These hints cannot guarantee that
every picture will decode.

The off-centre gap unit case used 35 candidates in 20 minutes.
The middle minute still had pictures. Two metadata reads established
the bounds. Adding two pictures reduced the largest gap to one minute.
Earlier builds cleared the hint there. The [current boundary](#paused-controls-and-retry-discovery)
matches the player.

On Web, a click with zero detail keeps the controls visible until a
primary pointer press. Keyboard activation and some assistive inputs
produce this event. Chromium activated the stage without moving focus
to a control. After 3.3 seconds the Pause button was still visible
and hit-testable. A mouse press restored automatic hiding. An older
test expected automatic hiding after Enter on the zoom button. It
timed out and now verifies both the keyboard and mouse cases. The
test does not establish how VoiceOver dispatches these events.

The first Android period run failed the primary action check after a
range expired. The fixture now records whether the label matched and
whether the button and window were visible on failure. A separate
upload handoff check found an unfocused window and a zero-height
canvas. Other instrumentation was running around both failures.
The period suite passed after a quiet interval and the continuation
suite passed after the emulator restarted. The cause remains uncertain.
No deadline or assertion was relaxed. Both builds, lint and 236 Android
unit tests passed. Web timeline checks and 44 Chromium scenarios
passed, including 16 full-page axe scans. Rust formatting, clippy
with warnings denied, tests (115 passed and one ignored) and audit
(six allowed warnings) passed. The replay fixtures used synthetic data. Physical touch, human
listening, Safari with VoiceOver, cellular latency, battery use and
physical-device cold reads after reboot remain untested.

### Gaps on the playback track

![Two gaps in a synthetic 20-minute visit](screenshots/web-replay-gaps.png)

The 19 pictures above play in 19 seconds. Two triangles mark the first
picture after each gap. The longer gap runs from 23:03:20 to 23:06:40.
The second lasts 150 seconds. Both Android and Web use the capture times
in the current list. A gap means adjacent pictures are at least one
minute apart. It cannot tell us why, whether a listed picture will
decode or whether additional pictures will arrive. The indicators use
the existing slider area and add no reads, pauses or tap targets.

The usual clock row shows the total when there is space and no
higher-priority message. While paused, the slider description includes
the count and the approximate length of the longest gap. 畫面資訊 gives
its start and end down to the second. To limit crowding, each twentieth
of the playback track shows only its longest gap. Marks near the edge of
two adjacent sections can still overlap. A fixture with 100 gaps kept
20 markers including the longest, and counted all 100. Both timeline
tests also checked the boundary at 59,999 and 60,000 ms, a repeated
timestamp, an empty list and the shift when selecting 慢讀.

On Android 16 a paused replay initially had phone pictures at 09:00
and 09:20. The test checked the painted marker and accessible value.
When the server list added 09:10, the marker at halfway became two at
one third and two thirds. The test sampled the first and checked that
the summary changed from one 20-minute gap to two 10-minute gaps.
The bookmark and explicit seek cases kept their intended destinations.
Chromium checked the marker position, pointer transparency, slider
description and expanded information for two- and 45-minute gaps.
It repeated the position checks in zoomed landscape full screen.

One Chromium run failed the existing zoom position comparison after
returning to portrait. Fifteen isolated diagnostic runs matched the
original reading point. The test now prints both positions on failure.
All 44 scenarios subsequently passed, including 16 full-page axe
scans. The cause of the first failure remains unknown. The comparison
tolerance and two-frame wait are unchanged.

Android offline cards now check gaps of at least one minute in the
same combined scope used to play the period. Only gaps between
verified pictures count. This needs no extra file lookups. In the
unit fixture two six-minute visits are eight minutes apart in one
20-minute card. A third overlapping visit can bridge that gap. The
test checks complete coverage, 59,999 ms and 60,000 ms remaining, and
pictures on just one side. Unrelated candidates inside a recorded
visit can still mask shortages before playback.

### Recovering after a run of unreadable phone pictures

The 40-picture case in the earlier test now reaches picture 24
automatically. The first read remained blocked. All the other
alternatives returned no picture. After the initial 24 positions,
active playback with a free worker can try up to 24 more phone
pictures in capture order. The additional search has 400 ms to
start these reads. A read already in progress can take longer.
The card and full screen share the same deadline. A pause or an
explicit seek prevents new extended searches. This adds no network
prefetch or new threads.

A separate 64-picture Android 16 case checked that the automatic
search stopped after 24–48 alternatives, that 跳至 identified the
first untried picture and that tapping it displayed that picture.
Releasing the original read did not displace the result. The tests
used synthetic images and immediate failures. A busy worker pool,
slow failures or a longer run of broken files can still require
manual intervention. The tests do not measure cold storage latency.

Both Android 16 suites, 239 unit tests, debug and sandbox builds and
lint passed. Web timeline checks passed. Rust formatting, clippy with
warnings denied, tests (115 passed, one ignored) and audit (six allowed
warnings) passed. This round used synthetic data. Human listening,
physical touch, mobile Safari with VoiceOver, cellular performance,
battery use and cold reads on a physical phone remain unverified.

### Paused controls and retry discovery

The [Android portrait](screenshots/android-replay-player-051.png),
[landscape](screenshots/android-landscape-051.png) and
[Web reading](screenshots/web-reading-051.png) examples now show the
paused player without three extra timestamps. Drag on the picture
or the track to see the capture minutes. Keyboard focus on the slider
also reveals them. Pausing still shows the single-picture buttons.
The jump destinations, time of the visible picture, playback clock,
gap markers and accessible values remain available.

The Android 16 fixture checked pixels above the track during playback,
pause, a drag starting on the picture and release. It also checked that
the play button stayed in place. Chromium checked pointer down and
release both during playback and while paused, keyboard focus, and
the positions and hit targets at 320 and 390 CSS pixels.

In this earlier build, an unsuccessful list refresh added
a caption below the information icon while paused on a readable picture.
The button reserves 56 × 48 dp when the caption fits. Tapping it opens 畫面資訊
with the explanation and the retry action. The extra label adds no
accessibility stop. Playback keeps the dot. Keyboard focus and touch
exploration expose the direct action. Paused layouts also use that
action when the caption would overflow at large text sizes.

The portrait and landscape tests checked the caption, opened the
dialog and retried against an unreachable loopback address. The
reading point and playback position survived. The portrait picture
remained 1,697 px high. The landscape picture was 1,465 px wide in
a 2,400 px window with a 798 px controls panel. The Web examples
use a successful lookup.

An interval of exactly 60,000 ms now counts on the offline card as
well as on the playback track. The off-centre fixture kept the gap
hint at 60 seconds and cleared it at 30 seconds. All three scans used
two metadata reads each. This aligns the threshold. Cards still use
candidates, so other apps can mask missing pictures.

One continuation run failed to return to a visible and focused activity
after closing full screen. The activity had an attached 1,038×1,470
canvas with a drawable. That observation alone cannot identify the
bitmap or explain the loss of focus. The test now records whether the
activity stopped, the screen was interactive or locked, a player dialog
remained, and the expected synthetic bitmap and position matched.
It records no other app identities. Two subsequent full runs passed
with the same five-second limit and checks. The cause remains unknown.

Both Android 16 suites passed again after aligning the gap threshold.
Two overlapping Gradle runs were stopped under memory pressure. The
serial run passed 239 unit tests, both builds and lint. Web timeline
checks and 44 Chromium scenarios passed, including 16 full-page axe
scans. Rust formatting, clippy with warnings denied, tests (115 passed,
one ignored) and audit (six allowed warnings) passed. All eight current
examples use synthetic data. No physical phone, human listening,
mobile Safari with VoiceOver, cellular latency, battery consumption
or cold read after reboot was tested in this round.

### When an offline card cannot read any pictures

A collapsed card does no image decoding. Tapping a period starts the
in-card preview and playback. The poster in activity details loads
separately. Opening a day does not reveal private screenshots on all
of its cards.

A completed phone scan can identify a capture whose encrypted lookup
record is intact even when the image is unreadable. When all listed
phone pictures fail in an offline period of up to 30 minutes, closing
the player replaces the availability hint with 上次無法讀取，點按重試.
The card's accessible name offers the same action. A failed picture
cannot create a new resume position or overwrite an earlier one.
The Activity remembers the latest failed period by its destination
and range digest while the timeline redraws. A new Activity starts
with the index hint. One successful read, a slow read or a failed
network lookup alone cannot establish a complete phone read failure.

The Android 16 fixture kept the encrypted lookup for one synthetic
capture and damaged the picture record. It checked the retry hint,
accessible action and absence of a resume cue after closing. Restoring
the original record and tapping the same card displayed the picture.
Closing once more restored the offline label.

With the first read blocked in the 64-picture fixture, entering full
screen before any preview previously left the 跳至 action on the
underlying card. The new test failed to find the action within five
seconds. The card now shares the identity of the first untried local
picture with its dialog. The existing maximum of 48 automatic
alternatives and the 400 ms extension budget stay in place. A manual
jump is still needed when these attempts miss a readable picture.

After the action became visible, returning to the card could read
picture 50 twice after selecting picture 49. A paused dialog that has
moved away from a still-blocked card read now loads only the requested
picture. Playback or returning to the card can prefetch again. The
inline and full-screen tests checked the jump destination, the bitmap,
the position after returning, at most one read per picture and the
result after releasing the first read.

One intermediate inline run lost its window while the activity was
stopped, the screen interactive and the device unlocked. Another
could not find the visible retry button after expiry. The fixture now
reports the button and window state separately. A later run found both
continuation labels in a hidden and unfocused host. Other instrumentation
was observed around these failures. This does not establish a cause
for every intermittent failure. The timing limits and visibility
requirements are unchanged.

On the final build the Android 16 continuation and period suites
passed in 91 and 58 seconds respectively. One-second samples of host
test commands detected no overlapping instrumentation on the emulator
during either run, excluding the device snapshot helper. Both used
synthetic data. The eight example images show the unchanged normal
layouts from the previous build. All 239 Android unit tests, debug and
sandbox builds and lint passed. Each lint report had 35 warnings and
no errors. Web project checks passed. This Android change did not
rerun the Chromium scenarios. Rust formatting, clippy with warnings
denied, tests (115 passed, one ignored) and audit (six allowed warnings)
passed. Physical touch, cold reads after reboot, human listening,
mobile Safari with VoiceOver, cellular latency and battery use remain
unverified.

### Resume targets and displayed pictures

A short card preserves a seek even if the reader closes the player
before the picture arrives. Android shows 從 09:13 續播 and Web shows
本頁從 09:13 續播. The card only says 上次 and shows or announces a
percentage when the player displayed the target. A neighbouring
preview does not count. Storage and expiry rules are unchanged.

The Android 16 test closed at 23.7 s of a 24 s replay before the last
picture loaded. It restored the target from task state and checked
the same position with a neighbouring preview in full screen. Only
the requested picture produced the 98% cue. Chromium held the 09:13
picture, checked the collapsed label and missing progress line, then
released it. Reopening reached the same picture and restored the line.

The Android period test removed a queued picture on upload. The old
day index still showed both end minutes. Reopening the short card
found a 100 s gap between the last two remaining captures. Closing
during a new seek changed the visible and spoken hint to 離線有空檔
without claiming progress. This uses the completed phone-only index
on the current card and adds no file reads. Another app can still
mask a gap before opening or after rebuilding the day. A server-only
picture, an unfinished lookup or a long card cannot trigger this update.

### Checking the list and retrying a failed period

This build labelled the information button 重載清單. The dialog explains
that checking the list does not upload screenshots. The synthetic
portrait and landscape tests verified a single line with no ellipsis,
the retry action and the separate pending count. Rebuilding an
offline card after every picture failed kept its retry label. A
successful retry cleared it on the next rebuild. This hint uses one
digest in the Activity and adds nothing to disk or task state.

The Android 16 emulator stopped responding during a period run under
host memory pressure. After restart the test rejected the interrupted
fixture's leftover data. We removed only the matching synthetic
records and repeated the original checks. The final period and
continuation runs passed in 57 and 94 seconds. One-second sampling
detected no concurrent instrumentation apart from the snapshot
helper. Earlier intermittent failures remain unexplained.

All eight screenshots use the synthetic 23:00–23:20 visit. Android
passed 239 unit tests, both builds and lint with 35 warnings and no
errors per variant. Web checks and 44 Chromium scenarios passed,
including 16 full-page axe scans with no violations. Rust formatting,
clippy with warnings denied, tests (115 passed, one ignored) and audit
(six allowed warnings) passed. Physical touch, cold phone reads after
reboot, human listening, mobile Safari with VoiceOver, cellular latency
and battery use remain unverified.

### Offline playback and list refresh

Android now distinguishes a phone without a network from a server
request that failed. With a picture on screen in a full-screen period,
touch playback works as follows.

- Without a network, the information button keeps its usual appearance.
  畫面資訊 explains that the phone was offline and offers 重試載入.
  Play and a return to the foreground can recheck the list after
  reconnection, subject to the existing cooldown.
- After an unsuccessful server request, pause for a one-tap list
  refresh beside the information button. During playback, the dot
  on the information button replaces that action. The dialog still
  explains what retry does. It does not send pending screenshots.
- Keyboard focus on a control, touch exploration and a blocked opening
  retain the direct text action. Large text also uses the text action
  on pause after an unsuccessful request.

A completed phone index alone cannot clear the previous failure
hint. Closing before the requested picture appears leaves the hint
unchanged. A neighbouring preview also leaves it unchanged.

At the last picture, a slow phone read can borrow an idle worker
after 400 ms for a preview from the previous three positions.
After 900 ms the same worker can look back up to 24 positions.
This does not move the playhead, count as watched progress or
request any server pictures. A busy worker, slow storage or a
longer run of missing pictures can still delay a preview.

Opening 畫面資訊 or the minute menu on a substitute picture used to
clear the missing bookmark. Both now preserve it until an actual
seek. A synthetic rotation case opens the information dialog on
the later phone picture, dismisses it, returns to the card and
retries. The test requires the full list to restore the original
middle picture.

The first alignment check assumed zero padding inside Android's
image buttons. The platform supplies padding. The test now checks
matching top and bottom padding, aligned bounds, no overlap and a
minimum 48 dp target. The portrait test tapped the list button
directly. Landscape retried through 畫面資訊 while zoomed. The
offline case injected the no-network result and checked the
information dialog and recovery on Play. It did not change device
connectivity.

In the tail test the last picture was held while the preceding
five pictures failed. The sixth earlier picture appeared in the
card and full screen at 23.7 s of 24 s. Only the requested picture
produced the 98% cue. The earlier three-position search could
not reach this preview.

### Seeking to the end before the last picture loads

Both players used to clear the position as soon as the slider
reached its maximum, even if another picture was still on screen.
Closing there with the last picture still loading now keeps its
capture as the target without recording watched progress. On return
the last picture starts at the beginning of its hold. Reaching the
end with that picture on screen still clears the position.

The Android test seeks to 24,000 ms and closes in the same UI turn.
It expects a target without a percentage, saves and restores task
state and checks the final picture at 23,000 ms. The 23,700 ms case
still checks a partial hold. In Chromium the test blocks the last
picture, presses End, closes and checks 本頁從 09:19 續播 without
a progress line. Reopening after release reaches that picture.
A second End with the picture visible clears the cue.

The final Android 16 continuation and period runs passed in 98 s
and 63 s. One-second sampling detected no other concurrent test
runner in those runs. In an intermediate run another instrumentation
process appeared at 51 s. The check for the pending validation
message failed by 56 s. The overlap alone cannot establish the
cause. No assertion or deadline for this handoff changed. The
earlier full build also lost its Gradle daemon during sandbox lint
under host memory pressure.

With mixed sizes at 4×, each of twelve pictures was read once.
The sampled cache reached 25,145,016 of 25,165,824 bytes. The
process PSS samples were 78,545 and 136,404 KiB. These samples
do not establish peak memory consumption or battery impact.
The eight examples use synthetic data from 23:00–23:20. The
screenshots preceded the change to the end-of-track bookmark.
Web checks and all 44 Chromium scenarios passed, including 16
full-page axe scans with zero violations. There were no physical
touch, cold phone reads after reboot, cellular latency, human
listening or mobile Safari with VoiceOver checks in this round.

The final serial build passed all 239 Android unit tests, debug and
sandbox assembly and both lint tasks. Each lint report had 35 warnings
and zero errors. Sandbox lint ran separately with an 850 MiB heap.
Rust formatting, clippy with warnings denied, tests (115 passed, one
ignored) and audit (six allowed warnings) passed.

### Opening a period with many unreadable pictures

The first read stayed blocked in a 64-picture Android 16 fixture.
Only picture 49 could be read before the test released that first
read. Both the card and full screen reached picture 49 automatically.
The old 48-candidate search required a tap here. The first 24
candidates still have priority. During active playback the remaining
search can start more phone reads within the same 400 ms window,
up to 180 alternatives in total. A read can finish after the deadline.
The cap corresponds to 30 minutes at ten-second intervals. Switching
apps can produce more pictures in that time.

The 200-picture fixture exhausted the search and offered 跳至 for
the first untried picture. The fixture made that picture readable
on tap. Both views displayed it and kept it when the original read
returned. The tests use immediate failures. Slow storage and busy
workers can still delay the preview or require a tap.

The first full-screen case reproduced two reads of picture 50.
The first started in full screen and the second after returning to
the card. Returning now transfers completed failures for the same
local frame and suppresses duplicate prefetch while its result is
pending. An explicit seek can still request that picture immediately.
The first successful continuation and period runs passed in 99 and 56 seconds
with no other instrumentation detected at one-second intervals.
The 4× mixed-size case read each of 12 pictures once. The eight
synthetic screenshots predate this change to recovery.

If the three nearest phone pictures have all failed, Android can
use the remaining grace period to look for a preview among the first
24 alternatives. The 900 ms deadline still controls automatic jumps.
When every later file has failed, a stalled bookmark can now preview
an earlier phone picture even if the bookmark is in the middle of
the index. In the 25-picture case the last file failed and the
second-to-last read stayed blocked. Both views showed the earlier
preview at 23.7 seconds. The bookmark retained its target without a
progress percentage until that target appeared, then showed 94%.

One intermediate continuation run missed the upload notice during
overlapping instrumentation. Another stopped after three failed
neighbours in the 40-picture case with no overlap detected. A third
lost the test Activity during a configuration change. A period run
timed out waiting for the gallery with another test active. The
causes of the misses and timeout remain uncertain. New diagnostics
report the host and notice state without changing the deadlines.

The final Android 16 continuation and period runs passed in 102 and
65 seconds with no overlapping test detected. All 241 unit tests,
debug and sandbox assembly and lint passed with 35 warnings per lint
report. Web checks and 44 Chromium scenarios passed. Rust formatting,
clippy with warnings denied, 115 tests (one more ignored) and audit
with six allowed warnings passed.

### Finding a break away from the middle of a visit

The offline day view can now check the longest quiet interval in
local observations for a single app. The interval only tells the
app where to look. To flag a missing minute, it must verify that
every candidate in that minute belongs to another app. If needed
and affordable it still checks the middle minute. The day shares
the same 12 extra metadata reads. This check never opens pictures.

In a 20-minute test, a different app filled positions 18 through
42 of 120 ten-second slots. The center of the visit looked normal.
Two endpoint reads and six index reads found the gap. Refilling
the minute without adding observations or removing one index entry
prevented the warning. Other breaks can still go undetected,
especially across apps or after the daily lookup budget is spent.

The [Android gap example](screenshots/android-replay-gaps.png)
originally used a separate synthetic 00:30–00:50 visit. An upload
removed one picture, leaving a 100-second gap. At 12 seconds
of playback the paused card and the slider's accessibility value
both reported one gap. The test checked the triangle under the
rail at 22 of 23 seconds before seeking to 5 seconds and immediately
closing the card. The [Web example](screenshots/web-replay-gaps.png)
shows two gaps in a separate version of the garden example.

The Android 16 period suite passed in 68 seconds with another
instrumentation process detected. A repeat stopped responding
during severe host memory pressure. The local test client was
stopped and that run did not count as a pass. No deadline changed.
No fresh startup measurement was available from this run.
All 242 Android unit tests, both builds and lint passed (35 warnings
and zero errors each). Rust formatting, clippy with warnings denied,
115 tests (one ignored) and audit with six allowed warnings passed.
The Web code did not change and its tests were not rerun here.

### Playback duration labels and retention shortcut

All nine current examples use the synthetic 01:00–01:20 visit.
Both players show durations as 12 秒 or 1分05秒 and jump destinations
as capture times like 01:14. On Android, reserving space for minutes
on a short clip exposed a second row of controls during playback.
Sizing the row by duration fixed that failure. The Android 16 period
suite passed in 67 seconds without detected overlap. The offline day
summary now offers 設定離線回放 even when pictures are available.
Canceling leaves both retention and recording unchanged.

On 395cc01 six emulator taps with 120 saved pictures and one pending
picture took 379–526 ms from release to frame submission. The resume
test then timed out looking for 播放時段回放. After requiring the
續播時段回放 action on a resumed card, a new process opened picture
58 of 121 after upload and verified the half-picture offset.

A separate unpaired startup fixture with retention off wrote 121
pending pictures in the new queue format. Compressed images totaled
16,536,179 bytes. Encrypted records and indexes totaled 16,583,270
bytes, excluding filesystem allocation. In six fresh processes with
alternating short and held taps, release to frame submission took
404, 333, 418, 356, 395 and 352 ms. Release to the full slider took
196–347 ms. These are injected events on Android 16 with warm storage,
before the final row spacing adjustment. The fixture was cleaned.

Web checks and all 44 Chromium scenarios passed, including 16 axe
scans. One earlier run returned to portrait with the horizontal
reading point centered after two animation frames. The unmodified
zoom check passed on the next full run. The cause remains uncertain.

A separate reproducible case moved up and back down in landscape
while the picture fit the full width. Returning to portrait changed
the horizontal origin from 75.43% to 50%. A fitted axis now retains
the chosen reading point, and keyboard and button panning update only
the requested axis. The new regression case passed five consecutive
times. It does not explain the earlier failure without a pan.

All 242 Android unit tests, debug and sandbox builds and lint passed.
Both lint reports had 34 warnings and zero errors. Rust formatting,
clippy with warnings denied, tests (115 passed, one ignored) and
audit with six allowed warnings passed.
