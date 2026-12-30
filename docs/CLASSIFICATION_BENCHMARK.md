# Classification benchmark

A versioned, synthetic quality baseline for PocketLog's deterministic
classification (issue #96). It contains no journal data.

- Fixture: [`server/tests/fixtures/classification-v1.json`](../server/tests/fixtures/classification-v1.json)
- Runner: [`server/tests/classification_benchmark.rs`](../server/tests/classification_benchmark.rs)
  (part of `cargo test`; print the report with
  `cargo test --test classification_benchmark -- --nocapture`)

## How classification actually works

The timeline and rule preview answer different questions.

1. Android uploads every app session as `unsorted`; the phone never guesses.
2. A session without a note is `app_only`. A local excerpt keeps the stored
   category and uses the package name as its title. Excerpt text goes into the
   summary only.
3. An owner-enabled model may return a title, summary and one category (`ai`).
4. Owner rules (`/v1/workspace` `rules`, first enabled match wins, app exact,
   title substring case-insensitive) override the stored category. When no rule
   matches, the timeline applies a package default only to an `unsorted`
   `app_only` card. The preview receives no source and skips this fallback.
5. A user edit (`source: user`) wins over rules and is never overwritten by the
   worker (`analysis.rs` tests `fallback_consumes_raw_context_…` and
   `late_local_context_preserves_model_and_user_notes_…`, API test
   `custom_categories_rules_preserve_replays_and_manual_edits`).

The runner previews each draft via `POST /v1/workspace/preview`. It also saves
each rule set to a disposable in-memory workspace and reads the same synthetic
samples via `GET /v1/timeline`. It seeds activity and note rows directly,
including simulated model output. It checks card identity, source and title,
plus the preview's manual override and rule order. The fixture records each miss by
sample ID and observed category in `preview_misses` and `timeline_misses`.
A newly correct sample can offset a regression in the total, so the runner
checks both maps as well as the counts. Timings cover one timeline read and
the full batch of preview requests.

## Baseline v1

All 31 samples are synthetic. No provider was called. Measuring actual model
quality still requires explicit consent and a configured provider.

| Rule set | Preview (2026-11-17) | Timeline (2026-12-27) |
| --- | --- | --- |
| `none` | 6 / 31 (19%) | 10 / 31 (32%) |
| `starter` (16 enabled rules, 1 disabled) | 25 / 31 (81%) | 25 / 31 (81%) |

With no rules the timeline also gets `ao-mail`, `ao-whatsapp`, `ao-instagram`
and `ao-netflix` right via package defaults. The difference reflects the paths
measured. The product's classifier did not change. The historical Slack sample
uses `com.slack`. Package matching is case-sensitive, so it misses the default
for `com.Slack` but matches the starter rule for `com.slack`.

Per kind with `starter`: app_only 9/9, idle 2/2, excerpt 2/2, rule_conflict 3/3,
manual_edit 4/4, cross_activity 1/1, multilingual 2/3, unsorted 1/2,
same_app_different_work **1/5**.

Remaining misses and what they mean:

| Sample | Expected → got | Cause |
| --- | --- | --- |
| `le-chrome-docs`, `le-chrome-shop` | learning / life_admin → unsorted | Same browser, different work; a `local_excerpt` card's title is the package, so no title rule can tell them apart |
| `le-youtube-lecture` | learning → entertainment | Same as above; the package-level YouTube rule applies |
| `ai-docs-recipe` | life_admin → work | An app-wide Docs rule overrides a model title that described a personal list |
| `ai-chrome-news-ja` | news_reading → unsorted | Substring rules are per language; `ニュース` matches neither `新聞` nor `news` |
| `ai-maps` | life_admin → unsorted | No rule for the app; unsorted is safer than a guess |

Conclusions: app rules alone handle single-purpose apps completely. Multi-purpose
apps (browser, video, documents) cannot be classified deterministically from
package names, and title rules only help once a model or the owner has written a
real title. Candidate follow-ups, each needing its own decision and regression
sample rather than special-casing this fixture:

- Let rules optionally match the card **summary** (the local excerpt), not only
  the title, so local-only setups can separate browser/video uses without a model.
- Show, in the rule editor, when an app-wide rule would override existing
  model-titled cards (the `ai-docs-recipe` case).

Adding samples: append to the fixture (keep IDs unique, synthetic only), run the
benchmark, review every changed miss and record the new baseline. Bump the file
version when the meaning of fields changes.
