//! Versioned deterministic classification benchmark (#96).
//!
//! Runs every synthetic sample in `fixtures/classification-v*.json` through the
//! rule preview and the source-aware timeline, once per rule set, and
//! checks the accuracy and individual misses against the recorded baseline.
//! Review both improvements and regressions before updating the fixture.
//! No model is called; the optional model path needs explicit owner consent and
//! is not part of CI. Print the report with `cargo test --test
//! classification_benchmark -- --nocapture`.
use axum::{
    Router,
    body::Body,
    http::{Request, StatusCode},
};
use http_body_util::BodyExt;
use pocketlog_server::{AppState, router};
use serde_json::{Value, json};
use std::collections::BTreeMap;
use tower::ServiceExt;

const TOKEN: &str = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
const FIXTURE: &str = include_str!("fixtures/classification-v1.json");

async fn call(app: &Router, method: &str, path: &str, body: Value) -> (StatusCode, Value) {
    let response = app
        .clone()
        .oneshot(
            Request::builder()
                .method(method)
                .uri(path)
                .header("content-type", "application/json")
                .header("authorization", format!("Bearer {TOKEN}"))
                .body(Body::from(body.to_string()))
                .unwrap(),
        )
        .await
        .unwrap();
    let status = response.status();
    let bytes = response.into_body().collect().await.unwrap().to_bytes();
    (
        status,
        serde_json::from_slice(&bytes).unwrap_or(Value::Null),
    )
}

#[derive(Default)]
struct Score {
    correct: usize,
    total: usize,
    by_kind: BTreeMap<String, (usize, usize)>,
    confusion: BTreeMap<(String, String), usize>,
    misses: Vec<String>,
}

// Seed synthetic worker outputs directly so AI-shaped cards need no model or network.
fn timeline_fixture(samples: &[Value]) -> Router {
    let uri = "file:classification-v1?mode=memory&cache=shared";
    let app = router(AppState::new(rusqlite::Connection::open(uri).unwrap(), TOKEN).unwrap());
    let db = rusqlite::Connection::open(uri).unwrap();
    for (i, sample) in samples.iter().enumerate() {
        let id = sample["id"].as_str().unwrap();
        let at = (i as i64 + 1) * 1000;
        // The Android session starts unsorted. A later note carries any model or user category.
        db.execute(
            r#"INSERT INTO activities VALUES (?, ?, ?, ?, '"unsorted"')"#,
            rusqlite::params![id, at, at + 500, sample["app"].as_str().unwrap()],
        )
        .unwrap();
        let edited = match sample["source"].as_str().unwrap() {
            "app_only" => continue,
            "local_excerpt" => 0,
            "user" => 1,
            "ai" => 2,
            other => panic!("unrecognized fixture source: {other}"),
        };
        let category = sample["base"].to_string();
        db.execute(
            "INSERT INTO notes VALUES (?, ?, '', ?, ?)",
            rusqlite::params![id, sample["title"].as_str().unwrap(), category, edited],
        )
        .unwrap();
    }
    app
}

