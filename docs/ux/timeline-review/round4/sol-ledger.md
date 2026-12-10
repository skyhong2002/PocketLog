# Sol correctness review ledger

Base: 25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35.
Scope command (all rounds): `git diff 25d0e4c4a04b11450e1e7a7ab3ddcef3717a7a35 -- android/app server scripts docs/API.md docs/SECURITY.md`, plus scoped untracked sources.
Intent: bounded timeline/review/replay/search context and same saved-card offline interactions. Capture/inference/deploy excluded.
Round 1: codex / gpt-6.1-sol / reasoningEffort high / serviceTier priority (tool verified); running. One reviewer; source frozen.
Tracked baseline diff before round1: 22 files, 1031 additions, 289 deletions; untracked cache/search/fixture helpers and focused tests also included.
Checks: Android131 unit0fail0error +assemble/lint debug/sandbox; Rustfmt/clippy-Dwarnings/lockedtests/audit(six existing allowed warnings); Webchecks; AndroidTest provisioner compile.
Findings: pending. Usage: unknown until returned.

Round1 VERDICT CHANGES; raw report sol-code-round1.md. Usage unknown.
S1 blocker agreed: exclude local_record from bounded card search. Added raw-only/app/query exclusion regression.
S2 should agreed: retain full loaded SearchResult/cursor/scanned and edit it in place, rather than reset first50. Added53-result preservation regression, full UI proof pending.
S3 should agreed: online pending edits require unfiltered bounded derived-card pages + overlay + original literal/category filter, to include newly matching corrections. Does not query observations or expand per-click request limits. Added pending new-query/category regression and bounded no-server-filter path assertion.
S4 should agreed: Web week main category now uses correction/screen/latest-start/id time ownership before ranking; updated incorrect overlapping-tie test to a genuine equal-duration nonoverlap tie and added user14m/raw20m regression.
S5 baseline nit accepted because already modifying this exact request builder: API limit now remaining slots; no discarded51st hit.
O1 own finding: pending editor restores visible card anchor and upload-panel layout compensates its changing height (UI recheck pending).
O2 own finding: inline replay heading now lives in the same sticky controls block; retry/count/collapse stay together and Escape collapses (UI recheck pending).
Tracked diff after fixes:22 files1136 additions295 deletions + scoped untracked sources. No unrelated expansions; added code covers the intended state failures. No push.

O2 dynamic-font proof: header188.3984375px and close top214.8984375/bottom271.8984375 after doubling fonts with replay already open, no horizontal overflow. One header ResizeObserver disconnects at shell entry and updates inherited sticky offset; no per-card observers.
O1 initial layout listener regression was caught by the remote date round trip(1328→1075); fixed to skip the new upload container first layout, preserving only subsequent chrome height changes. Raw failed evidence retained for rerun.

Runtime fixes proved: native pending-upload edit1407→1407 focused=true; remote date1154→1154; offline53rd-result edit1648→1648 focused=true and53-results completion banner retained. Web320 normal replay2039.5→2039.5; 200% fonts5373→5373; both date/search/week returns pass. Dynamic reflow after replay opened returns visible card with focus (original321.414px card top; new focus330.617px); raw scrollY properly changes as document reflows. Initial safe-header clamping was narrowed to changed header geometry so unchanged large-font returns remain exact.

Round2 started codex gpt-6.1-sol high priority, new delegate pocketlog-sol-code-round2-dec10. Scoped source frozen; one reviewer. No push.

Round2 VERDICT APPROVE, S1–S5 resolved, no new findings. Report sol-code-round2.md; model usage unknown. Two rounds total with GPT-6.1 Sol High priority. No push yet. Product source behavior remains frozen after approval; remaining work is evidence/canonical fixture reset and blind UX review.

Post-approval boundary acceptance found native search grouped the03:55–04:05 fixture card under recording-day12/8 while Web labels its actual date12/9. Plan minimal follow-up: search result date groups use actual calendar date, with explicit search-vs-timeline04:00 hint; keep timeline04:00 and rolling ranges unchanged. This behavior change requires third fresh Sol recheck.

S6 own acceptance follow-up: native rolling search now groups by actual calendar date like Web (03:55 fixture shows12/9), while TimelineMath.journalDay remains12/8 before04:00. Added pure boundary regression and explicit same help on both clients; no range/API/order changes. Android134 unit0fail +requiredassemble/lint passed; Webchecks pass. check-journal-parity.js now36 actual UI searches incl work/learning filters and cross04 query; remote320 passed all. Third fresh Sol recheck will cover this small follow-up only.

S7 visual follow-up to historical UX finding: NOT_STARTED status is neutral paper/muted on both clients, preserving exact text, action, accessibility and StatusLine.needsAction selection. Actual revoked-key/permission warnings retain their warning tone. No collection grant or behavior changes.

Round3 VERDICT APPROVE, S1–S5 remain closed, S6/S7 resolved, no new findings. Android13 targeted tests, Webchecks and diff check passed by reviewer; complete134-unit/build/lint proof from owner. Total3 rounds GPT-6.1 Sol High priority, usage unknown. Product source frozen after this final approval. No pushes during the loop.

S8 own state blocker reproduced after round3 approval: with PocketLog sandbox confirmed foreground and inline collapse control present, one system Back exited root Activity to the prior app. Explicit collapse worked but native Back lost the active replay context. Raw native-back-reproduction.json and before/after snapshots retained. Minimal fix registers the existing Activity Back callback while an inline browser is active, dismisses it before underlying navigation, and unregisters when collapse restores the root page. No root Back behavior changed when no inline player exists. This concrete navigation-state blocker justifies sol-loop state/concurrency extension from3 to4 (max5); old APPROVE cannot cover this new behavior. New required checks/UI reproduction in progress; new fresh reviewer will inspect only S8 change and open ledger. No push.

Round4 VERDICT APPROVE; S8 resolved, no S9/new finding. Reviewed callbacks/lifecycle/navigation/modal callers plus owner runtime/build proof; reviewer did not drive device. Four rounds total, GPT-6.1 Sol High priority, usage unknown. Source frozen again after fourth approval. Hash comparison confirmed only MainActivity changed since third approval. No push during loop.