#[tokio::test]
async fn deterministic_rules_match_the_recorded_baseline() {
    let fixture: Value = serde_json::from_str(FIXTURE).unwrap();
    assert_eq!(fixture["version"], 1);
    let samples = fixture["samples"].as_array().unwrap();
    let mut ids: Vec<&str> = samples.iter().map(|s| s["id"].as_str().unwrap()).collect();
    ids.sort();
    ids.dedup();
    assert_eq!(ids.len(), samples.len(), "sample IDs are unique");
    let app = timeline_fixture(samples);
    let (status, mut base_workspace) = call(&app, "GET", "/v1/workspace", Value::Null).await;
    assert_eq!(status, StatusCode::OK);
    let mut report = String::new();
    let mut results = Vec::new();
    for (name, rules) in fixture["rule_sets"].as_object().unwrap() {
        let mut workspace = base_workspace.clone();
        workspace["rules"] = rules.clone();
        let (status, saved) = call(&app, "PUT", "/v1/workspace", workspace.clone()).await;
        assert_eq!(status, StatusCode::OK, "{saved}");
        base_workspace = saved;
        let started = std::time::Instant::now();
        let (status, timeline) = call(
            &app,
            "GET",
            "/v1/timeline?from_ms=0&to_ms=3600000",
            Value::Null,
        )
        .await;
        let elapsed = started.elapsed();
        assert_eq!(status, StatusCode::OK);
        assert_eq!(timeline["truncated"], false);
        let cards = timeline["cards"].as_array().unwrap();
        assert_eq!(cards.len(), samples.len());
        let recorded = &fixture["baseline"][name];
        let mut timeline_misses = BTreeMap::new();
        let mut correct = 0;
        for (sample, card) in samples.iter().zip(cards) {
            assert_eq!(card["id"], sample["id"]);
            assert_eq!(card["source"], sample["source"], "{}", sample["id"]);
            assert_eq!(card["title"], sample["title"], "{}", sample["id"]);
            if card["category"] == sample["expected"] {
                correct += 1;
            } else {
                timeline_misses.insert(sample["id"].as_str().unwrap(), &card["category"]);
                report.push_str(&format!(
                    "  timeline miss {} (expected {}, got {})\n",
                    sample["id"], sample["expected"], card["category"]
                ));
            }
        }
        report.push_str(&format!(
            "timeline {name}: {correct}/{} correct, one read in {:.1} ms\n",
            samples.len(),
            elapsed.as_secs_f64() * 1000.0
        ));
        assert_eq!(
            recorded["timeline_correct"], correct,
            "timeline baseline changed for {name}\n{report}"
        );
        let mut preview_misses = BTreeMap::new();
        let mut score = Score::default();
        let started = std::time::Instant::now();
        for sample in samples {
            let edited = sample["edited"].as_bool().unwrap();
            let (status, result) = call(
                &app,
                "POST",
                "/v1/workspace/preview",
                json!({"workspace":workspace,"sample":{
                    "app":sample["app"],"title":sample["title"],
                    "category":sample["base"],"edited":edited}}),
            )
            .await;
            assert_eq!(status, StatusCode::OK, "{}: {result}", sample["id"]);
            let got = result["category"].as_str().unwrap().to_owned();
            let expected = sample["expected"].as_str().unwrap().to_owned();
            // Invariants that hold for every rule set, independent of accuracy.
            if edited {
                assert_eq!(
                    got, sample["base"],
                    "manual edits always win: {}",
                    sample["id"]
                );
                assert_eq!(result["manual_override"], true);
                assert!(result["matched_rule_id"].is_null());
            }
            if let Some(rule) = result["matched_rule_id"].as_str() {
                let first = rules.as_array().unwrap().iter().find(|r| {
                    r["enabled"] != false
                        && r["app"].as_str().is_none_or(|a| a == sample["app"])
                        && r["title_contains"].as_str().is_none_or(|t| {
                            sample["title"]
                                .as_str()
                                .unwrap()
                                .to_lowercase()
                                .contains(&t.to_lowercase())
                        })
                });
                assert_eq!(
                    first.unwrap()["id"],
                    rule,
                    "first matching rule wins: {}",
                    sample["id"]
                );
            }
            let kind = sample["kind"].as_str().unwrap().to_owned();
            let entry = score.by_kind.entry(kind).or_default();
            entry.1 += 1;
            score.total += 1;
            if got == expected {
                score.correct += 1;
                entry.0 += 1;
            } else {
                *score
                    .confusion
                    .entry((expected.clone(), got.clone()))
                    .or_default() += 1;
                preview_misses.insert(sample["id"].as_str().unwrap(), got.clone());
                score.misses.push(format!(
                    "{} (expected {expected}, got {got})",
                    sample["id"].as_str().unwrap()
                ));
            }
        }
        let elapsed = started.elapsed();
        report.push_str(&format!(
            "\nrule set {name:>8}: {}/{} correct ({:.0}%), {} previews in {:.1} ms\n",
            score.correct,
            score.total,
            100.0 * score.correct as f64 / score.total as f64,
            score.total,
            elapsed.as_secs_f64() * 1000.0
        ));
        for (kind, (ok, n)) in &score.by_kind {
            report.push_str(&format!("  {kind:<24} {ok}/{n}\n"));
        }
        for ((expected, got), n) in &score.confusion {
            report.push_str(&format!("  confusion {expected} -> {got}: {n}\n"));
        }
        for miss in &score.misses {
            report.push_str(&format!("  miss {miss}\n"));
        }
        // Equal totals can hide a regression offset by a different improvement.
        assert_eq!(
            recorded["timeline_misses"],
            json!(timeline_misses),
            "timeline misses changed for {name}\n{report}"
        );
        assert_eq!(
            recorded["preview_misses"],
            json!(preview_misses),
            "preview misses changed for {name}\n{report}"
        );
        results.push((
            name.clone(),
            (recorded["correct"].as_u64(), recorded["total"].as_u64()),
            (Some(score.correct as u64), Some(score.total as u64)),
        ));
    }
    println!("{report}");
    for (name, recorded, measured) in results {
        assert_eq!(
            recorded, measured,
            "baseline for rule set {name} changed; review and re-record it in the fixture{report}"
        );
    }
}
